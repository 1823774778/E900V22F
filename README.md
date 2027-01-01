# E900V22F 定制系统 · 8188

[![固件构建](https://github.com/1823774778/E900V22F/actions/workflows/build.yml/badge.svg)](https://github.com/1823774778/E900V22F/actions/workflows/build.yml) · [固件下载](https://github.com/1823774778/E900V22F/releases/latest) · [更新日志](CHANGELOG.md)

面向创维 E900V22F 的 Android 9 实验固件，目标板为 GXLX3 AZ201 2G（S905L3S / S905L3SB，`p291_iptv`）。同型号盒子可能使用不同主板。USB 线刷可能清空数据，请核对芯片、内存和板号，备份重要数据并准备匹配的恢复包。

## 桌面与系统应用

- 开机及主页键打开 HaloTV 5.4 标准版。设置键进入潮汐设置（`cn.tide.tv`）。在「设备与系统 → 原厂高级设置」中可以使用 8188 自带的面板。
- 在「遥控与按键 → 自定义按键」选择 TV 键或学习一个专用键，再指定应用、设置页或小潮助手。跨应用使用需开启全局按键服务。按键检测页显示 Android 收到的事件。
- 在「语音与模型」中配置收音设备、朗读和联网问答。小潮使用本机中文语音识别、按意图训练的字符三元语言模型和设备指令。朗读依赖系统中文语音引擎。联网问答默认关闭，启用后城市名和城市坐标用于 Open-Meteo 天气预报，百科查询文字发给维基百科。
- 首次收音时需授权麦克风和释放中文模型，设备需要约 70 MB 可用数据空间。支持 Android 提供的录音输入，也可用文字提问。
- 小白文件管理器 TV 版（`com.xiaobaifile.tv`）首次开机时安装到用户分区。已有安装时直接记录成功，卸载后重启会保留卸载状态。恢复出厂会清除这条记录。
- 构建 33 曾移除自研设置、配套语音助手、应用快捷键服务和 HTV 直播。若保留旧用户分区，原先单独安装的 HTV 可能仍在应用列表中，可在应用管理里卸载。
- 本版使用 USB 线刷。单独安装桌面或文件管理器 APK 只更新对应的应用。历史 OTA 升级曾出现反复进入 Recovery 重置菜单的反馈，原因待实机日志确认。遇到此现象请先拍下完整提示，保留日志和数据。
- 面板适配针对 `gxlx3_az201_2g` 的电源、网络和红外反馈灯。实体盒子冷启动、蓝牙遥控、面板接线和断电恢复待实测。

## 发布文件

| 附件 | 用途 |
| --- | --- |
| `E900V22F-Suite-USB.img` | Amlogic USB 线刷镜像 |
| `HaloTV.apk`、`Xiaobai.apk` | 官方标准版桌面与小白文件管理器 TV 版，均为原签名 APK |
| `CHANGELOG.md`、`HaloTV-Licenses.zip` | 更新日志与上游许可声明 |
| `boot-contract.json`、`SHA256SUMS.txt` | 分区与固件检查报告、同版附件的校验值 |

下载同一版本的全部附件后，在对应目录运行 `sha256sum -c SHA256SUMS.txt`。请勿把基线镜像当作本项目发布版。

## 源码与构建

推送到 `main` 时，[GitHub Actions](.github/workflows/build.yml) 会运行固件和 Recovery 回归检查，验证 APK 签名，组装并回读 USB 镜像。发布前核对七个文件的名称、大小和 SHA-256，发布后再次下载并核对报告与校验文件。构建号为主工作流运行编号加 3。

- 固件输入固定为 [8188 基线](https://github.com/1823774778/E900V22F/releases/tag/base-fh8188)，SHA-256 为 `83b5fbcb2cd1a3899912e0e8ee0f2f70bd4d7aed73bc36bdc1d235070008466d`。此为第三方底包，散列值只能核对文件一致性，未进行完整安全审计。
- `fh8188-v1` 的专用 Recovery 镜像 SHA-256 为 `84deec9059f1d322107acbfa575516d3c865340f34310bd037dff3bbe7eb6c9e`。更换 Recovery、密钥或分区布局需重新评估通道兼容性。参见[签名说明](signing/README.md)。
- `scripts/fetch_halotv.sh` 固定获取 [Null9797 的 HaloTV](https://github.com/Null9797/halo-tv) 5.4 Standard 443 原包及许可材料，核对 SHA-256 和官方证书。原包不修改、不重签，作为普通系统应用安装，不授予特权白名单。仅供个人、家庭非商业使用，遵循[上游许可](https://github.com/Null9797/halo-tv/blob/v5.4-halo/LICENSE-HaloTV.md)。本项目由社区独立维护。
- [镜像检查](scripts/fh8188/contract.py) 核对原厂设置 APK 的摘要、开机与按键路由、预置应用、系统权限和分区布局。`boot-contract.json` 中的 `online_ota` 为 `false`。
- [历史 Recovery 核验](.github/workflows/ota-audit.yml) 可手动检查旧版镜像和升级包。

## 卡在蓝色开机图怎么办

- 保持稳定供电。没有看到进度时也不能排除设备正在写入。不要反复断电、盲按遥控器或执行清除数据、恢复出厂、重复安装。
- 若之后出现可读的 Recovery 菜单，先记录完整提示。只有确认没有进行中的安装或写入、菜单已恢复响应时，才选择一次 **Reboot system now** 正常重启。能进入 Android 后先备份重要数据。
- 若始终停在开机图或重启后仍回到该画面，需要核对主板丝印、芯片和内存，用匹配的维修方案检查引导记录。有重要数据时先要求保留原机分区并请维修人员评估。USB 线刷可能清空数据，本项目镜像不能保证修复该故障。
