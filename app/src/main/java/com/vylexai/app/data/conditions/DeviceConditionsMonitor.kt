package com.vylexai.app.data.conditions

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import androidx.core.content.ContextCompat
import com.vylexai.app.domain.conditions.DeviceConditions
import com.vylexai.app.domain.device.NetworkType
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Live battery / network / thermal readings for the provider gate.
 *
 * Event-driven, no polling:
 *  • ACTION_BATTERY_CHANGED (sticky) + ACTION_POWER_CONNECTED/DISCONNECTED
 *  • ConnectivityManager default-network callback
 *  • PowerManager thermal-status listener (API 29+)
 */
@Singleton
class DeviceConditionsMonitor @Inject constructor(
    @ApplicationContext private val context: Context
) {

    fun conditions(): Flow<DeviceConditions> = callbackFlow {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val pm = context.getSystemService(PowerManager::class.java)

        var battery = readBattery(stickyBatteryIntent())
        var network = cm?.let { currentNetwork(it) } ?: NetworkType.NONE
        var thermalSevere = pm?.let { isThermalSevere(it) } ?: false

        fun emit() {
            trySend(
                DeviceConditions(
                    plugged = battery.plugged,
                    batteryPct = battery.pct,
                    tempC = battery.tempC,
                    thermalSevere = thermalSevere,
                    batteryOverheat = battery.overheat,
                    network = network
                )
            )
        }

        val batteryReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                battery = if (intent.action == Intent.ACTION_BATTERY_CHANGED) {
                    readBattery(intent)
                } else {
                    // Power connected/disconnected: refresh from the sticky battery intent.
                    readBattery(stickyBatteryIntent())
                }
                emit()
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        ContextCompat.registerReceiver(
            context,
            batteryReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )

        val networkCallback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(net: Network, caps: NetworkCapabilities) {
                network = typeOf(caps)
                emit()
            }

            override fun onLost(net: Network) {
                // A replacement default network (if any) arrives via onCapabilitiesChanged.
                network = NetworkType.NONE
                emit()
            }
        }
        runCatching { cm?.registerDefaultNetworkCallback(networkCallback) }

        val thermalListener: Any? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && pm != null) {
            PowerManager.OnThermalStatusChangedListener { status ->
                thermalSevere = status >= PowerManager.THERMAL_STATUS_SEVERE
                emit()
            }.also { pm.addThermalStatusListener(ContextCompat.getMainExecutor(context), it) }
        } else {
            null
        }

        emit()

        awaitClose {
            runCatching { context.unregisterReceiver(batteryReceiver) }
            runCatching { cm?.unregisterNetworkCallback(networkCallback) }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && pm != null && thermalListener != null) {
                runCatching {
                    pm.removeThermalStatusListener(
                        thermalListener as PowerManager.OnThermalStatusChangedListener
                    )
                }
            }
        }
    }
        .conflate()
        .distinctUntilChanged()

    private fun stickyBatteryIntent(): Intent? = ContextCompat.registerReceiver(
        context,
        null,
        IntentFilter(Intent.ACTION_BATTERY_CHANGED),
        ContextCompat.RECEIVER_NOT_EXPORTED
    )

    private data class BatteryReading(
        val plugged: Boolean,
        val pct: Int?,
        val tempC: Float?,
        val overheat: Boolean
    )

    private fun readBattery(intent: Intent?): BatteryReading {
        if (intent == null) {
            return BatteryReading(plugged = false, pct = null, tempC = null, overheat = false)
        }
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        val tempTenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
        val health = intent.getIntExtra(
            BatteryManager.EXTRA_HEALTH,
            BatteryManager.BATTERY_HEALTH_UNKNOWN
        )
        val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        return BatteryReading(
            plugged = plugged,
            pct = if (level >= 0 && scale > 0) level * PERCENT_100 / scale else null,
            tempC = if (tempTenths != Int.MIN_VALUE) tempTenths / TENTHS_PER_DEGREE else null,
            overheat = health == BatteryManager.BATTERY_HEALTH_OVERHEAT
        )
    }

    private fun currentNetwork(cm: ConnectivityManager): NetworkType {
        val caps = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) } ?: return NetworkType.NONE
        return typeOf(caps)
    }

    private fun typeOf(caps: NetworkCapabilities): NetworkType = when {
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> NetworkType.WIFI
        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> NetworkType.CELLULAR
        else -> NetworkType.OTHER
    }

    private fun isThermalSevere(pm: PowerManager): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            pm.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE

    private companion object {
        const val PERCENT_100 = 100
        const val TENTHS_PER_DEGREE = 10f
    }
}
