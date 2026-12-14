import React, { useEffect, useState } from 'react';
import {
  Activity,
  BookOpen,
  CalendarClock,
  Clock,
  Moon,
  Plus,
  Sparkles,
  Trash2,
  Utensils,
  X,
} from 'lucide-react';
import type { DataScreenTimeMsg, KidsloxScheduleItem } from '../types/sentinel';

export type TimeInnerSection = 'limit' | 'schedules' | 'rhythm';

interface KidsloxTimeTabProps {
  screenTime: DataScreenTimeMsg | null;
  activeSection?: TimeInnerSection;
  onChangeSection?: (section: TimeInnerSection) => void;
  onUpdateAdvanced: (opts: {
    globalDailyLimitMinutes?: number;
    globalDailyBonusDelta?: number;
    schedules?: KidsloxScheduleItem[];
  }) => Promise<void>;
}

const DAY_LABELS = [
  { bit: 1, short: 'L' },
  { bit: 2, short: 'M' },
  { bit: 4, short: 'M' },
  { bit: 8, short: 'J' },
  { bit: 16, short: 'V' },
  { bit: 32, short: 'S' },
  { bit: 64, short: 'D' },
];

function minToTimeStr(min: number): string {
  const clamped = Math.max(0, Math.min(1439, min));
  const h = Math.floor(clamped / 60);
  const m = clamped % 60;
  return `${h.toString().padStart(2, '0')}:${m.toString().padStart(2, '0')}`;
}

function timeStrToMin(val: string, fallback: number): number {
  const [hStr, mStr] = val.split(':');
  const h = Number.parseInt(hStr || '', 10);
  const m = Number.parseInt(mStr || '', 10);
  if (!Number.isFinite(h) || !Number.isFinite(m)) return fallback;
  return Math.max(0, Math.min(1439, h * 60 + m));
}

function formatDaysShort(mask: number): string {
  if (mask === 127) return 'Tous les jours';
  if (mask === 31) return 'Lun – Ven';
  if (mask === 96) return 'Sam – Dim';
  return DAY_LABELS.filter((d) => (mask & d.bit) !== 0)
    .map((d) => d.short)
    .join(' · ');
}

function formatDuration(totalSec: number): string {
  const s = Math.max(0, Math.floor(totalSec));
  const h = Math.floor(s / 3600);
  const m = Math.floor((s % 3600) / 60);
  if (h > 0) return `${h}h ${m.toString().padStart(2, '0')}m`;
  if (m > 0) return `${m} min`;
  return s > 0 ? '< 1 min' : '0 min';
}

const SCHEDULE_PRESETS: Array<{
  name: string;
  startMin: number;
  endMin: number;
  daysMask: number;
  Icon: typeof Moon;
}> = [
  { name: 'Heure du coucher', startMin: 21 * 60 + 30, endMin: 7 * 60, daysMask: 127, Icon: Moon },
  { name: 'Temps d’école', startMin: 8 * 60 + 30, endMin: 16 * 60 + 30, daysMask: 31, Icon: BookOpen },
  { name: 'Devoirs', startMin: 17 * 60, endMin: 18 * 60 + 30, daysMask: 31, Icon: Sparkles },
  { name: 'Repas en famille', startMin: 19 * 60 + 30, endMin: 20 * 60 + 30, daysMask: 127, Icon: Utensils },
];

export const KidsloxTimeTab: React.FC<KidsloxTimeTabProps> = ({
  screenTime,
  activeSection = 'limit',
  onChangeSection,
  onUpdateAdvanced,
}) => {
  const [section, setSection] = useState<TimeInnerSection>(activeSection);
  const [adding, setAdding] = useState(false);
  const [newName, setNewName] = useState('');
  const [newStart, setNewStart] = useState('21:30');
  const [newEnd, setNewEnd] = useState('07:00');
  const [newDaysMask, setNewDaysMask] = useState(127);
  const [selectedHour, setSelectedHour] = useState<number | null>(null);

  useEffect(() => {
    setSection(activeSection);
  }, [activeSection]);

  const switchSection = (next: TimeInnerSection) => {
    setSection(next);
    onChangeSection?.(next);
  };

  const schedules = screenTime?.schedules ?? [];
  const activeScheduleName = screenTime?.activeScheduleName ?? null;
  const globalDailyLimit = screenTime?.globalDailyLimitMinutes ?? 0;
  const globalDailyBonus = screenTime?.globalDailyBonusMinutes ?? 0;
  const globalDailyEffective =
    screenTime?.globalDailyEffectiveMinutes ??
    (globalDailyLimit > 0 ? Math.max(5, globalDailyLimit + globalDailyBonus) : 0);
  const usedTodayMin = Math.floor((screenTime?.totalScreenTimeSec ?? 0) / 60);
  const capPct =
    globalDailyEffective > 0
      ? Math.min(100, Math.round((usedTodayMin / globalDailyEffective) * 100))
      : 0;

  const unlockMetrics = screenTime?.unlockMetrics;
  const hourlyTimeline = screenTime?.hourlyTimeline ?? [];
  const weeklyTrends = screenTime?.weeklyTrends;
  const activeHourSlot =
    selectedHour !== null ? hourlyTimeline.find((h) => h.hour === selectedHour) ?? null : null;

  const saveSchedules = (next: KidsloxScheduleItem[]) => {
    void onUpdateAdvanced({ schedules: next });
  };

  const handleToggleSchedule = (id: string) => {
    saveSchedules(schedules.map((s) => (s.id === id ? { ...s, enabled: !s.enabled } : s)));
  };

  const handleDeleteSchedule = (id: string) => {
    saveSchedules(schedules.filter((s) => s.id !== id));
  };

  const handleAddPreset = (preset: (typeof SCHEDULE_PRESETS)[number]) => {
    const exists = schedules.some((s) => s.name.toLowerCase() === preset.name.toLowerCase());
    if (exists) {
      saveSchedules(
        schedules.map((s) =>
          s.name.toLowerCase() === preset.name.toLowerCase() ? { ...s, enabled: true } : s
        )
      );
      return;
    }
    const item: KidsloxScheduleItem = {
      id: `sch_${Date.now()}_${Math.random().toString(36).slice(2, 6)}`,
      name: preset.name,
      mode: 'locked',
      startMin: preset.startMin,
      endMin: preset.endMin,
      daysMask: preset.daysMask,
      enabled: true,
    };
    saveSchedules([...schedules, item]);
  };

  const handleCreateCustom = (e: React.FormEvent) => {
    e.preventDefault();
    const cleanName = newName.trim() || 'Planning verrouillé';
    const item: KidsloxScheduleItem = {
      id: `sch_${Date.now()}_${Math.random().toString(36).slice(2, 6)}`,
      name: cleanName,
      mode: 'locked',
      startMin: timeStrToMin(newStart, 21 * 60 + 30),
      endMin: timeStrToMin(newEnd, 7 * 60),
      daysMask: newDaysMask || 127,
      enabled: true,
    };
    saveSchedules([...schedules, item]);
    setNewName('');
    setAdding(false);
  };

  return (
    <div className="space-y-3.5">
      {/* Focused Sub-Menu: Limite & 7j | Plannings | Rythme 24h */}
      <div className="flex flex-wrap items-center gap-1.5">
        {[
          { id: 'limit' as const, label: 'Limite & 7j', Icon: Clock },
          {
            id: 'schedules' as const,
            label: `Plannings${schedules.length > 0 ? ` (${schedules.length})` : ''}`,
            Icon: CalendarClock,
          },
          { id: 'rhythm' as const, label: 'Rythme 24h', Icon: Activity },
        ].map(({ id, label, Icon }) => (
          <button
            key={id}
            type="button"
            onClick={() => switchSection(id)}
            className={`inline-flex items-center gap-1.5 rounded-xl border px-3 py-1.5 text-xs font-semibold transition ${
              section === id
                ? 'border-blue-600 bg-blue-600 text-white sc-solid-white shadow-xs'
                : 'border-gray-200 bg-white text-gray-700 hover:bg-gray-50 dark:border-white/[0.08] dark:bg-[#131720] dark:text-gray-300'
            }`}
          >
            <Icon className="h-3.5 w-3.5 shrink-0" />
            <span>{label}</span>
          </button>
        ))}
      </div>

      {/* ==================== CARD 1: DAILY LIMIT & REWARDS ==================== */}
      {section === 'limit' && (
      <div className="sc-card space-y-4 p-4">
        <div className="flex items-center justify-between gap-2">
          <div className="flex items-center gap-2.5">
            <div className="flex h-9 w-9 shrink-0 items-center justify-center rounded-xl bg-blue-50 text-blue-600 dark:bg-blue-500/15 dark:text-blue-400">
              <Clock className="h-4.5 w-4.5" />
            </div>
            <div>
              <h2 className="text-sm font-semibold text-gray-900 dark:text-white">
                Limite quotidienne
              </h2>
              <p className="sc-tabular text-xs text-gray-500 dark:text-gray-400">
                Aujourd’hui : {formatDuration(screenTime?.totalScreenTimeSec ?? 0)}
                {globalDailyEffective > 0 ? ` / ${globalDailyEffective} min` : ' · Illimité'}
              </p>
            </div>
          </div>
          {globalDailyEffective > 0 && (
            <span className="sc-tabular rounded-lg bg-blue-50 px-2.5 py-1 text-xs font-bold text-blue-700 dark:bg-blue-500/15 dark:text-blue-300">
              {capPct}%
            </span>
          )}
        </div>

        {/* Daily Limit Presets */}
        <div className="sc-segment grid-cols-6">
          {[
            { min: 0, label: 'Libre' },
            { min: 30, label: '30m' },
            { min: 60, label: '1h' },
            { min: 120, label: '2h' },
            { min: 180, label: '3h' },
            { min: 240, label: '4h' },
          ].map((opt) => (
            <button
              key={opt.min}
              type="button"
              onClick={() => void onUpdateAdvanced({ globalDailyLimitMinutes: opt.min })}
              className={`rounded-lg py-2 text-xs font-semibold transition ${
                globalDailyLimit === opt.min
                  ? 'bg-white text-gray-900 shadow-sm dark:bg-[#232a38] dark:text-white'
                  : 'text-gray-500 dark:text-gray-400'
              }`}
            >
              {opt.label}
            </button>
          ))}
        </div>

        {globalDailyLimit > 0 && (
          <div className="space-y-2">
            <div className="h-2 w-full overflow-hidden rounded-full bg-gray-100 dark:bg-white/10">
              <div
                className={`h-full rounded-full transition-all duration-300 ${
                  capPct >= 100 ? 'bg-rose-600' : capPct >= 80 ? 'bg-amber-500' : 'bg-blue-600'
                }`}
                style={{ width: `${Math.max(4, capPct)}%` }}
              />
            </div>

            {/* Instant Rewards / Bonus Time */}
            <div className="flex flex-wrap items-center justify-between gap-2 pt-1">
              <span className="text-[11px] font-medium text-gray-500 dark:text-gray-400">
                Ajustement du jour
                {globalDailyBonus !== 0
                  ? ` (${globalDailyBonus > 0 ? `+${globalDailyBonus}` : globalDailyBonus} min)`
                  : ''}
              </span>
              <div className="flex items-center gap-1.5">
                {[-15, 15, 30, 60].map((d) => (
                  <button
                    key={d}
                    type="button"
                    onClick={() => void onUpdateAdvanced({ globalDailyBonusDelta: d })}
                    className={`sc-tabular rounded-lg border px-2.5 py-1 text-xs font-semibold transition ${
                      d < 0
                        ? 'border-rose-200 bg-rose-50 text-rose-700 hover:bg-rose-100 dark:border-rose-500/30 dark:bg-rose-500/10 dark:text-rose-300'
                        : 'border-emerald-200 bg-emerald-50 text-emerald-700 hover:bg-emerald-100 dark:border-emerald-500/30 dark:bg-emerald-500/10 dark:text-emerald-300'
                    }`}
                  >
                    {d > 0 ? `+${d}m` : `${d}m`}
                  </button>
                ))}
              </div>
            </div>
          </div>
        )}

        {/* 7-Day Activity Chart */}
        {screenTime?.weeklyHistory && screenTime.weeklyHistory.length > 0 && (
          <div className="border-t border-gray-100 pt-3.5 dark:border-white/[0.06]">
            <div className="mb-2.5 flex items-center justify-between text-[11px] font-semibold uppercase tracking-wider text-gray-400">
              <span>Activité sur 7 jours</span>
              {weeklyTrends && weeklyTrends.avgDailyMinutesThisWeek > 0 && (
                <span className="sc-tabular normal-case font-medium text-gray-500 dark:text-gray-400">
                  Moy. {weeklyTrends.avgDailyMinutesThisWeek} min/j
                </span>
              )}
            </div>
            <div className="grid grid-cols-7 items-end gap-1.5">
              {(() => {
                const maxSec = Math.max(1800, ...screenTime.weeklyHistory.map((d) => d.totalSeconds));
                return screenTime.weeklyHistory.map((day) => {
                  const pct = Math.max(8, Math.round((day.totalSeconds / maxSec) * 100));
                  return (
                    <div key={day.dateKey} className="flex flex-col items-center gap-1">
                      <span className="sc-tabular text-[10px] text-gray-500">
                        {day.totalSeconds >= 3600
                          ? `${(day.totalSeconds / 3600).toFixed(1)}h`
                          : `${Math.round(day.totalSeconds / 60)}m`}
                      </span>
                      <div className="flex h-14 w-full items-end rounded-md bg-gray-100 p-0.5 dark:bg-white/[0.05]">
                        <div
                          className={`w-full rounded ${
                            day.isToday ? 'bg-blue-600' : 'bg-gray-300 dark:bg-gray-600'
                          }`}
                          style={{ height: `${pct}%` }}
                        />
                      </div>
                      <span
                        className={`text-[10px] ${
                          day.isToday ? 'font-semibold text-gray-900 dark:text-white' : 'text-gray-500'
                        }`}
                      >
                        {day.dayLabel}
                      </span>
                    </div>
                  );
                });
              })()}
            </div>
          </div>
        )}
      </div>
      )}

      {/* ==================== CARD 2: PICKUPS & HOURLY RHYTHM (0H-23H) ==================== */}
      {section === 'rhythm' && (unlockMetrics || hourlyTimeline.length > 0 ? (
        <div className="sc-card space-y-3.5 p-4">
          <div className="flex items-center justify-between gap-2">
            <div className="flex items-center gap-2.5">
              <div className="flex h-9 w-9 shrink-0 items-center justify-center rounded-xl bg-slate-100 text-slate-700 dark:bg-white/[0.06] dark:text-slate-300">
                <Activity className="h-4.5 w-4.5" />
              </div>
              <div>
                <h2 className="text-sm font-semibold text-gray-900 dark:text-white">
                  Déverrouillages & rythme horaire
                </h2>
                <p className="text-xs text-gray-500 dark:text-gray-400">
                  Touchez une heure pour voir les applications utilisées
                </p>
              </div>
            </div>

            {unlockMetrics?.compulsionLabel && (
              <span className="rounded-lg bg-gray-100 px-2.5 py-1 text-[11px] font-semibold text-gray-700 dark:bg-white/[0.06] dark:text-gray-300">
                {unlockMetrics.compulsionLabel}
              </span>
            )}
          </div>

          {unlockMetrics && (
            <div className="grid grid-cols-3 gap-2 text-center">
              <div className="rounded-xl border border-gray-100 bg-gray-50/80 px-2 py-2 dark:border-white/[0.06] dark:bg-white/[0.03]">
                <div className="sc-tabular text-xs font-bold text-gray-900 dark:text-white">
                  {unlockMetrics.unlocksToday}
                </div>
                <div className="text-[10px] text-gray-500">Déverrouillages</div>
              </div>
              <div className="rounded-xl border border-gray-100 bg-gray-50/80 px-2 py-2 dark:border-white/[0.06] dark:bg-white/[0.03]">
                <div className="sc-tabular text-xs font-bold text-gray-900 dark:text-white">
                  {formatDuration(unlockMetrics.avgSessionSeconds)}
                </div>
                <div className="text-[10px] text-gray-500">Session moy.</div>
              </div>
              <div className="rounded-xl border border-gray-100 bg-gray-50/80 px-2 py-2 dark:border-white/[0.06] dark:bg-white/[0.03]">
                <div className="sc-tabular text-xs font-bold text-gray-900 dark:text-white">
                  {unlockMetrics.firstUnlockTs > 0
                    ? new Date(unlockMetrics.firstUnlockTs).toLocaleTimeString('fr-FR', {
                        hour: '2-digit',
                        minute: '2-digit',
                      })
                    : '—'}
                </div>
                <div className="text-[10px] text-gray-500">1er réveil</div>
              </div>
            </div>
          )}

          {hourlyTimeline.length === 24 && (
            <div className="space-y-2">
              <div className="grid grid-cols-24 items-end gap-0.5" style={{ gridTemplateColumns: 'repeat(24, minmax(0, 1fr))' }}>
                {(() => {
                  const maxHourSec = Math.max(600, ...hourlyTimeline.map((h) => h.totalSeconds));
                  return hourlyTimeline.map((slot) => {
                    const pct =
                      slot.totalSeconds > 0
                        ? Math.max(12, Math.round((slot.totalSeconds / maxHourSec) * 100))
                        : 6;
                    const isSelected = selectedHour === slot.hour;
                    return (
                      <button
                        key={slot.hour}
                        type="button"
                        onClick={() =>
                          setSelectedHour((prev) => (prev === slot.hour ? null : slot.hour))
                        }
                        className="group flex flex-col items-center gap-1 focus:outline-none"
                        title={`${slot.hour}h : ${formatDuration(slot.totalSeconds)}`}
                      >
                        <div className="flex h-12 w-full items-end rounded bg-gray-100 p-[1px] dark:bg-white/[0.05]">
                          <div
                            className={`w-full rounded-sm transition ${
                              isSelected
                                ? 'bg-blue-600'
                                : slot.totalSeconds === 0
                                  ? 'bg-transparent'
                                  : slot.isNight
                                    ? 'bg-amber-500'
                                    : 'bg-blue-500/75 group-hover:bg-blue-600'
                            }`}
                            style={{ height: `${pct}%` }}
                          />
                        </div>
                      </button>
                    );
                  });
                })()}
              </div>
              <div className="flex justify-between text-[10px] text-gray-400 sc-tabular">
                <span>00h</span>
                <span>06h</span>
                <span>12h</span>
                <span>18h</span>
                <span>23h</span>
              </div>

              {activeHourSlot && (
                <div className="rounded-xl border border-gray-200 bg-gray-50/80 px-3 py-2 text-xs dark:border-white/[0.08] dark:bg-white/[0.03]">
                  <div className="flex items-center justify-between font-semibold text-gray-900 dark:text-white">
                    <span>
                      Créneau {activeHourSlot.hour.toString().padStart(2, '0')}h00 –{' '}
                      {activeHourSlot.hour.toString().padStart(2, '0')}h59
                    </span>
                    <span className="sc-tabular text-blue-600 dark:text-blue-400">
                      {formatDuration(activeHourSlot.totalSeconds)} · {activeHourSlot.unlocks}{' '}
                      dév.
                    </span>
                  </div>
                  {activeHourSlot.topApps.length > 0 ? (
                    <div className="mt-1 flex flex-wrap gap-1.5 text-[11px] text-gray-600 dark:text-gray-300">
                      {activeHourSlot.topApps.map((a) => (
                        <span
                          key={a.packageName}
                          className="rounded-md border border-gray-200 bg-white px-2 py-0.5 dark:border-white/10 dark:bg-[#131720]"
                        >
                          {a.appName} ({formatDuration(a.seconds)})
                        </span>
                      ))}
                    </div>
                  ) : (
                    <p className="mt-0.5 text-[11px] text-gray-500">Aucune activité sur ce créneau.</p>
                  )}
                </div>
              )}
            </div>
          )}
        </div>
      ) : (
        <div className="sc-card p-6 text-center text-xs text-gray-500 dark:text-gray-400">
          Les statistiques horaires et déverrouillages s’afficheront dès réception des données de l’appareil.
        </div>
      ))}

      {/* ==================== CARD 3: SCHEDULES (PLANNINGS HORAIRES) ==================== */}
      {section === 'schedules' && (
      <div className="sc-card space-y-3.5 p-4">
        <div className="flex items-center justify-between gap-2">
          <div className="flex items-center gap-2.5">
            <div className="flex h-9 w-9 shrink-0 items-center justify-center rounded-xl bg-blue-50 text-blue-600 dark:bg-blue-500/15 dark:text-blue-400">
              <CalendarClock className="h-4.5 w-4.5" />
            </div>
            <div>
              <h2 className="text-sm font-semibold text-gray-900 dark:text-white">
                Plannings horaires ({schedules.length})
              </h2>
              <p className="text-xs text-gray-500 dark:text-gray-400">
                Verrouillage automatique aux heures définies
              </p>
            </div>
          </div>

          <button
            type="button"
            onClick={() => setAdding((v) => !v)}
            className="inline-flex shrink-0 items-center gap-1 rounded-xl bg-blue-600 px-3 py-2 text-xs font-semibold text-white sc-solid-white transition hover:bg-blue-700"
          >
            {adding ? <X className="h-3.5 w-3.5" /> : <Plus className="h-3.5 w-3.5" />}
            <span>{adding ? 'Fermer' : 'Ajouter'}</span>
          </button>
        </div>

        {/* 1-Tap Quick Presets */}
        <div className="grid grid-cols-2 gap-2">
          {SCHEDULE_PRESETS.map((preset) => {
            const Icon = preset.Icon;
            const added = schedules.some(
              (s) => s.name.toLowerCase() === preset.name.toLowerCase() && s.enabled
            );
            return (
              <button
                key={preset.name}
                type="button"
                onClick={() => handleAddPreset(preset)}
                className={`flex items-center gap-2.5 rounded-xl border px-3 py-2.5 text-left transition ${
                  added
                    ? 'border-blue-200 bg-blue-50/70 dark:border-blue-500/35 dark:bg-blue-500/10'
                    : 'border-gray-200 bg-gray-50/70 hover:bg-gray-100 dark:border-white/[0.08] dark:bg-white/[0.03]'
                }`}
              >
                <Icon
                  className={`h-4 w-4 shrink-0 ${
                    added ? 'text-blue-600 dark:text-blue-400' : 'text-gray-400'
                  }`}
                />
                <div className="min-w-0">
                  <div className="truncate text-xs font-semibold text-gray-900 dark:text-white">
                    {preset.name}
                  </div>
                  <div className="sc-tabular text-[10px] text-gray-500 dark:text-gray-400">
                    {minToTimeStr(preset.startMin)} – {minToTimeStr(preset.endMin)}
                  </div>
                </div>
              </button>
            );
          })}
        </div>

        {/* Custom Schedule Creator */}
        {adding && (
          <form
            onSubmit={handleCreateCustom}
            className="space-y-3 rounded-xl border border-gray-200 bg-gray-50/80 p-3.5 dark:border-white/10 dark:bg-white/[0.03]"
          >
            <input
              type="text"
              maxLength={40}
              value={newName}
              onChange={(e) => setNewName(e.target.value)}
              placeholder="Nom du créneau (ex: Soirée semaine)"
              className="sc-input w-full"
            />
            <div className="grid grid-cols-2 gap-2.5">
              <label className="space-y-1 text-[11px] font-medium text-gray-600 dark:text-gray-300">
                <span>Début</span>
                <input
                  type="time"
                  value={newStart}
                  onChange={(e) => setNewStart(e.target.value)}
                  className="sc-input w-full font-mono"
                />
              </label>
              <label className="space-y-1 text-[11px] font-medium text-gray-600 dark:text-gray-300">
                <span>Fin</span>
                <input
                  type="time"
                  value={newEnd}
                  onChange={(e) => setNewEnd(e.target.value)}
                  className="sc-input w-full font-mono"
                />
              </label>
            </div>

            <div className="grid grid-cols-7 gap-1">
              {DAY_LABELS.map((d) => {
                const active = (newDaysMask & d.bit) !== 0;
                return (
                  <button
                    key={d.bit}
                    type="button"
                    onClick={() => setNewDaysMask((m) => (m ^ d.bit) || d.bit)}
                    className={`rounded-lg py-1.5 text-xs font-semibold transition ${
                      active
                        ? 'bg-blue-600 text-white sc-solid-white'
                        : 'border border-gray-200 bg-white text-gray-500 dark:border-white/10 dark:bg-[#131720] dark:text-gray-400'
                    }`}
                  >
                    {d.short}
                  </button>
                );
              })}
            </div>

            <button
              type="submit"
              className="w-full rounded-xl bg-slate-900 py-2.5 text-xs font-semibold text-white sc-solid-white transition hover:bg-slate-800 dark:bg-blue-600"
            >
              Enregistrer le planning
            </button>
          </form>
        )}

        {/* Active Schedules List */}
        {schedules.length > 0 && (
          <div className="divide-y divide-gray-100 rounded-xl border border-gray-200 dark:divide-white/[0.06] dark:border-white/[0.08]">
            {schedules.map((sch) => {
              const isRunningNow =
                sch.enabled &&
                activeScheduleName != null &&
                activeScheduleName.toLowerCase() === sch.name.toLowerCase();
              return (
                <div
                  key={sch.id}
                  className="flex items-center justify-between gap-3 px-3.5 py-3"
                >
                  <div className="min-w-0">
                    <div className="flex items-center gap-1.5">
                      <span className="truncate text-xs font-semibold text-gray-900 dark:text-white">
                        {sch.name}
                      </span>
                      {isRunningNow && (
                        <span className="rounded-md bg-rose-50 px-1.5 py-0.5 text-[10px] font-semibold text-rose-700 dark:bg-rose-500/15 dark:text-rose-300">
                          En cours
                        </span>
                      )}
                    </div>
                    <div className="sc-tabular mt-0.5 text-[11px] text-gray-500 dark:text-gray-400">
                      {minToTimeStr(sch.startMin)} – {minToTimeStr(sch.endMin)} ·{' '}
                      {formatDaysShort(sch.daysMask)}
                    </div>
                  </div>

                  <div className="flex shrink-0 items-center gap-2">
                    <button
                      type="button"
                      onClick={() => handleToggleSchedule(sch.id)}
                      className="sc-switch"
                      data-variant="accent"
                      data-checked={sch.enabled ? 'true' : 'false'}
                      aria-label={`Activer ${sch.name}`}
                    >
                      <span className="sc-switch-thumb" />
                    </button>
                    <button
                      type="button"
                      onClick={() => handleDeleteSchedule(sch.id)}
                      className="rounded-lg p-1.5 text-gray-400 transition hover:bg-rose-50 hover:text-rose-600 dark:hover:bg-rose-500/15 dark:hover:text-rose-300"
                      title="Supprimer"
                    >
                      <Trash2 className="h-3.5 w-3.5" />
                    </button>
                  </div>
                </div>
              );
            })}
          </div>
        )}
      </div>
      )}
    </div>
  );
};
