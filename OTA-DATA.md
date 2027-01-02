# E900V22F 8188 保留数据升级分析

**1.23.0 的潮汐 OTA 通道为 fh8188-south-v1。构建 40 及以前无法直接迁入，必须先线刷匹配的 USB 镜像。下文记录旧版故障和模拟结果，实机仍待验证。**

 Recovery 安装器按保留用户分区的方式写入固件。历史模拟中数据盘摘要一致。已有盒子在升级后反复返回重置菜单，目前缺少那次的完整日志，实机验收仍待完成。

## 哪些设备可以用

| 起始环境 | 结论 |
| --- | --- |
| 构建 41 及以上（含构建 46），Android 9、`p291_iptv`、匹配的 `fh8188-south-v1` 固件 | 在「设备与系统 → 系统更新」检查同通道更高构建。构建 46 自身仅发布 USB 镜像，内置客户端仍可接收新 OTA。安装器还校验实际 boot、Recovery、安装来源和分区尺寸。 |
| 构建 34–40、旧 `fh8188-v1` 通道 | 与当前签名适配版 Recovery 不匹配，不能用 OTA 切换通道。 |
| 构建 33 | 使用匹配通道，但镜像已移除自研更新客户端。单独安装普通 APK 无法获得镜像里的升级授权。 |
| 构建 25–27、30–32 | 历史版本使用旧清单协议。当前客户端使用独立的 Tide 签名清单，旧版检查入口无法直接发现它。 |
| 构建 28、29 | 华南 Recovery，属于另一通道，排除在本 OTA 路径之外。 |
| USB 线刷、其他底包、其他板型 | 保留数据结论仅限上述匹配的 Recovery OTA。USB 线刷存在清除用户数据的可能。 |

可对照 [27](https://github.com/1823774778/E900V22F/releases/download/suite-build-27/boot-contract.json)、[28](https://github.com/1823774778/E900V22F/releases/download/suite-build-28/boot-contract.json)、[29](https://github.com/1823774778/E900V22F/releases/download/suite-build-29/boot-contract.json)、[30](https://github.com/1823774778/E900V22F/releases/download/suite-build-30/boot-contract.json)、[31](https://github.com/1823774778/E900V22F/releases/download/suite-build-31/boot-contract.json)、[32](https://github.com/1823774778/E900V22F/releases/download/suite-build-32/boot-contract.json)、[33](https://github.com/1823774778/E900V22F/releases/download/suite-build-33/boot-contract.json) 的镜像报告。机身型号相同仍需核对板型和实际运行的固件。

## 写入过程

1. 潮汐将 ZIP 下载到应用私有数据目录，检查文件大小、签名清单、整包摘要、分区摘要和 Android 整包签名。安装前再次复核，用户确认后调用 RecoverySystem。下载文件、进度、系统日志本身都占用存储。[更新服务](tide/src/main/java/cn/tide/tv/UpdateService.java) · [客户端校验](tide/src/main/java/cn/tide/tv/TidePackage.java)
2. Android 9 把位于 `/data` 的包交给 uncrypt，使用 `/cache/recovery/block.map` 定位数据，借助启动控制消息进入 Recovery。真实关机、块映射和启动控制消息均需要真机确认。[Android 9 RecoverySystem](https://github.com/aosp-mirror/platform_frameworks_base/blob/android-9.0.0_r1/core/java/android/os/RecoverySystem.java) · [ShutdownThread](https://github.com/aosp-mirror/platform_frameworks_base/blob/android-9.0.0_r1/services/core/java/com/android/server/power/ShutdownThread.java)
3. 本项目安装器限定包内条目和机型，使用只读句柄读取数据分区中的升级包。写入前验证两个映像，再依次写入 vendor 和 system，每次同步并回读。无 userdata 镜像或格式化用户分区的指令。单槽写入中断可能留下新旧分区混用的状态。[包策略](scripts/ota_policy.py) · [块映射](recovery/blockmap.go) · [分区访问](recovery/main_linux.go) · [写入与回读](recovery/package.go)
4. 首次启动仍要挂载旧数据、解析 APK 和协调系统配置。第三方应用、文件、登录状态和 Wi-Fi 配置预期随正常挂载的用户分区保留，具体应用可能重建缓存或要求重新登录。旧设置与潮汐设置包名不同，旧绑定和助手偏好没有自动迁移。Android 还可能清理从系统中移除的应用数据。[Android 9 包管理](https://github.com/aosp-mirror/platform_frameworks_base/blob/android-9.0.0_r1/services/core/java/com/android/server/pm/PackageManagerService.java)

## 已有证据与边界

1.23.0 的发布检查从[构建 46 正式镜像](https://github.com/1823774778/E900V22F/releases/tag/suite-build-46)核对 boot、Recovery、升级标识及证书，读取原始 `build.prop`。Actions 用潮汐客户端验证签名清单、包和分区内容，并在模拟数据盘上验证升级前后摘要。此过程未在盒子上执行重启、写入或恢复数据。[来源校验](scripts/ota_source.py) · [构建工作流](.github/workflows/build.yml)

历史 CI 的 16 → 19 和 27 → 32 使用分段存储的模拟数据文件与签名升级包，安装前后模拟数据盘 SHA-256 一致。测试从块映射解析进入写入逻辑，目标为临时文件。厂商 Recovery 的命令处理、真实闪存、启动控制消息清理、旧数据挂载和进桌面都在这项模拟的覆盖范围之外。当前潮汐版本需独立运行构建和实机验证。[历史核验](https://github.com/1823774778/E900V22F/actions/runs/52402501298) · [构建 32](https://github.com/1823774778/E900V22F/actions/runs/52971218867/job/164007417373) · [模拟代码](recovery/package_test.go)

历史审计记录中，Android 的数据分区为 ext4 且带 `formattable`，Recovery 挂载表给出 `encryptable=footer`。Android 9 的格式化分支还要检查挂载错误与分区是否被判定已擦除。单看这些参数无法认定用户数据遭到格式化，也无法推断设备实际加密状态。[挂载审计](https://github.com/1823774778/E900V22F/actions/runs/52402501298/job/162094242262) · [Android 9 fs_mgr](https://github.com/aosp-mirror/platform_system_core/blob/android-9.0.0_r1/fs_mgr/fs_mgr.cpp)

当前固件更新 `ro.e900v22f.build`，沿用同一底包的 `ro.build.fingerprint`。Android 9 原生包管理器用系统指纹变化判定部分升级流程，包括清理包解析缓存。若日志指向包扫描、权限或系统服务崩溃，应核对这个差异。厂商实现和本次故障之间的关联待证实。[固件属性](scripts/build_8188.py) · [Android 9 PackageManagerService](https://github.com/aosp-mirror/platform_frameworks_base/blob/android-9.0.0_r1/services/core/java/com/android/server/pm/PackageManagerService.java)

## 重置菜单如何判断

先拍完整菜单和底部原因，记录升级前后构建号、是否出现过开机动画、是否看到升级成功提示。如能查看 Recovery 日志，保留最近几次启动记录。为保留数据，请避开清除数据、恢复出厂和反复刷入。

| 现场线索 | 核对方向 |
| --- | --- |
| `Update stopped`、签名错误或块映射错误 | 记录第一处错误和最后完成的步骤。写入前失败与写入中断的恢复条件不同。 |
| `Update verified` 后又出现相同的 `--update_package` | 查看是否重复执行同一次安装、Recovery 命令与启动控制消息是否清理。 |
| `--prompt_and_wipe_data`、`--reason=RescueParty` | 检查最早的 system_server 或持久进程崩溃。重置选项是询问，不能单凭菜单判断数据已丢失。 |
| `init_user0_failed`、`set_policy_failed`、`enablefilecrypto_failed` | 关注用户 0 初始化、目录策略或加密路径；须结合厂商系统实际启用的配置。 |
| `--wipe_data`、`fs_mgr_mount_all`、`failed to mount /data`、ext4 错误 | 分别核查擦除请求、挂载故障及文件系统状态。需要后续执行记录才能判断是否确实擦除。 |

上述为排查线索。可用仓库的日志摘要工具提取事件顺序，输出仅含标记与行号。实机验收应在备份后核对测试文件、应用及其数据、无线网络和快捷键，确认进入新构建并再次正常冷启动。[启动日志工具](scripts/boot_trace.py) · [Android 救援机制](https://source.android.com/docs/core/tests/debug/rescue-party) · [Android 9 init](https://github.com/aosp-mirror/platform_system_core/blob/android-9.0.0_r1/init/builtins.cpp)
