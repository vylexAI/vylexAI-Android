package com.vylexai.app.ui.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vylexai.app.data.auth.AuthTokenStore
import com.vylexai.app.data.conditions.OperatingSettingsStore
import com.vylexai.app.domain.conditions.NetworkPreference
import com.vylexai.app.domain.conditions.OperatingSettings
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Persisted provider operating settings shown on the Settings screen. */
@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val store: OperatingSettingsStore,
    tokens: AuthTokenStore
) : ViewModel() {

    /** Drives the "Sign in" row, shown only while signed out (VYLEX-23). */
    val signedIn: StateFlow<Boolean> = tokens.signedIn

    val operating: StateFlow<OperatingSettings> = store.settings.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(SUBSCRIBE_TIMEOUT_MS),
        initialValue = OperatingSettings()
    )

    fun setNetworkPreference(value: NetworkPreference) {
        viewModelScope.launch { store.setNetworkPreference(value) }
    }

    fun setKeepComputingOnBattery(value: Boolean) {
        viewModelScope.launch { store.setKeepComputingOnBattery(value) }
    }

    private companion object {
        const val SUBSCRIBE_TIMEOUT_MS = 5_000L
    }
}
