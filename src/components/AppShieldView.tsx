import React, { useState, useEffect, useMemo } from 'react';
import { motion } from 'motion/react';
import {
  Shield,
  ShieldCheck,
  ShieldAlert,
  Lock,
  Unlock,
  Search,
  Smartphone,
  Sparkles,
  Bot,
  KeyRound,
  RefreshCw,
  Clock,
  CheckCircle2,
  AlertCircle,
  Play,
  Layers,
  BatteryCharging
} from 'lucide-react';
import {
  AppBlockerBridge,
  InstalledApp,
  PermissionStatus,
  SOCIAL_DISTRACTION_PACKAGES,
  isAndroidNative,
  getStoredBlockerEnabled,
  setStoredBlockerEnabled,
  getStoredStrictness,
  setStoredStrictness,
  getLocalTempPasses
} from '../lib/appBlocker';
import {
  GatekeeperStrictness,
  getStoredGeminiApiKey,
  setStoredGeminiApiKey
} from '../lib/gemini';
import { useHub } from '../lib/HubContext';

interface AppShieldViewProps {
  onOpenGatekeeper: (pkg: string, appName: string) => void;
  setActiveView?: React.Dispatch<React.SetStateAction<string>>;
}

export const AppShieldView: React.FC<AppShieldViewProps> = ({
  onOpenGatekeeper,
  setActiveView
}) => {
  const { goals } = useHub();
  const nativeAndroid = isAndroidNative();

  const [blockerEnabled, setBlockerEnabled] = useState<boolean>(() => getStoredBlockerEnabled());
  const [strictness, setStrictness] = useState<GatekeeperStrictness>(() => getStoredStrictness());
  const [apps, setApps] = useState<InstalledApp[]>([]);
  const [lockedApps, setLockedApps] = useState<string[]>([]);
  const [permissions, setPermissions] = useState<PermissionStatus>({
    accessibilityEnabled: false,
    overlayEnabled: false,
    usageStatsEnabled: false,
    notificationsEnabled: false,
    batteryOptimizationIgnored: false,
    deviceManufacturer: ''
  });
  const [tempPasses, setTempPasses] = useState<Record<string, number>>(() => getLocalTempPasses());
  const [blockedToday, setBlockedToday] = useState<number>(0);
  const [loadingApps, setLoadingApps] = useState<boolean>(true);
  const [searchQuery, setSearchQuery] = useState('');
  const [filterMode, setFilterMode] = useState<'all' | 'locked' | 'user'>('user');
  const [showKeyInput, setShowKeyInput] = useState(false);
  const [geminiKey, setGeminiKey] = useState<string>(() => getStoredGeminiApiKey());
  const [keySavedToast, setKeySavedToast] = useState(false);
  const [nowMs, setNowMs] = useState<number>(() => Date.now());

  const loadAll = async () => {
    setLoadingApps(true);
    try {
      const [permRes, lockedRes, installedRes] = await Promise.all([
        AppBlockerBridge.getPermissionStatus(),
        AppBlockerBridge.getLockedApps(),
        AppBlockerBridge.getInstalledApps()
      ]);
      setPermissions(permRes);
      setLockedApps(lockedRes);
      setApps(installedRes);

      const bal = parseInt(localStorage.getItem('timeBankBalance') || '45', 10);
      const endMs = Number(localStorage.getItem('timeBankEndTime')) || 0;
      const topGoal = goals.find((g) => !g.completed)?.title || '';
      const syncRes = await AppBlockerBridge.syncVaultState({
        balanceMinutes: bal,
        globalUnlockUntilMs: endMs,
        blockerEnabled,
        topGoalTitle: topGoal,
        strictness
      });
      setTempPasses(syncRes.tempPasses || {});
      setBlockedToday(syncRes.blockedCountToday || 0);
    } finally {
      setLoadingApps(false);
    }
  };

  useEffect(() => {
    loadAll();
  }, []);

  // Refresh permissions & passes when user returns from Android Settings
  useEffect(() => {
    const onFocusOrVisible = () => {
      if (document.visibilityState === 'visible') {
        AppBlockerBridge.getPermissionStatus().then(setPermissions).catch(() => {});
        const bal = parseInt(localStorage.getItem('timeBankBalance') || '45', 10);
        const endMs = Number(localStorage.getItem('timeBankEndTime')) || 0;
        const topGoal = goals.find((g) => !g.completed)?.title || '';
        AppBlockerBridge.syncVaultState({
          balanceMinutes: bal,
          globalUnlockUntilMs: endMs,
          blockerEnabled,
          topGoalTitle: topGoal,
          strictness
        })
          .then((res) => {
            setTempPasses(res.tempPasses || {});
            setBlockedToday(res.blockedCountToday || 0);
          })
          .catch(() => {});
      }
    };
    const onPassesUpdated = () => {
      setTempPasses(getLocalTempPasses());
    };
    document.addEventListener('visibilitychange', onFocusOrVisible);
    window.addEventListener('focus', onFocusOrVisible);
    window.addEventListener('appBlockerPassesUpdated', onPassesUpdated);
    return () => {
      document.removeEventListener('visibilitychange', onFocusOrVisible);
      window.removeEventListener('focus', onFocusOrVisible);
      window.removeEventListener('appBlockerPassesUpdated', onPassesUpdated);
    };
  }, [blockerEnabled, strictness, goals]);

  useEffect(() => {
    const interval = setInterval(() => setNowMs(Date.now()), 1000);
    return () => clearInterval(interval);
  }, []);

  const toggleMasterShield = async () => {
    const next = !blockerEnabled;
    setBlockerEnabled(next);
    setStoredBlockerEnabled(next);
    const bal = parseInt(localStorage.getItem('timeBankBalance') || '45', 10);
    const endMs = Number(localStorage.getItem('timeBankEndTime')) || 0;
    const topGoal = goals.find((g) => !g.completed)?.title || '';
    await AppBlockerBridge.syncVaultState({
      balanceMinutes: bal,
      globalUnlockUntilMs: endMs,
      blockerEnabled: next,
      topGoalTitle: topGoal,
      strictness
    });
  };

  const handleStrictnessChange = async (mode: GatekeeperStrictness) => {
    setStrictness(mode);
    setStoredStrictness(mode);
    const bal = parseInt(localStorage.getItem('timeBankBalance') || '45', 10);
    const endMs = Number(localStorage.getItem('timeBankEndTime')) || 0;
    const topGoal = goals.find((g) => !g.completed)?.title || '';
    await AppBlockerBridge.syncVaultState({
      balanceMinutes: bal,
      globalUnlockUntilMs: endMs,
      blockerEnabled,
      topGoalTitle: topGoal,
      strictness: mode
    });
  };

  const toggleAppLock = async (pkg: string) => {
    const exists = lockedApps.includes(pkg);
    const updated = exists ? lockedApps.filter((p) => p !== pkg) : [...lockedApps, pkg];
    setLockedApps(updated);
    await AppBlockerBridge.setLockedApps(updated);
  };

  const socialCandidates = useMemo(
    () => apps.filter((a) => SOCIAL_DISTRACTION_PACKAGES.has(a.packageName)).map((a) => a.packageName),
    [apps]
  );

  const lockSocialPreset = async () => {
    if (socialCandidates.length === 0) return;
    const merged = Array.from(new Set([...lockedApps, ...socialCandidates]));
    setLockedApps(merged);
    await AppBlockerBridge.setLockedApps(merged);
  };

  const handleRevokeAll = async () => {
    await AppBlockerBridge.revokeAllPasses();
    setTempPasses({});
  };

  const handleSaveKey = () => {
    setStoredGeminiApiKey(geminiKey);
    setKeySavedToast(true);
    setTimeout(() => setKeySavedToast(false), 2500);
  };

  const filteredApps = useMemo(() => {
    const q = searchQuery.toLowerCase().trim();
    return apps.filter((app) => {
      if (filterMode === 'locked' && !lockedApps.includes(app.packageName)) return false;
      if (filterMode === 'user' && app.isSystemApp && !lockedApps.includes(app.packageName)) return false;
      if (q && !app.appName.toLowerCase().includes(q) && !app.packageName.toLowerCase().includes(q)) {
        return false;
      }
      return true;
    });
  }, [apps, lockedApps, filterMode, searchQuery]);

  const activePassCount = Object.values(tempPasses).filter((until) => until > nowMs).length;
  const globalBreakEnd = Number(localStorage.getItem('timeBankEndTime')) || 0;
  const isGlobalBreakActive = globalBreakEnd > nowMs;
  const coreReady = !nativeAndroid || (permissions.accessibilityEnabled && permissions.overlayEnabled);

  const formatCountdown = (untilMs: number) => {
    const sec = Math.max(0, Math.floor((untilMs - nowMs) / 1000));
    const m = Math.floor(sec / 60);
    const s = sec % 60;
    return `${m}:${s.toString().padStart(2, '0')}`;
  };

  return (
    <div className="w-full max-w-4xl mx-auto space-y-6 p-4 pb-24 md:pb-8">
      {/* Header Hero Card */}
      <motion.div
        initial={{ opacity: 0, y: 16 }}
        animate={{ opacity: 1, y: 0 }}
        className="w-full rounded-[32px] bg-slate-950/70 border border-slate-800 backdrop-blur-2xl p-6 sm:p-8 relative overflow-hidden"
      >
        <div className="absolute -top-24 -right-24 w-56 h-56 bg-cyan-500/15 blur-[90px] rounded-full pointer-events-none" />
        <div className="flex flex-col sm:flex-row sm:items-center sm:justify-between gap-5 relative z-10">
          <div className="flex items-start gap-4">
            <div
              className={`w-14 h-14 rounded-2xl flex items-center justify-center border flex-shrink-0 ${
                blockerEnabled && coreReady
                  ? 'bg-cyan-500/15 border-cyan-500/30 text-cyan-400'
                  : 'bg-amber-500/15 border-amber-500/30 text-amber-400'
              }`}
            >
              {blockerEnabled && coreReady ? (
                <ShieldCheck className="w-7 h-7" />
              ) : (
                <ShieldAlert className="w-7 h-7" />
              )}
            </div>
            <div>
              <div className="flex items-center gap-2 flex-wrap">
                <h1 className="text-2xl font-black text-white tracking-tight">App Shield</h1>
                <span
                  className={`text-[10px] font-black uppercase tracking-widest px-2.5 py-1 rounded-full border ${
                    blockerEnabled
                      ? 'bg-emerald-500/15 text-emerald-400 border-emerald-500/25'
                      : 'bg-slate-800 text-slate-400 border-slate-700'
                  }`}
                >
                  {blockerEnabled ? 'Armed' : 'Paused'}
                </span>
              </div>
              <p className="text-sm text-slate-400 mt-1">
                Lock distracting apps behind your Vault balance &amp; Threshold-style AI Gatekeeper.
              </p>
              <div className="flex flex-wrap items-center gap-3 mt-3 text-xs text-slate-400">
                <span className="px-2.5 py-1 rounded-lg bg-slate-900 border border-slate-800">
                  <strong className="text-white">{lockedApps.length}</strong> apps locked
                </span>
                {blockedToday > 0 && (
                  <span className="px-2.5 py-1 rounded-lg bg-slate-900 border border-slate-800">
                    <strong className="text-cyan-400">{blockedToday}</strong> blocks today
                  </span>
                )}
                {isGlobalBreakActive && (
                  <span className="px-2.5 py-1 rounded-lg bg-emerald-950/60 border border-emerald-500/30 text-emerald-300 font-semibold">
                    Vault Break Active ({formatCountdown(globalBreakEnd)})
                  </span>
                )}
              </div>
            </div>
          </div>

          <div className="flex items-center gap-2.5 self-start sm:self-center">
            {(activePassCount > 0 || isGlobalBreakActive) && (
              <button
                onClick={handleRevokeAll}
                className="px-4 py-2.5 rounded-2xl bg-rose-500/15 hover:bg-rose-500/25 border border-rose-500/30 text-rose-300 text-xs font-black uppercase tracking-wider transition-colors"
              >
                Lock All Now
              </button>
            )}
            <button
              onClick={toggleMasterShield}
              className={`px-5 py-2.5 rounded-2xl text-xs font-black uppercase tracking-wider border transition-all ${
                blockerEnabled
                  ? 'bg-cyan-500 hover:bg-cyan-400 text-slate-950 border-cyan-400 shadow-lg shadow-cyan-500/20'
                  : 'bg-slate-800 hover:bg-slate-700 text-slate-200 border-slate-700'
              }`}
            >
              {blockerEnabled ? 'Shield ON' : 'Shield OFF'}
            </button>
          </div>
        </div>
      </motion.div>

      {/* Android Native Permissions Card */}
      {nativeAndroid ? (
        <div className="rounded-[28px] bg-slate-900/90 border border-slate-800 p-6 space-y-4">
          <div className="flex items-center justify-between gap-2">
            <div className="flex items-center gap-2.5">
              <Smartphone className="w-5 h-5 text-cyan-400" />
              <h2 className="text-sm font-black uppercase tracking-widest text-white">
                Android Lock Permissions
              </h2>
            </div>
            <button
              onClick={loadAll}
              className="text-xs text-slate-400 hover:text-white flex items-center gap-1.5 px-3 py-1.5 rounded-xl bg-slate-800/60"
            >
              <RefreshCw className="w-3.5 h-3.5" />
              Refresh
            </button>
          </div>

          <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
            {/* Accessibility */}
            <div className="p-4 rounded-2xl bg-slate-950/70 border border-slate-800 flex items-center justify-between gap-3">
              <div className="min-w-0">
                <p className="text-sm font-bold text-white flex items-center gap-1.5">
                  {permissions.accessibilityEnabled ? (
                    <CheckCircle2 className="w-4 h-4 text-emerald-400 flex-shrink-0" />
                  ) : (
                    <AlertCircle className="w-4 h-4 text-amber-400 flex-shrink-0" />
                  )}
                  App Launch Detector
                </p>
                <p className="text-xs text-slate-400 mt-0.5">
                  Accessibility Service to catch locked app opens.
                </p>
              </div>
              <button
                onClick={() => AppBlockerBridge.openAccessibilitySettings()}
                className={`px-3.5 py-2 rounded-xl text-xs font-bold flex-shrink-0 ${
                  permissions.accessibilityEnabled
                    ? 'bg-emerald-500/15 text-emerald-400 border border-emerald-500/20'
                    : 'bg-blue-600 hover:bg-blue-500 text-white'
                }`}
              >
                {permissions.accessibilityEnabled ? 'Active' : 'Enable'}
              </button>
            </div>

            {/* Overlay */}
            <div className="p-4 rounded-2xl bg-slate-950/70 border border-slate-800 flex items-center justify-between gap-3">
              <div className="min-w-0">
                <p className="text-sm font-bold text-white flex items-center gap-1.5">
                  {permissions.overlayEnabled ? (
                    <CheckCircle2 className="w-4 h-4 text-emerald-400 flex-shrink-0" />
                  ) : (
                    <AlertCircle className="w-4 h-4 text-amber-400 flex-shrink-0" />
                  )}
                  Instant Lock Screen
                </p>
                <p className="text-xs text-slate-400 mt-0.5">
                  Display over other apps to show Vault Shield.
                </p>
              </div>
              <button
                onClick={() => AppBlockerBridge.openOverlaySettings()}
                className={`px-3.5 py-2 rounded-xl text-xs font-bold flex-shrink-0 ${
                  permissions.overlayEnabled
                    ? 'bg-emerald-500/15 text-emerald-400 border border-emerald-500/20'
                    : 'bg-blue-600 hover:bg-blue-500 text-white'
                }`}
              >
                {permissions.overlayEnabled ? 'Active' : 'Enable'}
              </button>
            </div>

            {/* Usage Stats */}
            <div className="p-4 rounded-2xl bg-slate-950/70 border border-slate-800 flex items-center justify-between gap-3">
              <div className="min-w-0">
                <p className="text-sm font-bold text-white flex items-center gap-1.5">
                  {permissions.usageStatsEnabled ? (
                    <CheckCircle2 className="w-4 h-4 text-emerald-400 flex-shrink-0" />
                  ) : (
                    <Clock className="w-4 h-4 text-slate-400 flex-shrink-0" />
                  )}
                  Screen Time Insights
                </p>
                <p className="text-xs text-slate-400 mt-0.5">
                  Optional: view today&apos;s minutes per app &amp; auto-relock.
                </p>
              </div>
              <button
                onClick={() => AppBlockerBridge.openUsageStatsSettings()}
                className={`px-3.5 py-2 rounded-xl text-xs font-bold flex-shrink-0 ${
                  permissions.usageStatsEnabled
                    ? 'bg-emerald-500/15 text-emerald-400 border border-emerald-500/20'
                    : 'bg-slate-800 hover:bg-slate-700 text-slate-200'
                }`}
              >
                {permissions.usageStatsEnabled ? 'Active' : 'Allow'}
              </button>
            </div>

            {/* Notifications */}
            <div className="p-4 rounded-2xl bg-slate-950/70 border border-slate-800 flex items-center justify-between gap-3">
              <div className="min-w-0">
                <p className="text-sm font-bold text-white flex items-center gap-1.5">
                  {permissions.notificationsEnabled ? (
                    <CheckCircle2 className="w-4 h-4 text-emerald-400 flex-shrink-0" />
                  ) : (
                    <AlertCircle className="w-4 h-4 text-slate-400 flex-shrink-0" />
                  )}
                  Pass Countdown Timer
                </p>
                <p className="text-xs text-slate-400 mt-0.5">
                  Shows remaining unlock time &amp; auto-relocks.
                </p>
              </div>
              <button
                onClick={async () => {
                  await AppBlockerBridge.requestNotificationPermission();
                  const p = await AppBlockerBridge.getPermissionStatus();
                  setPermissions(p);
                }}
                className={`px-3.5 py-2 rounded-xl text-xs font-bold flex-shrink-0 ${
                  permissions.notificationsEnabled
                    ? 'bg-emerald-500/15 text-emerald-400 border border-emerald-500/20'
                    : 'bg-slate-800 hover:bg-slate-700 text-slate-200'
                }`}
              >
                {permissions.notificationsEnabled ? 'Active' : 'Allow'}
              </button>
            </div>

            {/* Battery Unrestricted (Critical for OnePlus / OxygenOS) */}
            <div className="p-4 rounded-2xl bg-slate-950/70 border border-slate-800 flex items-center justify-between gap-3 sm:col-span-2">
              <div className="min-w-0">
                <p className="text-sm font-bold text-white flex items-center gap-1.5">
                  {permissions.batteryOptimizationIgnored ? (
                    <CheckCircle2 className="w-4 h-4 text-emerald-400 flex-shrink-0" />
                  ) : (
                    <BatteryCharging className="w-4 h-4 text-amber-400 flex-shrink-0" />
                  )}
                  Unrestricted Background Battery (OnePlus / OxygenOS)
                </p>
                <p className="text-xs text-slate-400 mt-0.5">
                  Prevents OxygenOS from sleeping the Accessibility Shield or countdown timer in the background.
                </p>
              </div>
              <button
                onClick={() => AppBlockerBridge.openBatteryOptimizationSettings()}
                className={`px-3.5 py-2 rounded-xl text-xs font-bold flex-shrink-0 ${
                  permissions.batteryOptimizationIgnored
                    ? 'bg-emerald-500/15 text-emerald-400 border border-emerald-500/20'
                    : 'bg-amber-600 hover:bg-amber-500 text-white'
                }`}
              >
                {permissions.batteryOptimizationIgnored ? 'Unrestricted' : 'Allow'}
              </button>
            </div>
          </div>

          {(!permissions.accessibilityEnabled ||
            (permissions.deviceManufacturer || '').toLowerCase().includes('oneplus')) && (
            <div className="text-[11px] text-amber-200/90 bg-amber-950/30 border border-amber-500/20 rounded-xl px-3.5 py-2.5 leading-relaxed space-y-1">
              {!permissions.accessibilityEnabled && (
                <p>
                  <strong>Android 13+ Sideload Tip:</strong> If &ldquo;Drive OS App Shield&rdquo; is grayed out in Accessibility Settings, open <strong>Settings → Apps → Drive OS → ⋮ (top-right) → Allow restricted settings</strong>, then return and enable it.
                </p>
              )}
              {(permissions.deviceManufacturer || '').toLowerCase().includes('oneplus') && (
                <p>
                  <strong>OnePlus Tip:</strong> In Recents, tap <strong>⋮ → Lock</strong> on Drive OS and set <strong>App Info → Battery usage → Allow background activity</strong> so OxygenOS never stops your app blocker.
                </p>
              )}
            </div>
          )}

          <div className="flex flex-wrap gap-2 pt-1">
            <button
              onClick={() => AppBlockerBridge.testShield('com.instagram.android', 'Sample Shield Preview')}
              className="px-4 py-2 rounded-xl bg-slate-800 hover:bg-slate-700 text-xs font-bold text-cyan-300 flex items-center gap-1.5"
            >
              <Play className="w-3.5 h-3.5" />
              Preview Native Shield Screen
            </button>
            {setActiveView && (
              <button
                onClick={() => setActiveView('vault')}
                className="px-4 py-2 rounded-xl bg-slate-800 hover:bg-slate-700 text-xs font-bold text-emerald-300 flex items-center gap-1.5"
              >
                <Layers className="w-3.5 h-3.5" />
                Open Vault Time Bank
              </button>
            )}
          </div>
        </div>
      ) : (
        <div className="rounded-[24px] bg-blue-950/25 border border-blue-500/25 p-4 flex items-start gap-3">
          <Smartphone className="w-5 h-5 text-blue-400 flex-shrink-0 mt-0.5" />
          <div className="text-xs text-slate-300 leading-relaxed">
            <strong className="text-white">Web Preview Mode:</strong> Browser tabs cannot lock other phone apps directly. Select your apps and test the <strong>AI Gatekeeper</strong> here — install the compiled <strong>Drive OS Android APK</strong> on your phone to enforce real OS-level app blocking.
          </div>
        </div>
      )}

      {/* AI Gatekeeper Settings */}
      <div className="rounded-[28px] bg-slate-900/90 border border-slate-800 p-6 space-y-4">
        <div className="flex flex-col sm:flex-row sm:items-center sm:justify-between gap-3">
          <div className="flex items-center gap-2.5">
            <Bot className="w-5 h-5 text-blue-400" />
            <div>
              <h2 className="text-sm font-black uppercase tracking-widest text-white">
                AI Gatekeeper Strictness
              </h2>
              <p className="text-xs text-slate-400">
                Controls how hard it is to convince the AI when Vault time is low or you tap Ask Gatekeeper.
              </p>
            </div>
          </div>

          <button
            onClick={() => setShowKeyInput(!showKeyInput)}
            className="self-start sm:self-auto px-3 py-1.5 rounded-xl bg-slate-800 hover:bg-slate-700 text-xs font-bold text-slate-300 flex items-center gap-1.5"
          >
            <KeyRound className="w-3.5 h-3.5 text-cyan-400" />
            {geminiKey ? 'Gemini Key Set' : 'Add Gemini Key'}
          </button>
        </div>

        <div className="grid grid-cols-3 gap-2">
          {([
            { id: 'strict', label: 'Strict', desc: 'Blocks impulse opens' },
            { id: 'balanced', label: 'Balanced', desc: 'Challenges weak reasons' },
            { id: 'gentle', label: 'Gentle', desc: 'Mindful check-in' }
          ] as const).map((item) => (
            <button
              key={item.id}
              onClick={() => handleStrictnessChange(item.id)}
              className={`p-3 rounded-2xl border text-left transition-all ${
                strictness === item.id
                  ? 'bg-blue-600/20 border-blue-500/50 text-white'
                  : 'bg-slate-950/60 border-slate-800 text-slate-400 hover:text-slate-200'
              }`}
            >
              <div className="text-xs font-black uppercase tracking-wider">{item.label}</div>
              <div className="text-[11px] opacity-75 mt-0.5">{item.desc}</div>
            </button>
          ))}
        </div>

        {showKeyInput && (
          <div className="pt-2 border-t border-slate-800 space-y-2">
            <label className="block text-[11px] text-slate-400">
              Optional Gemini API Key (stored locally on your device so AI Gatekeeper works directly inside the Android APK):
            </label>
            <div className="flex gap-2">
              <input
                type="password"
                value={geminiKey}
                onChange={(e) => setGeminiKey(e.target.value)}
                placeholder="AIza..."
                className="flex-1 bg-slate-950 border border-slate-800 rounded-xl px-3.5 py-2 text-xs text-white focus:outline-none focus:border-cyan-500/50"
              />
              <button
                onClick={handleSaveKey}
                className="px-4 py-2 rounded-xl bg-cyan-600 hover:bg-cyan-500 text-white text-xs font-bold"
              >
                {keySavedToast ? 'Saved!' : 'Save'}
              </button>
            </div>
          </div>
        )}
      </div>

      {/* App Picker */}
      <div className="rounded-[28px] bg-slate-900/90 border border-slate-800 p-6 space-y-4">
        <div className="flex flex-col sm:flex-row sm:items-center sm:justify-between gap-3">
          <div>
            <h2 className="text-sm font-black uppercase tracking-widest text-white">
              Select Apps to Lock
            </h2>
            <p className="text-xs text-slate-400">
              Toggle any app below. Opening it will require Vault minutes or AI Gatekeeper approval.
            </p>
          </div>
          <div className="flex flex-wrap items-center gap-2 self-start">
            {socialCandidates.length > 0 && (
              <button
                onClick={lockSocialPreset}
                className="px-3 py-1.5 rounded-xl bg-cyan-500/15 hover:bg-cyan-500/25 border border-cyan-500/30 text-cyan-300 text-xs font-bold flex items-center gap-1.5 transition-colors"
              >
                <Shield className="w-3.5 h-3.5" />
                Lock Social ({socialCandidates.length})
              </button>
            )}
            <div className="flex items-center gap-1.5 bg-slate-950 p-1 rounded-xl border border-slate-800">
              {([
                { id: 'user', label: 'Apps' },
                { id: 'locked', label: `Locked (${lockedApps.length})` },
                { id: 'all', label: 'All' }
              ] as const).map((tab) => (
                <button
                  key={tab.id}
                  onClick={() => setFilterMode(tab.id)}
                  className={`px-3 py-1.5 rounded-lg text-xs font-bold transition-colors ${
                    filterMode === tab.id ? 'bg-blue-600 text-white' : 'text-slate-400 hover:text-white'
                  }`}
                >
                  {tab.label}
                </button>
              ))}
            </div>
          </div>
        </div>

        {/* Search */}
        <div className="relative">
          <Search className="w-4 h-4 text-slate-500 absolute left-4 top-1/2 -translate-y-1/2" />
          <input
            type="text"
            value={searchQuery}
            onChange={(e) => setSearchQuery(e.target.value)}
            placeholder="Search installed apps (Instagram, YouTube, Games...)"
            className="w-full bg-slate-950 border border-slate-800 focus:border-cyan-500/50 rounded-2xl pl-11 pr-4 py-3 text-sm text-white placeholder-slate-500 focus:outline-none"
          />
        </div>

        {loadingApps ? (
          <div className="py-12 text-center text-sm text-slate-400 flex flex-col items-center gap-2">
            <Sparkles className="w-5 h-5 text-cyan-400 animate-spin" />
            <span>Loading installed apps...</span>
          </div>
        ) : filteredApps.length === 0 ? (
          <div className="py-10 text-center text-sm text-slate-500">
            No matching apps found.
          </div>
        ) : (
          <div className="grid grid-cols-1 sm:grid-cols-2 gap-3 max-h-[520px] overflow-y-auto pr-1">
            {filteredApps.map((app) => {
              const isLocked = lockedApps.includes(app.packageName);
              const passUntil = tempPasses[app.packageName];
              const hasActivePass = typeof passUntil === 'number' && passUntil > nowMs;

              return (
                <div
                  key={app.packageName}
                  className={`p-3.5 rounded-2xl border transition-all flex items-center justify-between gap-3 ${
                    isLocked
                      ? 'bg-cyan-950/20 border-cyan-500/35'
                      : 'bg-slate-950/60 border-slate-800/80 hover:border-slate-700'
                  }`}
                >
                  <div className="flex items-center gap-3 min-w-0">
                    {app.iconBase64 ? (
                      <img
                        src={app.iconBase64}
                        alt={app.appName}
                        className="w-10 h-10 rounded-xl flex-shrink-0 object-cover bg-slate-900"
                      />
                    ) : (
                      <div className="w-10 h-10 rounded-xl bg-slate-800 flex items-center justify-center text-sm font-black text-cyan-400 flex-shrink-0">
                        {app.appName.slice(0, 2).toUpperCase()}
                      </div>
                    )}
                    <div className="min-w-0">
                      <p className="text-sm font-bold text-white truncate">{app.appName}</p>
                      <div className="flex items-center gap-2 text-[11px] text-slate-400">
                        {typeof app.todayMinutes === 'number' && app.todayMinutes > 0 && (
                          <span>{app.todayMinutes}m today</span>
                        )}
                        {hasActivePass && (
                          <span className="text-emerald-400 font-bold">
                            • Pass {formatCountdown(passUntil)}
                          </span>
                        )}
                        {!app.todayMinutes && !hasActivePass && (
                          <span className="truncate opacity-70">{app.packageName}</span>
                        )}
                      </div>
                    </div>
                  </div>

                  <div className="flex items-center gap-2 flex-shrink-0">
                    {isLocked && (
                      <button
                        onClick={() => onOpenGatekeeper(app.packageName, app.appName)}
                        title="Open AI Gatekeeper for this app"
                        className="p-2 rounded-xl bg-blue-600/20 hover:bg-blue-600/35 border border-blue-500/30 text-blue-300 transition-colors"
                      >
                        <Bot className="w-4 h-4" />
                      </button>
                    )}
                    <button
                      onClick={() => toggleAppLock(app.packageName)}
                      className={`px-3 py-2 rounded-xl text-xs font-black uppercase tracking-wider flex items-center gap-1.5 transition-all ${
                        isLocked
                          ? 'bg-cyan-500 text-slate-950 hover:bg-cyan-400'
                          : 'bg-slate-800 text-slate-300 hover:bg-slate-700'
                      }`}
                    >
                      {isLocked ? (
                        <>
                          <Lock className="w-3.5 h-3.5" />
                          <span>Locked</span>
                        </>
                      ) : (
                        <>
                          <Unlock className="w-3.5 h-3.5" />
                          <span>Lock</span>
                        </>
                      )}
                    </button>
                  </div>
                </div>
              );
            })}
          </div>
        )}
      </div>
    </div>
  );
};
