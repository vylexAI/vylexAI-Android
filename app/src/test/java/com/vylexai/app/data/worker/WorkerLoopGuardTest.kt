package com.vylexai.app.data.worker

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WorkerLoopGuardTest {

    @Test fun `a second loop gives up while the first runs`() = runTest {
        val guard = WorkerLoopGuard()
        val release = CompletableDeferred<Unit>()
        val first = async {
            guard.runExclusive(waitMs = 1_000L) {
                release.await()
                "first"
            }
        }
        testScheduler.runCurrent()

        val second = guard.runExclusive(waitMs = 30_000L) { "second" }
        assertNull(second)

        release.complete(Unit)
        assertEquals("first", first.await())
    }

    @Test fun `a replacement loop waits for the old one to wind down`() = runTest {
        val guard = WorkerLoopGuard()
        val release = CompletableDeferred<Unit>()
        val old = async { guard.runExclusive(waitMs = 1_000L) { release.await() } }
        testScheduler.runCurrent()

        val replacement = async { guard.runExclusive(waitMs = 30_000L) { "replacement" } }
        testScheduler.runCurrent()
        release.complete(Unit)
        old.await()
        assertEquals("replacement", replacement.await())
    }

    @Test fun `the guard is released when the loop throws`() = runTest {
        val guard = WorkerLoopGuard()
        runCatching { guard.runExclusive(waitMs = 1_000L) { error("boom") } }
        assertEquals("next", guard.runExclusive(waitMs = 1_000L) { "next" })
    }
}
