const crypto = require('crypto');

const DEFAULT_ADMIN_EMAIL = 'zerox@gmail.com';
const SAFE_ID_REGEX = /^[A-Za-z0-9_-]{6,64}$/;
const SAFE_NONCE_REGEX = /^[A-Za-z0-9_-]{8,128}$/;
const SAFE_UTR_REGEX = /^\d{12}$/;
const SAFE_REF_REGEX = /^[A-Za-z0-9_-]{6,32}$/;
const SAFE_HEX_REGEX = /^[0-9a-f]{64}$/i;
const SAFE_UPI_REGEX = /^[A-Za-z0-9._-]{2,64}@[A-Za-z0-9.-]{2,64}$/;
const SAFE_IFSC_REGEX = /^[A-Z]{4}0[A-Z0-9]{6}$/;
const SAFE_BANK_ACC_REGEX = /^\d{9,18}$/;

function normalizeAdminEmails(rawEnv) {
  const source = typeof rawEnv === 'string' && rawEnv.trim() ? rawEnv : DEFAULT_ADMIN_EMAIL;
  const set = new Set(
    source
      .split(',')
      .map((item) => item.trim().toLowerCase())
      .filter(Boolean),
  );
  if (set.size === 0) {
    set.add(DEFAULT_ADMIN_EMAIL);
  }
  return set;
}

function isAllowedAdminEmail(email, allowlist) {
  if (typeof email !== 'string') return false;
  const normalized = email.trim().toLowerCase();
  if (!normalized) return false;
  return allowlist.has(normalized);
}

function isValidOrderId(orderId) {
  return typeof orderId === 'string' && SAFE_ID_REGEX.test(orderId.trim());
}

function normalizeUtr(raw) {
  if (typeof raw !== 'string' && typeof raw !== 'number') return '';
  return String(raw).replace(/\D+/g, '').slice(0, 12);
}

function isValidUtr(utr) {
  return typeof utr === 'string' && SAFE_UTR_REGEX.test(utr);
}

function isValidReference(ref) {
  return typeof ref === 'string' && SAFE_REF_REGEX.test(ref.trim());
}

function isValidUpiId(upiId) {
  return typeof upiId === 'string' && SAFE_UPI_REGEX.test(upiId.trim());
}

function isValidIfsc(ifsc) {
  return typeof ifsc === 'string' && SAFE_IFSC_REGEX.test(ifsc.trim().toUpperCase());
}

function isValidBankAccount(accountNumber) {
  return typeof accountNumber === 'string' && SAFE_BANK_ACC_REGEX.test(accountNumber.replace(/\s+/g, ''));
}

function maskAccountNumber(accountNumber) {
  const digits = String(accountNumber || '').replace(/\s+/g, '');
  if (digits.length <= 4) return '****';
  return `${'X'.repeat(Math.max(4, digits.length - 4))}${digits.slice(-4)}`;
}

function parseBoundedInt(raw, fallback, min, max) {
  const n = Number(raw);
  if (!Number.isFinite(n)) return fallback;
  return Math.max(min, Math.min(max, Math.trunc(n)));
}

function computeHmacSignature(secret, timestamp, nonce, rawBody) {
  const payload = `${String(timestamp)}.${String(nonce)}.${String(rawBody || '')}`;
  return crypto.createHmac('sha256', String(secret)).update(payload, 'utf8').digest('hex');
}

function verifyHmacRequest({
  secret,
  timestamp,
  nonce,
  signature,
  rawBody,
  maxSkewSeconds = 120,
  seenNonces,
  nowMs = Date.now(),
}) {
  if (typeof secret !== 'string' || secret.trim().length < 16) {
    return { ok: false, code: 503, error: 'Gateway HMAC secret is not configured.' };
  }
  const tsNum = Number(timestamp);
  if (!Number.isFinite(tsNum) || tsNum <= 0) {
    return { ok: false, code: 401, error: 'Missing or invalid request timestamp.' };
  }
  const tsMs = tsNum < 1e12 ? tsNum * 1000 : tsNum;
  const skewMs = Math.abs(nowMs - tsMs);
  if (skewMs > maxSkewSeconds * 1000) {
    return { ok: false, code: 401, error: 'Expired request timestamp.' };
  }
  if (typeof nonce !== 'string' || !SAFE_NONCE_REGEX.test(nonce)) {
    return { ok: false, code: 401, error: 'Invalid request nonce.' };
  }
  if (typeof signature !== 'string' || !SAFE_HEX_REGEX.test(signature)) {
    return { ok: false, code: 401, error: 'Invalid HMAC signature format.' };
  }

  const expectedHex = computeHmacSignature(secret, timestamp, nonce, rawBody);
  const expectedBuf = Buffer.from(expectedHex, 'hex');
  const providedBuf = Buffer.from(signature.toLowerCase(), 'hex');
  if (expectedBuf.length !== providedBuf.length || !crypto.timingSafeEqual(expectedBuf, providedBuf)) {
    return { ok: false, code: 401, error: 'Signature verification failed.' };
  }

  if (seenNonces instanceof Map) {
    for (const [k, exp] of seenNonces.entries()) {
      if (exp <= nowMs) seenNonces.delete(k);
    }
    if (seenNonces.has(nonce)) {
      return { ok: false, code: 409, error: 'Replay request rejected.' };
    }
    seenNonces.set(nonce, nowMs + maxSkewSeconds * 1000);
  }

  return { ok: true };
}

function escapeHtml(value) {
  return String(value ?? '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;')
    .replace(/\//g, '&#x2F;');
}

function buildUpiUri({ upiId, merchantName, orderId, amount, note }) {
  const cleanUpi = String(upiId || '').trim();
  if (!isValidUpiId(cleanUpi)) return '';
  const params = new URLSearchParams({
    pa: cleanUpi,
    pn: String(merchantName || 'Okwin eSports').trim().slice(0, 48),
    tr: String(orderId).trim(),
    tn: String(note || `OKWIN ${String(orderId).trim()}`).slice(0, 50),
    am: String(Number(amount)),
    cu: 'INR',
  });
  return `upi://pay?${params.toString()}`;
}

function isPrivateOrLocalHost(hostWithoutPort) {
  const h = String(hostWithoutPort || '').trim().toLowerCase();
  if (!h) return true;
  return (
    h === 'localhost' ||
    h === '::1' ||
    h === '[::1]' ||
    h === '0.0.0.0' ||
    h.endsWith('.local') ||
    h.endsWith('.internal') ||
    h.startsWith('127.') ||
    h.startsWith('10.') ||
    h.startsWith('192.168.') ||
    h.startsWith('169.254.') ||
    /^172\.(1[6-9]|2\d|3[0-1])\./.test(h)
  );
}

function sanitizePublicHost(rawHost) {
  if (typeof rawHost !== 'string') return '';
  const host = rawHost.trim().toLowerCase();
  if (!host || host.length > 253) return '';
  if (!/^[a-z0-9.-]+(?::\d{1,5})?$/.test(host)) return '';
  if (host.includes('..')) return '';
  const hostOnly = host.split(':')[0];
  if (isPrivateOrLocalHost(hostOnly)) return '';
  return host;
}

function isVipDepositAllowed(userData, minDeposit, amount) {
  const baseMin = Math.max(1, Number(minDeposit || 10));
  if (!Number.isInteger(amount) || amount < 1 || amount > 100000) return false;
  if (amount >= baseMin) return true;
  const vipExpiryRaw = userData?.vipExpiry;
  let vipMs = 0;
  if (typeof vipExpiryRaw === 'string') {
    vipMs = Date.parse(vipExpiryRaw) || 0;
  } else if (vipExpiryRaw && typeof vipExpiryRaw.toMillis === 'function') {
    vipMs = vipExpiryRaw.toMillis();
  } else if (typeof vipExpiryRaw === 'number') {
    vipMs = vipExpiryRaw < 1e11 ? vipExpiryRaw * 1000 : vipExpiryRaw;
  }
  const vipActive = vipMs > Date.now();
  const effectiveMin = vipActive ? Math.max(1, Math.floor(baseMin / 2)) : baseMin;
  return amount >= effectiveMin;
}

function createSlidingWindowLimiter({ windowMs = 60_000, maxRequests = 60 } = {}) {
  const buckets = new Map();
  return function rateLimitMiddleware(req, res, next) {
    const now = Date.now();
    // Trust Express's resolved req.ip (uses rightmost trusted proxy hop) to prevent X-Forwarded-For spoofing
    const ip = String(req.ip || req.socket?.remoteAddress || 'unknown').trim() || 'unknown';
    const entry = buckets.get(ip);
    if (!entry || entry.resetAt <= now) {
      buckets.set(ip, { count: 1, resetAt: now + windowMs });
      if (buckets.size > 5000) {
        for (const [k, v] of buckets.entries()) {
          if (v.resetAt <= now) buckets.delete(k);
        }
      }
      return next();
    }
    entry.count += 1;
    if (entry.count > maxRequests) {
      return res.status(429).json({ error: 'Too many requests. Please slow down.' });
    }
    return next();
  };
}

function parseCreditAlertText(rawText) {
  const combined = String(rawText || '').replace(/\s+/g, ' ').trim();
  if (!combined) return null;
  const creditRe = /\b(received|credited|deposited|paid you|sent you)\b/i;
  const ignoreRe = /\b(debited|sent to|paid to|failed|declined|otp|request|requested|expired)\b/i;
  if (!creditRe.test(combined)) return null;
  if (ignoreRe.test(combined) && !/\b(credited|received)\b/i.test(combined)) return null;

  const amtMatch = combined.match(/(?:₹|rs\.?|inr)\s*([0-9][0-9,]*(?:\.[0-9]{1,2})?)/i);
  if (!amtMatch) return null;
  const parsedAmount = Math.round(Number(amtMatch[1].replace(/,/g, '')));
  if (!Number.isInteger(parsedAmount) || parsedAmount <= 0 || parsedAmount > 100000) return null;

  const utrMatch = combined.match(/(?:utr|ref(?:erence)?|txn|upi\s*ref|rrn|imps)?[:\s#-]*(\d{12})\b/i);
  const utr = utrMatch && utrMatch[1] ? normalizeUtr(utrMatch[1]) : '';
  return {
    amount: parsedAmount,
    utr: isValidUtr(utr) ? utr : '',
    rawText: combined.slice(0, 300),
  };
}

module.exports = {
  DEFAULT_ADMIN_EMAIL,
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
  buildUpiUri,
  isPrivateOrLocalHost,
  sanitizePublicHost,
  isVipDepositAllowed,
  createSlidingWindowLimiter,
};
