"""Check public HLS playlists without storing programs. Never attach user tokens or custom headers."""
import concurrent.futures as futures
from pathlib import Path
import subprocess
import re
import time
import urllib.request
import urllib.parse
import shutil

def get(url, limit):
    if not url.startswith('https://'):
        raise ValueError()
    with urllib.request.urlopen(urllib.request.Request(url,headers={"Cache-Control":"no-cache"}),timeout=10) as response:
        if not response.url.startswith('https://'):
            raise ValueError()
        return response.read(limit)

def inspect(row):
    group, title, url = row.split('|')
    tag = title + '@' + url.split('/')[2].split('.')[0]
    try:
        for _ in range(2):
            body = get(url, 100000).decode('utf-8-sig')
            if '#EXTM3U' not in body or re.search('ENDLIST|CUE-OUT|SCTE35|#EXT-X-KEY',body):
                raise ValueError()
            files = [x.strip() for x in body.splitlines() if x.strip() and not x.startswith('#')]
            if '#EXTINF' in body:
                break
            url = urllib.parse.urljoin(url,files[0])
        segment = urllib.parse.urljoin(url,files[-2])
        sample = get(segment, 384000)
        if len(sample) < 4096 or sample[0] != 0x47:
            raise ValueError()
        result = subprocess.run(['ffprobe','-v','quiet','-protocol_whitelist','pipe','-f','mpegts',
                                 '-select_streams','v:0','-show_entries','stream=codec_name,width,height',
                                 '-of','csv=p=0','pipe:0'],input=sample,stdout=subprocess.PIPE,timeout=8)
        codec,w,h = result.stdout.decode().splitlines()[0].split(',')[:3]
        if int(h) < 720 or int(h) > 1080 or codec not in ('h264','hevc'):
            return 'other',tag+' '+codec+' '+h
        time.sleep(32)
        again = get(url,100000).decode()
        if again == body or files[-1] == [x for x in again.splitlines() if x and not x.startswith('#')][-1]:
            return 'static',tag
        return 'hd',tag+' '+h
    except Exception as e:
        return 'offline',tag+' '+str(getattr(e,'code',type(e).__name__))

if __name__ == '__main__':
    assert shutil.which('ffprobe')
    rows = Path('live/src/main/assets/channels.txt').read_text().splitlines()
    with futures.ThreadPoolExecutor(12) as pool:
        results = list(pool.map(inspect,rows))
    for key in ('hd','static','other','offline'):
        values = [v for k,v in results if k == key]
        for i in range(0,len(values),9):
            print('::notice::'+key+' '+', '.join(values[i:i+9]))
