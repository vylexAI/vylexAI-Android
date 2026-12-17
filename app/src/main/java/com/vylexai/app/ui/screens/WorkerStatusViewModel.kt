package com.vylexai.app.ui.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vylexai.app.data.auth.AuthTokenStore
import com.vylexai.app.data.worker.WorkerActivity
import com.vylexai.app.data.worker.WorkerController
import com.vylexai.app.data.worker.WorkerStore
import com.vylexai.app.domain.earnings.localEpochDays
import dagger.hilt.android.lifecycle.HiltViewModel
import java.math.BigDecimal
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Surfaces the live state of the real [com.vylexai.app.data.worker.VylexProviderWorker]
 * (persisted via [WorkerStore]). Counts are the coordinator's accepted totals for today,
 * the same source as the dashboard and wallet (VYLEX-24).
 */
@HiltViewModel
class WorkerStatusViewModel @Inject constructor(
    store: WorkerStore,
    tokens: AuthTokenStore,
    private val controller: WorkerController
) : ViewModel() {

    val state: StateFlow<WorkerUiState> =
        combine(store.state, tokens.signedIn, localEpochDays()) { s, signedIn, today ->
            WorkerUiState(
                isRunning = s.enabled && signedIn,
                signedIn = signedIn,
                waitingForTasks = s.activity == WorkerActivity.WAITING_FOR_TASKS && s.pauseReason == null,
                latencyHistoryMs = s.latencyHistoryMs,
                lastLatencyMs = s.lastLatencyMs,
                acceptedToday = s.tally?.todayTasks(today) ?: 0,
                bsaiToday = s.tally?.todayBsai(today) ?: BigDecimal.ZERO,
                error = s.lastError
            )
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(SUBSCRIBE_TIMEOUT_MS),
            initialValue = WorkerUiState()
        )

    fun start() {
        viewModelScope.launch { controller.start() }
    }

    fun pause() {
        viewModelScope.launch { controller.stop() }
    }

    private companion object {
        const val SUBSCRIBE_TIMEOUT_MS = 5_000L
    }
}

data class WorkerUiState(
    val isRunning: Boolean = false,
    val signedIn: Boolean = true,
    val waitingForTasks: Boolean = false,
    val latencyHistoryMs: List<Int> = emptyList(),
    val lastLatencyMs: Int = 0,
    val acceptedToday: Int = 0,
    val bsaiToday: BigDecimal = BigDecimal.ZERO,
    val error: String? = null
)
