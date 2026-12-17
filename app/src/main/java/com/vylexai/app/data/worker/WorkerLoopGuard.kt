package com.vylexai.app.data.worker

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Makes sure only one provider loop runs in the process (VYLEX-33). WorkManager runs all
 * workers in the app process, so a process-wide mutex is enough.
 *
 * A worker that finds the loop busy waits briefly (a loop that was just cancelled or
 * replaced needs a moment to wind down) and then gives up instead of starting a twin.
 */
@Singleton
class WorkerLoopGuard @Inject constructor() {
    private val mutex = Mutex()

    /** Runs [block] if the loop can be claimed within [waitMs]; returns `null` otherwise. */
    suspend fun <T> runExclusive(waitMs: Long, block: suspend () -> T): T? {
        withTimeoutOrNull(waitMs) { mutex.lock() } ?: return null
        try {
            return block()
        } finally {
            mutex.unlock()
        }
    }
}
