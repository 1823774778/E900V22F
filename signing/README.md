# 8188 固件签名校验

潮汐设置使用项目公开证书 `suite.x509.pem` 和 GitHub Actions 中的 `E900_APK_PK8_B64` 签名。镜像打包前检查包名、构建号、签名和识别模型。

当前 USB 发布流程使用 HaloTV 标准版与小白文件管理器 TV 版的原始 APK。构建时校验文件 SHA-256、Android 签名证书和包名。固件回读还会核对原厂设置入口、设置服务和小白安装包的文件摘要。

`signing/ota.x509.pem` 和 `signing/ota.keys` 是现有 `fh8188-v1` Recovery 的公开验证材料。该镜像由 USB 固件一起提供。历史升级包的核验流程见 [Recovery 审计](../.github/workflows/ota-audit.yml)。
