# Okwin Payment Gateway — Free GitHub Hosting, Vault & Security Guide

## 1. Free Hosting Without Firebase Paid Plan (Blaze)
GitHub Pages only hosts static HTML/CSS/JS websites, so a Node.js payment backend cannot run directly on GitHub Pages.
Instead, keep Firebase on the **Free Spark Plan** (Firestore + Firebase Auth) and deploy `payment-gateway-server/` **for free directly from your GitHub repo**:

### Option A: Render.com (Free Web Service using GitHub Blueprint `render.yaml`)
1. Push this repository to your **GitHub** account.
2. Open [Render.com](https://render.com), sign in with **GitHub**, and click **New → Blueprint** (or **New Web Service** with Root Directory `payment-gateway-server`).
3. In Firebase Console (`okwin-esports`) → **Project Settings → Service Accounts → Generate new private key**, download the JSON file.
4. In Render **Environment Variables**, set:
   - `FIREBASE_SERVICE_ACCOUNT_JSON` = paste the downloaded Service Account JSON
   - `FIREBASE_PROJECT_ID` = `okwin-esports`
   - `ADMIN_EMAILS` = `zerox@gmail.com`
   - `GATEWAY_HMAC_SECRET` = auto-generated (copy it into **Okwin Gateway** Android app)
   - `PUBLIC_BASE_URL` = your Render HTTPS URL (e.g. `https://okwin-payment-gateway.onrender.com`)
5. Copy that HTTPS URL into the **Okwin Gateway** app (**Setup** tab) and tap **Save & Connect to Okwin App**.

### Option B: Koyeb Free Tier (using GitHub + `payment-gateway-server/Dockerfile`)
- Connect the same GitHub repository to Koyeb Free Web Service (`payment-gateway-server/Dockerfile`, port `8080`, same env vars).

> **Keep Free Tier Awake**: Render Free spins down after 15 min of inactivity; point a free uptime monitor (like UptimeRobot) or GitHub Variable `GATEWAY_KEEPALIVE_URL` at `GET /api/cron/reconcile` every 5 minutes so the backend stays awake and auto-reconciles 24/7.

## 2. Merchant Vault & Admin UPI / Bank Withdrawals
- Every verified player deposit automatically adds to `gateway_vault/summary` (`availableBalance`).
- Open the **Vault** tab in **Okwin Gateway** app (`zerox@gmail.com` only) to:
  - Save your personal **UPI ID** or **Bank Account (Account No. + IFSC)**.
  - Withdraw available funds to your UPI or Bank Account anytime with atomic balance locking and UTR/Bank Reference tracking.

## 3. 24/7 Operation Even When Your Phone Data Is OFF
1. **Cloud Backend (`payment-gateway-server/`)**: Order creation, `/pay/:orderId`, player UTR submission, Vault ledger, and expiry/reconciliation sweeps all run 24/7 on Render/Koyeb even if your phone is completely switched off.
2. **100% Phone-Offline Auto-Verify (`cloud-alert-apps-script.gs`)**: Paste `payment-gateway-server/cloud-alert-apps-script.gs` into [Google Apps Script](https://script.google.com) on the Gmail account receiving your Bank/UPI credit emails with a 1-minute trigger. Google's cloud servers forward bank credit emails (`amount` + `12-digit UTR`) straight to `POST /api/webhook/cloud-alert` (HMAC-SHA256 signed) 24/7—even when your phone data is OFF!
3. **Encrypted Phone Offline Queue**: If your phone captures a UPI app notification while mobile data is temporarily OFF, **Okwin Gateway** encrypts and queues it locally and automatically flushes it to the backend the instant internet reconnects.

## 4. Android APK via GitHub Actions
- `.github/workflows/build-apk.yml` automatically runs backend security tests, Android Gateway unit tests, and builds `Okwin-Gateway-APK` whenever you push to GitHub.

