# E900V22F 定制系统套件

[![Build E900V22F custom firmware](https://github.com/1823774778/E900V22F/actions/workflows/build.yml/badge.svg)](https://github.com/1823774778/E900V22F/actions/workflows/build.yml)

面向 **创维 E900V22F 移动高清盒子6 / S905L3SB / Android 9** 的实验固件：
从仓库固定的 `20240426` OTA 底包重建 Android 镜像，安装由源码编译的
[GenTV](https://github.com/joyce677/GenTV) 桌面，并加入自研设置 App 与离线语音助手。
每次推送由 GitHub Actions 自动生成 Amlogic USB 线刷包和 recovery OTA 包，发布到
[Releases](https://github.com/1823774778/E900V22F/releases/latest)。

> **第 4、9 版 USB 有黑屏和遥控失效反馈。本版是诊断测试版，未验真机，不是救砖包。** 仅针对 GXLX3 / S905L3SB。
> **第 9 版 OTA 脚本包含格式化 `/data` 的操作，不能保数据。** 不要把旧附件和当前说明混用。
> 底包含第三方预装和追加脚本，固定 SHA-256 仅证明输入一致，并不证明厂商原版或安全性。
> 本版清除已发现的自动装卸应用、强制网络 ADB 启动片段，未对底包做全面安全审计。

## 下载与刷机

以下说明仅适用于 1.1.0 起、附带 `boot-contract.json` 的同一次完整构建：

| 文件 | 用途 |
| --- | --- |
| `E900V22F-Suite-USB.img` | Amlogic USB Burning Tool 镜像，会改写 bootloader 和多个分区 |
| `E900V22F-Suite-OTA.zip` | Recovery 保数据升级包，只写 system/vendor，不格式化 data、cache、skparam；能否安装取决于设备与 Recovery |
| `E900V22FSuite.apk` | 自研设置 + 语音助手（已装入 USB/OTA system 镜像，APK 单独提供供检查） |
| `GenTV.apk` | 从 joyce677/GenTV 源码编译的桌面（已装入镜像） |
| `boot-contract.json` | 脱敏的静态启动链报告；不含串口数据，也不替代真机验收 |
| `SHA256SUMS.txt` | 以上文件的 SHA-256 |

下载同一版的六个附件，放在同一目录执行 `sha256sum -c SHA256SUMS.txt` 核对五项。未核实板号、芯片和内存规格，未备份数据和准备好匹配的原厂恢复包时不要刷写。不要盲选全擦或反复改写引导。仅有相同外壳或型号不足以判断兼容性。

### 第 9 版实包复核与诊断边界

基准：[suite-build-9](https://github.com/1823774778/E900V22F/releases/tag/suite-build-9)，提交 `fa5a02a`，USB SHA-256 `d5a99787b14f85c128528f28b506c6b33266449ac5dd364d0207cc6f404e5aa4`。以下是文件证据，不是故障机器的运行记录：

- USB 27 项与 CRC 通过；第 0+1 项等于第 4 项，设备 bootloader、boot、DT、DTBO、logo、recovery 与固定底包一致。四份 GXLX3 设备树不能代替对实物板号和 DDR 的确认。没有足够证据更换 DDR 参数、引导或显示模式。
- 第 9 版 USB 第 9 项仍是另一机型模板的 cache，展开为 933232640 字节，含历史 Recovery 日志等；目标 cache 为 1 GiB。改为仅在构建目录创建、检查空白 ext4 并回读比对。**这不是导致黑屏的证据。** 此修订只作用于 USB，OTA 不会替换 cache。
- 第 9 版 `init.amlogic.rc` 启动引用缺失 `remote.conf` 的旧服务；实际板级 `load_remote` 脚本含 `set -e`，若首个 `remotecfg` 非零则跳过第二张表。本版禁用无效服务，独立加载 0xdd22、0xff00，记录 `E900IR: tab1=… tab2=…`。退出码不代表收到了按键，蓝牙配对和红外应分开检查。两张表原有 HOME/返回映射一致；`repeat_enable=0`，请先测单次短按，不据长按无连发判断整只遥控失效。
- 第 9 版已有 36 帧移动动画、GenTV 和 Mbox，没有证据证明它们在故障机上显示。本版把唤醒属性、HOME 首选项、开机广播、主页按键统一指向软件绘制的本地首页；无需启动 GenTV、语音模型或联网即可展示。请求失败再尝试 Mbox 和解锁后的 GenTV。没有改系统框架、认证或工测流程；若故障早于 Android 首页，这一改动不会修复它。
- 本版在套件 APK 旁显式部署并核验 ARM 语音库，避免依赖固件的 APK 内库加载方式；第 9 版 APK 本身有原生库，不能据此断定第 9 版加载失败。

**如何定位**：在已有的、已脱敏的单次冷启动串口或日志文件上运行 `python3 scripts/boot_trace.py cold-boot.log`。仅输出预定义事件的首末行号和次数，不连接设备、不回显日志。没有匹配不等于未执行，不同日志源可能缺阶段。按下表将最后可证实的事件与后续第一条异常对照：

| 观察 | 可缩小的范围；仍需核对的证据 |
| --- | --- |
| BL2/DDR → U-Boot/DTB | 板号、内存、所选 DT、引导错误及循环复位；无日志不能判定卡在 DDR |
| Linux → 挂载 → SurfaceFlinger | 内核 panic、具体挂载错误、显示服务与 HDMI 同步；静态 Logo 不是 Android 动画 |
| `bootanim` → `system_server` → 两次开机广播 | 对照移动蓝条、崩溃及广播记录；未见蓝条不等同于桌面失败 |
| `home_request` → `home_created` → `home_first_draw` | 请求成功不等于绘制；首次绘制不证明电视有图像。已绘制但黑屏时另查合成、输出模式、HDMI |
| `E900IR` → Linux 输入 → `home_first_key` / `remote_key` | 分别检查驱动、协议、键布局、系统拦截和应用焦点；用 USB 键盘作对照，勿把键盘事件当成红外证据 |

设置 → 设备与更新 → 启动链记录：仅在本机保留最近 24 个里程碑，`#` 后是启动计数，其后为开机经过毫秒，未记录语音文本、密码或原始日志。按键测试在“蓝牙与遥控”。记录下表时同时提供实际构建号、板号/芯片/内存、已有烧录工具结果；分享前去除序列号、MAC、账号、地址等，不要为采集而盲刷或开放网络调试。

| 场景 | HDMI 信号 / Logo / 蓝条 | 本地首页 / GenTV / Mbox | 红外方向、确认、返回、HOME、设置 | 蓝牙配对、语音 / 键盘对照 |
| --- | --- | --- | --- | --- |
| 断电冷启动 | 待测 | 待测 | 待测 | 待测 |
| 软件重启 | 待测 | 待测 | 待测 | 待测 |
| 待机后唤醒 | 待测（不要求重播动画） | 待测 | 待测 | 待测 |

### 保数据 OTA：全量还是增量

- 采用**单槽、两分区全量**：从白名单重建 Recovery ZIP，不复用旧升级脚本。`system` 327680 块、`vendor` 81920 块（每块 4096 字节，共 1600 MiB 原始数据），blockimg v4 全范围 `new` + Brotli，空 patch、无 stash。先写 vendor 再写 system，各自全范围回读校验。无需旧 system/vendor 逐块一致；代价是每次传输和重写两个完整分区。
- 写入前检查 Recovery 设备名、boot 和 recovery 内容、分区末块可读、挂载状态、固定底包指纹、旧套件标记。仅接受 `1.0.1` 无构建号的旧套件（**不能仅凭该字段识别第 9 版**），或 `gxlx3-20240426` 通道、构建号 ≥10 且低于目标的版本。会临时挂载 system 读取属性；不匹配就停止，不能靠跳过检查升级。
- 包不包含其他分区写入或清除指令，不格式化 data/cache/skparam，不替换 bootloader、内核或 DT。**不是原子更新**，断电、存储故障、Recovery 拒签或旧数据不兼容仍可能导致无法启动；保数据不等于备份，也不能解决引导阶段黑屏。已装旧系统没有新选包页；不要用旧 OTA 过渡。
- 当前只提供本地文件核对与手动 Recovery 说明；没有自动下载、安装、重启或语音刷机。公开 testkey 只能用于测试，须从可信渠道独立核对完整 SHA-256，单凭签名或文件名不足以信任。只有能确认硬件、兼容 Recovery、备份和恢复手段时才考虑升级。
- **不发增量包**：增量可能减小下载量，但要求已知且逐块一致的源镜像、源/目标摘要、临时空间、失败恢复和逐版本测试。第 9 版缺独立构建属性，旧机实际分区未知；仅凭版本名、大小或文件差异不能安全选差分。后续需固定每版 raw 和签名身份，验证差分回放与真机中断恢复后再评估。

### 第 4 版故障证据与复测

复核基线：`suite-build-4` 的 USB SHA-256 为 `27ac8ace1ffafdcd92b94f2431fc85f58cb7e676267c10225a66be7a23ec568d`。

- 展开 system：`sys.deflauncher.pkg/cls` 指向已删除的 `com.dangbei.tvlauncher/.activity.SplashActivity`。底包 `services.vdex` 的 `PowerManagerService.wakeupDefLauncher` 使用这对属性。冷启动 `ActivityManagerService.startHomeActivityLocked` 的非工测分支显式请求镜像中没有的 `com.skyworth.hwauthplugin/.MainActivity`，并非普通 HOME；仅注册 HOME 不能保证被启动。原套件只尝试写偏好且未显式启动，声明的 `SET_PREFERRED_ACTIVITY` 也不是此系统可授予的权限。修复不修改厂商认证、工测逻辑或系统框架。
- 展开 vendor：`remote.tab1/2` 对 `0xdd22`、`0xff00` 都把 `0x88` 和 `0x95` 映射为 158（返回）。GXLX3 设备树的对应键为 102 和 158。现恢复 HOME/返回，保留方向、确认和设置，并只加载实际存在的两张表。框架部分 HOME 分支写死了不存在的 `tv.icntv.ott`；套件按键服务运行时尝试转发 HOME。不能据此断定整只遥控器或所有协议失效。
- 第 4 版动画 ZIP 完整，但八张图相邻帧亮度变化超过 19/255 的像素不到 0.04%。现用未压缩 PNG 序列显示 **E900V22F + 往返蓝条**，标识已进入 Android 动画阶段，不是引导程序的静态 Logo。
- 冷启动、重启、待机唤醒按上表分开记录。切勿在不清楚电平、针脚时接线。

底包默认 `persist.sys.usb.config=none`，Android 下不一定有 USB 调试，这与烧录模式识别是两回事。**仅在已有授权的本地 ADB 连接上**可只读采集以下信息（替换 `<serial>`，不开网络调试）。`getevent` 测试后按 Ctrl+C，日志分享前移除序列号等隐私，结束后关闭调试。

```sh
adb -s <serial> shell getprop ro.e900v22f.suite
adb -s <serial> shell getprop sys.boot_completed
adb -s <serial> shell getprop init.svc.bootanim
adb -s <serial> shell getprop sys.deflauncher.pkg
adb -s <serial> shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME
adb -s <serial> shell dumpsys activity activities
adb -s <serial> shell getevent -lt
adb -s <serial> logcat -b all -d -s E900Boot E900IR ActivityManager WindowManager AndroidRuntime BootAnimation SurfaceFlinger SystemServer
```

## 包含什么

### GenTV 桌面

- [joyce677/GenTV](https://github.com/joyce677/GenTV) 作为 git 子模块固定在构建时的提交。
- 在 Actions 中从 `gentv/launcher` 源码编译 `assembleDebug`，应用 ID `com.gentv.tv`，
  安装为普通系统应用，随包安装 ARM JNI 库。首选 HOME 为套件本地首页，可从中打开 GenTV、电视设置、离线语音或备用 Mbox。保数据升级可能保留旧的默认桌面选择。
- 未修改 GenTV 源码。使用 GenTV 自带的 debug 签名。

### E900V22F 自研设置

独立应用 `com.e900v22f.suite`（无 AndroidX、遥控器方向键/确认键可操作）：

- 左侧六类，右侧设置项。上下移动、右键进入、确定操作、左键或返回回到分类。焦点用青色高亮。网络诊断只读系统状态，可查看有线/Wi-Fi、网关、DNS；无线扫描按需请求定位，支持开放网络及 WPA/WPA2 个人网络。
- 蓝牙配对入口和按键测试、媒体音量/静音、亮度及显示模式。HDMI 外接电视可能需要单独调节。
- 桌面选择入口、语音键服务状态、应用启动与详情、存储与内存、设备信息、启动记录和本地更新核对。厂商缺少相应设置页时功能可能受限。

可处理 `android.settings.SETTINGS` 等设置 Intent 和 `KEYCODE_SETTINGS`。移除当贝 `IcntvLauncher`，保留包含蓝牙配对界面的 `SkySettings_new` 和支持直接启动的 `MboxLauncher`。版本 `ro.e900v22f.suite=1.1.0`，`ro.e900v22f.build` 对应构建号。

### 离线语音助手

- 内置 **Vosk 中文小模型 `vosk-model-small-cn-0.22`**（约 66 MB），首次启动解压到应用私有目录，
  不联网、不依赖原厂 AI 服务。
- `VoiceKeyService`（AccessibilityService）处理主页、设置、`VOICE_ASSIST`、`SEARCH`、`ASSIST`、`BUTTON_3`，不截静音键；开机广播尝试启用。进入语音页后按确定才申请麦克风并收音，返回或离开页面停止。右侧示例无需麦克风。
- 支持 `打开设置`、`返回桌面`、`退出`、`音量加`、`音量调到百分之三十`、`取消静音`、`打开蓝牙设置`、`打开网络设置`、`打开应用管理`、`打开系统更新`（仅打开页面）、`打开 <完整应用名>`。不会执行部分转写或不确定的同名目标。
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
4. `scripts/build_cache.sh` 单独创建空白 cache。用 Android `img2simg` 把五个 USB 文件系统分区转成稀疏镜像。
5. `scripts/build_usb.py` 以已解出的 S905L3SB USB 包固定头部/校验项/分区项为骨架，重新打包
   27 项 AML USB 镜像。模板 0+1 等于 4（USB/SDC），7 独立写入 E900 GXLX3 `bootloader.img`，13 仍共享 2。按底包 `boot.img` 的 `androidboot.dtbo_idx=0` 保留 `dtbo.img` 并生成 VERIFY。与旧包的差异不代表已证明 DDR 或 DTBO 是实机黑屏原因。
6. `scripts/stock_update.py pack-ota` 重新生成 v4 transfer list 和 brotli 数据，
   `signing/signapk.jar` 用 AOSP testkey 签名。`scripts/verify_outputs.py` 再逐项检查 OTA
   payload、zip CRC、AML 头/表/校验和、备份共享、启动项来源，并从最终 USB 展开五个稀疏分区与 raw 逐一比对。

完整命令见 [`.github/workflows/build.yml`](.github/workflows/build.yml) 和 `scripts/`。
推送或手动运行 `workflow_dispatch` 触发构建；成功上传 Actions artifact 后仅 `main` 发布 `suite-build-<run_number>`。构建号须 ≥10。
离线回归：`python3 -m unittest discover -s scripts -p 'test_*.py' -v`；纯 JVM 语音命令回归见工作流中的 `tests/VoiceCommandTest.java`。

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
