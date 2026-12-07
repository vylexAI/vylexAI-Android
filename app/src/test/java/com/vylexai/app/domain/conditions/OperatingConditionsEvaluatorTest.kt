package com.vylexai.app.domain.conditions

import com.vylexai.app.domain.device.NetworkType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OperatingConditionsEvaluatorTest {

    private val defaults = OperatingSettings()
    private val keepOnBattery = OperatingSettings(keepComputingOnBattery = true)

    private fun ok(
        plugged: Boolean = true,
        batteryPct: Int? = 80,
        tempC: Float? = 30f,
        thermalSevere: Boolean = false,
        batteryOverheat: Boolean = false,
        network: NetworkType = NetworkType.WIFI
    ) = DeviceConditions(plugged, batteryPct, tempC, thermalSevere, batteryOverheat, network)

    private fun eval(
        c: DeviceConditions,
        s: OperatingSettings = defaults,
        prev: GateState = GateState()
    ) = OperatingConditionsEvaluator.evaluate(c, s, prev)

    /** Runs a sequence of readings through the evaluator, carrying state. */
    private fun run(s: OperatingSettings, vararg readings: DeviceConditions): List<GateDecision> {
        var state = GateState()
        return readings.map { c -> eval(c, s, state).also { state = it.state } }
    }

    // ── Defaults ──────────────────────────────────────────────────────────────

    @Test
    fun `defaults are wifi only and keep-on-battery off`() {
        assertEquals(NetworkPreference.WIFI_ONLY, defaults.networkPreference)
        assertFalse(defaults.keepComputingOnBattery)
    }

    @Test
    fun `plugged, charged, cool, on wifi runs`() {
        val d = eval(ok())
        assertTrue(d.canRun)
        assertNull(d.reason)
        assertTrue(d.state.chargeSession)
    }

    // ── Charging / battery ────────────────────────────────────────────────────

    @Test
    fun `19 percent on charger pauses, 20 percent runs`() {
        val low = eval(ok(batteryPct = 19))
        assertFalse(low.canRun)
        assertEquals(PauseReason.BATTERY_LOW, low.reason)

        assertTrue(eval(ok(batteryPct = 20)).canRun)
    }

    @Test
    fun `not plugged never starts, even with keep-on-battery on`() {
        val d1 = eval(ok(plugged = false), defaults)
        assertEquals(PauseReason.WAITING_FOR_CHARGER, d1.reason)
        val d2 = eval(ok(plugged = false), keepOnBattery)
        assertFalse(d2.canRun)
        assertEquals(PauseReason.WAITING_FOR_CHARGER, d2.reason)
    }

    @Test
    fun `unplug with toggle off pauses`() {
        val (started, unplugged) = run(defaults, ok(plugged = true), ok(plugged = false))
        assertTrue(started.canRun)
        assertFalse(unplugged.canRun)
        assertEquals(PauseReason.WAITING_FOR_CHARGER, unplugged.reason)
    }

    @Test
    fun `unplug with toggle on continues while battery stays at or above 20`() {
        val d = run(
            keepOnBattery,
            ok(plugged = true, batteryPct = 50),
            ok(plugged = false, batteryPct = 49),
            ok(plugged = false, batteryPct = 20),
            ok(plugged = false, batteryPct = 19),
            // Back above 20 % on battery is not enough: a charger is needed to start again.
            ok(plugged = false, batteryPct = 21),
            ok(plugged = true, batteryPct = 21)
        )
        assertTrue(d[0].canRun)
        assertTrue(d[1].canRun)
        assertTrue(d[2].canRun)
        assertFalse(d[3].canRun)
        assertEquals(PauseReason.WAITING_FOR_CHARGER, d[3].reason)
        assertFalse(d[4].canRun)
        assertTrue(d[5].canRun)
    }

    @Test
    fun `charge session survives a temporary pause for another reason`() {
        // Started on charger, then a network drop, then unplug while paused, then Wi-Fi back.
        val d = run(
            keepOnBattery,
            ok(plugged = true),
            ok(plugged = true, network = NetworkType.NONE),
            ok(plugged = false, network = NetworkType.NONE),
            ok(plugged = false, network = NetworkType.WIFI)
        )
        assertTrue(d[0].canRun)
        assertEquals(PauseReason.NO_WIFI, d[1].reason)
        assertEquals(PauseReason.NO_WIFI, d[2].reason)
        assertTrue(d[3].canRun)
    }

    @Test
    fun `turning keep-on-battery off while unplugged pauses`() {
        val started = eval(ok(plugged = true), keepOnBattery)
        val onBattery = eval(ok(plugged = false), keepOnBattery, started.state)
        assertTrue(onBattery.canRun)
        val toggledOff = eval(ok(plugged = false), defaults, onBattery.state)
        assertFalse(toggledOff.canRun)
        assertEquals(PauseReason.WAITING_FOR_CHARGER, toggledOff.reason)
    }

    @Test
    fun `unknown battery level does not block a plugged device`() {
        assertTrue(eval(ok(batteryPct = null)).canRun)
    }

    // ── Temperature hysteresis ────────────────────────────────────────────────

    @Test
    fun `40 degrees pauses, 38 stays paused, 36 resumes`() {
        val d = run(
            defaults,
            ok(tempC = 40.0f),
            ok(tempC = 38f),
            ok(tempC = 36.1f),
            ok(tempC = 36f)
        )
        assertFalse(d[0].canRun)
        assertEquals(PauseReason.BATTERY_TOO_WARM, d[0].reason)
        assertEquals(TempLatch.HOT, d[0].state.tempLatch)
        assertFalse(d[1].canRun)
        assertEquals(PauseReason.BATTERY_TOO_WARM, d[1].reason)
        assertFalse(d[2].canRun)
        assertTrue(d[3].canRun)
        assertEquals(TempLatch.NONE, d[3].state.tempLatch)
    }

    @Test
    fun `39_9 degrees without prior pause runs`() {
        assertTrue(eval(ok(tempC = 39.9f)).canRun)
        assertTrue(eval(ok(tempC = 38f)).canRun)
    }

    @Test
    fun `cold side pauses below 5 and resumes at 5`() {
        val d = run(defaults, ok(tempC = 4.9f), ok(tempC = 5f), ok(tempC = 0f))
        assertFalse(d[0].canRun)
        assertEquals(PauseReason.BATTERY_TOO_COLD, d[0].reason)
        assertTrue(d[1].canRun)
        assertFalse(d[2].canRun)
    }

    @Test
    fun `unknown temperature keeps the previous latch`() {
        val hot = eval(ok(tempC = 41f))
        val unknown = eval(ok(tempC = null), prev = hot.state)
        assertFalse(unknown.canRun)
        assertEquals(PauseReason.BATTERY_TOO_WARM, unknown.reason)
        assertTrue(eval(ok(tempC = null)).canRun)
    }

    @Test
    fun `android thermal severe or battery overheat pauses regardless of temperature`() {
        val severe = eval(ok(tempC = 30f, thermalSevere = true))
        assertFalse(severe.canRun)
        assertEquals(PauseReason.DEVICE_OVERHEATING, severe.reason)
        val overheat = eval(ok(tempC = 30f, batteryOverheat = true))
        assertEquals(PauseReason.DEVICE_OVERHEATING, overheat.reason)
    }

    @Test
    fun `temperature latch still updates while paused for another reason`() {
        // Hot while unplugged → still latched when plugged in at 38 °C.
        val d = run(defaults, ok(plugged = false, tempC = 42f), ok(plugged = true, tempC = 38f))
        assertEquals(PauseReason.BATTERY_TOO_WARM, d[0].reason)
        assertEquals(PauseReason.BATTERY_TOO_WARM, d[1].reason)
    }

    // ── Network modes ─────────────────────────────────────────────────────────

    @Test
    fun `wifi only`() {
        val s = OperatingSettings(networkPreference = NetworkPreference.WIFI_ONLY)
        assertTrue(eval(ok(network = NetworkType.WIFI), s).canRun)
        assertEquals(PauseReason.NO_WIFI, eval(ok(network = NetworkType.CELLULAR), s).reason)
        assertEquals(PauseReason.NO_WIFI, eval(ok(network = NetworkType.NONE), s).reason)
        assertEquals(PauseReason.NO_WIFI, eval(ok(network = NetworkType.OTHER), s).reason)
    }

    @Test
    fun `mobile data only`() {
        val s = OperatingSettings(networkPreference = NetworkPreference.MOBILE_ONLY)
        assertTrue(eval(ok(network = NetworkType.CELLULAR), s).canRun)
        assertEquals(PauseReason.NO_MOBILE_DATA, eval(ok(network = NetworkType.WIFI), s).reason)
        assertEquals(PauseReason.NO_MOBILE_DATA, eval(ok(network = NetworkType.NONE), s).reason)
    }

    @Test
    fun `both networks`() {
        val s = OperatingSettings(networkPreference = NetworkPreference.BOTH)
        assertTrue(eval(ok(network = NetworkType.WIFI), s).canRun)
        assertTrue(eval(ok(network = NetworkType.CELLULAR), s).canRun)
        assertEquals(PauseReason.NO_NETWORK, eval(ok(network = NetworkType.NONE), s).reason)
        assertEquals(PauseReason.NO_NETWORK, eval(ok(network = NetworkType.OTHER), s).reason)
    }

    // ── Reason priority ───────────────────────────────────────────────────────

    @Test
    fun `safety reasons win over charger and network`() {
        val d = eval(ok(plugged = false, tempC = 45f, network = NetworkType.NONE))
        assertEquals(PauseReason.BATTERY_TOO_WARM, d.reason)
        val e = eval(ok(plugged = false, network = NetworkType.NONE))
        assertEquals(PauseReason.WAITING_FOR_CHARGER, e.reason)
    }
}
