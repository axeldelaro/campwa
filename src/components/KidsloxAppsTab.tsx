import React, { useEffect, useMemo, useState } from 'react';
import {
  AppWindow,
  ExternalLink,
  Film,
  Gamepad2,
  Globe,
  Info,
  Layers,
  PlaySquare,
  Plus,
  RefreshCw,
  RotateCcw,
  Search,
  ShieldCheck,
  ShoppingBag,
  Trash2,
  Users,
  X,
} from 'lucide-react';
import type { AppUsageEntry, DataScreenTimeMsg } from '../types/sentinel';

export type AppsInnerSection = 'list' | 'filters' | 'groups';

interface KidsloxAppsTabProps {
  screenTime: DataScreenTimeMsg | null;
  loading: boolean;
  nowMs: number;
  activeSection?: AppsInnerSection;
  onChangeSection?: (section: AppsInnerSection) => void;
  onApplyAppLock: (app: AppUsageEntry, minutes: number, explicitUntilMs?: number) => Promise<void>;
  onClearAllAppLocks: () => Promise<void>;
  onSetAppQuota: (app: AppUsageEntry, dailyLimitMinutes: number) => Promise<void>;
  onSaveGroupQuota?: (opts: {
    id?: string;
    name?: string;
    packages?: string[];
    dailyLimitMinutes?: number;
    delete?: boolean;
  }) => Promise<void>;
  onLaunchApp?: (packageName: string) => Promise<void>;
  onUninstallApp?: (packageName: string) => Promise<void>;
  onUpdateAdvanced: (opts: {
    blockedAppCategories?: string[];
    parentQuarantineNewApps?: boolean;
    reelsSwipeLimit?: number;
    reelsCooldownMin?: number;
    resetReelsCooldown?: boolean;
  }) => Promise<void>;
}

const APP_CATEGORY_ITEMS = [
  { id: 'social', label: 'Réseaux sociaux', desc: 'TikTok, Insta, Snap…', Icon: Users },
  { id: 'games', label: 'Jeux', desc: 'Roblox, Brawl Stars…', Icon: Gamepad2 },
  { id: 'video', label: 'Vidéo & Stream', desc: 'YouTube, Twitch, Netflix', Icon: PlaySquare },
  { id: 'browsers', label: 'Navigateurs', desc: 'Chrome, Firefox, Edge', Icon: Globe },
  { id: 'shopping', label: 'Shopping', desc: 'Amazon, Shein, Vinted', Icon: ShoppingBag },
];

const SHORT_VIDEO_PRESET_PKGS = [
  'com.zhiliaoapp.musically',
  'com.ss.android.ugc.trill',
  'com.instagram.android',
  'com.snapchat.android',
  'com.google.android.youtube',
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
  activeSection = 'list',
  onChangeSection,
  onApplyAppLock,
  onClearAllAppLocks,
  onSetAppQuota,
  onSaveGroupQuota,
  onLaunchApp,
  onUninstallApp,
  onUpdateAdvanced,
}) => {
  const [section, setSection] = useState<AppsInnerSection>(activeSection);
  const [search, setSearch] = useState('');
  const [sortMode, setSortMode] = useState<'usage' | 'blocked' | 'az'>('usage');
  const [expandedPkg, setExpandedPkg] = useState<string | null>(null);

  useEffect(() => {
    setSection(activeSection);
  }, [activeSection]);

  const switchSection = (next: AppsInnerSection) => {
    setSection(next);
    onChangeSection?.(next);
  };

  // Group Quota Creator
  const [addingGroup, setAddingGroup] = useState(false);
  const [groupName, setGroupName] = useState('Réseaux & Vidéos');
  const [groupLimitMin, setGroupLimitMin] = useState(45);
  const [selectedGroupPkgs, setSelectedGroupPkgs] = useState<string[]>([]);

  const apps = screenTime?.apps ?? [];
  const groupQuotas = screenTime?.groupQuotas ?? [];
  const blockedApps = apps.filter((a) => a.blockedUntilMs > nowMs || a.quotaExceeded);
  const blockedCategories = screenTime?.blockedAppCategories ?? [];
  const quarantineOn = Boolean(screenTime?.parentQuarantineNewApps);

  const reelsLimit = screenTime?.reelsSwipeLimit ?? 0;
  const reelsSwipesToday = screenTime?.reelsSwipesToday ?? 0;
  const reelsCooldownRem = formatRemaining(screenTime?.reelsCooldownUntilMs, nowMs);

  const filteredApps = useMemo(() => {
    const q = search.trim().toLowerCase();
    const base = apps.filter(
      (a) => !q || a.appName.toLowerCase().includes(q) || a.packageName.toLowerCase().includes(q)
    );
    return [...base].sort((a, b) => {
      if (sortMode === 'az') {
        return a.appName.localeCompare(b.appName, 'fr', { sensitivity: 'base' });
      }
      if (sortMode === 'blocked') {
        const aBlk = a.blockedUntilMs > nowMs || a.quotaExceeded ? 1 : 0;
        const bBlk = b.blockedUntilMs > nowMs || b.quotaExceeded ? 1 : 0;
        if (bBlk !== aBlk) return bBlk - aBlk;
      }
      return b.usageSecondsToday - a.usageSecondsToday;
    });
  }, [apps, search, sortMode, nowMs]);

  const toggleCategory = (catId: string) => {
    const next = blockedCategories.includes(catId)
      ? blockedCategories.filter((c) => c !== catId)
      : [...blockedCategories, catId];
    void onUpdateAdvanced({ blockedAppCategories: next });
  };

  const handleOpenGroupCreator = () => {
    if (!addingGroup && selectedGroupPkgs.length === 0) {
      const preselect = apps
        .filter((a) => SHORT_VIDEO_PRESET_PKGS.includes(a.packageName))
        .map((a) => a.packageName);
      setSelectedGroupPkgs(preselect);
    }
    setAddingGroup((v) => !v);
  };

  const handleSaveGroup = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!onSaveGroupQuota || selectedGroupPkgs.length < 2) return;
    await onSaveGroupQuota({
      name: groupName.trim() || 'Quota partagé',
      packages: selectedGroupPkgs,
      dailyLimitMinutes: groupLimitMin,
    });
    setAddingGroup(false);
  };

  return (
    <div className="space-y-3.5">
      {/* Focused Sub-Menu: Applications | Catégories & Scroll | Quotas cumulés */}
      <div className="flex flex-wrap items-center gap-1.5">
        {[
          {
            id: 'list' as const,
            label: `Applications${apps.length > 0 ? ` (${apps.length})` : ''}`,
            Icon: AppWindow,
          },
          {
            id: 'filters' as const,
            label: `Catégories & Scroll${blockedCategories.length > 0 ? ` (${blockedCategories.length})` : ''}`,
            Icon: Film,
          },
          {
            id: 'groups' as const,
            label: `Quotas cumulés${groupQuotas.length > 0 ? ` (${groupQuotas.length})` : ''}`,
            Icon: Layers,
          },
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

      {/* ==================== CARD 1: 1-CLICK APP CATEGORIES & QUARANTINE ==================== */}
      {section === 'filters' && (
      <>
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

      {/* ==================== CARD 2: ANTI-SCROLL SHORTS / REELS / TIKTOK ==================== */}
      <div className="sc-card space-y-3 p-4">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <div className="flex items-center gap-2.5">
            <div className="flex h-9 w-9 shrink-0 items-center justify-center rounded-xl bg-blue-50 text-blue-600 dark:bg-blue-500/15 dark:text-blue-400">
              <Film className="h-4 w-4" />
            </div>
            <div>
              <h3 className="text-xs font-semibold text-gray-900 dark:text-white">
                Anti-scroll vidéos courtes (TikTok, Reels, Shorts)
              </h3>
              <p className="sc-tabular text-[11px] text-gray-500 dark:text-gray-400">
                {reelsSwipesToday} vidéo{reelsSwipesToday > 1 ? 's' : ''} courte
                {reelsSwipesToday > 1 ? 's' : ''} aujourd’hui
                {reelsLimit > 0 ? ` · pause auto 15 min après ${reelsLimit} swipes` : ' · sans limite'}
              </p>
            </div>
          </div>

          {reelsCooldownRem && (
            <button
              type="button"
              onClick={() => void onUpdateAdvanced({ resetReelsCooldown: true })}
              className="inline-flex items-center gap-1 rounded-lg border border-amber-200 bg-amber-50 px-2.5 py-1 text-[11px] font-semibold text-amber-800 dark:border-amber-500/30 dark:bg-amber-500/10 dark:text-amber-200"
            >
              <RotateCcw className="h-3 w-3" />
              <span>Pause ({reelsCooldownRem})</span>
            </button>
          )}
        </div>

        <div className="sc-segment grid-cols-5">
          {[
            { limit: 0, label: 'Libre' },
            { limit: 15, label: '15' },
            { limit: 30, label: '30' },
            { limit: 50, label: '50' },
            { limit: 80, label: '80' },
          ].map((opt) => (
            <button
              key={opt.limit}
              type="button"
              onClick={() =>
                void onUpdateAdvanced({ reelsSwipeLimit: opt.limit, reelsCooldownMin: 15 })
              }
              className={`rounded-lg py-1.5 text-xs font-semibold transition ${
                reelsLimit === opt.limit
                  ? 'bg-white text-gray-900 shadow-sm dark:bg-[#232a38] dark:text-white'
                  : 'text-gray-500 dark:text-gray-400'
              }`}
            >
              {opt.label}
            </button>
          ))}
        </div>
      </div>
      </>
      )}

      {/* ==================== CARD 3: SHARED GROUP QUOTAS ==================== */}
      {section === 'groups' && onSaveGroupQuota && (
        <div className="sc-card space-y-3 p-4">
          <div className="flex items-center justify-between gap-2">
            <div className="flex items-center gap-2.5">
              <div className="flex h-9 w-9 shrink-0 items-center justify-center rounded-xl bg-slate-100 text-slate-700 dark:bg-white/[0.06] dark:text-slate-300">
                <Layers className="h-4 w-4" />
              </div>
              <div>
                <h3 className="text-xs font-semibold text-gray-900 dark:text-white">
                  Quotas cumulés ({groupQuotas.length})
                </h3>
                <p className="text-[11px] text-gray-500 dark:text-gray-400">
                  Temps partagé entre plusieurs applications (ex. TikTok + Instagram + YouTube)
                </p>
              </div>
            </div>

            <button
              type="button"
              onClick={handleOpenGroupCreator}
              className="inline-flex shrink-0 items-center gap-1 rounded-xl bg-blue-600 px-3 py-1.5 text-xs font-semibold text-white sc-solid-white transition hover:bg-blue-700"
            >
              {addingGroup ? <X className="h-3.5 w-3.5" /> : <Plus className="h-3.5 w-3.5" />}
              <span>{addingGroup ? 'Fermer' : 'Groupe'}</span>
            </button>
          </div>

          {addingGroup && (
            <form
              onSubmit={(e) => void handleSaveGroup(e)}
              className="space-y-3 rounded-xl border border-gray-200 bg-gray-50/80 p-3.5 dark:border-white/10 dark:bg-white/[0.03]"
            >
              <input
                type="text"
                maxLength={32}
                value={groupName}
                onChange={(e) => setGroupName(e.target.value)}
                placeholder="Nom du groupe (ex. Réseaux & Vidéos)"
                className="sc-input w-full"
              />

              <div className="sc-segment grid-cols-4">
                {[
                  { min: 30, label: '30m/j' },
                  { min: 45, label: '45m/j' },
                  { min: 60, label: '1h/j' },
                  { min: 120, label: '2h/j' },
                ].map((opt) => (
                  <button
                    key={opt.min}
                    type="button"
                    onClick={() => setGroupLimitMin(opt.min)}
                    className={`rounded-lg py-1.5 text-xs font-semibold transition ${
                      groupLimitMin === opt.min
                        ? 'bg-white text-gray-900 shadow-sm dark:bg-[#232a38] dark:text-white'
                        : 'text-gray-500 dark:text-gray-400'
                    }`}
                  >
                    {opt.label}
                  </button>
                ))}
              </div>

              <div className="max-h-36 space-y-1 overflow-y-auto rounded-xl border border-gray-200 bg-white p-2 dark:border-white/10 dark:bg-[#131720]">
                {apps.slice(0, 40).map((a) => {
                  const checked = selectedGroupPkgs.includes(a.packageName);
                  return (
                    <button
                      key={a.packageName}
                      type="button"
                      onClick={() =>
                        setSelectedGroupPkgs((prev) =>
                          checked
                            ? prev.filter((p) => p !== a.packageName)
                            : [...prev, a.packageName]
                        )
                      }
                      className={`flex w-full items-center justify-between rounded-lg px-2.5 py-1.5 text-left text-xs transition ${
                        checked
                          ? 'bg-blue-50 font-semibold text-blue-700 dark:bg-blue-500/15 dark:text-blue-300'
                          : 'text-gray-700 hover:bg-gray-50 dark:text-gray-300 dark:hover:bg-white/[0.04]'
                      }`}
                    >
                      <span className="truncate">{a.appName}</span>
                      <span className="sc-tabular text-[10px] opacity-70">
                        {formatDuration(a.usageSecondsToday)}
                      </span>
                    </button>
                  );
                })}
              </div>

              <button
                type="submit"
                disabled={selectedGroupPkgs.length < 2}
                className="w-full rounded-xl bg-slate-900 py-2 text-xs font-semibold text-white sc-solid-white transition hover:bg-slate-800 disabled:opacity-40 dark:bg-blue-600"
              >
                Enregistrer ({selectedGroupPkgs.length} applis · {groupLimitMin} min/j)
              </button>
            </form>
          )}

          {groupQuotas.length > 0 && (
            <div className="divide-y divide-gray-100 rounded-xl border border-gray-200 dark:divide-white/[0.06] dark:border-white/[0.08]">
              {groupQuotas.map((g) => {
                const effMin = Math.max(5, g.dailyLimitMinutes + (g.bonusMinutesToday ?? 0));
                const pct = Math.min(100, Math.round((g.usedSecondsToday / 60 / effMin) * 100));
                return (
                  <div key={g.id} className="space-y-1.5 px-3.5 py-2.5">
                    <div className="flex items-center justify-between gap-2 text-xs">
                      <div className="min-w-0">
                        <span className="font-semibold text-gray-900 dark:text-white">
                          {g.name}
                        </span>
                        <span className="sc-tabular ml-2 text-[11px] text-gray-500">
                          {formatDuration(g.usedSecondsToday)} / {effMin} min ({g.packages.length}{' '}
                          applis)
                        </span>
                      </div>
                      <button
                        type="button"
                        onClick={() => void onSaveGroupQuota({ id: g.id, delete: true })}
                        className="rounded-lg p-1 text-gray-400 hover:bg-rose-50 hover:text-rose-600 dark:hover:bg-rose-500/15 dark:hover:text-rose-300"
                        title="Supprimer le groupe"
                      >
                        <Trash2 className="h-3.5 w-3.5" />
                      </button>
                    </div>
                    <div className="h-1.5 w-full overflow-hidden rounded-full bg-gray-100 dark:bg-white/10">
                      <div
                        className={`h-full rounded-full ${
                          g.quotaExceeded ? 'bg-rose-600' : 'bg-blue-600'
                        }`}
                        style={{ width: `${Math.max(4, pct)}%` }}
                      />
                    </div>
                  </div>
                );
              })}
            </div>
          )}
        </div>
      )}

      {/* ==================== CARD 4: INDIVIDUAL APPS & QUOTAS ==================== */}
      {section === 'list' && (
      <>
      <div className="sc-card p-4">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <h2 className="text-sm font-semibold text-gray-900 dark:text-white">
            Applications ({apps.length})
          </h2>
          <div className="flex items-center gap-1.5">
            <div className="sc-segment grid-cols-3">
              {[
                { id: 'usage' as const, label: 'Temps' },
                { id: 'blocked' as const, label: 'Bloquées' },
                { id: 'az' as const, label: 'A–Z' },
              ].map((s) => (
                <button
                  key={s.id}
                  type="button"
                  onClick={() => setSortMode(s.id)}
                  className={`rounded-lg px-2 py-1 text-[11px] font-semibold transition ${
                    sortMode === s.id
                      ? 'bg-white text-gray-900 shadow-sm dark:bg-[#232a38] dark:text-white'
                      : 'text-gray-500 dark:text-gray-400'
                  }`}
                >
                  {s.label}
                </button>
              ))}
            </div>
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
        </div>

        <div className="relative mt-3">
          <Search className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-gray-400" />
          <input
            type="text"
            value={search}
            onChange={(e) => setSearch(e.target.value)}
            placeholder="Rechercher une application…"
            className="sc-input w-full pl-9"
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
      </>
      )}
    </div>
  );
};
