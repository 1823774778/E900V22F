import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:video_player_example/common/index.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  test('E900 defaults, proxy failover, merged groups and user overrides', () async {
    SharedPreferences.setMockInitialValues({});
    await PrefsUtil.init();
    expect(IptvSettings.defaultIptvSourceApi, isEmpty);
    expect(IptvSettings.customIptvSource, IptvSettings.subscription);
    const list = '#EXTM3U\n#EXTINF:-1 group-title="General",Demo\nhttps://example.org/demo.m3u8\n';
    final attempts = <String>[];
    final result = await IptvUtil.downloadSubscription((url) async {
      attempts.add(url);
      if (attempts.length == 1) return '<html>error</html>';
      if (attempts.length == 2) throw Exception('timeout');
      return list;
    });
    expect(attempts, [
      'https://gh.bravetimes.cn/https://raw.githubusercontent.com/best-fan/iptv-sources/master/cn_all.m3u8',
      'https://gh-proxy.com/' + IptvSettings.playlist,
      IptvSettings.playlist,
    ]);
    final groups = await IptvUtil.buildMergedGroups('', result);
    expect(groups.single.list.single.url, 'https://example.org/demo.m3u8');
    await expectLater(IptvUtil.downloadSubscription((_) async => ''), throwsFormatException);
    IptvSettings.customIptvSource = 'https://example.org/my.m3u';
    expect(IptvSettings.customIptvSource, 'https://example.org/my.m3u');
    IptvSettings.customIptvSource = '';
    expect(IptvSettings.customIptvSource, isEmpty);
  });
}
