"""Read-only inventory of 8188 remote control and audio integration. No firmware code is run."""
from pathlib import Path
import io, re, struct, zipfile
from fh8188 import media
from fh8188.filesystem import Reader

media.extract(Path('base.img'), Path('.'))

def walk(reader, path, inode):
    if struct.unpack_from('<H', inode)[0] & 0xf000 == 0x4000:
        for name, ino in reader.entries(inode):
            yield from walk(reader, path + '/' + name, reader.inode(ino))
    elif (struct.unpack_from('<H', inode)[0] & 0xf000 == 0x8000 and struct.unpack_from('<I', inode, 32)[0] & 0x80000 and struct.unpack_from('<I',inode,4)[0]):
        yield path, inode

for part in ('vendor', 'system'):
    print('BOARD', part)
    with Reader(Path(part+'.raw')) as reader:
        for path, node in walk(reader, '', reader.inode(2)):
            if re.search('voice|hbg|remote|hidraw|sco|/audio[._]|bluetooth.default|btaudio|micphone|bleaudio|ifly|xiri|adpcm|bt_rc|btmic',path,re.I): print('FILE',path)
            if path.endswith('.kl'):
                lines=reader.content(node).splitlines()
                specs=[x.strip() for x in lines if re.match(rb'\s*key\s+(63|194|217|582|usage\s+0x0*[cC]0221)\s',x) or re.search(rb'\sF12\b',x)]
                if specs:print('KEY',path,specs[:8])
            elif path.endswith('.idc'):
                lines=reader.content(node).splitlines()
                specs=[x for x in lines if re.search(b'audio|keyboard.layout',x)]
                print('IDC',path,specs)
            elif path in ('/etc/remote.txt','/etc/audio_policy.conf','/etc/audio_policy_configuration.xml'):
                for s in reader.content(node).decode('utf8','replace').splitlines():
                    if path.endswith('remote.txt') or re.search(r'input|in_|role="source"|mixPort|AUDIO_DEVICE_IN|hid|remote',s,re.I):print('POLICY',s.strip()[:300])
            elif path.endswith(('.rc','.prop','.conf','.xml','.txt','.cfg','.ini')) and not re.search(r'permission|/security/|/fonts|/vintf',path):
                for s in reader.content(node).splitlines():
                    if re.search(rb'(?i)voice.remote|CMCC_Voice|btvoice|bt_voice|ble.voice|remote.mic|audio.mic|hidraw|AudioRemote|remote.audio|rc_audio|hbg|voicekey|sco.in|voiceinput|rcu.mic|hid.audio|voice.supp|audio.remote|btmic|bluetooth.voice|audio.ble|voice.ble|audio.hid|record.device',s) and len(s)<320:print('CONF',path,s)
            elif path.endswith(('.apk','.jar')):
                try:
                    with zipfile.ZipFile(io.BytesIO(reader.content(node))) as z:
                        for n in z.namelist():
                            if not n.endswith(('.so','.dex')): continue
                            b=z.read(n)
                            hits=set(s.decode('ascii','replace') for s in re.findall(rb'[ -~]{5,140}',b) if re.search(rb'(?i)CMCC_Voice|voice.remote|btvoice|bt_voice|ble.voice|remote.mic|hidraw|AudioRemote|remote.audio|rc_audio|hbg_|rcu_audio|rcu.mic|hid.audio|audio.remote|btmic|bluetooth.voice|audio.ble|voice.ble|audio.hid|/remote.txt|AUDIOKEY_VALUE|voice_rc|dynam[i]c_ble|hidrc|btaudio|rc_mic|bt_mic|voice_hid|aml.voice|BluetoothRecord|VoiceRemote|BleRecord|RemoteRecord|RecordRemote|RemoteMic|RCURecord|RcuVoice|VoiceRcu',s))
                            if hits:print('API',path,n,sorted(hits)[:35])
                            if 'xiri' in path.lower() and n.endswith('.so'): print('DRV',path,n)
                except zipfile.BadZipFile:pass
            elif re.search(r'(/lib/.*\.so|/bin/[^/]+|\.ko)$',path):
                data=reader.content(node)
                vals=[s for s in re.findall(rb'[ -~]{5,180}',data) if re.search(rb'(?i)CMCC_Voice|voice.remote|btvoice|bt_voice|ble.voice|remote.mic|audio.mic|hidraw|AudioRemote|remote.audio|rc_audio|hbg_|rcu_audio|rcu.mic|hid.audio|audio.remote|btmic|bluetooth.voice|audio.ble|voice.ble|audio.hid|/remote.txt|AUDIOKEY_VALUE|voice_rc|dynam[i]c_ble|hidrc|btaudio|rc_mic|bt_mic|voice_hid|aml.voice',s)]
                if vals: print('HAL',path,vals[:75])
                if 'audio.primary' in path or 'hbg' in path.lower():
                    for s in re.findall(rb'[ -~]{5,180}',data):
                        if re.search(rb'(?i)record|remote|bluetooth|ble_|mic_|hid|rcu|sco|pcm.*in|capture|input_source|audio_source|voice',s):print('HW',path,s)
