# GL S1.0.1

GL is an independent Android app project inside this repository. It does not replace or modify the existing Notes app sources or APKs.

## Build
GitHub Actions builds the debug APK on pushes to branch `gl-s1.0.1` and publishes it as a release asset:
- `GL-S1.0.1.apk`

## First-release modules
- Dashboard for the management modules.
- Airport accounts with per-account API URL, optional bearer token and hourly traffic-consumption threshold. Android WorkManager checks configured JSON endpoints approximately hourly and sends a notification when the cumulative-used delta reaches the threshold.
- Netflix seat list with green (never/long-unused), orange (daily use) and blue (every-few-days) categories.
- QR scanner for TV / Apple TV streaming sign-in codes; recognized HTTPS URLs can be opened in the browser.
- Local notes and JSON export.

## Airport endpoint contract
Configure a JSON endpoint returning cumulative traffic used and total quota. Supported key names:
- Used: `used`, `usedTraffic`, `upload_download`, `total_used`
- Total: `total`, `traffic`, `totalTraffic`, `quota`

The optional token is sent as a Bearer token. Values are interpreted as GB. Each account has an independent hourly delta threshold.

## Notes
- First release uses a generic JSON adapter; provider-specific airport APIs may require field mapping in a later update.
- Background check cadence is Android WorkManager's periodic hourly interval and is subject to Android battery/network scheduling.
- QR sign-in flows are provider-controlled. Scanning reads the QR payload; provider-specific one-time authorization may still need the official login flow.
- This first build uses the standard Android debug signing key.
