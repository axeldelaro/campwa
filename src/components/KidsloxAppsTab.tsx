import React, { useState } from 'react';
import {
  ExternalLink,
  Gamepad2,
  Globe,
  Info,
  PlaySquare,
  RefreshCw,
  Search,
  ShieldCheck,
  ShoppingBag,
  Trash2,
  Users,
} from 'lucide-react';
import type { AppUsageEntry, DataScreenTimeMsg } from '../types/sentinel';

interface KidsloxAppsTabProps {
  screenTime: DataScreenTimeMsg | null;
  loading: boolean;
  nowMs: number;
  onApplyAppLock: (app: AppUsageEntry, minutes: number, explicitUntilMs?: number) => Promise<void>;
  onClearAllAppLocks: () => Promise<void>;
  onSetAppQuota: (app: AppUsageEntry, dailyLimitMinutes: number) => Promise<void>;
  onLaunchApp?: (packageName: string) => Promise<void>;
  onUninstallApp?: (packageName: string) => Promise<void>;
  onUpdateAdvanced: (opts: {
    blockedAppCategories?: string[];
    parentQuarantineNewApps?: boolean;
  }) => Promise<void>;
}

const APP_CATEGORY_ITEMS = [
  { id: 'social', label: 'Réseaux sociaux', desc: 'TikTok, Insta, Snap…', Icon: Users },
  { id: 'games', label: 'Jeux', desc: 'Roblox, Brawl Stars…', Icon: Gamepad2 },
  { id: 'video', label: 'Vidéo & Stream', desc: 'YouTube, Twitch, Netflix', Icon: PlaySquare },
  { id: 'browsers', label: 'Navigateurs', desc: 'Chrome, Firefox, Edge', Icon: Globe },
  { id: 'shopping', label: 'Shopping', desc: 'Amazon, Shein, Vinted', Icon: ShoppingBag },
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

function getUntilMidnightMs(): number {
  const d = new Date();
  d.setHours(23, 59, 59, 999);
  return d.getTime();
}

export const KidsloxAppsTab: React.FC<KidsloxAppsTabProps> = ({
  screenTime,
  loading,
  nowMs,
  onApplyAppLock,
  onClearAllAppLocks,
  onSetAppQuota,
  onLaunchApp,
  onUninstallApp,
  onUpdateAdvanced,
}) => {
  const [search, setSearch] = useState('');
  const [expandedPkg, setExpandedPkg] = useState<string | null>(null);

  const apps = screenTime?.apps ?? [];
  const blockedApps = apps.filter((a) => a.blockedUntilMs > nowMs || a.quotaExceeded);
  const blockedCategories = screenTime?.blockedAppCategories ?? [];
  const quarantineOn = Boolean(screenTime?.parentQuarantineNewApps);

  const filteredApps = apps.filter((a) => {
    const q = search.trim().toLowerCase();
    return !q || a.appName.toLowerCase().includes(q) || a.packageName.toLowerCase().includes(q);
  });

  const toggleCategory = (catId: string) => {
    const next = blockedCategories.includes(catId)
      ? blockedCategories.filter((c) => c !== catId)
      : [...blockedCategories, catId];
    void onUpdateAdvanced({ blockedAppCategories: next });
  };

  return (
    <div className="space-y-4">
      {/* ==================== CARD 1: 1-CLICK APP CATEGORIES & QUARANTINE ==================== */}
      <div className="sc-card space-y-3.5 p-4">
        <div className="flex items-center justify-between gap-2">
          <span className="text-xs font-semibold text-gray-900 dark:text-white">
            Bloquer par catégorie
          </span>
          <span className="sc-tabular text-[11px] text-gray-500 dark:text-gray-400">
            {blockedCategories.length}/{APP_CATEGORY_ITEMS.length} bloquée(s)
          </span>
        </div>

        <div className="grid grid-cols-2 gap-2 sm:grid-cols-3">
          {APP_CATEGORY_ITEMS.map(({ id, label, desc, Icon }) => {
            const active = blockedCategories.includes(id);
            return (
              <button
                key={id}
                type="button"
                onClick={() => toggleCategory(id)}
                className={`flex flex-col items-start rounded-xl border p-3 text-left transition ${
                  active
                    ? 'border-rose-200 bg-rose-50/75 dark:border-rose-500/35 dark:bg-rose-500/10'
                    : 'border-gray-200 bg-white hover:bg-gray-50 dark:border-white/[0.08] dark:bg-white/[0.02]'
                }`}
              >
                <div className="flex w-full items-center justify-between">
                  <Icon
                    className={`h-4 w-4 ${
                      active ? 'text-rose-600 dark:text-rose-400' : 'text-gray-400'
                    }`}
                  />
                  <span
                    className={`h-2 w-2 rounded-full ${
                      active ? 'bg-rose-600' : 'bg-gray-300 dark:bg-gray-600'
                    }`}
                  />
                </div>
                <div className="mt-2 text-xs font-semibold text-gray-900 dark:text-white">
                  {label}
                </div>
                <div className="mt-0.5 text-[10px] text-gray-500 dark:text-gray-400">{desc}</div>
              </button>
            );
          })}
        </div>

        <button
          type="button"
          onClick={() => void onUpdateAdvanced({ parentQuarantineNewApps: !quarantineOn })}
          className="flex w-full items-center justify-between gap-3 rounded-xl border border-gray-200 bg-gray-50/70 px-3.5 py-3 text-left transition hover:bg-gray-100 dark:border-white/[0.08] dark:bg-white/[0.03]"
        >
          <div className="flex min-w-0 items-center gap-2.5">
            <ShieldCheck className="h-4 w-4 shrink-0 text-blue-600 dark:text-blue-400" />
            <div className="min-w-0">
              <div className="text-xs font-semibold text-gray-900 dark:text-white">
                Quarantaine des nouvelles applis
              </div>
              <div className="truncate text-[11px] text-gray-500 dark:text-gray-400">
                Bloque toute nouvelle appli installée jusqu’à validation
              </div>
            </div>
          </div>
          <span className="sc-switch" data-checked={quarantineOn ? 'true' : 'false'}>
            <span className="sc-switch-thumb" />
          </span>
        </button>
      </div>

      {/* ==================== CARD 2: INDIVIDUAL APPS & QUOTAS ==================== */}
      <div className="sc-card p-4">
        <div className="flex items-center justify-between gap-2">
          <h2 className="text-sm font-semibold text-gray-900 dark:text-white">
            Applications ({apps.length})
          </h2>
          {blockedApps.length > 0 && (
            <button
              type="button"
              onClick={() => void onClearAllAppLocks()}
              className="rounded-lg border border-gray-200 bg-white px-2.5 py-1 text-xs font-semibold text-gray-700 hover:bg-gray-50 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200"
            >
              Tout débloquer ({blockedApps.length})
            </button>
          )}
        </div>

        <div className="relative mt-3">
          <Search className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-gray-400" />
          <input
            type="text"
            value={search}
            onChange={(e) => setSearch(e.target.value)}
            placeholder="Rechercher une application…"
            className="w-full rounded-xl border border-gray-200 bg-gray-50 py-2.5 pl-9 pr-3 text-xs text-gray-900 placeholder-gray-400 focus:border-blue-500 focus:bg-white focus:outline-none dark:border-white/10 dark:bg-white/[0.04] dark:text-white"
          />
        </div>

        {loading && !screenTime ? (
          <div className="flex items-center justify-center py-10 text-xs text-gray-500">
            <RefreshCw className="mr-2 h-4 w-4 animate-spin" />
            Chargement…
          </div>
        ) : (
          <div className="mt-3 max-h-[440px] divide-y divide-gray-100 overflow-y-auto rounded-xl border border-gray-200 bg-white dark:divide-white/[0.06] dark:border-white/[0.08] dark:bg-white/[0.02]">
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
                            {isTimedBlocked
                              ? formatRemaining(app.blockedUntilMs, nowMs) || 'Bloqué'
                              : 'Quota'}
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

                      {(onLaunchApp || onUninstallApp) && (
                        <div className="flex items-center gap-2 border-t border-gray-100 pt-2.5 dark:border-white/[0.06]">
                          {onLaunchApp && (
                            <button
                              type="button"
                              onClick={() => void onLaunchApp(app.packageName)}
                              className="inline-flex flex-1 items-center justify-center gap-1.5 rounded-lg border border-gray-200 bg-gray-50 py-1.5 text-[11px] font-semibold text-gray-800 transition hover:bg-gray-100 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200"
                            >
                              <ExternalLink className="h-3.5 w-3.5" />
                              <span>Ouvrir sur l’appareil</span>
                            </button>
                          )}
                          {onUninstallApp && (
                            <button
                              type="button"
                              onClick={() => void onUninstallApp(app.packageName)}
                              className="inline-flex items-center justify-center gap-1.5 rounded-lg border border-rose-200 bg-rose-50 px-3 py-1.5 text-[11px] font-semibold text-rose-700 transition hover:bg-rose-100 dark:border-rose-500/30 dark:bg-rose-500/10 dark:text-rose-300"
                            >
                              <Trash2 className="h-3.5 w-3.5" />
                              <span>Désinstaller</span>
                            </button>
                          )}
                        </div>
                      )}
                    </div>
                  )}
                </div>
              );
            })}
          </div>
        )}
      </div>

      {/* Reassurance Notice: Settings & Play Store Stay Free */}
      <div className="flex items-start gap-2.5 rounded-xl border border-gray-200 bg-white px-3.5 py-3 text-[11px] text-gray-600 dark:border-white/[0.08] dark:bg-[#131720] dark:text-gray-400">
        <Info className="mt-0.5 h-4 w-4 shrink-0 text-blue-600 dark:text-blue-400" />
        <span>
          Les <strong>Paramètres Android</strong> et le <strong>Play Store</strong> restent
          librement accessibles. Seuls les réglages liés à AdminHub et l’onglet{' '}
          <strong>Administrateur</strong> sont protégés par le code PIN.
        </span>
      </div>
    </div>
  );
};
