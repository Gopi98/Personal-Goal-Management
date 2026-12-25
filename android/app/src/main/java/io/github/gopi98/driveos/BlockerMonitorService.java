package io.github.gopi98.driveos;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;

import androidx.core.app.NotificationCompat;

import java.util.Locale;
import java.util.Map;

public class BlockerMonitorService extends Service {
    public static final String ACTION_START_OR_UPDATE = "io.github.gopi98.driveos.START_MONITOR";
    public static final String ACTION_LOCK_NOW = "io.github.gopi98.driveos.LOCK_NOW";
    private static final String CHANNEL_ID = "drive_os_unlock_timer";
    private static final int NOTIFICATION_ID = 4201;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean isRunning = false;

    private final Runnable tickRunnable = new Runnable() {
        @Override
        public void run() {
            long now = System.currentTimeMillis();
            if (!BlockerStore.hasAnyActiveUnlock(BlockerMonitorService.this)) {
                onAllPassesExpired();
                return;
            }
            updateNotification(now);
            handler.postDelayed(this, 1000L);
        }
    };

    public static void ensureRunning(Context ctx) {
        if (!BlockerStore.hasAnyActiveUnlock(ctx)) return;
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
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_LOCK_NOW.equals(intent.getAction())) {
            BlockerStore.revokeAllPasses(this);
            onAllPassesExpired();
            return START_NOT_STICKY;
        }

        if (!BlockerStore.hasAnyActiveUnlock(this)) {
            stopSelf();
            return START_NOT_STICKY;
        }

        Notification notification = buildNotification(System.currentTimeMillis());
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }

        if (!isRunning) {
            isRunning = true;
            handler.removeCallbacks(tickRunnable);
            handler.postDelayed(tickRunnable, 1000L);
        }
        return START_STICKY;
    }

    private void onAllPassesExpired() {
        isRunning = false;
        handler.removeCallbacks(tickRunnable);
        vibrateBrief();

        android.os.PowerManager pm = (android.os.PowerManager) getSystemService(Context.POWER_SERVICE);
        boolean isScreenOn = pm == null || pm.isInteractive();

        String fgPkg = detectForegroundPackage();
        if (isScreenOn && fgPkg != null && BlockerStore.isPackageBlockedNow(this, fgPkg)) {
            String appName = resolveAppName(fgPkg);
            Intent shieldIntent = new Intent(this, ShieldOverlayActivity.class);
            shieldIntent.putExtra(ShieldOverlayActivity.EXTRA_PACKAGE_NAME, fgPkg);
            shieldIntent.putExtra(ShieldOverlayActivity.EXTRA_APP_NAME, appName);
            shieldIntent.putExtra(ShieldOverlayActivity.EXTRA_EXPIRED, true);
            shieldIntent.addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK |
                Intent.FLAG_ACTIVITY_CLEAR_TOP |
                Intent.FLAG_ACTIVITY_SINGLE_TOP
            );
            try {
                startActivity(shieldIntent);
            } catch (Exception ignored) {}
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE);
        } else {
            stopForeground(true);
        }
        stopSelf();
    }

    private String detectForegroundPackage() {
        try {
            UsageStatsManager usm = (UsageStatsManager) getSystemService(Context.USAGE_STATS_SERVICE);
            if (usm != null) {
                long end = System.currentTimeMillis();
                long begin = end - 7_200_000L; // 2-hour lookback so long sessions inside a single activity are caught
                UsageEvents events = usm.queryEvents(begin, end);
                UsageEvents.Event event = new UsageEvents.Event();
                String latestPkg = null;
                long latestTs = 0L;
                while (events != null && events.hasNextEvent()) {
                    events.getNextEvent(event);
                    if (event.getEventType() == UsageEvents.Event.ACTIVITY_RESUMED && event.getTimeStamp() >= latestTs) {
                        latestTs = event.getTimeStamp();
                        latestPkg = event.getPackageName();
                    }
                }
                if (latestPkg != null && !latestPkg.isEmpty()) {
                    return latestPkg;
                }
            }
        } catch (Exception ignored) {}
        return BlockerStore.getLastForegroundPackage(this);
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

    private void updateNotification(long now) {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.notify(NOTIFICATION_ID, buildNotification(now));
        }
    }

    private Notification buildNotification(long now) {
        long soonest = BlockerStore.getSoonestExpiryMs(this);
        long remainingSec = Math.max(0L, (soonest - now) / 1000L);
        long mins = remainingSec / 60L;
        long secs = remainingSec % 60L;
        String timeStr = String.format(Locale.US, "%02d:%02d", mins, secs);

        String title = "Drive OS • Unlock Active (" + timeStr + ")";
        String text;
        long global = BlockerStore.getGlobalUnlockUntil(this);
        if (global > now) {
            text = "Vault break running. Shielded apps lock automatically when timer ends.";
        } else {
            Map<String, Long> passes = BlockerStore.getActiveTempPasses(this);
            if (passes.size() == 1) {
                String pkg = passes.keySet().iterator().next();
                text = resolveAppName(pkg) + " pass expires in " + timeStr;
            } else {
                text = passes.size() + " app passes active • Next expires in " + timeStr;
            }
        }

        Intent openAppIntent = new Intent(this, MainActivity.class);
        PendingIntent openPending = PendingIntent.getActivity(
            this, 0, openAppIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        Intent lockNowIntent = new Intent(this, BlockerMonitorService.class);
        lockNowIntent.setAction(ACTION_LOCK_NOW);
        PendingIntent lockPending = PendingIntent.getService(
            this, 1, lockNowIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        return new NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(openPending)
            .addAction(android.R.drawable.ic_lock_lock, "Lock Now", lockPending)
            .build();
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID,
                "Vault Unlock Timer",
                NotificationManager.IMPORTANCE_LOW
            );
            channel.setDescription("Shows remaining time on unlocked apps and relocks them automatically.");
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
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
