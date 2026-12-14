import React from 'react';
import {
  AlertTriangle,
  Camera,
  CameraOff,
  Download,
  Flashlight,
  Maximize2,
  Mic,
  MicOff,
  Monitor,
  Power,
  RefreshCw,
  Video,
  Volume2,
  VolumeX,
} from 'lucide-react';
import type {
  CameraFacingMode,
  DeviceTelemetry,
  MediaSourceMode,
  SnapshotItem,
} from '../types/sentinel';

interface LiveMediaTabProps {
  streamNotice: string | null;
  videoContainerRef: React.RefObject<HTMLDivElement>;
  videoRef: React.RefObject<HTMLVideoElement>;
  isStreaming: boolean;
  mediaMode: MediaSourceMode;
  cameraFacing: CameraFacingMode;
  localAudioMuted: boolean;
  canViewScreen: boolean;
  canSwitchCam: boolean;
  canUseAudio: boolean;
  canUseIntercom: boolean;
  remoteMicEnabled: boolean;
  talkieActive: boolean;
  talkieLocked: boolean;
  telemetry: DeviceTelemetry | null;
  snapshots: SnapshotItem[];
  onWakeMedia: (mode: MediaSourceMode) => Promise<void>;
  onStopStream: () => Promise<void>;
  onToggleFacing: () => Promise<void>;
  onToggleRemoteMic: () => Promise<void>;
  onToggleTorch: () => Promise<void>;
  onCaptureSnapshot: () => void;
  onToggleLocalAudioMuted: () => void;
  onFullscreen: () => void;
  onToggleTalkie: () => void;
}

export const LiveMediaTab: React.FC<LiveMediaTabProps> = ({
  streamNotice,
  videoContainerRef,
  videoRef,
  isStreaming,
  mediaMode,
  cameraFacing,
  localAudioMuted,
  canViewScreen,
  canSwitchCam,
  canUseAudio,
  canUseIntercom,
  remoteMicEnabled,
  talkieActive,
  talkieLocked,
  telemetry,
  snapshots,
  onWakeMedia,
  onStopStream,
  onToggleFacing,
  onToggleRemoteMic,
  onToggleTorch,
  onCaptureSnapshot,
  onToggleLocalAudioMuted,
  onFullscreen,
  onToggleTalkie,
}) => {
  return (
    <div className="space-y-3.5">
      {streamNotice && (
        <div className="flex items-center gap-2 rounded-xl border border-amber-200 bg-amber-50 px-3.5 py-2.5 text-xs text-amber-800 dark:border-amber-500/30 dark:bg-amber-500/10 dark:text-amber-200">
          <AlertTriangle className="h-4 w-4 shrink-0" />
          <span>{streamNotice}</span>
        </div>
      )}

      <div ref={videoContainerRef} className="sc-card relative aspect-video w-full overflow-hidden bg-black">
        {isStreaming && (
          <div className="absolute left-3 top-3 z-20 flex items-center gap-1.5 rounded-full bg-black/70 px-2.5 py-1 text-[11px] font-semibold text-white sc-solid-white backdrop-blur">
            <span className="h-2 w-2 animate-pulse rounded-full bg-rose-500" />
            <span>
              {mediaMode === 'screen'
                ? 'Écran en direct'
                : `Caméra ${cameraFacing === 'front' ? 'avant' : 'arrière'}`}
            </span>
          </div>
        )}

        <video
          ref={videoRef}
          autoPlay
          playsInline
          muted={localAudioMuted}
          className={`h-full w-full object-contain ${isStreaming ? 'opacity-100' : 'opacity-0'}`}
        />

        {!isStreaming && (
          <div className="absolute inset-0 flex flex-col items-center justify-center p-5 text-center">
            <CameraOff className="h-8 w-8 text-gray-400" />
            <div className="mt-2 text-sm font-semibold text-white sc-solid-white">
              Flux en veille
            </div>
            <div className="mt-4 flex flex-wrap justify-center gap-2">
              <button
                type="button"
                onClick={() => void onWakeMedia('camera')}
                className="inline-flex items-center gap-2 rounded-xl bg-blue-600 px-4 py-2.5 text-xs font-semibold text-white sc-solid-white shadow-sm transition hover:bg-blue-700"
              >
                <Video className="h-4 w-4" />
                <span>Allumer caméra</span>
              </button>
              {canViewScreen && (
                <button
                  type="button"
                  onClick={() => void onWakeMedia('screen')}
                  className="inline-flex items-center gap-2 rounded-xl border border-white/20 bg-white/10 px-4 py-2.5 text-xs font-semibold text-white sc-solid-white hover:bg-white/15"
                >
                  <Monitor className="h-4 w-4" />
                  <span>Voir l’écran</span>
                </button>
              )}
            </div>
          </div>
        )}
      </div>

      <div className="sc-card space-y-3 p-4">
        <div className="grid grid-cols-2 gap-2 sm:grid-cols-3">
          {!isStreaming ? (
            <button
              type="button"
              onClick={() => void onWakeMedia('camera')}
              className="col-span-2 inline-flex items-center justify-center gap-2 rounded-xl bg-blue-600 py-2.5 text-xs font-semibold text-white sc-solid-white transition hover:bg-blue-700 sm:col-span-1"
            >
              <Video className="h-4 w-4" />
              <span>Allumer</span>
            </button>
          ) : (
            <button
              type="button"
              onClick={() => void onStopStream()}
              className="col-span-2 inline-flex items-center justify-center gap-2 rounded-xl bg-rose-600 py-2.5 text-xs font-semibold text-white sc-solid-white transition hover:bg-rose-500 sm:col-span-1"
            >
              <Power className="h-4 w-4" />
              <span>Couper</span>
            </button>
          )}

          {mediaMode === 'camera' && (
            <button
              type="button"
              disabled={!canSwitchCam}
              onClick={() => void onToggleFacing()}
              className="inline-flex items-center justify-center gap-1.5 rounded-xl border border-gray-200 bg-white py-2.5 text-xs font-semibold text-gray-800 hover:bg-gray-50 disabled:opacity-35 dark:border-white/10 dark:bg-white/[0.04] dark:text-white"
            >
              <RefreshCw className="h-3.5 w-3.5" />
              <span>{cameraFacing === 'front' ? 'Avant' : 'Arrière'}</span>
            </button>
          )}

          <button
            type="button"
            disabled={!canUseAudio}
            onClick={() => void onToggleRemoteMic()}
            className={`inline-flex items-center justify-center gap-1.5 rounded-xl border py-2.5 text-xs font-semibold disabled:opacity-35 ${
              remoteMicEnabled && canUseAudio
                ? 'border-emerald-600 bg-emerald-600 text-white sc-solid-white'
                : 'border-gray-200 bg-white text-gray-800 dark:border-white/10 dark:bg-white/[0.04] dark:text-white'
            }`}
          >
            {remoteMicEnabled ? <Mic className="h-3.5 w-3.5" /> : <MicOff className="h-3.5 w-3.5" />}
            <span>{remoteMicEnabled ? 'Micro ON' : 'Micro OFF'}</span>
          </button>

          <button
            type="button"
            onClick={() => void onToggleTorch()}
            className={`inline-flex items-center justify-center gap-1.5 rounded-xl border py-2.5 text-xs font-semibold ${
              telemetry?.torchEnabled
                ? 'border-amber-500 bg-amber-500 text-white sc-solid-white'
                : 'border-gray-200 bg-white text-gray-800 dark:border-white/10 dark:bg-white/[0.04] dark:text-white'
            }`}
          >
            <Flashlight className="h-3.5 w-3.5" />
            <span>Torche</span>
          </button>

          <button
            type="button"
            disabled={!isStreaming}
            onClick={onCaptureSnapshot}
            className="inline-flex items-center justify-center gap-1.5 rounded-xl border border-gray-200 bg-white py-2.5 text-xs font-semibold text-gray-800 disabled:opacity-35 dark:border-white/10 dark:bg-white/[0.04] dark:text-white"
          >
            <Camera className="h-3.5 w-3.5" />
            <span>Capture</span>
          </button>

          <button
            type="button"
            onClick={onToggleLocalAudioMuted}
            className="inline-flex items-center justify-center gap-1.5 rounded-xl border border-gray-200 bg-white py-2.5 text-xs font-semibold text-gray-800 dark:border-white/10 dark:bg-white/[0.04] dark:text-white"
          >
            {localAudioMuted ? (
              <VolumeX className="h-3.5 w-3.5 text-rose-500" />
            ) : (
              <Volume2 className="h-3.5 w-3.5 text-emerald-600" />
            )}
            <span>{localAudioMuted ? 'Son coupé' : 'Écouter'}</span>
          </button>

          {isStreaming && (
            <button
              type="button"
              onClick={onFullscreen}
              className="inline-flex items-center justify-center gap-1.5 rounded-xl border border-gray-200 bg-white py-2.5 text-xs font-semibold text-gray-800 dark:border-white/10 dark:bg-white/[0.04] dark:text-white"
            >
              <Maximize2 className="h-3.5 w-3.5" />
              <span>Plein écran</span>
            </button>
          )}
        </div>

        {canUseIntercom && (
          <div className="flex items-center justify-between gap-2 border-t border-gray-100 pt-3 dark:border-white/[0.06]">
            <span className="text-xs font-medium text-gray-700 dark:text-gray-300">
              Parler au haut-parleur
            </span>
            <button
              type="button"
              onClick={onToggleTalkie}
              className={`inline-flex items-center gap-1.5 rounded-xl px-4 py-2 text-xs font-semibold transition ${
                talkieActive || talkieLocked
                  ? 'bg-rose-600 text-white sc-solid-white'
                  : 'bg-slate-900 text-white sc-solid-white dark:bg-blue-600'
              }`}
            >
              <Mic className="h-3.5 w-3.5" />
              <span>{talkieActive ? 'Couper micro' : 'Parler'}</span>
            </button>
          </div>
        )}
      </div>

      {snapshots.length > 0 && (
        <div className="sc-card p-4">
          <div className="mb-2.5 text-xs font-semibold text-gray-900 dark:text-white">
            Photos capturées ({snapshots.length})
          </div>
          <div className="grid grid-cols-2 gap-2.5 sm:grid-cols-3">
            {snapshots.map((snap) => (
              <div
                key={snap.id}
                className="overflow-hidden rounded-xl border border-gray-200 dark:border-white/10"
              >
                <img src={snap.dataUrl} alt="Capture" className="aspect-video w-full object-cover" />
                <div className="flex items-center justify-between px-2.5 py-1.5 text-[11px] text-gray-500">
                  <span>{new Date(snap.timestamp).toLocaleTimeString('fr-FR')}</span>
                  <a
                    href={snap.dataUrl}
                    download={`capture_${snap.timestamp}.png`}
                    className="inline-flex items-center gap-1 font-semibold text-blue-600 dark:text-blue-400"
                  >
                    <Download className="h-3 w-3" />
                    PNG
                  </a>
                </div>
              </div>
            ))}
          </div>
        </div>
      )}
    </div>
  );
};
