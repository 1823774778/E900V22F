# E900V22F 定制系统套件

[![Build E900V22F custom firmware](https://github.com/1823774778/E900V22F/actions/workflows/build.yml/badge.svg)](https://github.com/1823774778/E900V22F/actions/workflows/build.yml)

面向 **创维 E900V22F 移动高清盒子6 / S905L3SB / Android 9** 的可复现固件：
从官方 `20240426` OTA 原包重建 Android 镜像，安装由源码编译的
[GenTV](https://github.com/joyce677/GenTV) 桌面，并加入自研设置 App 与离线语音助手。
每次推送由 GitHub Actions 自动生成 Amlogic USB 线刷包和 recovery OTA 包，发布到
[Releases](https://github.com/1823774778/E900V22F/releases/latest)。

> **验证范围**：完整构建流程、镜像格式、校验和与 OTA payload 已在本机验证；
> **尚未在 E900V22F 真机上刷入验证**。第一次线刷前请备份，并确认设备确为
> S905L3SB 版 E900V22F。刷机有风险，后果自负。

## 下载与刷机

最新 Release 附件：

| 文件 | 用途 |
| --- | --- |
| `E900V22F-Suite-USB.img` | **首次安装/救砖推荐。** Amlogic USB Burning Tool 完整线刷包，已替换 system/vendor 并更新官方 boot/recovery/bootloader 等分区 |
| `E900V22F-Suite-OTA.zip` | recovery 升级包，可从原厂系统或已刷本套件的设备安装 |
| `apk/E900V22FSuite.apk` | 自研设置 + 语音助手（已装入 USB/OTA system 镜像，APK 单独提供供检查） |
| `apk/GenTV.apk` | 从 joyce677/GenTV 源码编译的桌面（已装入镜像） |
| `SHA256SUMS.txt` | 以上文件的 SHA-256 |

### 第一次：USB 线刷

1. 使用支持 **S905L3SB** 的 Amlogic USB Burning Tool（本套件用 V2.2.7 制作；原厂资料推荐 V2.2.7 或 V2.2.5）。
2. 载入 `E900V22F-Suite-USB.img`，连接盒子进入烧录模式，开始烧录。
3. 建议勾选“擦除所有数据 / Erase all”，清除原厂桌面和设置的缓存；不擦除时旧应用数据可能保留。
4. 首次启动等待系统优化完成。若出现选择桌面提示，选择 **GenTV**；开机后系统会自动授予录音权限、
   启用语音键捕获并把 GenTV 设为默认 Home。
5. 遥控器**设置键**打开 E900 设置，**语音键/搜索键**唤起语音助手。设置页也能重新启用按键捕获。

**也可以从原厂 recovery 直接安装 OTA**：原厂 recovery 的 `/res/keys` 和原厂 OTA 签名用的都是
AOSP testkey（已核对 modulus 与指纹），本项目沿用同一 testkey，因此不需要先线刷也能通过原厂
recovery 的验签。把 `E900V22F-Suite-OTA.zip` 按原厂升级方式放到 U 盘根目录的 `update.zip`
位置并执行升级。OTA 会格式化 data/cache，升级前请自行备份。首次安装仍推荐 USB 线刷包，
因为它同时更新 boot、recovery、dtb 等完整分区，也更适合救砖。USB 包也会把原厂创维证书和
testkey 一起写入 system 的 `otacerts.zip`，方便系统内的各类更新校验。

USB 包保留官方 S905L3SB 的 `bootloader.img`，晶晨的 USB/DDR 初始化部分沿用已发布的
S905L3SB 包；若线刷卡在 `BL2`/DDR，请先恢复原厂线刷包再反馈。

## 包含什么

### GenTV 桌面

- [joyce677/GenTV](https://github.com/joyce677/GenTV) 作为 git 子模块固定在构建时的提交。
- 在 Actions 中从 `gentv/launcher` 源码编译 `assembleDebug`，应用 ID `com.gentv.tv`，
  安装为系统特权应用，并由开机回调设为默认 Home。
- 未修改 GenTV 源码。使用 GenTV 自带的 debug 签名。

### E900V22F 自研设置

独立应用 `com.e900v22f.suite`（无 AndroidX、遥控器方向键/确认键可操作）：

- Wi-Fi 开关、扫描、输入密码并连接；显示已连网络。
- 屏幕亮度、媒体音量、静音切换。
- 打开 GenTV、重新设为默认桌面、打开语音助手、重新启用语音键捕获。
- 显示设备/Android/固件版本和安全补丁级别。

可拦截 `android.settings.SETTINGS` 等设置 Intent 和 `KEYCODE_SETTINGS`，因此遥控器设置键会进入
本页面。原厂 `IcntvLauncher`、`SkySettings_new` 和 vendor 的 `MboxLauncher` 会被移除；其他原厂
应用保留。新增 `ro.e900v22f.suite=1.0.0`，可用 `getprop ro.e900v22f.suite` 检查。

### 离线语音助手

- 内置 **Vosk 中文小模型 `vosk-model-small-cn-0.22`**（约 66 MB），首次启动解压到应用私有目录，
  不联网、不依赖原厂 AI 服务。
- `VoiceKeyService`（AccessibilityService）捕获 `VOICE_ASSIST`、`SEARCH`、`ASSIST`、
  `MICMUTE`、`BUTTON_3` 等按键；开机广播自动启用服务并授予录音/定位运行时权限。
- 支持指令：`打开设置`、`返回桌面`、`退出`、`音量加`、`音量减`、`静音`、`蓝牙`、`网络/WiFi`、
  `打开 <应用名>`。识别结果和界面会实时显示。
- 小模型识别率有限，嘈杂环境、远场和口音会影响效果；它不等同于云端大模型助手。
- 模型来自 [Alpha Cephei Vosk Models](https://alphacephei.com/vosk/models)（Apache-2.0），
  文件随 APK 的 `assets/model-cn/` 一起打包。

## 镜像制作方法

1. 下载并校验官方原包（固定 SHA-256）：
   `E900V22F-stock-20240426-update.zip`。
2. `scripts/stock_update.py` 解析 blockimg v4 `transfer.list` + `new.dat.br`，重建
   `system.raw`、`vendor.raw`、`odm.raw`、`product.raw` 四个 ext4 镜像。
3. 编译 GenTV 和本套件 APK；`scripts/patch_rootfs.sh` 在 Linux 上 loop 挂载 system/vendor，
   删除原厂桌面/设置，写入两个 APK、privapp 白名单、`otacerts.zip`，保留 stock SELinux label。
4. 用 Android `img2simg` 把修改后的四个分区转成稀疏镜像。
5. `scripts/build_usb.py` 以已解出的 S905L3SB USB 包固定头部/校验项/分区项为骨架，重新打包
   AML USB 镜像并重算 SHA1 校验描述和文件 CRC。官方 bootloader 同时供 U-Boot/烧录项使用。
6. `scripts/stock_update.py pack-ota` 重新生成 v4 transfer list 和 brotli 数据，
   `signing/signapk.jar` 用 AOSP testkey 签名。`scripts/verify_outputs.py` 再逐项检查 OTA
   payload、zip CRC、AML 头/表/校验和与备份共享。

完整命令见 [`.github/workflows/build.yml`](.github/workflows/build.yml) 和 `scripts/`。
推送任意分支或手动运行 `workflow_dispatch` 都会触发构建；每次运行生成
`suite-build-<run_number>` 标签的 GitHub Release，并上传 Actions artifact。

本地复现需要 Linux（loop 挂载、brotli、e2fsprogs、android-sdk-libsparse-utils）、
JDK 17 和约 10 GB 空间。Windows 无法执行 `patch_rootfs.sh`。

## 目录

| 路径 | 内容 |
| --- | --- |
| `app/` | E900 自研设置与离线语音助手源码、Vosk 模型资源 |
| `gentv/` | GenTV 子模块（源码） |
| `scripts/` | OTA 解包/重建、rootfs 修改、USB 打包和端到端校验 |
| `usb-base/` | 来自 S905L3SB 发布包的 USB 头部与固定项 |
| `signing/` | AOSP testkey、signapk.jar、含创维+本项目证书的 `otacerts.zip` |
| `rootfs/` | 特权权限白名单 |
| `.github/workflows/build.yml` | 自动构建、校验、Release 发布 |

## 已知限制

- 真机刷入、首次开机和遥控器键值尚未验证；如果设置/语音键未触发，可先在设置页点
  “重新启用语音按键捕获”，或用遥控器搜索键/打开语音助手验证。
- GenTV 与本套件均为 debug 签名；OTA 的 testkey 也是公开 AOSP 测试密钥，仅用于升级验签，
  不能作为安全根信任链。
- 只针对 **E900V22F 的 S905L3SB（Android 9，2G+8G）**。不要刷到 S905L3S、E900V22C/D 或其他代工版。
