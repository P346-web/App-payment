package com.okwin.gateway.model

import java.util.Locale

object AdminSecurityPolicy {
  const val ALLOWED_ADMIN_EMAIL = "zerox@gmail.com"

  fun normalizeEmail(email: String): String = email.trim().lowercase(Locale.US)

  fun isAuthorizedAdminEmail(email: String?): Boolean {
    if (email.isNullOrBlank()) return false
    return normalizeEmail(email) == ALLOWED_ADMIN_EMAIL
  }
}

data class GatewaySession(
  val uid: String,
  val email: String,
  val idToken: String,
  val refreshToken: String,
  val expiresAtMillis: Long,
)

data class GatewayConfig(
  val gatewayBaseUrl: String = "",
  val hmacSecret: String = "",
  val autoVerifyEnabled: Boolean = true,
  val upiId: String = "",
  val gatewayEnabled: Boolean = true,
)

data class GatewayOrder(
  val orderId: String,
  val userId: String,
  val userEmail: String,
  val amount: Int,
  val utr: String,
  val status: String,
  val credited: Boolean,
  val createdAtMs: Long,
  val expiresAtMs: Long,
)

data class GatewayAlertRecord(
  val id: String,
  val amount: Int,
  val utr: String,
  val sourcePackage: String,
  val rawText: String,
  val matchedOrderId: String,
  val matchedBy: String,
  val receivedAtMs: Long,
)

data class GatewayStats(
  val adminEmail: String = AdminSecurityPolicy.ALLOWED_ADMIN_EMAIL,
  val pendingCount: Int = 0,
  val successCount: Int = 0,
  val totalSuccessAmount: Int = 0,
  val availableBalance: Int = 0,
  val totalWithdrawn: Int = 0,
  val pendingWithdrawal: Int = 0,
)

data class MerchantVaultSummary(
  val totalCollected: Int = 0,
  val totalWithdrawn: Int = 0,
  val pendingWithdrawal: Int = 0,
  val availableBalance: Int = 0,
)

data class PayoutAccount(
  val id: String,
  val type: String, // "UPI" or "BANK"
  val label: String,
  val upiId: String = "",
  val holderName: String = "",
  val bankName: String = "",
  val maskedDestination: String = "",
  val ifsc: String = "",
  val createdAtMs: Long = 0L,
)

data class GatewayPayout(
  val payoutId: String,
  val amount: Int,
  val method: String, // "UPI" or "BANK"
  val destinationLabel: String,
  val maskedDestination: String,
  val upiId: String = "",
  val upiSettlementUri: String = "",
  val holderName: String = "",
  val bankName: String = "",
  val ifsc: String = "",
  val status: String = "Processing",
  val referenceId: String = "",
  val note: String = "",
  val createdAtMs: Long = 0L,
  val completedAtMs: Long = 0L,
)

data class ParsedUpiAlert(
  val amount: Int,
  val utr: String,
  val packageName: String,
  val rawText: String,
)

data class QueuedUpiAlert(
  val id: String,
  val amount: Int,
  val utr: String,
  val packageName: String,
  val rawText: String,
  val capturedAtMs: Long,
)
