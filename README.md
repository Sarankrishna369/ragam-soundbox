# Shop Soundbox — Real-Time Multi-Phone UPI Soundbox

A real-time **PWA Soundbox + Sync Server** built for shops when a physical soundbox stops working or when you need every UPI payment received on your father's phone to immediately announce and appear on **your phone** (or any phone you install it on).

## Features
- **Instant Multi-Phone Sync (WebSockets):** Every connected phone shows and speaks incoming payments simultaneously.
- **Loud Soundbox Voice + Bell Chime:** Synthesized bell chime followed by clear speech announcements in **English (India)**, **Malayalam**, **Telugu**, **Kannada**, or **Bilingual** mode, with a sequential speech queue for back-to-back customers.
- **Installable PWA:** Open in Chrome on Android and tap **Add to Home Screen / Install App**. Includes Screen Wake Lock so a counter phone stays awake.
- **Anti-Fake Protection:**
  - Rejects **UPI Collect Requests** ("requested ₹500"), **outgoing payments** ("Paid ₹300"), **failed transactions**, and **OTPs**.
  - Deduplicates when both a UPI app notification and a Bank SMS arrive for the same payment.
  - Separates **VERIFIED PAYMENT** (from the private Bridge Key) from **TEST / SIMULATED** alerts.

## Quick Start (Local)
```powershell
npm install
npm start
```
Then open `http://localhost:3000` in your browser.

## Connecting Multiple Phones & Father's Android Phone
1. **Create your Shop** in the app (sets a Shop ID and optional PIN).
2. Go to **Connect Phones** -> copy the **Listener Link** and open it on your phone (and any other family phone) to install the PWA.
3. On **Father's Android Phone** (the phone receiving GPay/PhonePe/Paytm notifications):
   - Use **MacroDroid** (or Tasker / our upcoming Android Notification Listener APK) to POST incoming notifications to your **Webhook URL** with your private `x-bridge-key` header.
   - Note: For Father's phone to reach your server from mobile data outside home Wi-Fi, deploy this app to a cloud host (a `render.yaml` is included for free deployment on Render).

## Running Tests
```powershell
npm test
```
