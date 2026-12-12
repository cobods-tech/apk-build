# GL S1.0.2

GL is an independent Android app project inside this repository. It does not replace or modify the existing Notes app sources or APKs.

## Build
GitHub Actions builds the debug APK on pushes to branch `gl-s1.0.2` and publishes it as a release asset:
- `GL-S1.0.2.apk`

## Airport traffic monitoring
- Per-account enable/pause switch and a global monitor switch.
- WorkManager network-constrained background sampling approximately once per hour; Android battery policies may delay execution.
- Per-account hourly threshold, with notification once the threshold is reached in a sampling hour.
- Values normalized to GB; account setting supports GB, MB, bytes, or AUTO.
- Supports JSON paths such as `data.u` and `data.transfer_enable`, common usage/quota field names, `u+d` counters, and the `subscription-userinfo` response header.
- Handles traffic resets/clears without producing negative usage; the new cumulative value becomes the new baseline.
- Stores daily totals, historical usage, yesterday usage, today's three time bands (00:00–07:59, 08:00–15:59, 16:00–23:59), latest sample status, and the latest 30 sampling log entries.
- Today's bar uses green tones when today's usage is not above yesterday's; it switches to red tones when today's usage exceeds yesterday's. Historical and yesterday segments use their own colors.

## Other first-release modules retained
- Netflix seat list with green (never/long-unused), orange (daily use) and blue (every-few-days) categories.
- QR scanner for TV / Apple TV streaming sign-in codes; recognized HTTPS URLs can be opened in the browser.
- Local notes and JSON export.

## Configuration notes
- The API endpoint must be reachable from the Android device and return JSON, or expose a supported `subscription-userinfo` response header.
- If the endpoint uses unusual field names, set the JSON paths manually in the account editor.
- Select the actual response unit. AUTO recognizes common byte-based subscription fields and headers; custom fields default to GB unless a specific unit is selected.
- The first successful sample establishes a baseline. Hourly consumption alerts begin with later samples because a single cumulative reading cannot reveal the previous interval's usage.
- The app does not know a provider's exact API schema until an endpoint is configured and tested.
