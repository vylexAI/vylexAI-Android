package com.vylexai.app.ui.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vylexai.app.data.auth.AuthTokenStore
import com.vylexai.app.data.net.VylexException
import com.vylexai.app.data.wallet.WalletRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import java.math.BigDecimal
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Drives the Wallet screen. Live balances from the coordinator only; signed out shows a
 * signed-out state instead of a simulated balance (VYLEX-23).
 */
@HiltViewModel
class WalletViewModel @Inject constructor(
    private val wallet: WalletRepository,
    private val tokenStore: AuthTokenStore
) : ViewModel() {

    private val _state = MutableStateFlow(WalletUiState(kind = WalletKind.Loading))
    val state: StateFlow<WalletUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            tokenStore.signedIn.collect { signedIn ->
                if (signedIn) refresh() else _state.value = SIGNED_OUT
            }
        }
    }

    fun refresh() {
        if (!tokenStore.isAuthenticated()) {
            _state.value = SIGNED_OUT
            return
        }
        _state.update { it.copy(kind = WalletKind.Loading) }
        viewModelScope.launch {
            runCatching { wallet.balance() }
                .onSuccess { r ->
                    _state.value = WalletUiState(
                        kind = WalletKind.Live,
                        balanceBsai = BigDecimal(r.balanceBsai),
                        totalCredited = BigDecimal(r.totalCreditedBsai),
                        totalDebited = BigDecimal(r.totalDebitedBsai)
                    )
                }
                .onFailure { t ->
                    _state.value = when (t) {
                        is VylexException.AuthExpired -> SIGNED_OUT
                        else -> WalletUiState(kind = WalletKind.Error, message = t.message)
                    }
                }
        }
    }

    private companion object {
        val SIGNED_OUT = WalletUiState(kind = WalletKind.SignedOut)
    }
}

enum class WalletKind { Loading, Live, SignedOut, Error }

data class WalletUiState(
    val kind: WalletKind,
    val balanceBsai: BigDecimal = BigDecimal.ZERO,
    val totalCredited: BigDecimal = BigDecimal.ZERO,
    val totalDebited: BigDecimal = BigDecimal.ZERO,
    val message: String? = null
)
