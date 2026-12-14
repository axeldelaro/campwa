import React, { useState } from 'react';
import { Download, HardDrive, RefreshCw, ShieldCheck, Smartphone, Sun, Volume2, Wifi } from 'lucide-react';
import type { DataSystemStatusMsg } from '../types/sentinel';

interface SystemCommandCardProps {
  data: DataSystemStatusMsg | null;
  loading: boolean;
  onRefresh: () => Promise<void>;
  onSetVolume: (stream: 'music' | 'ring' | 'alarm', percent: number) => Promise<void>;
  onSetRinger: (mode: 'normal' | 'vibrate' | 'silent') => Promise<void>;
  onSetBrightness: (percent: number) => Promise<void>;
  onCheckAppUpdate?: () => Promise<void>;
}

function formatGb(mb: number): string {
  if (!mb || mb <= 0) return '—';
  return `${(mb / 1024).toFixed(1)} Go`;
}

export const SystemCommandCard: React.FC<SystemCommandCardProps> = ({
  data,
  loading,
  onRefresh,
  onSetVolume,
  onSetRinger,
  onSetBrightness,
  onCheckAppUpdate,
}) => {
  const [busyAction, setBusyAction] = useState<string | null>(null);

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
      {/* Hardware & Network Snapshot Card */}
      <div className="sc-card p-4">
        <div className="flex items-center justify-between gap-3">
          <div className="flex min-w-0 items-center gap-2.5">
            <div className="flex h-9 w-9 shrink-0 items-center justify-center rounded-xl bg-blue-50 text-blue-600 dark:bg-blue-500/15 dark:text-blue-400">
              <Smartphone className="h-4 w-4" />
            </div>
            <div className="min-w-0">
              <h3 className="truncate text-sm font-semibold text-gray-900 dark:text-white">
                {data?.model || 'Appareil Android'}
                {data?.androidVersion ? ` · Android ${data.androidVersion}` : ''}
              </h3>
              <div className="mt-0.5 flex flex-wrap items-center gap-2 text-[11px] text-gray-500 dark:text-gray-400">
                <span className="inline-flex items-center gap-1 truncate">
                  <Wifi className="h-3 w-3 shrink-0" />
                  {data?.wifiSummary || 'Réseau inconnu'}
                </span>
                {data && data.totalStorageMb > 0 && (
                  <span className="inline-flex items-center gap-1">
                    · <HardDrive className="h-3 w-3 shrink-0" />
                    {formatGb(data.freeStorageMb)} libres / {formatGb(data.totalStorageMb)}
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

      {/* Audio, Ringer & Brightness Card */}
      <div className="sc-card space-y-4 p-4">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <div className="flex items-center gap-2 text-xs font-semibold text-gray-900 dark:text-white">
            <Volume2 className="h-4 w-4 text-blue-600 dark:text-blue-400" />
            <span>Audio & Sonnerie</span>
          </div>
          <div className="sc-segment grid-cols-3 w-full sm:w-56">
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

        <div className="space-y-1.5 border-t border-gray-100 pt-3.5 dark:border-white/[0.06]">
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
              Activez « Modifier les paramètres système » sur l’appareil pour régler la luminosité.
            </p>
          )}
        </div>
      </div>

      {/* Verified OTA Auto-Update Card (Works even when locked by parent) */}
      {onCheckAppUpdate && (
        <div className="sc-card space-y-3 p-4">
          <div className="flex flex-wrap items-center justify-between gap-2.5">
            <div className="flex min-w-0 items-center gap-2.5">
              <div className="flex h-9 w-9 shrink-0 items-center justify-center rounded-xl bg-emerald-50 text-emerald-600 dark:bg-emerald-500/15 dark:text-emerald-400">
                <Download className="h-4 w-4" />
              </div>
              <div className="min-w-0">
                <h3 className="text-xs font-semibold text-gray-900 dark:text-white">
                  Mise à jour automatique AdminHub (OTA)
                </h3>
                <p className="mt-0.5 text-[11px] text-gray-500 dark:text-gray-400">
                  {data?.appUpdate
                    ? `v${data.appUpdate.currentVersion} (build ${data.appUpdate.currentVersionCode}) · ${
                        data.appUpdate.statusMessage || (data.appUpdate.updateAvailable ? 'Mise à jour prête' : 'À jour')
                      }`
                    : 'Vérification automatique toutes les 6h — autorisée même sous verrouillage'}
                </p>
              </div>
            </div>

            <button
              type="button"
              disabled={busyAction !== null || Boolean(data?.appUpdate?.downloading)}
              onClick={() => void runCmd('check_update', onCheckAppUpdate)}
              className="inline-flex h-8 shrink-0 items-center gap-1.5 rounded-xl bg-blue-600 px-3 text-xs font-semibold text-white sc-solid-white transition hover:bg-blue-700 disabled:opacity-45"
            >
              <RefreshCw
                className={`h-3.5 w-3.5 ${
                  busyAction === 'check_update' || data?.appUpdate?.downloading ? 'animate-spin' : ''
                }`}
              />
              <span>
                {data?.appUpdate?.updateAvailable ? 'Installer la mise à jour' : 'Vérifier / Mettre à jour'}
              </span>
            </button>
          </div>

          <div className="flex flex-wrap items-center gap-2 text-[11px]">
            <span className="inline-flex items-center gap-1 rounded-lg bg-emerald-50 px-2 py-1 font-medium text-emerald-700 dark:bg-emerald-500/10 dark:text-emerald-300">
              <ShieldCheck className="h-3 w-3" />
              Signature SHA-256 vérifiée · Anti-désinstallation maintenue
            </span>
            {data?.appUpdate && !data.appUpdate.canInstallUnknownApps && (
              <span className="rounded-lg bg-amber-50 px-2 py-1 font-medium text-amber-700 dark:bg-amber-500/10 dark:text-amber-300">
                Sources inconnues à autoriser 1 fois sur le téléphone
              </span>
            )}
          </div>
        </div>
      )}
    </div>
  );
};
