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
    # This project's APK certificate differs from the upstream standalone app.
    # Both update buttons must enter the signed ROM channel. Leave cloud content
    # and extension updates alone, including their archive validation.
    edit('MainActivity', 'if (!childLocked) TvCloud.checkOnHome(this, this::refreshUpdateDot);',
         '// The preinstalled launcher is updated together with the 8188 firmware.')
    edit('QuickSettingsActivity', 'new Intent(this, CloudSettingsActivity.class)', 'SuiteFirmware.update(this)', 2)
    edit('QuickSettingsActivity', 'updateDot = UpdateDot.view(update,',
         'if (SuiteFirmware.update(this) == null) update.setVisibility(View.GONE);\n        updateDot = UpdateDot.view(update,')
    edit('AboutSheet', 'done.setNextFocusLeftId(update.getId());',
         '''if (SuiteFirmware.update(activity) != null) done.setNextFocusLeftId(update.getId());
        else {
            update.setVisibility(android.view.View.GONE);
            doneParams.setMarginStart(0);
        }''')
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
    print('Staged 8188 HOME, system update and permission routes for GenTV')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--launcher', type=Path, default=Path('gentv/launcher'))
    parser.add_argument('--out', type=Path, default=Path('work/gentv-java'))
    args = parser.parse_args()
    prepare(args.launcher, args.out)
