package com.vylexai.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vylexai.app.ui.components.VylexBackdrop
import com.vylexai.app.ui.navigation.AppStartViewModel
import com.vylexai.app.ui.navigation.Routes
import com.vylexai.app.ui.navigation.VylexNavHost

@Composable
fun VylexApp(openSignIn: Boolean = false, start: AppStartViewModel = hiltViewModel()) {
    val startRoute by start.startRoute.collectAsStateWithLifecycle()
    VylexBackdrop {
        // Blank backdrop for the few ms it takes to read the first-run flag.
        startRoute?.let { route ->
            VylexNavHost(
                startDestination = if (openSignIn) Routes.ProviderDashboard else route,
                openSignIn = openSignIn,
                onOnboarded = start::onOnboarded
            )
        }
    }
}
