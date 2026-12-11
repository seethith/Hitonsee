# 发布签名

Release 变体的签名密钥**不入库**：密钥库文件与密码分开存放，密码只在本机 macOS 钥匙串里。

## 一眼看懂

| 项 | 值 |
|---|---|
| 钥匙串条目（service） | **`Hitonsee-Key`** |
| 钥匙串账号（account） | `seethith` |
| 钥匙串里存的是什么 | 密钥库的 `storePassword`（同一密码也用作 `keyPassword`） |
| 密钥库文件 | `release-key/Hitonsee-Key.p12`（PKCS#12，已被 `.gitignore` 忽略） |
| 密钥库别名（alias） | `Hitonsee-Key` |
| 证书主体 | `CN=Hitonsee, OU=Release, O=seethith`，RSA 4096 |
| 环境变量 | `HITONSEE_RELEASE_STORE_PASSWORD` / `HITONSEE_RELEASE_KEY_PASSWORD` |

## 取密码与打 Release 包

```bash
eval "$(./scripts/android signing-env)"
./gradlew :app:assembleRelease --console=plain
```

产物落在 `app/build/outputs/apk/release/hitonsee_v<版本>_<git短哈希>.apk`。

校验包名、版本与签名：

```bash
./scripts/android apk-info app/build/outputs/apk/release/*.apk
./scripts/android apk-sign app/build/outputs/apk/release/*.apk
```

期望：包名 `hitonsee.app`、`versionName` 与 `version.properties` 一致、证书主体 `CN=Hitonsee, OU=Release, O=seethith`、v2 方案通过。

## 重建 / 备份密钥

请务必将 `release-key/Hitonsee-Key.p12` 妥善离线备份，后续所有版本沿用同一密钥才能无损覆盖升级。
