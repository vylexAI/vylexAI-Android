package com.vylexai.app.ui.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vylexai.app.data.auth.AuthTokenStore
import com.vylexai.app.data.net.VylexException
import com.vylexai.app.data.wallet.WalletRepository
import com.vylexai.app.data.worker.WorkerStore
import dagger.hilt.android.lifecycle.HiltViewModel
import java.math.BigDecimal
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Drives the metric tiles on Provider + Client dashboards.
 *
 * Live numbers from the coordinator only. Signed out (never signed in, or the token
 * expired) shows a signed-out state with no figures at all — no demo numbers (VYLEX-23).
 */
@HiltViewModel
class DashboardViewModel @Inject constructor(
    private val wallet: WalletRepository,
    private val tokenStore: AuthTokenStore,
    private val workerStore: WorkerStore
) : ViewModel() {

    private val _state = MutableStateFlow(DashboardUiState(kind = DashboardKind.Loading))
    val state: StateFlow<DashboardUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            tokenStore.signedIn.collect { signedIn ->
                if (signedIn) refresh() else _state.value = SIGNED_OUT
            }
        }
        // The worker fetched newer accepted totals (it feeds the Today tile): refresh the
        // other tiles too, so the dashboard never shows two different server snapshots.
        viewModelScope.launch {
            workerStore.state
                .map { it.tally?.lastTasks }
                .distinctUntilChanged()
                .collect { serverTasks ->
                    val shown = _state.value
                    val stale = shown.kind == DashboardKind.Live && serverTasks != shown.tasksCompleted
                    if (serverTasks != null && stale) refresh()
                }
        }
    }

    fun refresh() {
        if (!tokenStore.isAuthenticated()) {
            _state.value = SIGNED_OUT
            return
        }
        _state.update { it.copy(kind = DashboardKind.Loading) }
        viewModelScope.launch {
            runCatching {
                val bal = wallet.balance()
                val stats = wallet.stats()
                bal to stats
            }.onSuccess { (bal, stats) ->
                // Same totals feed the "Today" tile, so tiles and wallet always agree.
                workerStore.recordServerTotals(
                    account = tokenStore.subject(),
                    tasks = stats.tasksCompleted,
                    bsai = BigDecimal(stats.bsaiEarned),
                    today = LocalDate.now().toEpochDay()
                )
                _state.value = DashboardUiState(
                    kind = DashboardKind.Live,
                    bsaiEarned = BigDecimal(stats.bsaiEarned),
                    bsaiSpent = BigDecimal(stats.bsaiSpent),
                    balanceBsai = BigDecimal(bal.balanceBsai),
                    tasksCompleted = stats.tasksCompleted,
                    contributionScore = stats.contributionScore
                )
            }.onFailure { t ->
                _state.value = when (t) {
                    is VylexException.AuthExpired -> SIGNED_OUT
                    else -> DashboardUiState(kind = DashboardKind.Error, message = t.message)
                }
            }
        }
    }

    private companion object {
        val SIGNED_OUT = DashboardUiState(kind = DashboardKind.SignedOut)
    }
}

enum class DashboardKind { Loading, Live, SignedOut, Error }

data class DashboardUiState(
    val kind: DashboardKind,
    val bsaiEarned: BigDecimal = BigDecimal.ZERO,
    val bsaiSpent: BigDecimal = BigDecimal.ZERO,
    val balanceBsai: BigDecimal = BigDecimal.ZERO,
    val tasksCompleted: Int = 0,
    val contributionScore: Int = 0,
    val message: String? = null
)
