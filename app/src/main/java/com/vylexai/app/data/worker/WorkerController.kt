package com.vylexai.app.data.worker

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.vylexai.app.data.auth.AuthTokenStore
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Public façade over WorkManager for the provider loop.
 *
 *   start()           — records the user's intent and, when signed in, enqueues the loop.
 *                       Operating conditions are gated inside the worker (see OperatingGate).
 *   stop()            — clears the intent and cancels the loop.
 *   resumeIfEnabled() — re-arms the loop after a sign-in when the switch is still on.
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
        if (tokens.isAuthenticated()) enqueue()
    }

    suspend fun stop() {
        store.setEnabled(false)
        cancelLoop()
    }

    suspend fun resumeIfEnabled() {
        if (store.currentEnabled() && tokens.isAuthenticated()) enqueue()
    }

    fun cancelLoop() {
        workManager.cancelUniqueWork(VylexProviderWorker.WORK_NAME)
        workManager.cancelUniqueWork(VylexProviderWorker.WORK_NAME + ":oneshot")
    }

    private fun enqueue() {
        // No WorkManager battery/network constraints on purpose: OperatingGate enforces the
        // charger / battery / network / temperature rules inside the running worker, so a
        // condition change pauses with a visible reason instead of WorkManager stopping the
        // foreground service.
        val oneShot = OneTimeWorkRequestBuilder<VylexProviderWorker>()
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .build()
        workManager.enqueueUniqueWork(
            VylexProviderWorker.WORK_NAME + ":oneshot",
            ExistingWorkPolicy.REPLACE,
            oneShot
        )

        val periodic = PeriodicWorkRequestBuilder<VylexProviderWorker>(
            PERIODIC_INTERVAL_MINUTES,
            TimeUnit.MINUTES
        ).build()
        // UPDATE (not KEEP) so installs upgraded from <= 0.1.12 drop the old constraints.
        workManager.enqueueUniquePeriodicWork(
            VylexProviderWorker.WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            periodic
        )
    }

    private companion object {
        const val PERIODIC_INTERVAL_MINUTES = 15L
    }
}
