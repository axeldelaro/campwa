import {
  computeDtlsMediaSas,
  computeEcdhSharedSecret,
  computeHelloAckProof,
  computeHelloWakeProof,
  computeSas,
  constantTimeEqualHex,
  deriveBootstrapKeys,
  deriveFastSessionKey,
  extractSdpFingerprint,
  generateEphemeralEcdh,
  normalizePairingCode,
  randomHex,
  type EphemeralEcdhPair,
} from '../crypto/cryptoEngine';
import type {
  ActiveAccessGrant,
  AuthErrMsg,
  CameraFacingMode,
  CmdRemoteControlMsg,
  DataControlResultMsg,
  DataDeviceInfoMsg,
  DataDrivingReportMsg,
  DataGalleryMsg,
  DataGalleryPhotoMsg,
  DataInsightsMsg,
  DataLocationHistoryMsg,
  DataLocationMsg,
  DataQuarantineListMsg,
  DataRecordingFileMsg,
  DataRecordingsMsg,
  DataRemoteClipboardMsg,
  DataRemoteScreenFrameMsg,
  DataRemoteUiTreeMsg,
  DataScreenTimeMsg,
  DataSocialMessagesMsg,
  DataSocialThreadsMsg,
  DataSystemStatusMsg,
  DataTimelineImageMsg,
  DataTimelineMsg,
  DerivedBootstrapKeys,
  DeviceTelemetry,
  FamilyChatMessageItem,
  GpsTrackingMode,
  GpsTrackPoint,
  HelloAckMsg,
  IceCandidateMsg,
  KidsloxScheduleItem,
  LocationHistoryBundle,
  MediaSourceMode,
  PortalOperationalState,
  PortalStatusMsg,
  SdpOfferMsg,
  SignalMessage,
  SnapshotItem,
  StreamQualityPreset,
  StreamRealtimeStats,
  StreamStateMsg,
} from '../types/sentinel';
import {
  buildIceServers,
  findPairedDeviceByCode,
  getOrCreateControllerTokenId,
  savePairedDevice,
} from './deviceVault';
import {
  enqueueOfflineCommand,
  loadOfflineQueue,
  removeOfflineCommand,
} from './offlineCommandQueue';
import {
  EncryptedSignalingChannel,
  forceReconnectSignalingPool,
  type BrokerHealth,
} from './signalingService';

export interface ControllerCallbacks {
  onStateChange: (state: PortalOperationalState) => void;
  onBrokerHealth: (connected: boolean, brokers: BrokerHealth[]) => void;
  onTelemetry: (telemetry: DeviceTelemetry) => void;
  onAuthSuccess: (info: {
    deviceName: string;
    deviceId: string;
    sasCode: string;
    sasSymbols: string;
    accessGrant: ActiveAccessGrant;
  }) => void;
  onAuthError: (err: AuthErrMsg) => void;
  onRemoteStream: (stream: MediaStream | null) => void;
  onStatsUpdate: (stats: StreamRealtimeStats | null) => void;
  onLocationData?: (data: DataLocationMsg) => void;
  onLocationHistoryData?: (data: LocationHistoryBundle) => void;
  onDeviceInfoData?: (data: DataDeviceInfoMsg) => void;
  onScreenTimeData?: (data: DataScreenTimeMsg) => void;
  onControlResult?: (data: DataControlResultMsg) => void;
  onGalleryData?: (data: DataGalleryMsg) => void;
  onQuarantineListData?: (data: DataQuarantineListMsg) => void;
  onGalleryPhotoData?: (info: {
    mediaId: string;
    base64?: string;
    mimeType?: string;
    error?: string;
  }) => void;
  onRemoteScreenFrameData?: (data: DataRemoteScreenFrameMsg) => void;
  onRemoteUiTreeData?: (data: DataRemoteUiTreeMsg) => void;
  onRemoteClipboardData?: (data: DataRemoteClipboardMsg) => void;
  onFamilyChatData?: (messages: FamilyChatMessageItem[]) => void;
  onP2pStateChange?: (open: boolean) => void;
  onRecordingsData?: (data: DataRecordingsMsg) => void;
  onRecordingFileProgress?: (info: { recordingId: string; received: number; total: number }) => void;
  onRecordingFileData?: (info: {
    recordingId: string;
    mimeType: string;
    base64?: string;
    error?: string;
  }) => void;
  onSystemStatusData?: (data: DataSystemStatusMsg) => void;
  onSocialThreadsData?: (data: DataSocialThreadsMsg) => void;
  onSocialMessagesData?: (data: DataSocialMessagesMsg) => void;
  onInsightsData?: (data: DataInsightsMsg) => void;
  onTimelineData?: (data: DataTimelineMsg) => void;
  onTimelineImageData?: (info: { captureId: string; base64?: string; error?: string }) => void;
  onDrivingReportData?: (data: DataDrivingReportMsg) => void;
  onStreamError?: (message: string) => void;
  onTalkieStateChange?: (active: boolean) => void;
  onTalkieLevel?: (level: number) => void;
  onOfflineQueueChange?: (count: number) => void;
}

export class SentinelWebRtcController {
  private readonly callbacks: ControllerCallbacks;
  private signaling: EncryptedSignalingChannel | null = null;
  private bootstrapKeys: DerivedBootstrapKeys | null = null;
  private pc: RTCPeerConnection | null = null;
  private remoteStream: MediaStream | null = null;

  // One-Way Walkie-Talkie (Web -> Phone Loudspeaker) state
  private talkieActive = false;
  private allowIntercomGranted = true;
  private startedIntercomOnlySession = false;
  private talkieAudioSender: RTCRtpSender | null = null;
  private localMicStream: MediaStream | null = null;
  private silentAudioCtx: AudioContext | null = null;
  private silentAudioTrack: MediaStreamTrack | null = null;
  private vuAudioCtx: AudioContext | null = null;
  private vuRafId: number | null = null;

  private pairingCode = '';
  private tokenId = '';
  private activeSessionId = '';
  private authenticated = false;

  private desiredStreaming = false;
  private desiredMediaMode: MediaSourceMode = 'camera';
  private desiredFacing: CameraFacingMode = 'front';
  private desiredAudio = false;
  private desiredQuality: StreamQualityPreset = 'hd';

  private localSdpFingerprint = '';
  private remoteSdpFingerprint = '';
  private pendingCandidates: IceCandidateMsg[] = [];
  private ecdhPairsByNonce = new Map<string, EphemeralEcdhPair>();
  private pendingHello: {
    clientNonce: string;
    ecdhPair: EphemeralEcdhPair | null;
    proofHex: string;
    sessionId: string;
    createdAt: number;
  } | null = null;
  private lastHelloSentMs = 0;
  private lastResyncRequestMs = 0;
  private lastDeviceActivityMs = 0;
  private ecdhCleanupTimer: number | null = null;
  private retryTick = 0;
  private historyReassembly = new Map<
    string,
    {
      totalChunks: number;
      chunks: Map<number, GpsTrackPoint[]>;
      rawPointCount: number;
      totalDistanceMeters: number;
      maxSpeedKmh: number;
      stopsCount: number;
      trackerState: LocationHistoryBundle['trackerState'];
      trackingMode: LocationHistoryBundle['trackingMode'];
      error?: string;
    }
  >();

  private photoReassembly = new Map<
    string,
    { mediaId: string; mimeType?: string; totalChunks: number; chunks: Map<number, string> }
  >();

  private p2pChannel: RTCDataChannel | null = null;
  private lastP2pAttemptMs = 0;
  private p2pReassembly = new Map<string, { total: number; parts: Array<string | undefined> }>();
  private p2pBinaryReassembly = new Map<
    string,
    {
      kind: string;
      requestId: string;
      itemId: string;
      mimeType: string;
      total: number;
      received: number;
      parts: Array<Uint8Array<ArrayBuffer> | undefined>;
      meta?: {
        w?: number;
        h?: number;
        sz?: number;
        tm?: boolean;
        cd?: boolean;
        si?: boolean;
        kl?: boolean;
        ka?: boolean;
        br?: number;
        rot?: 'auto' | 'portrait' | 'landscape';
        app?: string;
        pkg?: string;
      };
    }
  >();

  private recordingReassembly = new Map<
    string,
    { recordingId: string; mimeType: string; totalChunks: number; chunks: Map<number, string> }
  >();

  private timelineImageReassembly = new Map<
    string,
    { captureId: string; totalChunks: number; chunks: Map<number, string> }
  >();

  private statsTimer: number | null = null;
  private retryTimer: number | null = null;
  private streamRecoverTimer: number | null = null;
  private lastBytesReceived = 0;
  private lastStatsTimestamp = 0;
  private stalledVideoSeconds = 0;
  private transientRetryCount = 0;
  private visibilityListener: (() => void) | null = null;

  constructor(callbacks: ControllerCallbacks) {
    this.callbacks = callbacks;
  }

  public async connectToPortal(rawCode: string, autoStartCamera = true): Promise<void> {
    this.disconnect();

    const code = normalizePairingCode(rawCode);
    if (code.length !== 6) {
      throw new Error('Code à 6 caractères requis.');
    }

    this.pairingCode = code;
    this.tokenId = getOrCreateControllerTokenId();
    this.authenticated = false;
    this.desiredStreaming = autoStartCamera;
    this.desiredMediaMode = 'camera';
    this.transientRetryCount = 0;
    this.stalledVideoSeconds = 0;
    this.pendingHello = null;
    this.lastHelloSentMs = 0;
    this.lastResyncRequestMs = 0;
    this.lastDeviceActivityMs = 0;
    this.retryTick = 0;

    if (typeof document !== 'undefined' && !this.visibilityListener) {
      this.visibilityListener = () => {
        if (document.visibilityState === 'visible') {
          forceReconnectSignalingPool(15_000);
          if (!this.authenticated) {
            void this.sendHelloWake(false);
          } else if (this.signaling) {
            const silentMs =
              this.lastDeviceActivityMs > 0 ? Date.now() - this.lastDeviceActivityMs : 0;
            if (silentMs > 20_000) {
              this.reAuthenticateSilently();
            } else {
              void this.signaling.send(
                {
                  type: 'PING_STATUS',
                  controllerId: this.signaling.getSenderId(),
                  tokenId: this.tokenId,
                  ts: Date.now(),
                },
                'boot'
              );
            }
            if (this.desiredStreaming && this.desiredMediaMode === 'camera') {
              if (!this.pc || this.pc.connectionState !== 'connected') {
                void this.startCameraStream(
                  this.desiredFacing,
                  this.desiredAudio,
                  this.desiredQuality,
                  'camera'
                );
              }
            }
          }
        }
      };
      document.addEventListener('visibilitychange', this.visibilityListener);
    }

    this.callbacks.onStateChange('connecting');

    const keys = await deriveBootstrapKeys(code);
    this.bootstrapKeys = keys;

    if (autoStartCamera) {
      this.activeSessionId = randomHex(10);
      this.pendingCandidates = [];
      this.setupPeerConnection(this.activeSessionId);
    }

    this.signaling = new EncryptedSignalingChannel({
      role: 'controller',
      topicId: keys.topicId,
      bootstrapEncKey: keys.bootstrapEncKey,
      onMessage: (msg, mode) => {
        void this.handleSignalMessage(msg, mode);
      },
      onSubscribedReady: () => {
        if (!this.authenticated) {
          void this.sendHelloWake(false);
        } else {
          // Broker reconnected while authenticated -> confirm device session key is still alive
          void this.signaling?.send(
            {
              type: 'PING_STATUS',
              controllerId: this.signaling.getSenderId(),
              tokenId: this.tokenId,
              ts: Date.now(),
            },
            'boot'
          );
        }
      },
      onConnectionChange: (connected, brokers) => {
        this.callbacks.onBrokerHealth(connected, brokers);
      },
      onSessionDecryptFail: () => {
        this.reAuthenticateSilently();
      },
    });

    this.signaling.start();

    this.retryTimer = window.setInterval(() => {
      if (!this.signaling || !this.signaling.isSubscribedAndReady()) return;
      this.retryTick += 1;

      if (!this.authenticated) {
        void this.sendHelloWake(false);
      } else {
        const now = Date.now();
        if (this.lastDeviceActivityMs > 0 && now - this.lastDeviceActivityMs > 28_000) {
          // Child device may have restarted its service or switched networks -> silent 1-RTT re-auth
          this.reAuthenticateSilently();
        } else if (this.retryTick % 2 === 0) {
          void this.signaling.send(
            {
              type: 'PING_STATUS',
              controllerId: this.signaling.getSenderId(),
              tokenId: this.tokenId,
              ts: now,
            },
            'boot'
          );
        }
      }
    }, 2000);
  }

  public nudgeReconnect(): void {
    forceReconnectSignalingPool(8_000);
    if (!this.signaling || !this.bootstrapKeys) return;
    if (!this.authenticated) {
      void this.sendHelloWake(true);
    } else {
      this.reAuthenticateSilently();
    }
  }

  private reAuthenticateSilently(): void {
    const now = Date.now();
    if (!this.signaling || !this.bootstrapKeys) return;
    if (now - this.lastResyncRequestMs < 2_200) return;
    this.lastResyncRequestMs = now;
    this.pendingHello = null;
    void this.sendHelloWake(true, true);
  }

  private async sendHelloWake(forceFresh = false, allowWhenAuthenticated = false): Promise<void> {
    if (!this.signaling || !this.bootstrapKeys) return;
    if (this.authenticated && !allowWhenAuthenticated) return;

    const now = Date.now();
    if (!forceFresh && now - this.lastHelloSentMs < 850) {
      return;
    }
    this.lastHelloSentMs = now;

    if (this.desiredStreaming && !this.pc) {
      this.activeSessionId = randomHex(10);
      this.pendingCandidates = [];
      this.setupPeerConnection(this.activeSessionId);
    }

    // Reuse the exact same pending (clientNonce, ecdhPair, proofHex, sessionId) across dual-broker
    // subscriptions & quick retries (15s window) so parallel brokers NEVER create competing session keys!
    let hello = this.pendingHello;
    if (!hello || forceFresh || now - hello.createdAt > 15_000) {
      const clientNonce = randomHex(20);
      const ecdhPair = await generateEphemeralEcdh();
      if (ecdhPair) {
        if (this.ecdhPairsByNonce.size > 10) {
          const firstKey = this.ecdhPairsByNonce.keys().next().value;
          if (firstKey) this.ecdhPairsByNonce.delete(firstKey);
        }
        this.ecdhPairsByNonce.set(clientNonce, ecdhPair);
      }
      const clientEcdhPub = ecdhPair?.publicRawBase64 ?? '';
      const proofHex = await computeHelloWakeProof(
        this.bootstrapKeys.bootstrapAuthRaw,
        clientNonce,
        this.tokenId,
        clientEcdhPub
      );
      hello = {
        clientNonce,
        ecdhPair,
        proofHex,
        sessionId: this.activeSessionId || randomHex(10),
        createdAt: now,
      };
      this.pendingHello = hello;
    }

    const clientEcdhPub = hello.ecdhPair?.publicRawBase64 ?? '';
    await this.signaling.send(
      {
        type: 'HELLO_WAKE',
        controllerId: this.signaling.getSenderId(),
        tokenId: this.tokenId,
        clientNonce: hello.clientNonce,
        proofHex: hello.proofHex,
        clientEcdhPub: clientEcdhPub || undefined,
        autoStartStream: this.desiredStreaming,
        sessionId: this.activeSessionId || hello.sessionId,
        mediaMode: this.desiredMediaMode,
        cameraFacing: this.desiredFacing,
        enableAudio: this.desiredAudio,
        quality: this.desiredQuality,
        ts: Date.now(),
      },
      'boot'
    );
  }

  /* ==================== ONE-WAY WALKIE-TALKIE (WEB -> PHONE SPEAKER) ==================== */

  private ensureSilentAudioTrack(): MediaStreamTrack | null {
    try {
      if (this.silentAudioTrack && this.silentAudioTrack.readyState === 'live') {
        return this.silentAudioTrack;
      }
      const AudioCtx = window.AudioContext || (window as unknown as { webkitAudioContext: typeof AudioContext }).webkitAudioContext;
      if (!AudioCtx) return null;
      this.silentAudioCtx = new AudioCtx();
      const dest = this.silentAudioCtx.createMediaStreamDestination();
      const track = dest.stream.getAudioTracks()[0] || null;
      if (track) {
        track.enabled = false;
      }
      this.silentAudioTrack = track;
      return track;
    } catch {
      return null;
    }
  }

  private async ensureBrowserMicTrack(): Promise<MediaStreamTrack> {
    const existing = this.localMicStream?.getAudioTracks()[0];
    if (existing && existing.readyState === 'live') {
      existing.enabled = true;
      return existing;
    }

    const stream = await navigator.mediaDevices.getUserMedia({
      audio: {
        echoCancellation: true,
        noiseSuppression: true,
        autoGainControl: true,
      },
      video: false,
    });
    this.localMicStream = stream;
    const track = stream.getAudioTracks()[0];
    if (!track) {
      throw new Error('Aucun microphone disponible sur cet appareil.');
    }
    track.enabled = true;
    return track;
  }

  private startMicVuMeter(stream: MediaStream): void {
    this.stopMicVuMeter();
    try {
      const AudioCtx = window.AudioContext || (window as unknown as { webkitAudioContext: typeof AudioContext }).webkitAudioContext;
      if (!AudioCtx) return;
      const ctx = new AudioCtx();
      this.vuAudioCtx = ctx;
      const src = ctx.createMediaStreamSource(stream);
      const analyser = ctx.createAnalyser();
      analyser.fftSize = 256;
      src.connect(analyser);
      const data = new Uint8Array(analyser.frequencyBinCount);

      const tick = () => {
        if (!this.talkieActive) {
          this.callbacks.onTalkieLevel?.(0);
          return;
        }
        analyser.getByteTimeDomainData(data);
        let sum = 0;
        for (let i = 0; i < data.length; i++) {
          const v = (data[i] - 128) / 128;
          sum += v * v;
        }
        const rms = Math.sqrt(sum / data.length);
        const pct = Math.min(100, Math.round(rms * 320));
        this.callbacks.onTalkieLevel?.(pct);
        this.vuRafId = window.requestAnimationFrame(tick);
      };
      this.vuRafId = window.requestAnimationFrame(tick);
    } catch {
      // Optional VU meter
    }
  }

  private stopMicVuMeter(): void {
    if (this.vuRafId !== null) {
      window.cancelAnimationFrame(this.vuRafId);
      this.vuRafId = null;
    }
    if (this.vuAudioCtx) {
      void this.vuAudioCtx.close().catch(() => {});
      this.vuAudioCtx = null;
    }
    this.callbacks.onTalkieLevel?.(0);
  }

  public async startTalkie(): Promise<void> {
    if (!this.signaling || !this.authenticated) return;
    if (!this.allowIntercomGranted) {
      this.callbacks.onStreamError?.('Le propriétaire n’a pas autorisé le haut-parleur Talkie.');
      return;
    }
    if (this.talkieActive) return;

    try {
      const micTrack = await this.ensureBrowserMicTrack();
      this.talkieActive = true;
      this.callbacks.onTalkieStateChange?.(true);

      if (this.localMicStream) {
        this.startMicVuMeter(this.localMicStream);
      }

      if (this.pc && this.talkieAudioSender && this.pc.connectionState !== 'closed') {
        // Instant 0ms track swap on existing Camera/Screen WebRTC tunnel!
        this.startedIntercomOnlySession = false;
        await this.talkieAudioSender.replaceTrack(micTrack);
        await this.signaling.send(
          {
            type: 'CMD_INTERCOM_STATE',
            sessionId: this.activeSessionId,
            active: true,
            ts: Date.now(),
          },
          'sess'
        );
      } else {
        // Camera is OFF (Eco-Standby): launch audio-only Walkie-Talkie tunnel (0% camera usage!)
        this.startedIntercomOnlySession = true;
        await this.startCameraStream('front', false, 'sd', 'intercom');
      }
    } catch (err) {
      this.talkieActive = false;
      this.stopMicVuMeter();
      this.callbacks.onTalkieStateChange?.(false);
      this.callbacks.onStreamError?.(
        err instanceof Error
          ? `Micro navigateur indisponible : ${err.message}`
          : 'Autorisez le microphone dans votre navigateur pour utiliser le Talkie.'
      );
    }
  }

  public async stopTalkie(): Promise<void> {
    if (!this.talkieActive) return;
    this.talkieActive = false;
    this.stopMicVuMeter();
    this.callbacks.onTalkieStateChange?.(false);

    const micTrack = this.localMicStream?.getAudioTracks()[0];
    if (micTrack) {
      micTrack.enabled = false;
    }

    if (this.talkieAudioSender) {
      try {
        const silent = this.ensureSilentAudioTrack();
        await this.talkieAudioSender.replaceTrack(silent);
      } catch {
        // Ignore
      }
    }

    if (this.signaling && this.authenticated && this.activeSessionId) {
      await this.signaling.send(
        {
          type: 'CMD_INTERCOM_STATE',
          sessionId: this.activeSessionId,
          active: false,
          ts: Date.now(),
        },
        'sess'
      );
    }

    if (this.startedIntercomOnlySession) {
      this.startedIntercomOnlySession = false;
      await this.stopCameraStream();
    }
  }

  public async sendServerlessPushInvitation(rawCode?: string): Promise<boolean> {
    const code = normalizePairingCode(rawCode || this.pairingCode);
    if (code.length !== 6) return false;
    try {
      const keys = await deriveBootstrapKeys(code);
      const response = await fetch(`https://ntfy.sh/${keys.wakePushTopic}`, {
        method: 'POST',
        headers: {
          Title: 'SentinelCam — Demande de connexion',
          Priority: 'high',
          Tags: 'camera,bell',
        },
        body: JSON.stringify({
          type: 'WAKE_INVITE',
          ts: Date.now(),
        }),
      });
      return response.ok;
    } catch {
      return false;
    }
  }

  public async requestLocation(): Promise<void> {
    if (!this.signaling || !this.authenticated) return;
    await this.signaling.send(
      {
        type: 'CMD_GET_LOCATION',
        requestId: randomHex(8),
        ts: Date.now(),
      },
      'sess'
    );
  }

  public async requestLocationHistory(
    fromTs: number,
    toTs: number,
    maxPoints = 1800
  ): Promise<void> {
    if (!this.signaling || !this.authenticated) return;
    await this.signaling.send(
      {
        type: 'CMD_GET_LOCATION_HISTORY',
        requestId: randomHex(8),
        fromTs,
        toTs,
        maxPoints,
        ts: Date.now(),
      },
      'sess'
    );
  }

  public async clearRemoteLocationHistory(): Promise<void> {
    if (!this.signaling || !this.authenticated) return;
    await this.signaling.send(
      {
        type: 'CMD_CLEAR_LOCATION_HISTORY',
        ts: Date.now(),
      },
      'sess'
    );
  }

  public async requestDeviceInfo(): Promise<void> {
    if (!this.signaling || !this.authenticated) return;
    await this.signaling.send(
      {
        type: 'CMD_GET_DEVICE_INFO',
        requestId: randomHex(8),
        ts: Date.now(),
      },
      'sess'
    );
  }

  // Remote SMS sending is permanently disabled (Read-Only SMS architecture v60.0)

  public async toggleTorch(enable: boolean): Promise<void> {
    if (!this.signaling || !this.authenticated) return;
    await this.signaling.send({ type: 'CMD_TOGGLE_TORCH', enable, ts: Date.now() }, 'sess');
  }

  public async ringDevice(active: boolean, durationSec = 15): Promise<void> {
    if (!this.signaling || !this.authenticated) return;
    await this.signaling.send({ type: 'CMD_RING_DEVICE', active, durationSec, ts: Date.now() }, 'sess');
  }

  public async speakText(text: string): Promise<void> {
    if (!this.signaling || !this.authenticated || !text.trim()) return;
    await this.signaling.send({ type: 'CMD_SPEAK_TEXT', text: text.trim().slice(0, 240), ts: Date.now() }, 'sess');
  }

  private async sendOrQueueControlCommand(
    payload: SignalMessage,
    label: string,
    actionKey: DataControlResultMsg['action']
  ): Promise<boolean> {
    if (this.signaling && this.authenticated) {
      await this.signaling.send(payload, 'sess');
      return true;
    }
    if (this.pairingCode) {
      const next = enqueueOfflineCommand(this.pairingCode, label, payload);
      this.callbacks.onOfflineQueueChange?.(next.length);
      this.callbacks.onControlResult?.({
        type: 'DATA_CONTROL_RESULT',
        requestId: String((payload as { requestId?: string }).requestId || ''),
        action: actionKey,
        success: true,
        error: `Appareil en veille : « ${label} » mis en file d’attente (exécution auto au réveil).`,
        ts: Date.now(),
      });
      void this.sendServerlessPushInvitation(this.pairingCode);
    }
    return false;
  }

  public async lockRemoteScreen(): Promise<void> {
    await this.sendOrQueueControlCommand(
      { type: 'CMD_LOCK_SCREEN', requestId: randomHex(8), ts: Date.now() },
      'Verrouillage écran',
      'lock_screen'
    );
  }

  public async requestScreenTime(): Promise<void> {
    if (!this.signaling || !this.authenticated) return;
    await this.signaling.send(
      { type: 'CMD_GET_SCREEN_TIME', requestId: randomHex(8), ts: Date.now() },
      'sess'
    );
  }

  public async setRemoteAppLock(options: {
    packageName: string;
    appName: string;
    durationMinutes: number;
    untilMs?: number;
  }): Promise<void> {
    await this.sendOrQueueControlCommand(
      {
        type: 'CMD_SET_APP_LOCK',
        requestId: randomHex(8),
        packageName: options.packageName,
        appName: options.appName,
        durationMinutes: options.durationMinutes,
        untilMs: options.untilMs,
        ts: Date.now(),
      },
      options.durationMinutes > 0 || (options.untilMs ?? 0) > Date.now()
        ? `Verrouiller ${options.appName}`
        : `Débloquer ${options.appName}`,
      'app_lock'
    );
  }

  public async setRemoteScreenPause(durationMinutes: number, lockImmediately = true): Promise<void> {
    await this.sendOrQueueControlCommand(
      {
        type: 'CMD_SET_SCREEN_PAUSE',
        requestId: randomHex(8),
        durationMinutes,
        lockImmediately,
        ts: Date.now(),
      },
      durationMinutes > 0 ? `Pause appareil (${durationMinutes} min)` : 'Lever la pause appareil',
      'screen_pause'
    );
  }

  public async clearAllRemoteAppLocks(): Promise<void> {
    await this.sendOrQueueControlCommand(
      {
        type: 'CMD_CLEAR_ALL_APP_LOCKS',
        requestId: randomHex(8),
        ts: Date.now(),
      },
      'Tout débloquer',
      'clear_locks'
    );
  }

  public async setRemoteAdminPin(newPin: string, enableProtection = true): Promise<void> {
    await this.sendOrQueueControlCommand(
      {
        type: 'CMD_SET_ADMIN_PIN',
        requestId: randomHex(8),
        newPin: newPin.trim(),
        enableProtection,
        ts: Date.now(),
      },
      'Code administrateur',
      'set_admin_pin'
    );
  }

  public async setRemoteCurfew(opts: {
    enabled: boolean;
    startMin: number;
    endMin: number;
    daysMask: number;
  }): Promise<void> {
    await this.sendOrQueueControlCommand(
      {
        type: 'CMD_SET_CURFEW',
        requestId: randomHex(8),
        ...opts,
        ts: Date.now(),
      },
      opts.enabled ? 'Activer couvre-feu' : 'Désactiver couvre-feu',
      'curfew'
    );
  }

  public async setRemoteAppQuota(opts: {
    packageName: string;
    appName: string;
    dailyLimitMinutes: number;
  }): Promise<void> {
    await this.sendOrQueueControlCommand(
      {
        type: 'CMD_SET_APP_QUOTA',
        requestId: randomHex(8),
        ...opts,
        ts: Date.now(),
      },
      `Quota ${opts.appName}`,
      'app_quota'
    );
  }

  public async saveRemoteAppGroupQuota(opts: {
    id?: string;
    name?: string;
    packages?: string[];
    dailyLimitMinutes?: number;
    delete?: boolean;
  }): Promise<void> {
    await this.sendOrQueueControlCommand(
      {
        type: 'CMD_SAVE_APP_GROUP_QUOTA',
        requestId: randomHex(8),
        ...opts,
        ts: Date.now(),
      },
      opts.delete ? 'Supprimer quota de groupe' : `Quota groupe ${opts.name || ''}`.trim(),
      'app_group_quota'
    );
  }

  public async setRemoteSchoolMode(opts: {
    durationMinutes?: number;
    allowedPackages?: string[];
  }): Promise<void> {
    await this.sendOrQueueControlCommand(
      {
        type: 'CMD_SET_SCHOOL_MODE',
        requestId: randomHex(8),
        ...opts,
        ts: Date.now(),
      },
      'Mode École',
      'school_mode'
    );
  }

  public async setRemoteAntiBypass(enabled: boolean): Promise<void> {
    await this.sendOrQueueControlCommand(
      {
        type: 'CMD_SET_ANTI_BYPASS',
        requestId: randomHex(8),
        enabled,
        ts: Date.now(),
      },
      enabled ? 'Verrouiller Paramètres/Play Store' : 'Libérer Paramètres/Play Store',
      'anti_bypass'
    );
  }

  public async setRemoteLostMode(opts: {
    enabled: boolean;
    message?: string;
    ringNow?: boolean;
  }): Promise<void> {
    await this.sendOrQueueControlCommand(
      {
        type: 'CMD_SET_LOST_MODE',
        requestId: randomHex(8),
        ...opts,
        ts: Date.now(),
      },
      opts.enabled ? 'Activer Mode Perdu' : 'Désactiver Mode Perdu',
      'lost_mode'
    );
  }

  public async respondTimeRequest(opts: {
    timeRequestId: string;
    approve: boolean;
    grantMinutes?: number;
  }): Promise<void> {
    await this.sendOrQueueControlCommand(
      {
        type: 'CMD_RESPOND_TIME_REQUEST',
        requestId: randomHex(8),
        ...opts,
        ts: Date.now(),
      },
      opts.approve ? 'Accepter demande de temps' : 'Refuser demande de temps',
      'time_request'
    );
  }

  public async saveRemoteGeofence(opts: {
    id?: string;
    name?: string;
    latitude?: number;
    longitude?: number;
    radiusMeters?: number;
    delete?: boolean;
  }): Promise<void> {
    await this.sendOrQueueControlCommand(
      {
        type: 'CMD_SAVE_GEOFENCE',
        requestId: randomHex(8),
        ...opts,
        ts: Date.now(),
      },
      opts.delete ? 'Supprimer zone GPS' : `Zone GPS ${opts.name || ''}`.trim(),
      'geofence'
    );
  }

  public async clearRemoteSecurityEvents(): Promise<void> {
    await this.sendOrQueueControlCommand(
      {
        type: 'CMD_CLEAR_SECURITY_EVENTS',
        requestId: randomHex(8),
        ts: Date.now(),
      },
      'Effacer journal alertes',
      'clear_events'
    );
  }

  public isP2pDataOpen(): boolean {
    return Boolean(this.p2pChannel && this.p2pChannel.readyState === 'open');
  }

  /**
   * Opens a lightweight zero-camera, zero-mic LAN-direct WebRTC P2P DataChannel
   * so Remote Control taps/swipes (<15 ms on Wi-Fi) and binary WebP frames bypass cloud MQTT!
   */
  public async ensureP2pDataChannel(): Promise<void> {
    if (!this.signaling || !this.authenticated) return;
    if (this.isP2pDataOpen()) return;
    if (this.desiredStreaming) return;
    const now = Date.now();
    if (now - this.lastP2pAttemptMs < 5_000) return;
    if (
      this.pc &&
      (this.pc.connectionState === 'connected' ||
        ((this.pc.connectionState === 'new' || this.pc.connectionState === 'connecting') &&
          now - this.lastP2pAttemptMs < 10_000))
    ) {
      return;
    }

    this.lastP2pAttemptMs = now;
    this.closePeerConnectionOnly();
    const sid = randomHex(10);
    this.activeSessionId = sid;
    this.pendingCandidates = [];
    this.setupPeerConnection(sid);

    await this.signaling.send(
      {
        type: 'CMD_START_STREAM',
        sessionId: sid,
        mediaMode: 'data',
        cameraFacing: this.desiredFacing,
        enableAudio: false,
        quality: 'sd',
        ts: Date.now(),
      },
      'sess'
    );
  }

  private async sendViaP2pOrSignaling(payload: SignalMessage): Promise<void> {
    if (this.p2pChannel && this.p2pChannel.readyState === 'open') {
      try {
        const raw = JSON.stringify(payload);
        if (raw.length <= 44_000) {
          this.p2pChannel.send(raw);
          return;
        }
        const chunkLen = 40_000;
        const total = Math.ceil(raw.length / chunkLen);
        const msgId = `w_${randomHex(6)}`;
        for (let idx = 0; idx < total; idx++) {
          const slice = raw.slice(idx * chunkLen, (idx + 1) * chunkLen);
          this.p2pChannel.send(
            JSON.stringify({ _p2pId: msgId, _p2pIdx: idx, _p2pTot: total, d: slice })
          );
        }
        return;
      } catch {
        // Fallback seamlessly to encrypted MQTT signaling
      }
    }
    if (!this.signaling || !this.authenticated) return;
    await this.signaling.send(payload, 'sess');
  }

  public async sendRemoteControl(
    opts: Omit<CmdRemoteControlMsg, 'type' | 'requestId' | 'ts'>
  ): Promise<void> {
    await this.sendViaP2pOrSignaling({
      type: 'CMD_REMOTE_CONTROL',
      requestId: randomHex(8),
      ...opts,
      ts: Date.now(),
    });
  }

  public async performFamilyChatAction(opts: {
    action: 'list' | 'send' | 'clear';
    text?: string;
  }): Promise<void> {
    await this.sendViaP2pOrSignaling({
      type: 'CMD_FAMILY_CHAT',
      requestId: randomHex(8),
      ...opts,
      ts: Date.now(),
    });
  }

  public async requestGallery(page = 0, album = '', pageSize = 18): Promise<void> {
    await this.sendViaP2pOrSignaling({
      type: 'CMD_GET_GALLERY',
      requestId: randomHex(8),
      page,
      pageSize,
      album,
      ts: Date.now(),
    });
  }

  public async requestGalleryPhoto(mediaId: string): Promise<void> {
    await this.sendViaP2pOrSignaling({
      type: 'CMD_GET_GALLERY_PHOTO',
      requestId: randomHex(8),
      mediaId,
      ts: Date.now(),
    });
  }

  public async setRemotePolicy(opts: {
    allowLocation?: boolean;
    allowLocationHistory?: boolean;
    gpsTrackingMode?: GpsTrackingMode;
    allowIntercom?: boolean;
    allowDeviceInfo?: boolean;
  }): Promise<void> {
    await this.sendOrQueueControlCommand(
      {
        type: 'CMD_SET_REMOTE_POLICY',
        requestId: randomHex(8),
        ...opts,
        ts: Date.now(),
      },
      'Autorisations à distance',
      'remote_policy'
    );
  }

  public async respondUnpairRequest(approve: boolean): Promise<void> {
    if (!this.signaling || !this.authenticated) return;
    await this.signaling.send(
      {
        type: 'CMD_UNPAIR_DECISION',
        requestId: randomHex(8),
        approve,
        ts: Date.now(),
      },
      'sess'
    );
  }

  public async performGalleryAction(
    action:
      | 'delete'
      | 'quarantine'
      | 'list_quarantine'
      | 'get_quarantine_photo'
      | 'restore_quarantine'
      | 'delete_quarantine',
    mediaId?: string
  ): Promise<void> {
    await this.sendViaP2pOrSignaling({
      type: 'CMD_GALLERY_ACTION',
      requestId: randomHex(8),
      action,
      mediaId,
      ts: Date.now(),
    });
  }

  public async flashRemoteText(text: string, durationSec = 3): Promise<void> {
    if (!this.signaling || !this.authenticated) return;
    const safeSec = durationSec <= 0 ? 0 : Math.max(1, Math.min(86_400, Math.round(durationSec)));
    await this.signaling.send(
      {
        type: 'CMD_FLASH_SCREEN',
        requestId: randomHex(8),
        mode: 'text',
        text: text.trim().slice(0, 280),
        durationSec: safeSec,
        ts: Date.now(),
      },
      'sess'
    );
  }

  public async flashRemoteImage(
    base64Jpeg: string,
    durationSec = 5,
    caption = ''
  ): Promise<void> {
    if (!this.signaling || !this.authenticated) return;
    const clean = base64Jpeg.includes(',') ? base64Jpeg.split(',')[1] : base64Jpeg;
    const reqId = randomHex(8);
    const chunkSize = 16_000;
    const totalChunks = Math.max(1, Math.ceil(clean.length / chunkSize));
    const safeSec = durationSec <= 0 ? 0 : Math.max(1, Math.min(86_400, Math.round(durationSec)));

    for (let i = 0; i < totalChunks; i++) {
      const slice = clean.slice(i * chunkSize, (i + 1) * chunkSize);
      await this.signaling.send(
        {
          type: 'CMD_FLASH_SCREEN',
          requestId: reqId,
          mode: 'image',
          caption: i === 0 ? caption.trim().slice(0, 160) : undefined,
          durationSec: safeSec,
          chunkIndex: i,
          totalChunks,
          data: slice,
          ts: Date.now(),
        },
        'sess'
      );
      if (totalChunks > 1) {
        await new Promise((r) => window.setTimeout(r, 60));
      }
    }
  }

  public async flashRemoteDismiss(): Promise<void> {
    if (!this.signaling || !this.authenticated) return;
    await this.signaling.send(
      {
        type: 'CMD_FLASH_SCREEN',
        requestId: randomHex(8),
        mode: 'dismiss',
        durationSec: 0,
        ts: Date.now(),
      },
      'sess'
    );
  }

  public async performRecordingAction(opts: {
    action: 'list' | 'start' | 'stop' | 'delete' | 'get_file';
    mode?: 'audio' | 'video';
    durationMinutes?: number;
    durationSec?: number;
    facing?: CameraFacingMode;
    recordingId?: string;
  }): Promise<void> {
    await this.sendViaP2pOrSignaling({
      type: 'CMD_RECORDING_ACTION',
      requestId: randomHex(8),
      ...opts,
      ts: Date.now(),
    });
  }

  public async sendSystemControl(opts: {
    action:
      | 'get_status'
      | 'set_volume'
      | 'set_ringer'
      | 'set_brightness'
      | 'launch_app'
      | 'uninstall_app'
      | 'check_update'
      | 'install_update'
      | 'mdm_hide_app'
      | 'mdm_suspend_app'
      | 'mdm_set_restriction'
      | 'mdm_set_screen_timeout'
      | 'mdm_lock_now'
      | 'mdm_reboot'
      | 'mdm_harden_all'
      | 'set_driving_safety'
      | 'mdm_force_stop_app'
      | 'mdm_kiosk_app'
      | 'mdm_set_ota_policy'
      | 'mdm_check_update'
      | 'mdm_force_update'
      | 'mdm_set_lock_message'
      | 'mdm_clear_app_data';
    stream?: 'music' | 'ring' | 'alarm';
    percent?: number;
    mode?: 'normal' | 'vibrate' | 'silent';
    packageName?: string;
    hidden?: boolean;
    suspended?: boolean;
    message?: string;
    lockMessage?: string;
    target?:
      | 'wallpaper'
      | 'location'
      | 'date_time'
      | 'unknown_sources'
      | 'install_apps'
      | 'uninstall_apps'
      | 'safe_boot'
      | 'factory_reset'
      | 'usb_debug'
      | 'screenshots'
      | 'camera'
      | 'tethering'
      | 'multi_user'
      | 'apps_control'
      | 'vpn_dns'
      | 'usb_media'
      | 'airplane_mode'
      | 'status_bar'
      | 'always_on_vpn'
      | 'mute_mic'
      | 'block_volume'
      | 'block_wifi'
      | 'block_bluetooth'
      | 'block_sms'
      | 'block_calls'
      | 'block_config_mobile'
      | 'block_data_roaming'
      | 'block_nfc'
      | 'block_share_location'
      | 'block_autofill'
      | 'block_create_windows'
      | 'block_modify_accounts'
      | 'block_config_credentials'
      | 'block_network_reset'
      | 'block_config_brightness'
      | 'block_config_screen_timeout'
      | 'block_ambient_display'
      | 'block_print'
      | 'block_content_capture'
      | 'mute_master_volume'
      | 'lock_keyguard_camera'
      | 'disable_keyguard'
      | 'keep_screen_on_plugged';
    enabled?: boolean;
    timeoutSec?: number;
    thresholdKmh?: number;
    suspendApps?: boolean;
    silentRinger?: boolean;
    autoOtaEnabled?: boolean;
    forceRebootOnUpdate?: boolean;
    forceReinstall?: boolean;
  }): Promise<void> {
    const payload: SignalMessage = {
      type: 'CMD_SYSTEM_CONTROL',
      requestId: randomHex(8),
      ...opts,
      ts: Date.now(),
    };
    if (!this.signaling || !this.authenticated) {
      if (opts.action !== 'get_status' && this.pairingCode) {
        const next = enqueueOfflineCommand(this.pairingCode, `Système: ${opts.action}`, payload);
        this.callbacks.onOfflineQueueChange?.(next.length);
        void this.sendServerlessPushInvitation(this.pairingCode);
      }
      return;
    }
    await this.signaling.send(payload, 'sess');
  }

  public async setAdvancedControls(opts: {
    deviceMode?: 'locked' | 'child' | 'parent';
    lockMinutes?: number;
    parentFreeMinutes?: number;
    readOnlyMinutes?: number;
    reelsSwipeLimit?: number;
    reelsCooldownMin?: number;
    resetReelsCooldown?: boolean;
    incognitoBlockEnabled?: boolean;
    webKeywordGuardEnabled?: boolean;
    surgicalSettingsPinEnabled?: boolean;
    multiWindowGuardEnabled?: boolean;
    quickSettingsGuardEnabled?: boolean;
    backdoorGuardEnabled?: boolean;
    dnsVpnEnabled?: boolean;
    dnsCategories?: string[];
    dnsForceSafeSearch?: boolean;
    dnsCoupleAppWeb?: boolean;
    dnsBlacklist?: string[];
    dnsWhitelist?: string[];
    dnsBlockedKeywords?: string[];
    feedKillerTargets?: string[];
    globalDailyLimitMinutes?: number;
    globalDailyBonusDelta?: number;
    parentQuarantineNewApps?: boolean;
    blockedAppCategories?: string[];
    schedules?: KidsloxScheduleItem[];
    mandatoryMessageText?: string;
    clearMandatoryMessage?: boolean;
  }): Promise<{ queued: boolean }> {
    const payload: SignalMessage = {
      type: 'CMD_SET_ADVANCED_CONTROLS',
      requestId: randomHex(8),
      ...opts,
      ts: Date.now(),
    };
    if (!this.signaling || !this.authenticated) {
      if (this.pairingCode) {
        const next = enqueueOfflineCommand(this.pairingCode, 'Règle parentale avancée', payload);
        this.callbacks.onOfflineQueueChange?.(next.length);
        void this.sendServerlessPushInvitation(this.pairingCode);
        return { queued: true };
      }
      return { queued: false };
    }
    await this.signaling.send(payload, 'sess');
    return { queued: false };
  }

  public getOfflineQueueCount(): number {
    return this.pairingCode ? loadOfflineQueue(this.pairingCode).length : 0;
  }

  private async flushOfflineCommandQueue(): Promise<void> {
    if (!this.signaling || !this.authenticated || !this.pairingCode) return;
    const queued = loadOfflineQueue(this.pairingCode);
    if (queued.length === 0) {
      this.callbacks.onOfflineQueueChange?.(0);
      return;
    }
    for (const item of queued) {
      try {
        await this.signaling.send(item.payload, 'sess');
        removeOfflineCommand(this.pairingCode, item.id);
      } catch {
        break;
      }
    }
    this.callbacks.onOfflineQueueChange?.(loadOfflineQueue(this.pairingCode).length);
  }

  public async performSocialAction(opts: {
    action: 'list_threads' | 'get_messages' | 'reply' | 'set_keywords' | 'clear';
    appFilter?: string;
    threadKey?: string;
    body?: string;
    keywords?: string[];
  }): Promise<void> {
    if (!this.signaling || !this.authenticated) return;
    await this.signaling.send(
      {
        type: 'CMD_SOCIAL_ACTION',
        requestId: randomHex(8),
        ...opts,
        ts: Date.now(),
      },
      'sess'
    );
  }

  public async requestInsights(): Promise<void> {
    if (!this.signaling || !this.authenticated) return;
    await this.signaling.send(
      {
        type: 'CMD_GET_INSIGHTS',
        requestId: randomHex(8),
        ts: Date.now(),
      },
      'sess'
    );
  }

  public async performTimelineAction(opts: {
    action: 'list' | 'configure' | 'get_image' | 'delete' | 'clear';
    page?: number;
    pageSize?: number;
    enabled?: boolean;
    intervalSec?: number;
    monitoredPackages?: string[];
    captureId?: string;
  }): Promise<void> {
    if (!this.signaling || !this.authenticated) return;
    await this.signaling.send(
      {
        type: 'CMD_TIMELINE_ACTION',
        requestId: randomHex(8),
        ...opts,
        ts: Date.now(),
      },
      'sess'
    );
  }

  public async setRemoteWallpaper(
    base64Jpeg: string,
    target: 'home' | 'lock' | 'both' = 'both'
  ): Promise<void> {
    if (!this.signaling || !this.authenticated) return;
    const clean = base64Jpeg.includes(',') ? base64Jpeg.split(',')[1] : base64Jpeg;
    const reqId = randomHex(8);
    const chunkSize = 16_000;
    const totalChunks = Math.max(1, Math.ceil(clean.length / chunkSize));

    for (let i = 0; i < totalChunks; i++) {
      const slice = clean.slice(i * chunkSize, (i + 1) * chunkSize);
      await this.signaling.send(
        {
          type: 'CMD_SET_WALLPAPER',
          requestId: reqId,
          target,
          chunkIndex: i,
          totalChunks,
          data: slice,
          ts: Date.now(),
        },
        'sess'
      );
      if (totalChunks > 1) {
        await new Promise((r) => window.setTimeout(r, 55));
      }
    }
  }

  public async requestDrivingReport(days = 7): Promise<void> {
    if (!this.signaling || !this.authenticated) return;
    await this.signaling.send(
      {
        type: 'CMD_GET_DRIVING_REPORT',
        requestId: randomHex(8),
        days,
        ts: Date.now(),
      },
      'sess'
    );
  }

  private async handleSignalMessage(msg: SignalMessage, _mode: 'boot' | 'sess'): Promise<void> {
    this.lastDeviceActivityMs = Date.now();
    switch (msg.type) {
      case 'HELLO_ACK':
        await this.handleHelloAck(msg);
        break;

      case 'PORTAL_STATUS':
        this.handlePortalStatus(msg);
        break;

      case 'SESSION_RESYNC_REQUIRED':
        this.reAuthenticateSilently();
        break;

      case 'AUTH_ERR':
        this.handleAuthErr(msg);
        break;

      case 'SDP_OFFER':
        await this.handleSdpOffer(msg);
        break;

      case 'ICE_CANDIDATE':
        await this.handleRemoteIceCandidate(msg);
        break;

      case 'STREAM_STATE':
        this.handleStreamState(msg);
        break;

      case 'DATA_LOCATION':
        this.callbacks.onLocationData?.(msg);
        break;

      case 'DATA_LOCATION_HISTORY':
        this.handleLocationHistoryChunk(msg);
        break;

      case 'DATA_DEVICE_INFO':
        this.callbacks.onDeviceInfoData?.(msg);
        break;

      case 'DATA_SCREEN_TIME':
        this.callbacks.onScreenTimeData?.(msg);
        break;

      case 'DATA_CONTROL_RESULT':
        this.callbacks.onControlResult?.(msg);
        break;

      case 'DATA_GALLERY':
        this.callbacks.onGalleryData?.(msg);
        break;

      case 'DATA_QUARANTINE_LIST':
        this.callbacks.onQuarantineListData?.(msg);
        break;

      case 'DATA_GALLERY_PHOTO':
        this.handleGalleryPhotoChunk(msg);
        break;

      case 'DATA_RECORDINGS':
        this.callbacks.onRecordingsData?.(msg);
        break;

      case 'DATA_RECORDING_FILE':
        this.handleRecordingFileChunk(msg);
        break;

      case 'DATA_SYSTEM_STATUS':
        this.callbacks.onSystemStatusData?.(msg);
        break;

      case 'DATA_SOCIAL_THREADS':
        this.callbacks.onSocialThreadsData?.(msg);
        break;

      case 'DATA_SOCIAL_MESSAGES':
        this.callbacks.onSocialMessagesData?.(msg);
        break;

      case 'DATA_INSIGHTS':
        this.callbacks.onInsightsData?.(msg);
        break;

      case 'DATA_TIMELINE':
        this.callbacks.onTimelineData?.(msg);
        break;

      case 'DATA_TIMELINE_IMAGE':
        this.handleTimelineImageChunk(msg);
        break;

      case 'DATA_DRIVING_REPORT':
        this.callbacks.onDrivingReportData?.(msg);
        break;

      case 'DATA_REMOTE_SCREEN_FRAME':
        this.callbacks.onRemoteScreenFrameData?.(msg);
        break;

      case 'DATA_REMOTE_UI_TREE':
        this.callbacks.onRemoteUiTreeData?.(msg);
        break;

      case 'DATA_REMOTE_CLIPBOARD':
        this.callbacks.onRemoteClipboardData?.(msg);
        break;

      case 'DATA_FAMILY_CHAT':
        this.callbacks.onFamilyChatData?.(msg.messages || []);
        break;

      default:
        break;
    }
  }

  private handleTimelineImageChunk(msg: DataTimelineImageMsg): void {
    if (msg.error) {
      this.callbacks.onTimelineImageData?.({ captureId: msg.captureId, error: msg.error });
      return;
    }
    if (msg.totalChunks <= 1) {
      this.callbacks.onTimelineImageData?.({ captureId: msg.captureId, base64: msg.data });
      return;
    }
    let bucket = this.timelineImageReassembly.get(msg.requestId);
    if (!bucket) {
      bucket = {
        captureId: msg.captureId,
        totalChunks: msg.totalChunks,
        chunks: new Map<number, string>(),
      };
      this.timelineImageReassembly.set(msg.requestId, bucket);
    }
    bucket.chunks.set(msg.chunkIndex, msg.data);
    if (bucket.chunks.size >= bucket.totalChunks) {
      this.timelineImageReassembly.delete(msg.requestId);
      let full = '';
      for (let i = 0; i < bucket.totalChunks; i++) {
        full += bucket.chunks.get(i) || '';
      }
      this.callbacks.onTimelineImageData?.({ captureId: bucket.captureId, base64: full });
    }
  }

  private handleRecordingFileChunk(msg: DataRecordingFileMsg): void {
    if (msg.error) {
      this.callbacks.onRecordingFileData?.({
        recordingId: msg.recordingId,
        mimeType: msg.mimeType || 'audio/mp4',
        error: msg.error,
      });
      return;
    }
    if (msg.totalChunks <= 1) {
      this.callbacks.onRecordingFileData?.({
        recordingId: msg.recordingId,
        mimeType: msg.mimeType || 'audio/mp4',
        base64: msg.data,
      });
      return;
    }
    let bucket = this.recordingReassembly.get(msg.requestId);
    if (!bucket) {
      bucket = {
        recordingId: msg.recordingId,
        mimeType: msg.mimeType || 'audio/mp4',
        totalChunks: msg.totalChunks,
        chunks: new Map<number, string>(),
      };
      this.recordingReassembly.set(msg.requestId, bucket);
    }
    bucket.chunks.set(msg.chunkIndex, msg.data);
    this.callbacks.onRecordingFileProgress?.({
      recordingId: bucket.recordingId,
      received: bucket.chunks.size,
      total: bucket.totalChunks,
    });
    if (bucket.chunks.size >= bucket.totalChunks) {
      this.recordingReassembly.delete(msg.requestId);
      let full = '';
      for (let i = 0; i < bucket.totalChunks; i++) {
        full += bucket.chunks.get(i) || '';
      }
      this.callbacks.onRecordingFileData?.({
        recordingId: bucket.recordingId,
        mimeType: bucket.mimeType,
        base64: full,
      });
    }
  }

  private handleGalleryPhotoChunk(msg: DataGalleryPhotoMsg): void {
    if (msg.error) {
      this.callbacks.onGalleryPhotoData?.({
        mediaId: msg.mediaId,
        mimeType: msg.mimeType,
        error: msg.error,
      });
      return;
    }
    if (msg.totalChunks <= 1) {
      this.callbacks.onGalleryPhotoData?.({
        mediaId: msg.mediaId,
        base64: msg.data,
        mimeType: msg.mimeType,
      });
      return;
    }
    let bucket = this.photoReassembly.get(msg.requestId);
    if (!bucket) {
      bucket = {
        mediaId: msg.mediaId,
        mimeType: msg.mimeType,
        totalChunks: msg.totalChunks,
        chunks: new Map<number, string>(),
      };
      this.photoReassembly.set(msg.requestId, bucket);
    }
    if (msg.mimeType && !bucket.mimeType) bucket.mimeType = msg.mimeType;
    bucket.chunks.set(msg.chunkIndex, msg.data);
    if (bucket.chunks.size >= bucket.totalChunks) {
      this.photoReassembly.delete(msg.requestId);
      let full = '';
      for (let i = 0; i < bucket.totalChunks; i++) {
        full += bucket.chunks.get(i) || '';
      }
      this.callbacks.onGalleryPhotoData?.({
        mediaId: bucket.mediaId,
        base64: full,
        mimeType: bucket.mimeType,
      });
    }
  }

  private async handleHelloAck(msg: HelloAckMsg): Promise<void> {
    if (!this.signaling || !this.bootstrapKeys) return;

    const serverEcdhPub = msg.serverEcdhPub ?? '';
    const expectedServerProof = await computeHelloAckProof(
      this.bootstrapKeys.bootstrapAuthRaw,
      msg.echoClientNonce,
      msg.serverNonce,
      msg.deviceId,
      serverEcdhPub
    );

    if (!constantTimeEqualHex(expectedServerProof, msg.serverProofHex)) {
      return;
    }

    let ecdhSharedSecret: Uint8Array | null = null;
    if (serverEcdhPub) {
      const matchingPair = this.ecdhPairsByNonce.get(msg.echoClientNonce);
      if (!matchingPair) return; // Reject unsolicited or mismatched PFS handshake
      ecdhSharedSecret = await computeEcdhSharedSecret(matchingPair.privateKey, serverEcdhPub);
      if (!ecdhSharedSecret) return;
    }

    // Retain ephemeral ECDH pairs briefly (20s) so an overlapping HELLO_ACK on broker #2
    // can still be verified cleanly without desyncing session keys, then wipe from RAM.
    this.pendingHello = null;
    if (this.ecdhCleanupTimer !== null) {
      window.clearTimeout(this.ecdhCleanupTimer);
    }
    this.ecdhCleanupTimer = window.setTimeout(() => {
      this.ecdhCleanupTimer = null;
      this.ecdhPairsByNonce.clear();
    }, 20_000);

    const sessionKey = await deriveFastSessionKey(
      this.bootstrapKeys.bootstrapAuthRaw,
      msg.echoClientNonce,
      msg.serverNonce,
      msg.deviceId,
      ecdhSharedSecret
    );
    this.signaling.setSessionKey(sessionKey);

    const wasAuthenticated = this.authenticated;

    const localSas = await computeSas(
      this.pairingCode,
      this.tokenId,
      msg.deviceId,
      this.bootstrapKeys.bootstrapAuthRaw
    );

    const accessGrant: ActiveAccessGrant = {
      role: msg.accessRole ?? 'owner',
      name: msg.accessName ?? 'Propriétaire',
      expiresAt: msg.accessExpiresAt ?? null,
      allowAudio: msg.allowAudio ?? true,
      allowSwitchCamera: msg.allowSwitchCamera ?? true,
      allowScreenShare: msg.allowScreenShare ?? false,
      allowContacts: msg.allowContacts ?? false,
      allowLocation: msg.allowLocation ?? false,
      allowDeviceInfo: msg.allowDeviceInfo ?? true,
      allowIntercom: msg.allowIntercom ?? true,
      allowSmsRelay: msg.allowSmsRelay ?? false,
      allowDeviceControl: msg.allowDeviceControl ?? (msg.accessRole === 'owner' || !msg.accessRole),
    };
    this.allowIntercomGranted = accessGrant.allowIntercom;

    this.authenticated = true;

    savePairedDevice({
      pairingCode: this.pairingCode,
      deviceId: msg.deviceId,
      deviceName: msg.deviceName,
      tokenId: this.tokenId,
      sasCode: localSas.sasCode,
      sasSymbols: localSas.sasSymbols,
      accessRole: accessGrant.role,
      accessName: accessGrant.name,
      pairedAt: findPairedDeviceByCode(this.pairingCode)?.pairedAt ?? Date.now(),
      lastConnectedAt: Date.now(),
    });

    this.callbacks.onTelemetry({
      deviceId: msg.deviceId,
      deviceName: msg.deviceName,
      portalState: msg.portalState,
      paired: true,
      pairedTokenId: this.tokenId,
      lockoutRemainingMs: 0,
      failedAttempts: 0,
      batteryLevel: msg.batteryLevel,
      isCharging: msg.isCharging,
      networkType: msg.networkType,
      cameraFacing: msg.cameraFacing,
      mediaMode: msg.mediaMode ?? 'camera',
      micEnabled: msg.micEnabled,
      intercomActive: msg.intercomActive ?? false,
      torchEnabled: msg.torchEnabled ?? false,
      ringingActive: msg.ringingActive ?? false,
      uptimeSec: msg.uptimeSec,
      accessRole: accessGrant.role,
      accessName: accessGrant.name,
      accessExpiresAt: accessGrant.expiresAt,
      allowAudio: accessGrant.allowAudio,
      allowSwitchCamera: accessGrant.allowSwitchCamera,
      allowScreenShare: accessGrant.allowScreenShare,
      allowContacts: accessGrant.allowContacts,
      allowLocation: accessGrant.allowLocation,
      allowDeviceInfo: accessGrant.allowDeviceInfo,
      allowIntercom: accessGrant.allowIntercom,
      allowSmsRelay: accessGrant.allowSmsRelay,
      allowDeviceControl: accessGrant.allowDeviceControl,
      activeAppLocksCount: msg.activeAppLocksCount,
      screenPausedUntilMs: msg.screenPausedUntilMs,
      adminProtectionEnabled: msg.adminProtectionEnabled,
      hasAdminPin: msg.hasAdminPin,
      deviceAdminActive: msg.deviceAdminActive,
      lostModeEnabled: msg.lostModeEnabled,
      curfewEnabled: msg.curfewEnabled,
      schoolModeUntilMs: msg.schoolModeUntilMs,
      blockSettingsAndStore: msg.blockSettingsAndStore,
      pendingRequestsCount: msg.pendingRequestsCount,
      securityAlertsCount: msg.securityAlertsCount,
      allowGallery: msg.allowGallery,
      hasGalleryPermission: msg.hasGalleryPermission,
      aiBlurFaces: msg.aiBlurFaces,
      aiBlurNsfw: msg.aiBlurNsfw,
      aiNsfwStrict: msg.aiNsfwStrict,
      aiShieldRunning: msg.aiShieldRunning,
      aiShieldAutonomous: msg.aiShieldAutonomous,
      aiShieldNeedsConsent: msg.aiShieldNeedsConsent,
      timelineCaptureEnabled: msg.timelineCaptureEnabled,
      timelineRunning: msg.timelineRunning,
      timelineNeedsConsent: msg.timelineNeedsConsent,
      parentManaged: msg.parentManaged,
      unpairRequestPending: msg.unpairRequestPending,
      unpairRequestedAt: msg.unpairRequestedAt,
      pfsEnabled: Boolean(ecdhSharedSecret) || Boolean(msg.pfsEnabled),
      gpsTrackerState: msg.gpsTrackerState,
      gpsTrackingMode: msg.gpsTrackingMode,
      gpsPointsCount: msg.gpsPointsCount,
      gpsTodayPointsCount: msg.gpsTodayPointsCount,
      offlineRecordingActive: msg.offlineRecordingActive,
      offlineRecordingMode: msg.offlineRecordingMode,
      remoteTouchMuted: msg.remoteTouchMuted,
      remoteCurtainDimmed: msg.remoteCurtainDimmed,
      screenInteractive: msg.screenInteractive,
      keyguardLocked: msg.keyguardLocked,
      permissionsHealth: msg.permissionsHealth,
      updatedAt: Date.now(),
    });

    if (!wasAuthenticated) {
      this.callbacks.onAuthSuccess({
        deviceName: msg.deviceName,
        deviceId: msg.deviceId,
        sasCode: localSas.sasCode,
        sasSymbols: localSas.sasSymbols,
        accessGrant,
      });
    }

    // #22 Auto-flush any offline queued commands the instant the child phone connects or resyncs!
    void this.flushOfflineCommandQueue();

    if (!this.desiredStreaming && !this.pc) {
      this.callbacks.onStateChange('standby');
    }
  }

  private handlePortalStatus(msg: PortalStatusMsg): void {
    if (this.authenticated && msg.hasSessionKey === false) {
      // Child device service restarted and lost its RAM session key -> re-authenticate silently in 1 RTT!
      this.reAuthenticateSilently();
    }

    if (msg.allowIntercom !== undefined) {
      this.allowIntercomGranted = msg.allowIntercom;
      if (!msg.allowIntercom && this.talkieActive) {
        void this.stopTalkie();
      }
    }

    this.callbacks.onTelemetry({
      deviceId: msg.deviceId,
      deviceName: msg.deviceName,
      portalState: msg.portalState,
      paired: msg.paired,
      pairedTokenId: msg.pairedTokenId,
      lockoutRemainingMs: msg.lockoutRemainingMs,
      failedAttempts: msg.failedAttempts,
      batteryLevel: msg.batteryLevel,
      isCharging: msg.isCharging,
      batteryTempC: msg.batteryTempC,
      networkType: msg.networkType,
      cameraFacing: msg.cameraFacing,
      mediaMode: msg.mediaMode ?? 'camera',
      micEnabled: msg.micEnabled,
      intercomActive: msg.intercomActive ?? false,
      torchEnabled: msg.torchEnabled ?? false,
      ringingActive: msg.ringingActive ?? false,
      uptimeSec: msg.uptimeSec,
      accessRole: msg.accessRole,
      accessName: msg.accessName,
      accessExpiresAt: msg.accessExpiresAt,
      allowAudio: msg.allowAudio,
      allowSwitchCamera: msg.allowSwitchCamera,
      allowScreenShare: msg.allowScreenShare,
      allowContacts: msg.allowContacts,
      allowLocation: msg.allowLocation,
      allowDeviceInfo: msg.allowDeviceInfo,
      allowIntercom: msg.allowIntercom,
      allowSmsRelay: msg.allowSmsRelay,
      allowDeviceControl: msg.allowDeviceControl,
      activeAppLocksCount: msg.activeAppLocksCount,
      screenPausedUntilMs: msg.screenPausedUntilMs,
      adminProtectionEnabled: msg.adminProtectionEnabled,
      hasAdminPin: msg.hasAdminPin,
      deviceAdminActive: msg.deviceAdminActive,
      lostModeEnabled: msg.lostModeEnabled,
      curfewEnabled: msg.curfewEnabled,
      schoolModeUntilMs: msg.schoolModeUntilMs,
      blockSettingsAndStore: msg.blockSettingsAndStore,
      pendingRequestsCount: msg.pendingRequestsCount,
      securityAlertsCount: msg.securityAlertsCount,
      allowGallery: msg.allowGallery,
      hasGalleryPermission: msg.hasGalleryPermission,
      aiBlurFaces: msg.aiBlurFaces,
      aiBlurNsfw: msg.aiBlurNsfw,
      aiNsfwStrict: msg.aiNsfwStrict,
      aiShieldRunning: msg.aiShieldRunning,
      aiShieldAutonomous: msg.aiShieldAutonomous,
      aiShieldNeedsConsent: msg.aiShieldNeedsConsent,
      timelineCaptureEnabled: msg.timelineCaptureEnabled,
      timelineRunning: msg.timelineRunning,
      timelineNeedsConsent: msg.timelineNeedsConsent,
      parentManaged: msg.parentManaged,
      unpairRequestPending: msg.unpairRequestPending,
      unpairRequestedAt: msg.unpairRequestedAt,
      pfsEnabled: msg.pfsEnabled,
      gpsTrackerState: msg.gpsTrackerState,
      gpsTrackingMode: msg.gpsTrackingMode,
      gpsPointsCount: msg.gpsPointsCount,
      gpsTodayPointsCount: msg.gpsTodayPointsCount,
      offlineRecordingActive: msg.offlineRecordingActive,
      offlineRecordingMode: msg.offlineRecordingMode,
      remoteTouchMuted: msg.remoteTouchMuted,
      remoteCurtainDimmed: msg.remoteCurtainDimmed,
      screenInteractive: msg.screenInteractive,
      keyguardLocked: msg.keyguardLocked,
      permissionsHealth: msg.permissionsHealth,
      updatedAt: Date.now(),
    });

    if (msg.portalState === 'locked') {
      this.callbacks.onStateChange('locked');
    } else if (this.authenticated && !this.pc && !this.desiredStreaming) {
      this.callbacks.onStateChange('standby');
    } else if (
      this.authenticated &&
      this.desiredStreaming &&
      this.desiredMediaMode === 'camera' &&
      msg.portalState === 'standby' &&
      (!this.pc || this.pc.connectionState !== 'connected')
    ) {
      // Auto-recover camera seamlessly if a system permission dialog briefly interrupted capture
      if (this.streamRecoverTimer === null) {
        this.streamRecoverTimer = window.setTimeout(() => {
          this.streamRecoverTimer = null;
          if (this.authenticated && this.desiredStreaming && this.desiredMediaMode === 'camera') {
            void this.startCameraStream(
              this.desiredFacing,
              this.desiredAudio,
              this.desiredQuality,
              'camera'
            );
          }
        }, 900);
      }
    }
  }

  private handleLocationHistoryChunk(msg: DataLocationHistoryMsg): void {
    const providerDecode = (code: string): string => {
      switch (code) {
        case 'g':
          return 'gps';
        case 'n':
          return 'network';
        case 'f':
          return 'fused';
        default:
          return 'passive';
      }
    };

    const parsed: GpsTrackPoint[] = (msg.points ?? []).map((tuple) => ({
      timestamp: Number(tuple[0] ?? 0),
      latitude: Number(tuple[1] ?? 0),
      longitude: Number(tuple[2] ?? 0),
      accuracyMeters: Number(tuple[3] ?? 0),
      speedKmh: Number(tuple[4] ?? 0),
      batteryLevel: Number(tuple[5] ?? 100),
      dwellSeconds: Number(tuple[6] ?? 0),
      provider: providerDecode(String(tuple[7] ?? 'g')),
    }));

    const reqId = msg.requestId || 'default';
    const total = Math.max(1, msg.totalChunks || 1);

    let bucket = this.historyReassembly.get(reqId);
    if (!bucket) {
      if (this.historyReassembly.size > 6) {
        const oldestKey = this.historyReassembly.keys().next().value;
        if (oldestKey) this.historyReassembly.delete(oldestKey);
      }
      bucket = {
        totalChunks: total,
        chunks: new Map(),
        rawPointCount: msg.rawPointCount ?? parsed.length,
        totalDistanceMeters: msg.totalDistanceMeters ?? 0,
        maxSpeedKmh: msg.maxSpeedKmh ?? 0,
        stopsCount: msg.stopsCount ?? 0,
        trackerState: msg.trackerState ?? 'disabled',
        trackingMode: msg.trackingMode ?? 'eco',
        error: msg.error,
      };
      this.historyReassembly.set(reqId, bucket);
    }

    bucket.chunks.set(msg.chunkIndex ?? 0, parsed);
    if (msg.error) bucket.error = msg.error;

    if (bucket.chunks.size >= bucket.totalChunks) {
      this.historyReassembly.delete(reqId);
      const merged: GpsTrackPoint[] = [];
      for (let i = 0; i < bucket.totalChunks; i++) {
        const part = bucket.chunks.get(i);
        if (part) merged.push(...part);
      }
      merged.sort((a, b) => a.timestamp - b.timestamp);

      this.callbacks.onLocationHistoryData?.({
        points: merged,
        rawPointCount: bucket.rawPointCount,
        totalDistanceMeters: bucket.totalDistanceMeters,
        maxSpeedKmh: bucket.maxSpeedKmh,
        stopsCount: bucket.stopsCount,
        trackerState: bucket.trackerState,
        trackingMode: bucket.trackingMode,
        error: bucket.error,
      });
    }
  }

  private handleAuthErr(msg: AuthErrMsg): void {
    this.authenticated = false;
    this.desiredStreaming = false;
    this.talkieActive = false;
    this.stopMicVuMeter();
    this.callbacks.onTalkieStateChange?.(false);
    this.closePeerConnectionOnly();

    if (msg.reason === 'ACCESS_EXPIRED' || msg.reason === 'ACCESS_REVOKED') {
      if (this.visibilityListener && typeof document !== 'undefined') {
      document.removeEventListener('visibilitychange', this.visibilityListener);
      this.visibilityListener = null;
    }

    if (this.retryTimer !== null) {
        window.clearInterval(this.retryTimer);
        this.retryTimer = null;
      }
      if (this.streamRecoverTimer !== null) {
        window.clearTimeout(this.streamRecoverTimer);
        this.streamRecoverTimer = null;
      }
      if (this.signaling) {
        this.signaling.destroy();
        this.signaling = null;
      }
      this.callbacks.onStateChange('offline');
    } else if (msg.reason === 'LOCKED_OUT') {
      this.callbacks.onStateChange('locked');
    }

    this.callbacks.onAuthError(msg);
  }

  public async startCameraStream(
    cameraFacing: CameraFacingMode = 'front',
    enableAudio = false,
    quality: StreamQualityPreset = 'hd',
    mediaMode: MediaSourceMode = 'camera'
  ): Promise<void> {
    this.desiredStreaming = true;
    this.desiredMediaMode = mediaMode;
    this.desiredFacing = cameraFacing;
    this.desiredAudio = enableAudio;
    this.desiredQuality = quality;
    if (mediaMode !== 'intercom') {
      this.startedIntercomOnlySession = false;
    }

    if (!this.signaling || !this.authenticated) {
      this.callbacks.onStateChange('connecting');
      void this.sendHelloWake();
      return;
    }

    this.closePeerConnectionOnly();

    this.activeSessionId = randomHex(10);
    this.pendingCandidates = [];
    if (mediaMode !== 'intercom') {
      this.callbacks.onStateChange('connecting');
    }

    this.setupPeerConnection(this.activeSessionId);

    await this.signaling.send(
      {
        type: 'CMD_START_STREAM',
        sessionId: this.activeSessionId,
        mediaMode,
        cameraFacing,
        enableAudio,
        quality,
        ts: Date.now(),
      },
      'sess'
    );

    if (this.streamRecoverTimer) window.clearTimeout(this.streamRecoverTimer);
    const currentSid = this.activeSessionId;
    this.streamRecoverTimer = window.setTimeout(() => {
      if (
        this.desiredStreaming &&
        this.authenticated &&
        this.activeSessionId === currentSid &&
        this.pc?.connectionState !== 'connected'
      ) {
        void this.startCameraStream(
          this.desiredFacing,
          this.desiredAudio,
          this.desiredQuality,
          this.desiredMediaMode
        );
      }
    }, 6500);
  }

  public async stopCameraStream(): Promise<void> {
    this.desiredStreaming = false;
    this.startedIntercomOnlySession = false;
    if (this.talkieActive) {
      this.talkieActive = false;
      this.stopMicVuMeter();
      this.callbacks.onTalkieStateChange?.(false);
    }
    if (this.streamRecoverTimer) {
      window.clearTimeout(this.streamRecoverTimer);
      this.streamRecoverTimer = null;
    }

    if (this.signaling && this.authenticated && this.activeSessionId) {
      await this.signaling.send(
        {
          type: 'CMD_STOP_STREAM',
          sessionId: this.activeSessionId,
          ts: Date.now(),
        },
        'sess'
      );
    }
    this.closePeerConnectionOnly();
    if (this.authenticated) {
      this.callbacks.onStateChange('standby');
      // Re-establish lightweight zero-camera LAN P2P DataChannel right after stopping video
      window.setTimeout(() => {
        if (this.authenticated && !this.desiredStreaming && !this.isP2pDataOpen()) {
          void this.ensureP2pDataChannel();
        }
      }, 450);
    }
  }

  public async switchCamera(cameraFacing: CameraFacingMode): Promise<void> {
    this.desiredFacing = cameraFacing;
    if (!this.signaling || !this.authenticated || !this.activeSessionId) return;
    await this.signaling.send(
      {
        type: 'CMD_SWITCH_CAMERA',
        sessionId: this.activeSessionId,
        cameraFacing,
        ts: Date.now(),
      },
      'sess'
    );
  }

  public async toggleRemoteMicrophone(enableAudio: boolean): Promise<void> {
    this.desiredAudio = enableAudio;
    if (!this.signaling || !this.authenticated || !this.activeSessionId) return;
    await this.signaling.send(
      {
        type: 'CMD_TOGGLE_MIC',
        sessionId: this.activeSessionId,
        enableAudio,
        ts: Date.now(),
      },
      'sess'
    );
  }

  private setupPeerConnection(sessionId: string): void {
    const pc = new RTCPeerConnection({
      iceServers: buildIceServers(),
      bundlePolicy: 'max-bundle',
      rtcpMuxPolicy: 'require',
    });
    this.pc = pc;
    this.talkieAudioSender = null;
    this.remoteStream = new MediaStream();

    pc.ontrack = (event) => {
      if (this.desiredMediaMode === 'intercom') return;
      // Ultra-low-latency browser playout hint (eliminates 150-350ms jitter buffer lag on 30 FPS screen share!)
      try {
        const rx = event.receiver as RTCRtpReceiver & {
          playoutDelayHint?: number;
          jitterBufferTarget?: number;
        };
        if (rx && event.track.kind === 'video') {
          if ('playoutDelayHint' in rx) rx.playoutDelayHint = 0;
          if ('jitterBufferTarget' in rx) rx.jitterBufferTarget = 0;
        }
      } catch {
        // Unsupported browser hint
      }
      if (event.streams && event.streams[0]) {
        this.remoteStream = event.streams[0];
      } else if (this.remoteStream) {
        this.remoteStream.addTrack(event.track);
      }
      this.callbacks.onRemoteStream(this.remoteStream);
      this.callbacks.onStateChange('streaming');
    };

    pc.onicecandidate = (event) => {
      if (event.candidate && this.signaling && this.activeSessionId === sessionId) {
        void this.signaling.send(
          {
            type: 'ICE_CANDIDATE',
            sessionId,
            candidate: event.candidate.candidate,
            sdpMid: event.candidate.sdpMid,
            sdpMLineIndex: event.candidate.sdpMLineIndex,
            ts: Date.now(),
          },
          'sess'
        );
      }
    };

    pc.ondatachannel = (event) => {
      const channel = event.channel;
      if (channel.label === 'sentinel-p2p' || channel.label === 'sentinel-telemetry') {
        channel.binaryType = 'arraybuffer';
        this.p2pChannel = channel;
        channel.onopen = () => {
          this.callbacks.onP2pStateChange?.(true);
        };
        channel.onclose = () => {
          if (this.p2pChannel === channel) {
            this.p2pChannel = null;
            this.callbacks.onP2pStateChange?.(false);
          }
        };
        channel.onmessage = (ev) => {
          void this.handleP2pChannelMessage(ev.data);
        };
      }
    };

    pc.onconnectionstatechange = () => {
      const state = pc.connectionState;
      if (state === 'connected') {
        if (this.streamRecoverTimer) {
          window.clearTimeout(this.streamRecoverTimer);
          this.streamRecoverTimer = null;
        }
        if (this.desiredStreaming && this.desiredMediaMode !== 'intercom') {
          this.callbacks.onStateChange('streaming');
          this.startStatsMonitor();
        }
        // If user is currently holding Talkie, confirm speakerphone active on Android!
        if (this.talkieActive && this.signaling && this.activeSessionId === sessionId) {
          void this.signaling.send(
            {
              type: 'CMD_INTERCOM_STATE',
              sessionId,
              active: true,
              ts: Date.now(),
            },
            'sess'
          );
        }
      } else if (state === 'failed' || state === 'disconnected') {
        this.stopStatsMonitor();
        if (this.desiredStreaming && this.pc === pc) {
          window.setTimeout(() => {
            if (this.desiredStreaming && this.pc === pc && pc.connectionState !== 'connected') {
              this.closePeerConnectionOnly();
              if (this.authenticated) {
                void this.startCameraStream(
                  this.desiredFacing,
                  this.desiredAudio,
                  this.desiredQuality,
                  this.desiredMediaMode
                );
              } else {
                void this.sendHelloWake();
              }
            }
          }, 2200);
        }
      }
    };
  }

  private async handleSdpOffer(msg: SdpOfferMsg): Promise<void> {
    if (!this.signaling) return;

    if (!this.pc || msg.sessionId !== this.activeSessionId) {
      this.closePeerConnectionOnly();
      this.activeSessionId = msg.sessionId;
      this.setupPeerConnection(msg.sessionId);
    }
    if (!this.pc) return;

    this.remoteSdpFingerprint = msg.fingerprint || extractSdpFingerprint(msg.sdp);

    await this.pc.setRemoteDescription(
      new RTCSessionDescription({
        type: 'offer',
        sdp: msg.sdp,
      })
    );

    // Pre-attach Walkie-Talkie outbound audio track (real mic if talking, else silent dummy track)
    // BEFORE createAnswer() so WebRTC negotiates sendrecv/sendonly Opus immediately with 0ms swap latency!
    if (this.allowIntercomGranted) {
      const audioTransceiver = this.pc
        .getTransceivers()
        .find((t) => t.receiver.track?.kind === 'audio');

      if (audioTransceiver) {
        const trackToSend =
          this.talkieActive && this.localMicStream?.getAudioTracks()[0]
            ? this.localMicStream.getAudioTracks()[0]
            : this.ensureSilentAudioTrack();

        if (trackToSend) {
          try {
            await audioTransceiver.sender.replaceTrack(trackToSend);
            audioTransceiver.direction =
              this.desiredMediaMode === 'intercom' ? 'sendonly' : 'sendrecv';
            this.talkieAudioSender = audioTransceiver.sender;
          } catch {
            // Fallback gracefully if transceiver doesn't accept send
          }
        }
      }
    }

    for (const c of this.pendingCandidates) {
      try {
        await this.pc.addIceCandidate(
          new RTCIceCandidate({
            candidate: c.candidate,
            sdpMid: c.sdpMid,
            sdpMLineIndex: c.sdpMLineIndex,
          })
        );
      } catch {
        // Ignore
      }
    }
    this.pendingCandidates = [];

    const answer = await this.pc.createAnswer();
    await this.pc.setLocalDescription(answer);

    const answerSdp = answer.sdp || '';
    this.localSdpFingerprint = extractSdpFingerprint(answerSdp);
    await computeDtlsMediaSas(this.localSdpFingerprint, this.remoteSdpFingerprint);

    await this.signaling.send(
      {
        type: 'SDP_ANSWER',
        sessionId: msg.sessionId,
        sdp: answerSdp,
        fingerprint: this.localSdpFingerprint,
      },
      'sess'
    );
  }

  private async handleRemoteIceCandidate(msg: IceCandidateMsg): Promise<void> {
    if (!this.pc || msg.sessionId !== this.activeSessionId) return;

    if (!this.pc.remoteDescription || !this.pc.remoteDescription.type) {
      this.pendingCandidates.push(msg);
      return;
    }

    try {
      await this.pc.addIceCandidate(
        new RTCIceCandidate({
          candidate: msg.candidate,
          sdpMid: msg.sdpMid,
          sdpMLineIndex: msg.sdpMLineIndex,
        })
      );
    } catch {
      // Ignore
    }
  }

  private handleStreamState(msg: StreamStateMsg): void {
    if (msg.state === 'expired' || msg.state === 'revoked') {
      this.handleAuthErr({
        type: 'AUTH_ERR',
        reason: msg.state === 'expired' ? 'ACCESS_EXPIRED' : 'ACCESS_REVOKED',
        message:
          msg.error ||
          (msg.state === 'expired'
            ? 'La période d’accès de ce pass temporaire est expirée.'
            : 'Cet accès a été suspendu ou révoqué par le propriétaire du téléphone.'),
        lockoutRemainingMs: 0,
        failedAttempts: 0,
        ts: Date.now(),
      });
      return;
    }

    if (msg.state === 'error') {
      const errText = (msg.error || '').toLowerCase();
      const isPermanent =
        this.desiredMediaMode !== 'camera' ||
        errText.includes('permission') ||
        errText.includes('autoriser') ||
        errText.includes('autorisé') ||
        errText.includes('aucun capteur');

      if (!isPermanent && this.desiredStreaming && this.authenticated && this.transientRetryCount < 12) {
        this.transientRetryCount += 1;
        this.closePeerConnectionOnly();
        this.callbacks.onStateChange('connecting');
        this.callbacks.onStreamError?.('Reconnexion automatique de la caméra…');
        const delayMs = Math.min(8000, 1800 + this.transientRetryCount * 900);
        if (this.streamRecoverTimer) window.clearTimeout(this.streamRecoverTimer);
        this.streamRecoverTimer = window.setTimeout(() => {
          this.streamRecoverTimer = null;
          if (this.desiredStreaming && this.authenticated && this.desiredMediaMode === 'camera') {
            void this.startCameraStream(
              this.desiredFacing,
              this.desiredAudio,
              this.desiredQuality,
              'camera'
            );
          }
        }, delayMs);
        return;
      }

      this.desiredStreaming = false;
      this.talkieActive = false;
      this.stopMicVuMeter();
      this.callbacks.onTalkieStateChange?.(false);
      if (this.streamRecoverTimer) {
        window.clearTimeout(this.streamRecoverTimer);
        this.streamRecoverTimer = null;
      }
      this.closePeerConnectionOnly();
      if (this.authenticated) {
        this.callbacks.onStateChange('standby');
      }
      if (msg.error) {
        this.callbacks.onStreamError?.(msg.error);
      }
      return;
    }

    if (msg.state === 'standby') {
      // Ignore stale standby notices from an older session so a freshly opened P2P data channel is never closed!
      if (msg.sessionId && this.activeSessionId && msg.sessionId !== this.activeSessionId) {
        return;
      }
      this.desiredStreaming = false;
      this.closePeerConnectionOnly();
      if (this.authenticated) {
        this.callbacks.onStateChange('standby');
      }
    }
  }

  private startStatsMonitor(): void {
    this.stopStatsMonitor();
    this.lastBytesReceived = 0;
    this.lastStatsTimestamp = performance.now();
    this.stalledVideoSeconds = 0;

    this.statsTimer = window.setInterval(async () => {
      if (!this.pc) return;
      try {
        const report = await this.pc.getStats();
        let rttMs = 0;
        let bitrateKbps = 0;
        let fps = 0;
        let width = 0;
        let height = 0;
        let packetsLost = 0;
        let codecId = '';
        let codec = 'H264';
        let dtlsState = 'connected';
        let videoBytesDelta = 0;

        report.forEach((stat) => {
          if (stat.type === 'candidate-pair' && stat.state === 'succeeded' && stat.nominated) {
            if (typeof stat.currentRoundTripTime === 'number') {
              rttMs = Math.round(stat.currentRoundTripTime * 1000);
            }
          }
          if (stat.type === 'inbound-rtp' && stat.kind === 'video') {
            const now = performance.now();
            const bytes = stat.bytesReceived ?? 0;
            videoBytesDelta = bytes - this.lastBytesReceived;
            if (this.lastBytesReceived > 0 && now > this.lastStatsTimestamp) {
              const deltaSec = (now - this.lastStatsTimestamp) / 1000;
              bitrateKbps = Math.round((videoBytesDelta * 8) / 1000 / deltaSec);
            }
            this.lastBytesReceived = bytes;
            this.lastStatsTimestamp = now;

            fps = Math.round(stat.framesPerSecond ?? 0);
            width = stat.frameWidth ?? 0;
            height = stat.frameHeight ?? 0;
            packetsLost = stat.packetsLost ?? 0;
            if (stat.codecId) codecId = stat.codecId;
          }
          if (stat.type === 'transport' && stat.dtlsState) {
            dtlsState = stat.dtlsState;
          }
        });

        // Frozen-stream watchdog: if video stops delivering bytes for 7s, silently restart camera stream!
        if (this.desiredStreaming && this.desiredMediaMode === 'camera') {
          if (videoBytesDelta > 0) {
            this.stalledVideoSeconds = 0;
            this.transientRetryCount = 0;
          } else {
            this.stalledVideoSeconds += 1;
            if (this.stalledVideoSeconds >= 7) {
              this.stalledVideoSeconds = 0;
              this.closePeerConnectionOnly();
              if (this.authenticated) {
                void this.startCameraStream(
                  this.desiredFacing,
                  this.desiredAudio,
                  this.desiredQuality,
                  'camera'
                );
              }
              return;
            }
          }
        }

        if (codecId) {
          const codecStat = report.get(codecId);
          if (codecStat && codecStat.mimeType) {
            codec = String(codecStat.mimeType).replace('video/', '');
          }
        }

        this.callbacks.onStatsUpdate({
          rttMs,
          bitrateKbps: Math.max(0, bitrateKbps),
          fps,
          width,
          height,
          packetsLost,
          codec,
          dtlsState,
          localFingerprint: this.localSdpFingerprint,
          remoteFingerprint: this.remoteSdpFingerprint,
        });
      } catch {
        // Ignore
      }
    }, 1000);
  }

  private stopStatsMonitor(): void {
    if (this.statsTimer !== null) {
      window.clearInterval(this.statsTimer);
      this.statsTimer = null;
    }
    this.callbacks.onStatsUpdate(null);
  }

  public captureSnapshot(videoEl: HTMLVideoElement, deviceName: string): SnapshotItem | null {
    const width = videoEl.videoWidth;
    const height = videoEl.videoHeight;
    if (!width || !height) return null;

    const canvas = document.createElement('canvas');
    canvas.width = width;
    canvas.height = height;
    const ctx = canvas.getContext('2d');
    if (!ctx) return null;

    ctx.drawImage(videoEl, 0, 0, width, height);

    const stamp = new Date().toLocaleString('fr-FR');
    const label = `SENTINELCAM • ${deviceName.toUpperCase()} • ${stamp}`;
    ctx.font = `600 ${Math.max(13, Math.round(height * 0.022))}px "JetBrains Mono", monospace`;
    const metrics = ctx.measureText(label);
    const padX = 12;
    const boxH = Math.max(26, Math.round(height * 0.042));
    ctx.fillStyle = 'rgba(5, 8, 15, 0.72)';
    ctx.fillRect(14, height - boxH - 14, metrics.width + padX * 2, boxH);
    ctx.fillStyle = '#34d399';
    ctx.fillText(label, 14 + padX, height - 14 - Math.round(boxH * 0.28));

    const dataUrl = canvas.toDataURL('image/png');
    const item: SnapshotItem = {
      id: randomHex(6),
      dataUrl,
      timestamp: Date.now(),
      deviceName,
      width,
      height,
    };

    const link = document.createElement('a');
    link.href = dataUrl;
    link.download = `SentinelCam_${deviceName.replace(/\s+/g, '_')}_${Date.now()}.png`;
    document.body.appendChild(link);
    link.click();
    document.body.removeChild(link);

    return item;
  }

  private blobToBase64(blob: Blob): Promise<string> {
    return new Promise((resolve, reject) => {
      const reader = new FileReader();
      reader.onloadend = () => {
        const res = typeof reader.result === 'string' ? reader.result : '';
        const comma = res.indexOf(',');
        resolve(comma >= 0 ? res.slice(comma + 1) : res);
      };
      reader.onerror = () => reject(reader.error || new Error('FileReader error'));
      reader.readAsDataURL(blob);
    });
  }

  private async handleP2pChannelMessage(rawData: unknown): Promise<void> {
    try {
      // 1) Native zero-Base64 binary P2P packet ("SC" magic = 0x53 0x43)
      let binBuf: ArrayBuffer | null = null;
      if (rawData instanceof ArrayBuffer) {
        binBuf = rawData;
      } else if (typeof Blob !== 'undefined' && rawData instanceof Blob) {
        binBuf = await rawData.arrayBuffer();
      }

      if (binBuf && binBuf.byteLength >= 4) {
        const view = new Uint8Array(binBuf);
        if (view[0] === 0x53 && view[1] === 0x43) {
          const hdrLen = (view[2] << 8) | view[3];
          if (hdrLen > 0 && 4 + hdrLen <= view.byteLength) {
            const hdrStr = new TextDecoder().decode(view.subarray(4, 4 + hdrLen));
            const hdr = JSON.parse(hdrStr) as {
              id?: string;
              k?: string;
              req?: string;
              item?: string;
              mime?: string;
              idx?: number;
              tot?: number;
              w?: number;
              h?: number;
              sz?: number;
              tm?: boolean;
              cd?: boolean;
              si?: boolean;
              kl?: boolean;
              ka?: boolean;
              br?: number;
              rot?: 'auto' | 'portrait' | 'landscape';
              app?: string;
              pkg?: string;
            };
            const id = String(hdr.id || '');
            const idx = Number(hdr.idx ?? 0);
            const tot = Math.max(1, Math.min(2000, Number(hdr.tot ?? 1)));
            if (!id) return;

            const payloadCopy = new Uint8Array(new ArrayBuffer(view.byteLength - (4 + hdrLen)));
            payloadCopy.set(view.subarray(4 + hdrLen));

            let bucket = this.p2pBinaryReassembly.get(id);
            if (!bucket) {
              if (this.p2pBinaryReassembly.size > 6) this.p2pBinaryReassembly.clear();
              bucket = {
                kind: String(hdr.k || ''),
                requestId: String(hdr.req || ''),
                itemId: String(hdr.item || ''),
                mimeType: String(hdr.mime || 'application/octet-stream'),
                total: tot,
                received: 0,
                parts: new Array<Uint8Array<ArrayBuffer> | undefined>(tot),
                meta:
                  idx === 0
                    ? {
                        w: hdr.w,
                        h: hdr.h,
                        sz: hdr.sz,
                        tm: hdr.tm,
                        cd: hdr.cd,
                        si: hdr.si,
                        kl: hdr.kl,
                        ka: hdr.ka,
                        br: hdr.br,
                        rot: hdr.rot,
                        app: hdr.app,
                        pkg: hdr.pkg,
                      }
                    : undefined,
              };
              this.p2pBinaryReassembly.set(id, bucket);
            } else if (idx === 0 && !bucket.meta) {
              bucket.meta = {
                w: hdr.w,
                h: hdr.h,
                sz: hdr.sz,
                tm: hdr.tm,
                cd: hdr.cd,
                si: hdr.si,
                kl: hdr.kl,
                ka: hdr.ka,
                br: hdr.br,
                rot: hdr.rot,
                app: hdr.app,
                pkg: hdr.pkg,
              };
            }

            if (idx >= 0 && idx < bucket.total && bucket.parts[idx] === undefined) {
              bucket.parts[idx] = payloadCopy;
              bucket.received++;
            }

            if (bucket.kind === 'recording_file') {
              this.callbacks.onRecordingFileProgress?.({
                recordingId: bucket.itemId,
                received: bucket.received,
                total: bucket.total,
              });
            }

            if (bucket.received >= bucket.total) {
              this.p2pBinaryReassembly.delete(id);
              const blobParts: BlobPart[] = [];
              for (const part of bucket.parts) {
                if (part) blobParts.push(part);
              }
              const blob = new Blob(blobParts, { type: bucket.mimeType });
              if (bucket.kind === 'remote_frame') {
                // Zero-copy Blob URL (< 0.3ms decode, zero Base64 overhead!)
                const blobUrl = URL.createObjectURL(blob);
                this.callbacks.onRemoteScreenFrameData?.({
                  type: 'DATA_REMOTE_SCREEN_FRAME',
                  requestId: bucket.requestId,
                  blobUrl,
                  mimeType: bucket.mimeType,
                  width: Number(bucket.meta?.w ?? 0),
                  height: Number(bucket.meta?.h ?? 0),
                  frameBytes: bucket.meta?.sz ?? blob.size,
                  frameHash: bucket.itemId || undefined,
                  touchMuted: bucket.meta?.tm,
                  curtainDimmed: bucket.meta?.cd,
                  screenInteractive: bucket.meta?.si,
                  keyguardLocked: bucket.meta?.kl,
                  keepAwake: bucket.meta?.ka,
                  brightnessPct: bucket.meta?.br,
                  rotationMode: bucket.meta?.rot,
                  activeAppName: bucket.meta?.app,
                  activeAppPackage: bucket.meta?.pkg,
                  ts: Date.now(),
                });
                return;
              }
              const base64 = await this.blobToBase64(blob);
              if (bucket.kind === 'recording_file') {
                this.callbacks.onRecordingFileData?.({
                  recordingId: bucket.itemId,
                  mimeType: bucket.mimeType,
                  base64,
                });
              } else if (bucket.kind === 'gallery_media') {
                this.callbacks.onGalleryPhotoData?.({
                  mediaId: bucket.itemId,
                  mimeType: bucket.mimeType,
                  base64,
                });
              }
            }
            return;
          }
        }
      }

      // 2) Standard JSON / chunked-JSON P2P packet
      const rawStr =
        typeof rawData === 'string'
          ? rawData
          : binBuf
            ? new TextDecoder().decode(binBuf)
            : '';
      if (!rawStr) return;
      const parsed = JSON.parse(rawStr) as Record<string, unknown>;
      if (typeof parsed._p2pId === 'string') {
        const id = parsed._p2pId;
        const idx = Number(parsed._p2pIdx ?? 0);
        const tot = Math.max(1, Math.min(900, Number(parsed._p2pTot ?? 1)));
        const slice = String(parsed.d ?? '');
        let bucket = this.p2pReassembly.get(id);
        if (!bucket) {
          if (this.p2pReassembly.size > 8) this.p2pReassembly.clear();
          bucket = { total: tot, parts: new Array<string | undefined>(tot) };
          this.p2pReassembly.set(id, bucket);
        }
        if (idx >= 0 && idx < bucket.total) {
          bucket.parts[idx] = slice;
        }
        if (bucket.parts.every((p) => p !== undefined)) {
          this.p2pReassembly.delete(id);
          const fullMsg = JSON.parse(bucket.parts.join('')) as SignalMessage;
          void this.handleSignalMessage(fullMsg, 'sess');
        }
      } else if (parsed && typeof parsed.type === 'string') {
        void this.handleSignalMessage(parsed as unknown as SignalMessage, 'sess');
      }
    } catch {
      // Ignore malformed P2P frame
    }
  }

  private closePeerConnectionOnly(): void {
    this.stopStatsMonitor();
    this.activeSessionId = '';
    this.talkieAudioSender = null;
    if (this.p2pChannel) {
      try {
        this.p2pChannel.onopen = null;
        this.p2pChannel.onclose = null;
        this.p2pChannel.onmessage = null;
        this.p2pChannel.close();
      } catch {
        // Ignore
      }
      this.p2pChannel = null;
      this.callbacks.onP2pStateChange?.(false);
    }
    this.p2pReassembly.clear();
    this.p2pBinaryReassembly.clear();
    if (this.pc) {
      try {
        this.pc.ontrack = null;
        this.pc.onicecandidate = null;
        this.pc.onconnectionstatechange = null;
        this.pc.close();
      } catch {
        // Ignore
      }
      this.pc = null;
    }
    this.remoteStream = null;
    this.callbacks.onRemoteStream(null);
  }

  public disconnect(): void {
    this.desiredStreaming = false;
    this.talkieActive = false;
    this.startedIntercomOnlySession = false;
    this.stopMicVuMeter();
    this.callbacks.onTalkieStateChange?.(false);

    if (this.localMicStream) {
      this.localMicStream.getTracks().forEach((t) => t.stop());
      this.localMicStream = null;
    }
    if (this.silentAudioTrack) {
      this.silentAudioTrack.stop();
      this.silentAudioTrack = null;
    }
    if (this.silentAudioCtx) {
      void this.silentAudioCtx.close().catch(() => {});
      this.silentAudioCtx = null;
    }

    if (this.visibilityListener && typeof document !== 'undefined') {
      document.removeEventListener('visibilitychange', this.visibilityListener);
      this.visibilityListener = null;
    }

    if (this.retryTimer !== null) {
      window.clearInterval(this.retryTimer);
      this.retryTimer = null;
    }
    if (this.streamRecoverTimer !== null) {
      window.clearTimeout(this.streamRecoverTimer);
      this.streamRecoverTimer = null;
    }
    if (this.ecdhCleanupTimer !== null) {
      window.clearTimeout(this.ecdhCleanupTimer);
      this.ecdhCleanupTimer = null;
    }
    this.pendingHello = null;
    this.ecdhPairsByNonce.clear();
    this.lastDeviceActivityMs = 0;
    this.closePeerConnectionOnly();
    if (this.signaling) {
      this.signaling.destroy();
      this.signaling = null;
    }
    this.authenticated = false;
    this.callbacks.onStateChange('offline');
  }
}
