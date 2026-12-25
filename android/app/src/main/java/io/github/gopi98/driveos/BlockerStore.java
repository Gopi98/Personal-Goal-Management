package io.github.gopi98.driveos;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class BlockerStore {
    private static final String PREFS_NAME = "drive_os_app_blocker";
    private static final String KEY_BLOCKER_ENABLED = "blocker_enabled";
    private static final String KEY_LOCKED_PACKAGES = "locked_packages";
    private static final String KEY_VAULT_BALANCE = "vault_balance_minutes";
    private static final String KEY_GLOBAL_UNLOCK_UNTIL = "global_unlock_until_ms";
    private static final String KEY_TEMP_PASSES = "temp_passes_json";
    private static final String KEY_PENDING_DEDUCTIONS = "pending_deductions_json";
    private static final String KEY_TOP_GOAL = "top_goal_title";
    private static final String KEY_STRICTNESS = "gatekeeper_strictness";
    private static final String KEY_PENDING_GK_PKG = "pending_gk_pkg";
    private static final String KEY_PENDING_GK_APP = "pending_gk_app";
    private static final String KEY_LAST_FG_PKG = "last_fg_pkg";
    private static final String KEY_BLOCKED_COUNT = "blocked_count_today";
    private static final String KEY_BLOCKED_DATE = "blocked_date";

    private BlockerStore() {}

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static synchronized boolean isBlockerEnabled(Context ctx) {
        return prefs(ctx).getBoolean(KEY_BLOCKER_ENABLED, true);
    }

    public static synchronized void setBlockerEnabled(Context ctx, boolean enabled) {
        prefs(ctx).edit().putBoolean(KEY_BLOCKER_ENABLED, enabled).apply();
    }

    public static synchronized Set<String> getLockedPackages(Context ctx) {
        Set<String> stored = prefs(ctx).getStringSet(KEY_LOCKED_PACKAGES, null);
        return stored != null ? new HashSet<>(stored) : new HashSet<>();
    }

    public static synchronized void setLockedPackages(Context ctx, Set<String> packages) {
        prefs(ctx).edit().putStringSet(KEY_LOCKED_PACKAGES, new HashSet<>(packages)).apply();
    }

    public static synchronized int getVaultBalance(Context ctx) {
        return prefs(ctx).getInt(KEY_VAULT_BALANCE, 45);
    }

    public static synchronized void setVaultBalance(Context ctx, int balanceMinutes) {
        prefs(ctx).edit().putInt(KEY_VAULT_BALANCE, Math.max(0, balanceMinutes)).apply();
    }

    public static synchronized long getGlobalUnlockUntil(Context ctx) {
        return prefs(ctx).getLong(KEY_GLOBAL_UNLOCK_UNTIL, 0L);
    }

    public static synchronized void setGlobalUnlockUntil(Context ctx, long untilMs) {
        prefs(ctx).edit().putLong(KEY_GLOBAL_UNLOCK_UNTIL, Math.max(0L, untilMs)).apply();
    }

    public static synchronized String getTopGoalTitle(Context ctx) {
        return prefs(ctx).getString(KEY_TOP_GOAL, "");
    }

    public static synchronized void setTopGoalTitle(Context ctx, String title) {
        prefs(ctx).edit().putString(KEY_TOP_GOAL, title != null ? title : "").apply();
    }

    public static synchronized String getStrictness(Context ctx) {
        return prefs(ctx).getString(KEY_STRICTNESS, "balanced");
    }

    public static synchronized void setStrictness(Context ctx, String strictness) {
        prefs(ctx).edit().putString(KEY_STRICTNESS, strictness != null ? strictness : "balanced").apply();
    }

    public static synchronized void setLastForegroundPackage(Context ctx, String pkg) {
        prefs(ctx).edit().putString(KEY_LAST_FG_PKG, pkg != null ? pkg : "").apply();
    }

    public static synchronized String getLastForegroundPackage(Context ctx) {
        return prefs(ctx).getString(KEY_LAST_FG_PKG, "");
    }

    public static synchronized Map<String, Long> getActiveTempPasses(Context ctx) {
        Map<String, Long> result = new HashMap<>();
        long now = System.currentTimeMillis();
        String raw = prefs(ctx).getString(KEY_TEMP_PASSES, "{}");
        boolean dirty = false;
        try {
            JSONObject obj = new JSONObject(raw);
            Iterator<String> keys = obj.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                long until = obj.optLong(k, 0L);
                if (until > now) {
                    result.put(k, until);
                } else {
                    dirty = true;
                }
            }
            if (dirty) {
                saveTempPasses(ctx, result);
            }
        } catch (Exception ignored) {}
        return result;
    }

    private static void saveTempPasses(Context ctx, Map<String, Long> map) {
        JSONObject obj = new JSONObject();
        try {
            for (Map.Entry<String, Long> e : map.entrySet()) {
                obj.put(e.getKey(), e.getValue());
            }
        } catch (Exception ignored) {}
        prefs(ctx).edit().putString(KEY_TEMP_PASSES, obj.toString()).apply();
    }

    public static synchronized long grantTempPass(Context ctx, String pkg, int minutes) {
        long until = System.currentTimeMillis() + (long) minutes * 60_000L;
        Map<String, Long> passes = getActiveTempPasses(ctx);
        passes.put(pkg, until);
        saveTempPasses(ctx, passes);
        return until;
    }

    public static synchronized void revokeAllPasses(Context ctx) {
        prefs(ctx).edit()
            .putString(KEY_TEMP_PASSES, "{}")
            .putLong(KEY_GLOBAL_UNLOCK_UNTIL, 0L)
            .apply();
    }

    public static synchronized boolean hasAnyActiveUnlock(Context ctx) {
        long now = System.currentTimeMillis();
        if (getGlobalUnlockUntil(ctx) > now) return true;
        return !getActiveTempPasses(ctx).isEmpty();
    }

    public static synchronized long getSoonestExpiryMs(Context ctx) {
        long now = System.currentTimeMillis();
        long soonest = Long.MAX_VALUE;
        long global = getGlobalUnlockUntil(ctx);
        if (global > now) soonest = Math.min(soonest, global);
        for (Long v : getActiveTempPasses(ctx).values()) {
            if (v > now) soonest = Math.min(soonest, v);
        }
        return soonest == Long.MAX_VALUE ? 0L : soonest;
    }

    public static boolean shouldBlockPackage(
        boolean blockerEnabled,
        boolean isPackageLocked,
        long globalUnlockUntilMs,
        long tempPassUntilMs,
        long nowMs
    ) {
        if (!blockerEnabled || !isPackageLocked) return false;
        if (globalUnlockUntilMs > nowMs) return false;
        return tempPassUntilMs <= nowMs;
    }

    public static boolean isTransientIgnoredPackage(String pkg) {
        if (pkg == null || pkg.isEmpty()) return true;
        return pkg.equals("com.android.systemui")
            || pkg.contains("inputmethod")
            || pkg.equals("android")
            || pkg.equals("com.android.dialer")
            || pkg.equals("com.google.android.dialer")
            || pkg.equals("com.android.phone")
            || pkg.equals("com.android.packageinstaller")
            || pkg.equals("com.google.android.packageinstaller")
            || pkg.equals("com.oplus.screenshot")
            || pkg.equals("com.oneplus.screenshot")
            || pkg.equals("com.oplus.exserviceui");
    }

    public static synchronized boolean isPackageBlockedNow(Context ctx, String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        if (pkg.equals(ctx.getPackageName())) return false;

        boolean enabled = isBlockerEnabled(ctx);
        boolean locked = getLockedPackages(ctx).contains(pkg);
        long globalUntil = getGlobalUnlockUntil(ctx);
        Long passUntil = getActiveTempPasses(ctx).get(pkg);
        return shouldBlockPackage(enabled, locked, globalUntil, passUntil != null ? passUntil : 0L, System.currentTimeMillis());
    }

    public static synchronized boolean deductVaultFromShield(Context ctx, int minutes, String reason) {
        int current = getVaultBalance(ctx);
        if (current < minutes || minutes <= 0) return false;
        setVaultBalance(ctx, current - minutes);

        String raw = prefs(ctx).getString(KEY_PENDING_DEDUCTIONS, "[]");
        try {
            JSONArray arr = new JSONArray(raw);
            JSONObject item = new JSONObject();
            item.put("minutes", minutes);
            item.put("reason", reason);
            item.put("timestamp", System.currentTimeMillis());
            arr.put(item);
            prefs(ctx).edit().putString(KEY_PENDING_DEDUCTIONS, arr.toString()).apply();
        } catch (Exception ignored) {}
        return true;
    }

    public static synchronized JSONArray consumePendingDeductions(Context ctx) {
        String raw = prefs(ctx).getString(KEY_PENDING_DEDUCTIONS, "[]");
        prefs(ctx).edit().putString(KEY_PENDING_DEDUCTIONS, "[]").apply();
        try {
            return new JSONArray(raw);
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    public static synchronized void setPendingGatekeeper(Context ctx, String pkg, String appName) {
        prefs(ctx).edit()
            .putString(KEY_PENDING_GK_PKG, pkg != null ? pkg : "")
            .putString(KEY_PENDING_GK_APP, appName != null ? appName : "")
            .apply();
    }

    public static synchronized String[] consumePendingGatekeeper(Context ctx) {
        SharedPreferences p = prefs(ctx);
        String pkg = p.getString(KEY_PENDING_GK_PKG, "");
        String app = p.getString(KEY_PENDING_GK_APP, "");
        if (!pkg.isEmpty()) {
            p.edit().remove(KEY_PENDING_GK_PKG).remove(KEY_PENDING_GK_APP).apply();
            return new String[]{pkg, app};
        }
        return null;
    }

    private static String todayStr() {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
    }

    public static synchronized void incrementBlockedCount(Context ctx) {
        SharedPreferences p = prefs(ctx);
        String today = todayStr();
        String savedDate = p.getString(KEY_BLOCKED_DATE, "");
        int count = today.equals(savedDate) ? p.getInt(KEY_BLOCKED_COUNT, 0) : 0;
        p.edit().putString(KEY_BLOCKED_DATE, today).putInt(KEY_BLOCKED_COUNT, count + 1).apply();
    }

    public static synchronized int getBlockedCountToday(Context ctx) {
        SharedPreferences p = prefs(ctx);
        String today = todayStr();
        String savedDate = p.getString(KEY_BLOCKED_DATE, "");
        return today.equals(savedDate) ? p.getInt(KEY_BLOCKED_COUNT, 0) : 0;
    }
}
