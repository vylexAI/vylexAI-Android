package com.vylexai.app.data.worker

import javax.inject.Inject
import javax.inject.Singleton

/**
 * Pacing for the provider loop (VYLEX-25). Times are monotonic milliseconds
 * (`SystemClock.elapsedRealtime()` in the worker).
 *
 *  • `/tasks/next` backs off while the queue is empty or unreachable:
 *    30 s, 60 s, 120 s, 240 s, then every 5 min. A task resets it.
 *  • After a task the next poll follows quickly, to drain a fresh batch.
 *  • Heartbeats go out at most every 60 s, or slower if the coordinator asks
 *    (`next_poll_ms`).
 *
 * A process-wide singleton, so the back-off survives the loop's batch boundaries.
 */
@Singleton
class PollPacer @Inject constructor() {

    /** Earliest time the next `/tasks/next` may be sent. */
    @Volatile
    var nextPollAtMs: Long = 0L
        private set

    private var emptyStreak = 0
    private var lastHeartbeatAtMs: Long? = null
    private var heartbeatIntervalMs = MIN_HEARTBEAT_INTERVAL_MS

    /** An empty answer (or a failed poll) at [nowMs]. Returns the delay before the next poll. */
    @Synchronized
    fun onEmpty(nowMs: Long): Long {
        val delay = backoffAfter(emptyStreak)
        emptyStreak += 1
        nextPollAtMs = nowMs + delay
        return delay
    }

    /** A task arrived at [nowMs]: reset the back-off and poll again soon. */
    @Synchronized
    fun onTask(nowMs: Long) {
        emptyStreak = 0
        nextPollAtMs = nowMs + AFTER_TASK_DELAY_MS
    }

    @Synchronized
    fun heartbeatDue(nowMs: Long): Boolean {
        val last = lastHeartbeatAtMs ?: return true
        return nowMs - last >= heartbeatIntervalMs
    }

    /** A heartbeat was attempted at [nowMs]; [serverNextPollMs] is the coordinator's hint, if any. */
    @Synchronized
    fun onHeartbeat(nowMs: Long, serverNextPollMs: Long?) {
        lastHeartbeatAtMs = nowMs
        heartbeatIntervalMs = maxOf(MIN_HEARTBEAT_INTERVAL_MS, serverNextPollMs ?: 0L)
    }

    companion object {
        const val MIN_BACKOFF_MS = 30_000L
        const val MAX_BACKOFF_MS = 5 * 60_000L
        const val MIN_HEARTBEAT_INTERVAL_MS = 60_000L
        const val AFTER_TASK_DELAY_MS = 1_500L
        private const val MAX_SHIFT = 10

        /** Delay after the ([streak] + 1)-th empty poll in a row. */
        fun backoffAfter(streak: Int): Long =
            (MIN_BACKOFF_MS shl streak.coerceIn(0, MAX_SHIFT)).coerceAtMost(MAX_BACKOFF_MS)
    }
}
