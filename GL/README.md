# GL-web 4.9.9

GL-web is the separately named web edition of the GL project, maintained independently from the original GL Android repository.

## Project contents
- Complete GL Android shell and native bridge.
- Web interface: `app/src/main/assets/index.html`.
- Airport automation client: `app/src/main/assets/airport-login.js`.
- Airport account center, browser module, QR flow, local data and supporting Kotlin services.
- Independent GitHub Actions build workflow.

## Build
Run **GL-web 4.9.9 APK** on `main`, or locally:

```bash
gradle -p GL-web :app:assembleDebug --no-daemon
```

Artifact: `GL-web-4.9.9-coexist.apk`.

## App identity
- Display name: GL-web
- Application ID: `com.cobods.glweb` (intentionally distinct from the original GL app)
- Version: `4.9.9`
- Version code: `10490`
- Kotlin namespace remains `com.cobods.gl`.

## Update installation and signing
The workflow supports a persistent signing identity through repository Actions secrets:
- `GL_KEYSTORE_BASE64`
- `GL_KEYSTORE_PASSWORD`
- `GL_KEY_ALIAS`
- `GL_KEY_PASSWORD`

When these are configured, each build uses the same signing certificate and can update-install over the previous GL-web build. Without them, GitHub Actions falls back to its temporary debug certificate; that fallback is for testing and is not guaranteed to update-install over another build. Do not uninstall an existing installation merely to work around a signature mismatch until its data has been backed up.

## Migration
Source: `cobods-tech/apk-build`, branch `gl-legacy-browser-collector`. Historical Notes APKs and unrelated signing archives are excluded.
