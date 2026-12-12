import React, { useEffect, useState } from 'react';
import {
  Check,
  ChevronRight,
  CornerLeftUp,
  EyeOff,
  Folder,
  FolderOpen,
  Image as ImageIcon,
  Play,
  ShieldAlert,
  X,
} from 'lucide-react';
import { SentinelNative } from '../../native/sentinelPlugin';
import type { FolderBrowseResult } from '../../types/coach';

interface PhotoBankPickerCardProps {
  folderPath: string;
  autoEnabled: boolean;
  minSec: number;
  maxSec: number;
  photoCount?: number;
  videoCount?: number;
  videosEnabled?: boolean;
  videoAudioEnabled?: boolean;
  mediaDropFrequency?: number;
  hasStorageAccess: boolean;
  onRequestStorageAccess: () => void;
  onChange: (next: {
    folderPath: string;
    autoEnabled: boolean;
    minSec: number;
    maxSec: number;
    videosEnabled?: boolean;
    videoAudioEnabled?: boolean;
    mediaDropFrequency?: number;
  }) => void;
  onTestNow?: () => void;
  onTestVideoNow?: () => void;
  testing?: boolean;
  lockAutoToggle?: boolean;
  folderOnly?: boolean;
}

function fmtSecLabel(s: number): string {
  if (s >= 60) {
    const m = Math.floor(s / 60);
    const rem = s % 60;
    return rem === 0 ? `${m} min` : `${m}m${rem.toString().padStart(2, '0')}s`;
  }
  return `${s}s`;
}

export const PhotoBankPickerCard: React.FC<PhotoBankPickerCardProps> = ({
  folderPath,
  autoEnabled,
  minSec,
  maxSec,
  photoCount,
  videoCount,
  videosEnabled = true,
  videoAudioEnabled = true,
  mediaDropFrequency = 2,
  hasStorageAccess,
  onRequestStorageAccess,
  onChange,
  onTestNow,
  onTestVideoNow,
  testing = false,
  lockAutoToggle = false,
  folderOnly = false,
}) => {
  const [browserOpen, setBrowserOpen] = useState(false);
  const [browsing, setBrowsing] = useState(false);
  const [browseData, setBrowseData] = useState<FolderBrowseResult | null>(null);
  const [browseError, setBrowseError] = useState<string | null>(null);
  const [localCount, setLocalCount] = useState<number | null>(photoCount ?? null);
  const [localVideoCount, setLocalVideoCount] = useState<number | null>(videoCount ?? null);

  useEffect(() => {
    if (typeof photoCount === 'number') setLocalCount(photoCount);
  }, [photoCount]);

  useEffect(() => {
    if (typeof videoCount === 'number') setLocalVideoCount(videoCount);
  }, [videoCount]);

  const loadFolder = async (path?: string) => {
    setBrowsing(true);
    setBrowseError(null);
    try {
      const res = await SentinelNative.browseDeviceFolders(path ? { path } : {});
      setBrowseData(res);
    } catch (err) {
      setBrowseError(err instanceof Error ? err.message : 'Accès au dossier impossible.');
    } finally {
      setBrowsing(false);
    }
  };

  const openBrowser = () => {
    setBrowserOpen(true);
    void loadFolder(folderPath || undefined);
  };

  const selectCurrentBrowseFolder = () => {
    if (!browseData) return;
    setLocalCount(browseData.photoCountRecursive);
    setLocalVideoCount(browseData.videoCountRecursive ?? 0);
    onChange({
      folderPath: browseData.currentPath,
      autoEnabled,
      minSec,
      maxSec,
      videosEnabled,
      videoAudioEnabled,
      mediaDropFrequency,
    });
    setBrowserOpen(false);
  };

  const shortPath = folderPath
    ? folderPath.replace(/^\/storage\/emulated\/0\/?/, 'Stockage / ')
    : 'Aucun dossier choisi';

  return (
    <>
      <div className="sc-card p-4 space-y-3">
        <div className="flex items-center justify-between gap-2">
          <div className="flex items-center gap-2">
            <ImageIcon className="h-4 w-4 text-violet-600 dark:text-violet-400" />
            <span className="text-xs font-bold text-slate-900 dark:text-white">
              Banque Photos & Vidéos + Ordres IA
            </span>
          </div>
          {folderPath && localCount !== null && (
            <span className="rounded-full bg-violet-50 px-2.5 py-0.5 text-[10.5px] font-bold text-violet-700 dark:bg-violet-500/15 dark:text-violet-300">
              {localCount} img{localVideoCount ? ` · ${localVideoCount} vid` : ''}
            </span>
          )}
        </div>

        <p className="text-[11px] leading-relaxed text-slate-500 dark:text-slate-400">
          Dossier local récursif (lit <strong>sous-dossiers</strong> et <strong>dossiers masqués</strong> <code>.nom</code>). Les photos & vidéos tombent en plein écran de 10 s à 3 min suivies d’un ordre IA.
        </p>

        {!hasStorageAccess && (
          <button
            type="button"
            onClick={onRequestStorageAccess}
            className="flex w-full items-center justify-center gap-2 rounded-xl border border-amber-300 bg-amber-50 px-3 py-2 text-xs font-semibold text-amber-800 dark:border-amber-500/30 dark:bg-amber-500/15 dark:text-amber-200"
          >
            <ShieldAlert className="h-3.5 w-3.5 shrink-0" />
            <span>Autoriser l’accès aux dossiers & dossiers masqués</span>
          </button>
        )}

        <div className="flex items-center gap-2">
          <button
            type="button"
            onClick={openBrowser}
            className="flex min-w-0 flex-1 items-center justify-between gap-2 rounded-xl border border-slate-200 bg-slate-50 px-3 py-2.5 text-left text-xs dark:border-white/10 dark:bg-white/[0.04]"
          >
            <span className="flex min-w-0 items-center gap-2">
              <FolderOpen className="h-4 w-4 shrink-0 text-slate-500" />
              <span className="truncate font-medium text-slate-800 dark:text-slate-100">
                {shortPath}
              </span>
            </span>
            <span className="shrink-0 text-[11px] font-bold text-blue-600 dark:text-blue-400">
              Parcourir
            </span>
          </button>
          {folderPath && (
            <button
              type="button"
              onClick={() => {
                setLocalCount(0);
                setLocalVideoCount(0);
                onChange({
                  folderPath: '',
                  autoEnabled,
                  minSec,
                  maxSec,
                  videosEnabled,
                  videoAudioEnabled,
                  mediaDropFrequency,
                });
              }}
              className="flex h-10 w-10 shrink-0 items-center justify-center rounded-xl border border-slate-200 text-slate-500 dark:border-white/10 dark:text-slate-400"
              title="Retirer le dossier"
            >
              <X className="h-4 w-4" />
            </button>
          )}
        </div>

        {/* Duration Min/Max Controls & Frequency (hidden when folderOnly — AI manages all parameters in Extreme mode!) */}
        {!folderOnly && (
          <>
        <div className="grid grid-cols-2 gap-3 pt-0.5">
          <div>
            <div className="mb-1 flex items-center justify-between text-[11px]">
              <span className="font-semibold text-slate-600 dark:text-slate-300">Durée min</span>
              <span className="font-bold sc-tabular text-slate-900 dark:text-white">{fmtSecLabel(minSec)}</span>
            </div>
            <input
              type="range"
              min={10}
              max={180}
              step={5}
              value={minSec}
              onChange={(e) => {
                const nextMin = Number(e.target.value);
                onChange({
                  folderPath,
                  autoEnabled,
                  minSec: nextMin,
                  maxSec: Math.max(nextMin, maxSec),
                  videosEnabled,
                  videoAudioEnabled,
                  mediaDropFrequency,
                });
              }}
              className="w-full accent-slate-900 dark:accent-blue-500"
            />
          </div>
          <div>
            <div className="mb-1 flex items-center justify-between text-[11px]">
              <span className="font-semibold text-slate-600 dark:text-slate-300">Durée max</span>
              <span className="font-bold sc-tabular text-slate-900 dark:text-white">{fmtSecLabel(maxSec)}</span>
            </div>
            <input
              type="range"
              min={10}
              max={180}
              step={5}
              value={maxSec}
              onChange={(e) => {
                const nextMax = Number(e.target.value);
                onChange({
                  folderPath,
                  autoEnabled,
                  minSec: Math.min(minSec, nextMax),
                  maxSec: nextMax,
                  videosEnabled,
                  videoAudioEnabled,
                  mediaDropFrequency,
                });
              }}
              className="w-full accent-slate-900 dark:accent-blue-500"
            />
          </div>
        </div>

        <div className="space-y-2 pt-1">
          <div className="flex flex-wrap items-center gap-x-4 gap-y-1.5">
            <label
              className={`inline-flex items-center gap-2 text-xs ${
                lockAutoToggle ? 'text-slate-400 dark:text-slate-500' : 'text-slate-700 dark:text-slate-300'
              }`}
            >
              <input
                type="checkbox"
                checked={lockAutoToggle ? true : autoEnabled}
                disabled={lockAutoToggle}
                onChange={(e) =>
                  onChange({
                    folderPath,
                    autoEnabled: e.target.checked,
                    minSec,
                    maxSec,
                    videosEnabled,
                    videoAudioEnabled,
                    mediaDropFrequency,
                  })
                }
                className="rounded disabled:opacity-60"
              />
              <span>{lockAutoToggle ? 'Auto (IA)' : 'Auto'}</span>
            </label>
            <label className="inline-flex items-center gap-2 text-xs text-slate-700 dark:text-slate-300">
              <input
                type="checkbox"
                checked={videosEnabled}
                onChange={(e) =>
                  onChange({
                    folderPath,
                    autoEnabled,
                    minSec,
                    maxSec,
                    videosEnabled: e.target.checked,
                    videoAudioEnabled,
                    mediaDropFrequency,
                  })
                }
                className="rounded"
              />
              <span>Vidéos incluses</span>
            </label>
            <label className="inline-flex items-center gap-2 text-xs text-slate-700 dark:text-slate-300">
              <input
                type="checkbox"
                checked={videoAudioEnabled}
                onChange={(e) =>
                  onChange({
                    folderPath,
                    autoEnabled,
                    minSec,
                    maxSec,
                    videosEnabled,
                    videoAudioEnabled: e.target.checked,
                    mediaDropFrequency,
                  })
                }
                className="rounded"
              />
              <span>Son vidéo</span>
            </label>
          </div>

          <div>
            <p className="mb-1 text-[11px] font-semibold text-slate-600 dark:text-slate-300">
              Fréquence des apparitions photos & vidéos
            </p>
            <div className="grid grid-cols-3 gap-1.5">
              {[
                { lvl: 1, label: 'Modérée' },
                { lvl: 2, label: 'Fréquente' },
                { lvl: 3, label: 'Intense' },
              ].map((f) => (
                <button
                  key={f.lvl}
                  type="button"
                  onClick={() =>
                    onChange({
                      folderPath,
                      autoEnabled,
                      minSec,
                      maxSec,
                      videosEnabled,
                      videoAudioEnabled,
                      mediaDropFrequency: f.lvl,
                    })
                  }
                  className={`rounded-xl border py-1.5 text-[11px] font-semibold ${
                    mediaDropFrequency === f.lvl
                      ? 'border-slate-900 bg-slate-900 text-white sc-solid-white dark:border-white dark:bg-white dark:text-slate-900'
                      : 'border-slate-200 bg-slate-50 text-slate-600 dark:border-white/10 dark:bg-white/[0.04] dark:text-slate-300'
                  }`}
                >
                  {f.label}
                </button>
              ))}
            </div>
          </div>
        </div>
          </>
        )}

        {(onTestNow || onTestVideoNow) && (
          <div className="grid grid-cols-2 gap-2">
            {onTestNow && (
              <button
                type="button"
                disabled={testing}
                onClick={onTestNow}
                className="inline-flex items-center justify-center gap-1.5 rounded-xl border border-slate-200 bg-slate-50 py-2 text-xs font-semibold text-slate-800 transition active:scale-95 disabled:opacity-50 dark:border-white/15 dark:bg-white/[0.06] dark:text-white"
              >
                <Play className="h-3.5 w-3.5" />
                <span>Photo (10s)</span>
              </button>
            )}
            {onTestVideoNow && (
              <button
                type="button"
                disabled={testing}
                onClick={onTestVideoNow}
                className="inline-flex items-center justify-center gap-1.5 rounded-xl border border-violet-200 bg-violet-50 py-2 text-xs font-semibold text-violet-800 transition active:scale-95 disabled:opacity-50 dark:border-violet-500/30 dark:bg-violet-500/15 dark:text-violet-200"
              >
                <Play className="h-3.5 w-3.5" />
                <span>Vidéo (15s)</span>
              </button>
            )}
          </div>
        )}
      </div>

      {/* Native-Feel Folder Browser Modal (Reads Subfolders + Hidden .Folders!) */}
      {browserOpen && (
        <div className="fixed inset-0 z-50 flex items-end justify-center bg-black/50 p-3 sm:items-center">
          <div className="flex max-h-[82dvh] w-full max-w-md flex-col overflow-hidden rounded-3xl bg-white shadow-xl dark:bg-[#131720] dark:border dark:border-white/10">
            <div className="flex items-center justify-between border-b border-slate-100 px-4 py-3 dark:border-white/[0.08]">
              <div className="min-w-0">
                <p className="text-sm font-bold text-slate-900 dark:text-white">Choisir le dossier photos</p>
                <p className="truncate text-[11px] text-slate-500 dark:text-slate-400">
                  {browseData?.currentPath || 'Stockage interne'}
                </p>
              </div>
              <button
                type="button"
                onClick={() => setBrowserOpen(false)}
                className="flex h-8 w-8 items-center justify-center rounded-full bg-slate-100 text-slate-600 dark:bg-white/10 dark:text-slate-300"
              >
                <X className="h-4 w-4" />
              </button>
            </div>

            <div className="flex items-center justify-between bg-slate-50 px-4 py-2 text-xs dark:bg-white/[0.03]">
              <span className="font-semibold text-slate-700 dark:text-slate-200">
                {browsing
                  ? 'Analyse récursive...'
                  : `${browseData?.photoCountRecursive ?? 0} photo(s) · ${browseData?.videoCountRecursive ?? 0} vidéo(s) (+ sous-dossiers & cachés)`}
              </span>
              {browseData?.parentPath && (
                <button
                  type="button"
                  onClick={() => void loadFolder(browseData.parentPath || undefined)}
                  className="inline-flex items-center gap-1 font-bold text-blue-600 dark:text-blue-400"
                >
                  <CornerLeftUp className="h-3.5 w-3.5" />
                  Remonter
                </button>
              )}
            </div>

            {browseError && (
              <div className="mx-4 mt-3 rounded-xl bg-rose-50 px-3 py-2 text-xs text-rose-700 dark:bg-rose-500/15 dark:text-rose-200">
                {browseError}
              </div>
            )}

            <div className="flex-1 space-y-1 overflow-y-auto px-3 py-2">
              {!browsing && (browseData?.folders || []).length === 0 && (
                <p className="py-8 text-center text-xs text-slate-400">
                  Aucun sous-dossier ici. Tu peux sélectionner ce dossier directement.
                </p>
              )}
              {(browseData?.folders || []).map((entry) => (
                <button
                  key={entry.path}
                  type="button"
                  onClick={() => void loadFolder(entry.path)}
                  className="flex w-full items-center justify-between rounded-xl px-3 py-2.5 text-left text-xs transition hover:bg-slate-100 dark:hover:bg-white/[0.05]"
                >
                  <span className="flex min-w-0 items-center gap-2.5">
                    {entry.isHidden ? (
                      <EyeOff className="h-4 w-4 shrink-0 text-violet-500" />
                    ) : (
                      <Folder className="h-4 w-4 shrink-0 text-amber-500" />
                    )}
                    <span className="truncate font-medium text-slate-800 dark:text-slate-100">
                      {entry.name}
                    </span>
                    {entry.isHidden && (
                      <span className="shrink-0 rounded-md bg-violet-50 px-1.5 py-0.5 text-[10px] font-semibold text-violet-700 dark:bg-violet-500/15 dark:text-violet-300">
                        Masqué
                      </span>
                    )}
                  </span>
                  <ChevronRight className="h-4 w-4 shrink-0 text-slate-400" />
                </button>
              ))}
            </div>

            <div className="border-t border-slate-100 p-3 dark:border-white/[0.08]">
              <button
                type="button"
                disabled={!browseData || browsing}
                onClick={selectCurrentBrowseFolder}
                className="inline-flex w-full items-center justify-center gap-2 rounded-xl bg-slate-900 py-3 text-xs font-bold text-white sc-solid-white disabled:opacity-40 dark:bg-blue-600"
              >
                <Check className="h-4 w-4" />
                <span>
                  Choisir ce dossier ({browseData?.photoCountRecursive ?? 0} photo
                  {(browseData?.photoCountRecursive ?? 0) > 1 ? 's' : ''})
                </span>
              </button>
            </div>
          </div>
        </div>
      )}
    </>
  );
};
