import { Capacitor, registerPlugin } from '@capacitor/core';
import type { GatekeeperStrictness } from './gemini';

export interface InstalledApp {
  packageName: string;
  appName: string;
  isSystemApp: boolean;
  iconBase64?: string;
  todayMinutes?: number;
}

export interface PermissionStatus {
  accessibilityEnabled: boolean;
  overlayEnabled: boolean;
  usageStatsEnabled: boolean;
  notificationsEnabled: boolean;
  batteryOptimizationIgnored?: boolean;
  deviceManufacturer?: string;
}

export const SOCIAL_DISTRACTION_PACKAGES = new Set([
  'com.instagram.android',
  'com.instagram.barcelona',
  'com.google.android.youtube',
  'com.zhiliaoapp.musically',
  'com.ss.android.ugc.trill',
  'com.twitter.android',
  'com.reddit.frontpage',
  'com.facebook.katana',
  'com.facebook.lite',
  'com.snapchat.android',
  'com.netflix.mediaclient',
  'com.pinterest',
  'in.startv.hotstar',
  'com.amazon.avod.thirdpartyclient'
]);

export interface PendingDeduction {
  minutes: number;
  reason: string;
  timestamp: number;
}

export interface SyncVaultResponse {
  pendingDeductions: PendingDeduction[];
  tempPasses: Record<string, number>;
  blockedCountToday: number;
}

export interface GatekeeperRequestPayload {
  packageName: string;
  appName: string;
}

interface NativeAppBlockerPlugin {
  getPermissionStatus(): Promise<PermissionStatus>;
  openAccessibilitySettings(): Promise<void>;
  openOverlaySettings(): Promise<void>;
  openUsageStatsSettings(): Promise<void>;
  openAppInfoSettings(): Promise<void>;
  openBatteryOptimizationSettings(): Promise<void>;
  requestNotificationPermission(): Promise<{ granted: boolean }>;
  getInstalledApps(): Promise<{ apps: InstalledApp[] }>;
  getLockedApps(): Promise<{ packageNames: string[] }>;
  setLockedApps(options: { packageNames: string[] }): Promise<{ packageNames: string[] }>;
  syncVaultState(options: {
    balanceMinutes: number;
    globalUnlockUntilMs: number;
    blockerEnabled: boolean;
    topGoalTitle: string;
    strictness: GatekeeperStrictness;
  }): Promise<SyncVaultResponse>;
  grantPass(options: {
    packageName: string;
    minutes: number;
    deductFromVault: boolean;
    reason: string;
    launchApp: boolean;
  }): Promise<{ untilMs: number; balanceMinutes: number }>;
  revokeAllPasses(): Promise<void>;
  consumePendingGatekeeper(): Promise<{ packageName?: string; appName?: string }>;
  testShield(options: { packageName: string; appName: string }): Promise<void>;
  addListener(
    eventName: 'gatekeeperRequested' | 'vaultUpdatedFromShield',
    listenerFunc: (data: any) => void
  ): Promise<{ remove: () => Promise<void> }>;
}

const NativeAppBlocker = registerPlugin<NativeAppBlockerPlugin>('AppBlocker');

const STORAGE_LOCKED_APPS = 'drive_locked_apps';
const STORAGE_BLOCKER_ENABLED = 'drive_blocker_enabled';
const STORAGE_STRICTNESS = 'drive_gatekeeper_strictness';
const STORAGE_TEMP_PASSES = 'drive_temp_passes';

export const WEB_DEMO_APPS: InstalledApp[] = [
  { packageName: 'com.instagram.android', appName: 'Instagram', isSystemApp: false, todayMinutes: 42 },
  { packageName: 'com.google.android.youtube', appName: 'YouTube', isSystemApp: false, todayMinutes: 58 },
  { packageName: 'com.zhiliaoapp.musically', appName: 'TikTok', isSystemApp: false, todayMinutes: 31 },
  { packageName: 'com.twitter.android', appName: 'X (Twitter)', isSystemApp: false, todayMinutes: 19 },
  { packageName: 'com.reddit.frontpage', appName: 'Reddit', isSystemApp: false, todayMinutes: 24 },
  { packageName: 'com.whatsapp', appName: 'WhatsApp', isSystemApp: false, todayMinutes: 15 },
  { packageName: 'com.netflix.mediaclient', appName: 'Netflix', isSystemApp: false, todayMinutes: 0 },
  { packageName: 'com.snapchat.android', appName: 'Snapchat', isSystemApp: false, todayMinutes: 11 }
];

export const isAndroidNative = (): boolean => {
  return Capacitor.isNativePlatform() && Capacitor.getPlatform() === 'android';
};

export const getStoredStrictness = (): GatekeeperStrictness => {
  try {
    const val = localStorage.getItem(STORAGE_STRICTNESS);
    if (val === 'strict' || val === 'balanced' || val === 'gentle') return val;
  } catch {}
  return 'balanced';
};

export const setStoredStrictness = (strictness: GatekeeperStrictness) => {
  try {
    localStorage.setItem(STORAGE_STRICTNESS, strictness);
  } catch {}
};

export const getStoredBlockerEnabled = (): boolean => {
  try {
    const val = localStorage.getItem(STORAGE_BLOCKER_ENABLED);
    return val === null ? true : val === 'true';
  } catch {
    return true;
  }
};

export const setStoredBlockerEnabled = (enabled: boolean) => {
  try {
    localStorage.setItem(STORAGE_BLOCKER_ENABLED, String(enabled));
  } catch {}
};

export const getLocalLockedApps = (): string[] => {
  try {
    const raw = localStorage.getItem(STORAGE_LOCKED_APPS);
    if (raw) {
      const parsed = JSON.parse(raw);
      if (Array.isArray(parsed)) return parsed;
    }
  } catch {}
  return [];
};

export const setLocalLockedApps = (packageNames: string[]) => {
  try {
    localStorage.setItem(STORAGE_LOCKED_APPS, JSON.stringify(packageNames));
  } catch {}
};

export const getLocalTempPasses = (): Record<string, number> => {
  try {
    const raw = localStorage.getItem(STORAGE_TEMP_PASSES);
    if (!raw) return {};
    const parsed = JSON.parse(raw);
    const now = Date.now();
    const active: Record<string, number> = {};
    Object.entries(parsed || {}).forEach(([k, v]) => {
      if (typeof v === 'number' && v > now) active[k] = v;
    });
    return active;
  } catch {
    return {};
  }
};

export const AppBlockerBridge = {
  async getPermissionStatus(): Promise<PermissionStatus> {
    if (!isAndroidNative()) {
      return {
        accessibilityEnabled: false,
        overlayEnabled: false,
        usageStatsEnabled: false,
        notificationsEnabled: typeof Notification !== 'undefined' && Notification.permission === 'granted',
        batteryOptimizationIgnored: true,
        deviceManufacturer: ''
      };
    }
    return NativeAppBlocker.getPermissionStatus();
  },

  async openAccessibilitySettings(): Promise<void> {
    if (isAndroidNative()) await NativeAppBlocker.openAccessibilitySettings();
  },

  async openOverlaySettings(): Promise<void> {
    if (isAndroidNative()) await NativeAppBlocker.openOverlaySettings();
  },

  async openUsageStatsSettings(): Promise<void> {
    if (isAndroidNative()) await NativeAppBlocker.openUsageStatsSettings();
  },

  async openAppInfoSettings(): Promise<void> {
    if (isAndroidNative()) await NativeAppBlocker.openAppInfoSettings();
  },

  async openBatteryOptimizationSettings(): Promise<void> {
    if (isAndroidNative()) await NativeAppBlocker.openBatteryOptimizationSettings();
  },

  async requestNotificationPermission(): Promise<{ granted: boolean }> {
    if (isAndroidNative()) return NativeAppBlocker.requestNotificationPermission();
    return { granted: false };
  },

  async getInstalledApps(): Promise<InstalledApp[]> {
    if (!isAndroidNative()) return WEB_DEMO_APPS;
    const res = await NativeAppBlocker.getInstalledApps();
    return res.apps || [];
  },

  async getLockedApps(): Promise<string[]> {
    if (!isAndroidNative()) return getLocalLockedApps();
    const res = await NativeAppBlocker.getLockedApps();
    const pkgs = res.packageNames || [];
    setLocalLockedApps(pkgs);
    return pkgs;
  },

  async setLockedApps(packageNames: string[]): Promise<string[]> {
    setLocalLockedApps(packageNames);
    if (!isAndroidNative()) return packageNames;
    const res = await NativeAppBlocker.setLockedApps({ packageNames });
    return res.packageNames || packageNames;
  },

  async syncVaultState(options: {
    balanceMinutes: number;
    globalUnlockUntilMs: number;
    blockerEnabled: boolean;
    topGoalTitle: string;
    strictness: GatekeeperStrictness;
  }): Promise<SyncVaultResponse> {
    if (!isAndroidNative()) {
      return {
        pendingDeductions: [],
        tempPasses: getLocalTempPasses(),
        blockedCountToday: 0
      };
    }
    const res = await NativeAppBlocker.syncVaultState(options);
    if (res.tempPasses) {
      localStorage.setItem(STORAGE_TEMP_PASSES, JSON.stringify(res.tempPasses));
    }
    return res;
  },

  async grantPass(options: {
    packageName: string;
    minutes: number;
    deductFromVault: boolean;
    reason: string;
    launchApp: boolean;
  }): Promise<{ untilMs: number; balanceMinutes: number }> {
    if (!isAndroidNative()) {
      const untilMs = Date.now() + options.minutes * 60 * 1000;
      const passes = getLocalTempPasses();
      passes[options.packageName] = untilMs;
      localStorage.setItem(STORAGE_TEMP_PASSES, JSON.stringify(passes));
      window.dispatchEvent(new CustomEvent('appBlockerPassesUpdated'));
      const bal = parseInt(localStorage.getItem('timeBankBalance') || '45', 10);
      return { untilMs, balanceMinutes: options.deductFromVault ? Math.max(0, bal - options.minutes) : bal };
    }
    const res = await NativeAppBlocker.grantPass(options);
    const passes = getLocalTempPasses();
    passes[options.packageName] = res.untilMs;
    localStorage.setItem(STORAGE_TEMP_PASSES, JSON.stringify(passes));
    window.dispatchEvent(new CustomEvent('appBlockerPassesUpdated'));
    return res;
  },

  async revokeAllPasses(): Promise<void> {
    localStorage.removeItem(STORAGE_TEMP_PASSES);
    if (isAndroidNative()) await NativeAppBlocker.revokeAllPasses();
    window.dispatchEvent(new CustomEvent('appBlockerPassesUpdated'));
  },

  async consumePendingGatekeeper(): Promise<GatekeeperRequestPayload | null> {
    if (!isAndroidNative()) return null;
    const res = await NativeAppBlocker.consumePendingGatekeeper();
    if (res?.packageName) {
      return { packageName: res.packageName, appName: res.appName || res.packageName };
    }
    return null;
  },

  async testShield(packageName: string, appName: string): Promise<void> {
    if (isAndroidNative()) {
      await NativeAppBlocker.testShield({ packageName, appName });
    }
  },

  async addGatekeeperListener(cb: (payload: GatekeeperRequestPayload) => void): Promise<() => void> {
    if (!isAndroidNative()) return () => {};
    const handle = await NativeAppBlocker.addListener('gatekeeperRequested', (data: any) => {
      if (data?.packageName) {
        cb({ packageName: data.packageName, appName: data.appName || data.packageName });
      }
    });
    return () => {
      handle.remove().catch(() => {});
    };
  },

  async addVaultShieldListener(cb: () => void): Promise<() => void> {
    if (!isAndroidNative()) return () => {};
    const handle = await NativeAppBlocker.addListener('vaultUpdatedFromShield', () => {
      cb();
    });
    return () => {
      handle.remove().catch(() => {});
    };
  }
};
