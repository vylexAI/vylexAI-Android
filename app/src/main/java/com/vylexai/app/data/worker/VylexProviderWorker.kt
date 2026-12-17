// Init signature: لا إله إلا الله — see core/Shahada.kt and VYL-16.
package com.vylexai.app.data.worker

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.os.SystemClock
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
import com.vylexai.app.data.net.dto.TaskResponse
import com.vylexai.app.data.tasks.TaskRepository
import com.vylexai.app.data.wallet.WalletRepository
import com.vylexai.app.domain.conditions.DeviceConditions
import com.vylexai.app.domain.conditions.PauseReason
import com.vylexai.app.domain.inference.InferenceEngine
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.io.IOException
import java.math.BigDecimal
import java.time.LocalDate
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerializationException

/**
 * Background provider loop: asks the coordinator for a task, runs it on-device, submits
 * the result. Nothing else.
 *
 *  • No task, no inference (VYLEX-25): an empty `/tasks/next` means "Waiting for tasks";
 *    the next poll backs off 30 s → 5 min ([PollPacer]). Heartbeats at most every 60 s.
 *  • No local earnings (VYLEX-24): the "accepted today" figure comes from the
 *    coordinator's `/user/stats` totals, never from a local counter.
 *  • Signed out, no loop (VYLEX-23): a missing or rejected token stops the loop and posts
 *    one notification; there is no local-only mode any more.
 *  • One loop (VYLEX-33): only the one-shot chain runs the loop, the periodic job is a
 *    watchdog ([WorkerController]), and [WorkerLoopGuard] stops twins in the process.
 *
 * The worker elevates itself to a foreground service so Android won't kill it while the
 * user is away. Operating conditions (charger, battery, network, temperature) are enforced
 * by [OperatingGate]: while paused the loop neither polls nor computes, the notification
 * shows the reason, and it resumes on its own when the gate opens again.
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
    private val signInNotifier: SignInNotifier,
    private val guard: WorkerLoopGuard,
    private val pacer: PollPacer,
    private val wallet: WalletRepository
) : CoroutineWorker(appContext, params) {

    private var shownActivity: WorkerActivity? = null

    /** Server-accepted tasks today (account-wide), as shown in the notification. */
    private var acceptedToday = 0

    /** A result was submitted (or the batch just started) since the last `/user/stats`. */
    private var statsStale = true
    private var lastStatsAt = 0L

    override suspend fun getForegroundInfo(): ForegroundInfo =
        buildForegroundInfo(WorkerActivity.STARTING, null)

    override suspend fun doWork(): Result {
        // Switched off in the meantime: nothing to do.
        if (!store.currentEnabled()) return Result.success()
        // Signed out (or the token expired): no local-only mode any more (VYLEX-23).
        if (!tokens.isAuthenticated()) return stopForSignIn()
        if (inputData.getString(KEY_MODE) == MODE_WATCHDOG) {
            // The periodic job never runs a second loop; it only re-arms the one loop.
            controller.ensureLoop()
            return Result.success()
        }
        return guard.runExclusive(GUARD_WAIT_MS) { runInForeground() } ?: Result.success()
    }

    private suspend fun runInForeground(): Result = coroutineScope {
        acceptedToday = store.state.firstOrNull()?.tally?.todayTasks(today()) ?: 0
        // A new batch inside a back-off keeps saying "Waiting for tasks", not "Starting".
        showActivity(
            if (pacer.nextPollAtMs > now()) WorkerActivity.WAITING_FOR_TASKS else WorkerActivity.STARTING
        )
        // Hot view of the gate for this invocation; the collector is cancelled on exit.
        val conditions = gate.snapshots().stateIn(this)
        try {
            runLoop(conditions)
        } finally {
            this.coroutineContext.cancelChildren()
        }
    }

    private suspend fun runLoop(conditions: StateFlow<GateSnapshot>): Result = try {
        runBatch(conditions)
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (_: VylexException.AuthExpired) {
        stopForSignIn()
    } catch (e: IOException) {
        store.recordError(Taawwudh.tag(e.message ?: "io_error"))
        Result.retry()
    } catch (e: IllegalStateException) {
        store.recordError(Taawwudh.tag(e.message ?: "worker_failed"))
        Result.retry()
    } catch (e: IllegalArgumentException) {
        store.recordError(Taawwudh.tag(e.message ?: "worker_failed"))
        Result.retry()
    }

    private suspend fun runBatch(conditions: StateFlow<GateSnapshot>): Result {
        val deviceId = deviceIds.get()
        val batchEndsAt = now() + BATCH_DURATION_MS
        while (now() < batchEndsAt) {
            // Never poll or compute while paused, and respect the back-off.
            awaitPollWindow(conditions)
            if (!tokens.isAuthenticated()) return stopForSignIn()

            sendHeartbeatIfDue(deviceId, conditions.value.conditions)
            val task = pollForTask(deviceId)
            if (task == null) {
                showActivity(WorkerActivity.WAITING_FOR_TASKS)
                // Queue drained (or batch start): pick up what the coordinator accepted.
                refreshAcceptedIfStale(throttle = false)
            } else {
                showActivity(WorkerActivity.WORKING)
                // A task we can't run backs off like an empty queue, so this phone doesn't
                // keep claiming work it will never submit.
                if (runTask(deviceId, task)) pacer.onTask(now()) else pacer.onEmpty(now())
                refreshAcceptedIfStale(throttle = true)
            }
        }
        // Queue the next batch, unless the user switched off in the meantime.
        if (store.currentEnabled()) controller.scheduleNextBatch()
        return Result.success()
    }

    /** `null` when the queue is empty or the coordinator is unreachable; both back off. */
    private suspend fun pollForTask(deviceId: String): TaskResponse? {
        val task = try {
            tasks.nextTask(deviceId)
        } catch (e: VylexException.AuthExpired) {
            throw e
        } catch (_: VylexException) {
            null // network blip or 5xx: back off quietly
        } catch (e: IOException) {
            store.recordError(Taawwudh.tag(e.message ?: "poll_failed"))
            null
        } catch (e: SerializationException) {
            store.recordError(Taawwudh.tag(e.message ?: "bad_task"))
            null
        }
        if (task == null) pacer.onEmpty(now())
        return task
    }

    /** Runs and submits [task]. Returns `false` if this phone can't run it. */
    private suspend fun runTask(deviceId: String, task: TaskResponse): Boolean {
        // Server tasks carry `input_ref = "local:<id>"` pointing into the bundled gallery —
        // the same input on every device gives deterministic hashes for the coordinator's
        // quorum / known-answer check. Never substitute another image for an input we
        // can't load: that would submit a wrong answer. Leave such a task alone.
        val sample = task.inputRef
            .takeIf { it.startsWith(LOCAL_REF_PREFIX) }
            ?.removePrefix(LOCAL_REF_PREFIX)
            ?.let { id -> gallery.samples.firstOrNull { it.id == id } }
        if (sample == null) {
            store.recordError(Taawwudh.tag("unsupported_input"))
            return false
        }

        val result = engine.classify(gallery.bitmapFor(sample))
        // Label-only hash: deterministic across devices on the same input (confidence
        // bytes vary by ULP across SoC vendors and would break the N-way majority quorum).
        val labelHash = result.top1?.label.orEmpty()
        try {
            tasks.submitResult(
                taskId = task.taskId,
                outputRef = null,
                resultHash = Shahada.resultTag(labelHash),
                execTimeMs = result.latencyMs,
                integrityToken = integrity.tokenOrNull(requestHash = "$deviceId:$labelHash")
            )
        } catch (e: VylexException.AuthExpired) {
            throw e
        } catch (_: VylexException) {
            return true // rejected (e.g. 409 task_not_assigned) or unreachable: nothing to count
        }
        // Submitted, not earned: only the coordinator decides what is accepted and paid.
        store.recordTaskRun(result.latencyMs)
        statsStale = true
        return true
    }

    /**
     * Refreshes the account's accepted totals from `/user/stats` after results were
     * submitted (at most every 30 s while tasks flow) and updates the notification.
     */
    private suspend fun refreshAcceptedIfStale(throttle: Boolean) {
        val at = now()
        if (!statsStale || (throttle && at - lastStatsAt < STATS_MIN_INTERVAL_MS)) return
        val stats = try {
            wallet.stats()
        } catch (e: VylexException.AuthExpired) {
            throw e
        } catch (_: IOException) {
            return // try again after the next poll
        }
        lastStatsAt = at
        statsStale = false
        val day = today()
        store.recordServerTotals(
            account = tokens.subject(),
            tasks = stats.tasksCompleted,
            bsai = stats.bsaiEarned.toBigDecimalOrNull() ?: BigDecimal.ZERO,
            today = day
        )
        val accepted = store.state.firstOrNull()?.tally?.todayTasks(day) ?: 0
        if (accepted != acceptedToday) {
            acceptedToday = accepted
            setForeground(buildForegroundInfo(shownActivity, null))
        }
    }

    private suspend fun sendHeartbeatIfDue(deviceId: String, live: DeviceConditions) {
        val at = now()
        if (!pacer.heartbeatDue(at)) return
        val response = try {
            heartbeat.send(
                deviceId = deviceId,
                batteryPct = live.batteryPct,
                tempC = live.tempC?.toDouble(),
                isCharging = live.plugged,
                networkType = live.network.name.lowercase(),
                integrityToken = integrity.tokenOrNull(requestHash = "$deviceId:heartbeat")
            )
        } catch (e: VylexException.AuthExpired) {
            throw e
        } catch (_: IOException) {
            null
        }
        pacer.onHeartbeat(at, response?.nextPollMs)
        if (response != null) store.recordHeartbeat()
    }

    /**
     * Suspends until the gate is open and the back-off has elapsed. A gate that closes
     * during the back-off wakes the loop at once, so the notification shows the pause
     * reason instead of "Waiting for tasks".
     */
    private suspend fun awaitPollWindow(conditions: StateFlow<GateSnapshot>) {
        while (true) {
            awaitRunnable(conditions)
            val wait = pacer.nextPollAtMs - now()
            if (wait <= 0) return
            withTimeoutOrNull(wait) { conditions.first { !it.decision.canRun } } ?: return
        }
    }

    /**
     * Suspends until the gate allows computing. While paused, mirrors the reason into
     * the persistent notification and [WorkerStore] (for the dashboard). The foreground
     * service is never stopped here.
     */
    private suspend fun awaitRunnable(conditions: StateFlow<GateSnapshot>) {
        if (conditions.value.decision.canRun) return
        var shown: PauseReason? = null
        conditions.first { snapshot ->
            val reason = snapshot.decision.reason
            if (!snapshot.decision.canRun && reason != null && reason != shown) {
                shown = reason
                store.setPauseReason(reason)
                setForeground(buildForegroundInfo(shownActivity, reason))
            }
            snapshot.decision.canRun
        }
        store.setPauseReason(null)
        setForeground(buildForegroundInfo(shownActivity, null))
    }

    /**
     * The coordinator no longer accepts our token (or there never was one). Stop the loop,
     * keep the user's on/off intent, and tell the user once (VYLEX-23). [SessionCoordinator]
     * re-arms the loop after the next sign-in.
     */
    private suspend fun stopForSignIn(): Result {
        store.setPauseReason(null)
        store.setActivity(null)
        if (store.markSignInNotified()) signInNotifier.show()
        controller.cancelLoop()
        return Result.success()
    }

    private suspend fun showActivity(activity: WorkerActivity) {
        if (activity == shownActivity) return
        shownActivity = activity
        store.setActivity(activity)
        setForeground(buildForegroundInfo(activity, null))
    }

    private fun buildForegroundInfo(
        activity: WorkerActivity?,
        paused: PauseReason?
    ): ForegroundInfo {
        ensureChannel()
        val res = applicationContext
        val n = acceptedToday
        val text = when {
            paused != null -> res.getString(paused.labelRes)
            activity == WorkerActivity.WAITING_FOR_TASKS && n > 0 ->
                res.resources.getQuantityString(R.plurals.worker_waiting_accepted_today, n, n)
            activity == WorkerActivity.WAITING_FOR_TASKS ->
                res.getString(R.string.worker_waiting_for_tasks)
            activity == WorkerActivity.WORKING && n > 0 ->
                res.resources.getQuantityString(R.plurals.worker_working_accepted_today, n, n)
            activity == WorkerActivity.WORKING -> res.getString(R.string.worker_working)
            else -> res.getString(R.string.worker_starting)
        }
        val title = res.getString(
            if (paused != null) {
                R.string.worker_notification_title_paused
            } else {
                R.string.worker_notification_title
            }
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

    private fun now(): Long = SystemClock.elapsedRealtime()

    private fun today(): Long = LocalDate.now().toEpochDay()

    companion object {
        const val WORK_NAME = "vylex_provider_worker"
        const val CHANNEL_ID = "vylex_worker"
        const val NOTIFICATION_ID = 4721

        /** Input key: [MODE_LOOP] runs the loop, [MODE_WATCHDOG] only re-arms it. */
        const val KEY_MODE = "mode"
        const val MODE_LOOP = "loop"
        const val MODE_WATCHDOG = "watchdog"

        /** One invocation runs this long, then queues the next batch. */
        private const val BATCH_DURATION_MS = 10 * 60_000L

        /** How long a new loop waits for a cancelled / replaced one to wind down. */
        private const val GUARD_WAIT_MS = 30_000L
        private const val STATS_MIN_INTERVAL_MS = 30_000L
        private const val FOREGROUND_SERVICE_TYPE_DATA_SYNC = 1
        private const val LOCAL_REF_PREFIX = "local:"
    }
}
