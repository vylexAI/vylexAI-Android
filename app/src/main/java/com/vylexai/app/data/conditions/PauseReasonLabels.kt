package com.vylexai.app.data.conditions

import androidx.annotation.StringRes
import com.vylexai.app.R
import com.vylexai.app.domain.conditions.PauseReason

/** User-facing label for a pause reason (shared by the notification and the dashboard). */
@get:StringRes
val PauseReason.labelRes: Int
    get() = when (this) {
        PauseReason.DEVICE_OVERHEATING -> R.string.pause_reason_device_overheating
        PauseReason.BATTERY_TOO_WARM -> R.string.pause_reason_battery_too_warm
        PauseReason.BATTERY_TOO_COLD -> R.string.pause_reason_battery_too_cold
        PauseReason.WAITING_FOR_CHARGER -> R.string.pause_reason_waiting_for_charger
        PauseReason.BATTERY_LOW -> R.string.pause_reason_battery_low
        PauseReason.NO_NETWORK -> R.string.pause_reason_no_network
        PauseReason.NO_WIFI -> R.string.pause_reason_no_wifi
        PauseReason.NO_MOBILE_DATA -> R.string.pause_reason_no_mobile_data
    }
