package com.vylexai.app.ui.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vylexai.app.data.worker.WorkerActivity
import com.vylexai.app.data.worker.WorkerController
import com.vylexai.app.data.worker.WorkerStore
import com.vylexai.app.domain.conditions.PauseReason
import com.vylexai.app.domain.earnings.localEpochDays
import dagger.hilt.android.lifecycle.HiltViewModel
import java.math.BigDecimal
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@HiltViewModel
class ProviderWorkerViewModel @Inject constructor(
    private val controller: WorkerController,
    store: WorkerStore
) : ViewModel() {

    /** Worker state plus today's server-accepted figures; "today" rolls over at local midnight. */
    val state: StateFlow<ProviderWorkerUiState> =
        combine(store.state, localEpochDays()) { s, today ->
            ProviderWorkerUiState(
                enabled = s.enabled,
                pauseReason = s.pauseReason,
                activity = s.activity,
                acceptedToday = s.tally?.todayTasks(today) ?: 0,
                bsaiToday = s.tally?.todayBsai(today) ?: BigDecimal.ZERO
            )
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(SUBSCRIBE_TIMEOUT_MS),
            initialValue = ProviderWorkerUiState()
        )

    fun setActive(active: Boolean) {
        viewModelScope.launch { if (active) controller.start() else controller.stop() }
    }

    private companion object {
        const val SUBSCRIBE_TIMEOUT_MS = 5_000L
    }
}

data class ProviderWorkerUiState(
    val enabled: Boolean = false,
    val pauseReason: PauseReason? = null,
    val activity: WorkerActivity? = null,
    /** Tasks the coordinator accepted today for this account (VYLEX-24). */
    val acceptedToday: Int = 0,
    val bsaiToday: BigDecimal = BigDecimal.ZERO
)
