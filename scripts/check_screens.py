#!/usr/bin/env python3
"""Check UIAutomator's real Android 9 accessibility tree after remote input."""
from pathlib import Path
import re
import struct
import sys
import xml.etree.ElementTree as ET


def check(root):
    trees = {}
    bounds = {}
    for file in sorted(root.glob('*.xml')):
        tree = ET.parse(file)
        bounds[file.stem] = tree.find('node').get('bounds')
        labels = [node.get(key) for node in tree.iter('node') for key in ('text', 'content-desc') if node.get(key)]
        texts = '\n'.join(labels)
        assert not any(term in texts for term in ('准备安装', '立即安装', '固件升级', '重启安装')), file
        trees[file.stem] = texts
    assert len(trees) >= 25, sorted(trees)

    def has(screen, *labels):
        for text in labels:
            assert text in trees[screen], (screen, text, trees[screen])

    def focused(screen, title):
        tree = ET.parse(root/(screen + '.xml'))
        views = [v.get('content-desc', '') for v in tree.iter('node') if v.get('focused') == 'true']
        assert any(v.startswith(title) for v in views), (screen, title, views)

    # On Android 9, wm size changes the logical window, while screencap
    # continues to capture the emulator's 1280x720 physical framebuffer.
    for width, height in ((1280, 720), (1920, 1080), (960, 540)):
        suffix = '' if width == 1280 else f'-{width}x{height}'
        for screen in ('home' + suffix, 'system' + suffix):
            assert bounds[screen] == f'[0,0][{width},{height}]', (screen, bounds[screen])
            png = (root/(screen + '.png')).read_bytes()
            assert png.startswith(b'\x89PNG\r\n\x1a\n'), screen
            size = struct.unpack_from('>II', png, 16)
            assert size in ((1280, 720), (width, height)), (screen, size)
        has('home' + suffix, '网络连接', '显示与声音', '应用与底栏', '语音助手', '桌面外观', '时钟与天气', '个人与家庭', '遥控与蓝牙', '系统与权限', '关于设备')
        focused('home' + suffix, '网络连接')
        has('appearance' + suffix, '文字与快捷图标', '桌面文字颜色', '设置图标位置', '设置图标显示', '桌面快捷栏', '扫码设置')
        focused('appearance' + suffix, '桌面外观')
        has('system' + suffix, '系统与权限', '内部存储', '位置信息')
    focused('return', '显示与声音')
    has('sound', '媒体音量', '显示与声音')
    has('volume', '保存音量')
    has('adjust', '保存音量')
    for screen in ('save', 'cancel'):
        assert '保存音量' not in trees[screen], screen

    def volume(screen):
        # The page position uses double spaces. Match the volume only.
        matches = re.findall(r'(?m)^(\d+) / (\d+)$', trees[screen])
        assert matches, (screen, trees[screen])
        # UIAutomator may include the underlying list before the modal's preview value.
        return int(matches[-1][0])
    baseline = volume('sound')
    assert volume('volume') == volume('cancel') == baseline
    assert volume('adjust') == baseline + 2 and volume('save') == baseline + 1
    has('voice', '语音听写', '常用说法', '音频输入')
    has('voice-online', '联网问答', '天气城市', '钦州', '语音播报', 'GitHub 加速', 'gh-proxy.com')
    has('voice-direct', '直连 GitHub 和数据源')
    has('voice-input', '上次收音', '蓝牙直连未授权')
    has('storage', '内部存储', '运行内存')
    has('remote', '按键测试')
    has('launcher', '默认桌面')
    has('about', '设备型号', '固件版本', '系统更新', '在线 OTA')
    has('updates', '检查更新', 'Recovery 诊断', 'gh-proxy.com', '单槽无自动回滚')
    has('recovery-info', '系统构建', '更新证书', 'Recovery 服务', '安装记录')
    has('updates-direct', 'GitHub 直连')
    assert 'gh-proxy.com' not in trees['updates-direct']
    has('support', '许可与隐私', '启动与按键记录')
    has('location-prompt', '开启位置信息', '取消')
    has('location-on', '已开启')
    has('location-off', '已关闭')
    has('network', '网络诊断')
    has('apps', '全部应用', 'E900 设置')
    has('apps-scroll', '11  /  ')
    has('apps-return', '11  /  ')
    has('app-details', '版本 ')
    has('display', '当前显示模式')
    print('Passed Android 9 navigation, focus, volume, location and layout checks:', len(trees), 'screens')


if __name__ == '__main__':
    check(Path(sys.argv[1]))
