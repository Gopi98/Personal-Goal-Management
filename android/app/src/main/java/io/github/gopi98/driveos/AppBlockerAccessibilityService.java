package io.github.gopi98.driveos;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.view.accessibility.AccessibilityEvent;

public class AppBlockerAccessibilityService extends AccessibilityService {
    private String lastBlockedPkg = "";
    private long lastBlockedTimestamp = 0L;

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null || event.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            return;
        }

        CharSequence pkgSeq = event.getPackageName();
        if (pkgSeq == null) return;
        String pkg = pkgSeq.toString();

        // Ignore transient input methods, system UI, emergency dialers, and Drive OS itself
        if (pkg.equals(getPackageName())
            || pkg.equals("com.android.systemui")
            || pkg.contains("inputmethod")
            || pkg.equals("android")
            || pkg.equals("com.android.dialer")
            || pkg.equals("com.google.android.dialer")
            || pkg.equals("com.android.phone")
            || pkg.equals("com.android.packageinstaller")
            || pkg.equals("com.google.android.packageinstaller")) {
            return;
        }

        BlockerStore.setLastForegroundPackage(this, pkg);

        if (!BlockerStore.isPackageBlockedNow(this, pkg)) {
            // Reset debounce when user navigates to Home/another unlocked app so re-tapping the locked app blocks immediately
            if (!pkg.equals(lastBlockedPkg)) {
                lastBlockedPkg = "";
            }
            return;
        }

        long now = System.currentTimeMillis();
        if (pkg.equals(lastBlockedPkg) && (now - lastBlockedTimestamp) < 550L) {
            return;
        }
        lastBlockedPkg = pkg;
        lastBlockedTimestamp = now;

        BlockerStore.incrementBlockedCount(this);

        String appName = resolveAppName(pkg);
        Intent shieldIntent = new Intent(this, ShieldOverlayActivity.class);
        shieldIntent.putExtra(ShieldOverlayActivity.EXTRA_PACKAGE_NAME, pkg);
        shieldIntent.putExtra(ShieldOverlayActivity.EXTRA_APP_NAME, appName);
        shieldIntent.putExtra(ShieldOverlayActivity.EXTRA_EXPIRED, false);
        shieldIntent.addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK |
            Intent.FLAG_ACTIVITY_CLEAR_TOP |
            Intent.FLAG_ACTIVITY_SINGLE_TOP |
            Intent.FLAG_ACTIVITY_NO_ANIMATION
        );

        try {
            startActivity(shieldIntent);
        } catch (Exception ignored) {}
    }

    private String resolveAppName(String pkg) {
        try {
            PackageManager pm = getPackageManager();
            CharSequence label = pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0));
            return label != null ? label.toString() : pkg;
        } catch (Exception e) {
            return pkg;
        }
    }

    @Override
    public void onInterrupt() {
        // Required override
    }
}
