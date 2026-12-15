const express = require('express');
const admin = require('firebase-admin');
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
  verifyHmacRequest,
  buildUpiUri,
  sanitizePublicHost,
  isVipDepositAllowed,
  createSlidingWindowLimiter,
} = require('./lib/security');
const { renderCheckoutPage, renderStatusPage } = require('./lib/views');

const PORT = parseBoundedInt(process.env.PORT, 8080, 1, 65535);
const PROJECT_ID = (process.env.FIREBASE_PROJECT_ID || 'okwin-esports').trim();
const ADMIN_EMAILS = normalizeAdminEmails(process.env.ADMIN_EMAILS);
const GATEWAY_HMAC_SECRET = (process.env.GATEWAY_HMAC_SECRET || '').trim();
const MAX_SKEW_SECONDS = parseBoundedInt(process.env.UTR_WEBHOOK_MAX_SKEW_SECONDS, 120, 30, 300);
const CONFIGURED_PUBLIC_BASE_URL = (() => {
  const raw = String(process.env.PUBLIC_BASE_URL || '').trim().replace(/\/+$/, '');
  if (!raw) return '';
  try {
    const parsed = new URL(raw);
    if (parsed.protocol !== 'https:' || !sanitizePublicHost(parsed.host)) return '';
    return parsed.origin + parsed.pathname.replace(/\/+$/, '');
  } catch {
    return '';
  }
})();
const ALLOWED_ORIGINS = new Set(
  (process.env.ALLOWED_ORIGINS || '')
    .split(',')
    .map((s) => s.trim())
    .filter(Boolean),
);

function initFirebaseAdmin() {
  if (admin.apps.length > 0) return admin.app();
  const saJson = (process.env.FIREBASE_SERVICE_ACCOUNT_JSON || '').trim();
  if (saJson) {
    const credentialObj = JSON.parse(saJson);
    return admin.initializeApp({
      credential: admin.credential.cert(credentialObj),
      projectId: PROJECT_ID,
    });
  }
  return admin.initializeApp({
    credential: admin.credential.applicationDefault(),
    projectId: PROJECT_ID,
  });
}

initFirebaseAdmin();
const db = admin.firestore();
const seenNonces = new Map();

const app = express();
app.disable('x-powered-by');
app.set('trust proxy', 1);

// Capture exact raw body for HMAC verification on signed gateway requests
app.use(
  express.json({
    limit: '64kb',
    verify: (req, _res, buf) => {
      req.rawBody = buf.toString('utf8');
    },
  }),
);

// Strict security headers
app.use((req, res, next) => {
  res.setHeader('X-Content-Type-Options', 'nosniff');
  res.setHeader('Referrer-Policy', 'no-referrer');
  res.setHeader('X-Frame-Options', 'DENY');
  res.setHeader('X-Permitted-Cross-Domain-Policies', 'none');
  res.setHeader('Cross-Origin-Resource-Policy', 'same-site');
  const forwardedProto = String(req.headers['x-forwarded-proto'] || '').split(',')[0].trim().toLowerCase();
  if (req.secure || forwardedProto === 'https') {
    res.setHeader('Strict-Transport-Security', 'max-age=31536000; includeSubDomains');
  }
  res.setHeader(
    'Content-Security-Policy',
    "default-src 'self'; style-src 'unsafe-inline'; img-src 'self' data:; frame-ancestors 'none';",
  );
  const origin = req.headers.origin;
  if (origin && ALLOWED_ORIGINS.has(origin)) {
    res.setHeader('Access-Control-Allow-Origin', origin);
    res.setHeader('Vary', 'Origin');
    res.setHeader('Access-Control-Allow-Headers', 'Authorization, Content-Type, X-Gateway-Timestamp, X-Gateway-Nonce, X-Gateway-Signature');
    res.setHeader('Access-Control-Allow-Methods', 'GET, POST, OPTIONS');
  }
  if (req.method === 'OPTIONS') {
    return res.status(204).end();
  }
  return next();
});

const generalLimiter = createSlidingWindowLimiter({ windowMs: 60_000, maxRequests: 120 });
const strictWriteLimiter = createSlidingWindowLimiter({ windowMs: 60_000, maxRequests: 35 });

function extractBearerToken(req) {
  const header = (req.headers.authorization || '').toString();
  if (!header.startsWith('Bearer ')) return '';
  return header.slice(7).trim();
}

async function requireAuthenticatedUser(req, res, next) {
  try {
    const token = extractBearerToken(req);
    if (!token) return res.status(401).json({ error: 'Missing bearer token.' });
    const decoded = await admin.auth().verifyIdToken(token, true);
    const email = (decoded.email || '').trim().toLowerCase();
    if (!decoded.uid) {
      return res.status(401).json({ error: 'Invalid user token.' });
    }
    req.auth = {
      uid: decoded.uid,
      email,
      emailVerified: Boolean(decoded.email_verified),
    };
    return next();
  } catch (err) {
    return res.status(401).json({ error: 'Invalid or expired authentication token.' });
  }
}

async function requireGatewayAdmin(req, res, next) {
  return requireAuthenticatedUser(req, res, () => {
    if (!isAllowedAdminEmail(req.auth.email, ADMIN_EMAILS)) {
      return res.status(403).json({ error: 'Access denied: admin email zerox@gmail.com required.' });
    }
    return next();
  });
}

async function verifySignedGatewayHmac(req, res, next) {
  const check = verifyHmacRequest({
    secret: GATEWAY_HMAC_SECRET,
    timestamp: req.headers['x-gateway-timestamp'],
    nonce: req.headers['x-gateway-nonce'],
    signature: req.headers['x-gateway-signature'],
    rawBody: req.rawBody || '',
    maxSkewSeconds: MAX_SKEW_SECONDS,
    seenNonces,
  });
  if (!check.ok) {
    return res.status(check.code).json({ error: check.error });
  }
  // Persist nonce in Firestore too so multi-instance replays are blocked
  try {
    const nonce = String(req.headers['x-gateway-nonce']);
    const nonceRef = db.collection('used_nonces').doc(nonce);
    await db.runTransaction(async (tx) => {
      const snap = await tx.get(nonceRef);
      if (snap.exists) {
        const err = new Error('Replay request rejected.');
        err.statusCode = 409;
        throw err;
      }
      tx.set(nonceRef, {
        createdAtMs: Date.now(),
        expiresAtMs: Date.now() + MAX_SKEW_SECONDS * 1000,
      });
    });
    return next();
  } catch (err) {
    return res.status(err.statusCode || 500).json({ error: err.message || 'Nonce validation failed.' });
  }
}

async function loadMerchantSettings() {
  const [generalSnap, gatewaySnap] = await Promise.all([
    db.collection('settings').doc('general').get(),
    db.collection('settings').doc('paymentGateway').get(),
  ]);
  const general = generalSnap.exists ? generalSnap.data() || {} : {};
  const gw = gatewaySnap.exists ? gatewaySnap.data() || {} : {};
  return {
    upiId: String(general.upiId || '').trim(),
    appName: String(general.appName || 'Okwin eSports').trim(),
    minDeposit: parseBoundedInt(general.minDeposit, 10, 1, 100000),
    provider: String(gw.provider || 'Okwin Own Gateway').trim() || 'Okwin Own Gateway',
    timeoutSeconds: parseBoundedInt(gw.timeoutSeconds, 300, 60, 900),
    enabled: gw.enabled !== false,
  };
}

async function ensureVaultInitialized() {
  const vaultRef = db.collection('gateway_vault').doc('summary');
  const existing = await vaultRef.get();
  if (existing.exists) {
    const d = existing.data() || {};
    return {
      totalCollected: Number(d.totalCollected || 0),
      totalWithdrawn: Number(d.totalWithdrawn || 0),
      pendingWithdrawal: Number(d.pendingWithdrawal || 0),
      availableBalance: Number(d.availableBalance || 0),
    };
  }

  // Reconcile once from historical credited orders and payouts
  const [ordersSnap, payoutsSnap] = await Promise.all([
    db.collection('payment_orders').where('credited', '==', true).get(),
    db.collection('gateway_payouts').get(),
  ]);

  let totalCollected = 0;
  ordersSnap.forEach((doc) => {
    const d = doc.data() || {};
    if (d.status === 'Success') {
      totalCollected += Math.max(0, Math.round(Number(d.amount || 0)));
    }
  });

  let totalWithdrawn = 0;
  let pendingWithdrawal = 0;
  payoutsSnap.forEach((doc) => {
    const d = doc.data() || {};
    const amt = Math.max(0, Math.round(Number(d.amount || 0)));
    if (d.status === 'Completed') totalWithdrawn += amt;
    else if (d.status === 'Processing') pendingWithdrawal += amt;
  });

  const availableBalance = Math.max(0, totalCollected - totalWithdrawn - pendingWithdrawal);
  const seeded = await db.runTransaction(async (tx) => {
    const snap = await tx.get(vaultRef);
    if (snap.exists) {
      const d = snap.data() || {};
      return {
        totalCollected: Number(d.totalCollected || 0),
        totalWithdrawn: Number(d.totalWithdrawn || 0),
        pendingWithdrawal: Number(d.pendingWithdrawal || 0),
        availableBalance: Number(d.availableBalance || 0),
      };
    }
    tx.set(vaultRef, {
      totalCollected,
      totalWithdrawn,
      pendingWithdrawal,
      availableBalance,
      initializedAt: admin.firestore.FieldValue.serverTimestamp(),
      updatedAt: admin.firestore.FieldValue.serverTimestamp(),
    });
    return { totalCollected, totalWithdrawn, pendingWithdrawal, availableBalance };
  });

  return seeded;
}

async function creditOrderAtomic({ orderId, utr = '', matchedBy, expectedAmount = null, adminEmail }) {
  const cleanUtr = normalizeUtr(utr);
  if (utr && !isValidUtr(cleanUtr)) {
    const err = new Error('Invalid 12-digit UTR.');
    err.statusCode = 400;
    throw err;
  }

  // Ensure vault baseline exists before running the order credit transaction
  await ensureVaultInitialized();

  return db.runTransaction(async (tx) => {
    const orderRef = db.collection('payment_orders').doc(orderId);
    const utrRef = cleanUtr ? db.collection('utr_locks').doc(cleanUtr) : null;
    const vaultRef = db.collection('gateway_vault').doc('summary');

    const [orderSnap, utrSnap, vaultSnap] = await Promise.all([
      tx.get(orderRef),
      utrRef ? tx.get(utrRef) : Promise.resolve(null),
      tx.get(vaultRef),
    ]);

    if (!orderSnap.exists) {
      const err = new Error('Payment order not found.');
      err.statusCode = 404;
      throw err;
    }
    const order = orderSnap.data() || {};
    if (order.credited === true || order.status === 'Success') {
      return { alreadyCredited: true, orderId, amount: Number(order.amount || 0), utr: order.utr || cleanUtr };
    }
    if (order.status === 'Cancelled' || order.status === 'Failed' || order.status === 'Expired') {
      const err = new Error(`Order is ${order.status} and cannot be credited.`);
      err.statusCode = 409;
      throw err;
    }

    const orderAmount = Number(order.amount || 0);
    if (!Number.isInteger(orderAmount) || orderAmount <= 0) {
      const err = new Error('Corrupt order amount.');
      err.statusCode = 400;
      throw err;
    }
    if (expectedAmount !== null && Math.round(Number(expectedAmount)) !== orderAmount) {
      const err = new Error('Payment amount mismatch.');
      err.statusCode = 409;
      throw err;
    }

    if (utrRef && utrSnap && utrSnap.exists && utrSnap.data()?.orderId !== orderId) {
      const err = new Error('Duplicate UTR already claimed on another order.');
      err.statusCode = 409;
      throw err;
    }

    const userRef = db.collection('users').doc(String(order.userId));
    const userSnap = await tx.get(userRef);
    if (!userSnap.exists) {
      const err = new Error('Player account not found.');
      err.statusCode = 404;
      throw err;
    }

    if (utrRef) {
      tx.set(utrRef, {
        orderId,
        userId: order.userId,
        amount: orderAmount,
        lockedAt: admin.firestore.FieldValue.serverTimestamp(),
      });
    }

    const finalUtr = cleanUtr || String(order.utr || '');
    tx.update(orderRef, {
      status: 'Success',
      credited: true,
      utr: finalUtr,
      matchedBy,
      verifiedByEmail: adminEmail,
      verifiedAt: admin.firestore.FieldValue.serverTimestamp(),
      updatedAt: admin.firestore.FieldValue.serverTimestamp(),
    });

    tx.update(userRef, {
      'wallets.deposit': admin.firestore.FieldValue.increment(orderAmount),
    });

    if (vaultSnap.exists) {
      tx.update(vaultRef, {
        totalCollected: admin.firestore.FieldValue.increment(orderAmount),
        availableBalance: admin.firestore.FieldValue.increment(orderAmount),
        updatedAt: admin.firestore.FieldValue.serverTimestamp(),
      });
    } else {
      tx.set(vaultRef, {
        totalCollected: orderAmount,
        totalWithdrawn: 0,
        pendingWithdrawal: 0,
        availableBalance: orderAmount,
        initializedAt: admin.firestore.FieldValue.serverTimestamp(),
        updatedAt: admin.firestore.FieldValue.serverTimestamp(),
      });
    }

    const txRef = db.collection('transactions').doc(`pay_${orderId}`);
    tx.set(txRef, {
      userId: order.userId,
      type: 'Deposit',
      amount: orderAmount,
      status: 'Success',
      orderId,
      utr: finalUtr,
      provider: order.provider || 'Okwin Own Gateway',
      desc: finalUtr ? `Auto-Verified (${finalUtr})` : `Verified by ${matchedBy}`,
      date: admin.firestore.FieldValue.serverTimestamp(),
      createdAt: admin.firestore.FieldValue.serverTimestamp(),
    });

    const notifRef = db.collection('notifications').doc(`notif_pay_${orderId}`);
    tx.set(notifRef, {
      userId: order.userId,
      title: 'Deposit Credited',
      body: `₹${orderAmount} added to your Deposit Wallet (Order ${orderId}).`,
      message: `₹${orderAmount} added to your Deposit Wallet (Order ${orderId}).`,
      read: false,
      createdAt: admin.firestore.FieldValue.serverTimestamp(),
    });

    return { alreadyCredited: false, orderId, amount: orderAmount, utr: finalUtr };
  });
}

app.get('/', generalLimiter, (req, res) => {
  if (req.accepts('html', 'json') === 'json') {
    return res.json({
      ok: true,
      service: 'okwin-payment-gateway',
      status: 'online',
      projectId: PROJECT_ID,
      healthEndpoint: '/health',
      cronEndpoint: '/api/cron/reconcile',
      cloudWebhook: '/api/webhook/cloud-alert',
    });
  }
  return res.type('html').send(
    renderStatusPage({
      projectId: PROJECT_ID,
      adminEmails: Array.from(ADMIN_EMAILS),
    }),
  );
});

app.get('/health', (_req, res) => {
  res.json({ ok: true, service: 'okwin-payment-gateway', projectId: PROJECT_ID });
});

app.get('/pay/:orderId', generalLimiter, async (req, res) => {
  try {
    const orderId = String(req.params.orderId || '').trim();
    if (!isValidOrderId(orderId)) {
      return res.status(400).send('Invalid order reference.');
    }
    const snap = await db.collection('payment_orders').doc(orderId).get();
    if (!snap.exists) {
      return res.status(404).send('Order not found.');
    }
    const d = snap.data() || {};
    const expiresAtMillis =
      typeof d.expiresAtMs === 'number'
        ? d.expiresAtMs
        : d.expiresAt && typeof d.expiresAt.toMillis === 'function'
          ? d.expiresAt.toMillis()
          : Date.now() + 300_000;
    return res.type('html').send(
      renderCheckoutPage({
        orderId,
        amount: d.amount || 0,
        upiId: d.upiId || '',
        upiUri: d.upiUri || '',
        status: d.status || 'Created',
        expiresAtMillis,
      }),
    );
  } catch (err) {
    return res.status(500).send('Unable to load checkout page.');
  }
});

// ================= PLAYER ENDPOINTS (used by Okwin eSports app) =================

app.post('/api/orders/create', strictWriteLimiter, requireAuthenticatedUser, async (req, res) => {
  try {
    const [cfg, userSnap] = await Promise.all([
      loadMerchantSettings(),
      db.collection('users').doc(req.auth.uid).get(),
    ]);

    if (!cfg.enabled) {
      return res.status(503).json({ error: 'Payment gateway is currently disabled by admin.' });
    }
    if (!cfg.upiId || !isValidUpiId(cfg.upiId)) {
      return res.status(503).json({ error: 'Merchant UPI ID is not configured.' });
    }
    if (!userSnap.exists) {
      return res.status(404).json({ error: 'Player profile not found.' });
    }
    const userData = userSnap.data() || {};
    if (String(userData.status || '').trim().toLowerCase() === 'blocked') {
      return res.status(403).json({ error: 'Account blocked by admin.' });
    }

    const amount = Number(req.body?.amount);
    if (!Number.isInteger(amount) || amount < 1 || amount > 100000) {
      return res.status(400).json({ error: 'Amount must be a whole number between ₹1 and ₹1,00,000.' });
    }
    if (amount < cfg.minDeposit && !isVipDepositAllowed(userData, cfg.minDeposit, amount)) {
      return res.status(400).json({ error: `Minimum deposit is ₹${cfg.minDeposit}.` });
    }

    const requestedOrderId = String(req.body?.orderId || '').trim();
    const orderId = isValidOrderId(requestedOrderId)
      ? requestedOrderId
      : `OKW${Date.now()}${Math.floor(1000 + Math.random() * 9000)}`;

    const nowMs = Date.now();
    const expiresAtMillis = nowMs + cfg.timeoutSeconds * 1000;
    const upiUri = buildUpiUri({
      upiId: cfg.upiId,
      merchantName: cfg.appName,
      orderId,
      amount,
    });
    const safeHost = sanitizePublicHost(req.get('host') || '');
    const forwardedProto = String(req.headers['x-forwarded-proto'] || '').split(',')[0].trim().toLowerCase();
    const proto = req.secure || forwardedProto === 'https' ? 'https' : req.protocol;
    const publicBase = (
      CONFIGURED_PUBLIC_BASE_URL || (safeHost && proto === 'https' ? `https://${safeHost}` : '')
    ).replace(/\/+$/, '');
    const paymentUrl = publicBase ? `${publicBase}/pay/${encodeURIComponent(orderId)}` : '';

    const orderRef = db.collection('payment_orders').doc(orderId);
    try {
      await orderRef.create({
        orderId,
        userId: req.auth.uid,
        userEmail: req.auth.email,
        amount,
        upiId: cfg.upiId,
        upiUri,
        paymentUrl,
        provider: cfg.provider,
        status: 'Created',
        utr: '',
        credited: false,
        createdAtMs: nowMs,
        expiresAtMs: expiresAtMillis,
        createdAt: admin.firestore.FieldValue.serverTimestamp(),
        expiresAt: admin.firestore.Timestamp.fromMillis(expiresAtMillis),
        updatedAt: admin.firestore.FieldValue.serverTimestamp(),
      });
    } catch (createErr) {
      if (createErr?.code === 6 || String(createErr?.message || '').includes('ALREADY_EXISTS')) {
        return res.status(409).json({ error: 'Order ID already exists.' });
      }
      throw createErr;
    }

    return res.json({
      orderId,
      upiId: cfg.upiId,
      upiUri,
      paymentUrl,
      provider: cfg.provider,
      expiresAtMillis,
    });
  } catch (err) {
    return res.status(500).json({ error: 'Failed to create payment order.' });
  }
});

app.get('/api/orders/verify', generalLimiter, requireAuthenticatedUser, async (req, res) => {
  try {
    const orderId = String(req.query.orderId || '').trim();
    if (!isValidOrderId(orderId)) {
      return res.status(400).json({ error: 'Invalid orderId.' });
    }
    const orderRef = db.collection('payment_orders').doc(orderId);
    const snap = await orderRef.get();
    if (!snap.exists) {
      return res.status(404).json({ error: 'Order not found.' });
    }
    const d = snap.data() || {};
    if (d.userId !== req.auth.uid && !isAllowedAdminEmail(req.auth.email, ADMIN_EMAILS)) {
      return res.status(403).json({ error: 'Forbidden: order belongs to another player.' });
    }

    const expiresAtMs = Number(d.expiresAtMs || 0);
    if (!d.credited && d.status !== 'Success' && d.status !== 'Cancelled' && d.status !== 'Failed' && expiresAtMs > 0 && Date.now() >= expiresAtMs) {
      const failReason = 'Payment not received before session timeout.';
      await orderRef.update({
        status: 'Failed',
        failureReason: failReason,
        updatedAt: admin.firestore.FieldValue.serverTimestamp(),
      });
      return res.json({
        orderId,
        status: 'Failed',
        utr: d.utr || '',
        failureReason: failReason,
        cancelReason: '',
        credited: false,
      });
    }

    return res.json({
      orderId,
      status: d.status || 'Created',
      utr: d.utr || '',
      failureReason: d.failureReason || '',
      cancelReason: d.cancelReason || '',
      credited: Boolean(d.credited),
    });
  } catch (err) {
    return res.status(500).json({ error: 'Unable to verify order.' });
  }
});

app.post('/api/orders/submit-utr', strictWriteLimiter, requireAuthenticatedUser, async (req, res) => {
  try {
    const orderId = String(req.body?.orderId || '').trim();
    const cleanUtr = normalizeUtr(req.body?.utr);
    if (!isValidOrderId(orderId)) {
      return res.status(400).json({ error: 'Invalid orderId.' });
    }
    if (!isValidUtr(cleanUtr)) {
      return res.status(400).json({ error: 'Enter a valid 12-digit UTR number.' });
    }

    const userSnap = await db.collection('users').doc(req.auth.uid).get();
    if (userSnap.exists && String(userSnap.data()?.status || '').trim().toLowerCase() === 'blocked') {
      return res.status(403).json({ error: 'Account blocked by admin.' });
    }

    const orderRef = db.collection('payment_orders').doc(orderId);
    const utrRef = db.collection('utr_locks').doc(cleanUtr);
    const result = await db.runTransaction(async (tx) => {
      const [snap, utrLockSnap] = await Promise.all([tx.get(orderRef), tx.get(utrRef)]);
      if (!snap.exists) {
        const err = new Error('Order not found.');
        err.statusCode = 404;
        throw err;
      }
      const order = snap.data() || {};
      if (order.userId !== req.auth.uid) {
        const err = new Error('Forbidden.');
        err.statusCode = 403;
        throw err;
      }
      if (order.credited || order.status === 'Success') {
        return { orderId, utr: order.utr || cleanUtr, status: 'Success' };
      }
      if (order.status === 'Cancelled' || order.status === 'Failed' || order.status === 'Expired') {
        const err = new Error(`${order.status} order cannot accept UTR.`);
        err.statusCode = 409;
        throw err;
      }
      if (order.utr && String(order.utr).trim() !== '' && String(order.utr).trim() !== cleanUtr) {
        const err = new Error('UTR is already locked for this order.');
        err.statusCode = 409;
        throw err;
      }
      const exp = Number(order.expiresAtMs || 0);
      if (exp > 0 && Date.now() >= exp) {
        const err = new Error('Order session has expired.');
        err.statusCode = 409;
        throw err;
      }
      if (utrLockSnap.exists && utrLockSnap.data()?.orderId !== orderId) {
        const err = new Error('This UTR is already used by another order.');
        err.statusCode = 409;
        throw err;
      }
      tx.update(orderRef, {
        utr: cleanUtr,
        status: 'Verifying',
        updatedAt: admin.firestore.FieldValue.serverTimestamp(),
      });
      return { orderId, utr: cleanUtr, status: 'Verifying', orderAmount: Number(order.amount || 0) };
    });

    // Check if a cloud bank alert or queued UPI alert with this exact 12-digit UTR already arrived first
    if (result.status === 'Verifying') {
      const priorAlertsSnap = await db
        .collection('merchant_alerts')
        .where('utr', '==', cleanUtr)
        .limit(5)
        .get();
      const matchingAlert = priorAlertsSnap.docs.find((doc) => {
        const a = doc.data() || {};
        return !a.matchedOrderId && Math.round(Number(a.amount || 0)) === result.orderAmount;
      });
      if (matchingAlert) {
        const credited = await creditOrderAtomic({
          orderId,
          utr: cleanUtr,
          matchedBy: 'auto_cloud_reconcile',
          expectedAmount: result.orderAmount,
          adminEmail: String(matchingAlert.data()?.adminEmail || Array.from(ADMIN_EMAILS)[0] || 'zerox@gmail.com'),
        });
        await matchingAlert.ref.update({
          matchedOrderId: orderId,
          matchedBy: 'auto_cloud_reconcile',
          reconciledAtMs: Date.now(),
        });
        return res.json({ orderId, utr: credited.utr || cleanUtr, status: 'Success', credited: true });
      }
    }

    return res.json({ orderId: result.orderId, utr: result.utr, status: result.status });
  } catch (err) {
    return res.status(err.statusCode || 500).json({ error: err.message || 'Unable to submit UTR.' });
  }
});

app.post('/api/orders/cancel', strictWriteLimiter, requireAuthenticatedUser, async (req, res) => {
  try {
    const orderId = String(req.body?.orderId || '').trim();
    const reason = String(req.body?.reason || 'Cancelled by user').trim().slice(0, 120);
    if (!isValidOrderId(orderId)) {
      return res.status(400).json({ error: 'Invalid orderId.' });
    }
    const orderRef = db.collection('payment_orders').doc(orderId);
    const snap = await orderRef.get();
    if (!snap.exists) {
      return res.status(404).json({ error: 'Order not found.' });
    }
    const d = snap.data() || {};
    if (d.userId !== req.auth.uid && !isAllowedAdminEmail(req.auth.email, ADMIN_EMAILS)) {
      return res.status(403).json({ error: 'Forbidden.' });
    }
    if (d.credited || d.status === 'Success') {
      return res.status(409).json({ error: 'Order already succeeded.' });
    }
    await orderRef.update({
      status: 'Cancelled',
      cancelReason: reason,
      updatedAt: admin.firestore.FieldValue.serverTimestamp(),
    });
    return res.json({ ok: true, orderId, status: 'Cancelled' });
  } catch (err) {
    return res.status(500).json({ error: 'Unable to cancel order.' });
  }
});

// ================= STRICT ADMIN ENDPOINTS (zerox@gmail.com ONLY) =================

app.get('/api/admin/stats', generalLimiter, requireGatewayAdmin, async (_req, res) => {
  try {
    const [snap, vault] = await Promise.all([
      db.collection('payment_orders').orderBy('createdAtMs', 'desc').limit(200).get(),
      ensureVaultInitialized(),
    ]);
    let totalSuccessAmount = 0;
    let pendingCount = 0;
    let successCount = 0;
    snap.forEach((doc) => {
      const d = doc.data() || {};
      if (d.status === 'Success' && d.credited) {
        successCount += 1;
        totalSuccessAmount += Number(d.amount || 0);
      } else if (d.status === 'Created' || d.status === 'Verifying') {
        pendingCount += 1;
      }
    });
    return res.json({
      adminEmail: Array.from(ADMIN_EMAILS).join(', '),
      pendingCount,
      successCount,
      totalSuccessAmount,
      availableBalance: vault.availableBalance,
      totalWithdrawn: vault.totalWithdrawn,
      pendingWithdrawal: vault.pendingWithdrawal,
    });
  } catch (err) {
    return res.status(500).json({ error: 'Unable to load stats.' });
  }
});

app.get('/api/admin/orders', generalLimiter, requireGatewayAdmin, async (req, res) => {
  try {
    const limit = parseBoundedInt(req.query.limit, 50, 10, 100);
    const snap = await db.collection('payment_orders').orderBy('createdAtMs', 'desc').limit(limit).get();
    const orders = snap.docs.map((doc) => {
      const d = doc.data() || {};
      return {
        orderId: d.orderId || doc.id,
        userId: d.userId || '',
        userEmail: d.userEmail || '',
        amount: Number(d.amount || 0),
        utr: d.utr || '',
        status: d.status || 'Created',
        credited: Boolean(d.credited),
        createdAtMs: Number(d.createdAtMs || 0),
        expiresAtMs: Number(d.expiresAtMs || 0),
      };
    });
    return res.json({ orders });
  } catch (err) {
    return res.status(500).json({ error: 'Unable to load orders.' });
  }
});

app.get('/api/admin/alerts', generalLimiter, requireGatewayAdmin, async (_req, res) => {
  try {
    const snap = await db.collection('merchant_alerts').orderBy('receivedAtMs', 'desc').limit(50).get();
    const alerts = snap.docs.map((doc) => ({ id: doc.id, ...(doc.data() || {}) }));
    return res.json({ alerts });
  } catch (err) {
    return res.status(500).json({ error: 'Unable to load alerts.' });
  }
});

// ================= MERCHANT VAULT & ADMIN UPI/BANK WITHDRAWAL =================

app.get('/api/admin/vault', generalLimiter, requireGatewayAdmin, async (_req, res) => {
  try {
    const vault = await ensureVaultInitialized();
    const [accountsSnap, payoutsSnap] = await Promise.all([
      db.collection('gateway_payout_accounts').orderBy('createdAtMs', 'desc').limit(20).get(),
      db.collection('gateway_payouts').orderBy('createdAtMs', 'desc').limit(50).get(),
    ]);

    const payoutAccounts = accountsSnap.docs.map((doc) => {
      const d = doc.data() || {};
      return {
        id: doc.id,
        type: d.type === 'BANK' ? 'BANK' : 'UPI',
        label: String(d.label || ''),
        upiId: String(d.upiId || ''),
        holderName: String(d.holderName || ''),
        bankName: String(d.bankName || ''),
        maskedDestination: String(d.maskedDestination || d.upiId || ''),
        ifsc: String(d.ifsc || ''),
        createdAtMs: Number(d.createdAtMs || 0),
      };
    });

    const payouts = payoutsSnap.docs.map((doc) => {
      const d = doc.data() || {};
      return {
        payoutId: doc.id,
        amount: Number(d.amount || 0),
        method: d.method === 'BANK' ? 'BANK' : 'UPI',
        destinationLabel: String(d.destinationLabel || ''),
        maskedDestination: String(d.maskedDestination || ''),
        upiId: String(d.upiId || ''),
        upiSettlementUri: String(d.upiSettlementUri || ''),
        holderName: String(d.holderName || ''),
        bankName: String(d.bankName || ''),
        ifsc: String(d.ifsc || ''),
        status: String(d.status || 'Processing'),
        referenceId: String(d.referenceId || ''),
        note: String(d.note || ''),
        createdAtMs: Number(d.createdAtMs || 0),
        completedAtMs: Number(d.completedAtMs || 0),
      };
    });

    return res.json({ vault, payoutAccounts, payouts });
  } catch (err) {
    return res.status(500).json({ error: 'Unable to load gateway vault.' });
  }
});

app.post('/api/admin/payout-accounts', strictWriteLimiter, requireGatewayAdmin, async (req, res) => {
  try {
    const type = String(req.body?.type || '').trim().toUpperCase();
    const label = String(req.body?.label || '').trim().slice(0, 40);
    if (label.length < 2) {
      return res.status(400).json({ error: 'Enter a short account label (e.g. Personal GPay or HDFC).' });
    }

    const accountId = `acc_${Date.now()}_${Math.floor(1000 + Math.random() * 9000)}`;
    const nowMs = Date.now();

    if (type === 'UPI') {
      const upiId = String(req.body?.upiId || '').trim();
      if (!isValidUpiId(upiId)) {
        return res.status(400).json({ error: 'Enter a valid UPI ID (e.g. yourname@okaxis).' });
      }
      await db.collection('gateway_payout_accounts').doc(accountId).set({
        type: 'UPI',
        label,
        upiId,
        maskedDestination: upiId,
        createdBy: req.auth.email,
        createdAtMs: nowMs,
      });
      return res.json({ ok: true, id: accountId });
    }

    if (type === 'BANK') {
      const holderName = String(req.body?.holderName || '').trim().slice(0, 60);
      const bankName = String(req.body?.bankName || '').trim().slice(0, 50);
      const accountNumber = String(req.body?.accountNumber || '').replace(/\s+/g, '');
      const ifsc = String(req.body?.ifsc || '').trim().toUpperCase();

      if (holderName.length < 2 || bankName.length < 2) {
        return res.status(400).json({ error: 'Enter account holder name and bank name.' });
      }
      if (!isValidBankAccount(accountNumber)) {
        return res.status(400).json({ error: 'Bank account number must be 9 to 18 digits.' });
      }
      if (!isValidIfsc(ifsc)) {
        return res.status(400).json({ error: 'Enter a valid 11-character IFSC code (e.g. HDFC0001234).' });
      }
      const masked = `${bankName} • ${maskAccountNumber(accountNumber)}`;
      await db.collection('gateway_payout_accounts').doc(accountId).set({
        type: 'BANK',
        label,
        holderName,
        bankName,
        accountNumber,
        ifsc,
        maskedDestination: masked,
        createdBy: req.auth.email,
        createdAtMs: nowMs,
      });
      return res.json({ ok: true, id: accountId });
    }

    return res.status(400).json({ error: 'Account type must be UPI or BANK.' });
  } catch (err) {
    return res.status(500).json({ error: 'Unable to save payout account.' });
  }
});

app.post('/api/admin/payout-accounts/delete', strictWriteLimiter, requireGatewayAdmin, async (req, res) => {
  try {
    const accountId = String(req.body?.accountId || '').trim();
    if (!isValidOrderId(accountId)) {
      return res.status(400).json({ error: 'Invalid account ID.' });
    }
    await db.collection('gateway_payout_accounts').doc(accountId).delete();
    return res.json({ ok: true });
  } catch (err) {
    return res.status(500).json({ error: 'Unable to remove payout account.' });
  }
});

app.post('/api/admin/withdraw', strictWriteLimiter, requireGatewayAdmin, async (req, res) => {
  try {
    const amount = Number(req.body?.amount);
    if (!Number.isInteger(amount) || amount < 1 || amount > 500000) {
      return res.status(400).json({ error: 'Withdrawal amount must be between ₹1 and ₹5,00,000.' });
    }

    const accountId = String(req.body?.accountId || '').trim();
    const note = String(req.body?.note || '').trim().slice(0, 120);
    let method = String(req.body?.method || '').trim().toUpperCase();
    let destinationLabel = '';
    let maskedDestination = '';
    let upiId = '';
    let holderName = '';
    let bankName = '';
    let ifsc = '';

    if (accountId) {
      if (!isValidOrderId(accountId)) {
        return res.status(400).json({ error: 'Invalid saved account ID.' });
      }
      const accSnap = await db.collection('gateway_payout_accounts').doc(accountId).get();
      if (!accSnap.exists) {
        return res.status(404).json({ error: 'Saved payout account not found.' });
      }
      const acc = accSnap.data() || {};
      method = acc.type === 'BANK' ? 'BANK' : 'UPI';
      destinationLabel = String(acc.label || method);
      maskedDestination = String(acc.maskedDestination || acc.upiId || '');
      upiId = String(acc.upiId || '');
      holderName = String(acc.holderName || '');
      bankName = String(acc.bankName || '');
      ifsc = String(acc.ifsc || '');
    } else if (method === 'UPI') {
      upiId = String(req.body?.upiId || '').trim();
      if (!isValidUpiId(upiId)) {
        return res.status(400).json({ error: 'Enter a valid UPI ID (e.g. yourname@okaxis).' });
      }
      destinationLabel = 'Personal UPI';
      maskedDestination = upiId;
    } else if (method === 'BANK') {
      holderName = String(req.body?.holderName || '').trim().slice(0, 60);
      bankName = String(req.body?.bankName || '').trim().slice(0, 50);
      const accountNumber = String(req.body?.accountNumber || '').replace(/\s+/g, '');
      ifsc = String(req.body?.ifsc || '').trim().toUpperCase();
      if (holderName.length < 2 || bankName.length < 2 || !isValidBankAccount(accountNumber) || !isValidIfsc(ifsc)) {
        return res.status(400).json({ error: 'Enter valid bank holder name, bank name, 9-18 digit account number, and IFSC.' });
      }
      destinationLabel = bankName;
      maskedDestination = `${bankName} • ${maskAccountNumber(accountNumber)}`;
    } else {
      return res.status(400).json({ error: 'Select a saved account or choose UPI / BANK.' });
    }

    await ensureVaultInitialized();
    const payoutId = `PAYOUT_${Date.now()}_${Math.floor(1000 + Math.random() * 9000)}`;
    const nowMs = Date.now();
    const upiSettlementUri =
      method === 'UPI'
        ? buildUpiUri({
            upiId,
            merchantName: 'Okwin Settlement',
            orderId: payoutId,
            amount,
            note: note || `Settlement ${payoutId}`,
          })
        : '';

    const vaultRef = db.collection('gateway_vault').doc('summary');
    const payoutRef = db.collection('gateway_payouts').doc(payoutId);

    const nextVault = await db.runTransaction(async (tx) => {
      const vaultSnap = await tx.get(vaultRef);
      const v = vaultSnap.exists ? vaultSnap.data() || {} : {};
      const available = Number(v.availableBalance || 0);
      if (available < amount) {
        const err = new Error(`Insufficient Gateway Balance (Available: ₹${available}).`);
        err.statusCode = 409;
        throw err;
      }

      const nextAvailable = available - amount;
      const nextPending = Number(v.pendingWithdrawal || 0) + amount;
      tx.update(vaultRef, {
        availableBalance: nextAvailable,
        pendingWithdrawal: nextPending,
        updatedAt: admin.firestore.FieldValue.serverTimestamp(),
      });

      tx.set(payoutRef, {
        payoutId,
        amount,
        method,
        destinationLabel,
        maskedDestination,
        upiId,
        upiSettlementUri,
        holderName,
        bankName,
        ifsc,
        status: 'Processing',
        referenceId: '',
        note,
        requestedBy: req.auth.email,
        createdAtMs: nowMs,
        updatedAtMs: nowMs,
      });

      return {
        totalCollected: Number(v.totalCollected || 0),
        totalWithdrawn: Number(v.totalWithdrawn || 0),
        pendingWithdrawal: nextPending,
        availableBalance: nextAvailable,
      };
    });

    return res.json({
      ok: true,
      payoutId,
      upiSettlementUri,
      vault: nextVault,
    });
  } catch (err) {
    return res.status(err.statusCode || 500).json({ error: err.message || 'Unable to initiate withdrawal.' });
  }
});

app.post('/api/admin/withdraw/complete', strictWriteLimiter, requireGatewayAdmin, async (req, res) => {
  try {
    const payoutId = String(req.body?.payoutId || '').trim();
    const referenceId = String(req.body?.referenceId || '').trim();
    if (!isValidOrderId(payoutId)) {
      return res.status(400).json({ error: 'Invalid payout ID.' });
    }
    if (referenceId && !isValidReference(referenceId)) {
      return res.status(400).json({ error: 'Enter a valid 6-32 character UTR / Bank Reference ID.' });
    }

    const vaultRef = db.collection('gateway_vault').doc('summary');
    const payoutRef = db.collection('gateway_payouts').doc(payoutId);
    const nowMs = Date.now();

    await db.runTransaction(async (tx) => {
      const [payoutSnap, vaultSnap] = await Promise.all([tx.get(payoutRef), tx.get(vaultRef)]);
      if (!payoutSnap.exists) {
        const err = new Error('Payout record not found.');
        err.statusCode = 404;
        throw err;
      }
      const p = payoutSnap.data() || {};
      if (p.status === 'Completed') return;
      if (p.status !== 'Processing') {
        const err = new Error(`Payout is already ${p.status}.`);
        err.statusCode = 409;
        throw err;
      }
      const amt = Number(p.amount || 0);
      const v = vaultSnap.exists ? vaultSnap.data() || {} : {};
      tx.update(vaultRef, {
        pendingWithdrawal: Math.max(0, Number(v.pendingWithdrawal || 0) - amt),
        totalWithdrawn: Number(v.totalWithdrawn || 0) + amt,
        updatedAt: admin.firestore.FieldValue.serverTimestamp(),
      });
      tx.update(payoutRef, {
        status: 'Completed',
        referenceId: referenceId || `SETTLED_${nowMs}`,
        completedBy: req.auth.email,
        completedAtMs: nowMs,
        updatedAtMs: nowMs,
      });
    });

    return res.json({ ok: true, payoutId, status: 'Completed' });
  } catch (err) {
    return res.status(err.statusCode || 500).json({ error: err.message || 'Unable to complete payout.' });
  }
});

app.post('/api/admin/withdraw/cancel', strictWriteLimiter, requireGatewayAdmin, async (req, res) => {
  try {
    const payoutId = String(req.body?.payoutId || '').trim();
    const reason = String(req.body?.reason || 'Cancelled by admin').trim().slice(0, 120);
    if (!isValidOrderId(payoutId)) {
      return res.status(400).json({ error: 'Invalid payout ID.' });
    }

    const vaultRef = db.collection('gateway_vault').doc('summary');
    const payoutRef = db.collection('gateway_payouts').doc(payoutId);
    const nowMs = Date.now();

    await db.runTransaction(async (tx) => {
      const [payoutSnap, vaultSnap] = await Promise.all([tx.get(payoutRef), tx.get(vaultRef)]);
      if (!payoutSnap.exists) {
        const err = new Error('Payout record not found.');
        err.statusCode = 404;
        throw err;
      }
      const p = payoutSnap.data() || {};
      if (p.status === 'Cancelled') return;
      if (p.status !== 'Processing') {
        const err = new Error(`Cannot cancel payout in status ${p.status}.`);
        err.statusCode = 409;
        throw err;
      }
      const amt = Number(p.amount || 0);
      const v = vaultSnap.exists ? vaultSnap.data() || {} : {};
      tx.update(vaultRef, {
        pendingWithdrawal: Math.max(0, Number(v.pendingWithdrawal || 0) - amt),
        availableBalance: Number(v.availableBalance || 0) + amt,
        updatedAt: admin.firestore.FieldValue.serverTimestamp(),
      });
      tx.update(payoutRef, {
        status: 'Cancelled',
        cancelReason: reason,
        cancelledBy: req.auth.email,
        updatedAtMs: nowMs,
      });
    });

    return res.json({ ok: true, payoutId, status: 'Cancelled' });
  } catch (err) {
    return res.status(err.statusCode || 500).json({ error: err.message || 'Unable to cancel payout.' });
  }
});

app.get('/api/admin/config', generalLimiter, requireGatewayAdmin, async (_req, res) => {
  try {
    const cfg = await loadMerchantSettings();
    const gwSnap = await db.collection('settings').doc('paymentGateway').get();
    const gw = gwSnap.exists ? gwSnap.data() || {} : {};
    return res.json({
      gatewayUrl: String(gw.gatewayUrl || '').trim(),
      upiId: cfg.upiId,
      enabled: cfg.enabled,
      provider: cfg.provider,
      timeoutSeconds: cfg.timeoutSeconds,
    });
  } catch (err) {
    return res.status(500).json({ error: 'Unable to load gateway config.' });
  }
});

app.post('/api/admin/sync-gateway-config', strictWriteLimiter, requireGatewayAdmin, async (req, res) => {
  try {
    const rawUrl = String(req.body?.gatewayUrl || '').trim().replace(/\/+$/, '');
    const rawUpiId = String(req.body?.upiId || '').trim();
    const enabled = req.body?.enabled !== false;
    const provider = String(req.body?.provider || 'Okwin Own Gateway').trim().slice(0, 60) || 'Okwin Own Gateway';
    const timeoutSeconds = parseBoundedInt(req.body?.timeoutSeconds, 300, 60, 900);

    let cleanUrl = '';
    if (rawUrl) {
      let parsed;
      try {
        parsed = new URL(rawUrl);
      } catch {
        return res.status(400).json({ error: 'Invalid gateway URL.' });
      }
      const validHost = sanitizePublicHost(parsed.host);
      if (parsed.protocol !== 'https:' || !validHost) {
        return res.status(400).json({ error: 'Gateway URL must be a public HTTPS URL.' });
      }
      cleanUrl = parsed.origin + parsed.pathname.replace(/\/+$/, '');
    }

    if (rawUpiId && !isValidUpiId(rawUpiId)) {
      return res.status(400).json({ error: 'Invalid UPI ID format (expected name@bank).' });
    }

    const batch = db.batch();
    const gwRef = db.collection('settings').doc('paymentGateway');
    batch.set(
      gwRef,
      {
        enabled,
        gatewayUrl: cleanUrl,
        provider,
        timeoutSeconds,
        allowManualUtrFallback: true,
        updatedBy: req.auth.email,
        updatedAt: admin.firestore.FieldValue.serverTimestamp(),
      },
      { merge: true },
    );
    if (rawUpiId) {
      const genRef = db.collection('settings').doc('general');
      batch.set(
        genRef,
        {
          upiId: rawUpiId,
          updatedAt: admin.firestore.FieldValue.serverTimestamp(),
        },
        { merge: true },
      );
    }
    await batch.commit();

    return res.json({
      ok: true,
      gatewayUrl: cleanUrl,
      upiId: rawUpiId,
      enabled,
      provider,
      timeoutSeconds,
    });
  } catch (err) {
    return res.status(500).json({ error: 'Unable to sync gateway configuration.' });
  }
});

app.post('/api/admin/approve-order', strictWriteLimiter, requireGatewayAdmin, async (req, res) => {
  try {
    const orderId = String(req.body?.orderId || '').trim();
    const utr = String(req.body?.utr || '').trim();
    if (!isValidOrderId(orderId)) {
      return res.status(400).json({ error: 'Invalid orderId.' });
    }
    const result = await creditOrderAtomic({
      orderId,
      utr,
      matchedBy: 'admin_manual',
      adminEmail: req.auth.email,
    });
    return res.json({ ok: true, ...result });
  } catch (err) {
    return res.status(err.statusCode || 500).json({ error: err.message || 'Approval failed.' });
  }
});

app.post('/api/admin/reject-order', strictWriteLimiter, requireGatewayAdmin, async (req, res) => {
  try {
    const orderId = String(req.body?.orderId || '').trim();
    const reason = String(req.body?.reason || 'Rejected by admin').trim().slice(0, 140);
    if (!isValidOrderId(orderId)) {
      return res.status(400).json({ error: 'Invalid orderId.' });
    }
    const orderRef = db.collection('payment_orders').doc(orderId);
    const snap = await orderRef.get();
    if (!snap.exists) return res.status(404).json({ error: 'Order not found.' });
    const d = snap.data() || {};
    if (d.credited || d.status === 'Success') {
      return res.status(409).json({ error: 'Already credited order cannot be rejected.' });
    }
    await orderRef.update({
      status: 'Failed',
      failureReason: reason,
      rejectedByEmail: req.auth.email,
      updatedAt: admin.firestore.FieldValue.serverTimestamp(),
    });
    return res.json({ ok: true, orderId, status: 'Failed' });
  } catch (err) {
    return res.status(500).json({ error: 'Unable to reject order.' });
  }
});

async function ingestVerifiedPaymentAlert({ amount, utr, sourcePackage, rawText, adminEmail }) {
  const alertId = `alert_${Date.now()}_${Math.floor(1000 + Math.random() * 9000)}`;
  const nowMs = Date.now();
  const cleanUtr = normalizeUtr(utr || '');
  let matchedOrderId = '';
  let matchedBy = 'unmatched';

  // Priority 1: Match by submitted 12-digit UTR
  if (isValidUtr(cleanUtr)) {
    const byUtrSnap = await db
      .collection('payment_orders')
      .where('utr', '==', cleanUtr)
      .limit(3)
      .get();
    const candidate = byUtrSnap.docs.find((doc) => {
      const d = doc.data() || {};
      return !d.credited && (d.status === 'Created' || d.status === 'Verifying');
    });
    if (candidate) {
      await creditOrderAtomic({
        orderId: candidate.id,
        utr: cleanUtr,
        matchedBy: 'auto_utr_match',
        expectedAmount: amount,
        adminEmail,
      });
      matchedOrderId = candidate.id;
      matchedBy = 'auto_utr_match';
    }
  }

  // Priority 2: Unique active order matching exact amount within expiry window (only if UTR isn't already locked)
  if (!matchedOrderId) {
    const utrAlreadyLocked = isValidUtr(cleanUtr)
      ? (await db.collection('utr_locks').doc(cleanUtr).get()).exists
      : false;
    if (!utrAlreadyLocked) {
      const activeSnap = await db
        .collection('payment_orders')
        .where('amount', '==', amount)
        .where('credited', '==', false)
        .limit(10)
        .get();
      const activeCandidates = activeSnap.docs.filter((doc) => {
        const d = doc.data() || {};
        const exp = Number(d.expiresAtMs || 0);
        return (
          (d.status === 'Created' || d.status === 'Verifying') &&
          (exp === 0 || exp > nowMs)
        );
      });
      if (activeCandidates.length === 1) {
        const target = activeCandidates[0];
        await creditOrderAtomic({
          orderId: target.id,
          utr: cleanUtr,
          matchedBy: 'auto_amount_match',
          expectedAmount: amount,
          adminEmail,
        });
        matchedOrderId = target.id;
        matchedBy = 'auto_amount_match';
      }
    }
  }

  await db.collection('merchant_alerts').doc(alertId).set({
    amount,
    utr: cleanUtr,
    sourcePackage,
    rawText,
    matchedOrderId,
    matchedBy,
    adminEmail,
    receivedAtMs: nowMs,
  });

  return {
    ok: true,
    alertId,
    matched: Boolean(matchedOrderId),
    matchedOrderId,
    matchedBy,
  };
}

app.post(
  '/api/merchant/upi-alert',
  strictWriteLimiter,
  requireGatewayAdmin,
  verifySignedGatewayHmac,
  async (req, res) => {
    try {
      const amount = Math.round(Number(req.body?.amount || 0));
      const cleanUtr = normalizeUtr(req.body?.utr || '');
      const sourcePackage = String(req.body?.packageName || '').trim().slice(0, 80);
      const rawText = String(req.body?.rawText || '').trim().slice(0, 300);

      if (!Number.isInteger(amount) || amount <= 0 || amount > 100000) {
        return res.status(400).json({ error: 'Invalid UPI alert amount.' });
      }

      const result = await ingestVerifiedPaymentAlert({
        amount,
        utr: cleanUtr,
        sourcePackage,
        rawText,
        adminEmail: req.auth.email,
      });
      return res.json(result);
    } catch (err) {
      return res.status(err.statusCode || 500).json({ error: err.message || 'Alert processing failed.' });
    }
  },
);

// 24/7 Cloud Webhook (for Google Apps Script bank-email alerts or Merchant PSP webhooks when phone is offline)
app.post(
  '/api/webhook/cloud-alert',
  strictWriteLimiter,
  verifySignedGatewayHmac,
  async (req, res) => {
    try {
      let amount = Math.round(Number(req.body?.amount || 0));
      let cleanUtr = normalizeUtr(req.body?.utr || '');
      let rawText = String(req.body?.rawText || '').trim().slice(0, 400);
      const sourcePackage = String(req.body?.sourcePackage || 'cloud.webhook').trim().slice(0, 80) || 'cloud.webhook';

      if ((!Number.isInteger(amount) || amount <= 0) && rawText) {
        const parsed = parseCreditAlertText(rawText);
        if (!parsed) {
          return res.json({ ok: true, ignored: true, reason: 'Not a valid INR credit alert.' });
        }
        amount = parsed.amount;
        if (!cleanUtr) cleanUtr = parsed.utr;
        rawText = parsed.rawText;
      }

      if (!Number.isInteger(amount) || amount <= 0 || amount > 100000) {
        return res.status(400).json({ error: 'Invalid cloud alert amount.' });
      }

      const primaryAdmin = Array.from(ADMIN_EMAILS)[0] || 'zerox@gmail.com';
      const result = await ingestVerifiedPaymentAlert({
        amount,
        utr: cleanUtr,
        sourcePackage,
        rawText,
        adminEmail: primaryAdmin,
      });
      return res.json(result);
    } catch (err) {
      return res.status(err.statusCode || 500).json({ error: err.message || 'Cloud alert processing failed.' });
    }
  },
);

async function runReconciliationSweep() {
  const nowMs = Date.now();
  let expiredCount = 0;
  let reconciledCount = 0;

  // 1. Auto-expire unpaid orders past timeout window
  const openOrdersSnap = await db
    .collection('payment_orders')
    .where('credited', '==', false)
    .limit(50)
    .get();

  const verifyingOrders = [];
  for (const doc of openOrdersSnap.docs) {
    const d = doc.data() || {};
    if (d.status !== 'Created' && d.status !== 'Verifying') continue;
    const exp = Number(d.expiresAtMs || 0);
    if (exp > 0 && nowMs >= exp) {
      await doc.ref.update({
        status: 'Failed',
        failureReason: 'Payment not received before session timeout.',
        updatedAt: admin.firestore.FieldValue.serverTimestamp(),
      });
      expiredCount += 1;
    } else if (d.status === 'Verifying' && isValidUtr(String(d.utr || ''))) {
      verifyingOrders.push({ id: doc.id, utr: String(d.utr), amount: Number(d.amount || 0) });
    }
  }

  // 2. Reconcile active Verifying orders against any unmatched alerts (cloud webhook or phone listener)
  if (verifyingOrders.length > 0) {
    const recentAlertsSnap = await db
      .collection('merchant_alerts')
      .orderBy('receivedAtMs', 'desc')
      .limit(40)
      .get();

    const unmatchedByUtr = new Map();
    recentAlertsSnap.docs.forEach((doc) => {
      const a = doc.data() || {};
      if (!a.matchedOrderId && isValidUtr(String(a.utr || ''))) {
        unmatchedByUtr.set(String(a.utr), doc);
      }
    });

    for (const order of verifyingOrders) {
      const alertDoc = unmatchedByUtr.get(order.utr);
      if (!alertDoc) continue;
      const alertData = alertDoc.data() || {};
      if (Math.round(Number(alertData.amount || 0)) !== order.amount) continue;
      try {
        await creditOrderAtomic({
          orderId: order.id,
          utr: order.utr,
          matchedBy: 'cloud_sweep_reconcile',
          expectedAmount: order.amount,
          adminEmail: String(alertData.adminEmail || Array.from(ADMIN_EMAILS)[0] || 'zerox@gmail.com'),
        });
        await alertDoc.ref.update({
          matchedOrderId: order.id,
          matchedBy: 'cloud_sweep_reconcile',
          reconciledAtMs: nowMs,
        });
        reconciledCount += 1;
      } catch (_err) {
        // Ignore single-order contention; next sweep retries safely
      }
    }
  }

  return { ok: true, expiredCount, reconciledCount };
}

app.get('/api/cron/reconcile', generalLimiter, async (_req, res) => {
  try {
    const summary = await runReconciliationSweep();
    return res.json(summary);
  } catch (_err) {
    return res.status(500).json({ error: 'Reconciliation sweep failed.' });
  }
});

app.use((req, res) => {
  if (req.accepts('html', 'json') === 'json') {
    return res.status(404).json({ error: 'Endpoint not found.', path: req.path });
  }
  return res.status(404).type('html').send(`<!DOCTYPE html>
<html lang="en">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>Endpoint Not Found &bull; Okwin Gateway</title>
  <style>
    body { margin: 0; font-family: system-ui, sans-serif; background: #0b1324; color: #f8fafc; display: flex; min-height: 100vh; align-items: center; justify-content: center; text-align: center; padding: 20px; }
    .card { background: #121d36; border: 1px solid rgba(255,255,255,0.1); border-radius: 18px; padding: 28px; max-width: 440px; }
    h1 { margin: 0 0 10px; color: #facc15; font-size: 24px; }
    p { color: #94a3b8; font-size: 14px; margin-bottom: 20px; }
    a { display: inline-block; background: #facc15; color: #0b1324; text-decoration: none; font-weight: 700; padding: 10px 18px; border-radius: 10px; font-size: 13px; }
  </style>
</head>
<body>
  <div class="card">
    <h1>404 &bull; Page Not Found</h1>
    <p>This path does not exist on Okwin Gateway server.</p>
    <a href="/">Go to Gateway Dashboard</a>
  </div>
</body>
</html>`);
});

if (require.main === module) {
  app.listen(PORT, () => {
    console.log(`Okwin Payment Gateway listening on port ${PORT} (admin: ${Array.from(ADMIN_EMAILS).join(',')})`);
  });
  const sweepTimer = setInterval(() => {
    runReconciliationSweep().catch(() => {});
  }, 60_000);
  if (typeof sweepTimer.unref === 'function') sweepTimer.unref();
}

module.exports = { app, runReconciliationSweep };
