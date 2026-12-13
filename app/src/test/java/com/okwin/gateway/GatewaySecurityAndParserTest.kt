package com.okwin.gateway

import com.okwin.gateway.data.GatewayApiException
import com.okwin.gateway.data.GatewayRestClient
import com.okwin.gateway.model.AdminSecurityPolicy
import com.okwin.gateway.service.UpiAlertParser
import org.junit.Assert.*
import org.junit.Test

class GatewaySecurityAndParserTest {

  @Test
  fun onlyZeroxAdminEmailIsAuthorized() {
    assertTrue(AdminSecurityPolicy.isAuthorizedAdminEmail("zerox@gmail.com"))
    assertTrue(AdminSecurityPolicy.isAuthorizedAdminEmail("  ZEROX@GMAIL.COM "))
    assertFalse(AdminSecurityPolicy.isAuthorizedAdminEmail("player@gmail.com"))
    assertFalse(AdminSecurityPolicy.isAuthorizedAdminEmail("admin@okwin.com"))
    assertFalse(AdminSecurityPolicy.isAuthorizedAdminEmail(""))
    assertFalse(AdminSecurityPolicy.isAuthorizedAdminEmail(null))
  }

  @Test
  fun hmacSha256SignatureIsDeterministicAndMatches64HexChars() {
    val sig1 =
      GatewayRestClient.computeHmacSha256(
        secret = "super-strong-secret-key-32-chars!!",
        data = "1700000000000.nonce123456.{\"amount\":100}",
      )
    val sig2 =
      GatewayRestClient.computeHmacSha256(
        secret = "super-strong-secret-key-32-chars!!",
        data = "1700000000000.nonce123456.{\"amount\":100}",
      )
    assertEquals(64, sig1.length)
    assertEquals(sig1, sig2)
  }

  @Test
  fun httpsGatewayValidationBlocksCleartextAndLocalhost() {
    assertEquals(
      "https://pay.okwin.app",
      GatewayRestClient.validateHttpsGatewayBaseUrl("https://pay.okwin.app/"),
    )
    for (bad in listOf("http://pay.okwin.app", "https://localhost:8080", "https://127.0.0.1", "https://192.168.1.5")) {
      var failed = false
      try {
        GatewayRestClient.validateHttpsGatewayBaseUrl(bad)
      } catch (_: GatewayApiException) {
        failed = true
      }
      assertTrue("Expected failure for $bad", failed)
    }
  }

  @Test
  fun upiAlertParserAcceptsTrustedCreditAndBlocksUntrustedOrDebit() {
    val credit =
      UpiAlertParser.parse(
        packageName = "com.phonepe.app",
        title = "Money Received",
        text = "You have received ₹250 from Player via UPI. UTR: 412345678901",
      )
    assertNotNull(credit)
    assertEquals(250, credit?.amount)
    assertEquals("412345678901", credit?.utr)

    assertNull(
      UpiAlertParser.parse(
        packageName = "com.random.fakeapp",
        title = "Money Received",
        text = "You have received ₹500 UTR: 412345678901",
      ),
    )

    assertNull(
      UpiAlertParser.parse(
        packageName = "com.google.android.apps.nbu.paisa.user",
        title = "Payment Sent",
        text = "Paid ₹100 to Merchant. UTR: 412345678901",
      ),
    )
  }

  @Test
  fun orderIdAndUtrValidationRejectsMalformedInput() {
    assertTrue(GatewayRestClient.isValidOrderId("OKW1730000123"))
    assertFalse(GatewayRestClient.isValidOrderId("../users"))
    assertFalse(GatewayRestClient.isValidOrderId("short"))

    assertTrue(GatewayRestClient.isValidUtr("412345678901"))
    assertFalse(GatewayRestClient.isValidUtr("12345"))
    assertFalse(GatewayRestClient.isValidUtr("41234567890A"))

    assertTrue(GatewayRestClient.isValidUpiId("zerox@okaxis"))
    assertFalse(GatewayRestClient.isValidUpiId("bad upi"))

    assertTrue(GatewayRestClient.isValidIfsc("HDFC0001234"))
    assertFalse(GatewayRestClient.isValidIfsc("INVALID"))

    assertTrue(GatewayRestClient.isValidBankAccount("123456789012"))
    assertFalse(GatewayRestClient.isValidBankAccount("12345"))
  }
}
