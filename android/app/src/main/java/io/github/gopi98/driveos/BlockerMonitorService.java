package io.github.gopi98.driveos;

import android.app.AppOpsManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.VibrationEffect;
import android.os.Vibrator;

import androidx.core.app.NotificationCompat;

import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class BlockerMonitorService extends Service {
    public static final String ACTION_START_OR_UPDATE = "io.github.gopi98.driveos.START_MONITOR";
    public static final String ACTION_LOCK_NOW = "io.github.gopi98.driveos.LOCK_NOW";
    private static final String CHANNEL_ID = "drive_os_unlock_timer";
    private static final int NOTIFICATION_ID = 4201;
    private static final long POLL_INTERVAL_MS = 450L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean isRunning = false;
    private boolean wasUnlockActive = false;
    private long lastEventQueryMs = 0L;
    private String currentForegroundPkg = "";
    private String lastShieldLaunchedPkg = "";
    private long lastShieldLaunchedMs = 0L;
    private long lastNotificationUpdateMs = 0L;
    private String lastNotifKey = "";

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

            long begin = lastEventQueryMs == 0L ? (now - 1_800_000L) : Math.max(0L, lastEventQueryMs - 500L);
            UsageEvents events = usm.queryEvents(begin, now);
            UsageEvents.Event event = new UsageEvents.Event();
            while (events != null && events.hasNextEvent()) {
                events.getNextEvent(event);
                int type = event.getEventType();
                if (type == UsageEvents.Event.ACTIVITY_RESUMED || type == UsageEvents.Event.MOVE_TO_FOREGROUND) {
                    String pkg = event.getPackageName();
                    if (pkg != null && !pkg.isEmpty() && !isIgnoredTransientPackage(pkg)) {
                        currentForegroundPkg = pkg;
                        BlockerStore.setLastForegroundPackage(this, pkg);
                    }
                }
            }
            lastEventQueryMs = now;

            if (currentForegroundPkg.isEmpty()) return;

            if (!BlockerStore.isPackageBlockedNow(this, currentForegroundPkg)) {
                if (!currentForegroundPkg.equals(lastShieldLaunchedPkg)) {
                    lastShieldLaunchedPkg = "";
                }
                return;
            }

            if (!justExpired && currentForegroundPkg.equals(lastShieldLaunchedPkg) && (now - lastShieldLaunchedMs) < 1000L) {
                return;
            }

            launchShield(currentForegroundPkg, justExpired, now);
        } catch (Exception ignored) {}
    }

    private void launchShield(String pkg, boolean isExpired, long now) {
        lastShieldLaunchedPkg = pkg;
        lastShieldLaunchedMs = now;
        BlockerStore.incrementBlockedCount(this);

        String appName = resolveAppName(pkg);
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
    }

    private boolean isIgnoredTransientPackage(String pkg) {
        return pkg.equals("com.android.systemui")
            || pkg.contains("inputmethod")
            || pkg.equals("android")
            || pkg.equals("com.android.dialer")
            || pkg.equals("com.google.android.dialer")
            || pkg.equals("com.android.phone")
            || pkg.equals("com.android.packageinstaller")
            || pkg.equals("com.google.android.packageinstaller");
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
            NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID,
                "App Shield & Vault Timer",
                NotificationManager.IMPORTANCE_LOW
            );
            channel.setDescription("Keeps App Shield active and shows remaining unlock time.");
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.createNotificationChannel(channel);
            }
        }
    }

    @Override
    public void onDestroy() {
        isRunning = false;
        handler.removeCallbacks(tickRunnable);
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
