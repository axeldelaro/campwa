import React, { useState } from 'react';
import {
  Disc,
  Download,
  Mic,
  Play,
  RefreshCw,
  Square,
  Trash2,
  Video,
} from 'lucide-react';
import type {
  CameraFacingMode,
  DataRecordingsMsg,
  OfflineRecordingItem,
} from '../types/sentinel';

interface BlackboxRecorderTabProps {
  data: DataRecordingsMsg | null;
  loading: boolean;
  activeClipMedia: {
    recordingId: string;
    mimeType: string;
    base64?: string;
    progressPct?: number;
    loading: boolean;
    error?: string;
  } | null;
  onRefresh: () => Promise<void>;
  onStartRecording: (opts: {
    mode: 'audio' | 'video';
    durationSec: number;
    facing: CameraFacingMode;
  }) => Promise<void>;
  onStopRecording: () => Promise<void>;
  onDownloadOrPlayClip: (item: OfflineRecordingItem) => Promise<void>;
  onDeleteClip: (recordingId: string) => Promise<void>;
}

function formatBytes(bytes: number): string {
  if (bytes >= 1024 * 1024) return `${(bytes / (1024 * 1024)).toFixed(1)} Mo`;
  return `${Math.max(1, Math.round(bytes / 1024))} Ko`;
}

export const BlackboxRecorderTab: React.FC<BlackboxRecorderTabProps> = ({
  data,
  loading,
  activeClipMedia,
  onRefresh,
  onStartRecording,
  onStopRecording,
  onDownloadOrPlayClip,
  onDeleteClip,
}) => {
  const [recMode, setRecMode] = useState<'audio' | 'video'>('audio');
  const [durationSec, setDurationSec] = useState<number>(20);
  const [facing, setFacing] = useState<CameraFacingMode>('front');

  const isRecording = Boolean(data?.isRecording);
  const items = data?.items ?? [];

  return (
    <div className="space-y-3.5">
      {/* Control Card */}
      <div className="sc-card space-y-3.5 p-4">
        <div className="flex items-center justify-between gap-2">
          <div className="flex items-center gap-2.5">
            <div
              className={`flex h-9 w-9 shrink-0 items-center justify-center rounded-xl ${
                isRecording
                  ? 'bg-rose-50 text-rose-600 dark:bg-rose-500/15 dark:text-rose-400'
                  : 'bg-amber-50 text-amber-600 dark:bg-amber-500/15 dark:text-amber-400'
              }`}
            >
              <Disc className={`h-4.5 w-4.5 ${isRecording ? 'animate-spin' : ''}`} />
            </div>
            <div>
              <h2 className="text-sm font-semibold text-gray-900 dark:text-white">
                Boîte noire hors-ligne
              </h2>
              <p className="text-[11px] text-gray-500 dark:text-gray-400">
                Enregistre un clip local sur le téléphone même si la 4G est instable, puis le
                transfère en P2P
              </p>
            </div>
          </div>

          <button
            type="button"
            disabled={loading}
            onClick={() => void onRefresh()}
            className="inline-flex h-8 w-8 items-center justify-center rounded-xl border border-gray-200 bg-white text-gray-600 transition hover:bg-gray-50 disabled:opacity-45 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-300"
            title="Actualiser"
          >
            <RefreshCw className={`h-3.5 w-3.5 ${loading ? 'animate-spin' : ''}`} />
          </button>
        </div>

        {data?.error && (
          <div className="rounded-xl border border-rose-200 bg-rose-50 px-3 py-2 text-xs text-rose-700 dark:border-rose-500/30 dark:bg-rose-500/10 dark:text-rose-200">
            {data.error}
          </div>
        )}

        {isRecording ? (
          <div className="flex items-center justify-between gap-3 rounded-xl border border-rose-200 bg-rose-50 px-3.5 py-3 dark:border-rose-500/30 dark:bg-rose-500/10">
            <div className="flex items-center gap-2 text-xs font-semibold text-rose-800 dark:text-rose-200">
              <span className="h-2.5 w-2.5 animate-pulse rounded-full bg-rose-600" />
              <span>
                Enregistrement {data?.activeMode === 'video' ? 'Vidéo + Audio' : 'Audio'} en cours…
              </span>
            </div>
            <button
              type="button"
              onClick={() => void onStopRecording()}
              className="inline-flex items-center gap-1.5 rounded-xl bg-rose-600 px-3 py-1.5 text-xs font-semibold text-white sc-solid-white transition hover:bg-rose-700"
            >
              <Square className="h-3.5 w-3.5" />
              <span>Arrêter</span>
            </button>
          </div>
        ) : (
          <div className="space-y-3">
            <div className="grid grid-cols-1 gap-2 sm:grid-cols-2">
              <div className="sc-segment grid-cols-2">
                <button
                  type="button"
                  onClick={() => setRecMode('audio')}
                  className={`inline-flex items-center justify-center gap-1.5 rounded-lg py-2 text-xs font-semibold transition ${
                    recMode === 'audio'
                      ? 'bg-white text-gray-900 shadow-sm dark:bg-[#232a38] dark:text-white'
                      : 'text-gray-500 dark:text-gray-400'
                  }`}
                >
                  <Mic className="h-3.5 w-3.5" />
                  <span>Audio (Micro)</span>
                </button>
                <button
                  type="button"
                  onClick={() => setRecMode('video')}
                  className={`inline-flex items-center justify-center gap-1.5 rounded-lg py-2 text-xs font-semibold transition ${
                    recMode === 'video'
                      ? 'bg-white text-gray-900 shadow-sm dark:bg-[#232a38] dark:text-white'
                      : 'text-gray-500 dark:text-gray-400'
                  }`}
                >
                  <Video className="h-3.5 w-3.5" />
                  <span>Caméra + Micro</span>
                </button>
              </div>

              <div className="sc-segment grid-cols-3">
                {[15, 30, 60].map((sec) => (
                  <button
                    key={sec}
                    type="button"
                    onClick={() => setDurationSec(sec)}
                    className={`sc-tabular rounded-lg py-2 text-xs font-semibold transition ${
                      durationSec === sec
                        ? 'bg-white text-gray-900 shadow-sm dark:bg-[#232a38] dark:text-white'
                        : 'text-gray-500 dark:text-gray-400'
                    }`}
                  >
                    {sec} s
                  </button>
                ))}
              </div>
            </div>

            <div className="flex flex-wrap items-center justify-between gap-2">
              {recMode === 'video' ? (
                <div className="sc-segment grid-cols-2 w-44">
                  <button
                    type="button"
                    onClick={() => setFacing('front')}
                    className={`rounded-lg py-1.5 text-[11px] font-semibold transition ${
                      facing === 'front'
                        ? 'bg-white text-gray-900 shadow-sm dark:bg-[#232a38] dark:text-white'
                        : 'text-gray-500 dark:text-gray-400'
                    }`}
                  >
                    Avant
                  </button>
                  <button
                    type="button"
                    onClick={() => setFacing('back')}
                    className={`rounded-lg py-1.5 text-[11px] font-semibold transition ${
                      facing === 'back'
                        ? 'bg-white text-gray-900 shadow-sm dark:bg-[#232a38] dark:text-white'
                        : 'text-gray-500 dark:text-gray-400'
                    }`}
                  >
                    Arrière
                  </button>
                </div>
              ) : (
                <span className="text-[11px] text-gray-500 dark:text-gray-400">
                  Stocké dans le coffre chiffré interne de l’application
                </span>
              )}

              <button
                type="button"
                onClick={() => void onStartRecording({ mode: recMode, durationSec, facing })}
                className="inline-flex items-center gap-1.5 rounded-xl bg-blue-600 px-4 py-2 text-xs font-semibold text-white sc-solid-white transition hover:bg-blue-700"
              >
                <Disc className="h-3.5 w-3.5" />
                <span>Lancer ({durationSec}s)</span>
              </button>
            </div>
          </div>
        )}
      </div>

      {/* Active Clip Player */}
      {activeClipMedia && (
        <div className="sc-card space-y-2.5 p-4">
          <div className="flex items-center justify-between text-xs">
            <span className="font-semibold text-gray-900 dark:text-white">
              Lecteur Boîte noire
            </span>
            {activeClipMedia.base64 && (
              <a
                href={`data:${activeClipMedia.mimeType};base64,${activeClipMedia.base64}`}
                download={`blackbox_${activeClipMedia.recordingId}.${
                  activeClipMedia.mimeType.includes('video') ? 'mp4' : 'm4a'
                }`}
                className="inline-flex items-center gap-1 font-semibold text-blue-600 dark:text-blue-400"
              >
                <Download className="h-3.5 w-3.5" />
                <span>Télécharger</span>
              </a>
            )}
          </div>

          {activeClipMedia.loading ? (
            <div className="flex items-center gap-2 py-6 text-xs text-gray-500">
              <RefreshCw className="h-4 w-4 animate-spin" />
              <span>
                Transfert du clip en cours
                {activeClipMedia.progressPct ? ` (${activeClipMedia.progressPct}%)` : '…'}
              </span>
            </div>
          ) : activeClipMedia.error ? (
            <div className="rounded-xl bg-rose-50 p-3 text-xs text-rose-700 dark:bg-rose-500/10 dark:text-rose-200">
              {activeClipMedia.error}
            </div>
          ) : activeClipMedia.base64 ? (
            activeClipMedia.mimeType.includes('video') ? (
              <video
                controls
                autoPlay
                playsInline
                src={`data:${activeClipMedia.mimeType};base64,${activeClipMedia.base64}`}
                className="max-h-72 w-full rounded-xl bg-black object-contain"
              />
            ) : (
              <audio
                controls
                autoPlay
                src={`data:${activeClipMedia.mimeType};base64,${activeClipMedia.base64}`}
                className="w-full"
              />
            )
          ) : null}
        </div>
      )}

      {/* Clips Archive List */}
      <div className="sc-card overflow-hidden">
        <div className="border-b border-gray-100 px-4 py-3 text-xs font-semibold text-gray-900 dark:border-white/[0.06] dark:text-white">
          Clips enregistrés ({items.length})
        </div>

        {items.length === 0 ? (
          <div className="px-4 py-10 text-center text-xs text-gray-500 dark:text-gray-400">
            Aucun clip boîte noire enregistré sur l’appareil.
          </div>
        ) : (
          <div className="divide-y divide-gray-100 dark:divide-white/[0.06]">
            {items.map((clip) => (
              <div
                key={clip.id}
                className="flex items-center justify-between gap-3 px-4 py-3 text-xs"
              >
                <div className="flex min-w-0 items-center gap-2.5">
                  <div className="flex h-9 w-9 shrink-0 items-center justify-center rounded-xl bg-gray-100 text-gray-700 dark:bg-white/[0.07] dark:text-gray-200">
                    {clip.mode === 'video' ? (
                      <Video className="h-4 w-4 text-blue-600 dark:text-blue-400" />
                    ) : (
                      <Mic className="h-4 w-4 text-amber-500" />
                    )}
                  </div>
                  <div className="min-w-0">
                    <div className="font-semibold text-gray-900 dark:text-white">
                      {clip.mode === 'video' ? 'Clip Caméra + Audio' : 'Clip Audio Micro'} ·{' '}
                      {clip.durationSec}s
                    </div>
                    <div className="sc-tabular text-[11px] text-gray-500 dark:text-gray-400">
                      {new Date(clip.startedAt).toLocaleString('fr-FR', {
                        day: '2-digit',
                        month: '2-digit',
                        hour: '2-digit',
                        minute: '2-digit',
                      })}{' '}
                      · {formatBytes(clip.sizeBytes)}
                    </div>
                  </div>
                </div>

                <div className="flex shrink-0 items-center gap-1.5">
                  <button
                    type="button"
                    onClick={() => void onDownloadOrPlayClip(clip)}
                    className="inline-flex items-center gap-1 rounded-xl bg-blue-600 px-3 py-1.5 text-xs font-semibold text-white sc-solid-white transition hover:bg-blue-700"
                  >
                    <Play className="h-3.5 w-3.5" />
                    <span>Lire</span>
                  </button>
                  <button
                    type="button"
                    onClick={() => void onDeleteClip(clip.id)}
                    className="inline-flex h-8 w-8 items-center justify-center rounded-xl border border-gray-200 bg-white text-gray-500 transition hover:border-rose-300 hover:text-rose-600 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-300"
                    title="Supprimer"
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
