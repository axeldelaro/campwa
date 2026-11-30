import React, { useEffect, useRef, useState } from 'react';
import {
  AlertTriangle,
  ArrowLeft,
  Battery,
  BatteryCharging,
  BookUser,
  Camera,
  CameraOff,
  Download,
  Flashlight,
  Globe,
  Image as ImageIcon,
  LayoutGrid,
  MapPin,
  Maximize2,
  MessageSquare,
  Mic,
  MicOff,
  Monitor,
  Moon,
  Power,
  RefreshCw,
  Shield,
  Sun,
  Video,
  Volume2,
  VolumeX,
  X,
} from 'lucide-react';
import { normalizePairingCode } from '../crypto/cryptoEngine';
import { removePairedDevice } from '../services/deviceVault';
import {
  loadParentAccountSession,
  loginParentAccount,
  logoutParentAccount,
  registerParentAccount,
  removeAccountChild,
  renameAccountChild,
  syncParentAccountLive,
  upsertAccountChild,
  type ChildLiveStatus,
  type ParentAccountSession,
} from '../services/parentAccountService';
import { ParentPairingSession } from '../services/parentPairingService';
import type { BrokerHealth } from '../services/signalingService';
import { SentinelWebRtcController } from '../services/webrtcController';
import type {
  ActiveAccessGrant,
  AppUsageEntry,
  AuthErrMsg,
  CameraFacingMode,
  DataScreenTimeMsg,
  DataSystemStatusMsg,
  DeviceTelemetry,
  GalleryAlbumItem,
  GalleryPhotoItem,
  MediaSourceMode,
  PortalOperationalState,
  SharedContactItem,
  SharedLocationData,
  SmsMessageItem,
  SmsThreadItem,
  SnapshotItem,
} from '../types/sentinel';
import { ContactsTab } from './ContactsTab';
import { DnsFirewallCard } from './DnsFirewallCard';
import { GalleryTab } from './GalleryTab';
import { MobileHomeView } from './MobileHomeView';
import { ParentFamilyHub } from './ParentFamilyHub';
import { SimpleLocationView } from './SimpleLocationView';
import { SmsMessagesTab } from './SmsMessagesTab';
import { SystemCommandCard } from './SystemCommandCard';

interface ControlStationViewProps {
  onBrokerHealthChange: (connected: boolean, brokers: BrokerHealth[]) => void;
  onSessionOpenChange?: (open: boolean) => void;
  initialCode?: string | null;
}

type ViewerTab = 'home' | 'mdm' | 'location' | 'sms' | 'media';

const THEME_KEY = 'sentinelcam_ui_theme_v27';

export const ControlStationView: React.FC<ControlStationViewProps> = ({
  onBrokerHealthChange,
  onSessionOpenChange,
  initialCode,
}) => {
  const [activeCode, setActiveCode] = useState('');
  const [account, setAccount] = useState<ParentAccountSession | null>(() =>
    loadParentAccountSession()
  );
  const accountRef = useRef<ParentAccountSession | null>(account);
  accountRef.current = account;
  const [liveStatuses, setLiveStatuses] = useState<Record<string, ChildLiveStatus>>({});
  const [accountSyncing, setAccountSyncing] = useState(false);

  const [portalState, setPortalState] = useState<PortalOperationalState>('offline');
  const [telemetry, setTelemetry] = useState<DeviceTelemetry | null>(null);
  const [sessionConnected, setSessionConnected] = useState(false);
  const [connectedDeviceName, setConnectedDeviceName] = useState('');
  const [authError, setAuthError] = useState<AuthErrMsg | null>(null);
  const [streamNotice, setStreamNotice] = useState<string | null>(null);
  const [pushSentFeedback, setPushSentFeedback] = useState<string | null>(null);
  const [accessGrant, setAccessGrant] = useState<ActiveAccessGrant | null>(null);
  const [nowMs, setNowMs] = useState(() => Date.now());
  const [offlineQueueCount, setOfflineQueueCount] = useState(0);

  // Clean 5-Tab Mobile-First Navigation
  const [viewerTab, setViewerTab] = useState<ViewerTab>('home');
  const [mdmSubTab, setMdmSubTab] = useState<'mdm' | 'dns'>('mdm');
  const [commsSubTab, setCommsSubTab] = useState<'sms' | 'contacts'>('sms');
  const [smsComposeTarget, setSmsComposeTarget] = useState<{
    phone: string;
    name: string;
    nonce: number;
  } | null>(null);
  const [mediaSubTab, setMediaSubTab] = useState<'photos' | 'camera'>('photos');
  const [darkMode, setDarkMode] = useState<boolean>(() => {
    try {
      return document.documentElement.classList.contains('dark') || localStorage.getItem(THEME_KEY) === 'dark';
    } catch {
      return false;
    }
  });

  // System & MDM State
  const [systemStatus, setSystemStatus] = useState<DataSystemStatusMsg | null>(null);
  const [systemStatusLoading, setSystemStatusLoading] = useState(false);

  // Add Child Pairing (6-char code + MDM QR)
  const [pairingActiveCode, setPairingActiveCode] = useState<string | null>(null);
  const [pairingStatus, setPairingStatus] = useState<string | null>(null);
  const [pairingMdmSession, setPairingMdmSession] = useState<{
    pairCode: string;
    deviceCode: string;
    familyKey: string;
    adminPin: string;
    childName: string;
  } | null>(null);
  const pairingSessionRef = useRef<ParentPairingSession | null>(null);

  // SMS State
  const [smsThreads, setSmsThreads] = useState<SmsThreadItem[]>([]);
  const [smsThreadsLoading, setSmsThreadsLoading] = useState(false);
  const [smsThreadsError, setSmsThreadsError] = useState<string | null>(null);
  const [activeSmsThread, setActiveSmsThread] = useState<SmsThreadItem | null>(null);
  const activeSmsThreadRef = useRef<SmsThreadItem | null>(null);
  activeSmsThreadRef.current = activeSmsThread;
  const [smsMessages, setSmsMessages] = useState<SmsMessageItem[]>([]);
  const [smsMessagesLoading, setSmsMessagesLoading] = useState(false);
  const [smsMessagesError, setSmsMessagesError] = useState<string | null>(null);
  const [smsSending, setSmsSending] = useState(false);
  const [smsSendFeedback, setSmsSendFeedback] = useState<{ ok: boolean; text: string } | null>(null);
  const [contacts, setContacts] = useState<SharedContactItem[]>([]);
  const [contactsLoading, setContactsLoading] = useState(false);
  const [contactsError, setContactsError] = useState<string | null>(null);

  // Photo Gallery + Quarantine Vault
  const [galleryItems, setGalleryItems] = useState<GalleryPhotoItem[]>([]);
  const [quarantineItems, setQuarantineItems] = useState<GalleryPhotoItem[]>([]);
  const [galleryAlbums, setGalleryAlbums] = useState<GalleryAlbumItem[]>([]);
  const [galleryAlbum, setGalleryAlbum] = useState('');
  const [galleryPage, setGalleryPage] = useState(0);
  const [galleryTotal, setGalleryTotal] = useState(0);
  const [quarantineCount, setQuarantineCount] = useState(0);
  const [galleryHasMore, setGalleryHasMore] = useState(false);
  const [galleryLoading, setGalleryLoading] = useState(false);
  const [quarantineLoading, setQuarantineLoading] = useState(false);
  const [galleryError, setGalleryError] = useState<string | null>(null);
  const [galleryCanManageFiles, setGalleryCanManageFiles] = useState(true);
  const [galleryActionBusy, setGalleryActionBusy] = useState(false);
  const [galleryActionFeedback, setGalleryActionFeedback] = useState<{ ok: boolean; text: string } | null>(null);
  const pendingGalleryTargetIdRef = useRef<string | null>(null);
  const [lightboxPhoto, setLightboxPhoto] = useState<{
    item: GalleryPhotoItem;
    base64?: string;
    loading: boolean;
    error?: string;
  } | null>(null);

  // Simple Location Ping State
  const [locationData, setLocationData] = useState<SharedLocationData | null>(null);
  const [locationLoading, setLocationLoading] = useState(false);
  const [locationError, setLocationError] = useState<string | null>(null);

  // Screen Time & Parental Rules
  const [screenTime, setScreenTime] = useState<DataScreenTimeMsg | null>(null);
  const [screenTimeLoading, setScreenTimeLoading] = useState(false);
  const [controlFeedback, setControlFeedback] = useState<{ ok: boolean; text: string } | null>(null);

  // Live Camera / Screen / Talkie
  const [mediaMode, setMediaMode] = useState<MediaSourceMode>('camera');
  const [cameraFacing, setCameraFacing] = useState<CameraFacingMode>('front');
  const [remoteMicEnabled, setRemoteMicEnabled] = useState(false);
  const [localAudioMuted, setLocalAudioMuted] = useState(false);
  const [talkieActive, setTalkieActive] = useState(false);
  const [talkieLocked, setTalkieLocked] = useState(false);
  const [snapshots, setSnapshots] = useState<SnapshotItem[]>([]);

  const videoRef = useRef<HTMLVideoElement | null>(null);
  const videoContainerRef = useRef<HTMLDivElement | null>(null);
  const controllerRef = useRef<SentinelWebRtcController | null>(null);
  const autoConnectedInitialRef = useRef(false);
  const pendingUnpairCodeRef = useRef<string | null>(null);
  const unpairFallbackTimerRef = useRef<number | null>(null);

  const isSessionOpen = sessionConnected || portalState === 'standby' || portalState === 'streaming';

  useEffect(() => {
    onSessionOpenChange?.(isSessionOpen);
  }, [isSessionOpen, onSessionOpenChange]);

  useEffect(() => {
    const t = window.setInterval(() => setNowMs(Date.now()), 1000);
    return () => window.clearInterval(t);
  }, []);

  const toggleTheme = () => {
    setDarkMode((prev) => {
      const next = !prev;
      const root = document.documentElement;
      if (next) root.classList.add('dark');
      else root.classList.remove('dark');
      try {
        localStorage.setItem(THEME_KEY, next ? 'dark' : 'light');
      } catch {
        // Ignore storage errors
      }
      return next;
    });
  };

  useEffect(() => {
    const ctrl = new SentinelWebRtcController({
      onStateChange: (st) => setPortalState(st),
      onBrokerHealth: (connected, brokers) => onBrokerHealthChange(connected, brokers),
      onTelemetry: (t) => {
        setTelemetry(t);
        setCameraFacing(t.cameraFacing);
        if (t.mediaMode) setMediaMode(t.mediaMode);
        setRemoteMicEnabled(t.micEnabled);
        if (t.accessRole) {
          setAccessGrant((prev) => ({
            role: t.accessRole ?? prev?.role ?? 'owner',
            name: t.accessName ?? prev?.name ?? 'Administrateur',
            expiresAt: t.accessExpiresAt !== undefined ? t.accessExpiresAt : (prev?.expiresAt ?? null),
            allowAudio: t.allowAudio ?? prev?.allowAudio ?? true,
            allowSwitchCamera: t.allowSwitchCamera ?? prev?.allowSwitchCamera ?? true,
            allowScreenShare: t.allowScreenShare ?? prev?.allowScreenShare ?? false,
            allowContacts: t.allowContacts ?? prev?.allowContacts ?? false,
            allowLocation: t.allowLocation ?? prev?.allowLocation ?? false,
            allowDeviceInfo: t.allowDeviceInfo ?? prev?.allowDeviceInfo ?? true,
            allowIntercom: t.allowIntercom ?? prev?.allowIntercom ?? true,
            allowSmsRelay: t.allowSmsRelay ?? prev?.allowSmsRelay ?? false,
            allowDeviceControl: t.allowDeviceControl ?? prev?.allowDeviceControl ?? true,
          }));
        }
      },
      onAuthSuccess: (info) => {
        setAuthError(null);
        setStreamNotice(null);
        setAccessGrant(info.accessGrant);
        setSessionConnected(true);
        setConnectedDeviceName(info.deviceName);
        if (info.accessGrant.allowDeviceControl) {
          setViewerTab('home');
          setScreenTimeLoading(true);
          void ctrl.requestScreenTime();
          window.setTimeout(() => setScreenTimeLoading(false), 8000);
        } else {
          setViewerTab('media');
          setMediaSubTab('camera');
        }
      },
      onAuthError: (err) => {
        setAuthError(err);
        if (err.reason === 'ACCESS_EXPIRED' || err.reason === 'ACCESS_REVOKED') {
          setSessionConnected(false);
          setAccessGrant(null);
          setTelemetry(null);
        }
      },
      onRemoteStream: (stream) => {
        if (videoRef.current) {
          videoRef.current.srcObject = stream;
          if (stream) {
            setStreamNotice(null);
            void videoRef.current.play().catch(() => {});
          }
        }
      },
      onStatsUpdate: () => {},
      onContactsData: (data) => {
        setContactsLoading(false);
        if (data.error) {
          setContactsError(data.error);
        } else {
          setContactsError(null);
          setContacts(data.contacts || []);
        }
      },
      onSmsThreadsData: (data) => {
        setSmsThreadsLoading(false);
        if (data.error) setSmsThreadsError(data.error);
        else {
          setSmsThreadsError(null);
          setSmsThreads(data.threads || []);
        }
      },
      onSmsMessagesData: (data) => {
        setSmsMessagesLoading(false);
        if (data.error) setSmsMessagesError(data.error);
        else {
          setSmsMessagesError(null);
          setSmsMessages(data.messages || []);
        }
      },
      onSmsResult: (res) => {
        setSmsSending(false);
        if (res.success) {
          setSmsSendFeedback({ ok: true, text: 'SMS envoyé.' });
          window.setTimeout(() => setSmsSendFeedback(null), 2500);
          window.setTimeout(() => {
            const cur = activeSmsThreadRef.current;
            if (cur) void ctrl.requestSmsMessages(cur.threadId, cur.address);
            void ctrl.requestSmsThreads();
          }, 1400);
        } else {
          setSmsSendFeedback({ ok: false, text: res.error || 'Échec de l’envoi.' });
        }
      },
      onLocationData: (data) => {
        setLocationLoading(false);
        if (data.error || !data.location) {
          setLocationError(data.error || 'Position indisponible pour le moment.');
        } else {
          setLocationError(null);
          setLocationData(data.location);
        }
      },
      onScreenTimeData: (data) => {
        setScreenTimeLoading(false);
        setScreenTime(data);
        if (data.error) setControlFeedback({ ok: false, text: data.error });
      },
      onControlResult: (res) => {
        if (res.action.startsWith('gallery_')) {
          setGalleryActionBusy(false);
          setGalleryActionFeedback({
            ok: res.success,
            text: res.error || (res.success ? 'Action appliquée.' : 'Action impossible.'),
          });
          if (res.success) {
            const targetId = pendingGalleryTargetIdRef.current;
            pendingGalleryTargetIdRef.current = null;
            if (targetId) {
              setGalleryItems((prev) => prev.filter((p) => p.id !== targetId));
              setQuarantineItems((prev) => prev.filter((p) => p.id !== targetId));
            }
            setLightboxPhoto(null);
            void ctrl.requestGallery(0, '', 18);
            void ctrl.performGalleryAction('list_quarantine');
          }
          return;
        }
        if (res.action === 'unpair_decision' && res.success && pendingUnpairCodeRef.current) {
          const targetCode = pendingUnpairCodeRef.current;
          setControlFeedback({
            ok: true,
            text: res.error || 'Appareil dissocié.',
          });
          window.setTimeout(() => finalizeUnpairCleanup(targetCode), 350);
          return;
        }
        if (res.success) {
          const labels: Record<string, string> = {
            lock_screen: 'Écran éteint.',
            clear_locks: 'Toutes les applis ont été débloquées.',
            set_admin_pin: 'Code PIN mis à jour.',
            app_quota: 'Quota enregistré.',
            anti_bypass: 'Réglage Play Store mis à jour.',
            time_request: 'Réponse envoyée.',
            flash_screen: res.error || 'Affiché sur l’écran.',
            system_control: res.error || 'Commande MDM appliquée.',
            advanced_controls: res.error || 'Réglage appliqué.',
          };
          setControlFeedback({ ok: true, text: labels[res.action] || 'Enregistré.' });
        } else {
          setControlFeedback({ ok: false, text: res.error || 'Action refusée.' });
        }
      },
      onGalleryData: (data) => {
        setGalleryLoading(false);
        if (data.error) {
          setGalleryError(data.error);
        } else {
          setGalleryError(null);
          setGalleryAlbums(data.albums || []);
          setGalleryTotal(data.totalCount ?? 0);
          if (data.quarantineCount !== undefined) setQuarantineCount(data.quarantineCount);
          if (data.canManageFiles !== undefined) setGalleryCanManageFiles(Boolean(data.canManageFiles));
          setGalleryHasMore(Boolean(data.hasMore));
          setGalleryPage(data.page ?? 0);
          setGalleryItems((prev) =>
            data.page > 0 ? [...prev, ...(data.items || [])] : data.items || []
          );
        }
      },
      onQuarantineListData: (data) => {
        setQuarantineLoading(false);
        if (!data.error) {
          setQuarantineItems(data.items || []);
          setQuarantineCount(data.totalCount ?? data.items?.length ?? 0);
        }
      },
      onGalleryPhotoData: (info) => {
        setLightboxPhoto((prev) => {
          if (!prev || prev.item.id !== info.mediaId) return prev;
          return { ...prev, loading: false, base64: info.base64, error: info.error };
        });
      },
      onSystemStatusData: (data) => {
        setSystemStatusLoading(false);
        setSystemStatus(data);
      },
      onStreamError: (msg) => setStreamNotice(msg),
      onTalkieStateChange: (active) => {
        setTalkieActive(active);
        if (!active) setTalkieLocked(false);
      },
      onTalkieLevel: () => {},
      onOfflineQueueChange: (count) => setOfflineQueueCount(count),
    });

    controllerRef.current = ctrl;
    return () => {
      pairingSessionRef.current?.stop();
      ctrl.disconnect();
    };
  }, [onBrokerHealthChange]);

  useEffect(() => {
    if (!initialCode || autoConnectedInitialRef.current) return;
    const clean = normalizePairingCode(initialCode);
    if (clean.length === 6) {
      autoConnectedInitialRef.current = true;
      setActiveCode(clean);
      void controllerRef.current?.connectToPortal(clean, false);
    }
  }, [initialCode]);

  const fullCode = activeCode;

  const handleSyncAccountLive = async (targetSession = accountRef.current) => {
    if (!targetSession) return;
    setAccountSyncing(true);
    try {
      const { session: synced, liveStatuses: fresh } = await syncParentAccountLive(
        targetSession,
        (st) => setLiveStatuses((prev) => ({ ...prev, [st.deviceCode]: st }))
      );
      setAccount(synced);
      setLiveStatuses((prev) => ({ ...prev, ...fresh }));
    } finally {
      setAccountSyncing(false);
    }
  };

  useEffect(() => {
    if (account && !sessionConnected && portalState === 'offline') {
      void handleSyncAccountLive(account);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [account?.email]);

  const handleConnect = async (targetCode: string) => {
    const normalized = normalizePairingCode(targetCode);
    if (normalized.length !== 6) return;

    setAuthError(null);
    setStreamNotice(null);
    setPushSentFeedback(null);
    setViewerTab('home');
    setMdmSubTab('mdm');
    setCommsSubTab('sms');
    setSmsComposeTarget(null);
    setMediaSubTab('photos');
    setSmsThreads([]);
    setActiveSmsThread(null);
    setSmsMessages([]);
    setSystemStatus(null);
    setContacts([]);
    setContactsError(null);
    setGalleryItems([]);
    setQuarantineItems([]);
    setGalleryCanManageFiles(true);
    setGalleryActionBusy(false);
    setGalleryActionFeedback(null);
    setLocationData(null);
    setLocationError(null);
    setScreenTime(null);
    setControlFeedback(null);
    setActiveCode(normalized);
    try {
      await controllerRef.current?.connectToPortal(normalized, false);
    } catch {
      // Handled by callbacks
    }
  };

  const handleSendPushInvite = async () => {
    if (fullCode.length !== 6) return;
    setPushSentFeedback('Réveil envoyé…');
    await controllerRef.current?.sendServerlessPushInvitation(fullCode);
    setPushSentFeedback('Signal de réveil envoyé.');
    window.setTimeout(() => setPushSentFeedback(null), 3500);
  };

  const handleDisconnect = () => {
    setTalkieLocked(false);
    setTalkieActive(false);
    const prevCode = fullCode;
    controllerRef.current?.disconnect();
    setTelemetry(null);
    setSessionConnected(false);
    setConnectedDeviceName('');
    setAccessGrant(null);
    setStreamNotice(null);
    setActiveCode('');
    if (prevCode && !accountRef.current) {
      removePairedDevice(prevCode);
    }
    if (accountRef.current) {
      void handleSyncAccountLive(accountRef.current);
    }
  };

  const handleLoginParentAccount = async (email: string, password: string) => {
    const { session, liveStatuses: fresh } = await loginParentAccount({
      email,
      password,
      onLiveChild: (st) => setLiveStatuses((prev) => ({ ...prev, [st.deviceCode]: st })),
    });
    setAccount(session);
    setLiveStatuses(fresh);
  };

  const handleRegisterParentAccount = async (
    email: string,
    password: string,
    displayName: string
  ) => {
    const session = await registerParentAccount({ email, password, displayName });
    setAccount(session);
    setLiveStatuses({});
  };

  const handleLogoutParentAccount = () => {
    pairingSessionRef.current?.stop();
    setPairingActiveCode(null);
    setPairingStatus(null);
    logoutParentAccount();
    setAccount(null);
    setLiveStatuses({});
  };

  const handleRenameChild = async (code: string, newName: string) => {
    if (!accountRef.current) return;
    const updated = await renameAccountChild(accountRef.current, code, newName);
    setAccount(updated);
  };

  const handleRemoveChild = async (code: string) => {
    removePairedDevice(code);
    setLiveStatuses((prev) => {
      const next = { ...prev };
      delete next[code];
      return next;
    });
    if (!accountRef.current) return;
    const updated = await removeAccountChild(accountRef.current, code);
    setAccount(updated);
  };

  const handleStartAddChild = async (childName: string, adminPin: string) => {
    const curAccount = accountRef.current;
    if (!curAccount) return;
    pairingSessionRef.current?.stop();
    const session = new ParentPairingSession({
      familyKey: curAccount.familyKey,
      adminPin,
      onStatus: (msg) => setPairingStatus(msg),
      onPaired: (info) => {
        setPairingActiveCode(null);
        setPairingStatus(null);
        setPairingMdmSession(null);
        const now = Date.now();
        if (accountRef.current) {
          void upsertAccountChild(accountRef.current, {
            pairingCode: info.deviceCode,
            deviceId: info.deviceId,
            deviceName: info.deviceName,
            childName: childName.trim() || info.deviceName,
            pairedAt: now,
            lastConnectedAt: now,
          }).then((updated) => setAccount(updated));
        }
        void handleConnect(info.deviceCode);
      },
    });
    pairingSessionRef.current = session;
    setPairingActiveCode(session.getCode());
    setPairingMdmSession({
      pairCode: session.getCode(),
      deviceCode: session.getAssignedDeviceCode(),
      familyKey: session.getFamilyKey(),
      adminPin: session.getAdminPin(),
      childName: childName.trim() || `Enfant ${(curAccount.children.length ?? 0) + 1}`,
    });
    setPairingStatus('En attente du smartphone…');
    await session.start();
  };

  const handlePreRegisterMdmChild = async () => {
    const meta = pairingMdmSession;
    const curAccount = accountRef.current;
    if (!meta || !curAccount) return;
    const now = Date.now();
    const updated = await upsertAccountChild(curAccount, {
      pairingCode: meta.deviceCode,
      deviceId: `mdm-${meta.deviceCode.toLowerCase()}`,
      deviceName: `${meta.childName} (MDM)`,
      childName: meta.childName,
      pairedAt: now,
      lastConnectedAt: now,
    });
    setAccount(updated);
    handleCancelParentPairing();
  };

  const handleCancelParentPairing = () => {
    pairingSessionRef.current?.stop();
    pairingSessionRef.current = null;
    setPairingActiveCode(null);
    setPairingMdmSession(null);
    setPairingStatus(null);
  };

  const finalizeUnpairCleanup = (codeToRemove: string) => {
    if (unpairFallbackTimerRef.current !== null) {
      window.clearTimeout(unpairFallbackTimerRef.current);
      unpairFallbackTimerRef.current = null;
    }
    pendingUnpairCodeRef.current = null;
    if (codeToRemove.length === 6) {
      removePairedDevice(codeToRemove);
      if (accountRef.current) {
        void removeAccountChild(accountRef.current, codeToRemove).then((updated) =>
          setAccount(updated)
        );
      }
    }
    handleDisconnect();
  };

  const handleRespondUnpair = async (approve: boolean) => {
    setControlFeedback(null);
    if (approve) {
      const codeToRemove = fullCode;
      pendingUnpairCodeRef.current = codeToRemove;
      setControlFeedback({ ok: true, text: 'Révocation des droits sur le téléphone…' });
      await controllerRef.current?.respondUnpairRequest(true);
      if (unpairFallbackTimerRef.current !== null) {
        window.clearTimeout(unpairFallbackTimerRef.current);
      }
      unpairFallbackTimerRef.current = window.setTimeout(() => {
        if (pendingUnpairCodeRef.current === codeToRemove) {
          finalizeUnpairCleanup(codeToRemove);
        }
      }, 2200);
    } else {
      await controllerRef.current?.respondUnpairRequest(false);
    }
  };

  const isStreaming = portalState === 'streaming';
  const canUseAudio = accessGrant ? accessGrant.allowAudio : true;
  const canSwitchCam = accessGrant ? accessGrant.allowSwitchCamera : true;
  const canViewScreen = accessGrant ? accessGrant.allowScreenShare : false;
  const canViewLocation = accessGrant ? accessGrant.allowLocation : false;
  const canUseIntercom = accessGrant ? accessGrant.allowIntercom : true;
  const canUseSmsRelay = accessGrant ? accessGrant.allowSmsRelay : false;
  const canUseDeviceControl = accessGrant ? accessGrant.allowDeviceControl : true;

  const handleFetchScreenTime = async () => {
    setScreenTimeLoading(true);
    setControlFeedback(null);
    await controllerRef.current?.requestScreenTime();
    window.setTimeout(() => setScreenTimeLoading(false), 8000);
  };

  const handleFetchSystemStatus = async () => {
    setSystemStatusLoading(true);
    await controllerRef.current?.sendSystemControl({ action: 'get_status' });
    window.setTimeout(() => setSystemStatusLoading(false), 10000);
  };

  const handlePingLocation = async () => {
    setLocationLoading(true);
    setLocationError(null);
    if (fullCode.length === 6 && portalState === 'offline') {
      void controllerRef.current?.sendServerlessPushInvitation(fullCode);
    }
    await controllerRef.current?.requestLocation();
    window.setTimeout(() => setLocationLoading(false), 9000);
  };

  const handleFetchSmsThreads = async () => {
    setSmsThreadsLoading(true);
    setSmsThreadsError(null);
    await controllerRef.current?.requestSmsThreads();
    window.setTimeout(() => setSmsThreadsLoading(false), 10000);
  };

  const handleOpenSmsThread = async (thread: SmsThreadItem) => {
    setActiveSmsThread(thread);
    setSmsMessages([]);
    setSmsMessagesLoading(true);
    setSmsMessagesError(null);
    await controllerRef.current?.requestSmsMessages(thread.threadId, thread.address);
    window.setTimeout(() => setSmsMessagesLoading(false), 10000);
  };

  const handleReplySms = async (address: string, contactName: string, body: string) => {
    setSmsSending(true);
    setSmsSendFeedback(null);
    await controllerRef.current?.sendRemoteSms({
      phoneNumber: address,
      contactName: contactName || undefined,
      message: body,
      includeGpsLink: false,
    });
    window.setTimeout(() => setSmsSending(false), 12000);
  };

  const handleFetchGallery = async (page = 0, album = galleryAlbum) => {
    setGalleryAlbum(album);
    setGalleryLoading(true);
    setGalleryError(null);
    await controllerRef.current?.requestGallery(page, album, 18);
    window.setTimeout(() => setGalleryLoading(false), 12000);
  };

  const handleFetchQuarantine = async () => {
    setQuarantineLoading(true);
    await controllerRef.current?.performGalleryAction('list_quarantine');
    window.setTimeout(() => setQuarantineLoading(false), 10000);
  };

  const handleSelectGalleryPhoto = async (item: GalleryPhotoItem) => {
    setLightboxPhoto({ item, loading: true });
    if (item.quarantined) {
      await controllerRef.current?.performGalleryAction('get_quarantine_photo', item.id);
    } else {
      await controllerRef.current?.requestGalleryPhoto(item.id);
    }
  };

  const handleWakeMedia = async (mode: MediaSourceMode) => {
    setStreamNotice(null);
    setMediaMode(mode);
    await controllerRef.current?.startCameraStream(
      canSwitchCam ? cameraFacing : 'front',
      canUseAudio ? remoteMicEnabled : false,
      'hd',
      mode
    );
  };

  const handleToggleFacing = async () => {
    if (!canSwitchCam) return;
    const nextFacing: CameraFacingMode = cameraFacing === 'front' ? 'back' : 'front';
    setCameraFacing(nextFacing);
    if (isStreaming && mediaMode === 'camera') {
      await controllerRef.current?.switchCamera(nextFacing);
    }
  };

  const handleToggleRemoteMic = async () => {
    if (!canUseAudio) return;
    const next = !remoteMicEnabled;
    setRemoteMicEnabled(next);
    if (isStreaming) {
      await controllerRef.current?.toggleRemoteMicrophone(next);
    }
  };

  const handleCaptureSnapshot = () => {
    if (!videoRef.current || !controllerRef.current) return;
    const snap = controllerRef.current.captureSnapshot(
      videoRef.current,
      activeChildRecord?.childName || telemetry?.deviceName || 'Capture'
    );
    if (snap) setSnapshots((prev) => [snap, ...prev.slice(0, 5)]);
  };

  const handleFullscreen = () => {
    if (!videoContainerRef.current) return;
    if (!document.fullscreenElement) {
      void videoContainerRef.current.requestFullscreen().catch(() => {});
    } else {
      void document.exitFullscreen().catch(() => {});
    }
  };

  const activeChildRecord = account?.children.find((c) => c.pairingCode === fullCode) ?? null;
  const displayChildName =
    activeChildRecord?.childName || telemetry?.deviceName || connectedDeviceName || 'Appareil';
  const isOnline = portalState !== 'offline' && portalState !== 'connecting';

  /* ==================== SCREEN 1: PARENT LOGIN & FAMILY HUB ==================== */
  if (!isSessionOpen) {
    return (
      <ParentFamilyHub
        account={account}
        liveStatuses={liveStatuses}
        syncing={accountSyncing}
        portalState={portalState}
        connectingCode={fullCode}
        authError={authError}
        pushSentFeedback={pushSentFeedback}
        pairingActiveCode={pairingActiveCode}
        pairingStatus={pairingStatus}
        pairingMdmSession={pairingMdmSession}
        onLogin={handleLoginParentAccount}
        onRegister={handleRegisterParentAccount}
        onLogout={handleLogoutParentAccount}
        onSyncLive={() => handleSyncAccountLive()}
        onSelectChild={(code) => void handleConnect(code)}
        onRenameChild={handleRenameChild}
        onRemoveChild={handleRemoveChild}
        onStartAddChild={handleStartAddChild}
        onPreRegisterMdmChild={handlePreRegisterMdmChild}
        onCancelAddChild={handleCancelParentPairing}
        onDirectConnect={(code) => void handleConnect(code)}
        onSendWakePush={() => void handleSendPushInvite()}
        onCancelConnecting={handleDisconnect}
      />
    );
  }

  /* ==================== SCREEN 2: CLEAN MOBILE-FIRST WORKSPACE (5 TABS) ==================== */
  const openTab = (tab: ViewerTab) => {
    setViewerTab(tab);
    if (tab === 'home' && !screenTime && !screenTimeLoading && canUseDeviceControl) {
      void handleFetchScreenTime();
    } else if (tab === 'mdm') {
      if (!systemStatus && !systemStatusLoading) void handleFetchSystemStatus();
      if (!screenTime && !screenTimeLoading) void handleFetchScreenTime();
    } else if (tab === 'location' && !locationData && canViewLocation && !locationLoading) {
      void handlePingLocation();
    } else if (tab === 'sms') {
      if (commsSubTab === 'sms' && smsThreads.length === 0 && !smsThreadsLoading) {
        void handleFetchSmsThreads();
      } else if (commsSubTab === 'contacts' && contacts.length === 0 && !contactsLoading) {
        setContactsLoading(true);
        void controllerRef.current?.requestContacts('');
        window.setTimeout(() => setContactsLoading(false), 8000);
      }
    } else if (tab === 'media' && mediaSubTab === 'photos' && galleryItems.length === 0 && !galleryLoading) {
      void handleFetchGallery(0, '');
    }
  };

  const navItems: Array<{
    id: ViewerTab;
    label: string;
    Icon: typeof LayoutGrid;
    disabled?: boolean;
    badge?: string;
  }> = [
    {
      id: 'home',
      label: 'Contrôle',
      Icon: LayoutGrid,
      disabled: !canUseDeviceControl,
      badge: telemetry?.unpairRequestPending
        ? '!'
        : (telemetry?.pendingRequestsCount ?? 0) > 0
          ? `${telemetry?.pendingRequestsCount}`
          : undefined,
    },
    {
      id: 'mdm',
      label: 'MDM & DNS',
      Icon: Shield,
      disabled: !canUseDeviceControl,
    },
    {
      id: 'location',
      label: 'Position',
      Icon: MapPin,
      disabled: !canViewLocation,
    },
    {
      id: 'sms',
      label: 'Comms',
      Icon: MessageSquare,
    },
    {
      id: 'media',
      label: 'Médias',
      Icon: Camera,
    },
  ];

  const handleGlobalRefresh = () => {
    if (viewerTab === 'home') void handleFetchScreenTime();
    else if (viewerTab === 'mdm') {
      void handleFetchSystemStatus();
      void handleFetchScreenTime();
    } else if (viewerTab === 'location') void handlePingLocation();
    else if (viewerTab === 'sms') {
      if (commsSubTab === 'contacts') {
        setContactsLoading(true);
        void controllerRef.current?.requestContacts('');
        window.setTimeout(() => setContactsLoading(false), 8000);
      } else {
        void handleFetchSmsThreads();
      }
    } else if (viewerTab === 'media' && mediaSubTab === 'photos') void handleFetchGallery(0, galleryAlbum);
  };

  return (
    <div className="min-h-screen pb-24 lg:pb-10">
      {/* SINGLE STICKY TOP APP BAR (ZERO DOUBLE HEADERS!) */}
      <header className="sticky top-0 z-40 border-b border-gray-200/90 bg-white/95 pt-[env(safe-area-inset-top)] backdrop-blur-md dark:border-white/[0.08] dark:bg-[#0b0e14]/95">
        <div className="mx-auto flex h-14 max-w-5xl items-center justify-between gap-2 px-3 sm:px-6">
          <div className="flex min-w-0 items-center gap-2">
            <button
              type="button"
              onClick={handleDisconnect}
              className="inline-flex h-9 w-9 shrink-0 items-center justify-center rounded-xl text-gray-600 transition hover:bg-gray-100 dark:text-gray-300 dark:hover:bg-white/[0.07]"
              title={account ? 'Retour aux appareils gérés' : 'Changer d’appareil'}
            >
              <ArrowLeft className="h-5 w-5" />
            </button>
            <div className="min-w-0">
              <div className="flex items-center gap-1.5">
                <span className="truncate text-sm font-semibold text-gray-900 dark:text-white">
                  {displayChildName}
                </span>
                <span
                  className={`h-2 w-2 shrink-0 rounded-full ${
                    isOnline ? 'bg-emerald-500' : 'bg-gray-400'
                  }`}
                />
              </div>
              <div className="sc-tabular flex items-center gap-2 text-[11px] text-gray-500 dark:text-gray-400">
                {telemetry ? (
                  <span className="inline-flex items-center gap-1">
                    {telemetry.isCharging ? (
                      <BatteryCharging className="h-3 w-3 text-emerald-600" />
                    ) : (
                      <Battery className="h-3 w-3" />
                    )}
                    {telemetry.batteryLevel}%
                  </span>
                ) : (
                  <span>{isOnline ? 'Connecté' : 'Hors ligne'}</span>
                )}
                {telemetry?.networkType && <span>· {telemetry.networkType}</span>}
              </div>
            </div>
          </div>

          <div className="flex shrink-0 items-center gap-1.5">
            <button
              type="button"
              onClick={handleGlobalRefresh}
              className="inline-flex h-9 w-9 items-center justify-center rounded-xl text-gray-600 transition hover:bg-gray-100 dark:text-gray-300 dark:hover:bg-white/[0.07]"
              title="Actualiser"
            >
              <RefreshCw
                className={`h-4 w-4 ${
                  screenTimeLoading || systemStatusLoading || locationLoading ? 'animate-spin' : ''
                }`}
              />
            </button>
            <button
              type="button"
              onClick={toggleTheme}
              className="inline-flex h-9 w-9 items-center justify-center rounded-xl text-gray-600 transition hover:bg-gray-100 dark:text-gray-300 dark:hover:bg-white/[0.07]"
              title={darkMode ? 'Thème clair' : 'Thème sombre'}
            >
              {darkMode ? <Sun className="h-4 w-4 text-amber-400" /> : <Moon className="h-4 w-4" />}
            </button>
          </div>
        </div>
      </header>

      {/* BODY: DESKTOP LEFT SIDEBAR + MOBILE SINGLE COLUMN */}
      <div className="mx-auto max-w-5xl px-3.5 pt-4 sm:px-6 lg:grid lg:grid-cols-[220px_minmax(0,1fr)] lg:items-start lg:gap-6 lg:pt-6">
        {/* Desktop Sidebar */}
        <aside className="hidden lg:sticky lg:top-20 lg:block">
          <nav className="sc-card space-y-1 p-2">
            {navItems.map(({ id, label, Icon, disabled, badge }) => (
              <button
                key={id}
                type="button"
                disabled={disabled}
                onClick={() => openTab(id)}
                className={`flex w-full items-center justify-between gap-2 rounded-xl px-3 py-2.5 text-xs font-semibold transition disabled:opacity-35 ${
                  viewerTab === id
                    ? 'bg-blue-50 text-blue-700 dark:bg-blue-500/15 dark:text-blue-300'
                    : 'text-gray-600 hover:bg-gray-50 hover:text-gray-900 dark:text-gray-300 dark:hover:bg-white/[0.05]'
                }`}
              >
                <span className="flex items-center gap-2.5">
                  <Icon className="h-4 w-4 shrink-0" />
                  <span>{label}</span>
                </span>
                {badge && (
                  <span className="sc-tabular rounded-full bg-rose-600 px-1.5 py-0.5 text-[10px] font-bold text-white sc-solid-white">
                    {badge}
                  </span>
                )}
              </button>
            ))}
          </nav>
        </aside>

        {/* Active Screen */}
        <div className="min-w-0 space-y-4">
          {/* Global Command Feedback Toast (visible on Contrôle, MDM & DNS, Position, Comms, Médias!) */}
          {controlFeedback && (
            <div
              className={`flex items-center justify-between gap-2 rounded-xl border px-3.5 py-2.5 text-xs shadow-sm ${
                controlFeedback.ok
                  ? 'border-emerald-200 bg-emerald-50 text-emerald-800 dark:border-emerald-500/30 dark:bg-emerald-500/10 dark:text-emerald-200'
                  : 'border-rose-200 bg-rose-50 text-rose-800 dark:border-rose-500/30 dark:bg-rose-500/10 dark:text-rose-200'
              }`}
            >
              <span>{controlFeedback.text}</span>
              <button
                type="button"
                onClick={() => setControlFeedback(null)}
                className="shrink-0 opacity-70 hover:opacity-100"
                aria-label="Fermer"
              >
                <X className="h-3.5 w-3.5" />
              </button>
            </div>
          )}

          {/* TAB 1: CONTRÔLE */}
          {viewerTab === 'home' && (
            <MobileHomeView
              portalState={portalState}
              telemetry={telemetry}
              screenTime={screenTime}
              screenTimeLoading={screenTimeLoading}
              nowMs={nowMs}
              offlineQueueCount={offlineQueueCount}
              feedback={null}
              onDismissFeedback={() => setControlFeedback(null)}
              onRefresh={handleFetchScreenTime}
              onSelectMode={async (mode) => {
                setControlFeedback(null);
                const res = await controllerRef.current?.setAdvancedControls({
                  deviceMode: mode,
                  lockMinutes: 120,
                  parentFreeMinutes: 60,
                });
                if (res?.queued) {
                  setControlFeedback({ ok: true, text: 'Mode enregistré en file d’attente hors ligne.' });
                }
              }}
              onToggleReadOnly={async (minutes) => {
                setControlFeedback(null);
                await controllerRef.current?.setAdvancedControls({ readOnlyMinutes: minutes });
              }}
              onLockScreenNow={async () => {
                setControlFeedback(null);
                await controllerRef.current?.lockRemoteScreen();
              }}
              onRingDevice={async () => {
                await controllerRef.current?.ringDevice(!(telemetry?.ringingActive ?? false), 15);
              }}
              onFlashText={async (text, durationSec) => {
                setControlFeedback(null);
                await controllerRef.current?.flashRemoteText(text, durationSec);
              }}
              onFlashImage={async (base64Jpeg, durationSec, caption) => {
                setControlFeedback(null);
                await controllerRef.current?.flashRemoteImage(base64Jpeg, durationSec, caption);
              }}
              onApplyAppLock={async (app: AppUsageEntry, minutes: number, explicitUntilMs?: number) => {
                setControlFeedback(null);
                await controllerRef.current?.setRemoteAppLock({
                  packageName: app.packageName,
                  appName: app.appName,
                  durationMinutes: minutes,
                  untilMs: explicitUntilMs,
                });
              }}
              onClearAllAppLocks={async () => {
                setControlFeedback(null);
                await controllerRef.current?.clearAllRemoteAppLocks();
              }}
              onSetAppQuota={async (app, dailyLimitMinutes) => {
                setControlFeedback(null);
                await controllerRef.current?.setRemoteAppQuota({
                  packageName: app.packageName,
                  appName: app.appName,
                  dailyLimitMinutes,
                });
              }}
              onSetPlayStoreLock={async (enabled) => {
                setControlFeedback(null);
                await controllerRef.current?.setRemoteAntiBypass(enabled);
              }}
              onSetAdminPin={async (pin) => {
                setControlFeedback(null);
                await controllerRef.current?.setRemoteAdminPin(pin, true);
              }}
              onRespondTimeRequest={async (timeRequestId, approve, grantMinutes) => {
                setControlFeedback(null);
                await controllerRef.current?.respondTimeRequest({
                  timeRequestId,
                  approve,
                  grantMinutes,
                });
              }}
              onRespondUnpair={handleRespondUnpair}
              onUpdateAdvanced={async (opts) => {
                setControlFeedback(null);
                const res = await controllerRef.current?.setAdvancedControls(opts);
                if (res?.queued) {
                  setControlFeedback({ ok: true, text: 'Règle enregistrée en file d’attente hors ligne.' });
                }
              }}
            />
          )}

          {/* TAB 2: MDM & DNS (ONLY 2 SIMPLE CHOICES) */}
          {viewerTab === 'mdm' && (
            <div className="space-y-4">
              <div className="sc-segment grid-cols-2">
                <button
                  type="button"
                  onClick={() => {
                    setMdmSubTab('mdm');
                    if (!systemStatus && !systemStatusLoading) void handleFetchSystemStatus();
                  }}
                  className={`inline-flex items-center justify-center gap-1.5 rounded-lg py-2.5 text-xs font-semibold transition ${
                    mdmSubTab === 'mdm'
                      ? 'bg-white text-gray-900 shadow-sm dark:bg-[#232a38] dark:text-white'
                      : 'text-gray-600 dark:text-gray-300'
                  }`}
                >
                  <Shield className="h-4 w-4" />
                  <span>MDM & Système</span>
                </button>
                <button
                  type="button"
                  onClick={() => setMdmSubTab('dns')}
                  className={`inline-flex items-center justify-center gap-1.5 rounded-lg py-2.5 text-xs font-semibold transition ${
                    mdmSubTab === 'dns'
                      ? 'bg-white text-gray-900 shadow-sm dark:bg-[#232a38] dark:text-white'
                      : 'text-gray-600 dark:text-gray-300'
                  }`}
                >
                  <Globe className="h-4 w-4" />
                  <span>Pare-feu DNS</span>
                </button>
              </div>

              {mdmSubTab === 'mdm' ? (
                <SystemCommandCard
                  data={systemStatus}
                  loading={systemStatusLoading}
                  onRefresh={handleFetchSystemStatus}
                  onSetVolume={async (stream, percent) => {
                    await controllerRef.current?.sendSystemControl({ action: 'set_volume', stream, percent });
                  }}
                  onSetRinger={async (mode) => {
                    await controllerRef.current?.sendSystemControl({ action: 'set_ringer', mode });
                  }}
                  onSetBrightness={async (percent) => {
                    await controllerRef.current?.sendSystemControl({ action: 'set_brightness', percent });
                  }}
                  onLaunchApp={async (packageName) => {
                    await controllerRef.current?.sendSystemControl({ action: 'launch_app', packageName });
                  }}
                  onUninstallApp={async (packageName) => {
                    await controllerRef.current?.sendSystemControl({ action: 'uninstall_app', packageName });
                  }}
                  onMdmSetAppHidden={async (packageName, hidden) => {
                    await controllerRef.current?.sendSystemControl({ action: 'mdm_hide_app', packageName, hidden });
                  }}
                  onMdmSetAppSuspended={async (packageName, suspended, message) => {
                    await controllerRef.current?.sendSystemControl({
                      action: 'mdm_suspend_app',
                      packageName,
                      suspended,
                      message,
                    });
                  }}
                  onMdmForceStopApp={async (packageName) => {
                    await controllerRef.current?.sendSystemControl({ action: 'mdm_force_stop_app', packageName });
                  }}
                  onMdmClearAppData={async (packageName) => {
                    await controllerRef.current?.sendSystemControl({ action: 'mdm_clear_app_data', packageName });
                  }}
                  onMdmSetKioskApp={async (packageName) => {
                    await controllerRef.current?.sendSystemControl({ action: 'mdm_kiosk_app', packageName });
                  }}
                  onMdmSetOtaPolicy={async (autoOtaEnabled, forceRebootOnUpdate) => {
                    await controllerRef.current?.sendSystemControl({
                      action: 'mdm_set_ota_policy',
                      autoOtaEnabled,
                      forceRebootOnUpdate,
                    });
                  }}
                  onMdmCheckUpdate={async () => {
                    await controllerRef.current?.sendSystemControl({ action: 'mdm_check_update' });
                  }}
                  onMdmForceUpdate={async (forceReinstall = true) => {
                    await controllerRef.current?.sendSystemControl({
                      action: 'mdm_force_update',
                      forceReinstall,
                    });
                  }}
                  onMdmSetRestriction={async (target, enabled) => {
                    await controllerRef.current?.sendSystemControl({
                      action: 'mdm_set_restriction',
                      target,
                      enabled,
                    });
                  }}
                  onMdmSetScreenTimeout={async (timeoutSec) => {
                    await controllerRef.current?.sendSystemControl({
                      action: 'mdm_set_screen_timeout',
                      timeoutSec,
                    });
                  }}
                  onMdmSetLockMessage={async (lockMessage) => {
                    await controllerRef.current?.sendSystemControl({
                      action: 'mdm_set_lock_message',
                      lockMessage,
                    });
                  }}
                  onMdmLockNow={async () => {
                    await controllerRef.current?.sendSystemControl({ action: 'mdm_lock_now' });
                  }}
                  onMdmReboot={async () => {
                    await controllerRef.current?.sendSystemControl({ action: 'mdm_reboot' });
                  }}
                  onMdmHardenAll={async () => {
                    await controllerRef.current?.sendSystemControl({ action: 'mdm_harden_all' });
                  }}
                />
              ) : (
                <DnsFirewallCard
                  dnsVpnEnabled={Boolean(screenTime?.dnsVpnEnabled)}
                  dnsVpnRunning={Boolean(screenTime?.dnsVpnRunning)}
                  vpnConsented={screenTime?.dnsVpnConsented ?? true}
                  dnsCategories={screenTime?.dnsCategories ?? []}
                  dnsForceSafeSearch={screenTime?.dnsForceSafeSearch ?? true}
                  dnsCoupleAppWeb={screenTime?.dnsCoupleAppWeb ?? true}
                  dnsBlacklist={screenTime?.dnsBlacklist ?? []}
                  dnsWhitelist={screenTime?.dnsWhitelist ?? []}
                  dnsBlockedKeywords={screenTime?.dnsBlockedKeywords ?? []}
                  dnsBlockedTodayCount={screenTime?.dnsBlockedTodayCount ?? 0}
                  recentDnsLogs={screenTime?.recentDnsLogs ?? []}
                  canWeaken={true}
                  onUpdateDns={async (patch) => {
                    await controllerRef.current?.setAdvancedControls(patch);
                  }}
                />
              )}
            </div>
          )}

          {/* TAB 3: POSITION SIMPLE + PING GPS */}
          {viewerTab === 'location' && (
            <SimpleLocationView
              location={locationData}
              loading={locationLoading}
              error={locationError}
              canViewLocation={canViewLocation}
              onPingLocation={handlePingLocation}
            />
          )}

          {/* TAB 4: COMMS (SMS + CONTACTS) */}
          {viewerTab === 'sms' && (
            <div className="space-y-4">
              <div className="sc-segment grid-cols-2">
                <button
                  type="button"
                  onClick={() => {
                    setCommsSubTab('sms');
                    if (smsThreads.length === 0 && !smsThreadsLoading) void handleFetchSmsThreads();
                  }}
                  className={`inline-flex items-center justify-center gap-1.5 rounded-lg py-2.5 text-xs font-semibold transition ${
                    commsSubTab === 'sms'
                      ? 'bg-white text-gray-900 shadow-sm dark:bg-[#232a38] dark:text-white'
                      : 'text-gray-600 dark:text-gray-300'
                  }`}
                >
                  <MessageSquare className="h-4 w-4" />
                  <span>Messages SMS</span>
                </button>
                <button
                  type="button"
                  onClick={() => {
                    setCommsSubTab('contacts');
                    if (contacts.length === 0 && !contactsLoading) {
                      setContactsLoading(true);
                      void controllerRef.current?.requestContacts('');
                      window.setTimeout(() => setContactsLoading(false), 8000);
                    }
                  }}
                  className={`inline-flex items-center justify-center gap-1.5 rounded-lg py-2.5 text-xs font-semibold transition ${
                    commsSubTab === 'contacts'
                      ? 'bg-white text-gray-900 shadow-sm dark:bg-[#232a38] dark:text-white'
                      : 'text-gray-600 dark:text-gray-300'
                  }`}
                >
                  <BookUser className="h-4 w-4" />
                  <span>Contacts{contacts.length > 0 ? ` (${contacts.length})` : ''}</span>
                </button>
              </div>

              {commsSubTab === 'sms' ? (
                <SmsMessagesTab
                  threads={smsThreads}
                  threadsLoading={smsThreadsLoading}
                  threadsError={smsThreadsError}
                  activeThread={activeSmsThread}
                  messages={smsMessages}
                  messagesLoading={smsMessagesLoading}
                  messagesError={smsMessagesError}
                  sending={smsSending}
                  sendFeedback={smsSendFeedback}
                  contacts={contacts}
                  contactsLoading={contactsLoading}
                  canSendSms={canUseSmsRelay}
                  composeTarget={smsComposeTarget}
                  onRefreshThreads={handleFetchSmsThreads}
                  onOpenThread={handleOpenSmsThread}
                  onCloseThread={() => setActiveSmsThread(null)}
                  onReply={handleReplySms}
                  onLoadContacts={async (q = '') => {
                    setContactsLoading(true);
                    await controllerRef.current?.requestContacts(q);
                    window.setTimeout(() => setContactsLoading(false), 8000);
                  }}
                />
              ) : (
                <ContactsTab
                  contacts={contacts}
                  loading={contactsLoading}
                  error={contactsError}
                  canSendSms={canUseSmsRelay}
                  onRefresh={async (q = '') => {
                    setContactsLoading(true);
                    setContactsError(null);
                    await controllerRef.current?.requestContacts(q);
                    window.setTimeout(() => setContactsLoading(false), 8000);
                  }}
                  onSendSmsToContact={(phone, name) => {
                    setSmsComposeTarget({ phone, name, nonce: Date.now() });
                    setCommsSubTab('sms');
                  }}
                />
              )}
            </div>
          )}

          {/* TAB 5: MÉDIAS (PHOTOS + CAMÉRA EN DIRECT) */}
          {viewerTab === 'media' && (
            <div className="space-y-4">
              <div className="sc-segment grid-cols-2">
                <button
                  type="button"
                  onClick={() => {
                    setMediaSubTab('photos');
                    if (galleryItems.length === 0 && !galleryLoading) void handleFetchGallery(0, '');
                  }}
                  className={`inline-flex items-center justify-center gap-1.5 rounded-lg py-2.5 text-xs font-semibold transition ${
                    mediaSubTab === 'photos'
                      ? 'bg-white text-gray-900 shadow-sm dark:bg-[#232a38] dark:text-white'
                      : 'text-gray-600 dark:text-gray-300'
                  }`}
                >
                  <ImageIcon className="h-4 w-4" />
                  <span>Photos</span>
                </button>
                <button
                  type="button"
                  onClick={() => setMediaSubTab('camera')}
                  className={`inline-flex items-center justify-center gap-1.5 rounded-lg py-2.5 text-xs font-semibold transition ${
                    mediaSubTab === 'camera'
                      ? 'bg-white text-gray-900 shadow-sm dark:bg-[#232a38] dark:text-white'
                      : 'text-gray-600 dark:text-gray-300'
                  }`}
                >
                  <Video className="h-4 w-4" />
                  <span>Caméra</span>
                </button>
              </div>

              {mediaSubTab === 'photos' ? (
                <GalleryTab
                  items={galleryItems}
                  quarantineItems={quarantineItems}
                  albums={galleryAlbums}
                  activeAlbum={galleryAlbum}
                  totalCount={galleryTotal}
                  quarantineCount={quarantineCount}
                  hasMore={galleryHasMore}
                  loading={galleryLoading}
                  quarantineLoading={quarantineLoading}
                  error={galleryError}
                  actionFeedback={galleryActionFeedback}
                  actionBusy={galleryActionBusy}
                  canViewGallery={Boolean(telemetry?.allowGallery)}
                  canManageFiles={galleryCanManageFiles}
                  lightboxPhoto={lightboxPhoto}
                  onRefresh={async (alb) => {
                    await handleFetchGallery(0, alb !== undefined ? alb : galleryAlbum);
                  }}
                  onLoadMore={async () => {
                    await handleFetchGallery(galleryPage + 1, galleryAlbum);
                  }}
                  onRefreshQuarantine={handleFetchQuarantine}
                  onSelectPhoto={handleSelectGalleryPhoto}
                  onQuarantinePhoto={async (item) => {
                    setGalleryActionFeedback(null);
                    setGalleryActionBusy(true);
                    pendingGalleryTargetIdRef.current = item.id;
                    await controllerRef.current?.performGalleryAction('quarantine', item.id);
                    window.setTimeout(() => setGalleryActionBusy(false), 12000);
                  }}
                  onDeletePhoto={async (item) => {
                    setGalleryActionFeedback(null);
                    setGalleryActionBusy(true);
                    pendingGalleryTargetIdRef.current = item.id;
                    await controllerRef.current?.performGalleryAction('delete', item.id);
                    window.setTimeout(() => setGalleryActionBusy(false), 12000);
                  }}
                  onRestoreQuarantine={async (item) => {
                    setGalleryActionFeedback(null);
                    setGalleryActionBusy(true);
                    pendingGalleryTargetIdRef.current = item.id;
                    await controllerRef.current?.performGalleryAction('restore_quarantine', item.id);
                    window.setTimeout(() => setGalleryActionBusy(false), 12000);
                  }}
                  onDeleteQuarantine={async (item) => {
                    setGalleryActionFeedback(null);
                    setGalleryActionBusy(true);
                    pendingGalleryTargetIdRef.current = item.id;
                    await controllerRef.current?.performGalleryAction('delete_quarantine', item.id);
                    window.setTimeout(() => setGalleryActionBusy(false), 12000);
                  }}
                  onCloseLightbox={() => {
                    setLightboxPhoto(null);
                    setGalleryActionBusy(false);
                  }}
                  onDismissFeedback={() => setGalleryActionFeedback(null)}
                />
              ) : (
                <div className="space-y-3.5">
                  {streamNotice && (
                    <div className="flex items-center gap-2 rounded-xl border border-amber-200 bg-amber-50 px-3.5 py-2.5 text-xs text-amber-800 dark:border-amber-500/30 dark:bg-amber-500/10 dark:text-amber-200">
                      <AlertTriangle className="h-4 w-4 shrink-0" />
                      <span>{streamNotice}</span>
                    </div>
                  )}

                  {/* Video Viewport */}
                  <div
                    ref={videoContainerRef}
                    className="sc-card relative aspect-video w-full overflow-hidden bg-black"
                  >
                    {isStreaming && (
                      <div className="absolute left-3 top-3 z-20 flex items-center gap-1.5 rounded-full bg-black/70 px-2.5 py-1 text-[11px] font-semibold text-white sc-solid-white backdrop-blur">
                        <span className="h-2 w-2 rounded-full bg-rose-500 animate-pulse" />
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
                          Caméra en veille
                        </div>
                        <div className="mt-4 flex flex-wrap justify-center gap-2">
                          <button
                            type="button"
                            onClick={() => void handleWakeMedia('camera')}
                            className="inline-flex items-center gap-2 rounded-xl bg-blue-600 px-4 py-2.5 text-xs font-semibold text-white sc-solid-white"
                          >
                            <Video className="h-4 w-4" />
                            <span>Allumer caméra</span>
                          </button>
                          {canViewScreen && (
                            <button
                              type="button"
                              onClick={() => void handleWakeMedia('screen')}
                              className="inline-flex items-center gap-2 rounded-xl border border-white/20 bg-white/10 px-4 py-2.5 text-xs font-semibold text-white sc-solid-white"
                            >
                              <Monitor className="h-4 w-4" />
                              <span>Voir l’écran</span>
                            </button>
                          )}
                        </div>
                      </div>
                    )}
                  </div>

                  {/* Clean Spacious Mobile Controls */}
                  <div className="sc-card space-y-3 p-4">
                    <div className="grid grid-cols-2 gap-2 sm:grid-cols-3">
                      {!isStreaming ? (
                        <button
                          type="button"
                          onClick={() => void handleWakeMedia('camera')}
                          className="col-span-2 inline-flex items-center justify-center gap-2 rounded-xl bg-blue-600 py-2.5 text-xs font-semibold text-white sc-solid-white sm:col-span-1"
                        >
                          <Video className="h-4 w-4" />
                          <span>Allumer</span>
                        </button>
                      ) : (
                        <button
                          type="button"
                          onClick={() => void controllerRef.current?.stopCameraStream()}
                          className="col-span-2 inline-flex items-center justify-center gap-2 rounded-xl bg-rose-600 py-2.5 text-xs font-semibold text-white sc-solid-white sm:col-span-1"
                        >
                          <Power className="h-4 w-4" />
                          <span>Couper</span>
                        </button>
                      )}

                      {mediaMode === 'camera' && (
                        <button
                          type="button"
                          disabled={!canSwitchCam}
                          onClick={() => void handleToggleFacing()}
                          className="inline-flex items-center justify-center gap-1.5 rounded-xl border border-gray-200 bg-white py-2.5 text-xs font-semibold text-gray-800 disabled:opacity-35 dark:border-white/10 dark:bg-white/[0.04] dark:text-white"
                        >
                          <RefreshCw className="h-3.5 w-3.5" />
                          <span>{cameraFacing === 'front' ? 'Avant' : 'Arrière'}</span>
                        </button>
                      )}

                      <button
                        type="button"
                        disabled={!canUseAudio}
                        onClick={() => void handleToggleRemoteMic()}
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
                        onClick={() => void controllerRef.current?.toggleTorch(!(telemetry?.torchEnabled ?? false))}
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
                        onClick={handleCaptureSnapshot}
                        className="inline-flex items-center justify-center gap-1.5 rounded-xl border border-gray-200 bg-white py-2.5 text-xs font-semibold text-gray-800 disabled:opacity-35 dark:border-white/10 dark:bg-white/[0.04] dark:text-white"
                      >
                        <Camera className="h-3.5 w-3.5" />
                        <span>Photo</span>
                      </button>

                      <button
                        type="button"
                        onClick={() => setLocalAudioMuted((m) => !m)}
                        className="inline-flex items-center justify-center gap-1.5 rounded-xl border border-gray-200 bg-white py-2.5 text-xs font-semibold text-gray-800 dark:border-white/10 dark:bg-white/[0.04] dark:text-white"
                      >
                        {localAudioMuted ? <VolumeX className="h-3.5 w-3.5 text-rose-500" /> : <Volume2 className="h-3.5 w-3.5 text-emerald-600" />}
                        <span>{localAudioMuted ? 'Son coupé' : 'Écouter'}</span>
                      </button>

                      {isStreaming && (
                        <button
                          type="button"
                          onClick={handleFullscreen}
                          className="inline-flex items-center justify-center gap-1.5 rounded-xl border border-gray-200 bg-white py-2.5 text-xs font-semibold text-gray-800 dark:border-white/10 dark:bg-white/[0.04] dark:text-white"
                        >
                          <Maximize2 className="h-3.5 w-3.5" />
                          <span>Plein écran</span>
                        </button>
                      )}
                    </div>

                    {/* Simple Talkie Speaker Row */}
                    {canUseIntercom && (
                      <div className="flex items-center justify-between gap-2 border-t border-gray-100 pt-3 dark:border-white/[0.06]">
                        <span className="text-xs font-medium text-gray-700 dark:text-gray-300">
                          Parler au haut-parleur
                        </span>
                        <button
                          type="button"
                          onClick={() => {
                            if (talkieActive) {
                              setTalkieLocked(false);
                              void controllerRef.current?.stopTalkie();
                            } else {
                              setTalkieLocked(true);
                              void controllerRef.current?.startTalkie();
                            }
                          }}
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
              )}
            </div>
          )}
        </div>
      </div>

      {/* MOBILE FIXED BOTTOM 5-TAB BAR (< lg) */}
      <nav className="fixed inset-x-0 bottom-0 z-40 border-t border-gray-200/90 bg-white/95 pb-[env(safe-area-inset-bottom)] backdrop-blur-md dark:border-white/[0.08] dark:bg-[#0b0e14]/95 lg:hidden">
        <div className="grid grid-cols-5 px-1 py-1.5">
          {navItems.map(({ id, label, Icon, disabled, badge }) => (
            <button
              key={id}
              type="button"
              disabled={disabled}
              onClick={() => openTab(id)}
              className={`relative flex flex-col items-center justify-center gap-0.5 rounded-xl py-1 text-[10px] font-semibold transition disabled:opacity-35 ${
                viewerTab === id
                  ? 'text-blue-600 dark:text-blue-400'
                  : 'text-gray-500 dark:text-gray-400'
              }`}
            >
              <div className="relative">
                <Icon className="h-5 w-5" />
                {badge && (
                  <span className="sc-tabular absolute -right-2 -top-1 rounded-full bg-rose-600 px-1 text-[9px] font-bold text-white sc-solid-white">
                    {badge}
                  </span>
                )}
              </div>
              <span className="truncate">{id === 'mdm' ? 'MDM' : label}</span>
            </button>
          ))}
        </div>
      </nav>
    </div>
  );
};
