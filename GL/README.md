# GL S1.0.3

GL is an independent Android app project inside this repository. It does not replace or modify the existing Notes app sources or APKs.

## Build
GitHub Actions builds the debug APK on pushes to branch `gl-s1.0.3` and publishes it as `GL-S1.0.3.apk`.

## Streaming accounts and passwords
- Account records support Netflix, YouTube/Google, HBO/Max, Disney+, and Amazon.
- Username, password, service, and notes are encrypted as one local vault using AES-GCM with an Android Keystore key.
- Passwords are not stored in WebView localStorage and Android app backup is disabled to avoid restoring ciphertext without its device key.
- Account login opens the matching service's login page in the shared browser. The user taps “填入账号”; the app fills detected username/password fields but does not submit the form automatically.
- Passwords are hidden by default in the account list.

## Shared in-app browser
- Supports up to 3 simultaneous tabs.
- QR scanner results that are web URLs open in a new tab.
- Refresh, stop/continue loading, account autofill, end, and close controls.
- Automatic browser cleanup after 2 minutes if no manual interaction starts.
- “结束” stops the current page load/task and keeps the page visible for 2 minutes before cleanup.
- Manual “关闭” immediately closes the browser and destroys the WebViews.
- Destruction clears cookies, WebStorage, cache, history, and form data. It does not delete the encrypted account vault, airport records, logs, capture data, checkpoints, or notes.

## Airport traffic monitoring
- Per-account enable/pause switch and a global monitor switch.
- WorkManager network-constrained background sampling approximately once per hour; Android battery policies may delay execution.
- Per-account hourly threshold, with notification once the threshold is reached in a sampling hour.
- Values normalized to GB; account setting supports GB, MB, bytes, or AUTO.
- Supports JSON paths such as `data.u` and `data.transfer_enable`, common usage/quota field names, `u+d` counters, and the `subscription-userinfo` response header.
- Handles traffic resets/clears without producing negative usage; the new cumulative value becomes the new baseline.
- Stores daily totals, historical usage, yesterday usage, today's three time bands, latest sample status, and the latest 30 sampling log entries.

## Other modules retained
- Netflix seat list with green (never/long-unused), orange (daily use) and blue (every-few-days) categories.
- QR scanning for TV / Apple TV streaming sign-in codes.
- Local notes and JSON export.

## Important
- Browser autofill is best-effort; some providers use multi-step or dynamic login forms. For those pages, tap “填入账号” again after moving to the password step, or enter details manually.
- Always verify the account shown on the provider page before submitting the login form.
- Browser cleanup removes website sessions. It intentionally leaves the encrypted saved account credentials untouched.
- APK is debug-signed for testing.
