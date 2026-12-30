"""Publish only a compact, timestamped set of public facts. No device requests or identifiers."""
import argparse
import base64
import datetime as dt
from email.utils import parsedate_to_datetime
import json
from pathlib import Path
import re
import subprocess
import time
import urllib.request
import xml.etree.ElementTree as ET

SOURCE = 'https://www.chinanews.com.cn/rss/scroll-news.xml'
FORECAST = ('https://api.open-meteo.com/v1/forecast?latitude=21.96&longitude=108.65'
            '&current=temperature_2m,weather_code&daily=temperature_2m_min,temperature_2m_max,weather_code,sunrise,sunset'
            '&timezone=Asia%2FShanghai&forecast_days=3')
DOMAIN = b'E900-VOICE-1\n'
CST = dt.timezone(dt.timedelta(hours=8))


def fetch(url):
    req = urllib.request.Request(url, headers={'User-Agent': 'E900V22F-Voice/1.0'})
    with urllib.request.urlopen(req, timeout=12) as r:
        data = r.read(262145)
        if r.geturl() != url or len(data) > 262144:
            raise ValueError('Unexpected source')
        return data


def headlines(raw, now):
    if b'<!DOCTYPE' in raw or b'<!ENTITY' in raw:
        raise ValueError('Unexpected XML')
    rows = {}
    for item in ET.fromstring(raw).findall('./channel/item'):
        title = ' '.join(item.findtext('title', '').split())
        try:
            at = int(parsedate_to_datetime(item.findtext('pubDate', '')).timestamp())
        except (ValueError, TypeError, OverflowError):
            continue
        if 4 <= len(title) <= 60 and not re.search(r'[<>\x00-\x1f]|https?://', title) and -300 <= now-at <= 86400:
            rows[title] = max(at, rows.get(title, 0))
    if not rows:
        raise ValueError('No recent headlines')
    return [dict(title=title, at=rows[title]) for title in sorted(rows, key=rows.get, reverse=True)[:3]]


def forecast(raw, now):
    data = json.loads(raw)
    current, daily = data['current'], data['daily']
    local = dt.datetime.fromtimestamp(now, CST)
    if abs((dt.datetime.fromisoformat(current['time']).replace(tzinfo=CST) - local).total_seconds()) > 5400:
        raise ValueError('Stale forecast')
    if daily['time'] != [str(local.date()+dt.timedelta(days=i)) for i in range(3)]:
        raise ValueError('Wrong dates')
    return dict(current={k: current[k] for k in ('time', 'temperature_2m', 'weather_code')},
                daily={k: daily[k] for k in ('time', 'temperature_2m_min', 'temperature_2m_max', 'weather_code', 'sunrise', 'sunset') if k in daily})


def collect():
    now = int(time.time())
    content = {'generated': now}
    for name, url, parse in [('news', SOURCE, headlines), ('钦州', FORECAST, forecast)]:
        try:
            content[name] = parse(fetch(url), now)
            print('Fresh data:', name)
        except Exception as error:
            print('::warning::Source unavailable: ' + name + ' ' + type(error).__name__)
    if 'news' not in content:
        try:
            content['news'] = headlines(fetch('https://www.chinanews.com.cn/rss/importnews.xml'), now)
        except Exception:
            print('::warning::No China News Service headlines')
    if len(content) == 1:
        raise ValueError('No fresh data to publish')
    path = Path(__file__).resolve().parents[1] / 'app/src/main/assets/voice/cards.json'
    content['cards'] = json.loads(path.read_text(encoding='utf8'))
    return content


def sign(content, key):
    payload = DOMAIN + json.dumps(content, ensure_ascii=False, allow_nan=False, separators=(',', ':')).encode()
    signature = subprocess.check_output(['openssl', 'dgst', '-sha256', '-keyform', 'DER', '-sign', key], input=payload)
    if len(signature) != 384:
        raise ValueError('Unexpected signer')
    return json.dumps(dict(data=base64.b64encode(payload).decode(), signature=base64.b64encode(signature).decode()))


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--key', type=Path)
    parser.add_argument('--input', type=Path)
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    result = sign(json.loads(args.input.read_text()), args.key) if args.key else json.dumps(collect())
    args.output.write_text(result, encoding='utf8')
