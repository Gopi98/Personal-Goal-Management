package io.github.gopi98.driveos;

import android.Manifest;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.AppOpsManager;
import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.util.Base64;
import android.view.accessibility.AccessibilityManager;

import androidx.core.app.NotificationManagerCompat;

import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.PermissionState;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.getcapacitor.annotation.Permission;
import com.getcapacitor.annotation.PermissionCallback;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@CapacitorPlugin(
    name = "AppBlocker",
    permissions = {
        @Permission(strings = { Manifest.permission.POST_NOTIFICATIONS }, alias = "notifications")
    }
)
public class AppBlockerPlugin extends Plugin {
    private static WeakReference<AppBlockerPlugin> activeInstance = new WeakReference<>(null);
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    @Override
    public void load() {
        super.load();
        activeInstance = new WeakReference<>(this);
    }

    public static void notifyGatekeeperRequested(String pkg, String appName) {
        AppBlockerPlugin plugin = activeInstance.get();
        if (plugin != null && pkg != null && !pkg.isEmpty()) {
            JSObject data = new JSObject();
            data.put("packageName", pkg);
            data.put("appName", appName != null ? appName : pkg);
            plugin.notifyListeners("gatekeeperRequested", data, true);
        }
    }

    public static void notifyVaultUpdatedFromShield() {
        AppBlockerPlugin plugin = activeInstance.get();
        if (plugin != null) {
            plugin.notifyListeners("vaultUpdatedFromShield", new JSObject(), true);
        }
    }

    @PluginMethod
    public void getPermissionStatus(PluginCall call) {
        Context ctx = getContext();
        JSObject ret = new JSObject();
        ret.put("accessibilityEnabled", isAccessibilityEnabled(ctx));
        ret.put("overlayEnabled", Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(ctx));
        ret.put("usageStatsEnabled", isUsageStatsEnabled(ctx));
        ret.put("notificationsEnabled", NotificationManagerCompat.from(ctx).areNotificationsEnabled());
        ret.put("batteryOptimizationIgnored", isBatteryOptimizationIgnored(ctx));
        ret.put("deviceManufacturer", Build.MANUFACTURER != null ? Build.MANUFACTURER : "");
        call.resolve(ret);
    }

    private boolean isBatteryOptimizationIgnored(Context ctx) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true;
        try {
            android.os.PowerManager pm = (android.os.PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            return pm != null && pm.isIgnoringBatteryOptimizations(ctx.getPackageName());
        } catch (Exception e) {
            return false;
        }
    }

    @PluginMethod
    public void openBatteryOptimizationSettings(PluginCall call) {
        Context ctx = getContext();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try {
                Intent intent = new Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + ctx.getPackageName())
                );
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(intent);
                call.resolve();
                return;
            } catch (Exception ignored) {}
            try {
                Intent fallback = new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
                fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(fallback);
            } catch (Exception ignored) {}
        }
        call.resolve();
    }

    @PluginMethod
    public void openAccessibilitySettings(PluginCall call) {
        Intent intent = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        getContext().startActivity(intent);
        call.resolve();
    }

    @PluginMethod
    public void openOverlaySettings(PluginCall call) {
        Context ctx = getContext();
        Intent intent;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            intent = new Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:" + ctx.getPackageName())
            );
        } else {
            intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + ctx.getPackageName()));
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        ctx.startActivity(intent);
        call.resolve();
    }

    @PluginMethod
    public void openUsageStatsSettings(PluginCall call) {
        Intent intent = new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        getContext().startActivity(intent);
        call.resolve();
    }

    @PluginMethod
    public void requestNotificationPermission(PluginCall call) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            JSObject ret = new JSObject();
            ret.put("granted", NotificationManagerCompat.from(getContext()).areNotificationsEnabled());
            call.resolve(ret);
            return;
        }
        if (getPermissionState("notifications") == PermissionState.GRANTED) {
            JSObject ret = new JSObject();
            ret.put("granted", true);
            call.resolve(ret);
            return;
        }
        requestPermissionForAlias("notifications", call, "notificationsCallback");
    }

    @PermissionCallback
    private void notificationsCallback(PluginCall call) {
        JSObject ret = new JSObject();
        ret.put("granted", getPermissionState("notifications") == PermissionState.GRANTED);
        call.resolve(ret);
    }

    @PluginMethod
    public void getInstalledApps(PluginCall call) {
        executor.execute(() -> {
            try {
                Context ctx = getContext();
                PackageManager pm = ctx.getPackageManager();
                String selfPkg = ctx.getPackageName();

                Intent mainIntent = new Intent(Intent.ACTION_MAIN, null);
                mainIntent.addCategory(Intent.CATEGORY_LAUNCHER);
                List<ResolveInfo> resolveList = pm.queryIntentActivities(mainIntent, 0);

                Map<String, Integer> usageMinutesMap = isUsageStatsEnabled(ctx)
                    ? getTodayUsageMinutes(ctx)
                    : Collections.emptyMap();

                Set<String> seen = new HashSet<>();
                List<JSObject> appObjects = new ArrayList<>();

                for (ResolveInfo ri : resolveList) {
                    if (ri.activityInfo == null) continue;
                    String pkg = ri.activityInfo.packageName;
                    if (pkg == null || pkg.equals(selfPkg) || seen.contains(pkg)) continue;
                    seen.add(pkg);

                    try {
                        ApplicationInfo appInfo = pm.getApplicationInfo(pkg, 0);
                        String label = pm.getApplicationLabel(appInfo).toString();
                        boolean isSystem = (appInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0
                            && (appInfo.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0;

                        JSObject obj = new JSObject();
                        obj.put("packageName", pkg);
                        obj.put("appName", label);
                        obj.put("isSystemApp", isSystem);
                        obj.put("todayMinutes", usageMinutesMap.containsKey(pkg) ? usageMinutesMap.get(pkg) : 0);

                        String iconB64 = drawableToBase64(pm.getApplicationIcon(appInfo));
                        if (iconB64 != null) {
                            obj.put("iconBase64", iconB64);
                        }
                        appObjects.add(obj);
                    } catch (Exception ignored) {}
                }

                Collections.sort(appObjects, (a, b) -> {
                    boolean aSys = a.optBoolean("isSystemApp", false);
                    boolean bSys = b.optBoolean("isSystemApp", false);
                    if (aSys != bSys) return aSys ? 1 : -1;
                    int aMin = a.optInt("todayMinutes", 0);
                    int bMin = b.optInt("todayMinutes", 0);
                    if (aMin != bMin) return Integer.compare(bMin, aMin);
                    return a.optString("appName", "").compareToIgnoreCase(b.optString("appName", ""));
                });

                JSArray arr = new JSArray();
                for (JSObject o : appObjects) {
                    arr.put(o);
                }

                JSObject res = new JSObject();
                res.put("apps", arr);
                call.resolve(res);
            } catch (Exception e) {
                call.reject("Failed to list installed apps: " + e.getMessage());
            }
        });
    }

    @PluginMethod
    public void getLockedApps(PluginCall call) {
        Set<String> locked = BlockerStore.getLockedPackages(getContext());
        JSArray arr = new JSArray();
        for (String pkg : locked) arr.put(pkg);
        JSObject res = new JSObject();
        res.put("packageNames", arr);
        call.resolve(res);
    }

    @PluginMethod
    public void setLockedApps(PluginCall call) {
        JSArray input = call.getArray("packageNames");
        Set<String> pkgs = new HashSet<>();
        String selfPkg = getContext().getPackageName();
        if (input != null) {
            for (int i = 0; i < input.length(); i++) {
                String p = input.optString(i, "");
                if (!p.isEmpty() && !p.equals(selfPkg)) {
                    pkgs.add(p);
                }
            }
        }
        BlockerStore.setLockedPackages(getContext(), pkgs);

        JSArray out = new JSArray();
        for (String p : pkgs) out.put(p);
        JSObject res = new JSObject();
        res.put("packageNames", out);
        call.resolve(res);
    }

    @PluginMethod
    public void syncVaultState(PluginCall call) {
        Context ctx = getContext();

        // First drain any pending deductions created while ShieldOverlayActivity was open
        JSONArray pending = BlockerStore.consumePendingDeductions(ctx);

        if (call.getData().has("balanceMinutes")) {
            int bal = call.getInt("balanceMinutes", 45);
            // Subtract pending deductions just in case React hasn't processed them yet
            int pendingSum = 0;
            for (int i = 0; i < pending.length(); i++) {
                JSONObject item = pending.optJSONObject(i);
                if (item != null) pendingSum += item.optInt("minutes", 0);
            }
            BlockerStore.setVaultBalance(ctx, Math.max(0, bal - pendingSum));
        }
        if (call.getData().has("globalUnlockUntilMs")) {
            long until = call.getLong("globalUnlockUntilMs", 0L);
            BlockerStore.setGlobalUnlockUntil(ctx, until);
        }
        if (call.getData().has("blockerEnabled")) {
            BlockerStore.setBlockerEnabled(ctx, call.getBoolean("blockerEnabled", true));
        }
        if (call.getData().has("topGoalTitle")) {
            String goalTitle = call.getString("topGoalTitle", "");
            if (goalTitle != null && !goalTitle.isEmpty()) {
                BlockerStore.setTopGoalTitle(ctx, goalTitle);
            }
        }
        if (call.getData().has("strictness")) {
            BlockerStore.setStrictness(ctx, call.getString("strictness", "balanced"));
        }

        if (BlockerStore.hasAnyActiveUnlock(ctx)) {
            BlockerMonitorService.ensureRunning(ctx);
        }

        JSObject passesObj = new JSObject();
        for (Map.Entry<String, Long> e : BlockerStore.getActiveTempPasses(ctx).entrySet()) {
            passesObj.put(e.getKey(), e.getValue());
        }

        JSObject res = new JSObject();
        res.put("pendingDeductions", pending);
        res.put("tempPasses", passesObj);
        res.put("blockedCountToday", BlockerStore.getBlockedCountToday(ctx));
        call.resolve(res);
    }

    @PluginMethod
    public void grantPass(PluginCall call) {
        Context ctx = getContext();
        String pkg = call.getString("packageName", "");
        int minutes = call.getInt("minutes", 5);
        boolean deductFromVault = call.getBoolean("deductFromVault", false);
        String reason = call.getString("reason", "Unlocked via AI Gatekeeper");
        boolean launchApp = call.getBoolean("launchApp", false);

        if (pkg.isEmpty()) {
            call.reject("packageName is required");
            return;
        }

        if (deductFromVault) {
            boolean ok = BlockerStore.deductVaultFromShield(ctx, minutes, reason);
            if (!ok) {
                call.reject("Not enough Vault minutes");
                return;
            }
        }

        long untilMs = BlockerStore.grantTempPass(ctx, pkg, Math.max(1, minutes));
        BlockerMonitorService.ensureRunning(ctx);

        if (launchApp) {
            try {
                Intent launch = ctx.getPackageManager().getLaunchIntentForPackage(pkg);
                if (launch != null) {
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
                    ctx.startActivity(launch);
                }
            } catch (Exception ignored) {}
        }

        JSObject res = new JSObject();
        res.put("untilMs", untilMs);
        res.put("balanceMinutes", BlockerStore.getVaultBalance(ctx));
        call.resolve(res);
    }

    @PluginMethod
    public void revokeAllPasses(PluginCall call) {
        Context ctx = getContext();
        BlockerStore.revokeAllPasses(ctx);
        BlockerMonitorService.stopService(ctx);
        call.resolve();
    }

    @PluginMethod
    public void consumePendingGatekeeper(PluginCall call) {
        String[] pending = BlockerStore.consumePendingGatekeeper(getContext());
        JSObject res = new JSObject();
        if (pending != null) {
            res.put("packageName", pending[0]);
            res.put("appName", pending[1]);
        }
        call.resolve(res);
    }

    @PluginMethod
    public void testShield(PluginCall call) {
        String pkg = call.getString("packageName", "com.instagram.android");
        String appName = call.getString("appName", "Sample App");
        Intent intent = new Intent(getContext(), ShieldOverlayActivity.class);
        intent.putExtra(ShieldOverlayActivity.EXTRA_PACKAGE_NAME, pkg);
        intent.putExtra(ShieldOverlayActivity.EXTRA_APP_NAME, appName);
        intent.putExtra(ShieldOverlayActivity.EXTRA_EXPIRED, false);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        getContext().startActivity(intent);
        call.resolve();
    }

    private boolean isAccessibilityEnabled(Context ctx) {
        try {
            AccessibilityManager am = (AccessibilityManager) ctx.getSystemService(Context.ACCESSIBILITY_SERVICE);
            if (am != null) {
                List<AccessibilityServiceInfo> enabledServices =
                    am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK);
                String targetId = ctx.getPackageName() + "/" + AppBlockerAccessibilityService.class.getName();
                String shortTargetId = ctx.getPackageName() + "/.AppBlockerAccessibilityService";
                for (AccessibilityServiceInfo info : enabledServices) {
                    String id = info.getId();
                    if (targetId.equals(id) || shortTargetId.equals(id)) {
                        return true;
                    }
                }
            }
            String pref = Settings.Secure.getString(ctx.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (pref != null) {
                ComponentName cn = new ComponentName(ctx, AppBlockerAccessibilityService.class);
                return pref.contains(cn.flattenToString()) || pref.contains(cn.flattenToShortString());
            }
        } catch (Exception ignored) {}
        return false;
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

    private Map<String, Integer> getTodayUsageMinutes(Context ctx) {
        Map<String, Integer> map = new HashMap<>();
        try {
            UsageStatsManager usm = (UsageStatsManager) ctx.getSystemService(Context.USAGE_STATS_SERVICE);
            if (usm == null) return map;
            Calendar cal = Calendar.getInstance();
            cal.set(Calendar.HOUR_OF_DAY, 0);
            cal.set(Calendar.MINUTE, 0);
            cal.set(Calendar.SECOND, 0);
            cal.set(Calendar.MILLISECOND, 0);
            long start = cal.getTimeInMillis();
            long end = System.currentTimeMillis();
            Map<String, UsageStats> statsMap = usm.queryAndAggregateUsageStats(start, end);
            if (statsMap != null) {
                for (Map.Entry<String, UsageStats> entry : statsMap.entrySet()) {
                    long ms = entry.getValue().getTotalTimeInForeground();
                    if (ms > 0) {
                        map.put(entry.getKey(), (int) Math.round(ms / 60000.0));
                    }
                }
            }
        } catch (Exception ignored) {}
        return map;
    }

    private String drawableToBase64(Drawable drawable) {
        if (drawable == null) return null;
        try {
            Bitmap bitmap;
            if (drawable instanceof BitmapDrawable && ((BitmapDrawable) drawable).getBitmap() != null) {
                bitmap = Bitmap.createScaledBitmap(((BitmapDrawable) drawable).getBitmap(), 72, 72, true);
            } else {
                bitmap = Bitmap.createBitmap(72, 72, Bitmap.Config.ARGB_8888);
                Canvas canvas = new Canvas(bitmap);
                drawable.setBounds(0, 0, canvas.getWidth(), canvas.getHeight());
                drawable.draw(canvas);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            bitmap.compress(Bitmap.CompressFormat.PNG, 85, out);
            return "data:image/png;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
        } catch (Exception e) {
            return null;
        }
    }
}
