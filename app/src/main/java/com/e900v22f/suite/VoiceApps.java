package com.e900v22f.suite;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Find usable launchers by activity and application name, preferring the TV entry. */
final class VoiceApps {
    private VoiceApps() {}
    static final class Match {
        final ComponentName component;
        final String label;
        final int score;
        final Intent intent;
        Match(ActivityInfo info, Intent query, String label, int score) {
            component = new ComponentName(info.packageName, info.name);
            this.label = label;
            this.score = score;
            intent = new Intent(query).setComponent(component).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        }
    }

    static List<Match> find(Context c, String name, String alternate) {
        VoiceCommand candidate = VoiceCommand.parse(alternate);
        String other = candidate.action == VoiceCommand.Action.OPEN ? candidate.argument : "";
        PackageManager pm = c.getPackageManager();
        Map<ComponentName, Match> matches = new LinkedHashMap<>();
        for (String category : new String[]{Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER}) {
            Intent query = new Intent(Intent.ACTION_MAIN).addCategory(category);
            List<ResolveInfo> entries;
            try { entries = pm.queryIntentActivities(query, 0); }
            catch (RuntimeException unavailable) { continue; }
            for (ResolveInfo entry : entries) {
                ActivityInfo a = entry.activityInfo;
                try {
                    if (!SystemRoutes.allowed(c, a) || c.getPackageName().equals(a.packageName)
                            || a.name.endsWith(".EmptyStubActivity")) continue;
                    String label = entry.loadLabel(pm).toString();
                    String app = a.applicationInfo.loadLabel(pm).toString();
                    int score = Math.max(VoiceAppMatch.score(name, label), VoiceAppMatch.score(name, app));
                    if (!other.isEmpty()) score = Math.max(score, Math.min(VoiceAppMatch.ALIAS,
                            Math.max(VoiceAppMatch.score(other, label), VoiceAppMatch.score(other, app))));
                    if (score == VoiceAppMatch.NONE) continue;
                    Match match = new Match(a, query, label, score);
                    matches.putIfAbsent(match.component, match);
                } catch (RuntimeException removed) { /* Ignore a stale or unavailable label. */ }
            }
        }
        List<Match> sorted = new ArrayList<>(matches.values());
        sorted.sort((a, b) -> Integer.compare(b.score, a.score));
        return sorted;
    }
}
