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
import com.vylexai.app.ui.screens.DeviceScanScreen
import com.vylexai.app.ui.screens.OnboardingScreen
import com.vylexai.app.ui.screens.ProviderDashboardScreen
import com.vylexai.app.ui.screens.SettingsScreen
import com.vylexai.app.ui.screens.SplashScreen
import com.vylexai.app.ui.screens.WalletScreen
import com.vylexai.app.ui.screens.WorkerStatusScreen

/**
 * First run: splash → onboarding → register → device scan → dashboard.
 * Every later cold start opens on the dashboard ([AppStartViewModel]).
 *
 * The demo mode and the Client mode (mode select, client dashboard, task create) are not
 * reachable any more: they never reached the coordinator (VYLEX-29). The screens are kept
 * for when client jobs are real.
 */
@Composable
fun VylexNavHost(
    startDestination: String,
    navController: NavHostController = rememberNavController(),
    openSignIn: Boolean = false,
    onOnboarded: () -> Unit = {}
) {
    val signIn = { navController.navigate(Routes.SignIn) { launchSingleTop = true } }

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
                navController.navigate(Routes.Register) {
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
            AuthScreen(onAuthenticated = {
                // Signing in again from the dashboard / settings / notification: go back.
                // First run (nothing underneath): carry on to the device scan.
                if (navController.previousBackStackEntry != null) {
                    navController.popBackStack()
                } else {
                    navController.navigate(Routes.DeviceScan) {
                        popUpTo(Routes.Auth) { inclusive = true }
                    }
                }
            })
        }
        composable(Routes.DeviceScan) {
            DeviceScanScreen(onDone = {
                onOnboarded()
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
