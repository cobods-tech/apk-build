# GL-web 4.9 — Product Specification

## Product boundary
GL-web is the separately named 4.9 web edition packaged in an Android WebView shell. It is not the V3.8.3 notes application and must not import, copy, link, or reuse any of that application's source, UI, data model, assets, or features. This specification is the sole product basis for GL.

## Product modules
1. Airport Center
   - Multiple airport accounts with separately encrypted credentials.
   - Login opens the provider's HTTPS page in GL's browser and offers user-confirmed autofill.
   - Human verification is completed by the user; GL must never bypass CAPTCHA.
   - Traffic polling approximately hourly with WorkManager, independent per-account thresholds and notifications.
   - Rancho default subscription endpoint: https://rancho.mcwy.net/api/v1/user/getSubscribe.
   - Traffic display includes quota, used, remaining, expiry, history, yesterday and today.
   - Traffic bar: historical usage, yesterday, and three time-of-day bands for today. Today's usage greater than yesterday is red; otherwise green.
   - Keep a local sampling ledger so day comparisons survive provider history expiry. Explain that Android battery/network policy can delay hourly jobs.
2. Streaming Account Center
   - Encrypted account records, provider labels, login URL, expiry and notes relevant to streaming account administration only.
   - No general-purpose note-taking feature.
3. Netflix Seat Manager
   - Green: never used or long-unused; orange: daily use; blue: used every few days.
   - Account cards show email, expiry, seat activity, last-seen usage, and explicit account actions.
4. QR Sign-in Center
   - Scan QR codes for TV / Apple TV sign-in flows for Netflix, YouTube, HBO Max, Disney+, and Amazon.
   - Validate scanned content and open supported HTTPS URLs in a new in-app browser tab.
5. In-app Browser
   - Up to 20 tabs with compact bottom address bar, quick tab strip, tab manager sheet and two-page swipe menu, navigation controls and QR-to-new-tab.
   - End/close controls and automatic cleanup after two minutes when idle.
   - Manual close immediately destroys WebViews and clears cookies, web storage, cache, history and form data.
   - Browser session data is separate from encrypted GL account credentials.

## UX and architecture
- Design a fresh GL visual system and navigation around the five modules above.
- Native Android shell with clear module navigation; no legacy notes interface.
- Separate UI, encrypted local data repository, provider/API adapters, WorkManager monitoring, and browser lifecycle services.
- Use Android Keystore + AES-GCM for saved credentials. Never log credentials, cookies, or authorization headers.
- Rancho session-bound requests must use the user's authenticated GL browser session safely; do not require users to paste secrets into chat.
- Treat CAPTCHA as a user interaction, not an automation target.

## Delivery requirements
- Build installable APK through GitHub Actions.
- Verify Gradle build, APK artifact, package/application ID, version metadata, and signing identity before calling it tested.
- Release notes must distinguish implemented, untested, and planned features.
- Do not claim production signing or device verification unless actually completed.


## Rancho V2Board API contract (confirmed by supplied endpoint specification)
- Default BASE_URL: `https://mm.mcwy.pro`; keep it configurable per airport account because web login origin and API origin can differ.
- Login: `POST /api/v1/passport/auth/login`, JSON email/password; extract `data.auth_data`.
- All other API calls send the raw `auth_data` in `Authorization` (no Bearer prefix), `Accept: application/json`, and JSON content type. On HTTP 401/403, refresh login and retry the current request once.
- Quota: `GET /api/v1/user/getSubscribe`; parse `transfer_enable`, `u`, `d`, `expired_at`; use GiB (1073741824 bytes), two decimals, used percentage, and Beijing time. Null expiry means long-term.
- Daily traffic: `GET /api/v1/user/stat/getTrafficLog`; parse descending `record_at/u/d` rows and show MB below 1 GiB, otherwise GB.
- Paid orders: `GET /api/v1/user/order/fetch`; include only status 3; convert `total_amount` fen to yuan and use `paid_at` with `created_at` fallback.
- Short-lived subscription credentials: GET `/api/v1/user/getSubscribeCredentials`; if first credential is valid use its `subscribe_url`; if expired POST `/api/v1/user/activateSubscribeCredential` with `credential_id`; if none POST `/api/v1/user/issueSubscribeCredential` with an empty JSON object. Read the returned `data.credentials[0].subscribe_url`. Copy through Android ClipboardManager and clearly state the 10-minute validity.
- Use Android native networking for these calls. Do not enable `setAllowUniversalAccessFromFileURLs(true)`; do not expose auth_data or subscription URLs to logs.
- Multi-account refresh must run off the UI thread, independently per account, and update each card without allowing one account failure to stop the others.

## S1.1.5 traffic and subscription UX
- The account traffic bar has five clickable regions: historical, yesterday, today 00:00–07:59, today 08:00–15:59, and today 16:00–23:59. Historical and yesterday use separate colors; today's three bands are green unless today's sampled usage exceeds yesterday, in which case all three turn red.
- The Statistics sheet has four horizontally scrollable columns on narrow phones: expiry/last collection; daily upload/download chart; hourly upload/download chart; and collection return-code plus subscription activation-time logs.
- Daily charts use `getTrafficLog` rows. Hourly upload/download values are derived from changes in the authenticated `u` and `d` counters during GL sampling; older hourly values are not reconstructed.
- Each subscription-button tap requests credential activation (or issues a credential if none exists) and copies the returned HTTPS URL. The same provider URL is not logged or stored in local web storage. A per-account 10-minute deadline is persisted locally, and a server-reported used marker is the only source for the “已使用” label.


## S1.4.7 global operation feedback
- Add a compact black global operation panel above the bottom capsule navigation. The collapsed state shows the latest account, local time to seconds, and current action; expanded state shows a scrollable chronological log.
- The panel is informational only and must not intercept page interactions or cover bottom navigation controls. It reserves space around the floating action orb.
- Collection stages are derived from persisted WorkManager state and real worker progress; queued, collection, traffic-history, order, save, refresh, completion, and failure messages must not be fabricated.
- Subscription activation/copy and airport login actions are reported in the same panel. Independent tasks can append events without blocking one another.
- After all tracked work completes, retain the final message for five seconds, then collapse and hide. A new event cancels the hide timer.
- Keep all existing local account data, credentials, subscription templates, theme settings, and application signing identity intact.

- Release packaging uses the exact `GL-S1.4.7.apk` filename for both verification and published release asset.
