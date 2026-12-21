import React, { useState } from 'react';
import {
  AlertTriangle,
  BellRing,
  CalendarClock,
  Check,
  CloudOff,
  Gift,
  Hand,
  Image as ImageIcon,
  Lock,
  Power,
  RefreshCw,
  ShieldCheck,
  Snowflake,
  Unlink,
  Unlock,
  X,
} from 'lucide-react';
import type {
  DataScreenTimeMsg,
  DeviceTelemetry,
  PortalOperationalState,
} from '../types/sentinel';
import { ScreenFlashCard } from './ScreenFlashCard';

interface MobileHomeViewProps {
  portalState: PortalOperationalState;
  telemetry: DeviceTelemetry | null;
  screenTime: DataScreenTimeMsg | null;
  screenTimeLoading: boolean;
  nowMs: number;
  offlineQueueCount: number;
  onRefresh: () => Promise<void>;
  onSelectMode: (mode: 'locked' | 'child' | 'parent', durationMin?: number) => Promise<void>;
  onToggleReadOnly: (minutes: number) => Promise<void>;
  onLockScreenNow: () => Promise<void>;
  onRingDevice: () => Promise<void>;
  onFlashText: (text: string, durationSec: number) => Promise<void>;
  onFlashImage: (base64Jpeg: string, durationSec: number, caption: string) => Promise<void>;
  onFlashDismiss?: () => Promise<void>;
  onSpeakText?: (text: string) => Promise<void>;
  onRespondTimeRequest: (
    timeRequestId: string,
    approve: boolean,
    grantMinutes?: number
  ) => Promise<void>;
  onRespondUnpair: (approve: boolean) => Promise<void>;
  onUpdateAdvanced: (opts: {
    globalDailyBonusDelta?: number;
    mandatoryMessageText?: string;
    clearMandatoryMessage?: boolean;
  }) => Promise<void>;
  onNavigateTab: (tab: 'time' | 'apps') => void;
  onOpenRemoteScreen?: () => void;
}

function formatDuration(totalSec: number): string {
  const s = Math.max(0, Math.floor(totalSec));
  const h = Math.floor(s / 3600);
  const m = Math.floor((s % 3600) / 60);
  if (h > 0) return `${h}h ${m.toString().padStart(2, '0')}m`;
  if (m > 0) return `${m} min`;
  return s > 0 ? '< 1 min' : '0 min';
}

function formatRemaining(untilMs: number | undefined, nowMs: number): string | null {
  if (!untilMs || untilMs <= nowMs) return null;
  const totalSec = Math.floor((untilMs - nowMs) / 1000);
  const h = Math.floor(totalSec / 3600);
  const m = Math.floor((totalSec % 3600) / 60);
  if (h > 0) return `${h}h${m.toString().padStart(2, '0')}`;
  return `${Math.max(1, m)} min`;
}

function getMinutesUntilMidnight(): number {
  const now = new Date();
  const midnight = new Date(now);
  midnight.setHours(23, 59, 59, 999);
  return Math.max(15, Math.ceil((midnight.getTime() - now.getTime()) / 60_000));
}

export const MobileHomeView: React.FC<MobileHomeViewProps> = ({
  portalState,
  telemetry,
  screenTime,
  screenTimeLoading,
  nowMs,
  offlineQueueCount,
  onRefresh,
  onSelectMode,
  onToggleReadOnly,
  onLockScreenNow,
  onRingDevice,
  onFlashText,
  onFlashImage,
  onFlashDismiss,
  onSpeakText,
  onRespondTimeRequest,
  onRespondUnpair,
  onUpdateAdvanced,
  onNavigateTab,
  onOpenRemoteScreen,
}) => {
  const [activeDrawer, setActiveDrawer] = useState<'none' | 'freeze' | 'overlay'>('none');
  const [modeDurationMin, setModeDurationMin] = useState<number>(60);

  const pausedUntil = screenTime?.screenPausedUntilMs ?? telemetry?.screenPausedUntilMs ?? 0;
  const parentFreeUntil = screenTime?.parentFreeModeUntilMs ?? 0;
  const readOnlyUntil = screenTime?.readOnlyUntilMs ?? 0;
  const activeScheduleName = screenTime?.activeScheduleName ?? null;

  const isLockedMode = pausedUntil > nowMs;
  const isParentMode = !isLockedMode && parentFreeUntil > nowMs;
  const isScheduleLocked = !isLockedMode && !isParentMode && Boolean(activeScheduleName);
  const activeMode: 'locked' | 'child' | 'parent' = isLockedMode
    ? 'locked'
    : isParentMode
      ? 'parent'
      : 'child';

  const isReadOnly = readOnlyUntil > nowMs;
  const isOnline = portalState !== 'offline' && portalState !== 'connecting';
  const pendingReqs = screenTime?.pendingRequests ?? [];
  const enabledSchedulesCount = (screenTime?.schedules ?? []).filter((s) => s.enabled).length;
  const blockedAppsCount = (screenTime?.apps ?? []).filter(
    (a) => a.blockedUntilMs > nowMs || a.quotaExceeded
  ).length;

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

  return (
    <div className="space-y-4">
      {/* Offline Queue Notice */}
      {offlineQueueCount > 0 && (
        <div className="flex items-center gap-2 rounded-xl border border-amber-200 bg-amber-50 px-3.5 py-2.5 text-xs text-amber-800 dark:border-amber-500/25 dark:bg-amber-500/10 dark:text-amber-200">
          <CloudOff className="h-4 w-4 shrink-0" />
          <span>{offlineQueueCount} action(s) en attente · s’appliqueront dès reconnexion.</span>
        </div>
      )}

      {/* Pending Unpair Request */}
      {telemetry?.unpairRequestPending && (
        <div className="sc-card border-rose-200 bg-rose-50/70 p-4 dark:border-rose-500/30 dark:bg-rose-500/10">
          <div className="flex items-start gap-2.5 text-xs">
            <Unlink className="mt-0.5 h-4 w-4 shrink-0 text-rose-600 dark:text-rose-400" />
            <div>
              <div className="font-semibold text-rose-900 dark:text-rose-100">
                Demande de retrait de gestion
              </div>
              <p className="mt-0.5 text-rose-700 dark:text-rose-200/80">
                L’appareil demande l’autorisation de retirer le contrôle.
              </p>
            </div>
          </div>
          <div className="mt-3 grid grid-cols-2 gap-2">
            <button
              type="button"
              onClick={() => void onRespondUnpair(true)}
              className="rounded-xl bg-rose-600 py-2 text-xs font-semibold text-white sc-solid-white"
            >
              Autoriser
            </button>
            <button
              type="button"
              onClick={() => void onRespondUnpair(false)}
              className="rounded-xl border border-gray-200 bg-white py-2 text-xs font-medium text-gray-800 dark:border-white/15 dark:bg-white/[0.06] dark:text-white"
            >
              Refuser
            </button>
          </div>
        </div>
      )}

      {/* Pending Time Extension Requests */}
      {pendingReqs.length > 0 && (
        <div className="sc-card space-y-2.5 border-blue-200 bg-blue-50/60 p-4 dark:border-blue-500/30 dark:bg-blue-500/10">
          <div className="text-xs font-semibold text-blue-900 dark:text-blue-100">
            Demandes de temps ({pendingReqs.length})
          </div>
          {pendingReqs.map((req) => (
            <div key={req.id} className="flex flex-wrap items-center justify-between gap-2 text-xs">
              <span className="font-medium text-gray-900 dark:text-white">
                {req.packageName.startsWith('change:')
                  ? req.appName
                  : `+${req.requestedMinutes} min · ${req.appName}`}
              </span>
              <div className="flex gap-1.5">
                <button
                  type="button"
                  onClick={() => void onRespondTimeRequest(req.id, true, req.requestedMinutes)}
                  className="inline-flex items-center gap-1 rounded-lg bg-blue-600 px-3 py-1.5 text-xs font-semibold text-white sc-solid-white"
                >
                  <Check className="h-3.5 w-3.5" />
                  Accepter
                </button>
                <button
                  type="button"
                  onClick={() => void onRespondTimeRequest(req.id, false)}
                  className="rounded-lg border border-gray-200 bg-white px-3 py-1.5 text-xs font-medium text-gray-700 dark:border-white/15 dark:bg-white/[0.06] dark:text-gray-200"
                >
                  Refuser
                </button>
              </div>
            </div>
          ))}
        </div>
      )}

      {/* ==================== CARD 1: ICONIC KIDSLOX 3-MODE SWITCHER ==================== */}
      <div className="sc-card space-y-4 p-5">
        <div className="flex items-center justify-between gap-3">
          <div className="flex items-center gap-3">
            <div
              className={`flex h-12 w-12 shrink-0 items-center justify-center rounded-2xl text-white sc-solid-white shadow-sm transition-colors ${
                isLockedMode || isScheduleLocked
                  ? 'bg-rose-600'
                  : isParentMode
                    ? 'bg-emerald-600'
                    : 'bg-blue-600'
              }`}
            >
              {isLockedMode || isScheduleLocked ? (
                <Lock className="h-6 w-6" />
              ) : isParentMode ? (
                <Unlock className="h-6 w-6" />
              ) : (
                <ShieldCheck className="h-6 w-6" />
              )}
            </div>
            <div>
              <div className="text-sm font-bold text-gray-900 dark:text-white">
                {isLockedMode
                  ? 'Mode Verrouillé'
                  : isScheduleLocked
                    ? `Planning · ${activeScheduleName}`
                    : isParentMode
                      ? 'Mode Parent (Libre)'
                      : 'Mode Enfant'}
              </div>
              <div className="sc-tabular text-xs text-gray-500 dark:text-gray-400">
                {isLockedMode
                  ? `Temps restant : ${formatRemaining(pausedUntil, nowMs) || 'Actif'}`
                  : isParentMode
                    ? `Accès libre : ${formatRemaining(parentFreeUntil, nowMs) || 'Actif'}`
                    : isScheduleLocked
                      ? 'Verrouillage planifié en cours'
                      : isOnline
                        ? 'Règles, limites & filtres actifs'
                        : 'Appareil hors ligne'}
              </div>
            </div>
          </div>

          <button
            type="button"
            disabled={screenTimeLoading}
            onClick={() => void onRefresh()}
            className="inline-flex h-9 w-9 shrink-0 items-center justify-center rounded-xl border border-gray-200 bg-white text-gray-500 transition hover:bg-gray-50 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-300"
            aria-label="Actualiser"
          >
            <RefreshCw className={`h-4 w-4 ${screenTimeLoading ? 'animate-spin' : ''}`} />
          </button>
        </div>

        {/* 3-Way Kidslox Pill */}
        <div className="sc-segment grid-cols-3">
          <button
            type="button"
            onClick={() => void onSelectMode('locked', modeDurationMin)}
            className={`flex items-center justify-center gap-1.5 rounded-[10px] py-3 text-xs font-semibold transition ${
              activeMode === 'locked'
                ? 'bg-rose-600 text-white sc-solid-white shadow-sm'
                : 'text-gray-600 hover:text-gray-900 dark:text-gray-300 dark:hover:text-white'
            }`}
          >
            <Lock className="h-4 w-4 shrink-0" />
            <span>Verrouillé</span>
          </button>
          <button
            type="button"
            onClick={() => void onSelectMode('child')}
            className={`flex items-center justify-center gap-1.5 rounded-[10px] py-3 text-xs font-semibold transition ${
              activeMode === 'child'
                ? 'bg-blue-600 text-white sc-solid-white shadow-sm'
                : 'text-gray-600 hover:text-gray-900 dark:text-gray-300 dark:hover:text-white'
            }`}
          >
            <ShieldCheck className="h-4 w-4 shrink-0" />
            <span>Enfant</span>
          </button>
          <button
            type="button"
            onClick={() => void onSelectMode('parent', modeDurationMin)}
            className={`flex items-center justify-center gap-1.5 rounded-[10px] py-3 text-xs font-semibold transition ${
              activeMode === 'parent'
                ? 'bg-emerald-600 text-white sc-solid-white shadow-sm'
                : 'text-gray-600 hover:text-gray-900 dark:text-gray-300 dark:hover:text-white'
            }`}
          >
            <Unlock className="h-4 w-4 shrink-0" />
            <span>Parent</span>
          </button>
        </div>

        {/* Duration Selector for Lock / Parent Mode */}
        <div className="flex items-center justify-between gap-2">
          <span className="text-[11px] font-medium text-gray-500 dark:text-gray-400">
            Durée (Verrouillé / Parent)
          </span>
          <div className="flex items-center gap-1">
            {[
              { min: 30, label: '30m' },
              { min: 60, label: '1h' },
              { min: 120, label: '2h' },
              { min: 240, label: '4h' },
              { min: getMinutesUntilMidnight(), label: 'Minuit' },
            ].map((opt) => (
              <button
                key={opt.label}
                type="button"
                onClick={() => {
                  setModeDurationMin(opt.min);
                  if (activeMode === 'locked' || activeMode === 'parent') {
                    void onSelectMode(activeMode, opt.min);
                  }
                }}
                className={`rounded-lg px-2 py-1 text-[11px] font-semibold transition ${
                  modeDurationMin === opt.min
                    ? 'bg-slate-900 text-white sc-solid-white dark:bg-white/20'
                    : 'bg-gray-100 text-gray-600 hover:bg-gray-200 dark:bg-white/[0.05] dark:text-gray-300'
                }`}
              >
                {opt.label}
              </button>
            ))}
          </div>
        </div>
      </div>

      {/* ==================== CARD 2: SCREEN TIME SUMMARY & KIDSLOX REWARDS ==================== */}
      <div className="sc-card space-y-3.5 p-4">
        <div className="flex items-start justify-between gap-2">
          <div>
            <div className="text-xs font-medium text-gray-500 dark:text-gray-400">
              Temps d’écran aujourd’hui
            </div>
            <div className="sc-tabular mt-1 text-3xl font-bold tracking-tight text-gray-900 dark:text-white">
              {formatDuration(screenTime?.totalScreenTimeSec ?? 0)}
            </div>
            <div className="mt-1 flex items-center gap-1.5 text-xs text-gray-500 dark:text-gray-400">
              <span
                className={`h-2 w-2 rounded-full ${
                  screenTime?.currentAppName ? 'bg-emerald-500' : 'bg-gray-400'
                }`}
              />
              <span className="truncate">
                {screenTime?.currentAppName ? `Sur ${screenTime.currentAppName}` : 'En veille'}
              </span>
            </div>
          </div>

          <div className="flex flex-col items-end gap-1.5">
            <button
              type="button"
              onClick={() => onNavigateTab('time')}
              className="inline-flex items-center gap-1 rounded-lg border border-gray-200 bg-gray-50 px-2.5 py-1 text-[11px] font-semibold text-gray-700 hover:bg-gray-100 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200"
            >
              <CalendarClock className="h-3 w-3 text-indigo-500" />
              <span>{enabledSchedulesCount} planning(s)</span>
            </button>
            <button
              type="button"
              onClick={() => onNavigateTab('apps')}
              className="inline-flex items-center gap-1 rounded-lg border border-gray-200 bg-gray-50 px-2.5 py-1 text-[11px] font-semibold text-gray-700 hover:bg-gray-100 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200"
            >
              <Lock className="h-3 w-3 text-rose-500" />
              <span>{blockedAppsCount} appli(s) bloquée(s)</span>
            </button>
          </div>
        </div>

        {globalDailyLimit > 0 && (
          <div className="space-y-1.5">
            <div className="sc-tabular flex justify-between text-[11px] text-gray-500 dark:text-gray-400">
              <span>
                Limite : {usedTodayMin} / {globalDailyEffective} min
                {globalDailyBonus !== 0
                  ? ` (${globalDailyBonus > 0 ? `+${globalDailyBonus}` : globalDailyBonus}m)`
                  : ''}
              </span>
              <span className="font-semibold">{capPct}%</span>
            </div>
            <div className="h-2 w-full overflow-hidden rounded-full bg-gray-100 dark:bg-white/10">
              <div
                className={`h-full rounded-full transition-all ${
                  capPct >= 100 ? 'bg-rose-600' : capPct >= 80 ? 'bg-amber-500' : 'bg-teal-500'
                }`}
                style={{ width: `${Math.max(4, capPct)}%` }}
              />
            </div>
          </div>
        )}

        {/* Kidslox Quick Time Rewards (when daily cap active) or 1-tap shortcut */}
        <div className="border-t border-gray-100 pt-3 dark:border-white/[0.06]">
          {globalDailyLimit > 0 ? (
            <>
              <div className="mb-2 flex items-center gap-1.5 text-[11px] font-semibold text-gray-600 dark:text-gray-300">
                <Gift className="h-3.5 w-3.5 text-blue-600 dark:text-blue-400" />
                <span>Récompenses & ajustement rapide</span>
              </div>
              <div className="grid grid-cols-4 gap-1.5">
                {[
                  { delta: -15, label: '-15m', neg: true },
                  { delta: 15, label: '+15m', neg: false },
                  { delta: 30, label: '+30m', neg: false },
                  { delta: 60, label: '+1h', neg: false },
                ].map((r) => (
                  <button
                    key={r.delta}
                    type="button"
                    onClick={() => void onUpdateAdvanced({ globalDailyBonusDelta: r.delta })}
                    className={`sc-tabular rounded-xl border py-2 text-xs font-semibold transition ${
                      r.neg
                        ? 'border-rose-200 bg-rose-50 text-rose-700 hover:bg-rose-100 dark:border-rose-500/30 dark:bg-rose-500/10 dark:text-rose-300'
                        : 'border-emerald-200 bg-emerald-50 text-emerald-700 hover:bg-emerald-100 dark:border-emerald-500/30 dark:bg-emerald-500/10 dark:text-emerald-300'
                    }`}
                  >
                    {r.label}
                  </button>
                ))}
              </div>
            </>
          ) : (
            <button
              type="button"
              onClick={() => onNavigateTab('time')}
              className="flex w-full items-center justify-between gap-2 rounded-xl border border-gray-200 bg-gray-50 px-3 py-2 text-xs font-medium text-gray-700 transition hover:bg-gray-100 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200"
            >
              <span className="inline-flex items-center gap-1.5">
                <Gift className="h-3.5 w-3.5 text-blue-600 dark:text-blue-400" />
                <span>Aucune limite quotidienne définie</span>
              </span>
              <span className="font-semibold text-blue-600 dark:text-blue-400">Configurer →</span>
            </button>
          )}
        </div>
      </div>

      {/* ==================== CARD 3: DIRECT ACTIONS + REMOTE SCREEN ==================== */}
      <div className="sc-card space-y-3 p-4">
        <span className="sc-section-label">Actions directes</span>

        {onOpenRemoteScreen && (
          <button
            type="button"
            onClick={onOpenRemoteScreen}
            className="flex w-full items-center justify-between gap-3 rounded-xl bg-blue-600 px-4 py-3 text-left text-xs font-semibold text-white sc-solid-white shadow-sm transition hover:bg-blue-700 active:scale-[0.99]"
          >
            <div className="flex items-center gap-3">
              <div className="flex h-9 w-9 shrink-0 items-center justify-center rounded-xl bg-white/15">
                <Hand className="h-4.5 w-4.5" />
              </div>
              <div>
                <div className="text-sm font-bold">Contrôler l’écran à distance</div>
                <div className="text-[11px] font-normal text-blue-100">
                  Tactile direct, clavier, gestes, plein écran & Mode Rideau
                </div>
              </div>
            </div>
            <span className="shrink-0 rounded-lg bg-white/15 px-2.5 py-1 text-[11px] font-bold">
              Ouvrir →
            </span>
          </button>
        )}

        <div className="grid grid-cols-2 gap-2.5">
          <button
            type="button"
            onClick={() => setActiveDrawer((d) => (d === 'freeze' ? 'none' : 'freeze'))}
            className={`flex items-center gap-2.5 rounded-xl border px-3.5 py-3 text-left text-xs font-semibold transition ${
              isReadOnly || activeDrawer === 'freeze'
                ? 'border-amber-500 bg-amber-50 text-amber-900 dark:border-amber-500/40 dark:bg-amber-500/15 dark:text-amber-200'
                : 'border-gray-200 bg-white text-gray-800 hover:bg-gray-50 dark:border-white/10 dark:bg-white/[0.03] dark:text-gray-100'
            }`}
          >
            <Snowflake className="h-4 w-4 shrink-0 text-amber-500" />
            <div className="min-w-0">
              <div className="truncate">Écran gelé</div>
              <div className="text-[11px] font-normal text-gray-500 dark:text-gray-400">
                {isReadOnly ? `Actif (${formatRemaining(readOnlyUntil, nowMs) || 'ON'})` : 'Bloquer tactile'}
              </div>
            </div>
          </button>

          <button
            type="button"
            onClick={() => setActiveDrawer((d) => (d === 'overlay' ? 'none' : 'overlay'))}
            className={`flex items-center gap-2.5 rounded-xl border px-3.5 py-3 text-left text-xs font-semibold transition ${
              activeDrawer === 'overlay' || screenTime?.mandatoryMessagePending
                ? 'border-blue-500 bg-blue-50 text-blue-900 dark:border-blue-500/40 dark:bg-blue-500/15 dark:text-blue-200'
                : 'border-gray-200 bg-white text-gray-800 hover:bg-gray-50 dark:border-white/10 dark:bg-white/[0.03] dark:text-gray-100'
            }`}
          >
            <ImageIcon className="h-4 w-4 shrink-0 text-blue-600 dark:text-blue-400" />
            <div className="min-w-0">
              <div className="truncate">Écran / Voix</div>
              <div className="text-[11px] font-normal text-gray-500 dark:text-gray-400">
                Image, message ou TTS
              </div>
            </div>
          </button>

          <button
            type="button"
            onClick={() => void onRingDevice()}
            className={`flex items-center gap-2.5 rounded-xl border px-3.5 py-3 text-left text-xs font-semibold transition ${
              telemetry?.ringingActive
                ? 'border-amber-500 bg-amber-500 text-white sc-solid-white'
                : 'border-gray-200 bg-white text-gray-800 hover:bg-gray-50 dark:border-white/10 dark:bg-white/[0.03] dark:text-gray-100'
            }`}
          >
            <BellRing
              className={`h-4 w-4 shrink-0 ${
                telemetry?.ringingActive ? 'text-white' : 'text-gray-500 dark:text-gray-400'
              }`}
            />
            <div className="min-w-0">
              <div className="truncate">
                {telemetry?.ringingActive ? 'Arrêter sonnerie' : 'Faire sonner'}
              </div>
              <div className="text-[11px] font-normal opacity-70">Localiser au son</div>
            </div>
          </button>

          <button
            type="button"
            onClick={() => void onLockScreenNow()}
            className="flex items-center gap-2.5 rounded-xl border border-gray-200 bg-white px-3.5 py-3 text-left text-xs font-semibold text-gray-800 transition hover:bg-gray-50 dark:border-white/10 dark:bg-white/[0.03] dark:text-gray-100"
          >
            <Power className="h-4 w-4 shrink-0 text-gray-500 dark:text-gray-400" />
            <div className="min-w-0">
              <div className="truncate">Éteindre écran</div>
              <div className="text-[11px] font-normal text-gray-500 dark:text-gray-400">
                Verrou immédiat
              </div>
            </div>
          </button>
        </div>

        {/* Inline Freeze Drawer */}
        {activeDrawer === 'freeze' && (
          <div className="space-y-2.5 rounded-xl border border-gray-200 bg-gray-50/80 p-3.5 dark:border-white/10 dark:bg-white/[0.03]">
            <div className="flex items-center justify-between text-xs">
              <span className="font-semibold text-gray-900 dark:text-white">
                Durée du gel tactile (lecture seule)
              </span>
              <button
                type="button"
                onClick={() => setActiveDrawer('none')}
                className="text-gray-400 hover:text-gray-700"
              >
                <X className="h-4 w-4" />
              </button>
            </div>
            <div className="grid grid-cols-4 gap-1.5">
              {[
                { min: 0, label: 'Arrêter' },
                { min: 10, label: '10 min' },
                { min: 30, label: '30 min' },
                { min: 60, label: '1 h' },
              ].map((opt) => (
                <button
                  key={opt.min}
                  type="button"
                  onClick={() => {
                    void onToggleReadOnly(opt.min);
                    if (opt.min === 0) setActiveDrawer('none');
                  }}
                  className={`rounded-lg border py-2 text-xs font-semibold transition ${
                    opt.min === 0 && isReadOnly
                      ? 'border-rose-600 bg-rose-600 text-white sc-solid-white'
                      : 'border-gray-200 bg-white text-gray-800 hover:bg-gray-100 dark:border-white/10 dark:bg-[#131720] dark:text-white'
                  }`}
                >
                  {opt.label}
                </button>
              ))}
            </div>
          </div>
        )}

        {/* Inline Imposed Image / Flash / Mandatory Message Drawer */}
        {activeDrawer === 'overlay' && (
          <div className="rounded-xl border border-gray-200 bg-gray-50/80 p-3.5 dark:border-white/10 dark:bg-white/[0.03]">
            <ScreenFlashCard
              embedded
              onClose={() => setActiveDrawer('none')}
              onFlashText={onFlashText}
              onFlashImage={onFlashImage}
              onFlashDismiss={onFlashDismiss}
              onSpeakText={onSpeakText}
              onSendMandatoryMessage={async (txt) => {
                await onUpdateAdvanced({ mandatoryMessageText: txt });
              }}
              onClearMandatoryMessage={async () => {
                await onUpdateAdvanced({ clearMandatoryMessage: true });
              }}
              mandatoryPending={Boolean(screenTime?.mandatoryMessagePending)}
              mandatoryText={screenTime?.mandatoryMessageText}
              mandatoryAckAtMs={screenTime?.mandatoryMessageAckAtMs}
            />
          </div>
        )}
      </div>

      {/* Permissions Health Strip (only if missing permissions) */}
      {telemetry?.permissionsHealth &&
        (!telemetry.permissionsHealth.usageAccess ||
          !telemetry.permissionsHealth.overlay ||
          telemetry.permissionsHealth.accessibilityService === false ||
          !telemetry.permissionsHealth.deviceAdmin) && (
          <div className="flex items-start gap-2.5 rounded-xl border border-amber-200 bg-amber-50 p-3.5 text-xs text-amber-900 dark:border-amber-500/25 dark:bg-amber-500/10 dark:text-amber-200">
            <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0 text-amber-600" />
            <div>
              <strong>Autorisation manquante sur l’appareil</strong> — ouvrez AdminHub sur
              l’appareil pour activer le Service d’accessibilité, Données d’utilisation,
              Superposition ou Administrateur.
            </div>
          </div>
        )}
    </div>
  );
};
