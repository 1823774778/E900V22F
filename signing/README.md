# 8188 发布签名

发布流程分别签名系统设置、GenTV、完整 OTA 和在线更新清单。仓库包含公开证书、Recovery 公钥和客户端验证公钥。正式私钥通过 GitHub Actions Secrets 提供，值为 Base64 编码的 PKCS#8 DER。

| Secret 名称 | 验证材料 |
| --- | --- |
| `E900_APK_PK8_B64` | `signing/suite.x509.pem` |
| `E900_GENTV_PK8_B64` | `signing/gentv.x509.pem` |
| `E900_OTA_PK8_B64` | `signing/ota.x509.pem` 与 `signing/ota.keys` |
| `E900_FEED_PK8_B64` | `app/src/main/assets/ota/release-public.der` |

发布时系统信任库与 Recovery 使用同一项目 OTA 证书对应的密钥。设备先用独立的 RSA-3072 公钥验证 `latest.json.sig`，再校验 OTA 文件摘要、整包签名和兼容性。`testkey.pk8` 与 `testkey.x509.pem` 是公开的 AOSP 测试材料，仅用于本地 x86 模拟器构建，禁止用于正式固件。

请妥善备份这四把私钥，限制能改动发布工作流和 `main` 的账户。切勿将私钥、Base64 值或签名过程的临时文件提交到仓库。更换密钥会影响应用覆盖安装、在线检查或 Recovery 信任，需规划兼容迁移。
