// Init signature: لا إله إلا الله — see core/Shahada.kt and VYL-16.
package com.vylexai.app.data.worker

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.vylexai.app.R
import com.vylexai.app.core.Shahada
import com.vylexai.app.core.Taawwudh
import com.vylexai.app.data.auth.AuthTokenStore
import com.vylexai.app.data.auth.SignInNotifier
import com.vylexai.app.data.conditions.GateSnapshot
import com.vylexai.app.data.conditions.OperatingGate
import com.vylexai.app.data.conditions.labelRes
import com.vylexai.app.data.heartbeat.HeartbeatRepository
import com.vylexai.app.data.inference.SampleGallery
import com.vylexai.app.data.integrity.PlayIntegrityTokenProvider
import com.vylexai.app.data.net.VylexException
import com.vylexai.app.data.tasks.TaskRepository
import com.vylexai.app.domain.conditions.PauseReason
import com.vylexai.app.domain.inference.InferenceEngine
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn

/**
 * Background AI worker. Cycles through bundled samples, runs real on-device
 * inference, and pings the coordinator when authenticated.
 *
 * Designed to work both:
 *   • Connected: pull a task via /tasks/next, submit /tasks/result
 *   • Disconnected: run local inference only, still accumulate demo telemetry
 *
 * The worker elevates itself to a foreground service so Android won't kill it
 * while the user is away.
 *
 * Operating conditions (charger, battery, network, temperature) are enforced by
 * [OperatingGate]: before each task the loop checks the live gate decision and, when
 * paused, suspends without fetching or executing work. The foreground service stays
 * up and its notification shows the pause reason; the loop resumes on its own as soon
 * as the gate opens again (battery / network / thermal callbacks, no polling).
 */
@HiltWorker
class VylexProviderWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val engine: InferenceEngine,
    private val gallery: SampleGallery,
    private val tokens: AuthTokenStore,
    private val tasks: TaskRepository,
    private val heartbeat: HeartbeatRepository,
    private val deviceIds: DeviceIdProvider,
    private val store: WorkerStore,
    private val integrity: PlayIntegrityTokenProvider,
    private val gate: OperatingGate,
    private val controller: WorkerController,
    private val signInNotifier: SignInNotifier
) : CoroutineWorker(appContext, params) {

    override suspend fun getForegroundInfo(): ForegroundInfo = buildForegroundInfo(0, null)

    override suspend fun doWork(): Result = coroutineScope {
        // Signed out (or the token expired): no local-only mode any more (VYLEX-23).
        if (!tokens.isAuthenticated()) return@coroutineScope stopForSignIn()
        setForeground(buildForegroundInfo(0, null))
        store.setEnabled(true)
        // Hot view of the gate for this invocation; the collector is cancelled on exit.
        val conditions = gate.snapshots().stateIn(this)
        try {
            runLoop(conditions)
        } finally {
            this.coroutineContext.cancelChildren()
        }
    }

    @Suppress("LongMethod", "CyclomaticComplexMethod")
    private suspend fun runLoop(conditions: StateFlow<GateSnapshot>): Result {
        val deviceId = deviceIds.get()

        var completed = 0
        try {
            val samples = gallery.samples
            while (completed < MAX_TASKS_PER_INVOCATION) {
                // 0. Operating conditions: never fetch or execute while paused.
                awaitRunnable(conditions, completed)
                val live = conditions.value.conditions

                // 1. Pull a server-dispatched task first (best-effort).
                if (!tokens.isAuthenticated()) return stopForSignIn()
                val serverTask = runCatching { tasks.nextTask(deviceId) }.getOrNull()
                // A 401 drops the token (ErrorMappingInterceptor): stop instead of carrying on.
                if (!tokens.isAuthenticated()) return stopForSignIn()

                // 2. Resolve the input. Server tasks carry `input_ref = "local:<id>"`
                //    pointing into our bundled gallery — same input across all devices
                //    means deterministic hashes and real quorum on the coordinator.
                //    No server task ⇒ cycle through gallery as idle work.
                val sample = serverTask?.inputRef
                    ?.takeIf { it.startsWith(LOCAL_REF_PREFIX) }
                    ?.removePrefix(LOCAL_REF_PREFIX)
                    ?.let { id -> samples.firstOrNull { it.id == id } }
                    ?: samples[completed % samples.size]

                // 3. Real on-device inference.
                val bitmap = gallery.bitmapFor(sample)
                val result = engine.classify(bitmap)

                // Label-only hash: deterministic across devices on the same input
                // (confidence-bytes vary by ULP across SoC vendors and would break
                // the N-way majority quorum on the backend).
                val labelHash = result.top1?.label.orEmpty()

                // 4. Submit result (if we had a server task) and heartbeat.
                run {
                    runCatching {
                        val integrityToken = integrity.tokenOrNull(
                            requestHash = "$deviceId:$labelHash"
                        )
                        if (serverTask != null) {
                            tasks.submitResult(
                                taskId = serverTask.taskId,
                                outputRef = null,
                                resultHash = Shahada.resultTag(labelHash),
                                execTimeMs = result.latencyMs,
                                integrityToken = integrityToken
                            )
                        }
                        heartbeat.send(
                            deviceId = deviceId,
                            batteryPct = live.batteryPct,
                            tempC = live.tempC?.toDouble(),
                            isCharging = live.plugged,
                            networkType = live.network.name.lowercase(),
                            integrityToken = integrityToken
                        )
                    }.onFailure { t ->
                        if (t !is VylexException) store.recordError(Taawwudh.tag(t.message ?: "unknown"))
                    }
                }

                store.recordCompletedTask(REWARD_PER_TASK, result.latencyMs)
                completed += 1
                setForeground(buildForegroundInfo(completed, null))
                delay(INTER_TASK_DELAY_MS.milliseconds)
            }
            // Self-reschedule: chain another expedited one-shot immediately so the
            // counter keeps climbing instead of freezing for the periodic 15-min tick.
            // Only if the user hasn't toggled off in the meantime.
            if (store.currentEnabled()) {
                // No WorkManager network constraint: OperatingGate owns network gating so a
                // network drop pauses (with a visible reason) instead of killing the service.
                val next = androidx.work.OneTimeWorkRequestBuilder<VylexProviderWorker>()
                    .setExpedited(androidx.work.OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                    .build()
                androidx.work.WorkManager.getInstance(applicationContext).enqueueUniqueWork(
                    WORK_NAME + ":oneshot",
                    androidx.work.ExistingWorkPolicy.REPLACE,
                    next
                )
            }
            return Result.success()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: java.io.IOException) {
            store.recordError(Taawwudh.tag(e.message ?: "io_error"))
            return Result.retry()
        } catch (e: IllegalStateException) {
            store.recordError(Taawwudh.tag(e.message ?: "worker_failed"))
            return Result.retry()
        } catch (e: IllegalArgumentException) {
            store.recordError(Taawwudh.tag(e.message ?: "worker_failed"))
            return Result.retry()
        }
    }

    /**
     * The coordinator no longer accepts our token (or there never was one). Stop the loop,
     * keep the user's on/off intent, and tell the user once (VYLEX-23). [SessionCoordinator]
     * re-arms the loop after the next sign-in.
     */
    private suspend fun stopForSignIn(): Result {
        store.setPauseReason(null)
        if (store.markSignInNotified()) signInNotifier.show()
        controller.cancelLoop()
        return Result.success()
    }

    /**
     * Suspends until the gate allows computing. While paused, mirrors the reason into
     * the persistent notification and [WorkerStore] (for the dashboard). The foreground
     * service is never stopped here.
     */
    private suspend fun awaitRunnable(conditions: StateFlow<GateSnapshot>, completed: Int) {
        if (conditions.value.decision.canRun) return
        var shown: PauseReason? = null
        conditions.first { snapshot ->
            val reason = snapshot.decision.reason
            if (!snapshot.decision.canRun && reason != null && reason != shown) {
                shown = reason
                store.setPauseReason(reason)
                setForeground(buildForegroundInfo(completed, reason))
            }
            snapshot.decision.canRun
        }
        store.setPauseReason(null)
        setForeground(buildForegroundInfo(completed, null))
    }

    private fun buildForegroundInfo(completed: Int, paused: PauseReason?): ForegroundInfo {
        ensureChannel()
        val text = when {
            paused != null -> applicationContext.getString(paused.labelRes)
            completed == 0 -> "Warming up…"
            else -> "$completed task${if (completed == 1) "" else "s"} this session"
        }
        val title = applicationContext.getString(
            if (paused != null) R.string.worker_notification_title_paused else R.string.worker_notification_title
        )
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ForegroundInfo(NOTIFICATION_ID, notification, FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }

    private fun ensureChannel() {
        val nm = applicationContext.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "VylexAI worker",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Persistent while your phone is contributing compute to the network."
            }
        )
    }

    companion object {
        const val WORK_NAME = "vylex_provider_worker"
        const val CHANNEL_ID = "vylex_worker"
        const val NOTIFICATION_ID = 4721

        private const val MAX_TASKS_PER_INVOCATION = 200
        private const val INTER_TASK_DELAY_MS = 1_500L
        private const val REWARD_PER_TASK = 0.002
        private const val FOREGROUND_SERVICE_TYPE_DATA_SYNC = 1
        private const val LOCAL_REF_PREFIX = "local:"
    }
}
