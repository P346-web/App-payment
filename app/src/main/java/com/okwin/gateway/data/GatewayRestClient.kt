package com.okwin.gateway.data

import android.content.Context
import com.example.R
import com.okwin.gateway.model.AdminSecurityPolicy
import com.okwin.gateway.model.GatewayAlertRecord
import com.okwin.gateway.model.GatewayOrder
import com.okwin.gateway.model.GatewayPayout
import com.okwin.gateway.model.GatewaySession
import com.okwin.gateway.model.GatewayStats
import com.okwin.gateway.model.MerchantVaultSummary
import com.okwin.gateway.model.PayoutAccount
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

class GatewayApiException(message: String, val code: Int = 0) : Exception(message)

data class VaultBundle(
  val vault: MerchantVaultSummary,
  val payoutAccounts: List<PayoutAccount>,
  val payouts: List<GatewayPayout>,
)

data class WithdrawInitResult(
  val payoutId: String,
  val upiSettlementUri: String,
)

class GatewayRestClient(context: Context) {
  private val apiKey: String = context.getString(R.string.firebase_api_key)
  private val projectId: String = context.getString(R.string.firebase_project_id)
  private val staticGoogleWebClientId: String = context.getString(R.string.google_web_client_id).trim()
  private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

  private val client =
    OkHttpClient.Builder()
      .connectTimeout(12, TimeUnit.SECONDS)
      .readTimeout(20, TimeUnit.SECONDS)
      .writeTimeout(15, TimeUnit.SECONDS)
      .followRedirects(false)
      .followSslRedirects(false)
      .retryOnConnectionFailure(true)
      .build()

  suspend fun signInAdmin(email: String, password: String): GatewaySession =
    withContext(Dispatchers.IO) {
      val cleanEmail = AdminSecurityPolicy.normalizeEmail(email)
      if (!AdminSecurityPolicy.isAuthorizedAdminEmail(cleanEmail)) {
        throw GatewayApiException(
          "Access denied: Only admin email ${AdminSecurityPolicy.ALLOWED_ADMIN_EMAIL} can sign in.",
          403,
        )
      }
      val payload =
        JSONObject().apply {
          put("email", cleanEmail)
          put("password", password)
          put("returnSecureToken", true)
        }
      val req =
        Request.Builder()
          .url("https://identitytoolkit.googleapis.com/v1/accounts:signInWithPassword?key=$apiKey")
          .post(payload.toString().toRequestBody(jsonMediaType))
          .build()
      val json = executeJson(req)
      val returnedEmail = json.optString("email", cleanEmail)
      if (!AdminSecurityPolicy.isAuthorizedAdminEmail(returnedEmail)) {
        throw GatewayApiException(
          "Access denied: Authorized admin account required.",
          403,
        )
      }
      val expiresIn = json.optString("expiresIn", "3600").toLongOrNull() ?: 3600L
      GatewaySession(
        uid = json.getString("localId"),
        email = AdminSecurityPolicy.normalizeEmail(returnedEmail),
        idToken = json.getString("idToken"),
        refreshToken = json.getString("refreshToken"),
        expiresAtMillis = System.currentTimeMillis() + expiresIn * 1000L - 60_000L,
      )
    }

  suspend fun signInAdminWithGoogleToken(googleIdToken: String): GatewaySession =
    withContext(Dispatchers.IO) {
      val encodedToken = URLEncoder.encode(googleIdToken.trim(), "UTF-8")
      val payload =
        JSONObject().apply {
          put("postBody", "id_token=$encodedToken&providerId=google.com")
          put("requestUri", "http://localhost")
          put("returnIdpCredential", true)
          put("returnSecureToken", true)
        }
      val req =
        Request.Builder()
          .url("https://identitytoolkit.googleapis.com/v1/accounts:signInWithIdp?key=$apiKey")
          .post(payload.toString().toRequestBody(jsonMediaType))
          .build()
      val json = executeJson(req)
      val returnedEmail = json.optString("email", "")
      if (!AdminSecurityPolicy.isAuthorizedAdminEmail(returnedEmail)) {
        throw GatewayApiException(
          "Access denied: Only admin email ${AdminSecurityPolicy.ALLOWED_ADMIN_EMAIL} can sign in.",
          403,
        )
      }
      val expiresIn = json.optString("expiresIn", "3600").toLongOrNull() ?: 3600L
      GatewaySession(
        uid = json.getString("localId"),
        email = AdminSecurityPolicy.normalizeEmail(returnedEmail),
        idToken = json.getString("idToken"),
        refreshToken = json.getString("refreshToken"),
        expiresAtMillis = System.currentTimeMillis() + expiresIn * 1000L - 60_000L,
      )
    }

  suspend fun fetchGoogleWebClientId(): String =
    withContext(Dispatchers.IO) {
      if (staticGoogleWebClientId.isNotBlank()) return@withContext staticGoogleWebClientId
      val req =
        Request.Builder()
          .url("https://firestore.googleapis.com/v1/projects/$projectId/databases/(default)/documents/settings/general")
          .get()
          .build()
      runCatching {
        val json = executeJson(req)
        json.optJSONObject("fields")
          ?.optJSONObject("googleWebClientId")
          ?.optString("stringValue", "")
          .orEmpty()
          .trim()
      }.getOrDefault("")
    }

  suspend fun sendAdminPasswordReset(email: String) =
    withContext(Dispatchers.IO) {
      val cleanEmail = AdminSecurityPolicy.normalizeEmail(email)
      if (!AdminSecurityPolicy.isAuthorizedAdminEmail(cleanEmail)) {
        throw GatewayApiException(
          "Password reset is restricted to admin email ${AdminSecurityPolicy.ALLOWED_ADMIN_EMAIL}.",
          403,
        )
      }
      val payload =
        JSONObject().apply {
          put("requestType", "PASSWORD_RESET")
          put("email", cleanEmail)
        }
      val req =
        Request.Builder()
          .url("https://identitytoolkit.googleapis.com/v1/accounts:sendOobCode?key=$apiKey")
          .post(payload.toString().toRequestBody(jsonMediaType))
          .build()
      executeJson(req)
    }

  suspend fun refreshIdToken(refreshToken: String, email: String): GatewaySession =
    withContext(Dispatchers.IO) {
      if (!AdminSecurityPolicy.isAuthorizedAdminEmail(email)) {
        throw GatewayApiException("Unauthorized admin session.", 403)
      }
      val form =
        FormBody.Builder()
          .add("grant_type", "refresh_token")
          .add("refresh_token", refreshToken)
          .build()
      val req =
        Request.Builder()
          .url("https://securetoken.googleapis.com/v1/token?key=$apiKey")
          .post(form)
          .build()
      val json = executeJson(req)
      val expiresIn = json.optString("expires_in", "3600").toLongOrNull() ?: 3600L
      GatewaySession(
        uid = json.getString("user_id"),
        email = AdminSecurityPolicy.normalizeEmail(email),
        idToken = json.getString("id_token"),
        refreshToken = json.getString("refresh_token"),
        expiresAtMillis = System.currentTimeMillis() + expiresIn * 1000L - 60_000L,
      )
    }

  suspend fun fetchStats(baseUrl: String, idToken: String): GatewayStats =
    withContext(Dispatchers.IO) {
      val cleanBase = validateHttpsGatewayBaseUrl(baseUrl)
      val req =
        Request.Builder()
          .url("$cleanBase/api/admin/stats")
          .header("Authorization", "Bearer $idToken")
          .get()
          .build()
      val json = executeJson(req)
      GatewayStats(
        adminEmail = json.optString("adminEmail", AdminSecurityPolicy.ALLOWED_ADMIN_EMAIL),
        pendingCount = json.optInt("pendingCount", 0),
        successCount = json.optInt("successCount", 0),
        totalSuccessAmount = json.optInt("totalSuccessAmount", 0),
        availableBalance = json.optInt("availableBalance", 0),
        totalWithdrawn = json.optInt("totalWithdrawn", 0),
        pendingWithdrawal = json.optInt("pendingWithdrawal", 0),
      )
    }

  suspend fun fetchOrders(baseUrl: String, idToken: String): List<GatewayOrder> =
    withContext(Dispatchers.IO) {
      val cleanBase = validateHttpsGatewayBaseUrl(baseUrl)
      val req =
        Request.Builder()
          .url("$cleanBase/api/admin/orders?limit=60")
          .header("Authorization", "Bearer $idToken")
          .get()
          .build()
      val json = executeJson(req)
      val arr = json.optJSONArray("orders") ?: return@withContext emptyList()
      buildList {
        for (i in 0 until arr.length()) {
          val o = arr.getJSONObject(i)
          add(
            GatewayOrder(
              orderId = o.optString("orderId", ""),
              userId = o.optString("userId", ""),
              userEmail = o.optString("userEmail", ""),
              amount = o.optInt("amount", 0),
              utr = o.optString("utr", ""),
              status = o.optString("status", "Created"),
              credited = o.optBoolean("credited", false),
              createdAtMs = o.optLong("createdAtMs", 0L),
              expiresAtMs = o.optLong("expiresAtMs", 0L),
            ),
          )
        }
      }
    }

  suspend fun fetchAlerts(baseUrl: String, idToken: String): List<GatewayAlertRecord> =
    withContext(Dispatchers.IO) {
      val cleanBase = validateHttpsGatewayBaseUrl(baseUrl)
      val req =
        Request.Builder()
          .url("$cleanBase/api/admin/alerts")
          .header("Authorization", "Bearer $idToken")
          .get()
          .build()
      val json = executeJson(req)
      val arr = json.optJSONArray("alerts") ?: return@withContext emptyList()
      buildList {
        for (i in 0 until arr.length()) {
          val a = arr.getJSONObject(i)
          add(
            GatewayAlertRecord(
              id = a.optString("id", ""),
              amount = a.optInt("amount", 0),
              utr = a.optString("utr", ""),
              sourcePackage = a.optString("sourcePackage", ""),
              rawText = a.optString("rawText", ""),
              matchedOrderId = a.optString("matchedOrderId", ""),
              matchedBy = a.optString("matchedBy", "unmatched"),
              receivedAtMs = a.optLong("receivedAtMs", 0L),
            ),
          )
        }
      }
    }

  suspend fun approveOrder(baseUrl: String, idToken: String, orderId: String, utr: String) =
    withContext(Dispatchers.IO) {
      val cleanBase = validateHttpsGatewayBaseUrl(baseUrl)
      val cleanOrderId = orderId.trim()
      val cleanUtr = utr.trim()
      if (!isValidOrderId(cleanOrderId)) {
        throw GatewayApiException("Invalid order ID format.", 400)
      }
      if (cleanUtr.isNotEmpty() && !isValidUtr(cleanUtr)) {
        throw GatewayApiException("UTR must be exactly 12 digits.", 400)
      }
      val body =
        JSONObject().apply {
          put("orderId", cleanOrderId)
          put("utr", cleanUtr)
        }
      val req =
        Request.Builder()
          .url("$cleanBase/api/admin/approve-order")
          .header("Authorization", "Bearer $idToken")
          .post(body.toString().toRequestBody(jsonMediaType))
          .build()
      executeJson(req)
    }

  suspend fun rejectOrder(baseUrl: String, idToken: String, orderId: String, reason: String) =
    withContext(Dispatchers.IO) {
      val cleanBase = validateHttpsGatewayBaseUrl(baseUrl)
      val cleanOrderId = orderId.trim()
      if (!isValidOrderId(cleanOrderId)) {
        throw GatewayApiException("Invalid order ID format.", 400)
      }
      val body =
        JSONObject().apply {
          put("orderId", cleanOrderId)
          put("reason", reason.trim().ifBlank { "Rejected by admin" })
        }
      val req =
        Request.Builder()
          .url("$cleanBase/api/admin/reject-order")
          .header("Authorization", "Bearer $idToken")
          .post(body.toString().toRequestBody(jsonMediaType))
          .build()
      executeJson(req)
    }

  suspend fun syncGatewayConfigToServerAndFirestore(
    baseUrl: String,
    idToken: String,
    upiId: String,
    enabled: Boolean,
  ) =
    withContext(Dispatchers.IO) {
      val cleanBase = validateHttpsGatewayBaseUrl(baseUrl)
      val cleanUpi = upiId.trim()
      val serverBody =
        JSONObject().apply {
          put("gatewayUrl", cleanBase)
          put("upiId", cleanUpi)
          put("enabled", enabled)
          put("provider", "Okwin Own Gateway")
        }
      val serverSyncResult = runCatching {
        val req =
          Request.Builder()
            .url("$cleanBase/api/admin/sync-gateway-config")
            .header("Authorization", "Bearer $idToken")
            .post(serverBody.toString().toRequestBody(jsonMediaType))
            .build()
        executeJson(req)
      }
      if (serverSyncResult.isSuccess) return@withContext

      // Fallback: sync settings/paymentGateway directly in Firestore so Okwin eSports app receives URL
      val fields =
        JSONObject().apply {
          put("enabled", JSONObject().put("booleanValue", enabled))
          put("gatewayUrl", JSONObject().put("stringValue", cleanBase))
          put("provider", JSONObject().put("stringValue", "Okwin Own Gateway"))
          put("allowManualUtrFallback", JSONObject().put("booleanValue", true))
        }
      val patchPayload = JSONObject().put("fields", fields)
      val firestoreUrl =
        "https://firestore.googleapis.com/v1/projects/$projectId/databases/(default)/documents/settings/paymentGateway" +
          "?updateMask.fieldPaths=enabled&updateMask.fieldPaths=gatewayUrl&updateMask.fieldPaths=provider&updateMask.fieldPaths=allowManualUtrFallback"
      val fsReq =
        Request.Builder()
          .url(firestoreUrl)
          .header("Authorization", "Bearer $idToken")
          .patch(patchPayload.toString().toRequestBody(jsonMediaType))
          .build()
      executeJson(fsReq)
    }

  suspend fun postSignedUpiAlert(
    baseUrl: String,
    idToken: String,
    hmacSecret: String,
    amount: Int,
    utr: String,
    packageName: String,
    rawText: String,
  ): JSONObject =
    withContext(Dispatchers.IO) {
      val cleanBase = validateHttpsGatewayBaseUrl(baseUrl)
      if (hmacSecret.trim().length < 16) {
        throw GatewayApiException("Set a 16+ character HMAC Secret in Settings first.", 400)
      }
      val payloadObj =
        JSONObject().apply {
          put("amount", amount)
          put("utr", utr)
          put("packageName", packageName)
          put("rawText", rawText.take(280))
        }
      val rawBody = payloadObj.toString()
      val timestamp = System.currentTimeMillis().toString()
      val nonce = UUID.randomUUID().toString().replace("-", "")
      val signature = computeHmacSha256(hmacSecret.trim(), "$timestamp.$nonce.$rawBody")

      val req =
        Request.Builder()
          .url("$cleanBase/api/merchant/upi-alert")
          .header("Authorization", "Bearer $idToken")
          .header("X-Gateway-Timestamp", timestamp)
          .header("X-Gateway-Nonce", nonce)
          .header("X-Gateway-Signature", signature)
          .post(rawBody.toRequestBody(jsonMediaType))
          .build()
      executeJson(req)
    }

  suspend fun fetchVaultBundle(baseUrl: String, idToken: String): VaultBundle =
    withContext(Dispatchers.IO) {
      val cleanBase = validateHttpsGatewayBaseUrl(baseUrl)
      val req =
        Request.Builder()
          .url("$cleanBase/api/admin/vault")
          .header("Authorization", "Bearer $idToken")
          .get()
          .build()
      val json = executeJson(req)
      val vObj = json.optJSONObject("vault")
      val vault =
        MerchantVaultSummary(
          totalCollected = vObj?.optInt("totalCollected", 0) ?: 0,
          totalWithdrawn = vObj?.optInt("totalWithdrawn", 0) ?: 0,
          pendingWithdrawal = vObj?.optInt("pendingWithdrawal", 0) ?: 0,
          availableBalance = vObj?.optInt("availableBalance", 0) ?: 0,
        )
      val accArr = json.optJSONArray("payoutAccounts")
      val accounts =
        buildList {
          if (accArr != null) {
            for (i in 0 until accArr.length()) {
              val a = accArr.getJSONObject(i)
              add(
                PayoutAccount(
                  id = a.optString("id", ""),
                  type = a.optString("type", "UPI"),
                  label = a.optString("label", ""),
                  upiId = a.optString("upiId", ""),
                  holderName = a.optString("holderName", ""),
                  bankName = a.optString("bankName", ""),
                  maskedDestination = a.optString("maskedDestination", ""),
                  ifsc = a.optString("ifsc", ""),
                  createdAtMs = a.optLong("createdAtMs", 0L),
                ),
              )
            }
          }
        }
      val payArr = json.optJSONArray("payouts")
      val payouts =
        buildList {
          if (payArr != null) {
            for (i in 0 until payArr.length()) {
              val p = payArr.getJSONObject(i)
              add(
                GatewayPayout(
                  payoutId = p.optString("payoutId", ""),
                  amount = p.optInt("amount", 0),
                  method = p.optString("method", "UPI"),
                  destinationLabel = p.optString("destinationLabel", ""),
                  maskedDestination = p.optString("maskedDestination", ""),
                  upiId = p.optString("upiId", ""),
                  upiSettlementUri = p.optString("upiSettlementUri", ""),
                  holderName = p.optString("holderName", ""),
                  bankName = p.optString("bankName", ""),
                  ifsc = p.optString("ifsc", ""),
                  status = p.optString("status", "Processing"),
                  referenceId = p.optString("referenceId", ""),
                  note = p.optString("note", ""),
                  createdAtMs = p.optLong("createdAtMs", 0L),
                  completedAtMs = p.optLong("completedAtMs", 0L),
                ),
              )
            }
          }
        }
      VaultBundle(vault = vault, payoutAccounts = accounts, payouts = payouts)
    }

  suspend fun savePayoutAccount(
    baseUrl: String,
    idToken: String,
    type: String,
    label: String,
    upiId: String,
    holderName: String,
    bankName: String,
    accountNumber: String,
    ifsc: String,
  ) =
    withContext(Dispatchers.IO) {
      val cleanBase = validateHttpsGatewayBaseUrl(baseUrl)
      val body =
        JSONObject().apply {
          put("type", type.uppercase())
          put("label", label.trim())
          put("upiId", upiId.trim())
          put("holderName", holderName.trim())
          put("bankName", bankName.trim())
          put("accountNumber", accountNumber.replace("\\s+".toRegex(), ""))
          put("ifsc", ifsc.trim().uppercase())
        }
      val req =
        Request.Builder()
          .url("$cleanBase/api/admin/payout-accounts")
          .header("Authorization", "Bearer $idToken")
          .post(body.toString().toRequestBody(jsonMediaType))
          .build()
      executeJson(req)
    }

  suspend fun deletePayoutAccount(baseUrl: String, idToken: String, accountId: String) =
    withContext(Dispatchers.IO) {
      val cleanBase = validateHttpsGatewayBaseUrl(baseUrl)
      if (!isValidOrderId(accountId)) throw GatewayApiException("Invalid account ID.", 400)
      val body = JSONObject().put("accountId", accountId.trim())
      val req =
        Request.Builder()
          .url("$cleanBase/api/admin/payout-accounts/delete")
          .header("Authorization", "Bearer $idToken")
          .post(body.toString().toRequestBody(jsonMediaType))
          .build()
      executeJson(req)
    }

  suspend fun initiateWithdrawal(
    baseUrl: String,
    idToken: String,
    amount: Int,
    accountId: String,
    method: String,
    upiId: String,
    holderName: String,
    bankName: String,
    accountNumber: String,
    ifsc: String,
    note: String,
  ): WithdrawInitResult =
    withContext(Dispatchers.IO) {
      val cleanBase = validateHttpsGatewayBaseUrl(baseUrl)
      val body =
        JSONObject().apply {
          put("amount", amount)
          if (accountId.isNotBlank()) put("accountId", accountId.trim())
          put("method", method.uppercase())
          put("upiId", upiId.trim())
          put("holderName", holderName.trim())
          put("bankName", bankName.trim())
          put("accountNumber", accountNumber.replace("\\s+".toRegex(), ""))
          put("ifsc", ifsc.trim().uppercase())
          put("note", note.trim())
        }
      val req =
        Request.Builder()
          .url("$cleanBase/api/admin/withdraw")
          .header("Authorization", "Bearer $idToken")
          .post(body.toString().toRequestBody(jsonMediaType))
          .build()
      val json = executeJson(req)
      WithdrawInitResult(
        payoutId = json.optString("payoutId", ""),
        upiSettlementUri = json.optString("upiSettlementUri", ""),
      )
    }

  suspend fun completeWithdrawal(
    baseUrl: String,
    idToken: String,
    payoutId: String,
    referenceId: String,
  ) =
    withContext(Dispatchers.IO) {
      val cleanBase = validateHttpsGatewayBaseUrl(baseUrl)
      if (!isValidOrderId(payoutId)) throw GatewayApiException("Invalid payout ID.", 400)
      val body =
        JSONObject().apply {
          put("payoutId", payoutId.trim())
          put("referenceId", referenceId.trim())
        }
      val req =
        Request.Builder()
          .url("$cleanBase/api/admin/withdraw/complete")
          .header("Authorization", "Bearer $idToken")
          .post(body.toString().toRequestBody(jsonMediaType))
          .build()
      executeJson(req)
    }

  suspend fun cancelWithdrawal(
    baseUrl: String,
    idToken: String,
    payoutId: String,
    reason: String,
  ) =
    withContext(Dispatchers.IO) {
      val cleanBase = validateHttpsGatewayBaseUrl(baseUrl)
      if (!isValidOrderId(payoutId)) throw GatewayApiException("Invalid payout ID.", 400)
      val body =
        JSONObject().apply {
          put("payoutId", payoutId.trim())
          put("reason", reason.trim().ifBlank { "Cancelled by admin" })
        }
      val req =
        Request.Builder()
          .url("$cleanBase/api/admin/withdraw/cancel")
          .header("Authorization", "Bearer $idToken")
          .post(body.toString().toRequestBody(jsonMediaType))
          .build()
      executeJson(req)
    }

  private fun executeJson(req: Request): JSONObject {
    client.newCall(req).execute().use { resp ->
      val body = resp.body?.string().orEmpty()
      if (!resp.isSuccessful) {
        val msg =
          try {
            val obj = JSONObject(body)
            obj.optString("error").takeIf { it.isNotBlank() }
              ?: obj.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
              ?: "Request failed (${resp.code})"
          } catch (_: Exception) {
            "Request failed (${resp.code})"
          }
        throw GatewayApiException(msg, resp.code)
      }
      return if (body.isBlank()) JSONObject() else JSONObject(body)
    }
  }

  companion object {
    fun validateHttpsGatewayBaseUrl(rawUrl: String): String {
      val trimmed = rawUrl.trim().trimEnd('/')
      if (trimmed.isBlank()) {
        throw GatewayApiException("Configure your live HTTPS Gateway URL in Settings first.", 400)
      }
      val uri = runCatching { java.net.URI(trimmed) }.getOrNull()
        ?: throw GatewayApiException("Invalid gateway URL format.", 400)
      val scheme = uri.scheme?.lowercase().orEmpty()
      val host = uri.host?.lowercase().orEmpty()
      if (scheme != "https" || host.isBlank()) {
        throw GatewayApiException("Gateway URL must start with https://", 400)
      }
      val blockedHost =
        host == "localhost" ||
          host == "127.0.0.1" ||
          host == "::1" ||
          host.startsWith("10.") ||
          host.startsWith("192.168.") ||
          host.startsWith("169.254.") ||
          Regex("^172\\.(1[6-9]|2\\d|3[0-1])\\.").containsMatchIn(host)
      if (blockedHost) {
        throw GatewayApiException("Invalid or private gateway host.", 400)
      }
      return trimmed
    }

    fun isValidOrderId(raw: String): Boolean =
      Regex("^[A-Za-z0-9_-]{6,64}$").matches(raw.trim())

    fun isValidUtr(raw: String): Boolean =
      Regex("^\\d{12}$").matches(raw.trim())

    fun isValidUpiId(raw: String): Boolean =
      Regex("^[A-Za-z0-9._-]{2,64}@[A-Za-z0-9.-]{2,64}$").matches(raw.trim())

    fun isValidIfsc(raw: String): Boolean =
      Regex("^[A-Z]{4}0[A-Z0-9]{6}$").matches(raw.trim().uppercase())

    fun isValidBankAccount(raw: String): Boolean =
      Regex("^\\d{9,18}$").matches(raw.replace("\\s+".toRegex(), ""))

    fun computeHmacSha256(secret: String, data: String): String {
      val mac = Mac.getInstance("HmacSHA256")
      mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
      val digest = mac.doFinal(data.toByteArray(Charsets.UTF_8))
      return digest.joinToString("") { "%02x".format(it) }
    }
  }
}
