# GL — Product Specification

## Product boundary
GL is a standalone Android application. It is not the V3.8.3 notes application and must not import, copy, link, or reuse any of that application's source, UI, data model, assets, or features. This specification is the sole product basis for GL.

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
   - Up to three tabs, address bar, navigation controls, QR-to-new-tab.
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
