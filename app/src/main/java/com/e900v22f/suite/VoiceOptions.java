package com.e900v22f.suite;

import android.content.Context;
import android.content.SharedPreferences;
import android.widget.EditText;
import android.widget.LinearLayout;

final class VoiceOptions {
    private final SharedPreferences prefs;
    VoiceOptions(Context c) { prefs = c.getSharedPreferences("voice-options", Context.MODE_PRIVATE); }
    boolean online() { return prefs.getBoolean("online", true); }
    boolean proxy() { return prefs.getBoolean("proxy", true); }
    boolean speak() { return prefs.getBoolean("speak", true); }
    String city() { return prefs.getString("city", "钦州"); }

    private void toggle(SettingsActivity host, String name, boolean state) {
        prefs.edit().putBoolean(name, !state).apply();
        host.refresh();
    }

    void show(SettingsActivity host) {
        host.toggle("联网问答", online() ? "天气、新闻、知识卡片和模型下载" : "仍可使用离线问答、控制和听写", online(),
                () -> toggle(host,"online",online()));
        host.row("天气城市", city() + "  ·  也可以直接说出城市名", () -> cityDialog(host));
        host.toggle("语音播报", speak() ? "在本机合成普通话" : "仅显示文字", speak(),
                () -> toggle(host,"speak",speak()));
        host.toggle("GitHub 加速", proxy() ? "gh-proxy.com  ·  慢时自动直连" : "直连 GitHub 和数据源", proxy(),
                () -> toggle(host,"proxy",proxy()));
        host.row("内容来源与隐私", "录音和听写留在本机", () -> host.info("内容来源与隐私",
                "仅在查询时联网。钦州预报和中新网标题来自 GitHub 签名快照，加速代理仅用于公共快照和可选模型下载。知识卡片在本机匹配，模型在盒子上回答。"
                + "其他城市或快照失效时直连 Open-Meteo、央视网。未内置的城市会发送城市名查询坐标。\n\n"
                + "天气数据 © Open-Meteo，地名数据 © GeoNames，CC BY 4.0。时间均为北京时间。"));
        VoiceModelDownload.show(host,this);
    }

    private void cityDialog(SettingsActivity host) {
        LinearLayout box = host.ui.box(true);
        SettingsUi.Modal dialog = host.ui.dialog("天气城市", box);
        EditText input = new EditText(host);
        input.setSingleLine(true);
        input.setText(city());
        input.setSelectAllOnFocus(true);
        input.setHint("例如 钦州、南宁、北京");
        box.addView(input,-1,host.px(60));
        LinearLayout actions = host.ui.box(false);
        actions.addView(host.ui.action("取消",dialog::dismiss),new LinearLayout.LayoutParams(0,host.px(46),1));
        actions.addView(host.ui.action("保存",() -> {
            String name = input.getText().toString().trim().replaceFirst("(?<=..)市$", "");
            if (!name.matches("[一-龥]{2,8}")) { input.setError("请输入两至八个汉字的城市名"); input.requestFocus(); return; }
            prefs.edit().putString("city",name).apply();
            dialog.dismiss();
            host.refresh();
        }),new LinearLayout.LayoutParams(0,host.px(46),1));
        box.addView(actions,-1,-2);
        host.ui.open(dialog);
        input.requestFocus();
    }
}
