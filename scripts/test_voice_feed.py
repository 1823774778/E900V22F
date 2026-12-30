import datetime as dt
import json
import unittest

import voice_feed as feed


class VoiceFeedTest(unittest.TestCase):
    def test_public_only(self):
        now = 1798592400
        stamp = dt.datetime.fromtimestamp(now, dt.timezone.utc).strftime('%a, %d %b %Y %H:%M:%S %z')
        item = f'<item><title>今日要闻</title><pubDate>{stamp}</pubDate><description>private</description></item>'
        rss = f'<rss><channel>{item}{item}</channel></rss>'.encode()
        self.assertEqual(feed.headlines(rss, now), [{'title': '今日要闻', 'at': now}])
        with self.assertRaises(ValueError):
            feed.headlines(rss, now+86401)
        with self.assertRaises(ValueError):
            feed.headlines(b'<!DOCTYPE rss>'+rss, now)

    def test_midnight(self):
        t = dt.datetime(2026, 12, 31, 23, 45, tzinfo=feed.CST)
        raw = json.dumps(dict(current=dict(time='2026-12-31T23:45', temperature_2m=10, weather_code=3),
                              daily=dict(time=['2026-12-31', '2027-01-01', '2027-01-02'], temperature_2m_min=[8]*3,
                                         temperature_2m_max=[20]*3, weather_code=[3]*3)))
        self.assertEqual(feed.forecast(raw, t.timestamp())['current']['temperature_2m'], 10)
        with self.assertRaises(ValueError):
            feed.forecast(raw, t.timestamp()+1000)
