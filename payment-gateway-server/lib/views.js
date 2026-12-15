const { escapeHtml } = require('./security');

function renderCheckoutPage({ orderId, amount, upiId, upiUri, status, expiresAtMillis }) {
  const safeOrderId = escapeHtml(orderId);
  const safeAmount = escapeHtml(amount);
  const safeUpiId = escapeHtml(upiId);
  const normalizedStatus = String(status || 'Created');
  const remainingSec = Math.max(0, Math.floor((Number(expiresAtMillis || 0) - Date.now()) / 1000));
  const isTerminal =
    normalizedStatus === 'Success' ||
    normalizedStatus === 'Cancelled' ||
    normalizedStatus === 'Failed' ||
    normalizedStatus === 'Expired' ||
    remainingSec <= 0;

  const displayStatus = isTerminal && normalizedStatus === 'Created' ? 'Expired' : normalizedStatus;
  const safeStatus = escapeHtml(displayStatus);
  const safeUpiHref =
    !isTerminal && /^upi:\/\/pay\?/i.test(String(upiUri || '')) ? escapeHtml(upiUri) : '';

  return `<!DOCTYPE html>
<html lang="en">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>Okwin Pay Checkout</title>
  <style>
    :root { color-scheme: dark; }
    body {
      margin: 0; font-family: system-ui, -apple-system, sans-serif;
      background: #0b1324; color: #f8fafc;
      display: flex; min-height: 100vh; align-items: center; justify-content: center; padding: 16px;
    }
    .card {
      width: 100%; max-width: 420px; background: #121d36;
      border: 1px solid rgba(255,255,255,0.1); border-radius: 18px;
      padding: 24px; box-shadow: 0 20px 50px rgba(0,0,0,0.45);
    }
    .badge {
      display: inline-block; padding: 5px 10px; border-radius: 999px;
      background: rgba(16,185,129,0.15); color: #34d399; font-size: 12px; font-weight: 700;
    }
    .badge.closed {
      background: rgba(239,68,68,0.15); color: #f87171;
    }
    h1 { margin: 12px 0 4px; font-size: 28px; color: #facc15; }
    .meta { color: #94a3b8; font-size: 13px; margin-bottom: 18px; word-break: break-all; }
    .box {
      background: #0b1324; border: 1px solid rgba(255,255,255,0.08);
      border-radius: 12px; padding: 14px; margin-bottom: 16px; font-size: 14px;
    }
    .row { display: flex; justify-content: space-between; margin: 6px 0; }
    .btn {
      display: block; text-align: center; text-decoration: none;
      background: linear-gradient(135deg, #f59e0b, #eab308); color: #0b1324;
      font-weight: 800; padding: 14px; border-radius: 12px; font-size: 15px;
    }
    .btn.disabled {
      background: #1e293b; color: #94a3b8; pointer-events: none;
    }
    .note { margin-top: 14px; font-size: 12px; color: #94a3b8; text-align: center; }
  </style>
</head>
<body>
  <main class="card">
    <span class="badge ${isTerminal ? 'closed' : ''}">${isTerminal ? 'Order Closed' : 'Secured UPI Order'}</span>
    <h1>&#8377;${safeAmount}</h1>
    <div class="meta">Order ID: ${safeOrderId}</div>
    <section class="box">
      <div class="row"><span>Payee UPI</span><strong>${safeUpiId}</strong></div>
      <div class="row"><span>Status</span><strong id="status">${safeStatus}</strong></div>
      <div class="row"><span>Expires in</span><strong>${remainingSec}s</strong></div>
    </section>
    ${safeUpiHref
      ? `<a class="btn" href="${safeUpiHref}">Pay with UPI App</a>`
      : `<div class="btn disabled">Payment Link Closed (${safeStatus})</div>`}
    <p class="note">${isTerminal
      ? 'This payment session is no longer active. Please create a fresh order in Okwin eSports.'
      : 'After paying, return to Okwin eSports app for automatic verification.'}</p>
  </main>
</body>
</html>`;
}

function renderStatusPage({ projectId, adminEmails = [] }) {
  const safeProject = escapeHtml(projectId || 'okwin-esports');
  const safeAdmins = escapeHtml(Array.isArray(adminEmails) ? adminEmails.join(', ') : String(adminEmails || 'zerox@gmail.com'));

  return `<!DOCTYPE html>
<html lang="en">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>Okwin Payment Gateway &bull; Online</title>
  <style>
    :root { color-scheme: dark; }
    * { box-sizing: border-box; }
    body {
      margin: 0; font-family: system-ui, -apple-system, sans-serif;
      background: #0b1324; color: #f8fafc;
      display: flex; min-height: 100vh; align-items: center; justify-content: center; padding: 20px;
    }
    .card {
      width: 100%; max-width: 520px; background: #121d36;
      border: 1px solid rgba(255,255,255,0.1); border-radius: 20px;
      padding: 28px; box-shadow: 0 25px 60px rgba(0,0,0,0.5);
    }
    .badge {
      display: inline-flex; align-items: center; gap: 6px; padding: 6px 12px; border-radius: 999px;
      background: rgba(16,185,129,0.15); color: #34d399; font-size: 13px; font-weight: 700;
    }
    .badge .dot {
      width: 8px; height: 8px; border-radius: 50%; background: #34d399;
      box-shadow: 0 0 10px #34d399;
    }
    h1 { margin: 16px 0 6px; font-size: 26px; color: #facc15; }
    p.desc { color: #94a3b8; font-size: 14px; margin: 0 0 20px; line-height: 1.5; }
    .box {
      background: #0b1324; border: 1px solid rgba(255,255,255,0.08);
      border-radius: 14px; padding: 16px; margin-bottom: 20px; font-size: 13px;
    }
    .row { display: flex; justify-content: space-between; margin: 8px 0; }
    .row span { color: #94a3b8; }
    .row strong { color: #f1f5f9; word-break: break-all; }
    .actions { display: grid; grid-template-columns: 1fr 1fr; gap: 10px; margin-bottom: 20px; }
    .btn {
      display: block; text-align: center; text-decoration: none;
      background: rgba(255,255,255,0.06); color: #f1f5f9;
      font-weight: 600; padding: 12px; border-radius: 10px; font-size: 13px;
      border: 1px solid rgba(255,255,255,0.1); transition: all 0.2s;
    }
    .btn:hover { background: rgba(255,255,255,0.12); border-color: rgba(255,255,255,0.25); }
    .tip {
      background: rgba(234,179,8,0.1); border: 1px solid rgba(234,179,8,0.25);
      border-radius: 12px; padding: 14px; font-size: 13px; color: #fde047; line-height: 1.45;
    }
    .tip strong { color: #fff; }
  </style>
</head>
<body>
  <main class="card">
    <div class="badge"><span class="dot"></span> 24/7 Gateway Server Online</div>
    <h1>Okwin Payment Gateway</h1>
    <p class="desc">UPI Payment Gateway &amp; Merchant Vault backend service is active and running smoothly on Render.</p>

    <section class="box">
      <div class="row"><span>Status</span><strong style="color: #34d399;">200 OK &bull; Healthy</strong></div>
      <div class="row"><span>Firebase Project</span><strong>${safeProject}</strong></div>
      <div class="row"><span>Admin Lock</span><strong>${safeAdmins}</strong></div>
      <div class="row"><span>Checkout Endpoint</span><strong>/pay/:orderId</strong></div>
      <div class="row"><span>Health Endpoint</span><strong>/health</strong></div>
      <div class="row"><span>Auto-Reconcile</span><strong>/api/cron/reconcile</strong></div>
    </section>

    <div class="actions">
      <a class="btn" href="/health" target="_blank">Check /health (JSON)</a>
      <a class="btn" href="/api/cron/reconcile" target="_blank">Reconcile Sweep</a>
    </div>

    <div class="tip">
      <strong>Next Step in Android App:</strong><br />
      Copy this base URL (e.g. <code>https://app-payment.onrender.com</code>) and paste it into the <strong>Okwin Gateway</strong> Android app under the <strong>Setup</strong> tab, then tap <strong>Save &amp; Connect</strong>.
    </div>
  </main>
</body>
</html>`;
}

module.exports = { renderCheckoutPage, renderStatusPage };
