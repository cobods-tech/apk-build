# GL-web 4.9

GL-web is the separately named web edition of the GL 4.9 project, maintained independently from the original GL Android repository.

## Project contents
- Complete GL 4.9 Android shell and native bridge.
- Web interface: `app/src/main/assets/index.html`.
- Airport automation client: `app/src/main/assets/airport-login.js`.
- Airport account center, browser module, QR flow, local data and supporting Kotlin services.
- Product specification and independent GitHub Actions build workflow.

## Build
Run **GL-web 4.9 Android APK** on `main`, or locally:

```bash
gradle -p GL-web :app:assembleDebug --no-daemon
```

Artifact: `GL-web-4.9-debug.apk`.

## App identity
- Display name: GL-web
- Application ID: `com.cobods.glweb`
- Version: `4.9`
- Kotlin namespace remains `com.cobods.gl` to preserve the migrated source structure.

## Signing
The workflow uses Android's standard debug signing key. Private keystores and signing archives are intentionally not copied into this public repository. This is a testing build, not a production release.

## Migration
Source: `cobods-tech/apk-build`, branch `gl-legacy-browser-collector`. Historical Notes APKs and unrelated signing archives are excluded.
