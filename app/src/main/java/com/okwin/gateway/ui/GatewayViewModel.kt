package com.okwin.gateway.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.okwin.gateway.data.GatewayRepository
import com.okwin.gateway.data.GatewayRestClient
import com.okwin.gateway.data.GatewaySessionStore
import com.okwin.gateway.model.AdminSecurityPolicy
import com.okwin.gateway.model.GatewayAlertRecord
import com.okwin.gateway.model.GatewayConfig
import com.okwin.gateway.model.GatewayOrder
import com.okwin.gateway.model.GatewayPayout
import com.okwin.gateway.model.GatewaySession
import com.okwin.gateway.model.GatewayStats
import com.okwin.gateway.model.MerchantVaultSummary
import com.okwin.gateway.model.PayoutAccount
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class GatewayTab { ORDERS, VAULT, ALERTS, SETTINGS }

data class GatewayUiState(
  val isBootstrapping: Boolean = true,
  val session: GatewaySession? = null,
  val config: GatewayConfig = GatewayConfig(),
  val stats: GatewayStats = GatewayStats(),
  val orders: List<GatewayOrder> = emptyList(),
  val alerts: List<GatewayAlertRecord> = emptyList(),
  val vault: MerchantVaultSummary = MerchantVaultSummary(),
  val payoutAccounts: List<PayoutAccount> = emptyList(),
  val payouts: List<GatewayPayout> = emptyList(),
  val pendingUpiSettlementUri: String? = null,
  val selectedTab: GatewayTab = GatewayTab.ORDERS,
  val isBusy: Boolean = false,
  val bannerMessage: String? = null,
  val bannerIsError: Boolean = false,
  val googleWebClientId: String = "",
  val pendingOfflineAlerts: Int = 0,
)

class GatewayViewModel(application: Application) : AndroidViewModel(application) {
  private val repository =
    GatewayRepository(
      rest = GatewayRestClient(application),
      store = GatewaySessionStore(application),
    )

  private val _uiState = MutableStateFlow(GatewayUiState())
  val uiState: StateFlow<GatewayUiState> = _uiState.asStateFlow()

  init {
    bootstrap()
  }

  private fun bootstrap() {
    viewModelScope.launch {
      val cfg = repository.loadConfig()
      val session = repository.restoreValidSession()
      val webClientId = repository.fetchGoogleWebClientId()
      if (session != null) {
        runCatching { repository.flushPendingAlerts() }
      }
      _uiState.update {
        it.copy(
          isBootstrapping = false,
          session = session,
          config = cfg,
          googleWebClientId = webClientId,
          pendingOfflineAlerts = repository.getPendingAlertCount(),
        )
      }
      if (session != null) {
        refreshDashboard(silent = true)
      }
    }
  }

  fun selectTab(tab: GatewayTab) {
    _uiState.update { it.copy(selectedTab = tab) }
  }

  fun dismissBanner() {
    _uiState.update { it.copy(bannerMessage = null) }
  }

  fun signInAdmin(email: String, password: String) {
    val cleanEmail = AdminSecurityPolicy.normalizeEmail(email)
    if (!AdminSecurityPolicy.isAuthorizedAdminEmail(cleanEmail)) {
      showBanner(
        "Access denied: Only admin email ${AdminSecurityPolicy.ALLOWED_ADMIN_EMAIL} is allowed.",
        isError = true,
      )
      return
    }
    if (password.length < 6) {
      showBanner("Enter your admin password (6+ characters).", isError = true)
      return
    }
    viewModelScope.launch {
      _uiState.update { it.copy(isBusy = true, bannerMessage = null) }
      runCatching { repository.signInAdmin(cleanEmail, password) }
        .onSuccess { session ->
          _uiState.update { it.copy(isBusy = false, session = session) }
          showBanner("Signed in securely as ${session.email}", isError = false)
          refreshDashboard(silent = true)
        }
        .onFailure { err ->
          _uiState.update { it.copy(isBusy = false) }
          showBanner(err.message ?: "Admin login failed.", isError = true)
        }
    }
  }

  fun signInAdminWithGoogleToken(googleIdToken: String) {
    if (googleIdToken.isBlank()) {
      showBanner("Google credential missing.", isError = true)
      return
    }
    viewModelScope.launch {
      _uiState.update { it.copy(isBusy = true, bannerMessage = null) }
      runCatching { repository.signInAdminWithGoogleToken(googleIdToken) }
        .onSuccess { session ->
          _uiState.update { it.copy(isBusy = false, session = session) }
          showBanner("Signed in securely with Google (${session.email})", isError = false)
          refreshDashboard(silent = true)
        }
        .onFailure { err ->
          _uiState.update { it.copy(isBusy = false) }
          showBanner(err.message ?: "Google admin sign-in failed.", isError = true)
        }
    }
  }

  fun reportAuthError(message: String) {
    showBanner(message, isError = true)
  }

  fun showBannerMessage(message: String, isError: Boolean) {
    showBanner(message, isError = isError)
  }

  fun sendPasswordReset(email: String) {
    val cleanEmail = AdminSecurityPolicy.normalizeEmail(email)
    if (!AdminSecurityPolicy.isAuthorizedAdminEmail(cleanEmail)) {
      showBanner(
        "Password reset is locked to admin email ${AdminSecurityPolicy.ALLOWED_ADMIN_EMAIL}.",
        isError = true,
      )
      return
    }
    viewModelScope.launch {
      _uiState.update { it.copy(isBusy = true) }
      runCatching { repository.sendPasswordReset(cleanEmail) }
        .onSuccess {
          _uiState.update { it.copy(isBusy = false) }
          showBanner(
            "Password reset link sent to $cleanEmail. Check Inbox or Spam folder.",
            isError = false,
          )
        }
        .onFailure { err ->
          _uiState.update { it.copy(isBusy = false) }
          showBanner(err.message ?: "Failed to send password reset email.", isError = true)
        }
    }
  }

  fun saveConfig(
    baseUrl: String,
    hmacSecret: String,
    autoVerifyEnabled: Boolean,
    upiId: String = _uiState.value.config.upiId,
    gatewayEnabled: Boolean = _uiState.value.config.gatewayEnabled,
  ) {
    viewModelScope.launch {
      _uiState.update { it.copy(isBusy = true) }
      val next =
        GatewayConfig(
          gatewayBaseUrl = baseUrl.trim().trimEnd('/'),
          hmacSecret = hmacSecret.trim(),
          autoVerifyEnabled = autoVerifyEnabled,
          upiId = upiId.trim(),
          gatewayEnabled = gatewayEnabled,
        )
      runCatching { repository.saveAndSyncConfig(next) }
        .onSuccess {
          _uiState.update { it.copy(isBusy = false, config = next) }
          showBanner("Settings encrypted & synced with Okwin eSports app.", isError = false)
          if (next.gatewayBaseUrl.isNotBlank()) {
            refreshDashboard(silent = true)
          }
        }
        .onFailure { err ->
          _uiState.update { it.copy(isBusy = false) }
          showBanner(err.message ?: "Invalid configuration.", isError = true)
        }
    }
  }

  fun refreshDashboard(silent: Boolean = false) {
    viewModelScope.launch {
      if (!silent) _uiState.update { it.copy(isBusy = true) }
      runCatching { repository.flushPendingAlerts() }
      runCatching { repository.fetchDashboard() }
        .onSuccess { bundle ->
          _uiState.update {
            it.copy(
              isBusy = false,
              stats = bundle.stats,
              orders = bundle.orders,
              alerts = bundle.alerts,
              vault = bundle.vaultBundle.vault,
              payoutAccounts = bundle.vaultBundle.payoutAccounts,
              payouts = bundle.vaultBundle.payouts,
              pendingOfflineAlerts = repository.getPendingAlertCount(),
            )
          }
          if (!silent) showBanner("Synced live gateway orders & vault.", isError = false)
        }
        .onFailure { err ->
          _uiState.update {
            it.copy(
              isBusy = false,
              pendingOfflineAlerts = repository.getPendingAlertCount(),
            )
          }
          if (!silent) showBanner(err.message ?: "Unable to sync gateway server.", isError = true)
        }
    }
  }

  fun syncOfflineAlerts() {
    viewModelScope.launch {
      _uiState.update { it.copy(isBusy = true) }
      val flushed = runCatching { repository.flushPendingAlerts() }.getOrDefault(0)
      val left = repository.getPendingAlertCount()
      _uiState.update { it.copy(isBusy = false, pendingOfflineAlerts = left) }
      if (flushed > 0) {
        showBanner("Synced $flushed queued offline alert(s) to gateway server.", isError = false)
        refreshDashboard(silent = true)
      } else if (left == 0) {
        showBanner("All UPI alerts are already synced.", isError = false)
      } else {
        showBanner("$left alert(s) waiting for internet/server connection.", isError = true)
      }
    }
  }

  fun savePayoutAccount(
    type: String,
    label: String,
    upiId: String,
    holderName: String,
    bankName: String,
    accountNumber: String,
    ifsc: String,
  ) {
    viewModelScope.launch {
      _uiState.update { it.copy(isBusy = true) }
      runCatching {
        repository.savePayoutAccount(type, label, upiId, holderName, bankName, accountNumber, ifsc)
      }
        .onSuccess {
          _uiState.update { it.copy(isBusy = false) }
          showBanner("Payout destination saved securely.", isError = false)
          refreshDashboard(silent = true)
        }
        .onFailure { err ->
          _uiState.update { it.copy(isBusy = false) }
          showBanner(err.message ?: "Failed to save payout account.", isError = true)
        }
    }
  }

  fun deletePayoutAccount(accountId: String) {
    viewModelScope.launch {
      _uiState.update { it.copy(isBusy = true) }
      runCatching { repository.deletePayoutAccount(accountId) }
        .onSuccess {
          _uiState.update { it.copy(isBusy = false) }
          showBanner("Payout account removed.", isError = false)
          refreshDashboard(silent = true)
        }
        .onFailure { err ->
          _uiState.update { it.copy(isBusy = false) }
          showBanner(err.message ?: "Failed to remove account.", isError = true)
        }
    }
  }

  fun initiateWithdrawal(
    amount: Int,
    accountId: String,
    method: String,
    upiId: String,
    holderName: String,
    bankName: String,
    accountNumber: String,
    ifsc: String,
    note: String,
  ) {
    if (amount <= 0) {
      showBanner("Enter a valid withdrawal amount.", isError = true)
      return
    }
    viewModelScope.launch {
      _uiState.update { it.copy(isBusy = true) }
      runCatching {
        repository.initiateWithdrawal(
          amount = amount,
          accountId = accountId,
          method = method,
          upiId = upiId,
          holderName = holderName,
          bankName = bankName,
          accountNumber = accountNumber,
          ifsc = ifsc,
          note = note,
        )
      }
        .onSuccess { res ->
          _uiState.update {
            it.copy(
              isBusy = false,
              pendingUpiSettlementUri = res.upiSettlementUri.takeIf { uri -> uri.isNotBlank() },
            )
          }
          showBanner("Withdrawal ₹$amount created (${res.payoutId}).", isError = false)
          refreshDashboard(silent = true)
        }
        .onFailure { err ->
          _uiState.update { it.copy(isBusy = false) }
          showBanner(err.message ?: "Unable to withdraw funds.", isError = true)
        }
    }
  }

  fun clearPendingUpiSettlementUri() {
    _uiState.update { it.copy(pendingUpiSettlementUri = null) }
  }

  fun completeWithdrawal(payoutId: String, referenceId: String) {
    viewModelScope.launch {
      _uiState.update { it.copy(isBusy = true) }
      runCatching { repository.completeWithdrawal(payoutId, referenceId) }
        .onSuccess {
          _uiState.update { it.copy(isBusy = false) }
          showBanner("Withdrawal $payoutId marked Completed!", isError = false)
          refreshDashboard(silent = true)
        }
        .onFailure { err ->
          _uiState.update { it.copy(isBusy = false) }
          showBanner(err.message ?: "Unable to complete withdrawal.", isError = true)
        }
    }
  }

  fun cancelWithdrawal(payoutId: String, reason: String = "Cancelled by admin") {
    viewModelScope.launch {
      _uiState.update { it.copy(isBusy = true) }
      runCatching { repository.cancelWithdrawal(payoutId, reason) }
        .onSuccess {
          _uiState.update { it.copy(isBusy = false) }
          showBanner("Withdrawal cancelled & ₹ refunded to Vault.", isError = false)
          refreshDashboard(silent = true)
        }
        .onFailure { err ->
          _uiState.update { it.copy(isBusy = false) }
          showBanner(err.message ?: "Unable to cancel withdrawal.", isError = true)
        }
    }
  }

  fun approveOrder(orderId: String, utr: String) {
    viewModelScope.launch {
      _uiState.update { it.copy(isBusy = true) }
      runCatching { repository.approveOrder(orderId, utr) }
        .onSuccess {
          _uiState.update { it.copy(isBusy = false) }
          showBanner("Order $orderId approved & wallet credited!", isError = false)
          refreshDashboard(silent = true)
        }
        .onFailure { err ->
          _uiState.update { it.copy(isBusy = false) }
          showBanner(err.message ?: "Approval failed.", isError = true)
        }
    }
  }

  fun rejectOrder(orderId: String, reason: String) {
    viewModelScope.launch {
      _uiState.update { it.copy(isBusy = true) }
      runCatching { repository.rejectOrder(orderId, reason) }
        .onSuccess {
          _uiState.update { it.copy(isBusy = false) }
          showBanner("Order $orderId marked Failed.", isError = false)
          refreshDashboard(silent = true)
        }
        .onFailure { err ->
          _uiState.update { it.copy(isBusy = false) }
          showBanner(err.message ?: "Reject failed.", isError = true)
        }
    }
  }

  fun logout() {
    repository.logout()
    _uiState.update {
      it.copy(
        session = null,
        orders = emptyList(),
        alerts = emptyList(),
        stats = GatewayStats(),
        vault = MerchantVaultSummary(),
        payoutAccounts = emptyList(),
        payouts = emptyList(),
        pendingUpiSettlementUri = null,
        selectedTab = GatewayTab.ORDERS,
      )
    }
    showBanner("Signed out safely.", isError = false)
  }

  private fun showBanner(message: String, isError: Boolean) {
    _uiState.update { it.copy(bannerMessage = message, bannerIsError = isError) }
  }
}
