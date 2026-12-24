import React, { useEffect, useMemo, useRef, useState } from 'react';
import {
  AlertTriangle,
  AppWindow,
  ArrowDown,
  ArrowLeft,
  ArrowRight,
  ArrowUp,
  Bell,
  Camera,
  CameraOff,
  Check,
  ChevronDown,
  ChevronUp,
  Circle,
  Clipboard,
  Columns2,
  Copy,
  CornerDownLeft,
  Crosshair,
  Delete,
  Download,
  Eye,
  EyeOff,
  Flame,
  Flashlight,
  Globe,
  Grid3x3,
  Hand,
  Home,
  KeyRound,
  Lock,
  Maximize2,
  Mic,
  MicOff,
  Minimize2,
  Monitor,
  Moon,
  MousePointer2,
  Move,
  Play,
  Power,
  RefreshCw,
  RotateCw,
  Scan,
  Scissors,
  Search,
  Send,
  ShieldOff,
  SkipBack,
  SkipForward,
  SlidersHorizontal,
  Smartphone,
  Sparkles,
  Square,
  Sun,
  Type,
  Unlock,
  Video,
  Volume1,
  Volume2,
  VolumeX,
  Wrench,
  X,
  Zap,
  ZoomIn,
  ZoomOut,
} from 'lucide-react';
import type {
  AppUsageEntry,
  CameraFacingMode,
  CmdRemoteControlMsg,
  DataRemoteClipboardMsg,
  DataRemoteScreenFrameMsg,
  DataRemoteUiTreeMsg,
  DeviceTelemetry,
  MediaSourceMode,
  SnapshotItem,
} from '../types/sentinel';

export type LiveInnerView = 'camera' | 'remote';
type RemoteQualityPreset = 'eco' | 'balanced' | 'sharp' | 'ultra';
type HdQualityPreset = 'sd' | 'hd' | 'uhd';
type PointerControlMode = 'direct' | 'hold_drag' | 'trackpad' | 'laser';
type UnlockTabMode = 'pin' | 'pattern';

const QUALITY_PRESETS: Record<
  RemoteQualityPreset,
  { label: string; maxWidth: number; quality: number }
> = {
  eco: { label: 'Éco', maxWidth: 420, quality: 48 },
  balanced: { label: 'Std', maxWidth: 540, quality: 62 },
  sharp: { label: 'Net', maxWidth: 760, quality: 74 },
  ultra: { label: 'Ultra', maxWidth: 1020, quality: 82 },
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
  remoteUiTree?: DataRemoteUiTreeMsg | null;
  remoteClipboard?: DataRemoteClipboardMsg | null;
  installedApps?: AppUsageEntry[];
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
  kind: 'tap' | 'long' | 'swipe' | 'laser' | 'double';
}

interface PathPreview {
  pointsPct: Array<[number, number]>;
  holdDrag?: boolean;
}

export const LiveMediaTab: React.FC<LiveMediaTabProps> = ({
  activeView = 'remote',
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
  remoteUiTree,
  remoteClipboard,
  installedApps = [],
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
  const [silentLiveActive, setSilentLiveActive] = useState(activeView === 'remote');
  const [cockpitFullscreen, setCockpitFullscreen] = useState(false);
  const [qualityPreset, setQualityPreset] = useState<RemoteQualityPreset>('balanced');
  const [hdPreset, setHdPreset] = useState<HdQualityPreset>('hd');
  const [hdSharpText, setHdSharpText] = useState(false);
  const [pointerMode, setPointerMode] = useState<PointerControlMode>('direct');
  const [showUiTargets, setShowUiTargets] = useState(false);
  const [showTextBar, setShowTextBar] = useState(false);
  const [showUnlockBar, setShowUnlockBar] = useState(false);
  const [unlockTab, setUnlockTab] = useState<UnlockTabMode>('pin');
  const [unlockPinInput, setUnlockPinInput] = useState('');
  const [patternSeq, setPatternSeq] = useState<number[]>([]);
  const [patternDragging, setPatternDragging] = useState(false);
  const [showToolsDrawer, setShowToolsDrawer] = useState(false);
  const [showAppLauncher, setShowAppLauncher] = useState(false);
  const [appSearch, setAppSearch] = useState('');
  const [remoteText, setRemoteText] = useState('');
  const [openUrlInput, setOpenUrlInput] = useState('');
  const [clipInput, setClipInput] = useState('');
  const [clipCopiedLocal, setClipCopiedLocal] = useState(false);
  const [brightnessVal, setBrightnessVal] = useState<number>(60);
  const [videoDims, setVideoDims] = useState<{ w: number; h: number }>({ w: 0, h: 0 });
  const [ripples, setRipples] = useState<TapRipple[]>([]);
  const [pathPreview, setPathPreview] = useState<PathPreview | null>(null);
  const [trackpadCursor, setTrackpadCursor] = useState<{ x: number; y: number }>({ x: 0.5, y: 0.5 });
  const [lastRttMs, setLastRttMs] = useState<number | null>(null);
  const [liveFps, setLiveFps] = useState<number>(0);
  const [optimisticTouchMuted, setOptimisticTouchMuted] = useState<boolean | null>(null);
  const [optimisticCurtainDim, setOptimisticCurtainDim] = useState<boolean | null>(null);
  const [optimisticKeepAwake, setOptimisticKeepAwake] = useState<boolean | null>(null);
  const [optimisticRotation, setOptimisticRotation] = useState<
    'auto' | 'portrait' | 'landscape' | null
  >(null);

  const imgRef = useRef<HTMLImageElement | null>(null);
  const gestureSurfaceRef = useRef<HTMLDivElement | null>(null);
  const lastFrameReqAtRef = useRef<number>(0);
  const lastFrameRecvAtRef = useRef<number>(0);
  const frameTimestampsRef = useRef<number[]>([]);
  const lastWheelAtRef = useRef<number>(0);
  const nextFrameTimerRef = useRef<number | null>(null);
  const qualityPresetRef = useRef<RemoteQualityPreset>(qualityPreset);
  qualityPresetRef.current = qualityPreset;
  const sendRemoteRef = useRef(onSendRemoteControl);
  sendRemoteRef.current = onSendRemoteControl;
  const ensureP2pRef = useRef(onEnsureP2p);
  ensureP2pRef.current = onEnsureP2p;
  const silentLiveActiveRef = useRef(silentLiveActive);
  silentLiveActiveRef.current = silentLiveActive;
  const hasRemoteControlFn = Boolean(onSendRemoteControl);
  const lastFrameHashRef = useRef<string>('');
  const forceFreshNextRef = useRef<boolean>(false);
  const userStoppedHdRef = useRef<boolean>(false);
  const keyBufferRef = useRef<string>('');
  const keyFlushTimerRef = useRef<number | null>(null);
  const lastTapInfoRef = useRef<{ x: number; y: number; at: number } | null>(null);
  const activeTouchesRef = useRef<Map<number, { x: number; y: number }>>(new Map());
  const pinchStartRef = useRef<{ dist: number; cx: number; cy: number; fired: boolean } | null>(
    null
  );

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
    lastClientX: number;
    lastClientY: number;
    downAt: number;
    holdDrag: boolean;
    pointsNorm: Array<[number, number]>;
    pointsPct: Array<[number, number]>;
    moved: boolean;
  } | null>(null);

  useEffect(() => {
    setView(activeView);
    if (activeView === 'remote' && canControlScreen) {
      setSilentLiveActive(true);
    }
  }, [activeView, canControlScreen]);

  useEffect(() => {
    if (telemetry?.remoteTouchMuted !== undefined) setOptimisticTouchMuted(null);
  }, [telemetry?.remoteTouchMuted]);

  useEffect(() => {
    if (telemetry?.remoteCurtainDimmed !== undefined) setOptimisticCurtainDim(null);
  }, [telemetry?.remoteCurtainDimmed]);

  useEffect(() => {
    if (remoteFrame?.keepAwake !== undefined) setOptimisticKeepAwake(null);
  }, [remoteFrame?.keepAwake]);

  useEffect(() => {
    if (remoteFrame?.rotationMode) setOptimisticRotation(null);
  }, [remoteFrame?.rotationMode]);

  useEffect(() => {
    if (typeof remoteFrame?.brightnessPct === 'number') {
      setBrightnessVal(remoteFrame.brightnessPct);
    }
  }, [remoteFrame?.brightnessPct]);

  useEffect(() => {
    if (!cockpitFullscreen) return;
    const prevOverflow = document.body.style.overflow;
    document.body.style.overflow = 'hidden';
    return () => {
      document.body.style.overflow = prevOverflow;
    };
  }, [cockpitFullscreen]);

  const switchView = (next: LiveInnerView) => {
    setView(next);
    onChangeView?.(next);
    if (next === 'remote' && canControlScreen && !(isStreaming && mediaMode === 'screen')) {
      setSilentLiveActive(true);
    }
    if (next !== 'remote') {
      setCockpitFullscreen(false);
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
  const keepAwake =
    optimisticKeepAwake !== null ? optimisticKeepAwake : Boolean(remoteFrame?.keepAwake);
  const rotationMode: 'auto' | 'portrait' | 'landscape' =
    optimisticRotation ?? remoteFrame?.rotationMode ?? 'auto';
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
  const liveActiveApp = remoteFrame?.activeAppName || remoteUiTree?.activeAppName || '';

  // Auto-open LAN-direct P2P DataChannel (or 30 FPS HD when screen share consent is active!)
  useEffect(() => {
    if (view !== 'remote' || !canControlScreen) return;
    if (canViewScreen && !isWebRtcScreen && !isStreaming && !userStoppedHdRef.current) {
      setSilentLiveActive(false);
      void onWakeMedia('screen');
      return;
    }
    if (!p2pOpen && !isWebRtcScreen) {
      ensureP2pRef.current?.();
      const retry = window.setInterval(() => {
        if (!document.hidden) {
          ensureP2pRef.current?.();
        }
      }, 7_500);
      return () => window.clearInterval(retry);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [view, canControlScreen, canViewScreen, p2pOpen, isWebRtcScreen]);

  const fireGetFrameNow = (forceFull = false) => {
    const sendFn = sendRemoteRef.current;
    if (!sendFn) return;
    const preset = QUALITY_PRESETS[qualityPresetRef.current];
    const wantFresh = forceFull || forceFreshNextRef.current;
    forceFreshNextRef.current = false;
    lastFrameReqAtRef.current = Date.now();
    void sendFn({
      action: 'get_frame',
      maxWidth: preset.maxWidth,
      quality: preset.quality,
      lastFrameHash: forceFull ? undefined : lastFrameHashRef.current || undefined,
      forceFresh: wantFresh || undefined,
    });
  };

  const sendPushLease = (enabled: boolean, forceFresh = false) => {
    const sendFn = sendRemoteRef.current;
    if (!sendFn) return;
    const preset = QUALITY_PRESETS[qualityPresetRef.current];
    if (enabled) lastFrameReqAtRef.current = Date.now();
    void sendFn({
      action: 'set_stream_push',
      enabled,
      maxWidth: preset.maxWidth,
      quality: preset.quality,
      forceFresh: forceFresh || undefined,
    });
  };

  const requestFreshFrameRespectingCooldown = (minDelayMs = 0) => {
    if (isWebRtcScreen || !sendRemoteRef.current) return;
    if (nextFrameTimerRef.current !== null) {
      window.clearTimeout(nextFrameTimerRef.current);
      nextFrameTimerRef.current = null;
    }
    const elapsed = Date.now() - lastFrameReqAtRef.current;
    const targetIntervalMs = p2pOpen ? 1_010 : 1_060;
    const waitMs = Math.max(minDelayMs, targetIntervalMs - elapsed);
    nextFrameTimerRef.current = window.setTimeout(() => {
      nextFrameTimerRef.current = null;
      if (document.hidden) return;
      fireGetFrameNow(forceFreshNextRef.current);
    }, waitMs);
  };

  // Native zero-polling server-push stream (stable effect: NEVER restarts on frame updates!)
  useEffect(() => {
    if (view !== 'remote' || !silentLiveActive || isWebRtcScreen || !hasRemoteControlFn) {
      if (nextFrameTimerRef.current !== null) {
        window.clearTimeout(nextFrameTimerRef.current);
        nextFrameTimerRef.current = null;
      }
      if (hasRemoteControlFn && (view !== 'remote' || !silentLiveActive || isWebRtcScreen)) {
        sendPushLease(false);
      }
      return;
    }

    sendPushLease(true, true);
    const leaseTimer = window.setInterval(() => {
      if (!document.hidden) {
        sendPushLease(true, false);
      }
    }, 5_000);

    const fallbackWatchdog = window.setInterval(() => {
      if (document.hidden) return;
      if (Date.now() - lastFrameRecvAtRef.current >= 2_600) {
        fireGetFrameNow(false);
      }
    }, 1_500);

    return () => {
      window.clearInterval(leaseTimer);
      window.clearInterval(fallbackWatchdog);
      if (nextFrameTimerRef.current !== null) {
        window.clearTimeout(nextFrameTimerRef.current);
        nextFrameTimerRef.current = null;
      }
      sendPushLease(false);
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [view, silentLiveActive, isWebRtcScreen, hasRemoteControlFn]);

  // When P2P DataChannel opens mid-session, smoothly refresh push lease without stopping/restarting!
  useEffect(() => {
    if (p2pOpen && view === 'remote' && silentLiveActive && !isWebRtcScreen && hasRemoteControlFn) {
      sendPushLease(true, false);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [p2pOpen]);

  // Measure live FPS & RTT whenever a frame arrives
  useEffect(() => {
    if (!remoteFrame?.ts) return;
    const now = Date.now();
    lastFrameRecvAtRef.current = now;
    if (lastFrameReqAtRef.current > 0) {
      const rtt = now - lastFrameReqAtRef.current;
      lastFrameReqAtRef.current = 0;
      if (rtt > 0 && rtt < 5_000) setLastRttMs(rtt);
    }
    const tsList = frameTimestampsRef.current;
    tsList.push(now);
    while (tsList.length > 0 && now - tsList[0] > 4_000) {
      tsList.shift();
    }
    if (tsList.length >= 2) {
      const spanSec = Math.max(0.5, (now - tsList[0]) / 1000);
      setLiveFps(Number(((tsList.length - 1) / spanSec).toFixed(1)));
    } else {
      setLiveFps(1.0);
    }
  }, [remoteFrame?.ts]);

  // Auto-refresh UI Accessibility Tree when enabled (stable dependency: never re-fires per frame!)
  useEffect(() => {
    if (view !== 'remote' || !showUiTargets || !hasRemoteControlFn) return;
    void sendRemoteRef.current?.({ action: 'inspect_ui_tree' });
    const t = window.setInterval(() => {
      if (!document.hidden) {
        void sendRemoteRef.current?.({ action: 'inspect_ui_tree' });
      }
    }, 2_600);
    return () => window.clearInterval(t);
  }, [view, showUiTargets, hasRemoteControlFn]);

  // Flush buffered PC keystrokes cleanly
  const flushBufferedKeys = () => {
    if (keyFlushTimerRef.current !== null) {
      window.clearTimeout(keyFlushTimerRef.current);
      keyFlushTimerRef.current = null;
    }
    const chunk = keyBufferRef.current;
    keyBufferRef.current = '';
    if (chunk && onSendRemoteControl) {
      void onSendRemoteControl({ action: 'input_append', text: chunk });
      scheduleQuickFrameRefresh();
    }
  };

  useEffect(() => {
    return () => {
      if (keyFlushTimerRef.current !== null) {
        window.clearTimeout(keyFlushTimerRef.current);
      }
    };
  }, []);

  const scheduleQuickFrameRefresh = () => {
    forceFreshNextRef.current = true;
    // When native Android push stream is active, Android wakes its push loop automatically right after
    // the gesture lands (zero collision with OS screenshot cooldown!). Only fire manual get_frame if paused.
    if (!silentLiveActiveRef.current) {
      requestFreshFrameRespectingCooldown(85);
    }
    if (showUiTargets && sendRemoteRef.current) {
      window.setTimeout(() => {
        void sendRemoteRef.current?.({ action: 'inspect_ui_tree' });
      }, 360);
    }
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
      ...prev.slice(-4),
      { id, xPct: Math.max(2, Math.min(98, xPct)), yPct: Math.max(2, Math.min(98, yPct)), kind },
    ]);
    window.setTimeout(() => {
      setRipples((prev) => prev.filter((r) => r.id !== id));
    }, 560);
  };

  const handlePointerDown = (e: React.PointerEvent<HTMLDivElement>) => {
    if (view !== 'remote' || !canControlScreen || !onSendRemoteControl) return;
    // Middle mouse click -> Android Home
    if (e.button === 1) {
      e.preventDefault();
      void runRemoteAction('home');
      return;
    }
    if (e.button === 2) return; // Handled by onContextMenu -> Back

    const norm = computeNormalizedCoords(e.clientX, e.clientY);
    if (!norm) return;
    e.currentTarget.setPointerCapture(e.pointerId);
    e.currentTarget.focus({ preventScroll: true });

    activeTouchesRef.current.set(e.pointerId, { x: e.clientX, y: e.clientY });

    // Multi-touch 2-finger pinch zoom detection!
    if (activeTouchesRef.current.size === 2) {
      const pts = Array.from(activeTouchesRef.current.values());
      const dist = Math.hypot(pts[1].x - pts[0].x, pts[1].y - pts[0].y);
      const mid = computeNormalizedCoords((pts[0].x + pts[1].x) / 2, (pts[0].y + pts[1].y) / 2);
      pinchStartRef.current = {
        dist,
        cx: mid?.x ?? 0.5,
        cy: mid?.y ?? 0.5,
        fired: false,
      };
      pointerDownRef.current = null;
      setPathPreview(null);
      return;
    }

    if (pointerMode === 'laser') {
      pushRipple(norm.xPct, norm.yPct, 'laser');
      void onSendRemoteControl({
        action: 'show_pointer',
        x: Number(norm.x.toFixed(4)),
        y: Number(norm.y.toFixed(4)),
      });
      return;
    }

    const wantHoldDrag = pointerMode === 'hold_drag' || e.shiftKey;
    pointerDownRef.current = {
      pointerId: e.pointerId,
      normX: norm.x,
      normY: norm.y,
      startXPct: norm.xPct,
      startYPct: norm.yPct,
      clientX: e.clientX,
      clientY: e.clientY,
      lastClientX: e.clientX,
      lastClientY: e.clientY,
      downAt: Date.now(),
      holdDrag: wantHoldDrag,
      pointsNorm: [[Number(norm.x.toFixed(4)), Number(norm.y.toFixed(4))]],
      pointsPct: [[norm.xPct, norm.yPct]],
      moved: false,
    };
  };

  const handlePointerMove = (e: React.PointerEvent<HTMLDivElement>) => {
    if (activeTouchesRef.current.has(e.pointerId)) {
      activeTouchesRef.current.set(e.pointerId, { x: e.clientX, y: e.clientY });
    }

    // Active 2-finger pinch gesture on touchscreen
    if (activeTouchesRef.current.size === 2 && pinchStartRef.current && onSendRemoteControl) {
      const pts = Array.from(activeTouchesRef.current.values());
      const curDist = Math.hypot(pts[1].x - pts[0].x, pts[1].y - pts[0].y);
      const delta = curDist - pinchStartRef.current.dist;
      if (!pinchStartRef.current.fired && Math.abs(delta) > 34) {
        pinchStartRef.current.fired = true;
        const action = delta > 0 ? 'pinch_out' : 'pinch_in';
        void onSendRemoteControl({
          action,
          x: Number(pinchStartRef.current.cx.toFixed(4)),
          y: Number(pinchStartRef.current.cy.toFixed(4)),
          scale: Math.min(0.42, Math.max(0.2, Math.abs(delta) / 260)),
        });
        scheduleQuickFrameRefresh();
      }
      return;
    }

    const start = pointerDownRef.current;
    if (!start || start.pointerId !== e.pointerId) return;

    // Precision Trackpad Mode: relative cursor movement without covering the target
    if (pointerMode === 'trackpad') {
      const surface = gestureSurfaceRef.current;
      if (!surface) return;
      const rect = surface.getBoundingClientRect();
      const ddx = (e.clientX - start.lastClientX) / Math.max(1, rect.width);
      const ddy = (e.clientY - start.lastClientY) / Math.max(1, rect.height);
      start.lastClientX = e.clientX;
      start.lastClientY = e.clientY;
      if (Math.hypot(e.clientX - start.clientX, e.clientY - start.clientY) > 6) {
        start.moved = true;
      }
      setTrackpadCursor((prev) => ({
        x: Math.max(0.01, Math.min(0.99, prev.x + ddx * 1.25)),
        y: Math.max(0.01, Math.min(0.99, prev.y + ddy * 1.25)),
      }));
      return;
    }

    const distPx = Math.hypot(e.clientX - start.clientX, e.clientY - start.clientY);
    if (distPx > 10) {
      start.moved = true;
      const cur = computeNormalizedCoords(e.clientX, e.clientY);
      if (cur) {
        const lastPt = start.pointsNorm[start.pointsNorm.length - 1];
        const segDist = Math.hypot(cur.x - lastPt[0], cur.y - lastPt[1]);
        if (segDist >= 0.025 && start.pointsNorm.length < 24) {
          start.pointsNorm.push([Number(cur.x.toFixed(4)), Number(cur.y.toFixed(4))]);
          start.pointsPct.push([cur.xPct, cur.yPct]);
        }
        setPathPreview({
          pointsPct: [...start.pointsPct, [cur.xPct, cur.yPct]],
          holdDrag: start.holdDrag,
        });
      }
    }
  };

  const handlePointerUp = (e: React.PointerEvent<HTMLDivElement>) => {
    activeTouchesRef.current.delete(e.pointerId);
    if (activeTouchesRef.current.size < 2) {
      pinchStartRef.current = null;
    }

    const start = pointerDownRef.current;
    pointerDownRef.current = null;
    setPathPreview(null);
    if (!start || start.pointerId !== e.pointerId || !onSendRemoteControl) return;

    const dtMs = Math.max(40, Date.now() - start.downAt);

    // Trackpad mode click/long-press at virtual cursor
    if (pointerMode === 'trackpad') {
      if (!start.moved) {
        const cx = Number(trackpadCursor.x.toFixed(4));
        const cy = Number(trackpadCursor.y.toFixed(4));
        if (dtMs >= 450) {
          pushRipple(cx * 100, cy * 100, 'long');
          void onSendRemoteControl({ action: 'long_press', x: cx, y: cy, durationMs: 620 });
        } else {
          pushRipple(cx * 100, cy * 100, 'tap');
          void onSendRemoteControl({ action: 'tap', x: cx, y: cy });
        }
        scheduleQuickFrameRefresh();
      }
      return;
    }

    const end = computeNormalizedCoords(e.clientX, e.clientY) ?? {
      x: start.normX,
      y: start.normY,
      xPct: start.startXPct,
      yPct: start.startYPct,
    };
    const dxPx = e.clientX - start.clientX;
    const dyPx = e.clientY - start.clientY;
    const distPx = Math.hypot(dxPx, dyPx);

    if (distPx > 16) {
      const finalPts: Array<[number, number]> = [
        ...start.pointsNorm,
        [Number(end.x.toFixed(4)), Number(end.y.toFixed(4))],
      ];
      pushRipple(end.xPct, end.yPct, 'swipe');
      if (start.holdDrag) {
        void onSendRemoteControl({
          action: 'hold_drag',
          x: Number(start.normX.toFixed(4)),
          y: Number(start.normY.toFixed(4)),
          x2: Number(end.x.toFixed(4)),
          y2: Number(end.y.toFixed(4)),
          points: finalPts.slice(0, 24),
          durationMs: Math.min(1_000, Math.max(260, dtMs)),
        });
      } else if (finalPts.length >= 4) {
        void onSendRemoteControl({
          action: 'path_gesture',
          points: finalPts.slice(0, 24),
          durationMs: Math.min(850, Math.max(180, dtMs)),
        });
      } else {
        void onSendRemoteControl({
          action: 'swipe',
          x: Number(start.normX.toFixed(4)),
          y: Number(start.normY.toFixed(4)),
          x2: Number(end.x.toFixed(4)),
          y2: Number(end.y.toFixed(4)),
          durationMs: Math.min(550, Math.max(160, dtMs)),
        });
      }
    } else if (dtMs >= 450) {
      pushRipple(end.xPct, end.yPct, 'long');
      void onSendRemoteControl({
        action: 'long_press',
        x: Number(start.normX.toFixed(4)),
        y: Number(start.normY.toFixed(4)),
        durationMs: 620,
      });
    } else {
      // Zero-delay tap + Alt-Click triggers native double-tap
      const now = Date.now();
      const prevTap = lastTapInfoRef.current;
      const isQuickSecondTap =
        prevTap &&
        now - prevTap.at < 280 &&
        Math.hypot(prevTap.x - start.normX, prevTap.y - start.normY) < 0.04;
      if (e.altKey) {
        pushRipple(end.xPct, end.yPct, 'double');
        void onSendRemoteControl({
          action: 'double_tap',
          x: Number(start.normX.toFixed(4)),
          y: Number(start.normY.toFixed(4)),
        });
        lastTapInfoRef.current = null;
      } else {
        pushRipple(end.xPct, end.yPct, isQuickSecondTap ? 'double' : 'tap');
        void onSendRemoteControl({
          action: 'tap',
          x: Number(start.normX.toFixed(4)),
          y: Number(start.normY.toFixed(4)),
        });
        lastTapInfoRef.current = { x: start.normX, y: start.normY, at: now };
      }
    }
    scheduleQuickFrameRefresh();
  };

  const handlePointerCancel = (e: React.PointerEvent<HTMLDivElement>) => {
    activeTouchesRef.current.delete(e.pointerId);
    if (activeTouchesRef.current.size < 2) pinchStartRef.current = null;
    if (pointerDownRef.current?.pointerId === e.pointerId) {
      pointerDownRef.current = null;
      setPathPreview(null);
    }
  };

  const handleWheelScroll = (e: React.WheelEvent<HTMLDivElement>) => {
    if (view !== 'remote' || !canControlScreen || !onSendRemoteControl) return;
    const now = Date.now();
    if (now - lastWheelAtRef.current < 320) return;
    if (Math.abs(e.deltaY) < 6) return;
    lastWheelAtRef.current = now;

    // Ctrl + Wheel = targeted 2-finger pinch zoom at cursor!
    if (e.ctrlKey || e.metaKey) {
      e.preventDefault();
      const pos = computeNormalizedCoords(e.clientX, e.clientY);
      const zoomIn = e.deltaY < 0;
      if (pos) pushRipple(pos.xPct, pos.yPct, zoomIn ? 'double' : 'long');
      void onSendRemoteControl({
        action: zoomIn ? 'pinch_out' : 'pinch_in',
        x: Number((pos?.x ?? 0.5).toFixed(4)),
        y: Number((pos?.y ?? 0.5).toFixed(4)),
        scale: 0.3,
      });
      scheduleQuickFrameRefresh();
      return;
    }

    const scrollDown = e.deltaY > 0;
    const pos = computeNormalizedCoords(e.clientX, e.clientY);
    const colX = Number((pos?.x ?? 0.5).toFixed(4));
    void onSendRemoteControl({
      action: 'swipe',
      x: colX,
      y: scrollDown ? 0.72 : 0.28,
      x2: colX,
      y2: scrollDown ? 0.26 : 0.74,
      durationMs: 200,
    });
    scheduleQuickFrameRefresh();
  };

  const handleRemoteSurfaceKeyDown = (e: React.KeyboardEvent<HTMLDivElement>) => {
    if (view !== 'remote' || !canControlScreen || !onSendRemoteControl) return;
    const mod = e.ctrlKey || e.metaKey;
    if (mod) {
      const k = e.key.toLowerCase();
      if (k === 'a') {
        e.preventDefault();
        flushBufferedKeys();
        void runRemoteAction('key_select_all');
        return;
      }
      if (k === 'c') {
        e.preventDefault();
        flushBufferedKeys();
        void runRemoteAction('key_copy');
        return;
      }
      if (k === 'x') {
        e.preventDefault();
        flushBufferedKeys();
        void runRemoteAction('key_cut');
        return;
      }
      if (k === 'v') {
        if (navigator.clipboard?.readText) {
          e.preventDefault();
          flushBufferedKeys();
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
    }

    if (e.key === 'Enter') {
      e.preventDefault();
      flushBufferedKeys();
      void runRemoteAction('key_enter');
    } else if (e.key === 'Backspace') {
      e.preventDefault();
      flushBufferedKeys();
      void runRemoteAction('key_backspace');
    } else if (e.key === 'Tab') {
      e.preventDefault();
      flushBufferedKeys();
      void runRemoteAction('key_tab');
    } else if (e.key === 'Escape') {
      e.preventDefault();
      flushBufferedKeys();
      if (cockpitFullscreen && e.shiftKey) {
        setCockpitFullscreen(false);
      } else {
        void runRemoteAction('back');
      }
    } else if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
      e.preventDefault();
      const down = e.key === 'ArrowDown';
      void onSendRemoteControl({
        action: 'swipe',
        x: 0.5,
        y: down ? 0.72 : 0.3,
        x2: 0.5,
        y2: down ? 0.3 : 0.72,
        durationMs: 210,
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
        durationMs: 210,
      });
      scheduleQuickFrameRefresh();
    } else if (e.key.length === 1 && !mod && !e.altKey) {
      // Coalesce rapid PC typing into smooth chunks (prevents out-of-order chars!)
      e.preventDefault();
      keyBufferRef.current += e.key;
      if (keyFlushTimerRef.current !== null) {
        window.clearTimeout(keyFlushTimerRef.current);
      }
      keyFlushTimerRef.current = window.setTimeout(flushBufferedKeys, 55);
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
    flushBufferedKeys();
    void onSendRemoteControl({ action: 'input_text', text: text.slice(0, 400) });
    scheduleQuickFrameRefresh();
  };

  const handleSubmitUnlockPin = async (e: React.FormEvent) => {
    e.preventDefault();
    const digits = unlockPinInput.replace(/\D/g, '').slice(0, 12);
    if (digits.length < 4 || !onSendRemoteControl) return;
    setUnlockPinInput('');
    setShowUnlockBar(false);
    setSilentLiveActive(true);
    await onSendRemoteControl({ action: 'unlock_pin', text: digits });
    requestFreshFrameRespectingCooldown(1_600);
  };

  const handleSubmitUnlockPattern = async () => {
    if (patternSeq.length < 4 || !onSendRemoteControl) return;
    const code = patternSeq.join('');
    setPatternSeq([]);
    setShowUnlockBar(false);
    setSilentLiveActive(true);
    await onSendRemoteControl({ action: 'unlock_pattern', text: code });
    requestFreshFrameRespectingCooldown(1_800);
  };

  const appendPatternDot = (dot: number) => {
    setPatternSeq((prev) => (prev.includes(dot) ? prev : [...prev, dot]));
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

  const handleToggleKeepAwake = async () => {
    if (!onSendRemoteControl) return;
    const next = !keepAwake;
    setOptimisticKeepAwake(next);
    await onSendRemoteControl({ action: 'set_keep_awake', enabled: next });
  };

  const handleChangeRotation = async (mode: 'auto' | 'portrait' | 'landscape') => {
    if (!onSendRemoteControl) return;
    setOptimisticRotation(mode);
    await onSendRemoteControl({ action: 'set_rotation', mode });
    scheduleQuickFrameRefresh();
  };

  const handleHdQualityChange = async (nextPreset: HdQualityPreset, nextSharp = hdSharpText) => {
    setHdPreset(nextPreset);
    setHdSharpText(nextSharp);
    if (!onSendRemoteControl) return;
    await onSendRemoteControl({
      action: 'set_hd_quality',
      mode: nextPreset,
      sharpText: nextSharp,
    });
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

  const filteredApps = useMemo(() => {
    const q = appSearch.trim().toLowerCase();
    const sorted = [...installedApps].sort((a, b) => a.appName.localeCompare(b.appName, 'fr'));
    if (!q) return sorted.slice(0, 36);
    return sorted
      .filter(
        (a) => a.appName.toLowerCase().includes(q) || a.packageName.toLowerCase().includes(q)
      )
      .slice(0, 36);
  }, [installedApps, appSearch]);

  const isPortraitRemote =
    view === 'remote' &&
    (isWebRtcScreen && videoDims.w > 0 && videoDims.h > 0
      ? videoDims.h >= videoDims.w
      : !remoteFrame?.width || !remoteFrame?.height || remoteFrame.height >= remoteFrame.width);

  const hasRemoteVisual = isWebRtcScreen || Boolean(remoteFrame?.blobUrl || remoteFrame?.base64);
  const frameKb = remoteFrame?.frameBytes ? Math.round(remoteFrame.frameBytes / 1024) : null;

  // Render the interactive screen stage (reused identically in inline & full-viewport cockpit!)
  const stageClass = cockpitFullscreen
    ? 'relative flex-1 min-h-0 w-full overflow-hidden bg-black flex items-center justify-center'
    : `sc-card relative overflow-hidden bg-slate-950 ${
        view === 'remote'
          ? isPortraitRemote
            ? 'mx-auto aspect-[9/19.5] max-h-[72vh] w-full max-w-[380px]'
            : 'aspect-video w-full'
          : 'aspect-video w-full'
      }`;

  return (
    <div
      className={
        cockpitFullscreen
          ? 'fixed inset-0 z-50 flex flex-col bg-black text-white'
          : 'space-y-3.5'
      }
    >
      {/* Inline Sub-Menu: Télécommande Écran | Caméra & Talkie */}
      {!cockpitFullscreen && (
        <div className="sc-segment grid-cols-2">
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
            <span>Télécommande Écran Pro</span>
            {(touchMuted || curtainDimmed) && (
              <span className="h-2 w-2 rounded-full bg-rose-500" title="Mode assistance actif" />
            )}
          </button>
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
        </div>
      )}

      {streamNotice && !cockpitFullscreen && (
        <div className="flex items-center gap-2 rounded-xl border border-amber-200 bg-amber-50 px-3.5 py-2.5 text-xs text-amber-800 dark:border-amber-500/30 dark:bg-amber-500/10 dark:text-amber-200">
          <AlertTriangle className="h-4 w-4 shrink-0" />
          <span>{streamNotice}</span>
        </div>
      )}

      {/* ==================== TOP CONTROL BAR (INLINE OR FULLSCREEN COCKPIT) ==================== */}
      {view === 'remote' && (
        <div
          className={
            cockpitFullscreen
              ? 'flex flex-wrap items-center justify-between gap-2 border-b border-white/10 bg-slate-950/95 px-3 py-2 pt-[max(0.5rem,env(safe-area-inset-top))] backdrop-blur'
              : 'sc-card space-y-2.5 p-3.5'
          }
        >
          {/* Row 1: Primary Controls (Touch Mute, Curtain, Keep Awake, Start/HD, Fullscreen) */}
          <div className="flex flex-wrap items-center justify-between gap-2">
            <div className="flex flex-wrap items-center gap-1.5">
              <button
                type="button"
                disabled={!canControlScreen || !onSendRemoteControl}
                onClick={() => void handleTogglePhysicalTouchMute()}
                className={`inline-flex items-center gap-1.5 rounded-xl border px-2.5 py-1.5 text-xs font-semibold transition disabled:opacity-40 ${
                  touchMuted
                    ? 'border-rose-600 bg-rose-600 text-white sc-solid-white shadow-xs'
                    : cockpitFullscreen
                      ? 'border-white/15 bg-white/10 text-white hover:bg-white/15'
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
                className={`inline-flex items-center gap-1.5 rounded-xl border px-2.5 py-1.5 text-xs font-semibold transition disabled:opacity-40 ${
                  curtainDimmed
                    ? 'border-indigo-500 bg-indigo-600 text-white sc-solid-white'
                    : cockpitFullscreen
                      ? 'border-white/15 bg-white/10 text-white hover:bg-white/15'
                      : 'border-gray-200 bg-gray-50 text-gray-800 hover:bg-gray-100 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-100'
                }`}
                title="Baisse la luminosité physique au minimum (flux console à 100 %)"
              >
                <EyeOff className="h-3.5 w-3.5 shrink-0" />
                <span>{curtainDimmed ? 'Rideau ON' : 'Rideau'}</span>
              </button>

              <button
                type="button"
                disabled={!canControlScreen || !onSendRemoteControl}
                onClick={() => void handleToggleKeepAwake()}
                className={`inline-flex items-center gap-1 rounded-xl border px-2.5 py-1.5 text-xs font-semibold transition disabled:opacity-40 ${
                  keepAwake
                    ? 'border-amber-500 bg-amber-500 text-white sc-solid-white'
                    : cockpitFullscreen
                      ? 'border-white/15 bg-white/10 text-white hover:bg-white/15'
                      : 'border-gray-200 bg-gray-50 text-gray-700 hover:bg-gray-100 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200'
                }`}
                title="Empêche l’écran du téléphone de s’éteindre pendant le contrôle"
              >
                <Flame className="h-3.5 w-3.5 shrink-0" />
                <span className="hidden sm:inline">{keepAwake ? 'Éveillé ON' : 'Éveillé'}</span>
              </button>
            </div>

            <div className="flex flex-wrap items-center gap-1.5">
              {!isWebRtcScreen ? (
                <button
                  type="button"
                  onClick={() => setSilentLiveActive((v) => !v)}
                  className={`inline-flex items-center gap-1.5 rounded-xl px-3 py-1.5 text-xs font-semibold transition ${
                    silentLiveActive
                      ? 'bg-emerald-600 text-white sc-solid-white'
                      : 'bg-blue-600 text-white sc-solid-white hover:bg-blue-700'
                  }`}
                >
                  <Eye className="h-3.5 w-3.5" />
                  <span>{silentLiveActive ? 'Flux ON' : 'Démarrer'}</span>
                </button>
              ) : (
                <button
                  type="button"
                  onClick={() => {
                    userStoppedHdRef.current = true;
                    void onStopStream();
                    setSilentLiveActive(true);
                  }}
                  className="inline-flex items-center gap-1.5 rounded-xl bg-rose-600 px-3 py-1.5 text-xs font-semibold text-white sc-solid-white"
                >
                  <Power className="h-3.5 w-3.5" />
                  <span>Stop HD</span>
                </button>
              )}

              {canViewScreen && !isWebRtcScreen && (
                <button
                  type="button"
                  onClick={() => {
                    userStoppedHdRef.current = false;
                    setSilentLiveActive(false);
                    void onWakeMedia('screen');
                  }}
                  className="inline-flex items-center gap-1 rounded-xl border border-blue-400/40 bg-blue-600/20 px-2.5 py-1.5 text-xs font-semibold text-blue-600 hover:bg-blue-600/30 dark:text-blue-300"
                  title="Basculer en Flux Vidéo WebRTC H.264 30 FPS temps réel"
                >
                  <Monitor className="h-3.5 w-3.5" />
                  <span>30 FPS</span>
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
                className={`inline-flex items-center gap-1 rounded-xl border px-2.5 py-1.5 text-xs font-semibold transition disabled:opacity-40 ${
                  cockpitFullscreen
                    ? 'border-white/15 bg-white/10 text-white hover:bg-white/15'
                    : 'border-gray-200 bg-white text-gray-700 hover:bg-gray-50 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200'
                }`}
                title="Réveiller l’écran du téléphone"
              >
                <Sun className="h-3.5 w-3.5 text-amber-500" />
                <span className="hidden sm:inline">Réveiller</span>
              </button>

              <button
                type="button"
                onClick={() => setCockpitFullscreen((v) => !v)}
                className={`inline-flex items-center gap-1 rounded-xl border px-2.5 py-1.5 text-xs font-semibold transition ${
                  cockpitFullscreen
                    ? 'border-rose-500 bg-rose-600 text-white sc-solid-white'
                    : 'border-blue-200 bg-blue-50 text-blue-700 hover:bg-blue-100 dark:border-blue-500/30 dark:bg-blue-500/15 dark:text-blue-300'
                }`}
                title={cockpitFullscreen ? 'Quitter le cockpit plein écran' : 'Ouvrir en plein écran interactif'}
              >
                {cockpitFullscreen ? (
                  <>
                    <Minimize2 className="h-3.5 w-3.5" />
                    <span>Quitter</span>
                  </>
                ) : (
                  <>
                    <Maximize2 className="h-3.5 w-3.5" />
                    <span className="hidden sm:inline">Plein écran</span>
                  </>
                )}
              </button>
            </div>
          </div>

          {/* Row 2: Pointer Mode Switcher + Quality + Live Metrics + UI Targets + Unlock */}
          <div
            className={`flex flex-wrap items-center justify-between gap-2 ${
              cockpitFullscreen
                ? ''
                : 'border-t border-gray-100 pt-2.5 dark:border-white/[0.06]'
            }`}
          >
            {/* Interaction Mode Switcher: Direct | Hold-Drag | Trackpad | Laser */}
            <div className="flex flex-wrap items-center gap-1.5">
              <div
                className={`inline-grid grid-cols-4 gap-0.5 rounded-lg p-0.5 ${
                  cockpitFullscreen
                    ? 'bg-white/10'
                    : 'bg-gray-100 dark:bg-white/[0.06]'
                }`}
              >
                {(
                  [
                    { id: 'direct', label: 'Tactile', Icon: Hand, title: 'Clic, appui long, glisser, tracé courbe' },
                    { id: 'hold_drag', label: 'Déplacer', Icon: Move, title: 'Maintenir + glisser (icônes, texte, curseurs)' },
                    { id: 'trackpad', label: 'Curseur', Icon: MousePointer2, title: 'Pavé tactile avec curseur de précision' },
                    { id: 'laser', label: 'Laser', Icon: Crosshair, title: 'Pointeur lumineux sur l’écran sans cliquer' },
                  ] as const
                ).map(({ id, label, Icon, title }) => (
                  <button
                    key={id}
                    type="button"
                    onClick={() => setPointerMode(id)}
                    title={title}
                    className={`inline-flex items-center gap-1 rounded-md px-2 py-1 text-[10px] font-semibold transition ${
                      pointerMode === id
                        ? 'bg-blue-600 text-white sc-solid-white shadow-xs'
                        : cockpitFullscreen
                          ? 'text-gray-300 hover:text-white'
                          : 'text-gray-600 hover:text-gray-900 dark:text-gray-300'
                    }`}
                  >
                    <Icon className="h-3 w-3 shrink-0" />
                    <span className="hidden sm:inline">{label}</span>
                  </button>
                ))}
              </div>

              {/* Adaptive Quality Selector (4 presets in Push/Accessibility mode, 3 presets + Sharp Text in HD WebRTC mode) */}
              {!isWebRtcScreen ? (
                <div
                  className={`inline-grid grid-cols-4 gap-0.5 rounded-lg p-0.5 ${
                    cockpitFullscreen ? 'bg-white/10' : 'bg-gray-100 dark:bg-white/[0.06]'
                  }`}
                >
                  {(['eco', 'balanced', 'sharp', 'ultra'] as const).map((q) => (
                    <button
                      key={q}
                      type="button"
                      onClick={() => {
                        setQualityPreset(q);
                        qualityPresetRef.current = q;
                        lastFrameHashRef.current = '';
                        sendPushLease(true, true);
                      }}
                      className={`rounded-md px-1.5 py-1 text-[10px] font-semibold transition ${
                        qualityPreset === q
                          ? cockpitFullscreen
                            ? 'bg-white text-slate-900'
                            : 'bg-white text-gray-900 shadow-xs dark:bg-[#232a38] dark:text-white'
                          : cockpitFullscreen
                            ? 'text-gray-300'
                            : 'text-gray-500 dark:text-gray-400'
                      }`}
                    >
                      {QUALITY_PRESETS[q].label}
                    </button>
                  ))}
                </div>
              ) : (
                <div className="flex items-center gap-1">
                  <div
                    className={`inline-grid grid-cols-3 gap-0.5 rounded-lg p-0.5 ${
                      cockpitFullscreen ? 'bg-white/10' : 'bg-gray-100 dark:bg-white/[0.06]'
                    }`}
                  >
                    {(
                      [
                        { id: 'sd', label: '540p' },
                        { id: 'hd', label: '720p' },
                        { id: 'uhd', label: '1080p' },
                      ] as const
                    ).map((opt) => (
                      <button
                        key={opt.id}
                        type="button"
                        onClick={() => void handleHdQualityChange(opt.id, hdSharpText)}
                        className={`rounded-md px-1.5 py-1 text-[10px] font-semibold transition ${
                          hdPreset === opt.id
                            ? 'bg-blue-600 text-white sc-solid-white'
                            : cockpitFullscreen
                              ? 'text-gray-300'
                              : 'text-gray-500 dark:text-gray-400'
                        }`}
                      >
                        {opt.label}
                      </button>
                    ))}
                  </div>
                  <button
                    type="button"
                    onClick={() => void handleHdQualityChange(hdPreset, !hdSharpText)}
                    className={`rounded-lg border px-2 py-1 text-[10px] font-semibold transition ${
                      hdSharpText
                        ? 'border-emerald-500 bg-emerald-600 text-white sc-solid-white'
                        : cockpitFullscreen
                          ? 'border-white/15 bg-white/10 text-gray-200'
                          : 'border-gray-200 bg-white text-gray-600 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-300'
                    }`}
                    title="Prioriser la netteté des textes (MAINTAIN_RESOLUTION)"
                  >
                    Texte Net
                  </button>
                </div>
              )}

              {/* Live Status + Transport + RTT + FPS + KB */}
              <span
                className={`sc-tabular inline-flex items-center gap-1 rounded-lg px-2 py-1 text-[10px] font-semibold ${
                  cockpitFullscreen
                    ? 'bg-white/10 text-gray-200'
                    : 'bg-gray-100 text-gray-600 dark:bg-white/[0.06] dark:text-gray-300'
                }`}
              >
                {p2pOpen && <Zap className="h-2.5 w-2.5 text-blue-400" />}
                {isWebRtcScreen ? '30 FPS H.264' : p2pOpen ? 'P2P Push' : 'Relais'}
                {!isWebRtcScreen && liveFps > 0 ? ` · ${liveFps} ips` : ''}
                {!isWebRtcScreen && lastRttMs !== null ? ` · ${lastRttMs}ms` : ''}
                {!isWebRtcScreen && frameKb !== null ? ` · ${frameKb}Ko` : ''}
              </span>

              {liveActiveApp && (
                <span
                  className={`hidden max-w-[140px] truncate rounded-lg px-2 py-1 text-[10px] font-semibold md:inline-block ${
                    cockpitFullscreen
                      ? 'bg-blue-500/20 text-blue-300'
                      : 'bg-blue-50 text-blue-700 dark:bg-blue-500/15 dark:text-blue-300'
                  }`}
                  title={`Application au premier plan : ${liveActiveApp}`}
                >
                  {liveActiveApp}
                </span>
              )}
            </div>

            {/* Right Utility Pills: UI Targets (FLAG_SECURE safe!), Unlock PIN/Pattern, Capture, Tools+ */}
            <div className="flex flex-wrap items-center gap-1.5">
              <button
                type="button"
                disabled={!canControlScreen || !onSendRemoteControl}
                onClick={() => {
                  const next = !showUiTargets;
                  setShowUiTargets(next);
                  if (next) void onSendRemoteControl?.({ action: 'inspect_ui_tree' });
                }}
                className={`inline-flex items-center gap-1 rounded-lg border px-2 py-1 text-[11px] font-semibold transition disabled:opacity-40 ${
                  showUiTargets
                    ? 'border-cyan-500 bg-cyan-600 text-white sc-solid-white'
                    : cockpitFullscreen
                      ? 'border-white/15 bg-white/10 text-gray-200 hover:bg-white/15'
                      : 'border-gray-200 bg-white text-gray-700 hover:bg-gray-50 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200'
                }`}
                title="Afficher les boutons cliquables via Accessibilité (fonctionne même sur écrans noirs FLAG_SECURE)"
              >
                <Scan className="h-3 w-3" />
                <span>Cibles UI</span>
              </button>

              {(isKeyguardLocked || isScreenOff || showUnlockBar) && (
                <button
                  type="button"
                  onClick={() => setShowUnlockBar((v) => !v)}
                  className={`inline-flex items-center gap-1 rounded-lg border px-2 py-1 text-[11px] font-semibold transition ${
                    showUnlockBar
                      ? 'border-amber-500 bg-amber-500 text-white sc-solid-white'
                      : 'border-amber-300/60 bg-amber-500/15 text-amber-600 dark:text-amber-300'
                  }`}
                  title="Déverrouillage assisté par Code PIN ou Schéma 3×3"
                >
                  <KeyRound className="h-3 w-3" />
                  <span>Déverr.</span>
                </button>
              )}

              {hasRemoteVisual && (
                <button
                  type="button"
                  onClick={handleSaveRemotePng}
                  className={`inline-flex items-center gap-1 rounded-lg border px-2 py-1 text-[11px] font-semibold transition ${
                    cockpitFullscreen
                      ? 'border-white/15 bg-white/10 text-gray-200 hover:bg-white/15'
                      : 'border-gray-200 bg-white text-gray-700 hover:bg-gray-50 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200'
                  }`}
                  title="Enregistrer une capture de l’écran distant"
                >
                  <Camera className="h-3 w-3" />
                  <span className="hidden sm:inline">Capture</span>
                </button>
              )}

              <button
                type="button"
                onClick={() => setShowToolsDrawer((v) => !v)}
                className={`inline-flex items-center gap-1 rounded-lg border px-2.5 py-1 text-[11px] font-semibold transition ${
                  showToolsDrawer
                    ? 'border-blue-600 bg-blue-600 text-white sc-solid-white'
                    : cockpitFullscreen
                      ? 'border-white/15 bg-white/10 text-gray-200 hover:bg-white/15'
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

          {/* Assisted Lockscreen PIN & 3×3 Pattern Bar */}
          {showUnlockBar && (
            <div className="w-full space-y-2.5 border-t border-gray-200/50 pt-2.5 dark:border-white/10">
              <div className="flex items-center justify-between gap-2">
                <div className="inline-grid grid-cols-2 gap-1 rounded-lg bg-gray-100 p-0.5 dark:bg-white/10">
                  <button
                    type="button"
                    onClick={() => setUnlockTab('pin')}
                    className={`inline-flex items-center gap-1 rounded-md px-2.5 py-1 text-[11px] font-semibold ${
                      unlockTab === 'pin'
                        ? 'bg-amber-500 text-white sc-solid-white'
                        : 'text-gray-600 dark:text-gray-300'
                    }`}
                  >
                    <KeyRound className="h-3 w-3" />
                    Code PIN
                  </button>
                  <button
                    type="button"
                    onClick={() => setUnlockTab('pattern')}
                    className={`inline-flex items-center gap-1 rounded-md px-2.5 py-1 text-[11px] font-semibold ${
                      unlockTab === 'pattern'
                        ? 'bg-amber-500 text-white sc-solid-white'
                        : 'text-gray-600 dark:text-gray-300'
                    }`}
                  >
                    <Grid3x3 className="h-3 w-3" />
                    Schéma 3×3
                  </button>
                </div>
                <button
                  type="button"
                  onClick={() => setShowUnlockBar(false)}
                  className="text-gray-400 hover:text-gray-600"
                >
                  <X className="h-4 w-4" />
                </button>
              </div>

              {unlockTab === 'pin' ? (
                <form onSubmit={(e) => void handleSubmitUnlockPin(e)} className="flex items-center gap-1.5">
                  <input
                    type="password"
                    inputMode="numeric"
                    autoComplete="off"
                    maxLength={12}
                    value={unlockPinInput}
                    onChange={(e) => setUnlockPinInput(e.target.value.replace(/\D/g, ''))}
                    placeholder="Code PIN de l’écran verrouillé…"
                    className="sc-input min-w-0 flex-1 font-mono text-gray-900 dark:text-white"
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
              ) : (
                <div className="flex flex-wrap items-center justify-center gap-4">
                  <div
                    className="relative grid h-36 w-36 grid-cols-3 grid-rows-3 place-items-center rounded-2xl border border-amber-300/50 bg-slate-900/90 p-3 touch-none select-none"
                    onPointerUp={() => setPatternDragging(false)}
                    onPointerLeave={() => setPatternDragging(false)}
                  >
                    {/* Connecting SVG lines */}
                    {patternSeq.length >= 2 && (
                      <svg className="pointer-events-none absolute inset-0 h-full w-full">
                        {patternSeq.slice(0, -1).map((fromDot, idx) => {
                          const toDot = patternSeq[idx + 1];
                          const fx = ((fromDot - 1) % 3) * 33.3 + 16.6;
                          const fy = Math.floor((fromDot - 1) / 3) * 33.3 + 16.6;
                          const tx = ((toDot - 1) % 3) * 33.3 + 16.6;
                          const ty = Math.floor((toDot - 1) / 3) * 33.3 + 16.6;
                          return (
                            <line
                              key={`${fromDot}-${toDot}`}
                              x1={`${fx}%`}
                              y1={`${fy}%`}
                              x2={`${tx}%`}
                              y2={`${ty}%`}
                              stroke="#f59e0b"
                              strokeWidth="3"
                              strokeLinecap="round"
                            />
                          );
                        })}
                      </svg>
                    )}
                    {[1, 2, 3, 4, 5, 6, 7, 8, 9].map((dot) => {
                      const active = patternSeq.includes(dot);
                      return (
                        <button
                          key={dot}
                          type="button"
                          onPointerDown={(e) => {
                            e.preventDefault();
                            setPatternDragging(true);
                            appendPatternDot(dot);
                          }}
                          onPointerEnter={() => {
                            if (patternDragging) appendPatternDot(dot);
                          }}
                          className={`relative z-10 flex h-7 w-7 items-center justify-center rounded-full border-2 text-[10px] font-bold transition ${
                            active
                              ? 'border-amber-400 bg-amber-500 text-white sc-solid-white scale-110'
                              : 'border-white/30 bg-white/10 text-gray-300 hover:border-amber-400/70'
                          }`}
                        >
                          {dot}
                        </button>
                      );
                    })}
                  </div>
                  <div className="space-y-2 text-xs">
                    <div className="font-mono text-[11px] text-amber-500">
                      Points : {patternSeq.length > 0 ? patternSeq.join(' → ') : 'Tracez ou cliquez 4+ points'}
                    </div>
                    <div className="flex gap-1.5">
                      <button
                        type="button"
                        onClick={() => setPatternSeq([])}
                        className="rounded-xl border border-gray-300 px-3 py-1.5 text-xs font-semibold text-gray-700 dark:border-white/15 dark:text-gray-200"
                      >
                        Effacer
                      </button>
                      <button
                        type="button"
                        disabled={patternSeq.length < 4}
                        onClick={() => void handleSubmitUnlockPattern()}
                        className="inline-flex items-center gap-1 rounded-xl bg-amber-500 px-3 py-1.5 text-xs font-semibold text-white sc-solid-white disabled:opacity-40"
                      >
                        <Unlock className="h-3.5 w-3.5" />
                        Tracer & déverrouiller
                      </button>
                    </div>
                  </div>
                </div>
              )}
            </div>
          )}

          {remoteFrame?.error && !isWebRtcScreen && !isScreenOff && !cockpitFullscreen && (
            <div className="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-amber-200 bg-amber-50 px-3 py-2 text-[11px] text-amber-800 dark:border-amber-500/30 dark:bg-amber-500/10 dark:text-amber-200">
              <span>{remoteFrame.error}</span>
              {remoteFrame.error.includes('FLAG_SECURE') && !showUiTargets && (
                <button
                  type="button"
                  onClick={() => {
                    setShowUiTargets(true);
                    void onSendRemoteControl?.({ action: 'inspect_ui_tree' });
                  }}
                  className="rounded-lg bg-amber-600 px-2 py-1 text-[10px] font-bold text-white sc-solid-white"
                >
                  Activer Cibles UI
                </button>
              )}
            </div>
          )}
        </div>
      )}

      {/* ==================== INTERACTIVE VIDEO & REMOTE SCREEN STAGE ==================== */}
      <div ref={videoContainerRef} className={stageClass}>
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
                  ? `HD ${hdPreset.toUpperCase()}`
                  : silentLiveActive
                    ? 'Direct'
                    : 'Pause'
                : mediaMode === 'screen'
                  ? 'Écran en direct'
                  : `Caméra ${cameraFacing === 'front' ? 'avant' : 'arrière'}`}
            </span>
          </div>
        )}

        {view === 'remote' && (touchMuted || curtainDimmed || isKeyguardLocked) && (
          <div className="pointer-events-none absolute right-3 top-3 z-20 flex items-center gap-1">
            {isKeyguardLocked && (
              <span className="inline-flex items-center gap-1 rounded-full bg-amber-500/90 px-2 py-0.5 text-[10px] font-bold text-white sc-solid-white backdrop-blur">
                <Lock className="h-2.5 w-2.5" />
                Verrouillé
              </span>
            )}
            {touchMuted && (
              <span className="rounded-full bg-rose-600/90 px-2 py-0.5 text-[10px] font-bold text-white sc-solid-white backdrop-blur">
                Tactile coupé
              </span>
            )}
            {curtainDimmed && (
              <span className="rounded-full bg-indigo-600/90 px-2 py-0.5 text-[10px] font-bold text-white sc-solid-white backdrop-blur">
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

        {/* Zero-Copy Binary WebP / Base64 Frame */}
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

        {/* Interactive Accessibility UI Targets Overlay (Works even on FLAG_SECURE screens!) */}
        {view === 'remote' && showUiTargets && remoteUiTree && remoteUiTree.nodes.length > 0 && !isScreenOff && (
          <div className="pointer-events-none absolute inset-0 z-15">
            {remoteUiTree.nodes.map((node, i) => (
              <button
                key={`${node.x}_${node.y}_${i}`}
                type="button"
                onClick={(e) => {
                  e.stopPropagation();
                  const cx = Number((node.x + node.w / 2).toFixed(4));
                  const cy = Number((node.y + node.h / 2).toFixed(4));
                  pushRipple(cx * 100, cy * 100, 'tap');
                  void runRemoteAction('tap', { x: cx, y: cy });
                }}
                style={{
                  left: `${node.x * 100}%`,
                  top: `${node.y * 100}%`,
                  width: `${node.w * 100}%`,
                  height: `${node.h * 100}%`,
                }}
                className={`pointer-events-auto absolute overflow-hidden rounded border text-left transition hover:bg-cyan-500/35 ${
                  node.editable
                    ? 'border-amber-400/90 bg-amber-500/15'
                    : 'border-cyan-400/80 bg-cyan-500/15'
                }`}
                title={`${node.label}${node.editable ? ' (champ texte)' : ''}`}
              >
                <span className="inline-block max-w-full truncate bg-black/75 px-1 text-[9px] font-semibold leading-tight text-white">
                  {node.label}
                </span>
              </button>
            ))}
          </div>
        )}

        {/* Interactive Gesture Surface (Direct / Hold-Drag / Trackpad / Laser + Multi-Touch Pinch + PC Keyboard) */}
        {view === 'remote' && (hasRemoteVisual || showUiTargets) && !isScreenOff && (
          <div
            ref={gestureSurfaceRef}
            tabIndex={0}
            onPointerDown={handlePointerDown}
            onPointerMove={handlePointerMove}
            onPointerUp={handlePointerUp}
            onPointerCancel={handlePointerCancel}
            onContextMenu={handleRemoteContextMenu}
            onWheel={handleWheelScroll}
            onKeyDown={handleRemoteSurfaceKeyDown}
            onPaste={handleRemotePaste}
            className={`absolute inset-0 z-10 touch-none select-none focus:outline-none ${
              pointerMode === 'laser'
                ? 'cursor-cell'
                : pointerMode === 'hold_drag'
                  ? 'cursor-grab'
                  : pointerMode === 'trackpad'
                    ? 'cursor-none'
                    : 'cursor-crosshair'
            }`}
            title="Clic · Alt+Clic (Double-tap) · Shift+Glisser (Maintenir & déplacer) · Clic droit (Retour) · Molette / Ctrl+Molette (Zoom) · Clavier direct & Ctrl+A/C/X/V"
          >
            {/* Multi-Point Curved Path / Hold-Drag SVG Preview */}
            {pathPreview && pathPreview.pointsPct.length >= 2 && (
              <svg className="pointer-events-none absolute inset-0 h-full w-full">
                <polyline
                  points={pathPreview.pointsPct.map((p) => `${p[0]}%,${p[1]}%`).join(' ')}
                  fill="none"
                  stroke={pathPreview.holdDrag ? '#f59e0b' : '#38bdf8'}
                  strokeWidth="3.5"
                  strokeDasharray={pathPreview.holdDrag ? '4 4' : '6 4'}
                  strokeLinecap="round"
                  strokeLinejoin="round"
                />
                <circle
                  cx={`${pathPreview.pointsPct[pathPreview.pointsPct.length - 1][0]}%`}
                  cy={`${pathPreview.pointsPct[pathPreview.pointsPct.length - 1][1]}%`}
                  r="7"
                  fill={pathPreview.holdDrag ? 'rgba(245,158,11,0.35)' : 'rgba(56,189,248,0.35)'}
                  stroke={pathPreview.holdDrag ? '#f59e0b' : '#38bdf8'}
                  strokeWidth="2"
                />
              </svg>
            )}

            {/* Precision Virtual Trackpad Cursor */}
            {pointerMode === 'trackpad' && (
              <div
                style={{
                  left: `${trackpadCursor.x * 100}%`,
                  top: `${trackpadCursor.y * 100}%`,
                }}
                className="pointer-events-none absolute z-20 -translate-x-1/2 -translate-y-1/2"
              >
                <div className="flex h-7 w-7 items-center justify-center rounded-full border-2 border-cyan-400 bg-cyan-500/25 shadow-lg">
                  <span className="h-1.5 w-1.5 rounded-full bg-white" />
                </div>
              </div>
            )}

            {/* Animated Tap / Swipe / Double / Laser Ripples */}
            {ripples.map((r) => (
              <span
                key={r.id}
                style={{ left: `${r.xPct}%`, top: `${r.yPct}%` }}
                className={`pointer-events-none absolute -translate-x-1/2 -translate-y-1/2 rounded-full border-2 ${
                  r.kind === 'swipe'
                    ? 'h-8 w-8 animate-ping border-emerald-400 bg-emerald-400/25'
                    : r.kind === 'long'
                      ? 'h-10 w-10 animate-ping border-amber-400 bg-amber-400/25'
                      : r.kind === 'laser'
                        ? 'h-12 w-12 animate-ping border-cyan-400 bg-cyan-400/35'
                        : r.kind === 'double'
                          ? 'h-9 w-9 animate-ping border-violet-400 bg-violet-400/30'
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
              Réveillez l’écran pour prendre la main au tactile (en Mode Rideau discret ou normal).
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
        {view === 'remote' && !hasRemoteVisual && !isScreenOff && !showUiTargets && (
          <div className="absolute inset-0 flex flex-col items-center justify-center p-5 text-center">
            <Hand className="h-8 w-8 text-blue-400" />
            <div className="mt-2 text-sm font-semibold text-white sc-solid-white">
              Télécommande Écran Pro MAX
            </div>
            <p className="mt-1 max-w-xs text-[11px] leading-relaxed text-gray-400">
              Flux push P2P, plein écran, maintien+glisser, curseur précision, zoom 2 doigts / Ctrl+Molette, Cibles UI et déverrouillage PIN ou Schéma.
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

      {/* ==================== SUB-VIEW A: CAMERA & TALKIE CONTROLS ==================== */}
      {view === 'camera' && !cockpitFullscreen && (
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

      {/* ==================== SUB-VIEW B: HARDWARE DOCK, KEYBOARD, LAUNCHER & PRO MAX TOOLS ==================== */}
      {view === 'remote' && (
        <div
          className={
            cockpitFullscreen
              ? 'max-h-[42vh] space-y-2.5 overflow-y-auto border-t border-white/10 bg-slate-950/95 px-3 py-2.5 pb-[max(0.65rem,env(safe-area-inset-bottom))] backdrop-blur'
              : 'sc-card space-y-3 p-3.5'
          }
        >
          {/* Primary 7-Key Hardware Dock */}
          <div className="grid grid-cols-7 gap-1.5">
            {[
              { action: 'back' as const, label: 'Retour', Icon: ArrowLeft },
              { action: 'home' as const, label: 'Accueil', Icon: Home },
              { action: 'recents' as const, label: 'Récents', Icon: Square },
              { action: 'notifications' as const, label: 'Notifs', Icon: Bell },
            ].map(({ action, label, Icon }) => (
              <button
                key={action}
                type="button"
                disabled={!onSendRemoteControl}
                onClick={() => void runRemoteAction(action)}
                className={`flex flex-col items-center justify-center gap-0.5 rounded-xl border py-2 text-[10px] font-semibold transition active:scale-95 ${
                  cockpitFullscreen
                    ? 'border-white/10 bg-white/10 text-white hover:bg-white/15'
                    : 'border-gray-200 bg-gray-50 text-gray-800 hover:bg-gray-100 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200'
                }`}
              >
                <Icon className="h-4 w-4" />
                <span className="truncate">{label}</span>
              </button>
            ))}

            <button
              type="button"
              onClick={() => {
                setShowTextBar((v) => !v);
                setShowAppLauncher(false);
              }}
              className={`flex flex-col items-center justify-center gap-0.5 rounded-xl border py-2 text-[10px] font-semibold transition active:scale-95 ${
                showTextBar
                  ? 'border-blue-600 bg-blue-600 text-white sc-solid-white'
                  : cockpitFullscreen
                    ? 'border-white/10 bg-white/10 text-white hover:bg-white/15'
                    : 'border-gray-200 bg-gray-50 text-gray-800 hover:bg-gray-100 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200'
              }`}
            >
              <Type className="h-4 w-4" />
              <span className="truncate">Clavier</span>
            </button>

            <button
              type="button"
              onClick={() => {
                setShowAppLauncher((v) => !v);
                setShowTextBar(false);
              }}
              className={`flex flex-col items-center justify-center gap-0.5 rounded-xl border py-2 text-[10px] font-semibold transition active:scale-95 ${
                showAppLauncher
                  ? 'border-blue-600 bg-blue-600 text-white sc-solid-white'
                  : cockpitFullscreen
                    ? 'border-white/10 bg-white/10 text-white hover:bg-white/15'
                    : 'border-gray-200 bg-gray-50 text-gray-800 hover:bg-gray-100 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200'
              }`}
            >
              <AppWindow className="h-4 w-4" />
              <span className="truncate">Applis</span>
            </button>

            <button
              type="button"
              disabled={!onSendRemoteControl}
              onClick={() => void runRemoteAction('lock')}
              className="flex flex-col items-center justify-center gap-0.5 rounded-xl border border-rose-500/40 bg-rose-600/15 py-2 text-[10px] font-semibold text-rose-500 transition hover:bg-rose-600/25 active:scale-95 dark:text-rose-300"
            >
              <Lock className="h-4 w-4" />
              <span className="truncate">Verrou</span>
            </button>
          </div>

          {/* Remote Keyboard Pro Bar (Text + Enter + Backspace + Select All + Copy/Cut/Paste + Tab + Clear) */}
          {showTextBar && (
            <div className="space-y-2 border-t border-gray-200/40 pt-2.5 dark:border-white/10">
              <form onSubmit={(e) => void handleSendText(e)} className="flex items-center gap-1.5">
                <input
                  type="text"
                  maxLength={320}
                  value={remoteText}
                  onChange={(e) => setRemoteText(e.target.value)}
                  placeholder="Texte à saisir dans le champ actif…"
                  className="sc-input min-w-0 flex-1 text-gray-900 dark:text-white"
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
                {[
                  { action: 'key_enter' as const, label: 'Entrée', Icon: CornerDownLeft },
                  { action: 'key_backspace' as const, label: 'Effacer', Icon: Delete },
                  { action: 'key_select_all' as const, label: 'Tout sél.', Icon: Sparkles },
                  { action: 'key_copy' as const, label: 'Copier', Icon: Copy },
                  { action: 'key_cut' as const, label: 'Couper', Icon: Scissors },
                  { action: 'key_paste' as const, label: 'Coller', Icon: Clipboard },
                  { action: 'key_tab' as const, label: 'Suivant', Icon: ArrowRight },
                  { action: 'key_clear' as const, label: 'Vider', Icon: X },
                ].map(({ action, label, Icon }) => (
                  <button
                    key={action}
                    type="button"
                    onClick={() => void runRemoteAction(action)}
                    className={`inline-flex items-center gap-1 rounded-lg border px-2 py-1 text-[11px] font-semibold transition ${
                      cockpitFullscreen
                        ? 'border-white/15 bg-white/10 text-gray-200 hover:bg-white/15'
                        : 'border-gray-200 bg-gray-50 text-gray-700 hover:bg-gray-100 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200'
                    }`}
                  >
                    <Icon className="h-3 w-3" />
                    <span>{label}</span>
                  </button>
                ))}
              </div>
            </div>
          )}

          {/* Quick Remote App Launcher */}
          {showAppLauncher && (
            <div className="space-y-2 border-t border-gray-200/40 pt-2.5 dark:border-white/10">
              <div className="relative">
                <Search className="pointer-events-none absolute left-3 top-1/2 h-3.5 w-3.5 -translate-y-1/2 text-gray-400" />
                <input
                  type="text"
                  value={appSearch}
                  onChange={(e) => setAppSearch(e.target.value)}
                  placeholder="Lancer une application installée sur l’appareil…"
                  className="sc-input w-full pl-8 text-gray-900 dark:text-white"
                />
              </div>
              {filteredApps.length === 0 ? (
                <div className="py-2 text-center text-[11px] text-gray-400">
                  Aucune application trouvée (actualisez l’onglet Règles/Applis si besoin).
                </div>
              ) : (
                <div className="grid max-h-40 grid-cols-2 gap-1.5 overflow-y-auto sm:grid-cols-3">
                  {filteredApps.map((app) => (
                    <button
                      key={app.packageName}
                      type="button"
                      onClick={() => {
                        void runRemoteAction('launch_app', { packageName: app.packageName });
                        setShowAppLauncher(false);
                      }}
                      className={`flex items-center gap-1.5 truncate rounded-xl border px-2.5 py-1.5 text-left text-[11px] font-semibold transition ${
                        cockpitFullscreen
                          ? 'border-white/10 bg-white/10 text-white hover:bg-blue-600/40'
                          : 'border-gray-200 bg-gray-50 text-gray-800 hover:bg-blue-50 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200'
                      }`}
                      title={app.packageName}
                    >
                      <Smartphone className="h-3.5 w-3.5 shrink-0 text-blue-500" />
                      <span className="truncate">{app.appName}</span>
                    </button>
                  ))}
                </div>
              )}
            </div>
          )}

          {/* Collapsible Pro MAX Tools Drawer */}
          {showToolsDrawer && (
            <div className="space-y-3 border-t border-gray-200/40 pt-3 dark:border-white/10">
              {/* Directional Quick Swipes (D-Pad / Edge Swipes) */}
              <div className="grid grid-cols-4 gap-1.5">
                <button
                  type="button"
                  onClick={() =>
                    void runRemoteAction('swipe', { x: 0.5, y: 0.78, x2: 0.5, y2: 0.22, durationMs: 220 })
                  }
                  className={`inline-flex items-center justify-center gap-1 rounded-xl border py-1.5 text-[11px] font-semibold ${
                    cockpitFullscreen
                      ? 'border-white/15 bg-white/10 text-white'
                      : 'border-gray-200 bg-gray-50 text-gray-800 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200'
                  }`}
                >
                  <ArrowUp className="h-3.5 w-3.5 text-blue-500" />
                  <span>Glisser ↑</span>
                </button>
                <button
                  type="button"
                  onClick={() =>
                    void runRemoteAction('swipe', { x: 0.5, y: 0.22, x2: 0.5, y2: 0.78, durationMs: 220 })
                  }
                  className={`inline-flex items-center justify-center gap-1 rounded-xl border py-1.5 text-[11px] font-semibold ${
                    cockpitFullscreen
                      ? 'border-white/15 bg-white/10 text-white'
                      : 'border-gray-200 bg-gray-50 text-gray-800 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200'
                  }`}
                >
                  <ArrowDown className="h-3.5 w-3.5 text-blue-500" />
                  <span>Glisser ↓</span>
                </button>
                <button
                  type="button"
                  onClick={() =>
                    void runRemoteAction('swipe', { x: 0.85, y: 0.5, x2: 0.15, y2: 0.5, durationMs: 220 })
                  }
                  className={`inline-flex items-center justify-center gap-1 rounded-xl border py-1.5 text-[11px] font-semibold ${
                    cockpitFullscreen
                      ? 'border-white/15 bg-white/10 text-white'
                      : 'border-gray-200 bg-gray-50 text-gray-800 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200'
                  }`}
                >
                  <ArrowLeft className="h-3.5 w-3.5 text-blue-500" />
                  <span>Page →</span>
                </button>
                <button
                  type="button"
                  onClick={() =>
                    void runRemoteAction('swipe', { x: 0.15, y: 0.5, x2: 0.85, y2: 0.5, durationMs: 220 })
                  }
                  className={`inline-flex items-center justify-center gap-1 rounded-xl border py-1.5 text-[11px] font-semibold ${
                    cockpitFullscreen
                      ? 'border-white/15 bg-white/10 text-white'
                      : 'border-gray-200 bg-gray-50 text-gray-800 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200'
                  }`}
                >
                  <ArrowRight className="h-3.5 w-3.5 text-blue-500" />
                  <span>Page ←</span>
                </button>
              </div>

              {/* System & Advanced Gestures Grid */}
              <div className="grid grid-cols-2 gap-1.5 sm:grid-cols-4">
                <button
                  type="button"
                  onClick={() => void runRemoteAction('swipe_unlock')}
                  className={`inline-flex items-center justify-center gap-1.5 rounded-xl border py-2 text-[11px] font-semibold ${
                    cockpitFullscreen
                      ? 'border-white/15 bg-white/10 text-white'
                      : 'border-gray-200 bg-gray-50 text-gray-800 hover:bg-gray-100 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200'
                  }`}
                >
                  <Unlock className="h-3.5 w-3.5 text-blue-500" />
                  <span>Glisser déverr.</span>
                </button>
                <button
                  type="button"
                  onClick={() => void runRemoteAction('quick_settings')}
                  className={`inline-flex items-center justify-center gap-1.5 rounded-xl border py-2 text-[11px] font-semibold ${
                    cockpitFullscreen
                      ? 'border-white/15 bg-white/10 text-white'
                      : 'border-gray-200 bg-gray-50 text-gray-800 hover:bg-gray-100 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200'
                  }`}
                >
                  <SlidersHorizontal className="h-3.5 w-3.5 text-slate-400" />
                  <span>Param. rapides</span>
                </button>
                <button
                  type="button"
                  onClick={() => void runRemoteAction('pinch_out', { x: 0.5, y: 0.5, scale: 0.34 })}
                  className={`inline-flex items-center justify-center gap-1.5 rounded-xl border py-2 text-[11px] font-semibold ${
                    cockpitFullscreen
                      ? 'border-white/15 bg-white/10 text-white'
                      : 'border-gray-200 bg-gray-50 text-gray-800 hover:bg-gray-100 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200'
                  }`}
                >
                  <ZoomIn className="h-3.5 w-3.5 text-emerald-500" />
                  <span>Zoom +</span>
                </button>
                <button
                  type="button"
                  onClick={() => void runRemoteAction('pinch_in', { x: 0.5, y: 0.5, scale: 0.34 })}
                  className={`inline-flex items-center justify-center gap-1.5 rounded-xl border py-2 text-[11px] font-semibold ${
                    cockpitFullscreen
                      ? 'border-white/15 bg-white/10 text-white'
                      : 'border-gray-200 bg-gray-50 text-gray-800 hover:bg-gray-100 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200'
                  }`}
                >
                  <ZoomOut className="h-3.5 w-3.5 text-amber-500" />
                  <span>Zoom −</span>
                </button>

                <button
                  type="button"
                  onClick={() => void runRemoteAction('dismiss_shade')}
                  className={`inline-flex items-center justify-center gap-1.5 rounded-xl border py-2 text-[11px] font-semibold ${
                    cockpitFullscreen
                      ? 'border-white/15 bg-white/10 text-white'
                      : 'border-gray-200 bg-gray-50 text-gray-800 hover:bg-gray-100 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200'
                  }`}
                >
                  <ChevronUp className="h-3.5 w-3.5 text-slate-400" />
                  <span>Fermer volet</span>
                </button>
                <button
                  type="button"
                  onClick={() => void runRemoteAction('split_screen')}
                  className={`inline-flex items-center justify-center gap-1.5 rounded-xl border py-2 text-[11px] font-semibold ${
                    cockpitFullscreen
                      ? 'border-white/15 bg-white/10 text-white'
                      : 'border-gray-200 bg-gray-50 text-gray-800 hover:bg-gray-100 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200'
                  }`}
                >
                  <Columns2 className="h-3.5 w-3.5 text-indigo-400" />
                  <span>Écran scindé</span>
                </button>
                <button
                  type="button"
                  onClick={() => void runRemoteAction('take_system_screenshot')}
                  className={`inline-flex items-center justify-center gap-1.5 rounded-xl border py-2 text-[11px] font-semibold ${
                    cockpitFullscreen
                      ? 'border-white/15 bg-white/10 text-white'
                      : 'border-gray-200 bg-gray-50 text-gray-800 hover:bg-gray-100 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200'
                  }`}
                >
                  <Camera className="h-3.5 w-3.5 text-emerald-500" />
                  <span>Capture tél.</span>
                </button>
                <button
                  type="button"
                  onClick={() => void runRemoteAction('power_dialog')}
                  className={`inline-flex items-center justify-center gap-1.5 rounded-xl border py-2 text-[11px] font-semibold ${
                    cockpitFullscreen
                      ? 'border-white/15 bg-white/10 text-white'
                      : 'border-gray-200 bg-gray-50 text-gray-800 hover:bg-gray-100 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200'
                  }`}
                >
                  <Power className="h-3.5 w-3.5 text-rose-500" />
                  <span>Menu Power</span>
                </button>
              </div>

              {/* Brightness Slider + Rotation Lock */}
              <div className="grid grid-cols-1 gap-2 sm:grid-cols-2">
                <div
                  className={`flex items-center gap-2 rounded-xl border px-3 py-2 ${
                    cockpitFullscreen
                      ? 'border-white/10 bg-white/5'
                      : 'border-gray-200 bg-gray-50 dark:border-white/10 dark:bg-white/[0.03]'
                  }`}
                >
                  <Sun className="h-3.5 w-3.5 shrink-0 text-amber-500" />
                  <input
                    type="range"
                    min={1}
                    max={100}
                    value={brightnessVal}
                    onChange={(e) => setBrightnessVal(Number(e.target.value))}
                    onPointerUp={() =>
                      void runRemoteAction('set_brightness', { value: brightnessVal })
                    }
                    className="h-1.5 flex-1 accent-amber-500"
                    aria-label="Luminosité écran"
                  />
                  <span className="sc-tabular w-9 text-right text-[11px] font-semibold">
                    {brightnessVal}%
                  </span>
                </div>

                <div
                  className={`flex items-center justify-between gap-1.5 rounded-xl border px-2.5 py-1.5 ${
                    cockpitFullscreen
                      ? 'border-white/10 bg-white/5'
                      : 'border-gray-200 bg-gray-50 dark:border-white/10 dark:bg-white/[0.03]'
                  }`}
                >
                  <span className="inline-flex items-center gap-1 text-[11px] font-semibold">
                    <RotateCw className="h-3.5 w-3.5 text-blue-500" />
                    <span>Rotation</span>
                  </span>
                  <div className="inline-grid grid-cols-3 gap-0.5">
                    {(
                      [
                        { id: 'auto', label: 'Auto' },
                        { id: 'portrait', label: 'Port.' },
                        { id: 'landscape', label: 'Pays.' },
                      ] as const
                    ).map((r) => (
                      <button
                        key={r.id}
                        type="button"
                        onClick={() => void handleChangeRotation(r.id)}
                        className={`rounded-md px-2 py-1 text-[10px] font-semibold transition ${
                          rotationMode === r.id
                            ? 'bg-blue-600 text-white sc-solid-white'
                            : 'text-gray-500 hover:text-gray-800 dark:text-gray-300'
                        }`}
                      >
                        {r.label}
                      </button>
                    ))}
                  </div>
                </div>
              </div>

              {/* Media & Volume Quick Bar */}
              <div className="grid grid-cols-6 gap-1.5">
                {[
                  { action: 'media_prev' as const, title: 'Piste précédente', Icon: SkipBack },
                  { action: 'media_play_pause' as const, title: 'Lecture / Pause', Icon: Play },
                  { action: 'media_next' as const, title: 'Piste suivante', Icon: SkipForward },
                  { action: 'volume_down' as const, title: 'Baisser volume', Icon: Volume1 },
                  { action: 'volume_up' as const, title: 'Monter volume', Icon: Volume2 },
                ].map(({ action, title, Icon }) => (
                  <button
                    key={action}
                    type="button"
                    onClick={() => void runRemoteAction(action)}
                    className={`flex items-center justify-center rounded-xl border py-2 ${
                      cockpitFullscreen
                        ? 'border-white/15 bg-white/10 text-white'
                        : 'border-gray-200 bg-gray-50 text-gray-700 hover:bg-gray-100 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200'
                    }`}
                    title={title}
                  >
                    <Icon className="h-3.5 w-3.5" />
                  </button>
                ))}
                <button
                  type="button"
                  onClick={() => void runRemoteAction('volume_mute')}
                  className="flex items-center justify-center rounded-xl border border-rose-500/30 bg-rose-500/15 py-2 text-rose-500 hover:bg-rose-500/25 dark:text-rose-300"
                  title="Tout couper (Muet)"
                >
                  <VolumeX className="h-3.5 w-3.5" />
                </button>
              </div>

              {/* Bidirectional Clipboard + Live Preview */}
              <div className="space-y-1.5">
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
                    className="sc-input min-w-0 flex-1 text-gray-900 dark:text-white"
                  />
                  <button
                    type="submit"
                    disabled={!clipInput.trim()}
                    className="inline-flex shrink-0 items-center gap-1 rounded-xl bg-slate-900 px-3 py-2 text-[11px] font-semibold text-white sc-solid-white disabled:opacity-40 dark:bg-blue-600"
                  >
                    <Clipboard className="h-3.5 w-3.5" />
                    <span>Envoyer</span>
                  </button>
                  <button
                    type="button"
                    onClick={() => void runRemoteAction('get_clipboard')}
                    className={`shrink-0 rounded-xl border px-2.5 py-2 text-[11px] font-semibold ${
                      cockpitFullscreen
                        ? 'border-white/15 bg-white/10 text-white'
                        : 'border-gray-200 bg-white text-gray-700 hover:bg-gray-50 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200'
                    }`}
                    title="Lire le presse-papiers du téléphone"
                  >
                    Lire
                  </button>
                </form>

                {remoteClipboard?.text && (
                  <div className="flex items-center justify-between gap-2 rounded-xl border border-blue-200/70 bg-blue-50/70 px-3 py-1.5 text-[11px] text-blue-900 dark:border-blue-500/30 dark:bg-blue-500/10 dark:text-blue-200">
                    <span className="min-w-0 truncate font-mono">{remoteClipboard.text}</span>
                    <button
                      type="button"
                      onClick={() => {
                        void navigator.clipboard?.writeText(remoteClipboard.text).then(() => {
                          setClipCopiedLocal(true);
                          window.setTimeout(() => setClipCopiedLocal(false), 1800);
                        });
                      }}
                      className="inline-flex shrink-0 items-center gap-1 rounded-lg bg-blue-600 px-2 py-1 text-[10px] font-bold text-white sc-solid-white"
                    >
                      {clipCopiedLocal ? <Check className="h-3 w-3" /> : <Copy className="h-3 w-3" />}
                      <span>{clipCopiedLocal ? 'Copié' : 'Copier ici'}</span>
                    </button>
                  </div>
                )}
              </div>

              {/* Open URL on Remote Phone */}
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
                  className="sc-input min-w-0 flex-1 text-gray-900 dark:text-white"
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

          {!cockpitFullscreen && (
            <div className="flex flex-wrap items-center justify-between gap-1 text-[10px] text-gray-500 dark:text-gray-400">
              <span className="inline-flex items-center gap-1">
                <Circle className="h-2 w-2 fill-blue-500 text-blue-500" />
                Clic · Alt+Clic (2×) · Shift+Glisser (Déplacer) · Ctrl+Molette (Zoom) · Clavier & Ctrl+A/C/X/V
              </span>
              {remoteFrame?.width && remoteFrame?.height ? (
                <span className="sc-tabular font-mono">
                  {remoteFrame.width}×{remoteFrame.height}
                </span>
              ) : null}
            </div>
          )}
        </div>
      )}
    </div>
  );
};
