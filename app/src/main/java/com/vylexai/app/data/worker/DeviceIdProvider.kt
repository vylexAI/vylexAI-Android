package com.vylexai.app.data.worker

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private val Context.deviceIdDataStore by preferencesDataStore("vylex_device")
private val DEVICE_ID_KEY = stringPreferencesKey("device_id")

/**
 * Stable, install-scoped device identifier. Regenerates on uninstall.
 *
 * Creation is atomic (VYLEX-33): the "create if missing" step runs inside one DataStore
 * transaction, so concurrent first calls (two worker invocations racing on first start used
 * to mint two UUIDs and register twin device rows) all end up with the same ID.
 */
@Singleton
class DeviceIdProvider internal constructor(
    private val dataStore: DataStore<Preferences>,
    private val newId: () -> String
) {
    @Inject
    constructor(@ApplicationContext context: Context) :
        this(context.deviceIdDataStore, { UUID.randomUUID().toString() })

    private val mutex = Mutex()

    @Volatile
    private var cached: String? = null

    suspend fun get(): String = cached ?: mutex.withLock {
        cached ?: create().also { cached = it }
    }

    /** The ID if one was created before, without creating one. */
    suspend fun existing(): String? =
        cached ?: dataStore.data.first()[DEVICE_ID_KEY]?.takeIf { it.isNotBlank() }

    private suspend fun create(): String {
        val prefs = dataStore.edit { p ->
            if (p[DEVICE_ID_KEY].isNullOrBlank()) p[DEVICE_ID_KEY] = newId()
        }
        return checkNotNull(prefs[DEVICE_ID_KEY])
    }
}
