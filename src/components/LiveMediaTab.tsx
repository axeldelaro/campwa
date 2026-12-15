import React, { useEffect, useRef, useState } from 'react';
import {
  AlertTriangle,
  ArrowLeft,
  ArrowUp,
  Bell,
  Camera,
  CameraOff,
  ChevronDown,
  ChevronUp,
  Circle,
  Clipboard,
  CornerDownLeft,
  Delete,
  Download,
  Eye,
  EyeOff,
  Flashlight,
  Globe,
  Hand,
  Home,
  KeyRound,
  Lock,
  Maximize2,
  Mic,
  MicOff,
  Monitor,
  Moon,
  Play,
  Power,
  RefreshCw,
  Send,
  ShieldOff,
  SkipBack,
  SkipForward,
  SlidersHorizontal,
  Square,
  Sun,
  Type,
  Unlock,
  Video,
  Volume1,
  Volume2,
  VolumeX,
  Wrench,
  Zap,
  ZoomIn,
  ZoomOut,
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
type RemoteQualityPreset = 'eco' | 'balanced' | 'sharp';

const QUALITY_PRESETS: Record<
  RemoteQualityPreset,
  { label: string; maxWidth: number; quality: number }
> = {
  eco: { label: 'Éco', maxWidth: 440, quality: 48 },
  balanced: { label: 'Std', maxWidth: 580, quality: 60 },
  sharp: { label: 'Net', maxWidth: 860, quality: 78 },
};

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
  onEnsureP2p?: () => void;
}

interface TapRipple {
  id: number;
  xPct: number;
  yPct: number;
  kind: 'tap' | 'long' | 'swipe';
}

interface DragPreview {
  startXPct: number;
  startYPct: number;
  curXPct: number;
  curYPct: number;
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
  onEnsureP2p,
}) => {
  const [view, setView] = useState<LiveInnerView>(activeView);
  const [silentLiveActive, setSilentLiveActive] = useState(false);
  const [qualityPreset, setQualityPreset] = useState<RemoteQualityPreset>('balanced');
  const [remoteText, setRemoteText] = useState('');
  const [openUrlInput, setOpenUrlInput] = useState('');
  const [clipInput, setClipInput] = useState('');
  const [showTextBar, setShowTextBar] = useState(false);
  const [showUnlockPinBar, setShowUnlockPinBar] = useState(false);
  const [unlockPinInput, setUnlockPinInput] = useState('');
  const [showToolsDrawer, setShowToolsDrawer] = useState(false);
  const [videoDims, setVideoDims] = useState<{ w: number; h: number }>({ w: 0, h: 0 });
  const [ripples, setRipples] = useState<TapRipple[]>([]);
  const [dragPreview, setDragPreview] = useState<DragPreview | null>(null);
  const [lastRttMs, setLastRttMs] = useState<number | null>(null);
  const [optimisticTouchMuted, setOptimisticTouchMuted] = useState<boolean | null>(null);
  const [optimisticCurtainDim, setOptimisticCurtainDim] = useState<boolean | null>(null);

  const imgRef = useRef<HTMLImageElement | null>(null);
  const gestureSurfaceRef = useRef<HTMLDivElement | null>(null);
  const lastFrameReqAtRef = useRef<number>(0);
  const lastWheelAtRef = useRef<number>(0);
  const nextFrameTimerRef = useRef<number | null>(null);
  const qualityPresetRef = useRef<RemoteQualityPreset>(qualityPreset);
  qualityPresetRef.current = qualityPreset;
  const lastFrameHashRef = useRef<string>('');
  const forceFreshNextRef = useRef<boolean>(false);
  const userStoppedHdRef = useRef<boolean>(false);
  if ((remoteFrame?.blobUrl || remoteFrame?.base64) && remoteFrame?.frameHash) {
    lastFrameHashRef.current = remoteFrame.frameHash;
  }

  const pointerDownRef = useRef<{
    pointerId: number;
    normX: number;
    normY: number;
    startXPct: number;
    startYPct: number;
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

  useEffect(() => {
    if (telemetry?.remoteCurtainDimmed !== undefined) {
      setOptimisticCurtainDim(null);
    }
  }, [telemetry?.remoteCurtainDimmed]);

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
      : Boolean(telemetry?.remoteTouchMuted ?? remoteFrame?.touchMuted);
  const curtainDimmed =
    optimisticCurtainDim !== null
      ? optimisticCurtainDim
      : Boolean(telemetry?.remoteCurtainDimmed ?? remoteFrame?.curtainDimmed);
  const screenInteractive =
    remoteFrame?.screenInteractive !== undefined
      ? remoteFrame.screenInteractive
      : telemetry?.screenInteractive;
  const keyguardLocked =
    remoteFrame?.keyguardLocked !== undefined
      ? remoteFrame.keyguardLocked
      : telemetry?.keyguardLocked;
  const isScreenOff = screenInteractive === false;
  const isKeyguardLocked = Boolean(keyguardLocked);

  // Auto-open LAN-direct P2P DataChannel (or 30 FPS HD when screen share consent is active!)
  // Includes clean 8s self-healing retry if P2P hasn't opened yet (never interrupts in-flight handshakes).
  useEffect(() => {
    if (view !== 'remote' || !canControlScreen) return;
    if (canViewScreen && !isWebRtcScreen && !isStreaming && !userStoppedHdRef.current) {
      setSilentLiveActive(false);
      void onWakeMedia('screen');
      return;
    }
    if (!p2pOpen && !isWebRtcScreen) {
      onEnsureP2p?.();
      const retry = window.setInterval(() => {
        if (!document.hidden) {
          onEnsureP2p?.();
        }
      }, 8_000);
      return () => window.clearInterval(retry);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [view, canControlScreen, canViewScreen, p2pOpen, isWebRtcScreen]);

  const fireGetFrameNow = (forceFull = false) => {
    if (!onSendRemoteControl) return;
    const preset = QUALITY_PRESETS[qualityPresetRef.current];
    const wantFresh = forceFull || forceFreshNextRef.current;
    forceFreshNextRef.current = false;
    lastFrameReqAtRef.current = Date.now();
    void onSendRemoteControl({
      action: 'get_frame',
      maxWidth: preset.maxWidth,
      quality: preset.quality,
      lastFrameHash: forceFull ? undefined : lastFrameHashRef.current || undefined,
      forceFresh: wantFresh || undefined,
    });
  };

  const requestFreshFrameRespectingCooldown = (minDelayMs = 0) => {
    if (isWebRtcScreen || !onSendRemoteControl) return;
    if (nextFrameTimerRef.current !== null) {
      window.clearTimeout(nextFrameTimerRef.current);
      nextFrameTimerRef.current = null;
    }
    const elapsed = Date.now() - lastFrameReqAtRef.current;
    const targetIntervalMs = p2pOpen ? 1_030 : 1_100;
    const waitMs = Math.max(minDelayMs, targetIntervalMs - elapsed);
    nextFrameTimerRef.current = window.setTimeout(() => {
      nextFrameTimerRef.current = null;
      if (document.hidden) return;
      fireGetFrameNow();
    }, waitMs);
  };

  // Sequential Android 11+ Accessibility frame loop (exact 1045ms pacing over LAN P2P binary!)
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
      if (Date.now() - lastFrameReqAtRef.current >= 3_200) {
        fireGetFrameNow();
      }
    }, 1_800);
    return () => {
      window.clearInterval(watchdog);
      if (nextFrameTimerRef.current !== null) {
        window.clearTimeout(nextFrameTimerRef.current);
        nextFrameTimerRef.current = null;
      }
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [view, silentLiveActive, isWebRtcScreen, onSendRemoteControl, p2pOpen]);

  // Whenever a frame arrives, compute round-trip latency and pace next frame cleanly (no double-wait!)
  useEffect(() => {
    if (!remoteFrame?.ts) return;
    if (lastFrameReqAtRef.current > 0) {
      const rtt = Date.now() - lastFrameReqAtRef.current;
      if (rtt > 0 && rtt < 10_000) setLastRttMs(rtt);
    }
    if (view !== 'remote' || !silentLiveActive || isWebRtcScreen) return;
    requestFreshFrameRespectingCooldown(25);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [remoteFrame?.ts, view, silentLiveActive, isWebRtcScreen, p2pOpen]);

  const scheduleQuickFrameRefresh = () => {
    forceFreshNextRef.current = true;
    requestFreshFrameRespectingCooldown(90);
  };

  const computeNormalizedCoords = (
    clientX: number,
    clientY: number
  ): { x: number; y: number; xPct: number; yPct: number } | null => {
    const surface = gestureSurfaceRef.current;
    if (!surface) return null;
    const rect = surface.getBoundingClientRect();
    if (rect.width <= 0 || rect.height <= 0) return null;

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
    const xPct = Math.max(0, Math.min(100, ((clientX - rect.left) / Math.max(1, rect.width)) * 100));
    const yPct = Math.max(0, Math.min(100, ((clientY - rect.top) / Math.max(1, rect.height)) * 100));
    return { x, y, xPct, yPct };
  };

  const pushRipple = (xPct: number, yPct: number, kind: TapRipple['kind']) => {
    const id = Date.now() + Math.random();
    setRipples((prev) => [
      ...prev.slice(-3),
      { id, xPct: Math.max(2, Math.min(98, xPct)), yPct: Math.max(2, Math.min(98, yPct)), kind },
    ]);
    window.setTimeout(() => {
      setRipples((prev) => prev.filter((r) => r.id !== id));
    }, 520);
  };

  const handlePointerDown = (e: React.PointerEvent<HTMLDivElement>) => {
    if (view !== 'remote' || !canControlScreen || !onSendRemoteControl) return;
    const norm = computeNormalizedCoords(e.clientX, e.clientY);
    if (!norm) return;
    e.currentTarget.setPointerCapture(e.pointerId);
    e.currentTarget.focus({ preventScroll: true });
    pointerDownRef.current = {
      pointerId: e.pointerId,
      normX: norm.x,
      normY: norm.y,
      startXPct: norm.xPct,
      startYPct: norm.yPct,
      clientX: e.clientX,
      clientY: e.clientY,
      downAt: Date.now(),
    };
  };

  const handlePointerMove = (e: React.PointerEvent<HTMLDivElement>) => {
    const start = pointerDownRef.current;
    if (!start || start.pointerId !== e.pointerId) return;
    const distPx = Math.hypot(e.clientX - start.clientX, e.clientY - start.clientY);
    if (distPx > 14) {
      const cur = computeNormalizedCoords(e.clientX, e.clientY);
      if (cur) {
        setDragPreview({
          startXPct: start.startXPct,
          startYPct: start.startYPct,
          curXPct: cur.xPct,
          curYPct: cur.yPct,
        });
      }
    }
  };

  const handlePointerUp = (e: React.PointerEvent<HTMLDivElement>) => {
    const start = pointerDownRef.current;
    pointerDownRef.current = null;
    setDragPreview(null);
    if (!start || start.pointerId !== e.pointerId || !onSendRemoteControl) return;

    const end = computeNormalizedCoords(e.clientX, e.clientY) ?? {
      x: start.normX,
      y: start.normY,
      xPct: start.startXPct,
      yPct: start.startYPct,
    };
    const dxPx = e.clientX - start.clientX;
    const dyPx = e.clientY - start.clientY;
    const distPx = Math.hypot(dxPx, dyPx);
    const dtMs = Math.max(40, Date.now() - start.downAt);

    if (distPx > 18) {
      pushRipple(end.xPct, end.yPct, 'swipe');
      void onSendRemoteControl({
        action: 'swipe',
        x: Number(start.normX.toFixed(4)),
        y: Number(start.normY.toFixed(4)),
        x2: Number(end.x.toFixed(4)),
        y2: Number(end.y.toFixed(4)),
        durationMs: Math.min(550, Math.max(170, dtMs)),
      });
    } else if (dtMs >= 460) {
      pushRipple(end.xPct, end.yPct, 'long');
      void onSendRemoteControl({
        action: 'long_press',
        x: Number(start.normX.toFixed(4)),
        y: Number(start.normY.toFixed(4)),
        durationMs: 620,
      });
    } else {
      pushRipple(end.xPct, end.yPct, 'tap');
      void onSendRemoteControl({
        action: 'tap',
        x: Number(start.normX.toFixed(4)),
        y: Number(start.normY.toFixed(4)),
      });
    }
    scheduleQuickFrameRefresh();
  };

  const handleWheelScroll = (e: React.WheelEvent<HTMLDivElement>) => {
    if (view !== 'remote' || !canControlScreen || !onSendRemoteControl) return;
    const now = Date.now();
    if (now - lastWheelAtRef.current < 400) return;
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

  const handleRemoteSurfaceKeyDown = (e: React.KeyboardEvent<HTMLDivElement>) => {
    if (view !== 'remote' || !canControlScreen || !onSendRemoteControl) return;
    if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'v') {
      // Handled cleanly by onPaste or clipboard API
      if (navigator.clipboard?.readText) {
        e.preventDefault();
        void navigator.clipboard
          .readText()
          .then((clip) => {
            const clean = clip.trim();
            if (clean) {
              void onSendRemoteControl({ action: 'input_text', text: clean.slice(0, 400) });
              scheduleQuickFrameRefresh();
            }
          })
          .catch(() => {});
      }
      return;
    }
    if (e.key === 'Enter') {
      e.preventDefault();
      void onSendRemoteControl({ action: 'key_enter' });
      scheduleQuickFrameRefresh();
    } else if (e.key === 'Backspace') {
      e.preventDefault();
      void onSendRemoteControl({ action: 'key_backspace' });
      scheduleQuickFrameRefresh();
    } else if (e.key === 'Escape') {
      e.preventDefault();
      void onSendRemoteControl({ action: 'back' });
      scheduleQuickFrameRefresh();
    } else if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
      e.preventDefault();
      const down = e.key === 'ArrowDown';
      void onSendRemoteControl({
        action: 'swipe',
        x: 0.5,
        y: down ? 0.72 : 0.3,
        x2: 0.5,
        y2: down ? 0.3 : 0.72,
        durationMs: 220,
      });
      scheduleQuickFrameRefresh();
    } else if (e.key === 'ArrowLeft' || e.key === 'ArrowRight') {
      e.preventDefault();
      const right = e.key === 'ArrowRight';
      void onSendRemoteControl({
        action: 'swipe',
        x: right ? 0.8 : 0.2,
        y: 0.5,
        x2: right ? 0.2 : 0.8,
        y2: 0.5,
        durationMs: 220,
      });
      scheduleQuickFrameRefresh();
    } else if (e.key.length === 1 && !e.ctrlKey && !e.metaKey && !e.altKey) {
      e.preventDefault();
      void onSendRemoteControl({ action: 'input_append', text: e.key });
      scheduleQuickFrameRefresh();
    }
  };

  const handleRemoteContextMenu = (e: React.MouseEvent<HTMLDivElement>) => {
    if (view !== 'remote' || !canControlScreen || !onSendRemoteControl) return;
    e.preventDefault();
    const pos = computeNormalizedCoords(e.clientX, e.clientY);
    if (pos) pushRipple(pos.xPct, pos.yPct, 'long');
    void onSendRemoteControl({ action: 'back' });
    scheduleQuickFrameRefresh();
  };

  const handleRemotePaste = (e: React.ClipboardEvent<HTMLDivElement>) => {
    if (view !== 'remote' || !canControlScreen || !onSendRemoteControl) return;
    const text = e.clipboardData?.getData('text/plain')?.trim();
    if (!text) return;
    e.preventDefault();
    void onSendRemoteControl({ action: 'input_text', text: text.slice(0, 400) });
    scheduleQuickFrameRefresh();
  };

  const handleSubmitUnlockPin = async (e: React.FormEvent) => {
    e.preventDefault();
    const digits = unlockPinInput.replace(/\D/g, '').slice(0, 12);
    if (digits.length < 4 || !onSendRemoteControl) return;
    setUnlockPinInput('');
    setShowUnlockPinBar(false);
    setSilentLiveActive(true);
    await onSendRemoteControl({ action: 'unlock_pin', text: digits });
    requestFreshFrameRespectingCooldown(1_600);
  };

  const handleTogglePhysicalTouchMute = async () => {
    if (!onSendRemoteControl) return;
    const nextMuted = !touchMuted;
    setOptimisticTouchMuted(nextMuted);
    await onSendRemoteControl({ action: 'set_touch_mute', muted: nextMuted });
  };

  const handleToggleCurtainDim = async () => {
    if (!onSendRemoteControl) return;
    const nextDim = !curtainDimmed;
    setOptimisticCurtainDim(nextDim);
    await onSendRemoteControl({ action: 'set_curtain_dim', muted: nextDim });
  };

  const runRemoteAction = async (
    action: CmdRemoteControlMsg['action'],
    extra?: Partial<Omit<CmdRemoteControlMsg, 'type' | 'requestId' | 'ts' | 'action'>>
  ) => {
    if (!onSendRemoteControl) return;
    await onSendRemoteControl({ action, ...extra });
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

  const handleSaveRemotePng = () => {
    if (isWebRtcScreen) {
      onCaptureSnapshot();
      return;
    }
    if (!remoteFrame?.blobUrl && !remoteFrame?.base64) return;
    const mime = remoteFrame.mimeType || 'image/jpeg';
    const ext = mime.includes('webp') ? 'webp' : 'jpg';
    const link = document.createElement('a');
    link.href = remoteFrame.blobUrl || `data:${mime};base64,${remoteFrame.base64}`;
    link.download = `ecran_distant_${Date.now()}.${ext}`;
    document.body.appendChild(link);
    link.click();
    document.body.removeChild(link);
  };

  const isPortraitRemote =
    view === 'remote' &&
    (isWebRtcScreen && videoDims.w > 0 && videoDims.h > 0
      ? videoDims.h >= videoDims.w
      : !remoteFrame?.width || !remoteFrame?.height || remoteFrame.height >= remoteFrame.width);

  const hasRemoteVisual = isWebRtcScreen || Boolean(remoteFrame?.blobUrl || remoteFrame?.base64);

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
          {(touchMuted || curtainDimmed) && (
            <span className="h-2 w-2 rounded-full bg-rose-500" title="Mode assistance actif" />
          )}
        </button>
      </div>

      {streamNotice && (
        <div className="flex items-center gap-2 rounded-xl border border-amber-200 bg-amber-50 px-3.5 py-2.5 text-xs text-amber-800 dark:border-amber-500/30 dark:bg-amber-500/10 dark:text-amber-200">
          <AlertTriangle className="h-4 w-4 shrink-0" />
          <span>{streamNotice}</span>
        </div>
      )}

      {/* Remote Control Pro Top Strip (Touch Freeze, Curtain Mode, Quality, Wake) */}
      {view === 'remote' && (
        <div className="sc-card space-y-2.5 p-3.5">
          {/* Row 1: Primary Protection & Live Mode */}
          <div className="flex flex-wrap items-center justify-between gap-2">
            <div className="flex flex-wrap items-center gap-1.5">
              <button
                type="button"
                disabled={!canControlScreen || !onSendRemoteControl}
                onClick={() => void handleTogglePhysicalTouchMute()}
                className={`inline-flex items-center gap-1.5 rounded-xl border px-2.5 py-2 text-xs font-semibold transition disabled:opacity-40 ${
                  touchMuted
                    ? 'border-rose-600 bg-rose-600 text-white sc-solid-white shadow-xs'
                    : 'border-gray-200 bg-gray-50 text-gray-800 hover:bg-gray-100 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-100'
                }`}
              >
                <ShieldOff className="h-3.5 w-3.5 shrink-0" />
                <span>{touchMuted ? 'Tactile COUPÉ' : 'Couper tactile'}</span>
              </button>

              <button
                type="button"
                disabled={!canControlScreen || !onSendRemoteControl}
                onClick={() => void handleToggleCurtainDim()}
                className={`inline-flex items-center gap-1.5 rounded-xl border px-2.5 py-2 text-xs font-semibold transition disabled:opacity-40 ${
                  curtainDimmed
                    ? 'border-slate-900 bg-slate-900 text-white sc-solid-white dark:border-indigo-500 dark:bg-indigo-600'
                    : 'border-gray-200 bg-gray-50 text-gray-800 hover:bg-gray-100 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-100'
                }`}
                title="Baisse la luminosité physique de l’écran au minimum (flux console à 100 %)"
              >
                <EyeOff className="h-3.5 w-3.5 shrink-0" />
                <span>{curtainDimmed ? 'Rideau ON' : 'Mode Rideau'}</span>
              </button>
            </div>

            <div className="flex items-center gap-1.5">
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
                  <span>{silentLiveActive ? 'Aperçu ON' : 'Démarrer'}</span>
                </button>
              ) : (
                <button
                  type="button"
                  onClick={() => {
                    userStoppedHdRef.current = true;
                    void onStopStream();
                    setSilentLiveActive(true);
                  }}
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
                title="Réveiller l’écran du téléphone"
              >
                <Sun className="h-3.5 w-3.5 text-amber-500" />
                <span className="hidden sm:inline">Réveiller</span>
              </button>

              {canViewScreen && !isWebRtcScreen && (
                <button
                  type="button"
                  onClick={() => {
                    userStoppedHdRef.current = false;
                    setSilentLiveActive(false);
                    void onWakeMedia('screen');
                  }}
                  className="inline-flex items-center gap-1 rounded-xl border border-blue-200 bg-blue-50 px-2.5 py-2 text-xs font-semibold text-blue-700 hover:bg-blue-100 dark:border-blue-500/30 dark:bg-blue-500/15 dark:text-blue-300"
                  title="Basculer en Flux Vidéo WebRTC H.264 30 FPS + Tactile temps réel"
                >
                  <Monitor className="h-3.5 w-3.5" />
                  <span>30 FPS HD</span>
                </button>
              )}
            </div>
          </div>

          {/* Row 2: Live Screen/Lock Status + Adaptive Quality + Latency + Unlock PIN + Tools */}
          <div className="flex flex-wrap items-center justify-between gap-2 border-t border-gray-100 pt-2.5 dark:border-white/[0.06]">
            <div className="flex flex-wrap items-center gap-1.5">
              {/* Live Screen / Keyguard State Pill */}
              {screenInteractive !== undefined && (
                <span
                  className={`inline-flex items-center gap-1 rounded-lg px-2 py-1 text-[10px] font-semibold ${
                    isScreenOff
                      ? 'bg-slate-200/80 text-slate-700 dark:bg-white/10 dark:text-slate-300'
                      : isKeyguardLocked
                        ? 'bg-amber-100 text-amber-800 dark:bg-amber-500/20 dark:text-amber-300'
                        : 'bg-emerald-100 text-emerald-800 dark:bg-emerald-500/20 dark:text-emerald-300'
                  }`}
                >
                  {isScreenOff ? (
                    <>
                      <Moon className="h-2.5 w-2.5" />
                      <span>Écran éteint</span>
                    </>
                  ) : isKeyguardLocked ? (
                    <>
                      <Lock className="h-2.5 w-2.5" />
                      <span>Verrouillé</span>
                    </>
                  ) : (
                    <>
                      <Unlock className="h-2.5 w-2.5" />
                      <span>Actif</span>
                    </>
                  )}
                </span>
              )}

              {!isWebRtcScreen && (
                <div className="sc-segment grid-cols-3">
                  {(['eco', 'balanced', 'sharp'] as const).map((q) => (
                    <button
                      key={q}
                      type="button"
                      onClick={() => {
                        setQualityPreset(q);
                        qualityPresetRef.current = q;
                        lastFrameHashRef.current = '';
                        requestFreshFrameRespectingCooldown(120);
                      }}
                      className={`rounded-md px-2 py-1 text-[10px] font-semibold transition ${
                        qualityPreset === q
                          ? 'bg-white text-gray-900 shadow-xs dark:bg-[#232a38] dark:text-white'
                          : 'text-gray-500 dark:text-gray-400'
                      }`}
                    >
                      {QUALITY_PRESETS[q].label}
                    </button>
                  ))}
                </div>
              )}

              <span className="sc-tabular inline-flex items-center gap-1 rounded-lg bg-gray-100 px-2 py-1 text-[10px] font-semibold text-gray-600 dark:bg-white/[0.06] dark:text-gray-300">
                {p2pOpen && <Zap className="h-2.5 w-2.5 text-blue-500" />}
                {isWebRtcScreen ? '30 FPS H.264' : p2pOpen ? 'P2P' : 'Relais'}
                {!isWebRtcScreen && lastRttMs !== null ? ` · ${lastRttMs} ms` : ''}
              </span>
            </div>

            <div className="flex items-center gap-1.5">
              {(isKeyguardLocked || isScreenOff) && (
                <button
                  type="button"
                  onClick={() => setShowUnlockPinBar((v) => !v)}
                  className={`inline-flex items-center gap-1 rounded-lg border px-2 py-1 text-[11px] font-semibold transition ${
                    showUnlockPinBar
                      ? 'border-amber-500 bg-amber-500 text-white sc-solid-white'
                      : 'border-amber-200 bg-amber-50 text-amber-800 hover:bg-amber-100 dark:border-amber-500/30 dark:bg-amber-500/10 dark:text-amber-300'
                  }`}
                  title="Saisie assistée du code PIN de déverrouillage de l’écran"
                >
                  <KeyRound className="h-3 w-3" />
                  <span>Code PIN</span>
                </button>
              )}

              {hasRemoteVisual && (
                <button
                  type="button"
                  onClick={handleSaveRemotePng}
                  className="inline-flex items-center gap-1 rounded-lg border border-gray-200 bg-white px-2 py-1 text-[11px] font-semibold text-gray-700 hover:bg-gray-50 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200"
                  title="Enregistrer une capture de l’écran distant"
                >
                  <Camera className="h-3 w-3" />
                  <span>Capture</span>
                </button>
              )}

              <button
                type="button"
                onClick={() => setShowToolsDrawer((v) => !v)}
                className={`inline-flex items-center gap-1 rounded-lg border px-2.5 py-1 text-[11px] font-semibold transition ${
                  showToolsDrawer
                    ? 'border-blue-600 bg-blue-600 text-white sc-solid-white'
                    : 'border-gray-200 bg-white text-gray-700 hover:bg-gray-50 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200'
                }`}
              >
                <Wrench className="h-3 w-3" />
                <span>Outils+</span>
                {showToolsDrawer ? (
                  <ChevronUp className="h-3 w-3" />
                ) : (
                  <ChevronDown className="h-3 w-3" />
                )}
              </button>
            </div>
          </div>

          {/* Assisted Lockscreen PIN Bar (never stored locally) */}
          {showUnlockPinBar && (
            <form
              onSubmit={(e) => void handleSubmitUnlockPin(e)}
              className="flex items-center gap-1.5 border-t border-gray-100 pt-2.5 dark:border-white/[0.06]"
            >
              <input
                type="password"
                inputMode="numeric"
                autoComplete="off"
                maxLength={12}
                value={unlockPinInput}
                onChange={(e) => setUnlockPinInput(e.target.value.replace(/\D/g, ''))}
                placeholder="Code PIN connu de l’écran verrouillé…"
                className="sc-input min-w-0 flex-1 font-mono"
              />
              <button
                type="submit"
                disabled={unlockPinInput.length < 4}
                className="inline-flex shrink-0 items-center gap-1 rounded-xl bg-amber-500 px-3 py-2 text-xs font-semibold text-white sc-solid-white transition hover:bg-amber-600 disabled:opacity-40"
              >
                <Unlock className="h-3.5 w-3.5" />
                <span>Déverrouiller</span>
              </button>
            </form>
          )}

          {remoteFrame?.error && !isWebRtcScreen && !isScreenOff && (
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
                  ? 'Contrôle HD'
                  : silentLiveActive
                    ? 'Télécommande active'
                    : 'En pause'
                : mediaMode === 'screen'
                  ? 'Écran en direct'
                  : `Caméra ${cameraFacing === 'front' ? 'avant' : 'arrière'}`}
            </span>
          </div>
        )}

        {view === 'remote' && (touchMuted || curtainDimmed) && (
          <div className="pointer-events-none absolute right-3 top-3 z-20 flex items-center gap-1">
            {touchMuted && (
              <span className="rounded-full bg-rose-600/90 px-2 py-0.5 text-[10px] font-bold text-white sc-solid-white backdrop-blur">
                Tactile coupé
              </span>
            )}
            {curtainDimmed && (
              <span className="rounded-full bg-slate-900/90 px-2 py-0.5 text-[10px] font-bold text-white sc-solid-white backdrop-blur">
                Rideau
              </span>
            )}
          </div>
        )}

        {/* Persistent WebRTC <video> element */}
        <video
          ref={videoRef}
          autoPlay
          playsInline
          muted={localAudioMuted}
          onLoadedMetadata={(e) => {
            const v = e.currentTarget;
            if (v.videoWidth > 0 && v.videoHeight > 0) {
              setVideoDims({ w: v.videoWidth, h: v.videoHeight });
            }
          }}
          onResize={(e) => {
            const v = e.currentTarget;
            if (v.videoWidth > 0 && v.videoHeight > 0) {
              setVideoDims({ w: v.videoWidth, h: v.videoHeight });
            }
          }}
          className={`h-full w-full object-contain ${
            (view === 'camera' && isStreaming) || (view === 'remote' && isWebRtcScreen)
              ? 'opacity-100'
              : 'pointer-events-none opacity-0'
          }`}
        />

        {/* Silent Android 11+ Accessibility Zero-Copy Binary WebP / Base64 Preview Frame */}
        {view === 'remote' && !isWebRtcScreen && (remoteFrame?.blobUrl || remoteFrame?.base64) && (
          <img
            ref={imgRef}
            src={
              remoteFrame.blobUrl ||
              `data:${remoteFrame.mimeType || 'image/jpeg'};base64,${remoteFrame.base64}`
            }
            alt="Écran distant"
            draggable={false}
            className="pointer-events-none absolute inset-0 h-full w-full select-none object-contain"
          />
        )}

        {/* Interactive Touch / Long-Press / Swipe + Live Drag Arrow + Wheel + Right-Click Back + Ctrl+V + PC Keyboard */}
        {view === 'remote' && hasRemoteVisual && !isScreenOff && (
          <div
            ref={gestureSurfaceRef}
            tabIndex={0}
            onPointerDown={handlePointerDown}
            onPointerMove={handlePointerMove}
            onPointerUp={handlePointerUp}
            onContextMenu={handleRemoteContextMenu}
            onWheel={handleWheelScroll}
            onKeyDown={handleRemoteSurfaceKeyDown}
            onPaste={handleRemotePaste}
            className="absolute inset-0 z-10 cursor-crosshair touch-none select-none focus:outline-none"
            title="Clic, appui long, clic droit (Retour), glisser, molette, Ctrl+V, flèches ou clavier direct"
          >
            {dragPreview && (
              <svg className="pointer-events-none absolute inset-0 h-full w-full">
                <line
                  x1={`${dragPreview.startXPct}%`}
                  y1={`${dragPreview.startYPct}%`}
                  x2={`${dragPreview.curXPct}%`}
                  y2={`${dragPreview.curYPct}%`}
                  stroke="#38bdf8"
                  strokeWidth="3"
                  strokeDasharray="6 4"
                  strokeLinecap="round"
                />
                <circle
                  cx={`${dragPreview.curXPct}%`}
                  cy={`${dragPreview.curYPct}%`}
                  r="7"
                  fill="rgba(56, 189, 248, 0.35)"
                  stroke="#38bdf8"
                  strokeWidth="2"
                />
              </svg>
            )}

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

        {/* Screen-OFF Smart Wake Overlay */}
        {view === 'remote' && isScreenOff && !isWebRtcScreen && (
          <div className="absolute inset-0 z-20 flex flex-col items-center justify-center bg-slate-950/90 p-5 text-center backdrop-blur-xs">
            <div className="flex h-12 w-12 items-center justify-center rounded-2xl bg-white/10 text-amber-400">
              <Moon className="h-6 w-6" />
            </div>
            <div className="mt-3 text-sm font-semibold text-white sc-solid-white">
              Écran du téléphone éteint
            </div>
            <p className="mt-1 max-w-[260px] text-[11px] leading-relaxed text-gray-300">
              Réveillez l’écran pour prendre la main au tactile (et re-verrouillez-le en 1 clic à la
              fin).
            </p>
            <div className="mt-4 flex w-full max-w-[240px] flex-col gap-2">
              <button
                type="button"
                disabled={!canControlScreen || !onSendRemoteControl}
                onClick={() => {
                  void onSendRemoteControl?.({ action: 'wake_and_curtain' });
                  setOptimisticCurtainDim(true);
                  setSilentLiveActive(true);
                  requestFreshFrameRespectingCooldown(500);
                }}
                className="inline-flex w-full items-center justify-center gap-2 rounded-xl bg-blue-600 px-4 py-2.5 text-xs font-semibold text-white sc-solid-white shadow-sm transition hover:bg-blue-700 disabled:opacity-40"
              >
                <EyeOff className="h-4 w-4" />
                <span>Réveiller en Mode Rideau</span>
              </button>
              <button
                type="button"
                disabled={!canControlScreen || !onSendRemoteControl}
                onClick={() => {
                  void onSendRemoteControl?.({ action: 'wake_screen' });
                  setSilentLiveActive(true);
                  requestFreshFrameRespectingCooldown(500);
                }}
                className="inline-flex w-full items-center justify-center gap-2 rounded-xl border border-white/20 bg-white/10 px-4 py-2 text-xs font-semibold text-white sc-solid-white transition hover:bg-white/15 disabled:opacity-40"
              >
                <Sun className="h-4 w-4 text-amber-400" />
                <span>Réveiller normalement</span>
              </button>
            </div>
          </div>
        )}

        {/* Remote Screen Idle Placeholder */}
        {view === 'remote' && !hasRemoteVisual && !isScreenOff && (
          <div className="absolute inset-0 flex flex-col items-center justify-center p-5 text-center">
            <Hand className="h-8 w-8 text-blue-400" />
            <div className="mt-2 text-sm font-semibold text-white sc-solid-white">
              Télécommande tactile AnyDesk Pro
            </div>
            <p className="mt-1 max-w-xs text-[11px] leading-relaxed text-gray-400">
              Clic, appui long, glisser, molette PC, zoom 2 doigts, Mode Rideau et coupure tactile
              sécurisée (rétablissement automatique en cas de déconnexion).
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

      {/* SUB-VIEW B: ANDROID HARDWARE KEYS, KEYBOARD & COLLAPSIBLE ANYDESK PRO TOOLS */}
      {view === 'remote' && (
        <div className="sc-card space-y-3 p-3.5">
          {/* Primary 6-Key Android Bar */}
          <div className="grid grid-cols-6 gap-1.5">
            <button
              type="button"
              disabled={!onSendRemoteControl}
              onClick={() => void runRemoteAction('back')}
              className="flex flex-col items-center justify-center gap-1 rounded-xl border border-gray-200 bg-gray-50 py-2 text-[10px] font-semibold text-gray-800 transition hover:bg-gray-100 active:scale-95 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200"
            >
              <ArrowLeft className="h-4 w-4" />
              <span>Retour</span>
            </button>

            <button
              type="button"
              disabled={!onSendRemoteControl}
              onClick={() => void runRemoteAction('home')}
              className="flex flex-col items-center justify-center gap-1 rounded-xl border border-gray-200 bg-gray-50 py-2 text-[10px] font-semibold text-gray-800 transition hover:bg-gray-100 active:scale-95 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200"
            >
              <Home className="h-4 w-4" />
              <span>Accueil</span>
            </button>

            <button
              type="button"
              disabled={!onSendRemoteControl}
              onClick={() => void runRemoteAction('recents')}
              className="flex flex-col items-center justify-center gap-1 rounded-xl border border-gray-200 bg-gray-50 py-2 text-[10px] font-semibold text-gray-800 transition hover:bg-gray-100 active:scale-95 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200"
            >
              <Square className="h-3.5 w-3.5" />
              <span>Récents</span>
            </button>

            <button
              type="button"
              disabled={!onSendRemoteControl}
              onClick={() => void runRemoteAction('notifications')}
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
              onClick={() => void runRemoteAction('lock')}
              className="flex flex-col items-center justify-center gap-1 rounded-xl border border-rose-200 bg-rose-50 py-2 text-[10px] font-semibold text-rose-700 transition hover:bg-rose-100 active:scale-95 dark:border-rose-500/30 dark:bg-rose-500/10 dark:text-rose-300"
            >
              <Lock className="h-4 w-4" />
              <span>Verrou</span>
            </button>
          </div>

          {/* Remote Keyboard + Edit Keys */}
          {showTextBar && (
            <div className="space-y-2 border-t border-gray-100 pt-2.5 dark:border-white/[0.06]">
              <form onSubmit={(e) => void handleSendText(e)} className="flex items-center gap-1.5">
                <input
                  type="text"
                  maxLength={320}
                  value={remoteText}
                  onChange={(e) => setRemoteText(e.target.value)}
                  placeholder="Texte à saisir dans le champ actif…"
                  className="sc-input min-w-0 flex-1"
                />
                <button
                  type="submit"
                  disabled={!remoteText.trim()}
                  className="inline-flex shrink-0 items-center gap-1 rounded-xl bg-blue-600 px-3 py-2 text-xs font-semibold text-white sc-solid-white transition hover:bg-blue-700 disabled:opacity-40"
                >
                  <Send className="h-3.5 w-3.5" />
                  <span>Écrire</span>
                </button>
              </form>
              <div className="flex flex-wrap items-center gap-1.5">
                <button
                  type="button"
                  onClick={() => void runRemoteAction('key_enter')}
                  className="inline-flex items-center gap-1 rounded-lg border border-gray-200 bg-gray-50 px-2.5 py-1 text-[11px] font-semibold text-gray-700 hover:bg-gray-100 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200"
                >
                  <CornerDownLeft className="h-3 w-3" />
                  <span>Entrée</span>
                </button>
                <button
                  type="button"
                  onClick={() => void runRemoteAction('key_backspace')}
                  className="inline-flex items-center gap-1 rounded-lg border border-gray-200 bg-gray-50 px-2.5 py-1 text-[11px] font-semibold text-gray-700 hover:bg-gray-100 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200"
                >
                  <Delete className="h-3 w-3" />
                  <span>Effacer ⌫</span>
                </button>
                <button
                  type="button"
                  onClick={() => void runRemoteAction('key_clear')}
                  className="inline-flex items-center gap-1 rounded-lg border border-gray-200 bg-gray-50 px-2.5 py-1 text-[11px] font-semibold text-gray-700 hover:bg-gray-100 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200"
                >
                  <span>Vider le champ</span>
                </button>
              </div>
            </div>
          )}

          {/* Collapsible AnyDesk Pro Tools Drawer (Pinch Zoom, Swipe Unlock, Media/Vol, Clipboard, Open URL) */}
          {showToolsDrawer && (
            <div className="space-y-3 border-t border-gray-100 pt-3 dark:border-white/[0.06]">
              {/* Gestures & Quick System Actions */}
              <div className="grid grid-cols-2 gap-1.5 sm:grid-cols-4">
                <button
                  type="button"
                  onClick={() => void runRemoteAction('swipe_unlock')}
                  className="inline-flex items-center justify-center gap-1.5 rounded-xl border border-gray-200 bg-gray-50 py-2 text-[11px] font-semibold text-gray-800 hover:bg-gray-100 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200"
                >
                  <ArrowUp className="h-3.5 w-3.5 text-blue-600 dark:text-blue-400" />
                  <span>Glisser déverr.</span>
                </button>
                <button
                  type="button"
                  onClick={() => void runRemoteAction('quick_settings')}
                  className="inline-flex items-center justify-center gap-1.5 rounded-xl border border-gray-200 bg-gray-50 py-2 text-[11px] font-semibold text-gray-800 hover:bg-gray-100 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200"
                >
                  <SlidersHorizontal className="h-3.5 w-3.5 text-slate-500" />
                  <span>Param. rapides</span>
                </button>
                <button
                  type="button"
                  onClick={() => void runRemoteAction('pinch_out')}
                  className="inline-flex items-center justify-center gap-1.5 rounded-xl border border-gray-200 bg-gray-50 py-2 text-[11px] font-semibold text-gray-800 hover:bg-gray-100 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200"
                >
                  <ZoomIn className="h-3.5 w-3.5 text-emerald-600 dark:text-emerald-400" />
                  <span>Zoom +</span>
                </button>
                <button
                  type="button"
                  onClick={() => void runRemoteAction('pinch_in')}
                  className="inline-flex items-center justify-center gap-1.5 rounded-xl border border-gray-200 bg-gray-50 py-2 text-[11px] font-semibold text-gray-800 hover:bg-gray-100 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200"
                >
                  <ZoomOut className="h-3.5 w-3.5 text-amber-600 dark:text-amber-400" />
                  <span>Zoom −</span>
                </button>
              </div>

              {/* Media & Volume Quick Bar */}
              <div className="grid grid-cols-6 gap-1.5">
                <button
                  type="button"
                  onClick={() => void runRemoteAction('media_prev')}
                  className="flex items-center justify-center rounded-xl border border-gray-200 bg-gray-50 py-2 text-gray-700 hover:bg-gray-100 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200"
                  title="Piste précédente"
                >
                  <SkipBack className="h-3.5 w-3.5" />
                </button>
                <button
                  type="button"
                  onClick={() => void runRemoteAction('media_play_pause')}
                  className="flex items-center justify-center rounded-xl border border-gray-200 bg-gray-50 py-2 text-gray-700 hover:bg-gray-100 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200"
                  title="Lecture / Pause"
                >
                  <Play className="h-3.5 w-3.5" />
                </button>
                <button
                  type="button"
                  onClick={() => void runRemoteAction('media_next')}
                  className="flex items-center justify-center rounded-xl border border-gray-200 bg-gray-50 py-2 text-gray-700 hover:bg-gray-100 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200"
                  title="Piste suivante"
                >
                  <SkipForward className="h-3.5 w-3.5" />
                </button>
                <button
                  type="button"
                  onClick={() => void runRemoteAction('volume_down')}
                  className="flex items-center justify-center rounded-xl border border-gray-200 bg-gray-50 py-2 text-gray-700 hover:bg-gray-100 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200"
                  title="Baisser le volume"
                >
                  <Volume1 className="h-3.5 w-3.5" />
                </button>
                <button
                  type="button"
                  onClick={() => void runRemoteAction('volume_up')}
                  className="flex items-center justify-center rounded-xl border border-gray-200 bg-gray-50 py-2 text-gray-700 hover:bg-gray-100 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200"
                  title="Monter le volume"
                >
                  <Volume2 className="h-3.5 w-3.5" />
                </button>
                <button
                  type="button"
                  onClick={() => void runRemoteAction('volume_mute')}
                  className="flex items-center justify-center rounded-xl border border-rose-200 bg-rose-50 py-2 text-rose-700 hover:bg-rose-100 dark:border-rose-500/30 dark:bg-rose-500/10 dark:text-rose-300"
                  title="Tout couper (Muet)"
                >
                  <VolumeX className="h-3.5 w-3.5" />
                </button>
              </div>

              {/* Bidirectional Clipboard */}
              <form
                onSubmit={(e) => {
                  e.preventDefault();
                  const clean = clipInput.trim();
                  if (!clean) return;
                  setClipInput('');
                  void runRemoteAction('set_clipboard', { text: clean });
                }}
                className="flex items-center gap-1.5"
              >
                <input
                  type="text"
                  maxLength={500}
                  value={clipInput}
                  onChange={(e) => setClipInput(e.target.value)}
                  placeholder="Envoyer au presse-papiers du téléphone…"
                  className="sc-input min-w-0 flex-1"
                />
                <button
                  type="submit"
                  disabled={!clipInput.trim()}
                  className="inline-flex shrink-0 items-center gap-1 rounded-xl bg-slate-900 px-3 py-2 text-[11px] font-semibold text-white sc-solid-white disabled:opacity-40 dark:bg-blue-600"
                >
                  <Clipboard className="h-3.5 w-3.5" />
                  <span>Copier</span>
                </button>
                <button
                  type="button"
                  onClick={() => void runRemoteAction('get_clipboard')}
                  className="shrink-0 rounded-xl border border-gray-200 bg-white px-2.5 py-2 text-[11px] font-semibold text-gray-700 hover:bg-gray-50 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200"
                  title="Lire le presse-papiers du téléphone"
                >
                  Lire
                </button>
              </form>

              {/* Open URL on Remote Phone (Strict https:// only) */}
              <form
                onSubmit={(e) => {
                  e.preventDefault();
                  const clean = openUrlInput.trim();
                  if (!clean) return;
                  setOpenUrlInput('');
                  void runRemoteAction('open_url', { text: clean });
                }}
                className="flex items-center gap-1.5"
              >
                <input
                  type="text"
                  maxLength={240}
                  value={openUrlInput}
                  onChange={(e) => setOpenUrlInput(e.target.value)}
                  placeholder="Ouvrir une page web sur le téléphone (ex: wikipedia.org)…"
                  className="sc-input min-w-0 flex-1"
                />
                <button
                  type="submit"
                  disabled={!openUrlInput.trim()}
                  className="inline-flex shrink-0 items-center gap-1 rounded-xl bg-blue-600 px-3 py-2 text-[11px] font-semibold text-white sc-solid-white disabled:opacity-40"
                >
                  <Globe className="h-3.5 w-3.5" />
                  <span>Ouvrir</span>
                </button>
              </form>
            </div>
          )}

          <div className="flex flex-wrap items-center justify-between gap-1 text-[10px] text-gray-500 dark:text-gray-400">
            <span className="inline-flex items-center gap-1">
              <Circle className="h-2 w-2 fill-blue-500 text-blue-500" />
              Clic · Appui long · Glisser · Molette · Clavier direct
            </span>
            <span>Rétablissement auto tactile/luminosité en cas de coupure</span>
          </div>
        </div>
      )}
    </div>
  );
};
