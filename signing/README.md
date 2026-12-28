# 8188 发布签名

GitHub Actions 只为设置和 GenTV 两个 APK 签名。正式私钥来自 GitHub Actions Secrets，值为 Base64 编码的 PKCS#8 DER。

| Secret 名称 | 验证材料 |
| --- | --- |
| `E900_APK_PK8_B64` | `signing/suite.x509.pem` |
| `E900_GENTV_PK8_B64` | `signing/gentv.x509.pem` |

1.5.0 起停止生成 OTA 包和更新清单。发布工作流不再读取二者对应的私钥。保留公开的 `ota.x509.pem` 和 `ota.keys`，以维持现有 8188 USB 镜像的系统信任库和 Recovery 字节一致。升级工具仅用于研究历史版本。公开的 AOSP 测试材料不得用于正式固件。

请妥善保管私钥并限制发布权限。切勿将私钥、Base64 值或签名过程的临时文件提交到仓库。更换应用签名会影响覆盖安装。
