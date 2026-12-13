package com.okwin.gateway.service

import com.okwin.gateway.model.ParsedUpiAlert
import kotlin.math.roundToInt

object UpiAlertParser {
  private val ALLOWED_PACKAGES =
    setOf(
      "com.phonepe.app",
      "com.phonepe.app.business",
      "com.google.android.apps.nbu.paisa.user",
      "net.one97.paytm",
      "com.paytm.business",
      "in.org.npci.upiapp",
      "com.bharatpe.app",
      "com.mobikwik_new",
      "com.freecharge.android",
      "com.whatsapp",
      "com.sbi.lotusintouch",
      "com.hdfc.payzapp",
      "com.csam.icici.bank.imobile",
      "com.axis.mobile",
      "com.kotak811mobilebankingapp.apk",
    )

  private val CREDIT_KEYWORDS =
    Regex("\\b(received|credited|deposited|paid you|sent you)\\b", RegexOption.IGNORE_CASE)
  private val IGNORE_KEYWORDS =
    Regex("\\b(debited|sent to|paid to|failed|declined|otp|request|requested|expired)\\b", RegexOption.IGNORE_CASE)
  private val AMOUNT_REGEX =
    Regex("(?:₹|rs\\.?|inr)\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)", RegexOption.IGNORE_CASE)
  private val UTR_REGEX =
    Regex("(?:utr|ref(?:erence)?|txn|upi\\s*ref)?[:\\s#-]*(\\d{12})\\b", RegexOption.IGNORE_CASE)

  fun isTrustedPaymentPackage(packageName: String): Boolean {
    return packageName.trim().lowercase() in ALLOWED_PACKAGES
  }

  fun parse(packageName: String, title: String, text: String): ParsedUpiAlert? {
    if (!isTrustedPaymentPackage(packageName)) return null
    val combined = "$title $text".replace("\\s+".toRegex(), " ").trim()
    if (combined.isBlank()) return null
    if (IGNORE_KEYWORDS.containsMatchIn(combined) && !CREDIT_KEYWORDS.containsMatchIn(combined)) {
      return null
    }
    if (!CREDIT_KEYWORDS.containsMatchIn(combined)) {
      return null
    }
    val amountMatch = AMOUNT_REGEX.find(combined) ?: return null
    val numericStr = amountMatch.groupValues[1].replace(",", "")
    val amount = numericStr.toDoubleOrNull()?.roundToInt() ?: return null
    if (amount <= 0 || amount > 100_000) return null

    val utr = UTR_REGEX.find(combined)?.groupValues?.getOrNull(1).orEmpty()
    return ParsedUpiAlert(
      amount = amount,
      utr = utr,
      packageName = packageName,
      rawText = combined.take(280),
    )
  }
}
