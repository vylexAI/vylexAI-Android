package com.vylexai.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import com.vylexai.app.ui.VylexApp
import com.vylexai.app.ui.theme.VylexTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    // Tester opt-in: the worker and "signed out" notifications only show if granted.
    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        maybeRequestNotificationPermission()
        // Opened from the "signed out" notification (VYLEX-23). Only on a fresh start, so a
        // rotation doesn't push the sign-in screen a second time.
        val openSignIn = savedInstanceState == null && intent?.action == ACTION_SIGN_IN
        setContent {
            Root(openSignIn)
        }
    }

    private fun maybeRequestNotificationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    companion object {
        const val ACTION_SIGN_IN = "com.vylexai.app.action.SIGN_IN"
    }
}

@Composable
private fun Root(openSignIn: Boolean) {
    VylexTheme {
        Surface(modifier = Modifier.fillMaxSize()) {
            VylexApp(openSignIn = openSignIn)
        }
    }
}
