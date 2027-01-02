"""Targeted key layouts for remotes identified in 8188 and Skyworth's 20240426 vendor image."""
import os
import re
import xml.etree.ElementTree as ET

SETTINGS = 'cn.tide.tv'
SETTINGS_ACTIVITY = 'cn.tide.tv.HarborActivity'
FH_SETTINGS = 'com.fiberhome.settings'
HALOTV = 'app.halotv.launcher'
HALO_ACTIVITY = 'app.orchard.tv.MainActivity'
HALO_SHA256 = os.environ.get('HALO_SHA256', '')
HALO_CERT = 'ed28a19770dac5f926e7adf27224f05dd07d1a6dd54af89fc663bbcf102c41dd'
HOME_PROPS = {
    'sys.deflauncher.pkg': HALOTV,
    'sys.deflauncher.cls': HALO_ACTIVITY,
    'sys.deflaunchersetting.pkg': SETTINGS,
    'sys.lunch.wait.enable': '1',
    'sys.lunch.wait.pkg': HALOTV + ',' + FH_SETTINGS,
}
STB_PROPS = ('default_stb.prop', 'default_stb_lc.prop', 'default_stb_lcs.prop')
# Android's device-name fallback applies only when a more specific IDC is absent.
CMCC_IDC = '/usr/idc/CMCC_Voice_Remote.idc'
CMCC_MIC = b'audio.mic = 1\n'
# Android looks up Vendor_XXXX_Product_YYYY first, then the sanitized device
# name. These aliases cover otherwise unlisted revisions without changing Generic.
NAMED_REMOTES = ('CMCC_Voice_Remote', 'CMCC-Voice-Remote', 'CMCCVoiceRemote',
                 'SK-RM9300', 'SK_RM9300', 'SKRM9300')
# Do not change Generic.kl, MUTE, VOLUME_MUTE, the M key, or normal keyboard F5.
REMOTES = (
    '1d5a_c081', '1d5a_c082', '7045_1820', '7545_0180', '005d_0001',
    '005d_0002', '000d_3838', '006c_2710', '0504_6789', '0508_0110',
)
MISSING = {'1d5a_c081', '000d_3838', '006c_2710', '0504_6789'}
DPAD = {1: 'BACK', 28: 'DPAD_CENTER', 102: 'HOME', 103: 'DPAD_UP', 105: 'DPAD_LEFT',
        106: 'DPAD_RIGHT', 108: 'DPAD_DOWN', 113: 'VOLUME_MUTE', 114: 'VOLUME_DOWN',
        115: 'VOLUME_UP', 116: 'POWER', 139: 'MENU', 158: 'BACK', 172: 'HOME',
        176: 'SETTINGS', 353: 'DPAD_CENTER'}
KEY = re.compile(rb'(?m)^[ \t]*key[ \t]+((?:usage[ \t]+)?\w+)[ \t]+(\w+)[^\r\n]*')


def filename(pair):
    vendor, product = pair.split('_')
    return f'/usr/keylayout/Vendor_{vendor}_Product_{product}.kl'


def named_layout(name):
    return f'/usr/keylayout/{name}.kl'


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
    before = mappings(old)
    # For a missing layout the input is a copy of Generic.kl. Give the remote
    # its navigation keys, leaving desktop keyboard mappings alone.
    changes = {k: v for k, v in DPAD.items() if pair in MISSING or pair in NAMED_REMOTES or k not in before}
    # On keyboard-like remotes KEY_HOME may be mapped to the text cursor.
    for code in (102, 172):
        if before.get(code) == 'MOVE_HOME':
            changes[code] = 'HOME'
    if ('usage', 0x0c0223) not in before:
        changes[('usage', 0x0c0223)] = 'HOME'
    # Android 9 consumes ASSIST and VOICE_ASSIST in the window policy before
    # applications can receive them. Expose just the remote mic as SEARCH.
    for code, action in before.items():
        if code in (194, 217, 582) and action in ('ASSIST', 'VOICE_ASSIST'):
            changes[code] = 'SEARCH'
    # Linux KEY_TV / KEY_TV2 and their HID Consumer usages. Android checks
    # usage before scan. Keep input, power and navigation overrides intact.
    spare = {None, 'TV', 'GUIDE', 'DVR', 'INFO', 'TV_CONTENTS_MENU',
             'PROG_RED', 'PROG_GREEN', 'PROG_YELLOW', 'PROG_BLUE', 'STEM_2',
             *(f'F{n}' for n in range(1, 13))}
    for code, usage in ((377, 0x0c0089), (378, 0x0c0097)):
        if before.get(code) in spare:
            changes[code] = 'STEM_2'
            if before.get(('usage', usage)) in spare:
                changes[('usage', usage)] = 'STEM_2'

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
    if after != {**before, **changes}:
        raise ValueError(f'incomplete layout for {pair}')
    return result


def key_policy(data):
    # Retain the vendor key timing and conditions. Use the original bridge for advanced settings only.
    for field, old, target in [('packageName', 'com.android.settings', SETTINGS),
                               ('className', 'com.android.settings.fh.MainActivity', SETTINGS_ACTIVITY)]:
        token = f'<{field}>{old}</{field}>'.encode()
        if data.count(token) != 1:
            raise ValueError('unexpected settings entry: ' + field)
        data = data.replace(token, f'<{field}>{target}</{field}>'.encode())
    for old, new in [(b'com.dangbei.launcher.ui.main.MainActivity', HALO_ACTIVITY),
                     (b'com.dangbei.tvlauncher', HALOTV)]:
        if data.count(old) != 2:
            raise ValueError(f'unexpected FH key routes for {old}')
        data = data.replace(old, new.encode())
    return data


def start_home(data):
    old = b'<packageName>com.dangbei.tvlauncher</packageName>'
    start = b'<startType>startActivityForPackage</startType>'
    if data.count(old) != 3 or data.count(start) != 3:
        raise ValueError('unexpected FH startup policy')
    new = f'<packageName>{HALOTV}</packageName>\n        <className>{HALO_ACTIVITY}</className>'.encode()
    return data.replace(start, b'<startType>startActivity</startType>').replace(old, new)


def verify_routes(start, keys):
    homes = ET.fromstring(start).findall('homeType')
    functions = ET.fromstring(keys).findall(".//keyType[@name='singlekey']/keyFunction")

    def targets(entries, event):
        return [(entry.findtext('packageName'), entry.findtext('className')) for entry in entries
                if entry.findtext(event) == 'startActivity']

    home = (HALOTV, HALO_ACTIVITY)
    if len(homes) != 3 or targets(homes, 'startType') != [home] * 3:
        raise ValueError('incorrect FH startup target')
    for code, expected in [('3', [home, home]), ('176', [(SETTINGS, SETTINGS_ACTIVITY)])]:
        matches = [item for item in functions if item.findtext('keyValue') == code]
        if len(matches) != len(expected) or targets(matches, 'event') != expected:
            raise ValueError('incorrect FH key target: ' + code)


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
