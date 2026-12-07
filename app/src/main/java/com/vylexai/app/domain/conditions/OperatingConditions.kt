package com.vylexai.app.domain.conditions

import com.vylexai.app.domain.device.NetworkType

/** Which network(s) the owner allows provider mode to compute on. */
enum class NetworkPreference { WIFI_ONLY, MOBILE_ONLY, BOTH }

/** Owner-controlled operating settings (persisted in Settings). */
data class OperatingSettings(
    val networkPreference: NetworkPreference = NetworkPreference.WIFI_ONLY,
    /** After unplugging, keep computing while battery stays >= the minimum. Default OFF. */
    val keepComputingOnBattery: Boolean = false
)

/** Live device readings. `null` means the platform didn't report a value. */
data class DeviceConditions(
    val plugged: Boolean,
    val batteryPct: Int?,
    val tempC: Float?,
    /** PowerManager thermal status >= THERMAL_STATUS_SEVERE (API 29+). */
    val thermalSevere: Boolean,
    /** BatteryManager.BATTERY_HEALTH_OVERHEAT. */
    val batteryOverheat: Boolean,
    val network: NetworkType
)

/** Why computing is paused. Ordered by display priority (safety first). */
enum class PauseReason {
    DEVICE_OVERHEATING,
    BATTERY_TOO_WARM,
    BATTERY_TOO_COLD,
    WAITING_FOR_CHARGER,
    BATTERY_LOW,
    NO_NETWORK,
    NO_WIFI,
    NO_MOBILE_DATA
}

/** Temperature hysteresis latch carried between evaluations. */
enum class TempLatch { NONE, HOT, COLD }

/** State the evaluator carries from one evaluation to the next. */
data class GateState(
    val tempLatch: TempLatch = TempLatch.NONE,
    /**
     * True once computing was allowed to start on a charger (plugged + battery >= minimum).
     * Survives an unplug only when [OperatingSettings.keepComputingOnBattery] is on and the
     * battery stays >= minimum; otherwise a charger is needed again.
     */
    val chargeSession: Boolean = false
)

data class GateDecision(
    val canRun: Boolean,
    val reason: PauseReason?,
    val state: GateState
)

/**
 * Pure, side-effect-free gate for provider mode.
 *
 * Rules (product owner, 2026-12):
 *  1. Start only on a charger with battery >= 20 %. After unplugging, continue while
 *     battery >= 20 % only if "Keep computing on battery" is on; otherwise pause.
 *  2. Network must match the owner's choice (Wi-Fi only by default).
 *  3. Battery temperature: pause at >= 40 °C or < 5 °C. After a hot pause, resume only
 *     at <= 36 °C; after a cold pause, resume at >= 5 °C. Always pause while Android
 *     reports overheating.
 */
object OperatingConditionsEvaluator {
    const val MIN_BATTERY_PCT = 20
    const val HOT_PAUSE_C = 40f
    const val HOT_RESUME_C = 36f
    const val COLD_PAUSE_C = 5f

    fun evaluate(
        conditions: DeviceConditions,
        settings: OperatingSettings,
        previous: GateState = GateState()
    ): GateDecision {
        val tempLatch = nextTempLatch(conditions.tempC, previous.tempLatch)
        val batteryOk = conditions.batteryPct?.let { it >= MIN_BATTERY_PCT } ?: true
        val chargeSession = if (conditions.plugged) {
            batteryOk
        } else {
            previous.chargeSession && settings.keepComputingOnBattery && batteryOk
        }
        val state = GateState(tempLatch = tempLatch, chargeSession = chargeSession)

        val reason = when {
            conditions.thermalSevere || conditions.batteryOverheat -> PauseReason.DEVICE_OVERHEATING
            tempLatch == TempLatch.HOT -> PauseReason.BATTERY_TOO_WARM
            tempLatch == TempLatch.COLD -> PauseReason.BATTERY_TOO_COLD
            !chargeSession && conditions.plugged -> PauseReason.BATTERY_LOW
            !chargeSession -> PauseReason.WAITING_FOR_CHARGER
            else -> networkReason(conditions.network, settings.networkPreference)
        }
        return GateDecision(canRun = reason == null, reason = reason, state = state)
    }

    internal fun nextTempLatch(tempC: Float?, previous: TempLatch): TempLatch {
        // Unknown temperature: keep whatever we last decided rather than flapping.
        if (tempC == null) return previous
        return when {
            tempC >= HOT_PAUSE_C -> TempLatch.HOT
            tempC < COLD_PAUSE_C -> TempLatch.COLD
            previous == TempLatch.HOT && tempC > HOT_RESUME_C -> TempLatch.HOT
            else -> TempLatch.NONE
        }
    }

    internal fun networkReason(network: NetworkType, pref: NetworkPreference): PauseReason? {
        val wifi = network == NetworkType.WIFI
        val mobile = network == NetworkType.CELLULAR
        return when (pref) {
            NetworkPreference.WIFI_ONLY -> if (wifi) null else PauseReason.NO_WIFI
            NetworkPreference.MOBILE_ONLY -> if (mobile) null else PauseReason.NO_MOBILE_DATA
            NetworkPreference.BOTH -> if (wifi || mobile) null else PauseReason.NO_NETWORK
        }
    }
}
