package com.vylexai.app.data.conditions

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.vylexai.app.domain.conditions.NetworkPreference
import com.vylexai.app.domain.conditions.OperatingSettings
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

private val Context.operatingSettingsDataStore by preferencesDataStore("vylex_operating_settings")

/** Owner choices for provider-mode operating conditions (network + battery behaviour). */
@Singleton
class OperatingSettingsStore @Inject constructor(
    @ApplicationContext private val context: Context
) {
    val settings: Flow<OperatingSettings> = context.operatingSettingsDataStore.data
        .map {
            OperatingSettings(
                networkPreference = it[KEY_NETWORK]
                    ?.let { name -> NetworkPreference.entries.firstOrNull { p -> p.name == name } }
                    ?: NetworkPreference.WIFI_ONLY,
                keepComputingOnBattery = it[KEY_KEEP_ON_BATTERY] ?: false
            )
        }
        .distinctUntilChanged()

    suspend fun setNetworkPreference(value: NetworkPreference) {
        context.operatingSettingsDataStore.edit { it[KEY_NETWORK] = value.name }
    }

    suspend fun setKeepComputingOnBattery(value: Boolean) {
        context.operatingSettingsDataStore.edit { it[KEY_KEEP_ON_BATTERY] = value }
    }

    private companion object {
        val KEY_NETWORK = stringPreferencesKey("network_preference")
        val KEY_KEEP_ON_BATTERY = booleanPreferencesKey("keep_computing_on_battery")
    }
}
