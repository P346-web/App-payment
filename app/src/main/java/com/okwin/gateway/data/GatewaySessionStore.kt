package com.okwin.gateway.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.okwin.gateway.model.AdminSecurityPolicy
import com.okwin.gateway.model.GatewayConfig
import com.okwin.gateway.model.GatewaySession
import com.okwin.gateway.model.ParsedUpiAlert
import com.okwin.gateway.model.QueuedUpiAlert
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONArray
import org.json.JSONObject

class GatewaySessionStore(context: Context) {
  private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

  fun saveSession(session: GatewaySession) {
    if (!AdminSecurityPolicy.isAuthorizedAdminEmail(session.email)) {
      clearSession()
      throw SecurityException("Only admin email ${AdminSecurityPolicy.ALLOWED_ADMIN_EMAIL} can be persisted.")
    }
    prefs.edit()
      .putString(KEY_UID, encryptString(session.uid))
      .putString(KEY_EMAIL, encryptString(session.email))
      .putString(KEY_ID_TOKEN, encryptString(session.idToken))
      .putString(KEY_REFRESH_TOKEN, encryptString(session.refreshToken))
      .putLong(KEY_EXPIRES_AT, session.expiresAtMillis)
      .apply()
  }

  fun loadSession(): GatewaySession? {
    val uid = decryptString(prefs.getString(KEY_UID, null)).orEmpty()
    val email = decryptString(prefs.getString(KEY_EMAIL, null)).orEmpty()
    val idToken = decryptString(prefs.getString(KEY_ID_TOKEN, null)).orEmpty()
    val refreshToken = decryptString(prefs.getString(KEY_REFRESH_TOKEN, null)).orEmpty()
    val expiresAt = prefs.getLong(KEY_EXPIRES_AT, 0L)
    if (uid.isBlank() || idToken.isBlank() || refreshToken.isBlank()) return null
    if (!AdminSecurityPolicy.isAuthorizedAdminEmail(email)) {
      clearSession()
      return null
    }
    return GatewaySession(
      uid = uid,
      email = email,
      idToken = idToken,
      refreshToken = refreshToken,
      expiresAtMillis = expiresAt,
    )
  }

  fun clearSession() {
    prefs.edit()
      .remove(KEY_UID)
      .remove(KEY_EMAIL)
      .remove(KEY_ID_TOKEN)
      .remove(KEY_REFRESH_TOKEN)
      .remove(KEY_EXPIRES_AT)
      .apply()
  }

  fun saveConfig(config: GatewayConfig) {
    prefs.edit()
      .putString(KEY_BASE_URL, config.gatewayBaseUrl.trim())
      .putString(KEY_HMAC_SECRET, encryptString(config.hmacSecret.trim()))
      .putBoolean(KEY_AUTO_VERIFY, config.autoVerifyEnabled)
      .putString(KEY_UPI_ID, config.upiId.trim())
      .putBoolean(KEY_GATEWAY_ENABLED, config.gatewayEnabled)
      .apply()
  }

  fun loadConfig(): GatewayConfig {
    return GatewayConfig(
      gatewayBaseUrl = prefs.getString(KEY_BASE_URL, "").orEmpty().trim(),
      hmacSecret = decryptString(prefs.getString(KEY_HMAC_SECRET, null)).orEmpty().trim(),
      autoVerifyEnabled = prefs.getBoolean(KEY_AUTO_VERIFY, true),
      upiId = prefs.getString(KEY_UPI_ID, "").orEmpty().trim(),
      gatewayEnabled = prefs.getBoolean(KEY_GATEWAY_ENABLED, true),
    )
  }

  @Synchronized
  fun enqueuePendingAlert(alert: ParsedUpiAlert) {
    val now = System.currentTimeMillis()
    val current = loadPendingAlerts().filter { now - it.capturedAtMs <= OFFLINE_QUEUE_TTL_MS }.toMutableList()
    val existsSame =
      current.any {
        it.amount == alert.amount &&
          it.utr == alert.utr &&
          it.rawText == alert.rawText &&
          now - it.capturedAtMs < 60_000L
      }
    if (existsSame) return
    current.add(
      QueuedUpiAlert(
        id = UUID.randomUUID().toString(),
        amount = alert.amount,
        utr = alert.utr,
        packageName = alert.packageName,
        rawText = alert.rawText,
        capturedAtMs = now,
      ),
    )
    replacePendingAlerts(current.takeLast(MAX_PENDING_ALERTS))
  }

  @Synchronized
  fun loadPendingAlerts(): List<QueuedUpiAlert> {
    val raw = decryptString(prefs.getString(KEY_PENDING_ALERTS, null)) ?: return emptyList()
    return runCatching {
      val arr = JSONArray(raw)
      val now = System.currentTimeMillis()
      val out = mutableListOf<QueuedUpiAlert>()
      for (i in 0 until arr.length()) {
        val obj = arr.optJSONObject(i) ?: continue
        val capturedAt = obj.optLong("capturedAtMs", 0L)
        if (now - capturedAt > OFFLINE_QUEUE_TTL_MS) continue
        val amt = obj.optInt("amount", 0)
        if (amt <= 0) continue
        out.add(
          QueuedUpiAlert(
            id = obj.optString("id", UUID.randomUUID().toString()),
            amount = amt,
            utr = obj.optString("utr", ""),
            packageName = obj.optString("packageName", ""),
            rawText = obj.optString("rawText", ""),
            capturedAtMs = capturedAt,
          ),
        )
      }
      out
    }.getOrDefault(emptyList())
  }

  @Synchronized
  fun replacePendingAlerts(items: List<QueuedUpiAlert>) {
    if (items.isEmpty()) {
      prefs.edit().remove(KEY_PENDING_ALERTS).apply()
      return
    }
    val arr = JSONArray()
    items.takeLast(MAX_PENDING_ALERTS).forEach { item ->
      arr.put(
        JSONObject().apply {
          put("id", item.id)
          put("amount", item.amount)
          put("utr", item.utr)
          put("packageName", item.packageName)
          put("rawText", item.rawText)
          put("capturedAtMs", item.capturedAtMs)
        },
      )
    }
    prefs.edit().putString(KEY_PENDING_ALERTS, encryptString(arr.toString())).apply()
  }

  fun getPendingAlertCount(): Int = loadPendingAlerts().size

  private fun encryptString(plaintext: String): String {
    if (plaintext.isEmpty()) return ""
    val key =
      getOrCreateAesKey()
        ?: throw SecurityException("Hardware Keystore unavailable; refusing to store unencrypted credentials.")
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.ENCRYPT_MODE, key)
    val iv = cipher.iv
    val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
    val ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP)
    val dataB64 = Base64.encodeToString(ciphertext, Base64.NO_WRAP)
    return "$ENC_PREFIX$ivB64:$dataB64"
  }

  private fun decryptString(stored: String?): String? {
    if (stored.isNullOrEmpty()) return null
    if (stored.startsWith(PLAIN_PREFIX)) {
      return null
    }
    if (!stored.startsWith(ENC_PREFIX)) {
      return null
    }
    val payload = stored.removePrefix(ENC_PREFIX)
    val parts = payload.split(":", limit = 2)
    if (parts.size != 2) return null
    val key = getOrCreateAesKey() ?: return null
    return try {
      val iv = Base64.decode(parts[0], Base64.NO_WRAP)
      val ciphertext = Base64.decode(parts[1], Base64.NO_WRAP)
      val cipher = Cipher.getInstance("AES/GCM/NoPadding")
      cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
      String(cipher.doFinal(ciphertext), Charsets.UTF_8)
    } catch (_: Exception) {
      null
    }
  }

  private fun getOrCreateAesKey(): SecretKey? {
    return try {
      val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
      (ks.getKey(KEYSTORE_ALIAS, null) as? SecretKey) ?: run {
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        gen.init(
          KeyGenParameterSpec.Builder(
            KEYSTORE_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
          )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build(),
        )
        gen.generateKey()
      }
    } catch (_: Exception) {
      null
    }
  }

  companion object {
    private const val PREFS_NAME = "okwin_gateway_secure_prefs"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val KEYSTORE_ALIAS = "okwin_gateway_aes256"
    private const val ENC_PREFIX = "enc_v1:"
    private const val PLAIN_PREFIX = "plain:"
    private const val KEY_UID = "uid"
    private const val KEY_EMAIL = "email"
    private const val KEY_ID_TOKEN = "id_token"
    private const val KEY_REFRESH_TOKEN = "refresh_token"
    private const val KEY_EXPIRES_AT = "expires_at"
    private const val KEY_BASE_URL = "gateway_base_url"
    private const val KEY_HMAC_SECRET = "gateway_hmac_secret"
    private const val KEY_AUTO_VERIFY = "auto_verify_enabled"
    private const val KEY_UPI_ID = "merchant_upi_id"
    private const val KEY_GATEWAY_ENABLED = "gateway_enabled"
    private const val KEY_PENDING_ALERTS = "pending_upi_alerts"
    private const val MAX_PENDING_ALERTS = 50
    private const val OFFLINE_QUEUE_TTL_MS = 24 * 60 * 60 * 1000L
  }
}
