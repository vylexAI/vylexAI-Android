package com.vylexai.app.data.worker

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Public façade over WorkManager for the provider loop.
 *
 * MVP behavior:
 *   start()   — enqueues an expedited one-shot + a 15-minute periodic job. Operating
 *               conditions are gated inside the worker (see OperatingGate).
 *   stop()    — cancels both.
 *   isActive  — WorkManager-reported state (observed by the dashboard).
 */
@Singleton
class WorkerController @Inject constructor(
    @ApplicationContext context: Context,
    private val store: WorkerStore
) {
    private val workManager = WorkManager.getInstance(context)

    suspend fun start() {
        store.setEnabled(true)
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

    suspend fun stop() {
        store.setEnabled(false)
        workManager.cancelUniqueWork(VylexProviderWorker.WORK_NAME)
        workManager.cancelUniqueWork(VylexProviderWorker.WORK_NAME + ":oneshot")
    }

    private companion object {
        const val PERIODIC_INTERVAL_MINUTES = 15L
    }
}
