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
def probe(path,data):
    key=Path(path).name
    if key in ('libOpenVoiceReader.so','libOpenVoiceWriter.so','libble_decoder.so','libremote-processor.so','libremotecontrol_jni.so','libremotecontrolserver.so','libbluetooth.so','libbluetooth_jni.so','libiflyblesvc_xiri_d.so','libxdriver_xiri_d.so','audio.primary.amlogic.so','libnano.so','libamlaudiorc.so'):
        print('AUDIO',path,len(data),hashlib.sha256(data).hexdigest()[:14])
        lib=Path('archive.so');lib.write_bytes(data)
        syms=subprocess.check_output([ndk/'llvm-nm','-D','-C',lib],text=True).splitlines()
        for s in syms:
            if not ' U ' in s and not 'std::' in s and (key in ('libOpenVoiceReader.so','libOpenVoiceWriter.so','libble_decoder.so','libremote-processor.so') or re.search(r'(?i)voice|ble[A-Z_].*mic|[Rr]emote.*(?:mic|hid|audio|start)|record|audio.*(?:ble|remote)|xiri_.*(?:get|start|read|init|run)',s)):
                if not re.search(r'(?i)encrypt|decrypt|cert|crypto|SSL',s):print('DRV',key,s[:140])
        for s in re.findall(rb'[ -~]{4,120}',data):
            if not s.startswith(b'_Z') and re.search(rb'(?i)ble.*(?:voice|mic|audio)|voice|remote[_ ]|audio.*(?:rec|start|ble|stop)|/dev/|mic_|sbc_|adpcm|opus|\.fifo|^/.*\.pcm$|^/.*\.conf$|^/.*\.ini$|^/.*\.cfg$|^lib.*(?:voice|ble|rcu|remote|nano).*so$|[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}',s):print('BT',key,s[:120])
    r=rb'(?i)cmcc.voice|openvoice(?:reader|writer)|ble_decoder|remote-processor|(?:bt|ble|remote|hid)_?(?:audio|voice)(?:[_ .]|$)|(?:audio|voice)_?(?:ble|remote)(?:[_ .]|$)|(?:bt|rcu|remote)mic'
    if re.search(r,data):
        hits=[v for v in re.findall(rb'[ -~]{4,150}',data) if re.search(r,v)]
        if hits:print('API',path,hits[:30])
    if 'Bluetooth.vdex' in key or 'BluetoothRemote' in path or 'MtkAutoPair' in path or 'ble_decoder' in key or ('framework' in path and ('services.vdex' in path or 'boot-framework.vdex' in path)):
        for s in re.findall(rb'[ -~]{4,125}',data):
            if re.search(rb'(?i)VOICE[^_a-z]|[a-z]voice|\.voice|mic_\b|Hidraw|hid_report|hidreport|audiorecord|voice_|btmic|_mic|cmcc_|[Bb]le[Rr]emote|remote_?control|RemoteAudio|RCU.*(?:audio|voice)|audio.*hid|audio.*remote|^.{0,2}[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}',s) and not re.search(rb'(?i)activevoice|VoiceInteract|voice_session|VoiceSettings|IsVoice|voice_capable|VoiceMail|[Cc]all|voice_[rl]|Voice_recog|voice_ime|phone|voiceactivity|voiceassist|voice_request|VOICERECOG|VOICE_REQUEST|voicerequest|AUDIORECORD',s):print('INPUT',key,s)

for part in ('vendor', 'system'):
    print('BOARD', 'skyworth' if stock else 'fh',part)
    with Reader(Path(part+'.raw')) as reader:
        for path, node in walk(reader, '', reader.inode(2)):
            p=path.split('/')[-1]
            if p.endswith(('.so','.ko','.odex','.vdex')) or '/bin/' in path:probe(path,reader.content(node))
            if p.endswith('.apk'):
                b=reader.content(node)
                if zipfile.is_zipfile(io.BytesIO(b)):
                    with zipfile.ZipFile(io.BytesIO(b)) as z:
                        for n in z.namelist():
                            if n.endswith(('.so','.dex')) and z.getinfo(n).file_size<=30000000:probe(path+'/'+n,z.read(n))
