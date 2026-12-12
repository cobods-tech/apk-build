# GL S1.0.5

GL is an independent Android app project in this repository. The existing Notes app sources and APKs are untouched.

## Build
GitHub Actions builds the debug APK on pushes to branch `gl-s1.0.5` and publishes `GL-S1.0.5.apk`.

## Airport traffic monitoring
- WorkManager checks configured airport JSON endpoints approximately once per hour when network is available. Android battery policies may delay execution.
- Each account has an independent hourly threshold and can be paused separately.
- Rancho accounts default to `https://rancho.mcwy.net/api/v1/user/getSubscribe` when that endpoint is left blank.
- Rancho traffic fields `u`, `d`, and `transfer_enable` are byte counters; the default AUTO unit converts them to GiB.
- The worker supports common JSON field names, nested paths such as `data.u` and `data.transfer_enable`, and the `subscription-userinfo` response header.
- For an endpoint requiring authorization, configure its API token inside GL. Do not share tokens, cookies, passwords, or authorization headers in chat.
- Usage is sampled from cumulative counters. Counter resets are handled without negative deltas.
- Stores today's total, yesterday's total, historical usage, three time bands for today, latest status, and recent sampling logs.
- Today's traffic bar changes to red when today's sampled usage exceeds yesterday's.

## Other modules retained
- Airport login page with saved account autofill and manual CAPTCHA completion.
- Netflix seat classification: green (never/long-unused), orange (daily use), blue (every-few-days).
- Streaming account vault encrypted with Android Keystore + AES-GCM.
- Shared in-app browser, QR scanning, local notes, and JSON export.

## Signing and testing
- This workflow currently produces a debug-signed APK for installation/testing.
- Verify install/update compatibility on the target Android device before treating the build as production-ready.
