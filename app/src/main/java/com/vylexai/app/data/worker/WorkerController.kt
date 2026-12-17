package com.vylexai.app.data.worker

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.vylexai.app.data.auth.AuthTokenStore
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Public façade over WorkManager for the provider loop.
 *
 * Exactly one loop (VYLEX-33): only the one-shot chain `WORK_NAME:oneshot` runs the loop.
 * The 15-minute periodic job is a watchdog that re-arms that chain if it died; it never
 * computes itself. [WorkerLoopGuard] backs this up inside the process.
 *
 *   start()           — records the user's intent and, when signed in, arms the loop.
 *                       Operating conditions are gated inside the worker (see OperatingGate).
 *   stop()            — clears the intent and cancels the loop.
 *   resumeIfEnabled() — re-arms the loop (sign-in, app open) when the switch is still on.
 *   cancelLoop()      — cancels the loop but keeps the user's intent (used on sign-out).
 */
@Singleton
class WorkerController @Inject constructor(
    @ApplicationContext context: Context,
    private val store: WorkerStore,
    private val tokens: AuthTokenStore
) {
    private val workManager = WorkManager.getInstance(context)

    suspend fun start() {
        store.setEnabled(true)
        // Signed out: nothing to contribute to. The loop is armed after the next sign-in.
        if (tokens.isAuthenticated()) ensureRunning()
    }

    suspend fun stop() {
        store.setEnabled(false)
        cancelLoop()
    }

    suspend fun resumeIfEnabled() {
        if (store.currentEnabled() && tokens.isAuthenticated()) ensureRunning()
    }

    fun cancelLoop() {
        workManager.cancelUniqueWork(VylexProviderWorker.WORK_NAME)
        workManager.cancelUniqueWork(LOOP_WORK_NAME)
    }

    /** Arms the loop unless it is already queued or running (KEEP: never a second loop). */
    fun ensureLoop() {
        workManager.enqueueUniqueWork(LOOP_WORK_NAME, ExistingWorkPolicy.KEEP, loopRequest())
    }

    /** Called by the running loop at the end of a batch to queue the next one. */
    fun scheduleNextBatch() {
        workManager.enqueueUniqueWork(LOOP_WORK_NAME, ExistingWorkPolicy.REPLACE, loopRequest())
    }

    private fun ensureRunning() {
        ensureLoop()
        val watchdog = PeriodicWorkRequestBuilder<VylexProviderWorker>(
            PERIODIC_INTERVAL_MINUTES,
            TimeUnit.MINUTES
        )
            .setInputData(workDataOf(KEY_MODE to VylexProviderWorker.MODE_WATCHDOG))
            .build()
        // UPDATE (not KEEP) so installs upgraded from <= 0.1.13 drop the old constraints and
        // turn their periodic job, which used to run a second loop, into the watchdog.
        workManager.enqueueUniquePeriodicWork(
            VylexProviderWorker.WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            watchdog
        )
    }

    // No WorkManager battery/network constraints on purpose: OperatingGate enforces the
    // charger / battery / network / temperature rules inside the running worker, so a
    // condition change pauses with a visible reason instead of WorkManager stopping the
    // foreground service.
    private fun loopRequest() = OneTimeWorkRequestBuilder<VylexProviderWorker>()
        .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
        .setInputData(workDataOf(KEY_MODE to VylexProviderWorker.MODE_LOOP))
        .build()

    private companion object {
        const val PERIODIC_INTERVAL_MINUTES = 15L
        const val LOOP_WORK_NAME = VylexProviderWorker.WORK_NAME + ":oneshot"
        const val KEY_MODE = VylexProviderWorker.KEY_MODE
    }
}
