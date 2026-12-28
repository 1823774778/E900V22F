# E900V22F 蓝牙遥控器语音解码模块

采用 [10RemoteHub 的 G.722.1 接收器解码库](https://github.com/yizhixiaoheigou/10RemoteHub/tree/d25fc5c00b38af97b45d0690b60de47caff65afc/v1/crates/codec-g7221)，保留上游源码、测试、版权说明和 LGPL-2.1-or-later 许可。外部工程提供独立的 Cargo 工作区、依赖锁、线程状态管理和 JNI 长度检查。共享库不访问设备、网络或文件。

APK 内的 `assets/licenses/remote-voice/` 附带完整组件源码和构建脚本。接收器与 JNI 适配代码可按所附 LGPL 条款修改与重新链接。构建使用 Linux、Rust 1.85 及以上、Android NDK，配置 ANDROID_HOME 后在仓库根目录运行 `bash scripts/build_remote_voice.sh arm` 生成 `work/remote-libs/armeabi-v7a/libe900voice.so`。传入 `preview` 同时生成 Android 9 模拟器使用的 x86 版本。修改后可用自有签名构建测试 APK 和替换共享库，无需项目发布私钥。详细来源见 `codec-g7221/NOTICE.md`。
