package com.vylexai.app.data.conditions

import com.vylexai.app.domain.conditions.DeviceConditions
import com.vylexai.app.domain.conditions.GateDecision
import com.vylexai.app.domain.conditions.GateState
import com.vylexai.app.domain.conditions.OperatingConditionsEvaluator
import com.vylexai.app.domain.conditions.OperatingSettings
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.runningFold

/** A gate decision together with the live readings it was made from. */
data class GateSnapshot(
    val decision: GateDecision,
    val conditions: DeviceConditions
)

/**
 * Feeds live device readings and owner settings through [OperatingConditionsEvaluator],
 * carrying the hysteresis / charge-session state from one reading to the next.
 */
@Singleton
class OperatingGate @Inject constructor(
    private val monitor: DeviceConditionsMonitor,
    private val settingsStore: OperatingSettingsStore
) {
    fun snapshots(): Flow<GateSnapshot> =
        combine(monitor.conditions(), settingsStore.settings, ::Pair)
            .runningFold(null, ::step)
            .filterNotNull()
            .distinctUntilChanged()

    private fun step(
        prev: GateSnapshot?,
        input: Pair<DeviceConditions, OperatingSettings>
    ): GateSnapshot {
        val (conditions, settings) = input
        val decision = OperatingConditionsEvaluator.evaluate(
            conditions = conditions,
            settings = settings,
            previous = prev?.decision?.state ?: GateState()
        )
        return GateSnapshot(decision, conditions)
    }
}
