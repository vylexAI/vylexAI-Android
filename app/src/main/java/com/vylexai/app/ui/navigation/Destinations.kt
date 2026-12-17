package com.vylexai.app.ui.navigation

object Routes {
    const val Splash = "splash"
    const val Onboarding = "onboarding"
    const val Auth = "auth?$AUTH_MODE_ARG={$AUTH_MODE_ARG}"
    const val ModeSelect = "mode_select"
    const val DeviceScan = "device_scan"
    const val ProviderDashboard = "provider_dashboard"
    const val ClientDashboard = "client_dashboard"
    const val TaskCreate = "task_create"
    const val WorkerStatus = "worker_status"
    const val Wallet = "wallet"
    const val Settings = "settings"
    const val DeviceState = "device_state"

    /** Auth screen opened in sign-in mode: expired session, Settings row, notification. */
    const val SignIn = "auth?$AUTH_MODE_ARG=$AUTH_MODE_LOGIN"

    /** Auth screen on first run: new users create an account (VYLEX-29). */
    const val Register = "auth?$AUTH_MODE_ARG=$AUTH_MODE_REGISTER"
}

const val AUTH_MODE_ARG = "mode"
const val AUTH_MODE_LOGIN = "login"
const val AUTH_MODE_REGISTER = "register"

enum class Mode { Provider, Client }
