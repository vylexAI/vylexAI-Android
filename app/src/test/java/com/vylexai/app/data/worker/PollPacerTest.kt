package com.vylexai.app.data.worker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PollPacerTest {

    @Test fun `empty polls back off 30s to 5min and stay capped`() {
        val pacer = PollPacer()
        var now = 0L
        val delays = (1..8).map { pacer.onEmpty(now).also { now += it } }
        assertEquals(
            listOf(30_000L, 60_000L, 120_000L, 240_000L, 300_000L, 300_000L, 300_000L, 300_000L),
            delays
        )
        assertEquals(now, pacer.nextPollAtMs)
    }

    @Test fun `a task resets the back-off and polls again quickly`() {
        val pacer = PollPacer()
        repeat(5) { pacer.onEmpty(0L) }
        pacer.onTask(1_000L)
        assertEquals(1_000L + PollPacer.AFTER_TASK_DELAY_MS, pacer.nextPollAtMs)
        assertEquals(30_000L, pacer.onEmpty(2_000L))
        assertEquals(60_000L, pacer.onEmpty(32_000L))
    }

    @Test fun `a fresh pacer polls immediately`() {
        assertEquals(0L, PollPacer().nextPollAtMs)
    }

    @Test fun `heartbeat at most every 60s`() {
        val pacer = PollPacer()
        assertTrue(pacer.heartbeatDue(0L))
        pacer.onHeartbeat(0L, serverNextPollMs = null)
        assertFalse(pacer.heartbeatDue(1_500L))
        assertFalse(pacer.heartbeatDue(59_999L))
        assertTrue(pacer.heartbeatDue(60_000L))
    }

    @Test fun `server can slow heartbeats down but not speed them up`() {
        val pacer = PollPacer()
        pacer.onHeartbeat(0L, serverNextPollMs = 5_000L)
        assertFalse(pacer.heartbeatDue(30_000L))
        assertTrue(pacer.heartbeatDue(60_000L))

        pacer.onHeartbeat(60_000L, serverNextPollMs = 120_000L)
        assertFalse(pacer.heartbeatDue(150_000L))
        assertTrue(pacer.heartbeatDue(180_000L))
    }

    @Test fun `70k polls a day becomes a few hundred`() {
        // An empty queue for 24 h: 4 ramp-up polls, then one every 5 min.
        val pacer = PollPacer()
        var now = 0L
        var polls = 0
        while (now < 24 * 60 * 60_000L) {
            now += pacer.onEmpty(now)
            polls++
        }
        assertTrue("polls=$polls", polls in 280..300)
    }
}
