#!/usr/bin/env python3
"""Check UIAutomator's real Android 9 accessibility tree after remote input."""
from pathlib import Path
import re
import struct
import sys
import xml.etree.ElementTree as ET


def check(root):
    trees = {}
    for file in sorted(root.glob('*.xml')):
        tree = ET.parse(file)
        labels = [node.get(key) for node in tree.iter('node') for key in ('text', 'content-desc') if node.get(key)]
        texts = '\n'.join(labels)
        assert not any(term in texts for term in ('系统更新', '检查更新', '固件升级', '重启安装')), file
        trees[file.stem] = texts
    assert len(trees) >= 25, sorted(trees)

    def has(screen, *labels):
        for text in labels:
            assert text in trees[screen], (screen, text, trees[screen])

    def focused(screen, title):
        tree = ET.parse(root/(screen + '.xml'))
        views = [v.get('content-desc', '') for v in tree.iter('node') if v.get('focused') == 'true']
        assert any(v.startswith(title) for v in views), (screen, title, views)

    for screen in ('home', 'home-1920x1080', 'home-960x540'):
        has(screen, '网络连接', '显示与声音', '应用管理', '语音助手', '桌面与屏保', '遥控与蓝牙', '系统与权限', '关于设备')
        focused(screen, '网络连接')
        png = (root/(screen + '.png')).read_bytes()
        size = struct.unpack_from('>II', png, 16)
        assert size == {'home': (1280, 720), 'home-1920x1080': (1920, 1080), 'home-960x540': (960, 540)}[screen], (screen, size)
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
    has('voice', '语音听写', '常用说法')
    has('storage', '内部存储', '运行内存')
    has('remote', '按键测试')
    has('launcher', '默认桌面')
    for screen in ('system', 'system-960x540', 'system-1920x1080'):
        has(screen, '系统与权限', '存储与内存', '位置信息')
    has('about', '设备型号', '固件版本')
    has('scrolled', '许可与隐私')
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
