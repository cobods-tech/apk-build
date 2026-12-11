# 签名密钥（debug keystore）

| 项 | 值 |
|---|---|
| 文件 | `notes_signing.keystore`（JKS） |
| alias | `androiddebugkey` |
| keystore 密码 | `android` |
| key 密码 | `android` |
| SHA-256 | `1E:08:A9:03:AE:F9:C3:A7:21:51:0B:64:EC:76:4D:01:D3:D0:94:EB:95:41:61:B6:25:44:EA:8F:18:7B:59:53` |
| 证书 | `notes_signing_cert.pem` |

## 用 apksigner（V1+V2+V3）
```bash
zipalign -p -f 4 app-unsigned.apk app-aligned.apk
apksigner sign --ks notes_signing.keystore --ks-key-alias androiddebugkey \
  --ks-pass pass:android --key-pass pass:android \
  --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true \
  --out app-signed.apk app-aligned.apk
apksigner verify --print-certs app-signed.apk
```

## 用 uber-apk-signer
```bash
java -jar uber-apk-signer-1.3.0.jar -a app.apk \
  --ks notes_signing.keystore --ksAlias androiddebugkey \
  --ksPass android --ksKeyPass android -o out
```

## 用 uber-apk-signer 内置调试密钥（不指定 keystore，效果完全相同）
```bash
java -jar uber-apk-signer-1.3.0.jar -a app.apk -o out
```
uber 内置的 `debug.keystore` 与本文件是同一把钥匙（alias `androiddebugkey`，口令 `android`）。

> 提示：这是 Android SDK 官方 debug 证书（2016 年生成，2044 年到期），任何人都能从 SDK 获得同一把私钥，不要把它当作防篡改手段；它的唯一作用是保证「覆盖安装不冲突」。
