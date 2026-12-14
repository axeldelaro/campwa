import React, { useMemo, useState } from 'react';
import {
  Bell,
  ExternalLink,
  RefreshCw,
  Search,
  Smartphone,
  Sun,
  Trash2,
  Volume2,
  Wifi,
} from 'lucide-react';
import type { DataSystemStatusMsg } from '../types/sentinel';

interface SystemCommandCardProps {
  data: DataSystemStatusMsg | null;
  loading: boolean;
  defaultOpen?: boolean;
  onRefresh: () => Promise<void>;
  onSetVolume: (stream: 'music' | 'ring' | 'alarm', percent: number) => Promise<void>;
  onSetRinger: (mode: 'normal' | 'vibrate' | 'silent') => Promise<void>;
  onSetBrightness: (percent: number) => Promise<void>;
  onLaunchApp: (packageName: string) => Promise<void>;
  onUninstallApp: (packageName: string) => Promise<void>;
}

export const SystemCommandCard: React.FC<SystemCommandCardProps> = ({
  data,
  loading,
  onRefresh,
  onSetVolume,
  onSetRinger,
  onSetBrightness,
  onLaunchApp,
  onUninstallApp,
}) => {
  const [appSearch, setAppSearch] = useState('');
  const [busyAction, setBusyAction] = useState<string | null>(null);

  const filteredApps = useMemo(() => {
    const list = data?.installedApps ?? [];
    const q = appSearch.trim().toLowerCase();
    if (!q) return list;
    return list.filter(
      (a) =>
        a.appName.toLowerCase().includes(q) ||
        a.packageName.toLowerCase().includes(q)
    );
  }, [data?.installedApps, appSearch]);

  const runCmd = async (key: string, fn: () => Promise<void>) => {
    setBusyAction(key);
    try {
      await fn();
    } finally {
      window.setTimeout(() => setBusyAction(null), 250);
    }
  };

  return (
    <div className="space-y-4">
      {/* Header Summary Card */}
      <div className="sc-card p-4">
        <div className="flex items-center justify-between gap-3">
          <div className="flex min-w-0 items-center gap-2.5">
            <div className="flex h-9 w-9 shrink-0 items-center justify-center rounded-xl bg-blue-50 text-blue-600 dark:bg-blue-500/15 dark:text-blue-400">
              <Smartphone className="h-4 w-4" />
            </div>
            <div className="min-w-0">
              <h3 className="text-sm font-semibold text-gray-900 dark:text-white">
                Contrôle de l’appareil
              </h3>
              <div className="mt-0.5 flex flex-wrap items-center gap-2 text-[11px] text-gray-500 dark:text-gray-400">
                <span className="inline-flex items-center gap-1 truncate">
                  <Wifi className="h-3 w-3 shrink-0" />
                  {data?.wifiSummary || 'Réseau inconnu'}
                </span>
                {data && (
                  <span>
                    · Audio {data.volumeMusic}%
                    {data.canWriteSettings ? ` · Luminosité ${data.brightnessPct}%` : ''}
                  </span>
                )}
              </div>
            </div>
          </div>

          <button
            type="button"
            disabled={loading}
            onClick={() => void onRefresh()}
            className="inline-flex h-8 shrink-0 items-center gap-1.5 rounded-xl border border-gray-200 bg-white px-3 text-xs font-medium text-gray-700 transition hover:bg-gray-50 disabled:opacity-40 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200"
          >
            <RefreshCw className={`h-3.5 w-3.5 ${loading ? 'animate-spin' : ''}`} />
            <span>Actualiser</span>
          </button>
        </div>
      </div>

      {/* Audio & Ringer Card */}
      <div className="sc-card space-y-4 p-4">
        <div className="flex items-center justify-between gap-2">
          <div className="flex items-center gap-2 text-xs font-semibold text-gray-900 dark:text-white">
            <Volume2 className="h-4 w-4 text-blue-600 dark:text-blue-400" />
            <span>Volumes & Sonnerie</span>
          </div>
          <div className="sc-segment grid-cols-3 w-52">
            {(
              [
                { id: 'normal', label: 'Normal' },
                { id: 'vibrate', label: 'Vibreur' },
                { id: 'silent', label: 'Silence' },
              ] as const
            ).map((opt) => (
              <button
                key={opt.id}
                type="button"
                disabled={busyAction !== null}
                onClick={() => void runCmd(`ringer_${opt.id}`, () => onSetRinger(opt.id))}
                className={`rounded-lg py-1.5 text-[11px] font-semibold transition ${
                  data?.ringerMode === opt.id
                    ? 'bg-white text-gray-900 shadow-sm dark:bg-[#232a38] dark:text-white'
                    : 'text-gray-600 dark:text-gray-300'
                }`}
              >
                {opt.label}
              </button>
            ))}
          </div>
        </div>

        <div className="space-y-3">
          {(
            [
              { stream: 'music', label: 'Média', val: data?.volumeMusic ?? 50 },
              { stream: 'ring', label: 'Sonnerie', val: data?.volumeRing ?? 50 },
              { stream: 'alarm', label: 'Alarme', val: data?.volumeAlarm ?? 50 },
            ] as const
          ).map((item) => (
            <div key={item.stream} className="space-y-1">
              <div className="flex items-center justify-between text-xs">
                <span className="font-medium text-gray-700 dark:text-gray-300">{item.label}</span>
                <span className="sc-tabular font-mono text-[11px] font-semibold text-gray-500 dark:text-gray-400">
                  {item.val}%
                </span>
              </div>
              <input
                type="range"
                min={0}
                max={100}
                step={5}
                value={item.val}
                onChange={(e) => {
                  const pct = Number(e.target.value);
                  void runCmd(`vol_${item.stream}`, () => onSetVolume(item.stream, pct));
                }}
                className="h-1.5 w-full cursor-pointer accent-blue-600"
              />
            </div>
          ))}
        </div>
      </div>

      {/* Screen Brightness Card */}
      <div className="sc-card space-y-2.5 p-4">
        <div className="flex items-center justify-between">
          <div className="flex items-center gap-2 text-xs font-semibold text-gray-900 dark:text-white">
            <Sun className="h-4 w-4 text-amber-500" />
            <span>Luminosité écran</span>
          </div>
          <span className="sc-tabular font-mono text-xs font-semibold text-gray-500 dark:text-gray-400">
            {data?.brightnessPct ?? 50}%
          </span>
        </div>
        <input
          type="range"
          min={5}
          max={100}
          step={5}
          disabled={!data?.canWriteSettings}
          value={data?.brightnessPct ?? 50}
          onChange={(e) => {
            const pct = Number(e.target.value);
            void runCmd('brightness', () => onSetBrightness(pct));
          }}
          className="h-1.5 w-full cursor-pointer accent-blue-600 disabled:opacity-40"
        />
        {data && !data.canWriteSettings && (
          <p className="text-[11px] text-amber-700 dark:text-amber-300">
            Autorisation « Modifier les paramètres système » requise sur l’appareil.
          </p>
        )}
      </div>

      {/* Installed Apps Quick Launcher / Uninstaller */}
      <div className="sc-card overflow-hidden">
        <div className="flex items-center justify-between gap-2 border-b border-gray-100 px-4 py-3 dark:border-white/[0.06]">
          <div className="flex items-center gap-2 text-xs font-semibold text-gray-900 dark:text-white">
            <Bell className="h-3.5 w-3.5 text-gray-500" />
            <span>Applications ({data?.installedApps?.length ?? 0})</span>
          </div>
          <div className="relative w-44 sm:w-52">
            <Search className="pointer-events-none absolute left-2.5 top-1/2 h-3.5 w-3.5 -translate-y-1/2 text-gray-400" />
            <input
              type="text"
              value={appSearch}
              onChange={(e) => setAppSearch(e.target.value)}
              placeholder="Filtrer…"
              className="w-full rounded-lg border border-gray-200 bg-gray-50 py-1.5 pl-8 pr-2.5 text-xs text-gray-900 placeholder-gray-400 focus:border-blue-500 focus:bg-white focus:outline-none dark:border-white/10 dark:bg-white/[0.04] dark:text-white"
            />
          </div>
        </div>

        {filteredApps.length === 0 ? (
          <div className="py-8 text-center text-xs text-gray-400">
            {loading ? 'Chargement des applications…' : 'Aucune application correspondante.'}
          </div>
        ) : (
          <div className="max-h-80 divide-y divide-gray-100 overflow-y-auto dark:divide-white/[0.05]">
            {filteredApps.map((app) => (
              <div
                key={app.packageName}
                className="flex items-center justify-between gap-2 px-4 py-2.5 text-xs"
              >
                <div className="min-w-0">
                  <div className="truncate font-medium text-gray-900 dark:text-white">
                    {app.appName}
                  </div>
                  <div className="truncate font-mono text-[10px] text-gray-400">
                    {app.packageName}
                  </div>
                </div>
                <div className="flex shrink-0 items-center gap-1.5">
                  <button
                    type="button"
                    disabled={busyAction !== null}
                    onClick={() =>
                      void runCmd(`launch_${app.packageName}`, () => onLaunchApp(app.packageName))
                    }
                    className="inline-flex items-center gap-1 rounded-lg border border-gray-200 bg-white px-2.5 py-1.5 text-[11px] font-medium text-gray-700 transition hover:bg-gray-50 disabled:opacity-40 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200"
                    title="Ouvrir sur l’appareil"
                  >
                    <ExternalLink className="h-3 w-3" />
                    <span>Ouvrir</span>
                  </button>
                  <button
                    type="button"
                    disabled={busyAction !== null}
                    onClick={() =>
                      void runCmd(`uninst_${app.packageName}`, () => onUninstallApp(app.packageName))
                    }
                    className="inline-flex items-center justify-center rounded-lg border border-rose-200 bg-rose-50 p-1.5 text-rose-600 transition hover:bg-rose-100 disabled:opacity-40 dark:border-rose-500/30 dark:bg-rose-500/10 dark:text-rose-300"
                    title="Désinstaller"
                  >
                    <Trash2 className="h-3.5 w-3.5" />
                  </button>
                </div>
              </div>
            ))}
          </div>
        )}
      </div>
    </div>
  );
};
