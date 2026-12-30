# 8188 发布签名

GitHub Actions 分别为设置应用、OTA 包和更新清单签名。正式私钥来自 GitHub Actions Secrets，值为 Base64 编码的 PKCS#8 DER。HaloTV 5.4 标准版保留上游原签名，构建时校验原包和证书的 SHA-256，不再读取旧桌面密钥。

| Secret 名称 | 验证材料 |
| --- | --- |
| `E900_APK_PK8_B64` | `signing/suite.x509.pem` |
| `E900_OTA_PK8_B64` | `signing/ota.x509.pem` 和 Recovery 的 `ota.keys` |
| `E900_FEED_PK8_B64` | `app/src/main/assets/ota/release-public.der` |

1.9.0 起重新使用现有签名身份。签名缺失或不匹配时终止发布。公开的 AOSP 测试材料不得用于正式固件。

语音内容复用清单签名身份。内容工作流仅在专门的签名步骤读取 `E900_FEED_PK8_B64`，签名输入固定以 `E900-VOICE-1` 和换行开头，客户端验签后检查前缀、时间和数据格式。该文件不能作为 OTA 清单使用，内容分支的写入不会触发固件发布。

请妥善保管私钥并限制发布权限。切勿将私钥、Base64 值或签名过程的临时文件提交到仓库。更换应用签名会影响覆盖安装。
