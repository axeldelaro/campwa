import React, { useEffect, useState } from 'react';
import {
  AlertTriangle,
  BellRing,
  BookOpen,
  Check,
  ChevronDown,
  ChevronUp,
  CloudOff,
  Flame,
  Image as ImageIcon,
  KeyRound,
  Lock,
  Moon,
  Power,
  RefreshCw,
  Search,
  ShieldCheck,
  Snowflake,
  Unlink,
  Unlock,
  X,
} from 'lucide-react';
import type {
  AppUsageEntry,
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
  feedback: { ok: boolean; text: string } | null;
  onDismissFeedback: () => void;
  onRefresh: () => Promise<void>;
  onSelectMode: (mode: 'locked' | 'child' | 'parent') => Promise<void>;
  onToggleReadOnly: (minutes: number) => Promise<void>;
  onLockScreenNow: () => Promise<void>;
  onRingDevice: () => Promise<void>;
  onFlashText: (text: string, durationSec: number) => Promise<void>;
  onFlashImage: (base64Jpeg: string, durationSec: number, caption: string) => Promise<void>;
  onApplyAppLock: (app: AppUsageEntry, minutes: number, explicitUntilMs?: number) => Promise<void>;
  onClearAllAppLocks: () => Promise<void>;
  onSetAppQuota: (app: AppUsageEntry, dailyLimitMinutes: number) => Promise<void>;
  onSetCurfew: (opts: {
    enabled: boolean;
    startMin: number;
    endMin: number;
    daysMask: number;
  }) => Promise<void>;
  onSetSchoolMode: (opts: { durationMinutes?: number; allowedPackages?: string[] }) => Promise<void>;
  onSetPlayStoreLock: (enabled: boolean) => Promise<void>;
  onSetAdminPin: (pin: string) => Promise<void>;
  onRespondTimeRequest: (
    timeRequestId: string,
    approve: boolean,
    grantMinutes?: number
  ) => Promise<void>;
  onRespondUnpair: (approve: boolean) => Promise<void>;
  onUpdateAdvanced: (opts: {
    globalDailyLimitMinutes?: number;
    globalDailyBonusDelta?: number;
    reelsSwipeLimit?: number;
    reelsCooldownMin?: number;
    resetReelsCooldown?: boolean;
    feedKillerTargets?: string[];
    surgicalSettingsPinEnabled?: boolean;
    backdoorGuardEnabled?: boolean;
    multiWindowGuardEnabled?: boolean;
    quickSettingsGuardEnabled?: boolean;
    incognitoBlockEnabled?: boolean;
    parentQuarantineNewApps?: boolean;
    mandatoryMessageText?: string;
    clearMandatoryMessage?: boolean;
  }) => Promise<void>;
}

const DAY_LABELS = ['L', 'M', 'M', 'J', 'V', 'S', 'D'];
const FEED_TARGETS = [
  { id: 'tiktok_feed', label: 'TikTok' },
  { id: 'yt_shorts', label: 'YouTube Shorts' },
  { id: 'ig_reels', label: 'Instagram Reels' },
  { id: 'snap_spotlight', label: 'Snap Spotlight' },
];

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

function minToTimeStr(min: number): string {
  const h = Math.floor(min / 60) % 24;
  const m = min % 60;
  return `${h.toString().padStart(2, '0')}:${m.toString().padStart(2, '0')}`;
}

function timeStrToMin(str: string, fallback: number): number {
  const parts = str.split(':');
  if (parts.length !== 2) return fallback;
  const h = parseInt(parts[0], 10);
  const m = parseInt(parts[1], 10);
  if (Number.isNaN(h) || Number.isNaN(m)) return fallback;
  return Math.max(0, Math.min(1439, h * 60 + m));
}

function getUntilMidnightMs(): number {
  const d = new Date();
  d.setHours(23, 59, 59, 999);
  return d.getTime();
}

export const MobileHomeView: React.FC<MobileHomeViewProps> = ({
  portalState,
  telemetry,
  screenTime,
  screenTimeLoading,
  nowMs,
  offlineQueueCount,
  feedback,
  onDismissFeedback,
  onRefresh,
  onSelectMode,
  onToggleReadOnly,
  onLockScreenNow,
  onRingDevice,
  onFlashText,
  onFlashImage,
  onApplyAppLock,
  onClearAllAppLocks,
  onSetAppQuota,
  onSetCurfew,
  onSetSchoolMode,
  onSetPlayStoreLock,
  onSetAdminPin,
  onRespondTimeRequest,
  onRespondUnpair,
  onUpdateAdvanced,
}) => {
  const [activeDrawer, setActiveDrawer] = useState<'none' | 'freeze' | 'overlay'>('none');
  const [appSearch, setAppSearch] = useState('');
  const [expandedPkg, setExpandedPkg] = useState<string | null>(null);
  const [settingsOpen, setSettingsOpen] = useState(false);

  // Curfew local form state
  const [curfewStart, setCurfewStart] = useState('21:30');
  const [curfewEnd, setCurfewEnd] = useState('07:00');
  const [curfewDays, setCurfewDays] = useState(127);
  const [newPin, setNewPin] = useState('');

  useEffect(() => {
    if (screenTime?.curfew) {
      setCurfewStart(minToTimeStr(screenTime.curfew.startMin));
      setCurfewEnd(minToTimeStr(screenTime.curfew.endMin));
      setCurfewDays(screenTime.curfew.daysMask || 127);
    }
  }, [screenTime?.curfew]);

  const pausedUntil = screenTime?.screenPausedUntilMs ?? telemetry?.screenPausedUntilMs ?? 0;
  const parentFreeUntil = screenTime?.parentFreeModeUntilMs ?? 0;
  const readOnlyUntil = screenTime?.readOnlyUntilMs ?? 0;
  const schoolUntil = screenTime?.schoolMode?.untilMs ?? telemetry?.schoolModeUntilMs ?? 0;

  const isLockedMode = pausedUntil > nowMs;
  const isParentMode = !isLockedMode && parentFreeUntil > nowMs;
  const activeMode: 'locked' | 'child' | 'parent' = isLockedMode
    ? 'locked'
    : isParentMode
      ? 'parent'
      : 'child';

  const isReadOnly = readOnlyUntil > nowMs;
  const isSchool = schoolUntil > nowMs;
  const isOnline = portalState !== 'offline' && portalState !== 'connecting';
  const pendingReqs = screenTime?.pendingRequests ?? [];
  const apps = screenTime?.apps ?? [];
  const blockedApps = apps.filter((a) => a.blockedUntilMs > nowMs || a.quotaExceeded);

  const globalDailyLimit = screenTime?.globalDailyLimitMinutes ?? 0;
  const globalDailyEffective = screenTime?.globalDailyEffectiveMinutes ?? globalDailyLimit;
  const globalDailyBonus = screenTime?.globalDailyBonusMinutes ?? 0;
  const usedTodayMin = Math.floor((screenTime?.totalScreenTimeSec ?? 0) / 60);
  const capPct =
    globalDailyEffective > 0 ? Math.min(100, Math.round((usedTodayMin / globalDailyEffective) * 100)) : 0;

  const playStoreLocked = Boolean(screenTime?.blockSettingsAndStore);
  const surgicalPinOn = screenTime?.surgicalSettingsPinEnabled ?? true;
  const backdoorOn = screenTime?.backdoorGuardEnabled ?? true;
  const incognitoOn = screenTime?.incognitoBlockEnabled ?? true;
  const quarantineOn = screenTime?.parentQuarantineNewApps ?? false;
  const reelsLimit = screenTime?.reelsSwipeLimit ?? 0;
  const reelsToday = screenTime?.reelsSwipesToday ?? 0;
  const feedKillers = screenTime?.feedKillerTargets ?? [];
  const curfewEnabled = Boolean(screenTime?.curfew?.enabled);

  const filteredApps = apps.filter((a) => {
    const q = appSearch.trim().toLowerCase();
    return !q || a.appName.toLowerCase().includes(q) || a.packageName.toLowerCase().includes(q);
  });

  return (
    <div className="space-y-4">
      {/* Feedback Banner */}
      {feedback && (
        <div
          className={`flex items-center justify-between gap-2 rounded-xl border px-3.5 py-2.5 text-xs ${
            feedback.ok
              ? 'border-emerald-200 bg-emerald-50 text-emerald-800 dark:border-emerald-500/30 dark:bg-emerald-500/10 dark:text-emerald-200'
              : 'border-rose-200 bg-rose-50 text-rose-800 dark:border-rose-500/30 dark:bg-rose-500/10 dark:text-rose-200'
          }`}
        >
          <span>{feedback.text}</span>
          <button type="button" onClick={onDismissFeedback} className="shrink-0 opacity-70 hover:opacity-100">
            <X className="h-3.5 w-3.5" />
          </button>
        </div>
      )}

      {/* Offline Queue / Silence Notice */}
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
                Demande de dissociation
              </div>
              <p className="mt-0.5 text-rose-700 dark:text-rose-200/80">
                L’enfant demande l’autorisation de retirer la protection.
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

      {/* Pending +15 min Requests */}
      {pendingReqs.length > 0 && (
        <div className="sc-card space-y-2.5 border-blue-200 bg-blue-50/60 p-4 dark:border-blue-500/30 dark:bg-blue-500/10">
          <div className="text-xs font-semibold text-blue-900 dark:text-blue-100">
            Demandes de l’enfant ({pendingReqs.length})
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

      {/* ==================== CARD 1: CONTROL MODES & 4 DIRECT ACTIONS ==================== */}
      <div className="sc-card space-y-4 p-4">
        <div className="flex items-center justify-between gap-2">
          <span className="sc-section-label">Mode de contrôle</span>
          <span className="sc-tabular text-xs font-medium text-gray-600 dark:text-gray-300">
            {activeMode === 'locked'
              ? `Verrouillé${formatRemaining(pausedUntil, nowMs) ? ` · ${formatRemaining(pausedUntil, nowMs)}` : ''}`
              : activeMode === 'parent'
                ? `Libre${formatRemaining(parentFreeUntil, nowMs) ? ` · ${formatRemaining(parentFreeUntil, nowMs)}` : ''}`
                : isOnline
                  ? 'Règles actives'
                  : 'Hors ligne'}
          </span>
        </div>

        {/* Big Comfortable 3-Mode Switch */}
        <div className="sc-segment grid-cols-3">
          <button
            type="button"
            onClick={() => void onSelectMode('locked')}
            className={`flex items-center justify-center gap-1.5 rounded-[10px] py-3 text-xs font-semibold transition ${
              activeMode === 'locked'
                ? 'bg-rose-600 text-white sc-solid-white shadow-sm'
                : 'text-gray-600 dark:text-gray-300'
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
                ? 'bg-white text-gray-900 shadow-sm dark:bg-[#232a38] dark:text-white'
                : 'text-gray-600 dark:text-gray-300'
            }`}
          >
            <ShieldCheck
              className={`h-4 w-4 shrink-0 ${
                activeMode === 'child' ? 'text-emerald-600 dark:text-emerald-400' : ''
              }`}
            />
            <span>Enfant</span>
          </button>
          <button
            type="button"
            onClick={() => void onSelectMode('parent')}
            className={`flex items-center justify-center gap-1.5 rounded-[10px] py-3 text-xs font-semibold transition ${
              activeMode === 'parent'
                ? 'bg-blue-600 text-white sc-solid-white shadow-sm'
                : 'text-gray-600 dark:text-gray-300'
            }`}
          >
            <Unlock className="h-4 w-4 shrink-0" />
            <span>Parent</span>
          </button>
        </div>

        {/* Spacious 2x2 Thumb-Friendly Direct Actions */}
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
              <div className="truncate">Image / Message</div>
              <div className="text-[11px] font-normal text-gray-500 dark:text-gray-400">
                Imposer à l’écran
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
            <BellRing className="h-4 w-4 shrink-0 text-gray-500 dark:text-gray-400" />
            <div className="min-w-0">
              <div className="truncate">{telemetry?.ringingActive ? 'Arrêter sonnerie' : 'Faire sonner'}</div>
              <div className="text-[11px] font-normal opacity-70">Alerte sonore</div>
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
              <div className="text-[11px] font-normal text-gray-500 dark:text-gray-400">Mise en veille</div>
            </div>
          </button>
        </div>

        {/* Inline Clean Freeze Drawer */}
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

        {/* Inline Clean Imposed Image / Flash / Mandatory Message Drawer */}
        {activeDrawer === 'overlay' && (
          <div className="rounded-xl border border-gray-200 bg-gray-50/80 p-3.5 dark:border-white/10 dark:bg-white/[0.03]">
            <ScreenFlashCard
              embedded
              onClose={() => setActiveDrawer('none')}
              onFlashText={onFlashText}
              onFlashImage={onFlashImage}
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

      {/* ==================== CARD 2: SCREEN TIME + 7-DAY CHART + DAILY CAP ==================== */}
      <div className="sc-card space-y-4 p-4">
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
          <button
            type="button"
            disabled={screenTimeLoading}
            onClick={() => void onRefresh()}
            className="inline-flex h-8 w-8 items-center justify-center rounded-lg border border-gray-200 bg-white text-gray-500 dark:border-white/10 dark:bg-white/[0.04]"
            aria-label="Actualiser temps d'écran"
          >
            <RefreshCw className={`h-3.5 w-3.5 ${screenTimeLoading ? 'animate-spin' : ''}`} />
          </button>
        </div>

        {/* Clean 7-Day Mini Bars */}
        {screenTime?.weeklyHistory && screenTime.weeklyHistory.length > 0 && (
          <div className="grid grid-cols-7 items-end gap-1.5 pt-1">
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
                    <div className="flex h-12 w-full items-end rounded-md bg-gray-100 p-0.5 dark:bg-white/[0.05]">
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
        )}

        {/* Daily Global Cap */}
        <div className="space-y-2.5 border-t border-gray-100 pt-3.5 dark:border-white/[0.06]">
          <div className="flex flex-wrap items-center justify-between gap-2 text-xs">
            <span className="font-semibold text-gray-900 dark:text-white">
              Limite quotidienne
            </span>
            {globalDailyLimit > 0 && (
              <div className="flex items-center gap-1">
                {[-15, 15, 30].map((d) => (
                  <button
                    key={d}
                    type="button"
                    onClick={() => void onUpdateAdvanced({ globalDailyBonusDelta: d })}
                    className={`sc-tabular rounded-md border px-2 py-0.5 text-[11px] font-semibold ${
                      d < 0
                        ? 'border-rose-200 bg-rose-50 text-rose-700 dark:border-rose-500/30 dark:bg-rose-500/10 dark:text-rose-300'
                        : 'border-emerald-200 bg-emerald-50 text-emerald-700 dark:border-emerald-500/30 dark:bg-emerald-500/10 dark:text-emerald-300'
                    }`}
                  >
                    {d > 0 ? `+${d}m` : `${d}m`}
                  </button>
                ))}
              </div>
            )}
          </div>

          <div className="sc-segment grid-cols-5">
            {[
              { min: 0, label: 'Libre' },
              { min: 60, label: '1h' },
              { min: 120, label: '2h' },
              { min: 180, label: '3h' },
              { min: 240, label: '4h' },
            ].map((opt) => (
              <button
                key={opt.min}
                type="button"
                onClick={() => void onUpdateAdvanced({ globalDailyLimitMinutes: opt.min })}
                className={`rounded-lg py-2 text-xs font-medium transition ${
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
            <div className="space-y-1">
              <div className="sc-tabular flex justify-between text-[11px] text-gray-500 dark:text-gray-400">
                <span>
                  Utilisé : {usedTodayMin} / {globalDailyEffective} min
                  {globalDailyBonus !== 0
                    ? ` (${globalDailyBonus > 0 ? `+${globalDailyBonus}` : globalDailyBonus}m)`
                    : ''}
                </span>
                <span>{capPct}%</span>
              </div>
              <div className="h-1.5 w-full overflow-hidden rounded-full bg-gray-100 dark:bg-white/10">
                <div
                  className={`h-full rounded-full ${
                    capPct >= 100 ? 'bg-rose-600' : capPct >= 80 ? 'bg-amber-500' : 'bg-blue-600'
                  }`}
                  style={{ width: `${Math.max(4, capPct)}%` }}
                />
              </div>
            </div>
          )}
        </div>
      </div>

      {/* ==================== CARD 3: APPLICATIONS & QUOTAS ==================== */}
      <div className="sc-card p-4">
        <div className="flex items-center justify-between gap-2">
          <h2 className="text-sm font-semibold text-gray-900 dark:text-white">
            Applications ({apps.length})
          </h2>
          {blockedApps.length > 0 && (
            <button
              type="button"
              onClick={() => void onClearAllAppLocks()}
              className="rounded-lg border border-gray-200 bg-white px-2.5 py-1 text-xs font-medium text-gray-700 hover:bg-gray-50 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200"
            >
              Tout débloquer ({blockedApps.length})
            </button>
          )}
        </div>

        <div className="relative mt-3">
          <Search className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-gray-400" />
          <input
            type="text"
            value={appSearch}
            onChange={(e) => setAppSearch(e.target.value)}
            placeholder="Rechercher une application…"
            className="w-full rounded-xl border border-gray-200 bg-gray-50 py-2.5 pl-9 pr-3 text-xs text-gray-900 placeholder-gray-400 focus:border-blue-500 focus:bg-white focus:outline-none dark:border-white/10 dark:bg-white/[0.04] dark:text-white"
          />
        </div>

        {screenTimeLoading && !screenTime ? (
          <div className="flex items-center justify-center py-8 text-xs text-gray-500">
            <RefreshCw className="mr-2 h-4 w-4 animate-spin" />
            Chargement…
          </div>
        ) : (
          <div className="mt-3 max-h-[380px] divide-y divide-gray-100 overflow-y-auto rounded-xl border border-gray-200 bg-white dark:divide-white/[0.06] dark:border-white/[0.08] dark:bg-white/[0.02]">
            {filteredApps.map((app) => {
              const isTimedBlocked = app.blockedUntilMs > nowMs;
              const isQuotaHit = Boolean(app.quotaExceeded);
              const isBlocked = isTimedBlocked || isQuotaHit;
              const hasQuota = (app.dailyLimitMinutes ?? 0) > 0;
              const isOpen = expandedPkg === app.packageName;

              return (
                <div key={app.packageName} className="px-3.5 py-3">
                  <div className="flex items-center justify-between gap-2.5">
                    <button
                      type="button"
                      onClick={() => setExpandedPkg(isOpen ? null : app.packageName)}
                      className="min-w-0 flex-1 text-left"
                    >
                      <div className="flex items-center gap-2">
                        <span className="truncate text-xs font-semibold text-gray-900 dark:text-white">
                          {app.appName}
                        </span>
                        {isBlocked && (
                          <span className="shrink-0 rounded bg-rose-50 px-1.5 py-0.5 text-[10px] font-semibold text-rose-700 dark:bg-rose-500/15 dark:text-rose-300">
                            {isTimedBlocked ? formatRemaining(app.blockedUntilMs, nowMs) || 'Bloqué' : 'Quota'}
                          </span>
                        )}
                      </div>
                      <div className="sc-tabular mt-0.5 text-[11px] text-gray-500 dark:text-gray-400">
                        {formatDuration(app.usageSecondsToday)}
                        {hasQuota ? ` · Limite ${app.dailyLimitMinutes} min/j` : ''}
                      </div>
                    </button>

                    <button
                      type="button"
                      onClick={() =>
                        void onApplyAppLock(
                          app,
                          isTimedBlocked ? 0 : 1440,
                          isTimedBlocked ? undefined : getUntilMidnightMs()
                        )
                      }
                      className={`shrink-0 rounded-lg px-3 py-1.5 text-xs font-semibold transition ${
                        isTimedBlocked
                          ? 'bg-emerald-600 text-white sc-solid-white'
                          : 'border border-gray-200 bg-gray-50 text-gray-800 hover:bg-gray-100 dark:border-white/10 dark:bg-white/[0.06] dark:text-gray-100'
                      }`}
                    >
                      {isTimedBlocked ? 'Débloquer' : 'Bloquer'}
                    </button>
                  </div>

                  {isOpen && (
                    <div className="mt-3 space-y-2.5 border-t border-gray-100 pt-2.5 dark:border-white/[0.06]">
                      <div>
                        <div className="mb-1.5 text-[11px] font-medium text-gray-500">
                          Bloquer temporairement :
                        </div>
                        <div className="grid grid-cols-4 gap-1.5">
                          {[
                            { min: 30, label: '30m' },
                            { min: 60, label: '1h' },
                            { min: 180, label: '3h' },
                            { min: 0, label: 'Minuit', midnight: true },
                          ].map((opt) => (
                            <button
                              key={opt.label}
                              type="button"
                              onClick={() =>
                                void onApplyAppLock(
                                  app,
                                  opt.midnight ? 1440 : opt.min,
                                  opt.midnight ? getUntilMidnightMs() : undefined
                                )
                              }
                              className="rounded-lg border border-gray-200 bg-gray-50 py-1.5 text-xs font-medium text-gray-800 dark:border-white/10 dark:bg-white/[0.05] dark:text-gray-200"
                            >
                              {opt.label}
                            </button>
                          ))}
                        </div>
                      </div>

                      <div>
                        <div className="mb-1.5 text-[11px] font-medium text-gray-500">
                          Quota journalier :
                        </div>
                        <div className="grid grid-cols-5 gap-1.5">
                          {[
                            { min: 0, label: 'Libre' },
                            { min: 15, label: '15m' },
                            { min: 30, label: '30m' },
                            { min: 60, label: '1h' },
                            { min: 120, label: '2h' },
                          ].map((q) => (
                            <button
                              key={q.min}
                              type="button"
                              onClick={() => void onSetAppQuota(app, q.min)}
                              className={`rounded-lg border py-1.5 text-xs font-medium ${
                                (app.dailyLimitMinutes ?? 0) === q.min
                                  ? 'border-blue-600 bg-blue-600 text-white sc-solid-white'
                                  : 'border-gray-200 bg-gray-50 text-gray-800 dark:border-white/10 dark:bg-white/[0.05] dark:text-gray-200'
                              }`}
                            >
                              {q.label}
                            </button>
                          ))}
                        </div>
                      </div>
                    </div>
                  )}
                </div>
              );
            })}
          </div>
        )}
      </div>

      {/* ==================== CARD 4: QUICK RULES & SECURITY (CLEAN COLLAPSIBLE ACCORDION) ==================== */}
      <div className="sc-card overflow-hidden">
        <button
          type="button"
          onClick={() => setSettingsOpen((v) => !v)}
          className="flex w-full items-center justify-between gap-3 px-4 py-3.5 text-left transition hover:bg-gray-50 dark:hover:bg-white/[0.02]"
        >
          <div className="flex items-center gap-2.5">
            <ShieldCheck className="h-4 w-4 text-emerald-600 dark:text-emerald-400" />
            <div>
              <div className="text-sm font-semibold text-gray-900 dark:text-white">
                Horaires, Play Store & Sécurité
              </div>
              <div className="text-xs text-gray-500 dark:text-gray-400">
                Couvre-feu, École, Play Store, TikTok/Shorts, Anti-désinstallation, PIN
              </div>
            </div>
          </div>
          {settingsOpen ? (
            <ChevronUp className="h-4 w-4 text-gray-400" />
          ) : (
            <ChevronDown className="h-4 w-4 text-gray-400" />
          )}
        </button>

        {settingsOpen && (
          <div className="divide-y divide-gray-100 border-t border-gray-100 dark:divide-white/[0.06] dark:border-white/[0.06]">
            {/* Play Store Lock — Independent & Clear */}
            <button
              type="button"
              onClick={() => void onSetPlayStoreLock(!playStoreLocked)}
              className="flex w-full items-center justify-between gap-3 px-4 py-3.5 text-left"
            >
              <div>
                <div className="text-xs font-semibold text-gray-900 dark:text-white">
                  Verrouiller le Play Store
                </div>
                <div className="text-[11px] text-gray-500 dark:text-gray-400">
                  Bloque l’ouverture du Play Store (indépendant de la protection SentinelCam)
                </div>
              </div>
              <span
                className="sc-switch"
                data-variant="danger"
                data-checked={playStoreLocked ? 'true' : 'false'}
              >
                <span className="sc-switch-thumb" />
              </span>
            </button>

            {/* Anti-Uninstall Core Switches */}
            <button
              type="button"
              onClick={() => void onUpdateAdvanced({ surgicalSettingsPinEnabled: !surgicalPinOn })}
              className="flex w-full items-center justify-between gap-3 px-4 py-3.5 text-left"
            >
              <div>
                <div className="text-xs font-semibold text-gray-900 dark:text-white">
                  Verrou Paramètres sensibles
                </div>
                <div className="text-[11px] text-gray-500 dark:text-gray-400">
                  Laisse Wi-Fi/Son libres mais bloque Admin, Accessibilité, Date et Reset
                </div>
              </div>
              <span className="sc-switch" data-checked={surgicalPinOn ? 'true' : 'false'}>
                <span className="sc-switch-thumb" />
              </span>
            </button>

            <button
              type="button"
              onClick={() => void onUpdateAdvanced({ backdoorGuardEnabled: !backdoorOn })}
              className="flex w-full items-center justify-between gap-3 px-4 py-3.5 text-left"
            >
              <div>
                <div className="text-xs font-semibold text-gray-900 dark:text-white">
                  Protection anti-désinstallation
                </div>
                <div className="text-[11px] text-gray-500 dark:text-gray-400">
                  Empêche de désinstaller SentinelCam via Paramètres, Lanceur ou Play Store
                </div>
              </div>
              <span className="sc-switch" data-checked={backdoorOn ? 'true' : 'false'}>
                <span className="sc-switch-thumb" />
              </span>
            </button>

            <button
              type="button"
              onClick={() => void onUpdateAdvanced({ parentQuarantineNewApps: !quarantineOn })}
              className="flex w-full items-center justify-between gap-3 px-4 py-3.5 text-left"
            >
              <div>
                <div className="text-xs font-semibold text-gray-900 dark:text-white">
                  Quarantaine des nouvelles applis
                </div>
                <div className="text-[11px] text-gray-500 dark:text-gray-400">
                  Bloque toute nouvelle appli installée jusqu’à votre accord
                </div>
              </div>
              <span className="sc-switch" data-checked={quarantineOn ? 'true' : 'false'}>
                <span className="sc-switch-thumb" />
              </span>
            </button>

            <button
              type="button"
              onClick={() => void onUpdateAdvanced({ incognitoBlockEnabled: !incognitoOn })}
              className="flex w-full items-center justify-between gap-3 px-4 py-3.5 text-left"
            >
              <div>
                <div className="text-xs font-semibold text-gray-900 dark:text-white">
                  Bloquer la navigation privée
                </div>
                <div className="text-[11px] text-gray-500 dark:text-gray-400">
                  Ferme les onglets Incognito dans les navigateurs
                </div>
              </div>
              <span className="sc-switch" data-checked={incognitoOn ? 'true' : 'false'}>
                <span className="sc-switch-thumb" />
              </span>
            </button>

            {/* TikTok / Shorts / Reels Swipe Limit + Feed Killer */}
            <div className="space-y-3 p-4">
              <div className="flex items-center justify-between gap-2">
                <div className="flex items-center gap-2 text-xs font-semibold text-gray-900 dark:text-white">
                  <Flame className="h-4 w-4 text-rose-500" />
                  <span>Vidéos courtes (TikTok / Shorts / Reels)</span>
                </div>
                <span className="sc-tabular text-[11px] text-gray-500">{reelsToday} swipes auj.</span>
              </div>
              <div className="sc-segment grid-cols-4">
                {[
                  { val: 0, label: 'Libre' },
                  { val: 10, label: '10' },
                  { val: 20, label: '20' },
                  { val: 35, label: '35' },
                ].map((opt) => (
                  <button
                    key={opt.val}
                    type="button"
                    onClick={() => void onUpdateAdvanced({ reelsSwipeLimit: opt.val })}
                    className={`rounded-lg py-1.5 text-xs font-medium ${
                      reelsLimit === opt.val
                        ? 'bg-white text-gray-900 shadow-sm dark:bg-[#232a38] dark:text-white'
                        : 'text-gray-500 dark:text-gray-400'
                    }`}
                  >
                    {opt.val === 0 ? opt.label : `${opt.label} vidéos`}
                  </button>
                ))}
              </div>
              <div className="flex flex-wrap gap-1.5">
                {FEED_TARGETS.map((fk) => {
                  const active = feedKillers.includes(fk.id);
                  return (
                    <button
                      key={fk.id}
                      type="button"
                      onClick={() => {
                        const next = active
                          ? feedKillers.filter((x) => x !== fk.id)
                          : [...feedKillers, fk.id];
                        void onUpdateAdvanced({ feedKillerTargets: next });
                      }}
                      className={`rounded-lg border px-2.5 py-1.5 text-xs font-medium transition ${
                        active
                          ? 'border-rose-600 bg-rose-600 text-white sc-solid-white'
                          : 'border-gray-200 bg-white text-gray-700 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-300'
                      }`}
                    >
                      {fk.label}
                    </button>
                  );
                })}
              </div>
            </div>

            {/* Night Curfew */}
            <div className="space-y-3 p-4">
              <div className="flex items-center justify-between">
                <div className="flex items-center gap-2 text-xs font-semibold text-gray-900 dark:text-white">
                  <Moon className="h-4 w-4 text-blue-600 dark:text-blue-400" />
                  <span>Couvre-feu nuit</span>
                </div>
                <button
                  type="button"
                  onClick={() =>
                    void onSetCurfew({
                      enabled: !curfewEnabled,
                      startMin: timeStrToMin(curfewStart, 21 * 60 + 30),
                      endMin: timeStrToMin(curfewEnd, 7 * 60),
                      daysMask: curfewDays,
                    })
                  }
                  className="sc-switch"
                  data-variant="accent"
                  data-checked={curfewEnabled ? 'true' : 'false'}
                >
                  <span className="sc-switch-thumb" />
                </button>
              </div>
              <div className="grid grid-cols-2 gap-2">
                <input
                  type="time"
                  value={curfewStart}
                  onChange={(e) => setCurfewStart(e.target.value)}
                  className="rounded-xl border border-gray-200 bg-white px-3 py-2 text-xs text-gray-900 dark:border-white/10 dark:bg-white/[0.04] dark:text-white"
                />
                <input
                  type="time"
                  value={curfewEnd}
                  onChange={(e) => setCurfewEnd(e.target.value)}
                  className="rounded-xl border border-gray-200 bg-white px-3 py-2 text-xs text-gray-900 dark:border-white/10 dark:bg-white/[0.04] dark:text-white"
                />
              </div>
              <div className="grid grid-cols-7 gap-1.5">
                {DAY_LABELS.map((d, idx) => {
                  const bit = 1 << idx;
                  const on = (curfewDays & bit) !== 0;
                  return (
                    <button
                      key={idx}
                      type="button"
                      onClick={() => setCurfewDays((m) => (m & bit ? m & ~bit : m | bit))}
                      className={`h-9 rounded-lg text-xs font-semibold ${
                        on
                          ? 'bg-blue-600 text-white sc-solid-white'
                          : 'border border-gray-200 bg-white text-gray-600 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-300'
                      }`}
                    >
                      {d}
                    </button>
                  );
                })}
              </div>
              <button
                type="button"
                onClick={() =>
                  void onSetCurfew({
                    enabled: true,
                    startMin: timeStrToMin(curfewStart, 21 * 60 + 30),
                    endMin: timeStrToMin(curfewEnd, 7 * 60),
                    daysMask: curfewDays || 127,
                  })
                }
                className="w-full rounded-xl bg-slate-900 py-2 text-xs font-semibold text-white sc-solid-white dark:bg-blue-600"
              >
                Enregistrer le couvre-feu
              </button>
            </div>

            {/* School Mode */}
            <div className="space-y-2.5 p-4">
              <div className="flex items-center justify-between">
                <div className="flex items-center gap-2 text-xs font-semibold text-gray-900 dark:text-white">
                  <BookOpen className="h-4 w-4 text-blue-600 dark:text-blue-400" />
                  <span>Mode École</span>
                </div>
                {isSchool && (
                  <span className="sc-tabular text-xs font-semibold text-blue-600 dark:text-blue-400">
                    Reste {formatRemaining(schoolUntil, nowMs)}
                  </span>
                )}
              </div>
              <div className="grid grid-cols-4 gap-1.5">
                {[
                  { min: 0, label: 'Arrêter' },
                  { min: 60, label: '1h' },
                  { min: 120, label: '2h' },
                  { min: 240, label: '4h' },
                ].map((opt) => (
                  <button
                    key={opt.min}
                    type="button"
                    onClick={() => void onSetSchoolMode({ durationMinutes: opt.min })}
                    className={`rounded-lg border py-1.5 text-xs font-medium ${
                      opt.min === 0 && isSchool
                        ? 'border-rose-600 bg-rose-600 text-white sc-solid-white'
                        : 'border-gray-200 bg-white text-gray-700 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200'
                    }`}
                  >
                    {opt.label}
                  </button>
                ))}
              </div>
            </div>

            {/* Admin PIN */}
            <div className="p-4">
              <div className="mb-2 flex items-center gap-2 text-xs font-semibold text-gray-900 dark:text-white">
                <KeyRound className="h-4 w-4 text-gray-500" />
                <span>Code PIN administrateur</span>
              </div>
              <form
                onSubmit={(e) => {
                  e.preventDefault();
                  if (newPin.trim().length < 4) return;
                  void onSetAdminPin(newPin.trim());
                  setNewPin('');
                }}
                className="flex gap-2"
              >
                <input
                  type="password"
                  maxLength={12}
                  value={newPin}
                  onChange={(e) => setNewPin(e.target.value)}
                  placeholder="Nouveau PIN (4 à 12 car.)"
                  className="min-w-0 flex-1 rounded-xl border border-gray-200 bg-white px-3 py-2 text-xs text-gray-900 placeholder-gray-400 focus:border-blue-500 focus:outline-none dark:border-white/10 dark:bg-white/[0.04] dark:text-white"
                />
                <button
                  type="submit"
                  disabled={newPin.trim().length < 4}
                  className="shrink-0 rounded-xl bg-slate-900 px-3.5 py-2 text-xs font-semibold text-white sc-solid-white disabled:opacity-35 dark:bg-blue-600"
                >
                  Enregistrer
                </button>
              </form>
            </div>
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
              <strong>Autorisation manquante sur le téléphone enfant</strong> — ouvrez SentinelCam sur
              le téléphone enfant pour finaliser l’accès Temps d’écran, Superposition, Accessibilité ou Admin.
            </div>
          </div>
        )}
    </div>
  );
};
