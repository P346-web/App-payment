/**
 * OKWIN 24/7 CLOUD BANK-ALERT FORWARDER (100% Free Google Apps Script)
 * Runs on Google's cloud servers every 1 minute — works even when your phone is OFF or mobile data is OFF!
 *
 * Setup (2 minutes):
 * 1. Open https://script.google.com on the Gmail account where you receive Bank / UPI credit alerts.
 * 2. Create a New Project, paste this file, and set GATEWAY_URL & GATEWAY_HMAC_SECRET below.
 * 3. Add a Time-driven Trigger -> Run `forwardBankCreditsToGateway` -> Every 1 minute.
 */
const GATEWAY_URL = 'https://YOUR-RENDER-APP.onrender.com/api/webhook/cloud-alert';
const GATEWAY_HMAC_SECRET = 'PASTE_YOUR_GATEWAY_HMAC_SECRET_HERE';
const PROCESSED_LABEL = 'OkwinGatewaySynced';

function forwardBankCreditsToGateway() {
  if (!GATEWAY_HMAC_SECRET || GATEWAY_HMAC_SECRET.indexOf('PASTE_') === 0) {
    throw new Error('Set GATEWAY_HMAC_SECRET first.');
  }
  const label = GmailApp.getUserLabelByName(PROCESSED_LABEL) || GmailApp.createLabel(PROCESSED_LABEL);
  const query =
    'is:unread newer_than:1h (credited OR received OR "UPI" OR "IMPS") -label:' + PROCESSED_LABEL;
  const threads = GmailApp.search(query, 0, 15);

  for (var i = 0; i < threads.length; i++) {
    var thread = threads[i];
    var messages = thread.getMessages();
    var msg = messages[messages.length - 1];
    var text = (msg.getSubject() + ' ' + msg.getPlainBody()).replace(/\s+/g, ' ').trim().slice(0, 600);

    var timestamp = String(Date.now());
    var nonce = Utilities.getUuid().replace(/-/g, '') + timestamp.slice(-4);
    var bodyStr = JSON.stringify({
      sourcePackage: 'cloud.gmail.bank_alert',
      rawText: text,
    });
    var sigPayload = timestamp + '.' + nonce + '.' + bodyStr;
    var rawHmac = Utilities.computeHmacSha256Signature(sigPayload, GATEWAY_HMAC_SECRET);
    var sigHex = rawHmac
      .map(function (b) {
        var v = (b < 0 ? b + 256 : b).toString(16);
        return v.length === 1 ? '0' + v : v;
      })
      .join('');

    var resp = UrlFetchApp.fetch(GATEWAY_URL, {
      method: 'post',
      contentType: 'application/json',
      headers: {
        'X-Gateway-Timestamp': timestamp,
        'X-Gateway-Nonce': nonce,
        'X-Gateway-Signature': sigHex,
      },
      payload: bodyStr,
      muteHttpExceptions: true,
    });

    if (resp.getResponseCode() >= 200 && resp.getResponseCode() < 300) {
      thread.addLabel(label);
    }
  }
}
