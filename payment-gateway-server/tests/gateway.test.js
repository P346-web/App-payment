const test = require('node:test');
const assert = require('node:assert/strict');
const {
  normalizeAdminEmails,
  isAllowedAdminEmail,
  isValidOrderId,
  normalizeUtr,
  isValidUtr,
  isValidReference,
  isValidUpiId,
  isValidIfsc,
  isValidBankAccount,
  maskAccountNumber,
  parseBoundedInt,
  parseCreditAlertText,
  computeHmacSignature,
  verifyHmacRequest,
  escapeHtml,
  sanitizePublicHost,
  isVipDepositAllowed,
  createSlidingWindowLimiter,
} = require('../lib/security');
const { renderCheckoutPage, renderStatusPage } = require('../lib/views');

test('admin allowlist locks strictly to zerox@gmail.com by default', () => {
  const allowlist = normalizeAdminEmails('');
  assert.equal(isAllowedAdminEmail('zerox@gmail.com', allowlist), true);
  assert.equal(isAllowedAdminEmail('  ZeroX@Gmail.com ', allowlist), true);
  assert.equal(isAllowedAdminEmail('player@gmail.com', allowlist), false);
  assert.equal(isAllowedAdminEmail('', allowlist), false);
});

test('HMAC verification accepts valid fresh request and rejects replays or tampering', () => {
  const secret = 'super-strong-secret-key-32-chars!!';
  const now = 1_700_000_000_000;
  const nonce = 'nonce_abc_12345';
  const rawBody = JSON.stringify({ amount: 100, utr: '412345678901' });
  const sig = computeHmacSignature(secret, now, nonce, rawBody);
  const seen = new Map();

  const okRes = verifyHmacRequest({
    secret,
    timestamp: now,
    nonce,
    signature: sig,
    rawBody,
    seenNonces: seen,
    nowMs: now + 5000,
  });
  assert.equal(okRes.ok, true);

  const replayRes = verifyHmacRequest({
    secret,
    timestamp: now,
    nonce,
    signature: sig,
    rawBody,
    seenNonces: seen,
    nowMs: now + 6000,
  });
  assert.equal(replayRes.ok, false);
  assert.equal(replayRes.code, 409);

  const tamperedRes = verifyHmacRequest({
    secret,
    timestamp: now,
    nonce: 'nonce_fresh_999',
    signature: sig,
    rawBody: JSON.stringify({ amount: 99999, utr: '412345678901' }),
    seenNonces: seen,
    nowMs: now + 7000,
  });
  assert.equal(tamperedRes.ok, false);
  assert.equal(tamperedRes.code, 401);
});

test('UTR, orderId, UPI, IFSC, bank account masking, and bounded int validate safely', () => {
  assert.equal(normalizeUtr('UTR 4123-4567-8901'), '412345678901');
  assert.equal(isValidUtr('412345678901'), true);
  assert.equal(isValidUtr('12345'), false);
  assert.equal(isValidOrderId('OKW1730000123'), true);
  assert.equal(isValidOrderId('../users'), false);
  assert.equal(escapeHtml('<script>alert(1)</script>'), '&lt;script&gt;alert(1)&lt;&#x2F;script&gt;');

  assert.equal(isValidUpiId('zerox@okaxis'), true);
  assert.equal(isValidUpiId('bad upi'), false);
  assert.equal(isValidIfsc('HDFC0001234'), true);
  assert.equal(isValidIfsc('INVALID123'), false);
  assert.equal(isValidBankAccount('123456789012'), true);
  assert.equal(isValidBankAccount('12345'), false);
  assert.equal(maskAccountNumber('123456789012'), 'XXXXXXXX9012');
  assert.equal(isValidReference('UTR_412345678901'), true);
  assert.equal(parseBoundedInt('abc', 50, 10, 100), 50);
  assert.equal(parseBoundedInt('999', 50, 10, 100), 100);
});

test('public host sanitization, VIP minDeposit, rate limiter IP, and closed checkout page hold', () => {
  assert.equal(sanitizePublicHost('gateway.okwin.app'), 'gateway.okwin.app');
  assert.equal(sanitizePublicHost('localhost:8080'), '');
  assert.equal(sanitizePublicHost('127.0.0.1'), '');
  assert.equal(sanitizePublicHost('192.168.1.5'), '');
  assert.equal(sanitizePublicHost('evil.com/redirect?x=1'), '');
  assert.equal(sanitizePublicHost('user@evil.com'), '');

  assert.equal(isVipDepositAllowed({}, 50, 25), false);
  assert.equal(isVipDepositAllowed({}, 50, 50), true);
  assert.equal(isVipDepositAllowed({ vipExpiry: new Date(Date.now() + 86_400_000).toISOString() }, 50, 25), true);

  // Rate limiter must ignore spoofed X-Forwarded-For headers and track req.ip
  const limiter = createSlidingWindowLimiter({ windowMs: 60_000, maxRequests: 2 });
  let statusCode = 200;
  const fakeRes = {
    status(c) {
      statusCode = c;
      return this;
    },
    json() {
      return this;
    },
  };
  let nextCount = 0;
  limiter({ ip: '203.0.113.10', headers: { 'x-forwarded-for': '1.1.1.1' } }, fakeRes, () => { nextCount += 1; });
  limiter({ ip: '203.0.113.10', headers: { 'x-forwarded-for': '2.2.2.2' } }, fakeRes, () => { nextCount += 1; });
  limiter({ ip: '203.0.113.10', headers: { 'x-forwarded-for': '3.3.3.3' } }, fakeRes, () => { nextCount += 1; });
  assert.equal(nextCount, 2);
  assert.equal(statusCode, 429);

  // Closed checkout page must NOT expose active upi://pay link
  const closedHtml = renderCheckoutPage({
    orderId: 'OKW123456',
    amount: 100,
    upiId: 'merchant@okaxis',
    upiUri: 'upi://pay?pa=merchant@okaxis&am=100',
    status: 'Success',
    expiresAtMillis: Date.now() + 60_000,
  });
  assert.equal(closedHtml.includes('upi://pay?'), false);
  assert.equal(closedHtml.includes('Payment Link Closed'), true);
});

test('cloud bank-email credit alert parser extracts INR amount and 12-digit UTR safely', () => {
  const credit = parseCreditAlertText('Dear Customer, Rs. 250.00 credited to a/c XX1234 via UPI Ref 412345678901.');
  assert.equal(credit.amount, 250);
  assert.equal(credit.utr, '412345678901');

  const debit = parseCreditAlertText('Rs. 500 debited from your account via UPI Ref 412345678901.');
  assert.equal(debit, null);
});

test('status page renders valid HTML with project and admin info', () => {
  const html = renderStatusPage({
    projectId: 'okwin-esports',
    adminEmails: ['zerox@gmail.com'],
  });
  assert.equal(html.includes('Okwin Payment Gateway'), true);
  assert.equal(html.includes('okwin-esports'), true);
  assert.equal(html.includes('zerox@gmail.com'), true);
  assert.equal(html.includes('/health'), true);
});


