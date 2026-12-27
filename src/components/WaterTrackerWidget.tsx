import React, { useEffect, useState } from 'react';
import { Check, Droplets, Minus, Plus } from 'lucide-react';
import { toLocalDateStr } from '../lib/dateUtils';

const STORAGE_KEY = 'drive_water_tracker';
const CUP_OPTIONS = [8, 10, 12];
const ML_PER_CUP = 250;

interface WaterState {
  date: string;
  cups: number;
  goalCups: number;
}

const readTodayWaterState = (): WaterState => {
  const today = toLocalDateStr(new Date());
  try {
    const raw = localStorage.getItem(STORAGE_KEY);
    if (raw) {
      const parsed = JSON.parse(raw);
      const goalCups =
        typeof parsed?.goalCups === 'number' && parsed.goalCups >= 4 && parsed.goalCups <= 20
          ? parsed.goalCups
          : 8;
      if (parsed?.date === today && typeof parsed?.cups === 'number' && parsed.cups >= 0) {
        return { date: today, cups: parsed.cups, goalCups };
      }
      return { date: today, cups: 0, goalCups };
    }
  } catch {}
  return { date: today, cups: 0, goalCups: 8 };
};

export const WaterTrackerWidget: React.FC = () => {
  const [water, setWater] = useState<WaterState>(() => readTodayWaterState());

  useEffect(() => {
    try {
      localStorage.setItem(STORAGE_KEY, JSON.stringify(water));
    } catch {}
  }, [water]);

  const addCup = () => {
    const today = toLocalDateStr(new Date());
    setWater((prev) => ({
      ...prev,
      date: today,
      cups: (prev.date === today ? prev.cups : 0) + 1,
    }));
  };

  const removeCup = () => {
    const today = toLocalDateStr(new Date());
    setWater((prev) => ({
      ...prev,
      date: today,
      cups: Math.max(0, (prev.date === today ? prev.cups : 0) - 1),
    }));
  };

  const cycleGoal = () => {
    setWater((prev) => {
      const idx = CUP_OPTIONS.indexOf(prev.goalCups);
      const nextGoal = CUP_OPTIONS[(idx + 1) % CUP_OPTIONS.length];
      return { ...prev, goalCups: nextGoal };
    });
  };

  const litersNow = ((water.cups * ML_PER_CUP) / 1000).toFixed(2).replace(/\.00$/, '.0');
  const litersGoal = ((water.goalCups * ML_PER_CUP) / 1000).toFixed(1);
  const pct = Math.min(100, Math.round((water.cups / Math.max(1, water.goalCups)) * 100));
  const targetHit = water.cups >= water.goalCups;

  return (
    <div className="glass-card px-4 py-3 sm:px-5 sm:py-3.5 border border-cyan-500/20 flex items-center justify-between gap-3">
      <div className="flex items-center gap-3 min-w-0 flex-1">
        <div
          className={`w-9 h-9 rounded-xl flex items-center justify-center shrink-0 border ${
            targetHit
              ? 'bg-emerald-500/20 border-emerald-400/40 text-emerald-300'
              : 'bg-cyan-500/15 border-cyan-400/30 text-cyan-300'
          }`}
        >
          {targetHit ? <Check className="w-4 h-4" /> : <Droplets className="w-4 h-4" />}
        </div>

        <div className="min-w-0 flex-1">
          <div className="flex items-center justify-between gap-2 text-xs">
            <span className="font-bold uppercase tracking-wider text-slate-200 flex items-center gap-1.5">
              <span>Water</span>
              {targetHit && (
                <span className="text-[10px] font-black text-emerald-300 bg-emerald-500/15 border border-emerald-400/30 px-1.5 py-0.5 rounded-full">
                  Done
                </span>
              )}
            </span>
            <button
              type="button"
              onClick={cycleGoal}
              title="Tap to cycle daily target (2.0L / 2.5L / 3.0L)"
              className="text-[11px] font-mono text-cyan-300 hover:text-white transition-colors shrink-0"
            >
              {water.cups}/{water.goalCups} · {litersNow}/{litersGoal}L
            </button>
          </div>

          <div className="mt-1.5 h-1.5 w-full rounded-full bg-white/10 overflow-hidden">
            <div
              className={`h-full rounded-full transition-[width] duration-200 ${
                targetHit
                  ? 'bg-gradient-to-r from-emerald-400 to-cyan-400'
                  : 'bg-gradient-to-r from-cyan-400 to-blue-500'
              }`}
              style={{ width: `${pct}%` }}
            />
          </div>
        </div>
      </div>

      <div className="flex items-center gap-1.5 shrink-0">
        <button
          type="button"
          onClick={removeCup}
          disabled={water.cups === 0}
          aria-label="Remove one glass of water"
          className="w-8 h-8 rounded-xl bg-white/[0.06] hover:bg-white/10 disabled:opacity-35 border border-white/10 flex items-center justify-center text-slate-200 transition-colors"
        >
          <Minus className="w-3.5 h-3.5" />
        </button>
        <button
          type="button"
          onClick={addCup}
          aria-label="Add 250ml water"
          className="h-8 px-2.5 rounded-xl bg-cyan-500/20 hover:bg-cyan-500/30 border border-cyan-400/40 flex items-center gap-1 text-xs font-bold text-cyan-200 transition-colors"
        >
          <Plus className="w-3.5 h-3.5" />
          <span>250ml</span>
        </button>
      </div>
    </div>
  );
};
