import React from 'react';
import {
  AlertTriangle,
  Battery,
  BatteryCharging,
  BellRing,
  BookOpen,
  CloudOff,
  Lock,
  Plus,
  ShieldCheck,
  Snowflake,
  Unlock,
  Wifi,
} from 'lucide-react';
import type { DataScreenTimeMsg, DeviceTelemetry, PortalOperationalState } from '../types/sentinel';

interface KidsloxHeroControlProps {
  deviceName: string;
  portalState: PortalOperationalState;
  telemetry: DeviceTelemetry | null;
  screenTime: DataScreenTimeMsg | null;
  nowMs: number;
  offlineQueueCount: number;
  onSelectMode: (mode: 'locked' | 'child' | 'parent') => Promise<void>;
  onToggleReadOnly: (minutes: number) => Promise<void>;
  onToggleSchoolMode: (minutes: number) => Promise<void>;
  onLockScreenNow: () => Promise<void>;
  onRingDevice: () => Promise<void>;
  onQuickBonusMinutes?: (delta: number) => Promise<void>;
  onOpenShieldTab: () => void;
}

function formatShortRemaining(untilMs: number | undefined, nowMs: number): string | null {
  if (!untilMs || untilMs <= nowMs) return null;
  const totalSec = Math.floor((untilMs - nowMs) / 1000);
  const h = Math.floor(totalSec / 3600);
  const m = Math.floor((totalSec % 3600) / 60);
  if (h > 0) return `${h}h${m.toString().padStart(2, '0')}`;
  return `${Math.max(1, m)} min`;
}

function formatMinsCompact(mins: number): string {
  const m = Math.max(0, Math.round(mins));
  const h = Math.floor(m / 60);
  const rem = m % 60;
  if (h > 0 && rem > 0) return `${h}h${rem.toString().padStart(2, '0')}`;
  if (h > 0) return `${h}h`;
  return `${rem} min`;
}

/**
 * Flat Editorial Control Card (Apple Screen Time / Kidslox Pro aesthetic):
 * - Clean identity header (avatar, online status, battery, active app, shield score)
 * - Crisp 3-mode segmented control: [Verrouillé] | [Enfant] | [Parent]
 * - Live Global Daily Screen Time Cap progress bar + 1-tap +15m reward (when cap enabled)
 * - Clean 4-action quick strip: Gel tactile, Mode École, Faire sonner, Éteindre écran
 */
export const KidsloxHeroControl: React.FC<KidsloxHeroControlProps> = ({
  deviceName,
  portalState,
  telemetry,
  screenTime,
  nowMs,
  offlineQueueCount,
  onSelectMode,
  onToggleReadOnly,
  onToggleSchoolMode,
  onLockScreenNow,
  onRingDevice,
  onQuickBonusMinutes,
  onOpenShieldTab,
}) => {
  const pausedUntil = screenTime?.screenPausedUntilMs ?? telemetry?.screenPausedUntilMs ?? 0;
  const parentFreeUntil = screenTime?.parentFreeModeUntilMs ?? 0;
  const readOnlyUntil = screenTime?.readOnlyUntilMs ?? 0;
  const schoolUntil = screenTime?.schoolMode?.untilMs ?? telemetry?.schoolModeUntilMs ?? 0;

  const isLockedMode = pausedUntil > nowMs || Boolean(screenTime?.lostMode?.enabled);
  const isParentMode = !isLockedMode && parentFreeUntil > nowMs;
  const activeMode: 'locked' | 'child' | 'parent' = isLockedMode
    ? 'locked'
    : isParentMode
      ? 'parent'
      : 'child';

  const isReadOnly = readOnlyUntil > nowMs;
  const isSchool = schoolUntil > nowMs;
  const isOnline = portalState !== 'offline' && portalState !== 'connecting';
  const shieldScore = screenTime?.shieldScore ?? screenTime?.systemStatus?.shieldScore;

  const globalLimitMin = screenTime?.globalDailyLimitMinutes ?? 0;
  const globalEffectiveMin = screenTime?.globalDailyEffectiveMinutes ?? globalLimitMin;
  const globalBonusMin = screenTime?.globalDailyBonusMinutes ?? 0;
  const usedTodayMin = Math.floor((screenTime?.totalScreenTimeSec ?? 0) / 60);
  const capPct =
    globalEffectiveMin > 0 ? Math.min(100, Math.round((usedTodayMin / globalEffectiveMin) * 100)) : 0;

  const offlineMinutes =
    !isOnline && telemetry?.updatedAt ? Math.floor((nowMs - telemetry.updatedAt) / 60_000) : 0;
  const silenceRadioWarning = !isOnline && offlineMinutes >= 30;
  const initials = (deviceName || 'E').trim().slice(0, 2).toUpperCase();

  return (
    <div className="sc-card overflow-hidden">
      {/* Top Identity Strip */}
      <div className="flex flex-wrap items-center justify-between gap-3 border-b border-gray-100 px-4 py-3.5 dark:border-white/[0.06] sm:px-5">
        <div className="flex min-w-0 items-center gap-3">
          <div
            className={`relative flex h-10 w-10 shrink-0 items-center justify-center rounded-xl text-xs font-semibold text-white sc-solid-white ${
              activeMode === 'locked'
                ? 'bg-rose-600'
                : activeMode === 'parent'
                  ? 'bg-blue-600'
                  : 'bg-slate-900 dark:bg-slate-700'
            }`}
          >
            {initials}
            <span
              className={`absolute -bottom-0.5 -right-0.5 h-2.5 w-2.5 rounded-full ring-2 ring-white dark:ring-[#131720] ${
                isOnline ? 'bg-emerald-500' : 'bg-gray-400'
              }`}
            />
          </div>

          <div className="min-w-0">
            <div className="flex flex-wrap items-center gap-2">
              <h1 className="truncate text-[15px] font-semibold tracking-tight text-gray-900 dark:text-white">
                {deviceName || 'Appareil enfant'}
              </h1>
              <span
                className={`inline-flex items-center gap-1 rounded-md px-1.5 py-0.5 text-[11px] font-medium ${
                  isOnline
                    ? 'bg-emerald-50 text-emerald-700 dark:bg-emerald-500/15 dark:text-emerald-300'
                    : 'bg-gray-100 text-gray-600 dark:bg-white/[0.07] dark:text-gray-300'
                }`}
              >
                {isOnline ? 'En ligne' : portalState === 'connecting' ? 'Connexion…' : 'Hors ligne'}
              </span>
            </div>

            <div className="mt-0.5 flex flex-wrap items-center gap-2.5 text-xs text-gray-500 dark:text-gray-400">
              {telemetry && (
                <span className="sc-tabular inline-flex items-center gap-1 font-medium">
                  {telemetry.isCharging ? (
                    <BatteryCharging className="h-3.5 w-3.5 text-emerald-600 dark:text-emerald-400" />
                  ) : (
                    <Battery
                      className={`h-3.5 w-3.5 ${
                        telemetry.batteryLevel <= 15 ? 'text-rose-500' : 'text-gray-400'
                      }`}
                    />
                  )}
                  {telemetry.batteryLevel}%
                </span>
              )}
              {telemetry?.networkType && (
                <span className="inline-flex items-center gap-1">
                  <Wifi className="h-3 w-3 text-gray-400" />
                  {telemetry.networkType}
                </span>
              )}
              {screenTime?.currentAppName && (
                <span className="truncate text-gray-700 dark:text-gray-300">
                  Actif : <span className="font-medium">{screenTime.currentAppName}</span>
                </span>
              )}
            </div>
          </div>
        </div>

        {/* Shield Health Score Pill */}
        {typeof shieldScore === 'number' && (
          <button
            type="button"
            onClick={onOpenShieldTab}
            className="sc-tabular inline-flex items-center gap-1.5 rounded-lg border border-gray-200 bg-gray-50 px-2.5 py-1.5 text-xs font-medium text-gray-700 transition hover:bg-gray-100 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200 dark:hover:bg-white/[0.08]"
            title="Voir le diagnostic du blindage"
          >
            <span
              className={`h-2 w-2 rounded-full ${
                shieldScore >= 80
                  ? 'bg-emerald-500'
                  : shieldScore >= 55
                    ? 'bg-amber-500'
                    : 'bg-rose-500'
              }`}
            />
            <span>Protection {shieldScore}/100</span>
          </button>
        )}
      </div>

      {/* Warning Strips */}
      {silenceRadioWarning && (
        <div className="flex items-center gap-2 border-b border-rose-200/80 bg-rose-50 px-4 py-2 text-xs text-rose-800 dark:border-rose-500/20 dark:bg-rose-500/10 dark:text-rose-200">
          <AlertTriangle className="h-3.5 w-3.5 shrink-0 text-rose-600 dark:text-rose-400" />
          <span>
            <strong>Silence radio ({offlineMinutes} min)</strong> — appareil éteint, en mode avion ou hors réseau.
          </span>
        </div>
      )}

      {offlineQueueCount > 0 && (
        <div className="flex items-center gap-2 border-b border-amber-200/80 bg-amber-50 px-4 py-2 text-xs text-amber-800 dark:border-amber-500/20 dark:bg-amber-500/10 dark:text-amber-200">
          <CloudOff className="h-3.5 w-3.5 shrink-0 text-amber-600 dark:text-amber-400" />
          <span>
            <strong>{offlineQueueCount} règle(s) en attente</strong> — synchronisation automatique dès reconnexion.
          </span>
        </div>
      )}

      {/* Main Mode Control */}
      <div className="space-y-3.5 p-4 sm:p-5">
        <div className="flex items-center justify-between gap-2">
          <span className="sc-section-label">Mode de contrôle</span>
          <div className="sc-tabular text-xs font-medium">
            {activeMode === 'locked' && formatShortRemaining(pausedUntil, nowMs) && (
              <span className="text-rose-600 dark:text-rose-400">
                Verrouillé · reste {formatShortRemaining(pausedUntil, nowMs)}
              </span>
            )}
            {activeMode === 'parent' && formatShortRemaining(parentFreeUntil, nowMs) && (
              <span className="text-blue-600 dark:text-blue-400">
                Accès libre · reste {formatShortRemaining(parentFreeUntil, nowMs)}
              </span>
            )}
            {activeMode === 'child' && (
              <span className="text-emerald-700 dark:text-emerald-400">Règles actives</span>
            )}
          </div>
        </div>

        {/* Crisp Flat 3-Mode Segmented Control */}
        <div className="sc-segment grid-cols-3">
          <button
            type="button"
            onClick={() => void onSelectMode('locked')}
            className={`flex items-center justify-center gap-1.5 rounded-[10px] px-2 py-2.5 text-xs font-semibold transition ${
              activeMode === 'locked'
                ? 'bg-rose-600 text-white sc-solid-white shadow-sm'
                : 'text-gray-600 hover:text-gray-900 dark:text-gray-300 dark:hover:text-white'
            }`}
          >
            <Lock className="h-3.5 w-3.5 shrink-0" />
            <span>Verrouillé</span>
          </button>

          <button
            type="button"
            onClick={() => void onSelectMode('child')}
            className={`flex items-center justify-center gap-1.5 rounded-[10px] px-2 py-2.5 text-xs font-semibold transition ${
              activeMode === 'child'
                ? 'bg-white text-gray-900 shadow-sm dark:bg-[#232a38] dark:text-white'
                : 'text-gray-600 hover:text-gray-900 dark:text-gray-300 dark:hover:text-white'
            }`}
          >
            <ShieldCheck
              className={`h-3.5 w-3.5 shrink-0 ${
                activeMode === 'child' ? 'text-emerald-600 dark:text-emerald-400' : ''
              }`}
            />
            <span>Enfant</span>
          </button>

          <button
            type="button"
            onClick={() => void onSelectMode('parent')}
            className={`flex items-center justify-center gap-1.5 rounded-[10px] px-2 py-2.5 text-xs font-semibold transition ${
              activeMode === 'parent'
                ? 'bg-blue-600 text-white sc-solid-white shadow-sm'
                : 'text-gray-600 hover:text-gray-900 dark:text-gray-300 dark:hover:text-white'
            }`}
          >
            <Unlock className="h-3.5 w-3.5 shrink-0" />
            <span>Parent</span>
          </button>
        </div>

        {/* Live Daily Cap Progress Bar (only when Global Daily Cap is configured) */}
        {globalLimitMin > 0 && (
          <div className="rounded-xl border border-gray-100 bg-gray-50/80 px-3.5 py-2.5 dark:border-white/[0.06] dark:bg-white/[0.02]">
            <div className="flex flex-wrap items-center justify-between gap-2 text-xs">
              <div className="sc-tabular flex items-center gap-2">
                <span className="font-medium text-gray-700 dark:text-gray-200">
                  Budget écran :{' '}
                  <strong className={capPct >= 100 ? 'text-rose-600 dark:text-rose-400' : ''}>
                    {formatMinsCompact(usedTodayMin)}
                  </strong>{' '}
                  / {formatMinsCompact(globalEffectiveMin)}
                </span>
                {globalBonusMin !== 0 && (
                  <span
                    className={`rounded px-1.5 py-0.5 text-[10px] font-semibold ${
                      globalBonusMin > 0
                        ? 'bg-emerald-50 text-emerald-700 dark:bg-emerald-500/15 dark:text-emerald-300'
                        : 'bg-rose-50 text-rose-700 dark:bg-rose-500/15 dark:text-rose-300'
                    }`}
                  >
                    {globalBonusMin > 0 ? `+${globalBonusMin}m` : `${globalBonusMin}m`}
                  </span>
                )}
              </div>
              {onQuickBonusMinutes && (
                <button
                  type="button"
                  onClick={() => void onQuickBonusMinutes(15)}
                  className="inline-flex items-center gap-1 rounded-md border border-gray-200 bg-white px-2 py-0.5 text-[11px] font-medium text-gray-700 transition hover:bg-gray-100 dark:border-white/10 dark:bg-white/[0.06] dark:text-gray-200"
                >
                  <Plus className="h-3 w-3 text-emerald-600 dark:text-emerald-400" />
                  15 min
                </button>
              )}
            </div>
            <div className="mt-2 h-1.5 w-full overflow-hidden rounded-full bg-gray-200 dark:bg-white/10">
              <div
                className={`h-full rounded-full transition-all duration-300 ${
                  capPct >= 100
                    ? 'bg-rose-600'
                    : capPct >= 80
                      ? 'bg-amber-500'
                      : 'bg-blue-600'
                }`}
                style={{ width: `${Math.max(3, capPct)}%` }}
              />
            </div>
          </div>
        )}

        {/* 1-Tap Quick Actions Row */}
        <div className="grid grid-cols-2 gap-2 sm:grid-cols-4">
          <button
            type="button"
            onClick={() => void onToggleReadOnly(isReadOnly ? 0 : 15)}
            className={`inline-flex items-center justify-center gap-1.5 rounded-xl border px-3 py-2 text-xs font-medium transition ${
              isReadOnly
                ? 'border-amber-500 bg-amber-500 text-white sc-solid-white'
                : 'border-gray-200 bg-white text-gray-700 hover:bg-gray-50 dark:border-white/10 dark:bg-white/[0.03] dark:text-gray-200 dark:hover:bg-white/[0.07]'
            }`}
            title="Laisse voir l’écran mais bloque les appuis tactiles"
          >
            <Snowflake className="h-3.5 w-3.5 shrink-0" />
            <span className="truncate">
              {isReadOnly ? `Gelé · ${formatShortRemaining(readOnlyUntil, nowMs) || 'ON'}` : 'Gel tactile'}
            </span>
          </button>

          <button
            type="button"
            onClick={() => void onToggleSchoolMode(isSchool ? 0 : 60)}
            className={`inline-flex items-center justify-center gap-1.5 rounded-xl border px-3 py-2 text-xs font-medium transition ${
              isSchool
                ? 'border-blue-600 bg-blue-600 text-white sc-solid-white'
                : 'border-gray-200 bg-white text-gray-700 hover:bg-gray-50 dark:border-white/10 dark:bg-white/[0.03] dark:text-gray-200 dark:hover:bg-white/[0.07]'
            }`}
          >
            <BookOpen className="h-3.5 w-3.5 shrink-0" />
            <span className="truncate">
              {isSchool ? `École · ${formatShortRemaining(schoolUntil, nowMs) || 'ON'}` : 'Mode École'}
            </span>
          </button>

          <button
            type="button"
            onClick={() => void onRingDevice()}
            className={`inline-flex items-center justify-center gap-1.5 rounded-xl border px-3 py-2 text-xs font-medium transition ${
              telemetry?.ringingActive
                ? 'border-amber-500 bg-amber-500 text-white sc-solid-white'
                : 'border-gray-200 bg-white text-gray-700 hover:bg-gray-50 dark:border-white/10 dark:bg-white/[0.03] dark:text-gray-200 dark:hover:bg-white/[0.07]'
            }`}
          >
            <BellRing className="h-3.5 w-3.5 shrink-0" />
            <span className="truncate">{telemetry?.ringingActive ? 'Arrêter' : 'Faire sonner'}</span>
          </button>

          <button
            type="button"
            onClick={() => void onLockScreenNow()}
            className="inline-flex items-center justify-center gap-1.5 rounded-xl border border-gray-200 bg-white px-3 py-2 text-xs font-medium text-gray-700 transition hover:bg-gray-50 dark:border-white/10 dark:bg-white/[0.03] dark:text-gray-200 dark:hover:bg-white/[0.07]"
          >
            <Lock className="h-3.5 w-3.5 shrink-0" />
            <span className="truncate">Éteindre écran</span>
          </button>
        </div>
      </div>
    </div>
  );
};
