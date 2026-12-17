package com.vylexai.app.data.worker

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DeviceIdProviderTest {
    @get:Rule val tmp = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val minted = AtomicInteger()
    private val dataStore by lazy {
        PreferenceDataStoreFactory.create(scope = scope) { File(tmp.root, "device.preferences_pb") }
    }

    private fun provider() = DeviceIdProvider(dataStore) {
        minted.incrementAndGet()
        UUID.randomUUID().toString()
    }

    @After fun tearDown() = scope.cancel()

    @Test fun `concurrent first calls on one provider get one id`() = runBlocking {
        val p = provider()
        val ids = (1..32).map { async(Dispatchers.Default) { p.get() } }.awaitAll()
        assertEquals(1, ids.toSet().size)
        assertEquals(1, minted.get())
    }

    @Test fun `two providers on the same store still agree`() = runBlocking {
        val a = provider()
        val b = provider()
        val ids = (1..16).map { i ->
            async(Dispatchers.Default) { if (i % 2 == 0) a.get() else b.get() }
        }.awaitAll()
        assertEquals(1, ids.toSet().size)
        assertEquals(1, minted.get())
    }

    @Test fun `existing does not create an id`() = runBlocking {
        val p = provider()
        assertNull(p.existing())
        assertEquals(0, minted.get())
        val id = p.get()
        assertEquals(id, provider().existing())
    }
}
