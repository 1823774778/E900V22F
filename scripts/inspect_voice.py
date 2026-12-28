"""Read-only inventory of 8188 remote control and audio integration. No firmware code is run."""
from pathlib import Path
import io, os, re, struct, subprocess, zipfile
from fh8188 import media
from fh8188.filesystem import Reader

import sys, shutil
stock='--stock' in sys.argv
if stock:
    import brotli
    with zipfile.ZipFile('board11.zip') as prev:
        with prev.open('E900V22F-Suite-OTA.zip') as src, open('board11.ota','wb') as out:shutil.copyfileobj(src,out)
    with zipfile.ZipFile('board11.ota') as ota:
        for part in ('system','vendor'):
            lines=ota.read(part+'.transfer.list').decode().strip().splitlines()
            assert len(lines)==5 and lines[-1]=='new 2,0,'+lines[1], lines[-1][:100]
            decoder=brotli.Decompressor()
            with ota.open(part+'.new.dat.br') as src,open(part+'.raw','wb') as dst:
                while b:=src.read(2**20):dst.write(decoder.process(b))
                assert dst.tell()==int(lines[1])*4096
else: media.extract(Path('base.img'), Path('.'))

def walk(reader, path, inode):
    if struct.unpack_from('<H', inode)[0] & 0xf000 == 0x4000:
        for name, ino in reader.entries(inode):
            yield from walk(reader, path + '/' + name, reader.inode(ino))
    elif (struct.unpack_from('<H', inode)[0] & 0xf000 == 0x8000 and struct.unpack_from('<I', inode, 32)[0] & 0x80000 and struct.unpack_from('<I',inode,4)[0]):
        yield path, inode

ndk=sorted(Path(os.environ['ANDROID_HOME']).glob('ndk/*/toolchains/llvm/prebuilt/linux-x86_64/bin'))[-1]
import hashlib
def readinfo(key,data):
    print('AUDIO',key,len(data),hashlib.sha256(data).hexdigest()[:14])
    lib=Path('archive.so');lib.write_bytes(data)
    syms=subprocess.check_output([ndk/'llvm-nm','-D','-C',lib],text=True).splitlines()
    for s in syms:
        if not ' U ' in s and not 'std::' in s and (key in ('libiflyblesvc_xiri_d.so','libxdriver_xiri_d.so') or re.search(r'(?i)audio.*(?:hidraw|remote|parse|ble|device)|getDeviceInfo|report.*(?:parse|voice)|bledevice|voicecontrol|rcu|nano.*mic|rcu',s)) and not re.search(r'(?i)unwind|encrypt|decrypt|cert|crypto|SSL|^.+ (?:__|vtable|typeinfo)',s): print('DRV',key,s[:120])
    for m in re.finditer(rb'[ -~]{5,140}',data):
        s=m.group(0)
        if not s.startswith((b'_Z',b'__')) and re.search(rb'(?i)cmcc|btmic|audio.*(?:rcu|remote|ble|mic)|dual|nordic|ble.*(?:audio|voice|report)|hidraw|send.*(?:cmd|report)|adpcm|MSBC|vid\b|pid\b|report.*(?:id|len)|\bvendor\b|remote.*(?:name|voice|id)|\.ini$|\.conf$|\.xml$|voice.*remote|voice.*data|keycode|HID.*(?:get|set)|manufacturer|\b(?:ctrl|rcu)\b|^/dev/|nanosic|rc_open|audio_cmd|output report|hidmanager|setFeature|^persist.*(?:voice|ble|mic|hid)|pcm.*remote',s): print('BT',key,hex(m.start()),s)
    def active(fn):
        return re.search(r'(?:getDeviceInfo|setRemoteControlMicEnabled|isKwRemote|enableVoice|openInputStream|setRemoteControlDeviceStatus|AudioHidrawStreamIn4read|(?:HidrawThread|RemoteDevice)10threadLoop|HidrawThread11enableAudio|RemoteDeviceC1E)',fn)
    cmd=[ndk/'llvm-objdump','-d','--no-show-raw-insn',lib]
    if key not in ['audio.primary.amlogic.so']:cmd+=['--triple=thumbv7-linux-android']
    lines=subprocess.check_output(cmd,text=True).splitlines()
    for i,s in enumerate(lines):
        if re.search(r'^[0-9a-f]+ <.*>:',s) and '@plt' not in s and active(s):
            name=s.split('<',1)[1].split('>',1)[0];print('INFO',key,name)
            for x in lines[i+1:i+950]:
                if not x.strip() or '>:' in x: break
                print('DATA',key,name,x.split('@ imm')[0].strip())
        if key in ('libiflyblesvc_xiri_d.so','libxdriver_xiri_d.so') and re.search(r'(0x4803|0x416\b|0x506\b|0x2766|0x5d\b|0xc9\b|0x602|0x300|0x1915|0x2710|0x1820|0x7545)',s):print('HW',key,s.strip())
    if key=='libnano.so':
        pos=0x112f6+struct.unpack_from('<i',data,0x11970)[0]
        def address(addr):
            for i in range(struct.unpack_from('<H',data,44)[0]):
                t,off,start,_,size=struct.unpack_from('<IIIII',data,52+32*i)
                if t==1 and start<=addr<start+size:return off+addr-start
        for n in range(2):
            p=address(pos+n*16);d=struct.unpack_from('<4I',data,p);desc=address(d[-1]);print('HW','HID type',d,'descriptor prefix',data[desc:desc+12].hex() if desc else '')
    for vid,pid in [(0x5d,1),(0xc9,0x2766),(0x416,0x300),(0x416,0x602),(0x1915,1),(0x7045,0x1820),(0x1d5a,0xc081),(0x0508,0x0110)]:
        for fmt in ('<HH','<II'):
            pos=data.find(struct.pack(fmt,vid,pid))
            if pos>=0: print('HW',key,hex(vid),hex(pid),fmt,hex(pos))
for part in ('vendor','system'):
    print('BOARD','skyworth' if stock else 'fh',part)
    with Reader(Path(part+'.raw')) as reader:
        for path, node in walk(reader, '', reader.inode(2)):
            p=path.split('/')[-1]
            if p in ('libamlaudiorc.so','audio.primary.amlogic.so','libnano.so','libiflyblesvc_xiri_d.so','libxdriver_xiri_d.so'):readinfo(p,reader.content(node))
            if p.endswith(('.vdex','.apk','.so','.rc','.ini','.cfg')) or path.startswith('/bin/'):
                b=reader.content(node); entries=[(p,b)]
                if p.endswith('.apk') and zipfile.is_zipfile(io.BytesIO(b)):
                    with zipfile.ZipFile(io.BytesIO(b)) as z:entries=[(n,z.read(n)) for n in z.namelist() if n.endswith(('.so','.dex')) and z.getinfo(n).file_size<=30000000]
                for n,d in entries:
                    filt=rb'CMCC_V[oO]|cmcc.voice|SbcHandler|AdpcmHandler|bledemos|BLE_VOICE|BT_VOICE_0|TELECOM_VOICE|VOICE_DATA|[Rr]emote[Cc]ontrol[Mm]ic|[Vv]oice[Rr]emote|[Vv]oice[Mm]ic|[Rr]emote[Bb]le|I[Bb]leRemote|[Rr]ecord[Bb]le|6287-0000-1000|0000[Ff][Ff]f[0-9a-f]-0000-1000|setRemoteControl|[Bb]luetooth[Rr]ecord|[Bb]le[Rr]ecord|BT_REPORT|[Rr]emote[Vv]oice|[Hh]id[Cc]ontrol|[Xx]iri[Ss]ervice_All|[Hh]id[Rr]eport|\.voice\.remote|[Bb]le[Mm]ic'
                    if re.search(filt,d):
                        hits=[v for v in re.findall(rb'[ -~]{4,150}',d) if re.search(filt,v)]
                        if hits: print('API',path,n,hits[:28])
