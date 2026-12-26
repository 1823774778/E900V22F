# E900V22F 定制系统套件

[![Build E900V22F custom firmware](https://github.com/1823774778/E900V22F/actions/workflows/build.yml/badge.svg)](https://github.com/1823774778/E900V22F/actions/workflows/build.yml)

面向 **创维 E900V22F 移动高清盒子6 / S905L3SB / Android 9** 的实验固件：
从仓库固定的 `20240426` OTA 底包重建 Android 镜像，安装由源码编译的
[GenTV](https://github.com/joyce677/GenTV) 桌面，并加入自研设置 App 与离线语音助手。
每次推送由 GitHub Actions 自动生成 Amlogic USB 线刷包和 recovery OTA 包，发布到
[Releases](https://github.com/1823774778/E900V22F/releases/latest)。

> **第 4 版 USB 有黑屏反馈，勿作救砖包。修复版仍待真机验证。** 仅针对 GXLX3 / S905L3SB。
> 底包含第三方预装和追加脚本，固定 SHA-256 仅证明输入一致，并不证明厂商原版或安全性。
> 本版清除已发现的自动装卸应用、强制网络 ADB 启动片段，未对底包做全面安全审计。

## 下载与刷机

最新 Release 附件：

| 文件 | 用途 |
| --- | --- |
| `E900V22F-Suite-USB.img` | Amlogic USB Burning Tool 镜像，会改写 bootloader 和多个分区 |
| `E900V22F-Suite-OTA.zip` | Recovery 升级包，会格式化 data、cache、skparam 等分区；能否安装取决于设备与 Recovery |
| `E900V22FSuite.apk` | 自研设置 + 语音助手（已装入 USB/OTA system 镜像，APK 单独提供供检查） |
| `GenTV.apk` | 从 joyce677/GenTV 源码编译的桌面（已装入镜像） |
| `SHA256SUMS.txt` | 以上文件的 SHA-256 |

下载同一版的五个附件，放在同一目录执行 `sha256sum -c SHA256SUMS.txt`。未核实板号、内存规格，未备份数据和准备好匹配的原厂恢复包时不要刷写。不要盲选全擦或反复改写引导。仅有相同外壳或型号不足以判断兼容性。

### 第 4 版故障证据与复测

复核基线：`suite-build-4` 的 USB SHA-256 为 `27ac8ace1ffafdcd92b94f2431fc85f58cb7e676267c10225a66be7a23ec568d`。

- 展开 system：`sys.deflauncher.pkg/cls` 指向已删除的 `com.dangbei.tvlauncher/.activity.SplashActivity`。底包 `services.vdex` 的 `PowerManagerService.wakeupDefLauncher` 使用这对属性。冷启动 `ActivityManagerService.startHomeActivityLocked` 的非工测分支显式请求镜像中没有的 `com.skyworth.hwauthplugin/.MainActivity`，并非普通 HOME；仅注册 HOME 不能保证被启动。原套件只尝试写偏好且未显式启动，声明的 `SET_PREFERRED_ACTIVITY` 也不是此系统可授予的权限。修复不修改厂商认证、工测逻辑或系统框架。
- 展开 vendor：`remote.tab1/2` 对 `0xdd22`、`0xff00` 都把 `0x88` 和 `0x95` 映射为 158（返回）。GXLX3 设备树的对应键为 102 和 158。现恢复 HOME/返回，保留方向、确认和设置，并只加载实际存在的两张表。框架部分 HOME 分支写死了不存在的 `tv.icntv.ott`；套件按键服务运行时尝试转发 HOME。不能据此断定整只遥控器或所有协议失效。
- 第 4 版动画 ZIP 完整，但八张图相邻帧亮度变化超过 19/255 的像素不到 0.04%。现用未压缩 PNG 序列显示 **E900V22F + 往返蓝条**，标识已进入 Android 动画阶段，不是引导程序的静态 Logo。
- 冷启动、重启、待机唤醒各检查一次：观察蓝条、GenTV、方向/确认/返回/HOME/设置，蓝牙遥控另测配对。没有蓝条不能直接判定为桌面故障；请保留烧录结果与脱敏的冷启动串口日志，按 BL2/DDR → U-Boot/DTB → 内核挂载 → SurfaceFlinger → system_server 排查。切勿在不清楚电平、针脚时接线。

已有授权的本地 ADB 连接可只读采集以下信息（替换 `<serial>`，不用开放网络调试）。`getevent` 测试后按 Ctrl+C，日志分享前移除序列号等隐私，结束后关闭调试。

```sh
adb -s <serial> shell getprop ro.e900v22f.suite
adb -s <serial> shell getprop sys.boot_completed
adb -s <serial> shell getprop init.svc.bootanim
adb -s <serial> shell getprop sys.deflauncher.pkg
adb -s <serial> shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME
adb -s <serial> shell dumpsys activity activities
adb -s <serial> shell getevent -lt
adb -s <serial> logcat -b all -d -s E900Boot ActivityManager WindowManager AndroidRuntime BootAnimation
```

## 包含什么

### GenTV 桌面

- [joyce677/GenTV](https://github.com/joyce677/GenTV) 作为 git 子模块固定在构建时的提交。
- 在 Actions 中从 `gentv/launcher` 源码编译 `assembleDebug`，应用 ID `com.gentv.tv`，
  安装为普通系统应用，随包安装 ARM JNI 库。通过系统首选配置指定 HOME；开机广播解锁后显式请求 GenTV，锁定阶段或无法启动时尝试保留的 Mbox 桌面。遇到系统选择器时请选 GenTV。
- 未修改 GenTV 源码。使用 GenTV 自带的 debug 签名。

### E900V22F 自研设置

独立应用 `com.e900v22f.suite`（无 AndroidX、遥控器方向键/确认键可操作）：

- Wi-Fi 开关、扫描、输入密码并连接；显示已连网络。
- 屏幕亮度、媒体音量、静音切换。
- 打开 GenTV、检查系统 HOME 解析结果、打开语音助手、重新启用语音键捕获。
- 显示设备/Android/固件版本和安全补丁级别。

可处理 `android.settings.SETTINGS` 等设置 Intent 和 `KEYCODE_SETTINGS`。移除当贝 `IcntvLauncher`，保留包含蓝牙配对界面的 `SkySettings_new` 和支持直接启动的 `MboxLauncher`。版本标记 `ro.e900v22f.suite=1.0.1`。

### 离线语音助手

- 内置 **Vosk 中文小模型 `vosk-model-small-cn-0.22`**（约 66 MB），首次启动解压到应用私有目录，
  不联网、不依赖原厂 AI 服务。
- `VoiceKeyService`（AccessibilityService）捕获 `VOICE_ASSIST`、`SEARCH`、`ASSIST`、
  `MICMUTE`、`BUTTON_3` 等按键；开机广播尝试启用服务，录音和定位在使用对应功能时请求授权。
- 支持指令：`打开设置`、`返回桌面`、`退出`、`音量加`、`音量减`、`静音`、`蓝牙`、`网络/WiFi`、
  `打开 <应用名>`。识别结果和界面会实时显示。
- 小模型识别率有限，嘈杂环境、远场和口音会影响效果；它不等同于云端大模型助手。
- 模型来自 [Alpha Cephei Vosk Models](https://alphacephei.com/vosk/models)（Apache-2.0），
  文件随 APK 的 `assets/model-cn/` 一起打包。

## 镜像制作方法

1. 下载并校验固定 SHA-256 的底包：
   `E900V22F-stock-20240426-update.zip`。
2. `scripts/stock_update.py` 解析 blockimg v4 `transfer.list` + `new.dat.br`，重建
   `system.raw`、`vendor.raw`、`odm.raw`、`product.raw` 四个 ext4 镜像。
3. 编译 GenTV 和本套件 APK；`scripts/patch_rootfs.sh` 在 Linux 上 loop 挂载 system/vendor，
   写入 APK、首选项、按键表、动画、privapp 白名单和 `otacerts.zip`，保留 SELinux 标签。只读复查启动契约。
   卸载后运行 `python3 scripts/check_ext4.py`。只有完整检查报告仅含已知的 inode 位图填充问题时，才对构建目录中的临时镜像运行 `e2fsck -fp`。最终 `system` 和 `vendor` 均须通过 `e2fsck -fn`（退出码 0），否则停止打包。
4. 用 Android `img2simg` 把修改后的四个分区转成稀疏镜像。
5. `scripts/build_usb.py` 以已解出的 S905L3SB USB 包固定头部/校验项/分区项为骨架，重新打包
   27 项 AML USB 镜像。模板 0+1 等于 4（USB/SDC），7 独立写入 E900 GXLX3 `bootloader.img`，13 仍共享 2。按底包 `boot.img` 的 `androidboot.dtbo_idx=0` 保留 `dtbo.img` 并生成 VERIFY。与旧包的差异不代表已证明 DDR 或 DTBO 是实机黑屏原因。
6. `scripts/stock_update.py pack-ota` 重新生成 v4 transfer list 和 brotli 数据，
   `signing/signapk.jar` 用 AOSP testkey 签名。`scripts/verify_outputs.py` 再逐项检查 OTA
   payload、zip CRC、AML 头/表/校验和、备份共享、启动项来源，并从最终 USB 展开四个稀疏分区与 raw 逐一比对。

完整命令见 [`.github/workflows/build.yml`](.github/workflows/build.yml) 和 `scripts/`。
推送任意分支或手动运行 `workflow_dispatch` 都会触发构建；每次运行生成
`suite-build-<run_number>` 标签的 GitHub Release，并上传 Actions artifact。

本地复现需要 Linux（loop 挂载、brotli、e2fsprogs、android-sdk-libsparse-utils）、
JDK 17（应用编译）、JDK 8（OTA 签名）和约 10 GB 空间。Windows 无法执行 `patch_rootfs.sh`。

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
