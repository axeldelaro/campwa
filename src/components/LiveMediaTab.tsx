import React, { useEffect, useRef, useState } from 'react';
import {
  AlertTriangle,
  ArrowLeft,
  Bell,
  Camera,
  CameraOff,
  Circle,
  Download,
  Eye,
  Flashlight,
  Hand,
  Home,
  Lock,
  Maximize2,
  Mic,
  MicOff,
  Monitor,
  Power,
  RefreshCw,
  Send,
  ShieldOff,
  Square,
  Sun,
  Type,
  Video,
  Volume2,
  VolumeX,
  Zap,
} from 'lucide-react';
import type {
  CameraFacingMode,
  CmdRemoteControlMsg,
  DataRemoteScreenFrameMsg,
  DeviceTelemetry,
  MediaSourceMode,
  SnapshotItem,
} from '../types/sentinel';

export type LiveInnerView = 'camera' | 'remote';

interface LiveMediaTabProps {
  activeView?: LiveInnerView;
  onChangeView?: (view: LiveInnerView) => void;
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
  canControlScreen?: boolean;
  p2pOpen?: boolean;
  remoteMicEnabled: boolean;
  talkieActive: boolean;
  talkieLocked: boolean;
  telemetry: DeviceTelemetry | null;
  remoteFrame?: DataRemoteScreenFrameMsg | null;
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
  onSendRemoteControl?: (
    opts: Omit<CmdRemoteControlMsg, 'type' | 'requestId' | 'ts'>
  ) => Promise<void>;
}

interface TapRipple {
  id: number;
  xPct: number;
  yPct: number;
  kind: 'tap' | 'long' | 'swipe';
}

export const LiveMediaTab: React.FC<LiveMediaTabProps> = ({
  activeView = 'camera',
  onChangeView,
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
  canControlScreen = true,
  p2pOpen = false,
  remoteMicEnabled,
  talkieActive,
  talkieLocked,
  telemetry,
  remoteFrame,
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
  onSendRemoteControl,
}) => {
  const [view, setView] = useState<LiveInnerView>(activeView);
  const [silentLiveActive, setSilentLiveActive] = useState(false);
  const [remoteText, setRemoteText] = useState('');
  const [showTextBar, setShowTextBar] = useState(false);
  const [ripples, setRipples] = useState<TapRipple[]>([]);
  const [optimisticTouchMuted, setOptimisticTouchMuted] = useState<boolean | null>(null);

  const imgRef = useRef<HTMLImageElement | null>(null);
  const gestureSurfaceRef = useRef<HTMLDivElement | null>(null);
  const lastFrameReqAtRef = useRef<number>(0);
  const lastWheelAtRef = useRef<number>(0);
  const nextFrameTimerRef = useRef<number | null>(null);
  const pointerDownRef = useRef<{
    pointerId: number;
    normX: number;
    normY: number;
    clientX: number;
    clientY: number;
    downAt: number;
  } | null>(null);

  useEffect(() => {
    setView(activeView);
  }, [activeView]);

  useEffect(() => {
    if (telemetry?.remoteTouchMuted !== undefined) {
      setOptimisticTouchMuted(null);
    }
  }, [telemetry?.remoteTouchMuted]);

  const switchView = (next: LiveInnerView) => {
    setView(next);
    onChangeView?.(next);
    if (next === 'remote' && canControlScreen && !(isStreaming && mediaMode === 'screen')) {
      setSilentLiveActive(true);
    }
  };

  const isWebRtcScreen = isStreaming && mediaMode === 'screen';
  const touchMuted =
    optimisticTouchMuted !== null
      ? optimisticTouchMuted
      : Boolean(telemetry?.remoteTouchMuted);

  const requestFreshFrameRespectingCooldown = (minDelayMs = 0) => {
    if (isWebRtcScreen || !onSendRemoteControl) return;
    if (nextFrameTimerRef.current !== null) {
      window.clearTimeout(nextFrameTimerRef.current);
      nextFrameTimerRef.current = null;
    }
    const elapsed = Date.now() - lastFrameReqAtRef.current;
    const waitMs = Math.max(minDelayMs, 1_220 - elapsed);
    nextFrameTimerRef.current = window.setTimeout(() => {
      nextFrameTimerRef.current = null;
      if (document.hidden) return;
      lastFrameReqAtRef.current = Date.now();
      void onSendRemoteControl({ action: 'get_frame', maxWidth: 640 });
    }, waitMs);
  };

  // Sequential Android 11+ Accessibility frame loop (>= 1220ms spacing so Android OS never rate-limits!)
  useEffect(() => {
    if (view !== 'remote' || !silentLiveActive || isWebRtcScreen || !onSendRemoteControl) {
      if (nextFrameTimerRef.current !== null) {
        window.clearTimeout(nextFrameTimerRef.current);
        nextFrameTimerRef.current = null;
      }
      return;
    }
    requestFreshFrameRespectingCooldown(0);
    const watchdog = window.setInterval(() => {
      if (document.hidden) return;
      if (Date.now() - lastFrameReqAtRef.current >= 4_200) {
        lastFrameReqAtRef.current = Date.now();
        void onSendRemoteControl({ action: 'get_frame', maxWidth: 640 });
      }
    }, 2_200);
    return () => {
      window.clearInterval(watchdog);
      if (nextFrameTimerRef.current !== null) {
        window.clearTimeout(nextFrameTimerRef.current);
        nextFrameTimerRef.current = null;
      }
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [view, silentLiveActive, isWebRtcScreen, onSendRemoteControl]);

  // Whenever a frame arrives from the phone, schedule the next sequential frame cleanly
  useEffect(() => {
    if (view !== 'remote' || !silentLiveActive || isWebRtcScreen || !remoteFrame?.ts) return;
    requestFreshFrameRespectingCooldown(p2pOpen ? 1_180 : 1_350);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [remoteFrame?.ts, view, silentLiveActive, isWebRtcScreen, p2pOpen]);

  const scheduleQuickFrameRefresh = () => {
    requestFreshFrameRespectingCooldown(320);
  };

  const handleWheelScroll = (e: React.WheelEvent<HTMLDivElement>) => {
    if (view !== 'remote' || !canControlScreen || !onSendRemoteControl) return;
    const now = Date.now();
    if (now - lastWheelAtRef.current < 420) return;
    if (Math.abs(e.deltaY) < 8) return;
    lastWheelAtRef.current = now;
    const scrollDown = e.deltaY > 0;
    void onSendRemoteControl({
      action: 'swipe',
      x: 0.5,
      y: scrollDown ? 0.72 : 0.3,
      x2: 0.5,
      y2: scrollDown ? 0.28 : 0.74,
      durationMs: 220,
    });
    scheduleQuickFrameRefresh();
  };

  const computeNormalizedCoords = (
    clientX: number,
    clientY: number
  ): { x: number; y: number } | null => {
    const surface = gestureSurfaceRef.current;
    if (!surface) return null;
    const rect = surface.getBoundingClientRect();
    if (rect.width <= 0 || rect.height <= 0) return null;

    // Account for object-contain letterboxing using actual media dimensions
    let mediaW = 0;
    let mediaH = 0;
    if (isWebRtcScreen && videoRef.current && videoRef.current.videoWidth > 0) {
      mediaW = videoRef.current.videoWidth;
      mediaH = videoRef.current.videoHeight;
    } else if (remoteFrame?.width && remoteFrame?.height) {
      mediaW = remoteFrame.width;
      mediaH = remoteFrame.height;
    } else if (imgRef.current && imgRef.current.naturalWidth > 0) {
      mediaW = imgRef.current.naturalWidth;
      mediaH = imgRef.current.naturalHeight;
    }

    let boxLeft = rect.left;
    let boxTop = rect.top;
    let boxW = rect.width;
    let boxH = rect.height;

    if (mediaW > 0 && mediaH > 0) {
      const containerRatio = rect.width / rect.height;
      const mediaRatio = mediaW / mediaH;
      if (mediaRatio > containerRatio) {
        boxW = rect.width;
        boxH = rect.width / mediaRatio;
        boxTop = rect.top + (rect.height - boxH) / 2;
      } else {
        boxH = rect.height;
        boxW = rect.height * mediaRatio;
        boxLeft = rect.left + (rect.width - boxW) / 2;
      }
    }

    const x = Math.max(0, Math.min(1, (clientX - boxLeft) / Math.max(1, boxW)));
    const y = Math.max(0, Math.min(1, (clientY - boxTop) / Math.max(1, boxH)));
    return { x, y };
  };

  const pushRipple = (clientX: number, clientY: number, kind: TapRipple['kind']) => {
    const surface = gestureSurfaceRef.current;
    if (!surface) return;
    const rect = surface.getBoundingClientRect();
    const xPct = Math.max(2, Math.min(98, ((clientX - rect.left) / Math.max(1, rect.width)) * 100));
    const yPct = Math.max(2, Math.min(98, ((clientY - rect.top) / Math.max(1, rect.height)) * 100));
    const id = Date.now() + Math.random();
    setRipples((prev) => [...prev.slice(-3), { id, xPct, yPct, kind }]);
    window.setTimeout(() => {
      setRipples((prev) => prev.filter((r) => r.id !== id));
    }, 520);
  };

  const handlePointerDown = (e: React.PointerEvent<HTMLDivElement>) => {
    if (view !== 'remote' || !canControlScreen || !onSendRemoteControl) return;
    if (!isWebRtcScreen && !remoteFrame?.base64) return;
    const norm = computeNormalizedCoords(e.clientX, e.clientY);
    if (!norm) return;
    e.currentTarget.setPointerCapture(e.pointerId);
    pointerDownRef.current = {
      pointerId: e.pointerId,
      normX: norm.x,
      normY: norm.y,
      clientX: e.clientX,
      clientY: e.clientY,
      downAt: Date.now(),
    };
  };

  const handlePointerUp = (e: React.PointerEvent<HTMLDivElement>) => {
    const start = pointerDownRef.current;
    pointerDownRef.current = null;
    if (!start || start.pointerId !== e.pointerId || !onSendRemoteControl) return;

    const end = computeNormalizedCoords(e.clientX, e.clientY) ?? {
      x: start.normX,
      y: start.normY,
    };
    const dxPx = e.clientX - start.clientX;
    const dyPx = e.clientY - start.clientY;
    const distPx = Math.hypot(dxPx, dyPx);
    const dtMs = Math.max(40, Date.now() - start.downAt);

    if (distPx > 18) {
      pushRipple(e.clientX, e.clientY, 'swipe');
      void onSendRemoteControl({
        action: 'swipe',
        x: Number(start.normX.toFixed(4)),
        y: Number(start.normY.toFixed(4)),
        x2: Number(end.x.toFixed(4)),
        y2: Number(end.y.toFixed(4)),
        durationMs: Math.min(550, Math.max(170, dtMs)),
      });
    } else if (dtMs >= 460) {
      pushRipple(e.clientX, e.clientY, 'long');
      void onSendRemoteControl({
        action: 'long_press',
        x: Number(start.normX.toFixed(4)),
        y: Number(start.normY.toFixed(4)),
        durationMs: 620,
      });
    } else {
      pushRipple(e.clientX, e.clientY, 'tap');
      void onSendRemoteControl({
        action: 'tap',
        x: Number(start.normX.toFixed(4)),
        y: Number(start.normY.toFixed(4)),
      });
    }
    scheduleQuickFrameRefresh();
  };

  const handleTogglePhysicalTouchMute = async () => {
    if (!onSendRemoteControl) return;
    const nextMuted = !touchMuted;
    setOptimisticTouchMuted(nextMuted);
    await onSendRemoteControl({
      action: 'set_touch_mute',
      muted: nextMuted,
    });
  };

  const handleNavKey = async (
    action: 'back' | 'home' | 'recents' | 'notifications' | 'lock'
  ) => {
    if (!onSendRemoteControl) return;
    await onSendRemoteControl({ action });
    scheduleQuickFrameRefresh();
  };

  const handleSendText = async (e: React.FormEvent) => {
    e.preventDefault();
    const clean = remoteText.trim();
    if (!clean || !onSendRemoteControl) return;
    setRemoteText('');
    await onSendRemoteControl({ action: 'input_text', text: clean });
    scheduleQuickFrameRefresh();
  };

  const isPortraitRemote =
    view === 'remote' &&
    (!remoteFrame?.width || !remoteFrame?.height || remoteFrame.height >= remoteFrame.width);

  const hasRemoteVisual = isWebRtcScreen || Boolean(remoteFrame?.base64);

  return (
    <div className="space-y-3.5">
      {/* Sub-Menu: Caméra & Talkie | Télécommande Écran */}
      <div className="sc-segment grid-cols-2">
        <button
          type="button"
          onClick={() => switchView('camera')}
          className={`inline-flex items-center justify-center gap-1.5 rounded-lg py-2 text-xs font-semibold transition ${
            view === 'camera'
              ? 'bg-white text-gray-900 shadow-sm dark:bg-[#232a38] dark:text-white'
              : 'text-gray-600 dark:text-gray-300'
          }`}
        >
          <Video className="h-3.5 w-3.5 shrink-0" />
          <span>Caméra & Talkie</span>
        </button>
        <button
          type="button"
          onClick={() => switchView('remote')}
          className={`inline-flex items-center justify-center gap-1.5 rounded-lg py-2 text-xs font-semibold transition ${
            view === 'remote'
              ? 'bg-white text-gray-900 shadow-sm dark:bg-[#232a38] dark:text-white'
              : 'text-gray-600 dark:text-gray-300'
          }`}
        >
          <Hand className="h-3.5 w-3.5 shrink-0" />
          <span>Télécommande Écran</span>
          {touchMuted && (
            <span className="h-2 w-2 rounded-full bg-rose-500" title="Tactile téléphone coupé" />
          )}
        </button>
      </div>

      {streamNotice && (
        <div className="flex items-center gap-2 rounded-xl border border-amber-200 bg-amber-50 px-3.5 py-2.5 text-xs text-amber-800 dark:border-amber-500/30 dark:bg-amber-500/10 dark:text-amber-200">
          <AlertTriangle className="h-4 w-4 shrink-0" />
          <span>{streamNotice}</span>
        </div>
      )}

      {/* Remote Control Top Strip (Touch Freeze Switch + Mode) */}
      {view === 'remote' && (
        <div className="sc-card space-y-3 p-3.5">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <button
              type="button"
              disabled={!canControlScreen || !onSendRemoteControl}
              onClick={() => void handleTogglePhysicalTouchMute()}
              className={`inline-flex items-center gap-2 rounded-xl border px-3 py-2 text-xs font-semibold transition disabled:opacity-40 ${
                touchMuted
                  ? 'border-rose-600 bg-rose-600 text-white sc-solid-white shadow-xs'
                  : 'border-gray-200 bg-gray-50 text-gray-800 hover:bg-gray-100 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-100'
              }`}
            >
              <ShieldOff className="h-3.5 w-3.5 shrink-0" />
              <span>
                {touchMuted ? 'Tactile téléphone COUPÉ' : 'Couper le tactile du téléphone'}
              </span>
            </button>

            <div className="flex items-center gap-1.5">
              {p2pOpen && (
                <span className="inline-flex items-center gap-1 rounded-lg bg-blue-50 px-2 py-1 text-[10px] font-semibold text-blue-700 dark:bg-blue-500/15 dark:text-blue-300">
                  <Zap className="h-3 w-3" />
                  P2P
                </span>
              )}

              {!isWebRtcScreen ? (
                <button
                  type="button"
                  onClick={() => setSilentLiveActive((v) => !v)}
                  className={`inline-flex items-center gap-1.5 rounded-xl px-3 py-2 text-xs font-semibold transition ${
                    silentLiveActive
                      ? 'bg-emerald-600 text-white sc-solid-white'
                      : 'bg-blue-600 text-white sc-solid-white hover:bg-blue-700'
                  }`}
                >
                  <Eye className="h-3.5 w-3.5" />
                  <span>{silentLiveActive ? 'Aperçu actif' : 'Démarrer aperçu'}</span>
                </button>
              ) : (
                <button
                  type="button"
                  onClick={() => void onStopStream()}
                  className="inline-flex items-center gap-1.5 rounded-xl bg-rose-600 px-3 py-2 text-xs font-semibold text-white sc-solid-white"
                >
                  <Power className="h-3.5 w-3.5" />
                  <span>Stop HD</span>
                </button>
              )}

              <button
                type="button"
                disabled={!canControlScreen || !onSendRemoteControl}
                onClick={() => {
                  void onSendRemoteControl?.({ action: 'wake_screen' });
                  setSilentLiveActive(true);
                  requestFreshFrameRespectingCooldown(450);
                }}
                className="inline-flex items-center gap-1 rounded-xl border border-gray-200 bg-white px-2.5 py-2 text-xs font-semibold text-gray-700 hover:bg-gray-50 disabled:opacity-40 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200"
                title="Réveiller l’écran du téléphone s’il est en veille"
              >
                <Sun className="h-3.5 w-3.5 text-amber-500" />
                <span className="hidden sm:inline">Réveiller</span>
              </button>

              {canViewScreen && !isWebRtcScreen && (
                <button
                  type="button"
                  onClick={() => {
                    setSilentLiveActive(false);
                    void onWakeMedia('screen');
                  }}
                  className="inline-flex items-center gap-1 rounded-xl border border-gray-200 bg-white px-2.5 py-2 text-xs font-semibold text-gray-700 hover:bg-gray-50 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200"
                  title="Flux écran WebRTC HD"
                >
                  <Monitor className="h-3.5 w-3.5" />
                  <span className="hidden sm:inline">Flux HD</span>
                </button>
              )}
            </div>
          </div>

          {remoteFrame?.error && !isWebRtcScreen && (
            <div className="rounded-xl border border-amber-200 bg-amber-50 px-3 py-2 text-[11px] text-amber-800 dark:border-amber-500/30 dark:bg-amber-500/10 dark:text-amber-200">
              {remoteFrame.error}
            </div>
          )}
        </div>
      )}

      {/* Unified Video & Interactive Remote Screen Stage (single persistent <video> ref) */}
      <div
        ref={videoContainerRef}
        className={`sc-card relative overflow-hidden bg-slate-950 ${
          view === 'remote'
            ? isPortraitRemote
              ? 'mx-auto aspect-[9/19.5] max-h-[66vh] w-full max-w-[340px]'
              : 'aspect-video w-full'
            : 'aspect-video w-full'
        }`}
      >
        {/* Live Status Pill */}
        {(view === 'camera' ? isStreaming : hasRemoteVisual) && (
          <div className="pointer-events-none absolute left-3 top-3 z-20 flex items-center gap-1.5 rounded-full bg-black/70 px-2.5 py-1 text-[11px] font-semibold text-white sc-solid-white backdrop-blur">
            <span
              className={`h-2 w-2 rounded-full ${
                view === 'remote' && !silentLiveActive && !isWebRtcScreen
                  ? 'bg-amber-400'
                  : 'animate-pulse bg-rose-500'
              }`}
            />
            <span>
              {view === 'remote'
                ? isWebRtcScreen
                  ? 'Contrôle HD en direct'
                  : silentLiveActive
                    ? 'Télécommande silencieuse'
                    : 'Aperçu en pause'
                : mediaMode === 'screen'
                  ? 'Écran en direct'
                  : `Caméra ${cameraFacing === 'front' ? 'avant' : 'arrière'}`}
            </span>
          </div>
        )}

        {view === 'remote' && touchMuted && (
          <div className="pointer-events-none absolute right-3 top-3 z-20 rounded-full bg-rose-600/90 px-2.5 py-1 text-[10px] font-bold text-white sc-solid-white backdrop-blur">
            Tactile coupé
          </div>
        )}

        {/* Persistent WebRTC <video> element */}
        <video
          ref={videoRef}
          autoPlay
          playsInline
          muted={localAudioMuted}
          className={`h-full w-full object-contain ${
            (view === 'camera' && isStreaming) || (view === 'remote' && isWebRtcScreen)
              ? 'opacity-100'
              : 'pointer-events-none opacity-0'
          }`}
        />

        {/* Silent Android 11+ Accessibility JPEG Preview Frame */}
        {view === 'remote' && !isWebRtcScreen && remoteFrame?.base64 && (
          <img
            ref={imgRef}
            src={`data:image/jpeg;base64,${remoteFrame.base64}`}
            alt="Écran distant"
            draggable={false}
            className="pointer-events-none absolute inset-0 h-full w-full select-none object-contain"
          />
        )}

        {/* Interactive Touch / Long-Press / Swipe / Wheel Capture Surface (#1) */}
        {view === 'remote' && hasRemoteVisual && (
          <div
            ref={gestureSurfaceRef}
            onPointerDown={handlePointerDown}
            onPointerUp={handlePointerUp}
            onWheel={handleWheelScroll}
            className="absolute inset-0 z-10 cursor-crosshair touch-none select-none"
            title="Touchez pour cliquer · Maintenez pour appui long · Glissez ou molette pour scroller"
          >
            {ripples.map((r) => (
              <span
                key={r.id}
                style={{ left: `${r.xPct}%`, top: `${r.yPct}%` }}
                className={`pointer-events-none absolute -translate-x-1/2 -translate-y-1/2 rounded-full border-2 ${
                  r.kind === 'swipe'
                    ? 'h-8 w-8 animate-ping border-emerald-400 bg-emerald-400/25'
                    : r.kind === 'long'
                      ? 'h-10 w-10 animate-ping border-amber-400 bg-amber-400/25'
                      : 'h-7 w-7 animate-ping border-blue-400 bg-blue-400/30'
                }`}
              />
            ))}
          </div>
        )}

        {/* Camera Idle Placeholder */}
        {view === 'camera' && !isStreaming && (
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

        {/* Remote Screen Idle Placeholder */}
        {view === 'remote' && !hasRemoteVisual && (
          <div className="absolute inset-0 flex flex-col items-center justify-center p-5 text-center">
            <Hand className="h-8 w-8 text-blue-400" />
            <div className="mt-2 text-sm font-semibold text-white sc-solid-white">
              Télécommande tactile à distance
            </div>
            <p className="mt-1 max-w-xs text-[11px] leading-relaxed text-gray-400">
              Pilotez tout l’écran (clic, appui long, glisser, saisie) sans popup grâce au service
              d’accessibilité Android 11+, avec option de coupure du tactile physique.
            </p>
            <button
              type="button"
              onClick={() => setSilentLiveActive(true)}
              className="mt-4 inline-flex items-center gap-2 rounded-xl bg-blue-600 px-4 py-2.5 text-xs font-semibold text-white sc-solid-white shadow-sm transition hover:bg-blue-700"
            >
              <Eye className="h-4 w-4" />
              <span>Afficher & contrôler l’écran</span>
            </button>
          </div>
        )}
      </div>

      {/* SUB-VIEW A: CAMERA & TALKIE CONTROLS */}
      {view === 'camera' && (
        <>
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
        </>
      )}

      {/* SUB-VIEW B: ANDROID HARDWARE KEYS & REMOTE KEYBOARD BAR */}
      {view === 'remote' && (
        <div className="sc-card space-y-3 p-3.5">
          <div className="grid grid-cols-6 gap-1.5">
            <button
              type="button"
              disabled={!onSendRemoteControl}
              onClick={() => void handleNavKey('back')}
              className="flex flex-col items-center justify-center gap-1 rounded-xl border border-gray-200 bg-gray-50 py-2 text-[10px] font-semibold text-gray-800 transition hover:bg-gray-100 active:scale-95 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200"
            >
              <ArrowLeft className="h-4 w-4" />
              <span>Retour</span>
            </button>

            <button
              type="button"
              disabled={!onSendRemoteControl}
              onClick={() => void handleNavKey('home')}
              className="flex flex-col items-center justify-center gap-1 rounded-xl border border-gray-200 bg-gray-50 py-2 text-[10px] font-semibold text-gray-800 transition hover:bg-gray-100 active:scale-95 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200"
            >
              <Home className="h-4 w-4" />
              <span>Accueil</span>
            </button>

            <button
              type="button"
              disabled={!onSendRemoteControl}
              onClick={() => void handleNavKey('recents')}
              className="flex flex-col items-center justify-center gap-1 rounded-xl border border-gray-200 bg-gray-50 py-2 text-[10px] font-semibold text-gray-800 transition hover:bg-gray-100 active:scale-95 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200"
            >
              <Square className="h-3.5 w-3.5" />
              <span>Récents</span>
            </button>

            <button
              type="button"
              disabled={!onSendRemoteControl}
              onClick={() => void handleNavKey('notifications')}
              className="flex flex-col items-center justify-center gap-1 rounded-xl border border-gray-200 bg-gray-50 py-2 text-[10px] font-semibold text-gray-800 transition hover:bg-gray-100 active:scale-95 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200"
            >
              <Bell className="h-4 w-4" />
              <span>Notifs</span>
            </button>

            <button
              type="button"
              onClick={() => setShowTextBar((v) => !v)}
              className={`flex flex-col items-center justify-center gap-1 rounded-xl border py-2 text-[10px] font-semibold transition active:scale-95 ${
                showTextBar
                  ? 'border-blue-600 bg-blue-600 text-white sc-solid-white'
                  : 'border-gray-200 bg-gray-50 text-gray-800 hover:bg-gray-100 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200'
              }`}
            >
              <Type className="h-4 w-4" />
              <span>Clavier</span>
            </button>

            <button
              type="button"
              disabled={!onSendRemoteControl}
              onClick={() => void handleNavKey('lock')}
              className="flex flex-col items-center justify-center gap-1 rounded-xl border border-rose-200 bg-rose-50 py-2 text-[10px] font-semibold text-rose-700 transition hover:bg-rose-100 active:scale-95 dark:border-rose-500/30 dark:bg-rose-500/10 dark:text-rose-300"
            >
              <Lock className="h-4 w-4" />
              <span>Verrou</span>
            </button>
          </div>

          {showTextBar && (
            <form onSubmit={(e) => void handleSendText(e)} className="flex items-center gap-2">
              <input
                type="text"
                maxLength={320}
                value={remoteText}
                onChange={(e) => setRemoteText(e.target.value)}
                placeholder="Saisir du texte dans le champ focalisé sur l’écran…"
                className="sc-input min-w-0 flex-1"
              />
              <button
                type="submit"
                disabled={!remoteText.trim()}
                className="inline-flex shrink-0 items-center gap-1.5 rounded-xl bg-blue-600 px-3.5 py-2 text-xs font-semibold text-white sc-solid-white transition hover:bg-blue-700 disabled:opacity-40"
              >
                <Send className="h-3.5 w-3.5" />
                <span>Écrire</span>
              </button>
            </form>
          )}

          <div className="flex items-center justify-between text-[10px] text-gray-500 dark:text-gray-400">
            <span className="inline-flex items-center gap-1">
              <Circle className="h-2 w-2 fill-blue-500 text-blue-500" />
              Tap = clic · Appui long = menu · Glisser = scroll
            </span>
            <span>Fenêtres FLAG_SECURE masquées par Android OS</span>
          </div>
        </div>
      )}
    </div>
  );
};
