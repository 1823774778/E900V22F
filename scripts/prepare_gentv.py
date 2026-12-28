#!/usr/bin/env python3
"""Stage board integration in a build directory without editing the pinned GenTV submodule."""
import argparse
from pathlib import Path
import shutil

from fh8188.panel import require

ROOT = Path(__file__).resolve().parents[1]


def prepare(launcher, destination):
    src = launcher / 'app/src/main/java'
    require(src.is_dir() and not destination.exists(), 'expected GenTV source and a fresh staging directory')
    require(not destination.resolve().is_relative_to(src.resolve()), 'staging must be outside source')
    shutil.copytree(src, destination)
    package = destination / 'com/gentv/tv'
    shutil.copyfile(ROOT/'scripts/gentv/SuiteFirmware.java', package/'SuiteFirmware.java')

    def edit(name, before, after, count=1):
        path = package / (name+'.java')
        source = path.read_text(encoding='utf8')
        require(source.count(before) == count, 'GenTV changed, review the 8188 integration: '+name)
        path.write_text(source.replace(before, after), encoding='utf8', newline='\n')

    edit('SystemSettings', '!isUsableSettingsActivity(info.name) || !info.enabled',
         '!isUsableSettingsActivity(info.name) || !SuiteFirmware.enabled(context, info)')
    # Use the same installed system app for the launcher shortcut and the icon.
    # Keep existing vendor resolution when the Suite isn't installed or enabled.
    edit('SystemSettings', '        if (DeviceNativeRoutes.openSettings(context, action, tracked)',
         '''        if (Settings.ACTION_SETTINGS.equals(action)
                && trySystemActivity(context, SuiteFirmware.settings(), tracked)) return;
        if (DeviceNativeRoutes.openSettings(context, action, tracked)''')
    edit('QuickSettingsActivity', '''        glyph.setImageResource(iconRes);
        CompatApi.imageTint(glyph, ColorStateList.valueOf(INK_LIGHT));
        card.addView(glyph, new LinearLayout.LayoutParams(dp(18), dp(18)));''',
         '''        boolean branded = labelRes == R.string.tv_settings && SuiteFirmware.settingsIcon(glyph);
        if (!branded) {
            glyph.setImageResource(iconRes);
            CompatApi.imageTint(glyph, ColorStateList.valueOf(INK_LIGHT));
        }
        int glyphSize = dp(branded ? 22 : 18);
        card.addView(glyph, new LinearLayout.LayoutParams(glyphSize, glyphSize));''')
    edit('QuickSettingsActivity', '''            CompatApi.imageTint(glyph, ColorStateList.valueOf(focused ? INK_DARK : INK_LIGHT));
            title.setTextColor(focused ? INK_DARK : INK_LIGHT);
            animateScale(view, focused ? 1.028f : 1f);''',
         '''            if (!branded) CompatApi.imageTint(glyph, ColorStateList.valueOf(focused ? INK_DARK : INK_LIGHT));
            title.setTextColor(focused ? INK_DARK : INK_LIGHT);
            animateScale(view, focused ? 1.028f : 1f);''')
    # There is no reliable in-place recovery install on this board. Remove the
    # launcher entry points even if an older Suite is still installed in /data.
    # Do not change cloud content or the independent extension store.
    edit('MainActivity', '''        refreshUpdateDot();
        if (!childLocked) TvCloud.checkOnHome(this, this::refreshUpdateDot);
''', '')
    edit('MainActivity', '''    /** The settings button's red dot while a newer GenTV is known; every update level shows it. */
    private void refreshUpdateDot() {
        if (isFinishing() || isDestroyed()) return;
        UpdateDot.overlay(findViewById(R.id.btnSettings), TvCloud.updateAvailable(this));
    }

''', '')
    edit('QuickSettingsActivity', '''    /** The red dot on Software update while a newer GenTV is known (TvCloud.updateAvailable). */
    private View updateDot;
''', '')
    edit('QuickSettingsActivity', '        if (updateDot != null) updateDot.setVisibility(TvCloud.updateAvailable(this) ? View.VISIBLE : View.GONE);\n', '')
    edit('QuickSettingsActivity', '''        LinearLayout update = utilityItem(r4, R.drawable.ic_qs_update, R.string.cloud_settings,
                () -> launch(new Intent(this, CloudSettingsActivity.class)));
        updateDot = UpdateDot.view(update, getResources().getDisplayMetrics().density);
        updateDot.setVisibility(TvCloud.updateAvailable(this) ? View.VISIBLE : View.GONE);
''', '')
    edit('QuickSettingsActivity', 'AboutSheet.create(this, () -> launch(new Intent(this, CloudSettingsActivity.class)))',
         'AboutSheet.create(this)')
    edit('AboutSheet', 'create(Activity activity, Runnable checkUpdates)', 'create(Activity activity)')
    edit('AboutSheet', 'build(checkUpdates)', 'build()')
    edit('AboutSheet', 'build(Runnable checkUpdates)', 'build()')
    edit('AboutSheet', '''        Button update = action(R.string.about_check_updates, () -> {
            dialog.dismiss();
            checkUpdates.run();
        }, motion);
        actions.addView(update, new LinearLayout.LayoutParams(px(148), ViewGroup.LayoutParams.MATCH_PARENT));
''', '')
    edit('AboutSheet', '        doneParams.setMarginStart(px(12));\n', '')
    edit('AboutSheet', '''        update.setNextFocusRightId(done.getId());
        done.setNextFocusLeftId(update.getId());
''', '')
    for name in ('QuickSettingsActivity', 'AboutSheet', 'MainActivity'):
        source = (package / (name+'.java')).read_text(encoding='utf8')
        require(not any(ref in source for ref in ('SYSTEM_UPDATE_SETTINGS', 'CloudSettingsActivity',
                'TvCloud.checkOnHome', 'TvCloud.updateAvailable', 'R.string.about_check_updates')),
                'unexpected update route in ' + name)
    # Android resolves HOME to FHStartHome, which in turn calls our dispatcher.
    # Report the real choice and avoid seizing HOME from another chosen launcher.
    edit('HomeSettingsActivity', 'ResolveInfo resolved = context.getPackageManager().resolveActivity(homeIntent(),',
         '''ComponentName selected = SuiteFirmware.selectedHome(context);
            if (selected != null) return context.getPackageName().equals(selected.getPackageName());
            ResolveInfo resolved = context.getPackageManager().resolveActivity(homeIntent(),''')
    edit('DesktopGuard', 'static boolean enabled(Context context) { return unlocked(context) && prefs(context).getBoolean("enabled", true); }',
         '''static boolean enabled(Context context) {
        if (!unlocked(context) || !prefs(context).getBoolean("enabled", true)) return false;
        ComponentName selected = SuiteFirmware.selectedHome(context);
        return selected == null || context.getPackageName().equals(selected.getPackageName());
    }''')
    # Privileged apps on Android 9 may use the permission fallback for MODE_DEFAULT.
    # Explicitly denied operations remain denied. Missing special-access pages must
    # never take the viewer back to an unrelated top-level settings screen.
    edit('DesktopGuardUsageProbe', '''return ops != null && ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(), context.getPackageName()) == AppOpsManager.MODE_ALLOWED;''',
         '''if (ops == null) return false;
            int mode = ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.getPackageName());
            return mode == AppOpsManager.MODE_ALLOWED || (mode == AppOpsManager.MODE_DEFAULT &&
                    CompatApi.permissionGranted(context, android.Manifest.permission.PACKAGE_USAGE_STATS));''')
    edit('DesktopGuardDialog', 'boolean recoverySupported = Build.VERSION.SDK_INT >= 18;',
         'boolean recoverySupported = canRecover();')
    edit('DesktopGuardDialog', 'private boolean listenerConnected() {', '''private boolean canRecover() {
        return Build.VERSION.SDK_INT >= 18 && (DesktopGuard.revivalEnabled(host)
                || SuiteFirmware.canAuthorize(host, SystemSettings.NOTIFICATION_ACCESS));
    }
    private boolean listenerConnected() {''')
    edit('DesktopGuardDialog', 'DesktopGuard.securePermission(host), Build.VERSION.SDK_INT >= 18, DesktopGuard.revivalEnabled(host)',
         'DesktopGuard.securePermission(host), canRecover(), DesktopGuard.revivalEnabled(host)')
    edit('DesktopGuardDialog', '&& !DesktopGuardUsageProbe.allowed(host)',
         '&& SuiteFirmware.canAuthorize(host, SystemSettings.USAGE_ACCESS) && !DesktopGuardUsageProbe.allowed(host)', 2)
    edit('DesktopGuardDialog', 'if (Build.VERSION.SDK_INT < 18) {\n            if (step == DesktopGuardState.Step.ACCESSIBILITY)',
         'if (!canRecover()) {\n            if (step == DesktopGuardState.Step.ACCESSIBILITY)')
    print('Staged 8188 HOME and permission routes for GenTV with no update buttons')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--launcher', type=Path, default=Path('gentv/launcher'))
    parser.add_argument('--out', type=Path, default=Path('work/gentv-java'))
    args = parser.parse_args()
    prepare(args.launcher, args.out)
