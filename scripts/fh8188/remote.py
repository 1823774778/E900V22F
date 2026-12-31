"""Targeted key layouts for remotes identified in 8188 and Skyworth's 20240426 vendor image."""
import re
import xml.etree.ElementTree as ET

SUITE = 'com.e900v22f.suite'
HALOTV = 'app.halotv.launcher'
HALO_ACTIVITY = 'app.orchard.tv.MainActivity'
HALO_SHA256 = 'e1baa73fef30c70a7551a0313d7edc3a6d59dc36efb864e8bfeaeb544aa2c4a8'
HALO_CERT = 'ed28a19770dac5f926e7adf27224f05dd07d1a6dd54af89fc663bbcf102c41dd'
HOME_PROPS = {
    'sys.deflauncher.pkg': HALOTV,
    'sys.deflauncher.cls': HALO_ACTIVITY,
    'sys.deflaunchersetting.pkg': SUITE,
    'sys.lunch.wait.enable': '1',
    'sys.lunch.wait.pkg': HALOTV + ',' + SUITE,
}
STB_PROPS = ('default_stb.prop', 'default_stb_lc.prop', 'default_stb_lcs.prop')
START = 'HomeDispatchActivity'
VOICE = 'STEM_3'  # KEYCODE 267, supported by 8188 libinput and not reserved by Assistant policy.
HBG = ('1d5a_c081', '1d5a_c082')
# Android's device-name fallback applies only when a more specific IDC is absent.
CMCC_IDC = '/usr/idc/CMCC_Voice_Remote.idc'
CMCC_MIC = b'audio.mic = 1\n'
# Do not change Generic.kl, MUTE, VOLUME_MUTE, the M key, or normal keyboard F5.
VOICE_SCANS = {
    '1d5a_c081': 217, '1d5a_c082': 217, '7045_1820': 194, '7545_0180': 217,
    '005d_0001': 217, '005d_0002': 63, '000d_3838': 63, '006c_2710': 63,
    '0504_6789': 63, '0508_0110': 63,
}
MISSING = {'1d5a_c081', '000d_3838', '006c_2710', '0504_6789'}
DPAD = {1: 'BACK', 28: 'DPAD_CENTER', 102: 'HOME', 103: 'DPAD_UP', 105: 'DPAD_LEFT',
        106: 'DPAD_RIGHT', 108: 'DPAD_DOWN', 113: 'VOLUME_MUTE', 114: 'VOLUME_DOWN',
        115: 'VOLUME_UP', 116: 'POWER', 139: 'MENU', 158: 'BACK', 172: 'HOME',
        176: 'SETTINGS', 353: 'DPAD_CENTER'}
KEY = re.compile(rb'(?m)^[ \t]*key[ \t]+((?:usage[ \t]+)?\w+)[ \t]+(\w+)[^\r\n]*')


def filename(pair):
    vendor, product = pair.split('_')
    return f'/usr/keylayout/Vendor_{vendor}_Product_{product}.kl'


def mappings(data):
    result = {}
    for match in KEY.finditer(data):
        token = match[1].decode().split()
        code = ('usage', int(token[-1], 0)) if len(token) == 2 else int(token[0], 0)
        if code in result:
            raise ValueError(f'duplicate key {code}')
        result[code] = match[2].decode()
    return result


def layout(pair, old):
    scan = VOICE_SCANS[pair]
    before = mappings(old)
    changes = {scan: VOICE}
    if pair in HBG:
        changes[('usage', 0x0c0221)] = VOICE  # Consumer page + AUDIOKEY_VALUE from remote.txt
    if pair in MISSING:
        changes.update(DPAD)
    else:
        changes.update({k: v for k, v in DPAD.items() if k not in before})
    # Linux KEY_TV / KEY_TV2 and their HID Consumer usages.
    for code, usage in ((377, 0x0c0089), (378, 0x0c0097)):
        if code not in before:
            changes[code] = 'TV'
        if before.get(code, 'TV') == 'TV' and ('usage', usage) not in before:
            changes[('usage', usage)] = 'TV'
    if 582 in before and before[582] == 'VOICE_ASSIST':
        changes[582] = VOICE
    def replace(match):
        tokens = match[1].decode().split()
        code = ('usage', int(tokens[-1], 0)) if len(tokens) == 2 else int(tokens[0], 0)
        if code not in changes:
            return match[0]
        return b'key ' + match[1] + b'    ' + changes[code].encode()
    result = KEY.sub(replace, old).rstrip() + b'\n\n# E900V22F remote-specific keys\n'
    for code, name in changes.items():
        if code in before:
            continue
        key = 'usage 0x%06x' % code[1] if isinstance(code, tuple) else str(code)
        result += f'key {key}    {name}\n'.encode()
    after = mappings(result)
    if after != {**before, **changes} or after[scan] != VOICE:
        raise ValueError(f'incomplete layout for {pair}')
    if pair not in MISSING:
        for code, name in before.items():
            if code not in (scan, 582, ('usage', 0x0c0221)) and after.get(code) != name:
                raise ValueError(f'changed unrelated key {code}')
    return result


def key_policy(data):
    # Preserve the vendor's factory, IPTV and service-provider conditions verbatim.
    updated = data
    for old, new, count in [
        (b'com.android.settings.fh.MainActivity', (SUITE + '.SettingsActivity').encode(), 1),
        (b'<packageName>com.android.settings</packageName>', f'<packageName>{SUITE}</packageName>'.encode(), 1),
        (b'com.dangbei.launcher.ui.main.MainActivity', (SUITE + '.' + START).encode(), 2),
        (b'com.dangbei.tvlauncher', SUITE.encode(), 2),
    ]:
        if updated.count(old) != count:
            raise ValueError(f'unexpected FH key routes for {old}')
        updated = updated.replace(old, new)
    # Key-up is a UI-only fallback when the accessibility filter did not consume the pair.
    # An Android application calling this same exported activity cannot start recording.
    marker = b'<keyType name="singlekey">'
    if updated.count(marker) != 1:
        raise ValueError('missing singlekey policy')
    fallback = f'''
        <keyFunction>
            <keyName>E900Voice</keyName>
            <keyValue>267</keyValue>
            <keyDownUp>1</keyDownUp>
            <dispatch>-1</dispatch>
            <event>startActivity</event>
            <packageName>{SUITE}</packageName>
            <className>{SUITE}.VoiceEntryActivity</className>
            <flag>Intent.FLAG_ACTIVITY_NEW_TASK</flag>
        </keyFunction>'''.encode()
    updated = updated.replace(marker, marker + fallback)
    ET.fromstring(updated)
    return updated


def start_home(data):
    old = b'<packageName>com.dangbei.tvlauncher</packageName>'
    start = b'<startType>startActivityForPackage</startType>'
    if data.count(old) != 3 or data.count(start) != 3:
        raise ValueError('unexpected FH startup policy')
    new = f'<packageName>{SUITE}</packageName>\n        <className>{SUITE}.{START}</className>'.encode()
    result = data.replace(start, b'<startType>startActivity</startType>').replace(old, new)
    ET.fromstring(result)
    return result


def vendor_init(data):
    old = b'service remotecfg /vendor/bin/remotecfg /vendor/etc/remote.conf'
    if data.count(old) != 1:
        raise ValueError('missing legacy remote service')
    data = data.replace(old, old + b'\n    disabled')
    for value, red, green in [('on', 1, 0), ('off', 0, 1)]:
        event = f'on property:vendor.ledlightred={value}\n'
        old = (event + f'    write /sys/class/leds/sys_led/brightness {green}').encode()
        if data.count(old) != 1:
            raise ValueError('unexpected vendor LED policy')
        changes = [('red', red), ('green', green)]
        commands = [f'    write /sys/class/leds/sys_{color}/brightness {state}'
                    for color, state in sorted(changes, key=lambda entry: entry[1])]
        # Retain the old sys_led operation for any non-AZ201 board in the vendor multi-DT.
        data = data.replace(old, old + b'\n' + '\n'.join(commands).encode())
    return data


def ir_loader(data):
    commands = [f'remotecfg -t /vendor/etc/remote.tab{i} -c /vendor/etc/remote.cfg'.encode() for i in (1, 2, 3)]
    if [line.strip() for line in data.splitlines() if line.strip()] != [b'#!/vendor/bin/sh', *commands]:
        raise ValueError('unexpected 8188 remote table loader')
    lines = [b'#!/vendor/bin/sh']
    for i, command in enumerate(commands, 1):
        lines.extend((b'/vendor/bin/'+command, f'tab{i}=$?'.encode()))
    lines.extend([b'/vendor/bin/log -t E900IR "tab1=$tab1 tab2=$tab2 tab3=$tab3"',
                  b'[ "$tab1" = 0 ] && [ "$tab2" = 0 ] && [ "$tab3" = 0 ]'])
    return b'\n'.join(lines)+b'\n'


def board_init(data):
    cmd = b'    chmod 666 /vendor/bin/remotecfg.sh'
    if data.count(cmd) != 1 or data.count(b'start load_remote') < 1:
        raise ValueError('unexpected load_remote service')
    return data.replace(cmd, b'    # /vendor/bin/remotecfg.sh is installed read-only and is run by the vendor shell.')
