package io.github.gopi98.driveos;

import android.app.AppOpsManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.app.NotificationCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class BlockerMonitorService extends Service {
    public static final String ACTION_START_OR_UPDATE = "io.github.gopi98.driveos.START_MONITOR";
    public static final String ACTION_LOCK_NOW = "io.github.gopi98.driveos.LOCK_NOW";
    private static final String CHANNEL_ID = "drive_os_unlock_timer";
    private static final String ALERT_CHANNEL_ID = "drive_os_lock_alerts";
    private static final int NOTIFICATION_ID = 4201;
    private static final int ALERT_NOTIFICATION_ID = 4202;
    private static final long POLL_INTERVAL_MS = 250L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean isRunning = false;
    private boolean wasUnlockActive = false;
    private long lastEventQueryMs = 0L;
    private String currentForegroundPkg = "";
    private String lastShieldLaunchedPkg = "";
    private long lastShieldLaunchedMs = 0L;
    private long lastNotificationUpdateMs = 0L;

    private WindowManager windowManager;
    private View activeOverlayView = null;
    private String activeOverlayPkg = "";
    private String suppressReopenPkg = "";
    private long suppressReopenUntilMs = 0L;

    private final BroadcastReceiver screenReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null || intent.getAction() == null) return;
            String action = intent.getAction();
            if (Intent.ACTION_SCREEN_OFF.equals(action)) {
                handler.removeCallbacks(tickRunnable);
                lastEventQueryMs = 0L;
            } else if (Intent.ACTION_SCREEN_ON.equals(action) || Intent.ACTION_USER_PRESENT.equals(action)) {
                if (isRunning) {
                    lastEventQueryMs = 0L;
                    handler.removeCallbacks(tickRunnable);
                    handler.post(tickRunnable);
                }
            }
        }
    };

    private final Runnable tickRunnable = new Runnable() {
        @Override
        public void run() {
            if (!shouldRun(BlockerMonitorService.this)) {
                stopMonitorCleanly();
                return;
            }

            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            boolean screenOn = pm == null || pm.isInteractive();
            if (!screenOn) {
                return;
            }

            long now = System.currentTimeMillis();
            boolean unlockNow = BlockerStore.hasAnyActiveUnlock(BlockerMonitorService.this);
            boolean justExpired = wasUnlockActive && !unlockNow;
            wasUnlockActive = unlockNow;

            if (justExpired) {
                vibrateBrief();
                lastShieldLaunchedPkg = "";
                suppressReopenPkg = "";
                suppressReopenUntilMs = 0L;
            }

            if (isUsageStatsEnabled(BlockerMonitorService.this)) {
                pollForegroundApp(now, justExpired);
            } else if (justExpired) {
                String fg = BlockerStore.getLastForegroundPackage(BlockerMonitorService.this);
                if (fg != null && BlockerStore.isPackageBlockedNow(BlockerMonitorService.this, fg)) {
                    launchShield(fg, true, now);
                }
            }

            if (now - lastNotificationUpdateMs >= 1000L || justExpired) {
                lastNotificationUpdateMs = now;
                updateNotificationIfNeeded(now);
            }

            handler.postDelayed(this, POLL_INTERVAL_MS);
        }
    };

    public static boolean shouldRun(Context ctx) {
        boolean shieldActive = BlockerStore.isBlockerEnabled(ctx) && !BlockerStore.getLockedPackages(ctx).isEmpty();
        return shieldActive || BlockerStore.hasAnyActiveUnlock(ctx);
    }

    public static void syncServiceState(Context ctx) {
        if (shouldRun(ctx)) {
            ensureRunning(ctx);
        } else {
            stopService(ctx);
        }
    }

    public static void ensureRunning(Context ctx) {
        if (!shouldRun(ctx)) return;
        Intent intent = new Intent(ctx, BlockerMonitorService.class);
        intent.setAction(ACTION_START_OR_UPDATE);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ctx.startForegroundService(intent);
            } else {
                ctx.startService(intent);
            }
        } catch (Exception ignored) {}
    }

    public static void stopService(Context ctx) {
        try {
            ctx.stopService(new Intent(ctx, BlockerMonitorService.class));
        } catch (Exception ignored) {}
    }

    @Override
    public void onCreate() {
        super.onCreate();
        windowManager = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        createNotificationChannel();
        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_USER_PRESENT);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(screenReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(screenReceiver, filter);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_LOCK_NOW.equals(intent.getAction())) {
            BlockerStore.revokeAllPasses(this);
            wasUnlockActive = false;
            lastShieldLaunchedPkg = "";
            suppressReopenPkg = "";
            suppressReopenUntilMs = 0L;
            if (!shouldRun(this)) {
                stopMonitorCleanly();
                return START_NOT_STICKY;
            }
        }

        if (!shouldRun(this)) {
            stopMonitorCleanly();
            return START_NOT_STICKY;
        }

        wasUnlockActive = BlockerStore.hasAnyActiveUnlock(this);
        Notification notification = buildNotification(System.currentTimeMillis());
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }

        if (!isRunning) {
            isRunning = true;
            lastEventQueryMs = 0L;
            handler.removeCallbacks(tickRunnable);
            handler.post(tickRunnable);
        } else {
            updateNotificationIfNeeded(System.currentTimeMillis());
        }
        return START_STICKY;
    }

    private void pollForegroundApp(long now, boolean justExpired) {
        try {
            UsageStatsManager usm = (UsageStatsManager) getSystemService(Context.USAGE_STATS_SERVICE);
            if (usm == null) return;

            long begin = lastEventQueryMs == 0L
                ? Math.max(0L, now - 21_600_000L)
                : Math.max(0L, lastEventQueryMs - 500L);
            UsageEvents events = usm.queryEvents(begin, now);
            UsageEvents.Event event = new UsageEvents.Event();
            while (events != null && events.hasNextEvent()) {
                events.getNextEvent(event);
                int type = event.getEventType();
                if (type == UsageEvents.Event.ACTIVITY_RESUMED || type == UsageEvents.Event.MOVE_TO_FOREGROUND) {
                    String pkg = event.getPackageName();
                    if (pkg != null && !pkg.isEmpty() && !BlockerStore.isTransientIgnoredPackage(pkg)) {
                        currentForegroundPkg = pkg;
                        BlockerStore.setLastForegroundPackage(this, pkg);
                    }
                }
            }
            lastEventQueryMs = now;

            if (currentForegroundPkg.isEmpty()) {
                List<UsageStats> recentStats = usm.queryUsageStats(
                    UsageStatsManager.INTERVAL_DAILY,
                    Math.max(0L, now - 300_000L),
                    now
                );
                if (recentStats != null) {
                    long latestUsed = 0L;
                    String latestPkg = "";
                    for (UsageStats stats : recentStats) {
                        if (stats == null) continue;
                        String pkg = stats.getPackageName();
                        if (pkg == null || pkg.isEmpty() || BlockerStore.isTransientIgnoredPackage(pkg)) continue;
                        if (stats.getLastTimeUsed() > latestUsed) {
                            latestUsed = stats.getLastTimeUsed();
                            latestPkg = pkg;
                        }
                    }
                    if (!latestPkg.isEmpty()) {
                        currentForegroundPkg = latestPkg;
                        BlockerStore.setLastForegroundPackage(this, latestPkg);
                    }
                }
            }

            if (currentForegroundPkg.isEmpty()) return;

            if (!currentForegroundPkg.equals(suppressReopenPkg)) {
                suppressReopenPkg = "";
                suppressReopenUntilMs = 0L;
            }

            if (!BlockerStore.isPackageBlockedNow(this, currentForegroundPkg)) {
                dismissOverlay();
                cancelAlertNotification();
                if (!currentForegroundPkg.equals(lastShieldLaunchedPkg)) {
                    lastShieldLaunchedPkg = "";
                }
                return;
            }

            if (!justExpired && currentForegroundPkg.equals(suppressReopenPkg) && now < suppressReopenUntilMs) {
                return;
            }

            if (activeOverlayView != null && currentForegroundPkg.equals(activeOverlayPkg)) {
                if (justExpired) {
                    dismissOverlay();
                } else {
                    return;
                }
            }

            if (!justExpired && activeOverlayView == null
                && currentForegroundPkg.equals(lastShieldLaunchedPkg)
                && (now - lastShieldLaunchedMs) < 900L) {
                return;
            }

            launchShield(currentForegroundPkg, justExpired, now);
        } catch (Exception ignored) {}
    }

    private void launchShield(String pkg, boolean isExpired, long now) {
        lastShieldLaunchedPkg = pkg;
        lastShieldLaunchedMs = now;
        BlockerStore.incrementBlockedCount(this);
        pauseBackgroundMedia();

        String appName = resolveAppName(pkg);
        boolean canOverlay = Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this);

        if (canOverlay && showWindowOverlay(pkg, appName, isExpired)) {
            cancelAlertNotification();
            return;
        }

        Intent shieldIntent = new Intent(this, ShieldOverlayActivity.class);
        shieldIntent.putExtra(ShieldOverlayActivity.EXTRA_PACKAGE_NAME, pkg);
        shieldIntent.putExtra(ShieldOverlayActivity.EXTRA_APP_NAME, appName);
        shieldIntent.putExtra(ShieldOverlayActivity.EXTRA_EXPIRED, isExpired);
        shieldIntent.addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK |
            Intent.FLAG_ACTIVITY_CLEAR_TOP |
            Intent.FLAG_ACTIVITY_SINGLE_TOP |
            Intent.FLAG_ACTIVITY_NO_ANIMATION
        );
        try {
            startActivity(shieldIntent);
        } catch (Exception ignored) {}

        if (!canOverlay) {
            postBlockedAppAlert(pkg, appName, isExpired);
        }
    }

    private void pauseBackgroundMedia() {
        try {
            AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                AudioAttributes attrs = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build();
                AudioFocusRequest req = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                    .setAudioAttributes(attrs)
                    .setOnAudioFocusChangeListener(focusChange -> {})
                    .build();
                am.requestAudioFocus(req);
                handler.postDelayed(() -> {
                    try {
                        am.abandonAudioFocusRequest(req);
                    } catch (Exception ignored) {}
                }, 900L);
            } else {
                am.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT);
            }
        } catch (Exception ignored) {}
    }

    private boolean showWindowOverlay(String pkg, String appName, boolean isExpired) {
        if (windowManager == null) {
            windowManager = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        }
        if (windowManager == null) return false;

        dismissOverlay();

        try {
            View overlayView = buildOverlayView(pkg, appName, isExpired);
            int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
            int flags = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;

            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                type,
                flags,
                PixelFormat.OPAQUE
            );
            lp.gravity = Gravity.TOP | Gravity.START;
            lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                lp.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            }

            windowManager.addView(overlayView, lp);
            activeOverlayView = overlayView;
            activeOverlayPkg = pkg;
            return true;
        } catch (Exception e) {
            activeOverlayView = null;
            activeOverlayPkg = "";
            return false;
        }
    }

    private void dismissOverlay() {
        if (activeOverlayView != null && windowManager != null) {
            try {
                windowManager.removeViewImmediate(activeOverlayView);
            } catch (Exception ignored) {
                try {
                    windowManager.removeView(activeOverlayView);
                } catch (Exception ignored2) {}
            }
        }
        activeOverlayView = null;
        activeOverlayPkg = "";
    }

    private View buildOverlayView(String pkg, String appName, boolean isExpired) {
        int vaultBalance = BlockerStore.getVaultBalance(this);
        String topGoal = BlockerStore.getTopGoalTitle(this);
        int blockedToday = BlockerStore.getBlockedCountToday(this);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.parseColor("#050505"));
        scroll.setFillViewport(true);
        scroll.setFocusableInTouchMode(true);
        scroll.requestFocus();
        scroll.setOnKeyListener((v, keyCode, event) -> {
            if (keyCode == KeyEvent.KEYCODE_BACK && event.getAction() == KeyEvent.ACTION_UP) {
                goHomeFromOverlay(pkg);
                return true;
            }
            return false;
        });

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setPadding(dp(24), dp(56), dp(24), dp(42));
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(
                dp(24),
                Math.max(dp(48), bars.top + dp(20)),
                dp(24),
                Math.max(dp(36), bars.bottom + dp(20))
            );
            return insets;
        });
        scroll.addView(root);

        TextView badge = new TextView(this);
        badge.setText(isExpired ? "TIME'S UP • AUTO-LOCKED" : "DRIVE OS • VAULT SHIELD");
        badge.setTextColor(Color.parseColor(isExpired ? "#FB7185" : "#22D3EE"));
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        badge.setTypeface(null, Typeface.BOLD);
        badge.setLetterSpacing(0.14f);
        badge.setPadding(dp(14), dp(7), dp(14), dp(7));
        badge.setBackground(roundedBg(isExpired ? "#2A0B14" : "#082F49", isExpired ? "#881337" : "#155E75", 999));
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        );
        badgeLp.bottomMargin = dp(24);
        root.addView(badge, badgeLp);

        ImageView iconView = new ImageView(this);
        Drawable appIcon = loadAppIcon(pkg);
        if (appIcon != null) {
            iconView.setImageDrawable(appIcon);
        } else {
            iconView.setImageResource(android.R.drawable.ic_lock_lock);
        }
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(72), dp(72));
        iconLp.bottomMargin = dp(16);
        root.addView(iconView, iconLp);

        TextView title = new TextView(this);
        title.setText(appName + " is Locked");
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
        title.setTypeface(null, Typeface.BOLD);
        title.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        );
        titleLp.bottomMargin = dp(8);
        root.addView(title, titleLp);

        TextView subtitle = new TextView(this);
        subtitle.setText(isExpired
            ? "Your unlock timer ended. Return to your priorities or unlock with Vault minutes."
            : "Take a breath before scrolling. Use earned Vault time or convince the AI Gatekeeper.");
        subtitle.setTextColor(Color.parseColor("#94A3B8"));
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        subtitle.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        );
        subLp.bottomMargin = dp(24);
        root.addView(subtitle, subLp);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(20), dp(18), dp(20), dp(18));
        card.setBackground(roundedBg("#0F172A", "#1E293B", 22));
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        );
        cardLp.bottomMargin = dp(20);
        root.addView(card, cardLp);

        TextView vaultLabel = new TextView(this);
        vaultLabel.setText("AVAILABLE VAULT BALANCE");
        vaultLabel.setTextColor(Color.parseColor("#64748B"));
        vaultLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        vaultLabel.setTypeface(null, Typeface.BOLD);
        vaultLabel.setLetterSpacing(0.14f);
        card.addView(vaultLabel);

        TextView vaultVal = new TextView(this);
        vaultVal.setText(vaultBalance + " mins");
        vaultVal.setTextColor(Color.parseColor(vaultBalance > 0 ? "#34D399" : "#FB7185"));
        vaultVal.setTextSize(TypedValue.COMPLEX_UNIT_SP, 30);
        vaultVal.setTypeface(null, Typeface.BOLD);
        LinearLayout.LayoutParams vvLp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        );
        vvLp.topMargin = dp(4);
        card.addView(vaultVal, vvLp);

        if (topGoal != null && !topGoal.isEmpty()) {
            View divider = new View(this);
            divider.setBackgroundColor(Color.parseColor("#1E293B"));
            LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(1)
            );
            divLp.topMargin = dp(14);
            divLp.bottomMargin = dp(12);
            card.addView(divider, divLp);

            TextView goalCaption = new TextView(this);
            goalCaption.setText("ACTIVE FOCUS PRIORITY");
            goalCaption.setTextColor(Color.parseColor("#64748B"));
            goalCaption.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
            goalCaption.setTypeface(null, Typeface.BOLD);
            goalCaption.setLetterSpacing(0.12f);
            card.addView(goalCaption);

            TextView goalText = new TextView(this);
            goalText.setText(topGoal);
            goalText.setTextColor(Color.parseColor("#E2E8F0"));
            goalText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            goalText.setTypeface(null, Typeface.BOLD);
            LinearLayout.LayoutParams gtLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            );
            gtLp.topMargin = dp(4);
            card.addView(goalText, gtLp);
        }

        if (blockedToday > 0) {
            TextView stats = new TextView(this);
            stats.setText("Shielded " + blockedToday + " time" + (blockedToday == 1 ? "" : "s") + " today");
            stats.setTextColor(Color.parseColor("#64748B"));
            stats.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
            );
            stLp.topMargin = dp(10);
            card.addView(stats, stLp);
        }

        String strictness = BlockerStore.getStrictness(this);
        boolean isStrict = "strict".equalsIgnoreCase(strictness);

        Button driveBtn = makeOverlayButton("Open Drive OS (Redeem / Add Time)", "#0891B2", "#22D3EE", Color.WHITE);
        driveBtn.setOnClickListener(v -> openDriveOsFromOverlay(pkg));
        LinearLayout.LayoutParams driveLp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(54)
        );
        driveLp.bottomMargin = dp(12);
        root.addView(driveBtn, driveLp);

        Button gkBtn = makeOverlayButton("Ask AI Gatekeeper", "#2563EB", "#60A5FA", Color.WHITE);
        gkBtn.setOnClickListener(v -> openGatekeeperFromOverlay(pkg, appName));
        LinearLayout.LayoutParams gkLp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(52)
        );
        gkLp.bottomMargin = dp(12);
        root.addView(gkBtn, gkLp);

        if (!isStrict && vaultBalance >= 1) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            );
            rowLp.bottomMargin = dp(12);
            root.addView(row, rowLp);

            Button btn1 = makeOverlayButton("Quick 1m (Vault)", "#0F172A", "#0891B2", Color.parseColor("#67E8F9"));
            btn1.setOnClickListener(v -> unlockFromOverlay(pkg, appName, 1));
            LinearLayout.LayoutParams b1Lp = new LinearLayout.LayoutParams(0, dp(48), 1f);
            b1Lp.rightMargin = vaultBalance >= 5 ? dp(8) : 0;
            row.addView(btn1, b1Lp);

            if (vaultBalance >= 5) {
                Button btn5 = makeOverlayButton("Quick 5m (Vault)", "#0F172A", "#0891B2", Color.parseColor("#67E8F9"));
                btn5.setOnClickListener(v -> unlockFromOverlay(pkg, appName, 5));
                LinearLayout.LayoutParams b5Lp = new LinearLayout.LayoutParams(0, dp(48), 1f);
                b5Lp.leftMargin = dp(8);
                row.addView(btn5, b5Lp);
            }
        }

        Button homeBtn = makeOverlayButton("Return to Focus (Close App)", "#111827", "#334155", Color.parseColor("#E2E8F0"));
        homeBtn.setOnClickListener(v -> goHomeFromOverlay(pkg));
        LinearLayout.LayoutParams homeLp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(50)
        );
        root.addView(homeBtn, homeLp);

        return scroll;
    }

    private void unlockFromOverlay(String pkg, String appName, int minutes) {
        String reason = "Unlocked " + appName + " (" + minutes + "m from Shield)";
        boolean ok = BlockerStore.deductVaultFromShield(this, minutes, reason);
        if (!ok) {
            Toast.makeText(this, "Not enough Vault minutes", Toast.LENGTH_SHORT).show();
            return;
        }
        BlockerStore.grantTempPass(this, pkg, minutes);
        wasUnlockActive = true;
        dismissOverlay();
        cancelAlertNotification();
        AppBlockerPlugin.notifyVaultUpdatedFromShield();
        updateNotificationIfNeeded(System.currentTimeMillis());
    }

    private void openGatekeeperFromOverlay(String pkg, String appName) {
        BlockerStore.setPendingGatekeeper(this, pkg, appName);
        suppressReopenPkg = pkg;
        suppressReopenUntilMs = System.currentTimeMillis() + 2000L;

        Intent intent = new Intent(this, MainActivity.class);
        intent.putExtra("shield_action", "gatekeeper");
        intent.putExtra("shield_pkg", pkg);
        intent.putExtra("shield_app", appName);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        try {
            startActivity(intent);
        } catch (Exception ignored) {}
        AppBlockerPlugin.notifyGatekeeperRequested(pkg, appName);
        handler.postDelayed(this::dismissOverlay, 150L);
    }

    private void openDriveOsFromOverlay(String pkg) {
        suppressReopenPkg = pkg;
        suppressReopenUntilMs = System.currentTimeMillis() + 2000L;

        Intent intent = new Intent(this, MainActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        try {
            startActivity(intent);
        } catch (Exception ignored) {}
        handler.postDelayed(this::dismissOverlay, 150L);
    }

    private void goHomeFromOverlay(String pkg) {
        suppressReopenPkg = pkg;
        suppressReopenUntilMs = System.currentTimeMillis() + 2000L;
        currentForegroundPkg = "";

        Intent homeIntent = new Intent(Intent.ACTION_MAIN);
        homeIntent.addCategory(Intent.CATEGORY_HOME);
        homeIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        try {
            startActivity(homeIntent);
        } catch (Exception ignored) {}
        handler.postDelayed(this::dismissOverlay, 150L);
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics()
        ));
    }

    private GradientDrawable roundedBg(String fillHex, String strokeHex, int radiusDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(fillHex));
        if (strokeHex != null) {
            gd.setStroke(dp(1), Color.parseColor(strokeHex));
        }
        gd.setCornerRadius(dp(radiusDp));
        return gd;
    }

    private Button makeOverlayButton(String text, String fillHex, String strokeHex, int textColor) {
        Button btn = new Button(this);
        btn.setText(text);
        btn.setAllCaps(false);
        btn.setTextColor(textColor);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        btn.setTypeface(null, Typeface.BOLD);
        btn.setStateListAnimator(null);
        btn.setBackground(roundedBg(fillHex, strokeHex, 16));
        return btn;
    }

    private Drawable loadAppIcon(String pkg) {
        if (pkg == null || pkg.isEmpty()) return null;
        try {
            return getPackageManager().getApplicationIcon(pkg);
        } catch (Exception e) {
            return null;
        }
    }

    private boolean isUsageStatsEnabled(Context ctx) {
        try {
            AppOpsManager appOps = (AppOpsManager) ctx.getSystemService(Context.APP_OPS_SERVICE);
            if (appOps == null) return false;
            int mode = appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                android.os.Process.myUid(),
                ctx.getPackageName()
            );
            return mode == AppOpsManager.MODE_ALLOWED;
        } catch (Exception e) {
            return false;
        }
    }

    private void stopMonitorCleanly() {
        isRunning = false;
        handler.removeCallbacks(tickRunnable);
        dismissOverlay();
        cancelAlertNotification();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE);
        } else {
            stopForeground(true);
        }
        stopSelf();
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

    private void vibrateBrief() {
        try {
            Vibrator v = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
            if (v != null && v.hasVibrator()) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    v.vibrate(VibrationEffect.createWaveform(new long[]{0, 250, 120, 250}, -1));
                } else {
                    v.vibrate(300);
                }
            }
        } catch (Exception ignored) {}
    }

    private void postBlockedAppAlert(String pkg, String appName, boolean isExpired) {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;

        Intent shieldIntent = new Intent(this, ShieldOverlayActivity.class);
        shieldIntent.putExtra(ShieldOverlayActivity.EXTRA_PACKAGE_NAME, pkg);
        shieldIntent.putExtra(ShieldOverlayActivity.EXTRA_APP_NAME, appName);
        shieldIntent.putExtra(ShieldOverlayActivity.EXTRA_EXPIRED, isExpired);
        shieldIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);

        PendingIntent pi = PendingIntent.getActivity(
            this, 2, shieldIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        NotificationCompat.Builder builder = new NotificationCompat.Builder(this, ALERT_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentTitle(appName + " is Locked")
            .setContentText("Enable 'Instant Lock Screen' (Display over other apps) in App Shield to cover apps automatically.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setAutoCancel(true)
            .setContentIntent(pi);

        nm.notify(ALERT_NOTIFICATION_ID, builder.build());
    }

    private void cancelAlertNotification() {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.cancel(ALERT_NOTIFICATION_ID);
            }
        } catch (Exception ignored) {}
    }

    private void updateNotificationIfNeeded(long now) {
        Notification notification = buildNotification(now);
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.notify(NOTIFICATION_ID, notification);
        }
    }

    private Notification buildNotification(long now) {
        boolean unlockActive = BlockerStore.hasAnyActiveUnlock(this);
        String title;
        String text;

        if (unlockActive) {
            long soonest = BlockerStore.getSoonestExpiryMs(this);
            long remainingSec = Math.max(0L, (soonest - now) / 1000L);
            long mins = remainingSec / 60L;
            long secs = remainingSec % 60L;
            String timeStr = String.format(Locale.US, "%02d:%02d", mins, secs);

            title = "Drive OS • Unlock Active (" + timeStr + ")";
            long global = BlockerStore.getGlobalUnlockUntil(this);
            if (global > now) {
                text = "Vault break running. Apps re-lock automatically when timer ends.";
            } else {
                Map<String, Long> passes = BlockerStore.getActiveTempPasses(this);
                if (passes.size() == 1) {
                    String pkg = passes.keySet().iterator().next();
                    text = resolveAppName(pkg) + " pass expires in " + timeStr;
                } else {
                    text = passes.size() + " app passes active • Next expires in " + timeStr;
                }
            }
        } else {
            Set<String> locked = BlockerStore.getLockedPackages(this);
            title = "Drive OS • App Shield Active";
            text = locked.size() + " app" + (locked.size() == 1 ? "" : "s") + " protected by your Vault";
        }

        Intent openAppIntent = new Intent(this, MainActivity.class);
        PendingIntent openPending = PendingIntent.getActivity(
            this, 0, openAppIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        NotificationCompat.Builder builder = new NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(openPending);

        if (unlockActive) {
            Intent lockNowIntent = new Intent(this, BlockerMonitorService.class);
            lockNowIntent.setAction(ACTION_LOCK_NOW);
            PendingIntent lockPending = PendingIntent.getService(
                this, 1, lockNowIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
            );
            builder.addAction(android.R.drawable.ic_lock_lock, "Lock Now", lockPending);
        }

        return builder.build();
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;

            NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID,
                "App Shield & Vault Timer",
                NotificationManager.IMPORTANCE_LOW
            );
            channel.setDescription("Keeps App Shield active and shows remaining unlock time.");
            nm.createNotificationChannel(channel);

            NotificationChannel alertChannel = new NotificationChannel(
                ALERT_CHANNEL_ID,
                "Locked App Alerts",
                NotificationManager.IMPORTANCE_HIGH
            );
            alertChannel.setDescription("Alerts when a locked app is opened without overlay permission.");
            nm.createNotificationChannel(alertChannel);
        }
    }

    @Override
    public void onDestroy() {
        isRunning = false;
        handler.removeCallbacks(tickRunnable);
        dismissOverlay();
        cancelAlertNotification();
        try {
            unregisterReceiver(screenReceiver);
        } catch (Exception ignored) {}
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
