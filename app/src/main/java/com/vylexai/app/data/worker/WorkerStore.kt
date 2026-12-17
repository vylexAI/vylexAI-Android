package com.vylexai.app.data.worker

import android.content.Context
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.vylexai.app.domain.conditions.PauseReason
import com.vylexai.app.domain.earnings.DailyTally
import dagger.hilt.android.qualifiers.ApplicationContext
import java.math.BigDecimal
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.workerDataStore by preferencesDataStore("vylex_worker")

/** Persistent telemetry + toggles shared between the background worker and the UI. */
@Singleton
class WorkerStore @Inject constructor(
    @ApplicationContext private val context: Context
) {
    val state: Flow<WorkerSnapshot> = context.workerDataStore.data.map {
        WorkerSnapshot(
            enabled = it[KEY_ENABLED] ?: false,
            tally = readTally(it),
            lastStartedAt = it[KEY_LAST_STARTED] ?: 0L,
            lastHeartbeatAt = it[KEY_LAST_HEARTBEAT] ?: 0L,
            lastError = it[KEY_LAST_ERROR],
            lastLatencyMs = it[KEY_LAST_LATENCY_MS] ?: 0,
            latencyHistoryMs = it[KEY_LATENCY_HISTORY]
                ?.split(',')
                ?.mapNotNull { v -> v.toIntOrNull() }
                ?: emptyList(),
            pauseReason = it[KEY_PAUSE_REASON]
                ?.let { name -> PauseReason.entries.firstOrNull { r -> r.name == name } },
            activity = it[KEY_ACTIVITY]
                ?.let { name -> WorkerActivity.entries.firstOrNull { a -> a.name == name } }
        )
    }

    suspend fun currentEnabled(): Boolean =
        context.workerDataStore.data.first()[KEY_ENABLED] ?: false

    suspend fun setEnabled(value: Boolean) {
        context.workerDataStore.edit {
            it[KEY_ENABLED] = value
            if (value) it[KEY_LAST_STARTED] = System.currentTimeMillis()
            if (!value) {
                it.remove(KEY_PAUSE_REASON)
                it.remove(KEY_ACTIVITY)
            }
        }
    }

    /** What the running loop is doing right now; `null` = not running. */
    suspend fun setActivity(activity: WorkerActivity?) {
        context.workerDataStore.edit {
            if (activity == null) it.remove(KEY_ACTIVITY) else it[KEY_ACTIVITY] = activity.name
        }
    }

    /** Why the running worker is currently paused by operating conditions; `null` = computing. */
    suspend fun setPauseReason(reason: PauseReason?) {
        context.workerDataStore.edit {
            if (reason == null) it.remove(KEY_PAUSE_REASON) else it[KEY_PAUSE_REASON] = reason.name
        }
    }

    /**
     * A server task ran on this phone and its result was submitted. Only the latency is
     * kept locally; whether it counts (and pays) is the coordinator's call (VYLEX-24).
     */
    suspend fun recordTaskRun(latencyMs: Long) {
        context.workerDataStore.edit {
            it[KEY_LAST_LATENCY_MS] = latencyMs.toInt()
            val current = it[KEY_LATENCY_HISTORY]
                ?.split(',')
                ?.mapNotNull { v -> v.toIntOrNull() }
                ?: emptyList()
            val updated = (listOf(latencyMs.toInt()) + current).take(HISTORY_SIZE)
            it[KEY_LATENCY_HISTORY] = updated.joinToString(",")
            it.remove(KEY_LAST_ERROR)
        }
    }

    /**
     * Latest all-time totals from `/user/stats` (accepted tasks, credited BSAI) for
     * [account], seen on local day [today]. Feeds the "today" figures (VYLEX-24).
     */
    suspend fun recordServerTotals(account: String?, tasks: Int, bsai: BigDecimal, today: Long) {
        context.workerDataStore.edit {
            writeTally(it, DailyTally.next(readTally(it), account, today, tasks, bsai))
            // Simulated counters from <= 0.1.13; never shown again.
            it.remove(LEGACY_TASKS_TODAY)
            it.remove(LEGACY_BSAI_TODAY)
        }
    }

    suspend fun recordHeartbeat() {
        context.workerDataStore.edit {
            it[KEY_LAST_HEARTBEAT] = System.currentTimeMillis()
        }
    }

    suspend fun recordError(message: String) {
        context.workerDataStore.edit { it[KEY_LAST_ERROR] = message }
    }

    /**
     * Marks the "signed out" notification as posted. Returns `true` only for the first call
     * after a sign-in, so the worker and its watchdog post it once (VYLEX-23).
     */
    suspend fun markSignInNotified(): Boolean {
        var first = false
        context.workerDataStore.edit {
            first = it[KEY_SIGN_IN_NOTIFIED] != true
            it[KEY_SIGN_IN_NOTIFIED] = true
        }
        return first
    }

    suspend fun clearSignInNotified() {
        context.workerDataStore.edit { it.remove(KEY_SIGN_IN_NOTIFIED) }
    }

    private fun readTally(p: Preferences): DailyTally? {
        val day = p[KEY_TALLY_DAY] ?: return null
        return DailyTally(
            account = p[KEY_TALLY_ACCOUNT],
            epochDay = day,
            baseTasks = p[KEY_TALLY_BASE_TASKS] ?: 0,
            baseBsai = p[KEY_TALLY_BASE_BSAI]?.toBigDecimalOrNull() ?: BigDecimal.ZERO,
            lastTasks = p[KEY_TALLY_LAST_TASKS] ?: 0,
            lastBsai = p[KEY_TALLY_LAST_BSAI]?.toBigDecimalOrNull() ?: BigDecimal.ZERO
        )
    }

    private fun writeTally(p: MutablePreferences, t: DailyTally) {
        if (t.account == null) p.remove(KEY_TALLY_ACCOUNT) else p[KEY_TALLY_ACCOUNT] = t.account
        p[KEY_TALLY_DAY] = t.epochDay
        p[KEY_TALLY_BASE_TASKS] = t.baseTasks
        p[KEY_TALLY_BASE_BSAI] = t.baseBsai.toPlainString()
        p[KEY_TALLY_LAST_TASKS] = t.lastTasks
        p[KEY_TALLY_LAST_BSAI] = t.lastBsai.toPlainString()
    }

    private companion object {
        const val HISTORY_SIZE = 20
        val KEY_ENABLED = androidx.datastore.preferences.core.booleanPreferencesKey("enabled")
        val LEGACY_TASKS_TODAY = intPreferencesKey("tasks_today")
        val LEGACY_BSAI_TODAY = doublePreferencesKey("bsai_today")
        val KEY_TALLY_ACCOUNT = stringPreferencesKey("tally_account")
        val KEY_TALLY_DAY = longPreferencesKey("tally_epoch_day")
        val KEY_TALLY_BASE_TASKS = intPreferencesKey("tally_base_tasks")
        val KEY_TALLY_BASE_BSAI = stringPreferencesKey("tally_base_bsai")
        val KEY_TALLY_LAST_TASKS = intPreferencesKey("tally_last_tasks")
        val KEY_TALLY_LAST_BSAI = stringPreferencesKey("tally_last_bsai")
        val KEY_LAST_STARTED = longPreferencesKey("last_started")
        val KEY_LAST_HEARTBEAT = longPreferencesKey("last_heartbeat")
        val KEY_LAST_ERROR = stringPreferencesKey("last_error")
        val KEY_LAST_LATENCY_MS = intPreferencesKey("last_latency_ms")
        val KEY_LATENCY_HISTORY = stringPreferencesKey("latency_history")
        val KEY_PAUSE_REASON = stringPreferencesKey("pause_reason")
        val KEY_ACTIVITY = stringPreferencesKey("activity")
        val KEY_SIGN_IN_NOTIFIED = androidx.datastore.preferences.core.booleanPreferencesKey("sign_in_notified")
    }
}

data class WorkerSnapshot(
    val enabled: Boolean,
    /** Server-accepted totals behind the "today" figures; `null` until stats were fetched. */
    val tally: DailyTally?,
    val lastStartedAt: Long,
    val lastHeartbeatAt: Long,
    val lastError: String?,
    val lastLatencyMs: Int,
    val latencyHistoryMs: List<Int>,
    val pauseReason: PauseReason? = null,
    val activity: WorkerActivity? = null
)

/** Loop state shown in the notification and on the dashboard. */
enum class WorkerActivity {
    /** Loop started, first poll not answered yet. */
    STARTING,

    /** The coordinator has no task for us; polling with back-off (VYLEX-25). */
    WAITING_FOR_TASKS,

    /** Running or submitting a server task. */
    WORKING
}
