package com.vylexai.app.ui.navigation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vylexai.app.data.app.FirstRunStore
import com.vylexai.app.data.auth.AuthTokenStore
import com.vylexai.app.data.worker.DeviceIdProvider
import com.vylexai.app.data.worker.WorkerController
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Picks where a cold start lands (VYLEX-29): splash → onboarding → register → device scan
 * only on the very first run; everyone else goes straight to the dashboard, which shows
 * the signed-out state with a Sign in button when needed.
 */
@HiltViewModel
class AppStartViewModel @Inject constructor(
    private val firstRun: FirstRunStore,
    private val tokens: AuthTokenStore,
    private val deviceIds: DeviceIdProvider,
    private val controller: WorkerController
) : ViewModel() {

    private val _startRoute = MutableStateFlow<String?>(null)

    /** `null` until decided; then [Routes.Splash] (first run) or [Routes.ProviderDashboard]. */
    val startRoute: StateFlow<String?> = _startRoute.asStateFlow()

    init {
        viewModelScope.launch {
            // Installs upgraded from <= 0.1.13 never stored the flag: a token or a device ID
            // means the user has been through onboarding before.
            val returning = firstRun.isOnboarded() ||
                tokens.isAuthenticated() ||
                deviceIds.existing() != null
            if (returning) firstRun.markOnboarded()
            _startRoute.value = if (returning) Routes.ProviderDashboard else Routes.Splash
            // Switch still on (e.g. after a reboot or an OEM kill): re-arm the one loop.
            controller.resumeIfEnabled()
        }
    }

    fun onOnboarded() {
        viewModelScope.launch { firstRun.markOnboarded() }
    }
}
