"""Read-only inventory of 8188 remote control and audio integration. No firmware code is run."""
from pathlib import Path
import io, os, re, struct, subprocess, zipfile
from fh8188 import media
from fh8188.filesystem import Reader

media.extract(Path('base.img'), Path('.'))

def walk(reader, path, inode):
    if struct.unpack_from('<H', inode)[0] & 0xf000 == 0x4000:
        for name, ino in reader.entries(inode):
            yield from walk(reader, path + '/' + name, reader.inode(ino))
    elif (struct.unpack_from('<H', inode)[0] & 0xf000 == 0x8000 and struct.unpack_from('<I', inode, 32)[0] & 0x80000 and struct.unpack_from('<I',inode,4)[0]):
        yield path, inode

ndk=sorted(Path(os.environ['ANDROID_HOME']).glob('ndk/*/toolchains/llvm/prebuilt/linux-x86_64/bin'))[-1]
def exports(lib, path, data):
    lib.write_bytes(data)
    cmd=[ndk/'llvm-objdump','-d','--no-show-raw-insn',lib]
    if path in ['libnano.so','libiflyblesvc_xiri_d.so','libhbg.so','libhbgdecode.so','libxdriver_xiri_d.so']:cmd+=['--triple=thumbv7-linux-android']
    lines=subprocess.check_output(cmd,text=True).splitlines()
    filtered=set()
    for i,s in enumerate(lines):
        if re.search(r'\bblx?\s.+<(?:is_hbg_hidraw|remoteDeviceOnline|nano_is_connected|rc_open_input_stream|nano_input_open|initAudio)@plt>',s):
            filtered.update(range(max(i-120,0),min(i+120,len(lines))))
        if re.search(r'^[0-9a-f]+ <(?:.*getBestDevice|.*remoteOnline|.*scanHidrawDevice|.*handleHidrawEvent|Nano_HidrawOpen|Nano_HidrawPrepare|nano_is_connected|is_hbg_hidraw|is_hidraw_valid|check_smartctrl_hidraw_node)[^@]*>:',s):
            name=s.split('<',1)[1].split('>',1)[0]; print('INFO',path,name)
            for x in lines[i+1:i+450]:
                if not x.strip() or '>:' in x: break
                print('DATA',path,name,x.split('@ imm')[0].strip())
        if path in ['libiflyblesvc_xiri_d.so','libnano.so','libamlaudiorc.so','audio.primary.amlogic.so'] and re.search(r'\b(?:cmp|movw|movs|subs?|cmp\.w)\b.*#(?:0x(?:416|300|602|5d|c9|2766|508|110|272|2710|7545|1820|7045|1915|1d5a)|1046|1538|768|93|201|10086|1288|272|6421|7514)\b',s):
            print('FLAGS',path,s.strip())
    for i in sorted(filtered):print('DATA',path,'open',lines[i].split('@ imm')[0].strip())
    for s in re.findall(rb'[ -~]{4,130}',data):
        if re.search(rb'(?i)cmcc|china mobile|\bvoice\b|mic on|rcu\b|hidraw.*(?:vid|pid|name|id)|(?:vendor|product)[:= ]|support.*(?:ble|remote|vendor)|what card|ATV remote|remote_control|remote controller|remote controller|voice_remote|remotecontroller|voice ctrl|ble_init|^rc_|^ble_|vid\b|pid\b|^/.*\.(ini|cfg|xml|conf|txt)$|^((?:vendor|persist|ro|sys)\..*(?:voice|mic|ble|rcu|rc\.|remote|hid))',s) and not s.startswith(b'_Z'):print('BT',path,s)

for part in ('vendor', 'system'):
    print('BOARD', part)
    with Reader(Path(part+'.raw')) as reader:
        for path, node in walk(reader, '', reader.inode(2)):
            p=path.split('/')[-1]
            if p in ('audio.primary.amlogic.so','libamlaudiorc.so','libhbg.so','libhbgdecode.so','libnano.so','libiflyblesvc_xiri_d.so','libxdriver_xiri_d.so'):
                exports(Path('audio.so'),p,reader.content(node))
            if p in ('fhkeyfunction.xml','audio_policy_configuration.xml'):
                if p.startswith('fhkey'):
                    for data in reader.content(node).split(b'</keyFunction>'):
                        if re.search(rb'(?i)(?:<keyValue>14[2]|voice|xiri|speech|<keyValue>267)',data):print('POLICY',path,b' '.join(data.split())[-750:])
                else:
                    raw=reader.content(node)
                    for match in re.finditer(rb'<mixPort name="primary input".*?</mixPort>|<route type="mix" sink="primary input".*?/>|<devicePort tagName="Built-In Mic".*?</devicePort>',raw,re.S):print('POLICY',path,b' '.join(match.group(0).split()))
            if p.endswith(('.conf','.xml','.rc','.ini','.prop','.cfg','.txt')):
                for s in reader.content(node).splitlines():
                    if re.search(rb'(?i)(?:\b0416|0x0416|00c9|CMCC_Voice|005d|\b1d5a\b|0x7545|xiri|kehwin|smartctrl|/dev/vaudio)',s) and len(s)<250:print('CONF',path,s)
            if p in ('Vendor_0416_Product_0602.kl','Vendor_0416_Product_0300.kl','Vendor_00c9_Product_2766.kl','Vendor_005d_Product_0001.kl'):
                print('KEY',path,[s for s in reader.content(node).splitlines() if re.search(rb'#|63\s|\bSEARCH|\bASSIST|VOICE|STEM',s) and not s.startswith(b'#')][:15])
