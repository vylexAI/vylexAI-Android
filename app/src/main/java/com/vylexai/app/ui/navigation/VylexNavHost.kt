package com.vylexai.app.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.vylexai.app.ui.screens.AuthScreen
import com.vylexai.app.ui.screens.ClientDashboardScreen
import com.vylexai.app.ui.screens.DeviceScanScreen
import com.vylexai.app.ui.screens.ModeSelectScreen
import com.vylexai.app.ui.screens.OnboardingScreen
import com.vylexai.app.ui.screens.ProviderDashboardScreen
import com.vylexai.app.ui.screens.SettingsScreen
import com.vylexai.app.ui.screens.SplashScreen
import com.vylexai.app.ui.screens.TaskCreateScreen
import com.vylexai.app.ui.screens.WalletScreen
import com.vylexai.app.ui.screens.WorkerStatusScreen

@Composable
fun VylexNavHost(
    navController: NavHostController = rememberNavController(),
    openSignIn: Boolean = false
) {
    val signIn = { navController.navigate(Routes.SignIn) { launchSingleTop = true } }
    val startDestination = if (openSignIn) Routes.ProviderDashboard else Routes.Splash

    NavHost(navController = navController, startDestination = startDestination) {
        composable(Routes.Splash) {
            SplashScreen(onDone = {
                navController.navigate(Routes.Onboarding) {
                    popUpTo(Routes.Splash) { inclusive = true }
                }
            })
        }
        composable(Routes.Onboarding) {
            OnboardingScreen(onFinish = {
                navController.navigate(Routes.Auth) {
                    popUpTo(Routes.Onboarding) { inclusive = true }
                }
            })
        }
        composable(
            route = Routes.Auth,
            arguments = listOf(
                navArgument(AUTH_MODE_ARG) {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                }
            )
        ) {
            val afterAuth: () -> Unit = {
                // Signing in again from the dashboard / settings / notification: go back.
                // First run (nothing underneath): carry on into the app.
                if (navController.previousBackStackEntry != null) {
                    navController.popBackStack()
                } else {
                    navController.navigate(Routes.ModeSelect) {
                        popUpTo(Routes.Auth) { inclusive = true }
                    }
                }
            }
            AuthScreen(
                onAuthenticated = afterAuth,
                onSkipDemo = afterAuth
            )
        }
        composable(Routes.ModeSelect) {
            ModeSelectScreen(onSelect = { mode ->
                val next = when (mode) {
                    Mode.Provider -> Routes.DeviceScan
                    Mode.Client -> Routes.ClientDashboard
                }
                navController.navigate(next)
            })
        }
        composable(Routes.DeviceScan) {
            DeviceScanScreen(onDone = {
                navController.navigate(Routes.ProviderDashboard) {
                    popUpTo(Routes.DeviceScan) { inclusive = true }
                }
            })
        }
        composable(Routes.ProviderDashboard) {
            ProviderDashboardScreen(
                onOpenWorker = { navController.navigate(Routes.WorkerStatus) },
                onOpenWallet = { navController.navigate(Routes.Wallet) },
                onOpenDevice = { navController.navigate(Routes.DeviceState) },
                onOpenSettings = { navController.navigate(Routes.Settings) },
                onSignIn = signIn
            )
        }
        composable(Routes.ClientDashboard) {
            ClientDashboardScreen(
                onNewTask = { navController.navigate(Routes.TaskCreate) },
                onOpenWallet = { navController.navigate(Routes.Wallet) },
                onOpenSettings = { navController.navigate(Routes.Settings) }
            )
        }
        composable(Routes.TaskCreate) {
            TaskCreateScreen(onBack = { navController.popBackStack() })
        }
        composable(Routes.WorkerStatus) {
            WorkerStatusScreen(onBack = { navController.popBackStack() })
        }
        composable(Routes.Wallet) {
            WalletScreen(onBack = { navController.popBackStack() }, onSignIn = signIn)
        }
        composable(Routes.Settings) {
            SettingsScreen(onBack = { navController.popBackStack() }, onSignIn = signIn)
        }
        composable(Routes.DeviceState) {
            // Reuse the real-data DeviceScanScreen here (it pulls live values
            // from AndroidDeviceScanner). DeviceStateScreen with hardcoded
            // mock specs is intentionally not wired into navigation anymore.
            DeviceScanScreen(onDone = { navController.popBackStack() })
        }
    }

    LaunchedEffect(openSignIn) {
        if (openSignIn) signIn()
    }
}
