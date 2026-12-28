# E900V22F 定制系统 · 8188

[![固件构建](https://github.com/1823774778/E900V22F/actions/workflows/build.yml/badge.svg)](https://github.com/1823774778/E900V22F/actions/workflows/build.yml) · [固件下载](https://github.com/1823774778/E900V22F/releases/latest) · [更新日志](CHANGELOG.md)

面向创维 E900V22F 的 Android 9 实验固件，内置 [GenTV](https://github.com/joyce677/GenTV)、电视版系统设置和离线中文语音助手。目标板为 GXLX3 AZ201 2G（S905L3S / S905L3SB，`p291_iptv`）。同型号盒子可能存在不同板型，刷机前请核对芯片、内存和板号，备份重要数据并准备匹配的恢复包。

> **实体盒子待验证。** 离线构建和模拟器测试无法证明实际冷启动、面板接线、蓝牙麦克风和断电恢复正常。历史第 4、9 版有黑屏或遥控异常反馈，第 9 版 OTA 会清空数据。请勿混用旧附件。

## 选择安装方式

| 当前系统 | 适用方式 | 用户数据 |
| --- | --- | --- |
| 原厂、旧基线、原始 8188 或其他 Recovery | 首次迁移需要本项目配套的 8188 USB 线刷镜像，包含引导程序和专用 Recovery | 线刷可能清空数据，务必先备份 |
| 已安装本项目 `fh8188-v1` 通道且构建号较低 | 在「系统设置 → 系统与权限 → 系统更新」或「关于设备 → 系统更新」检查更新 | 完整 OTA 仅写入 `system` 和 `vendor`，保留 `data` |
| 相同或更高构建号、机型或通道不符 | 不提供在线重装、降级或跨通道升级 | 不执行写入 |

选择「检查更新」后可查看 GitHub 发布的更新日志，再下载完整包。中断后可继续下载同一版本。系统校验发布清单签名、大小、SHA-256、机型和整包签名。选择「准备安装」并再次确认后，系统复核文件并重启进入 Recovery。提供系统文件选择器时，「检查本地包」仅做校验。

本通道使用可跨构建号的完整 OTA，未提供增量包。升级程序只读访问存放升级包的数据分区，不格式化用户数据。正常升级预期保留已安装应用、应用数据和网络设置。单槽设备没有自动回滚能力，升级失败仍可能需要线刷恢复。**升级前备份，安装期间切勿断电。**

## 桌面、设置与遥控器

- 在「桌面与主页 → 默认桌面」切换桌面，在「应用管理」查看应用和权限。系统按可用组件、权限和硬件显示网络、音频、显示及其他操作。预装 GenTV 的系统更新入口使用本项目通道。
- 将创维语音遥控器靠近盒子，同时长按「菜单」和「返回」至少 3 秒进行配对，再按青色麦克风键。可在遥控设置中测试键值、学习语音键并检查语音服务。按键到达与蓝牙麦克风传输需分别验证。
- 仅调整 `gxlx3_az201_2g` 板型的电源、网络和红外反馈灯配置。网络指示随连接状态变化，红外指示响应接收事件。蓝牙按键不一定触发红外反馈。

## 发布文件

| 附件 | 用途 |
| --- | --- |
| `E900V22F-Suite-USB.img` | Amlogic USB 线刷镜像 |
| `E900V22F-Suite-OTA.zip` | 本项目 8188 通道的签名完整升级包 |
| `E900V22FSuite.apk`、`GenTV.apk` | 已内置在固件中的两个应用，单装 APK 无法迁移 Recovery |
| `latest.json`、`latest.json.sig` | 设备使用的更新清单及独立签名 |
| `CHANGELOG.md`、`GenTV-Licenses.zip` | 更新日志与上游许可声明 |
| `boot-contract.json`、`SHA256SUMS.txt` | 分区与固件检查报告、同版附件的校验值 |

下载同一版本的全部附件后，在对应目录运行 `sha256sum -c SHA256SUMS.txt`。请勿把基线镜像当作本项目发布版。

## 源码与构建

`main` 的推送及手动运行 [GitHub Actions](.github/workflows/build.yml) 会执行测试、从固定子模块构建 GenTV、构建设置应用、组装 USB 镜像、签名并模拟 OTA 写入。发布前复核附件与当前提交，完成后将完整版本设为 Latest。构建号为工作流运行编号加 3，14 和 15 留给本地验证。

- 固件输入固定为 [8188 基线](https://github.com/1823774778/E900V22F/releases/tag/base-fh8188)，SHA-256 为 `83b5fbcb2cd1a3899912e0e8ee0f2f70bd4d7aed73bc36bdc1d235070008466d`。此为第三方底包，散列值只能核对文件一致性，未进行完整安全审计。
- `fh8188-v1` 的专用 Recovery 镜像 SHA-256 为 `84deec9059f1d322107acbfa575516d3c865340f34310bd037dff3bbe7eb6c9e`。更换 Recovery、密钥或分区布局需重新评估通道兼容性。参见[签名说明](signing/README.md)。
- 使用 `git submodule update --init` 获取固定的 GenTV 源码。`scripts/prepare_gentv.py` 在构建目录中接入本机桌面、权限和更新入口，保留上游源文件和许可声明。
- 开发环境使用 JDK 17、Android SDK 34、Python 3.12、Go、OpenSSL 和 e2fsprogs。测试可运行 `python -m unittest discover -s scripts -p 'test_*.py' -v` 和 `(cd recovery && go test ./...)`。Java 校验、完整构建和签名测试命令见工作流。
