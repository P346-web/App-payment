package com.okwin.gateway.data

import com.okwin.gateway.model.AdminSecurityPolicy
import com.okwin.gateway.model.GatewayAlertRecord
import com.okwin.gateway.model.GatewayConfig
import com.okwin.gateway.model.GatewayOrder
import com.okwin.gateway.model.GatewaySession
import com.okwin.gateway.model.GatewayStats
import com.okwin.gateway.model.MerchantVaultSummary
import com.okwin.gateway.model.ParsedUpiAlert
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class DashboardBundle(
  val stats: GatewayStats,
  val orders: List<GatewayOrder>,
  val alerts: List<GatewayAlertRecord>,
  val vaultBundle: VaultBundle,
)

class GatewayRepository(
  private val rest: GatewayRestClient,
  private val store: GatewaySessionStore,
) {
  @Volatile private var cachedSession: GatewaySession? = null
  private val flushMutex = Mutex()

  fun loadConfig(): GatewayConfig = store.loadConfig()

  fun getPendingAlertCount(): Int = store.getPendingAlertCount()

  suspend fun saveAndSyncConfig(config: GatewayConfig) {
    if (config.gatewayBaseUrl.isNotBlank()) {
      GatewayRestClient.validateHttpsGatewayBaseUrl(config.gatewayBaseUrl)
    }
    store.saveConfig(config)
    val session = restoreValidSession() ?: return
    if (config.gatewayBaseUrl.isNotBlank()) {
      rest.syncGatewayConfigToServerAndFirestore(
        baseUrl = config.gatewayBaseUrl,
        idToken = session.idToken,
        upiId = config.upiId,
        enabled = config.gatewayEnabled,
      )
    }
  }

  suspend fun fetchGoogleWebClientId(): String = rest.fetchGoogleWebClientId()

  suspend fun restoreValidSession(): GatewaySession? {
    val existing = cachedSession ?: store.loadSession() ?: return null
    if (!AdminSecurityPolicy.isAuthorizedAdminEmail(existing.email)) {
      logout()
      return null
    }
    if (System.currentTimeMillis() < existing.expiresAtMillis) {
      cachedSession = existing
      return existing
    }
    return try {
      val refreshed = rest.refreshIdToken(existing.refreshToken, existing.email)
      cachedSession = refreshed
      store.saveSession(refreshed)
      refreshed
    } catch (_: Exception) {
      logout()
      null
    }
  }

  suspend fun signInAdmin(email: String, password: String): GatewaySession {
    val session = rest.signInAdmin(email, password)
    cachedSession = session
    store.saveSession(session)
    return session
  }

  suspend fun signInAdminWithGoogleToken(googleIdToken: String): GatewaySession {
    val session = rest.signInAdminWithGoogleToken(googleIdToken)
    cachedSession = session
    store.saveSession(session)
    return session
  }

  suspend fun sendPasswordReset(email: String) {
    rest.sendAdminPasswordReset(email)
  }

  fun logout() {
    cachedSession = null
    store.clearSession()
  }

  suspend fun fetchDashboard(): DashboardBundle = coroutineScope {
    val session = restoreValidSession() ?: throw GatewayApiException("Admin session expired. Sign in again.", 401)
    val cfg = store.loadConfig()
    if (cfg.gatewayBaseUrl.isBlank()) {
      return@coroutineScope DashboardBundle(
        stats = GatewayStats(adminEmail = session.email),
        orders = emptyList(),
        alerts = emptyList(),
        vaultBundle = VaultBundle(MerchantVaultSummary(), emptyList(), emptyList()),
      )
    }
    val statsJob = async { rest.fetchStats(cfg.gatewayBaseUrl, session.idToken) }
    val ordersJob = async { rest.fetchOrders(cfg.gatewayBaseUrl, session.idToken) }
    val alertsJob = async { rest.fetchAlerts(cfg.gatewayBaseUrl, session.idToken) }
    val vaultJob = async {
      runCatching { rest.fetchVaultBundle(cfg.gatewayBaseUrl, session.idToken) }
        .getOrElse { VaultBundle(MerchantVaultSummary(), emptyList(), emptyList()) }
    }
    DashboardBundle(
      stats = statsJob.await(),
      orders = ordersJob.await(),
      alerts = alertsJob.await(),
      vaultBundle = vaultJob.await(),
    )
  }

  suspend fun approveOrder(orderId: String, utr: String) {
    val session = restoreValidSession() ?: throw GatewayApiException("Admin session expired.", 401)
    val cfg = store.loadConfig()
    rest.approveOrder(cfg.gatewayBaseUrl, session.idToken, orderId, utr)
  }

  suspend fun rejectOrder(orderId: String, reason: String) {
    val session = restoreValidSession() ?: throw GatewayApiException("Admin session expired.", 401)
    val cfg = store.loadConfig()
    rest.rejectOrder(cfg.gatewayBaseUrl, session.idToken, orderId, reason)
  }

  suspend fun savePayoutAccount(
    type: String,
    label: String,
    upiId: String,
    holderName: String,
    bankName: String,
    accountNumber: String,
    ifsc: String,
  ) {
    val session = restoreValidSession() ?: throw GatewayApiException("Admin session expired.", 401)
    val cfg = store.loadConfig()
    rest.savePayoutAccount(
      baseUrl = cfg.gatewayBaseUrl,
      idToken = session.idToken,
      type = type,
      label = label,
      upiId = upiId,
      holderName = holderName,
      bankName = bankName,
      accountNumber = accountNumber,
      ifsc = ifsc,
    )
  }

  suspend fun deletePayoutAccount(accountId: String) {
    val session = restoreValidSession() ?: throw GatewayApiException("Admin session expired.", 401)
    val cfg = store.loadConfig()
    rest.deletePayoutAccount(cfg.gatewayBaseUrl, session.idToken, accountId)
  }

  suspend fun initiateWithdrawal(
    amount: Int,
    accountId: String,
    method: String,
    upiId: String,
    holderName: String,
    bankName: String,
    accountNumber: String,
    ifsc: String,
    note: String,
  ): WithdrawInitResult {
    val session = restoreValidSession() ?: throw GatewayApiException("Admin session expired.", 401)
    val cfg = store.loadConfig()
    return rest.initiateWithdrawal(
      baseUrl = cfg.gatewayBaseUrl,
      idToken = session.idToken,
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

  suspend fun completeWithdrawal(payoutId: String, referenceId: String) {
    val session = restoreValidSession() ?: throw GatewayApiException("Admin session expired.", 401)
    val cfg = store.loadConfig()
    rest.completeWithdrawal(cfg.gatewayBaseUrl, session.idToken, payoutId, referenceId)
  }

  suspend fun cancelWithdrawal(payoutId: String, reason: String) {
    val session = restoreValidSession() ?: throw GatewayApiException("Admin session expired.", 401)
    val cfg = store.loadConfig()
    rest.cancelWithdrawal(cfg.gatewayBaseUrl, session.idToken, payoutId, reason)
  }

  suspend fun forwardCapturedAlert(alert: ParsedUpiAlert): Boolean {
    val cfg = store.loadConfig()
    if (!cfg.autoVerifyEnabled || cfg.gatewayBaseUrl.isBlank() || cfg.hmacSecret.length < 16) {
      return false
    }
    val session =
      restoreValidSession() ?: run {
        store.enqueuePendingAlert(alert)
        return false
      }
    return try {
      val resp =
        rest.postSignedUpiAlert(
          baseUrl = cfg.gatewayBaseUrl,
          idToken = session.idToken,
          hmacSecret = cfg.hmacSecret,
          amount = alert.amount,
          utr = alert.utr,
          packageName = alert.packageName,
          rawText = alert.rawText,
        )
      // Also flush any older alerts captured while mobile data was off
      flushPendingAlerts()
      resp.optBoolean("matched", false)
    } catch (e: GatewayApiException) {
      if (e.code in 400..499 && e.code != 401 && e.code != 408 && e.code != 429) {
        false
      } else {
        store.enqueuePendingAlert(alert)
        false
      }
    } catch (_: Exception) {
      store.enqueuePendingAlert(alert)
      false
    }
  }

  suspend fun flushPendingAlerts(): Int =
    flushMutex.withLock {
      val pending = store.loadPendingAlerts()
      if (pending.isEmpty()) return 0
      val cfg = store.loadConfig()
      if (!cfg.autoVerifyEnabled || cfg.gatewayBaseUrl.isBlank() || cfg.hmacSecret.length < 16) {
        return 0
      }
      val session = restoreValidSession() ?: return 0
      val remaining = pending.toMutableList()
      var flushed = 0

      for (item in pending) {
        try {
          rest.postSignedUpiAlert(
            baseUrl = cfg.gatewayBaseUrl,
            idToken = session.idToken,
            hmacSecret = cfg.hmacSecret,
            amount = item.amount,
            utr = item.utr,
            packageName = item.packageName,
            rawText = item.rawText,
          )
          remaining.removeAll { it.id == item.id }
          flushed += 1
        } catch (e: GatewayApiException) {
          if (e.code in 400..499 && e.code != 401 && e.code != 408 && e.code != 429) {
            // Permanent client error: drop malformed entry so queue never clogs
            remaining.removeAll { it.id == item.id }
          } else {
            // Rate limit / auth / server error: keep remaining items for next online retry
            break
          }
        } catch (_: Exception) {
          // Offline / timeout: stop immediately and keep remaining items queued
          break
        }
      }
      store.replacePendingAlerts(remaining)
      flushed
    }
}
