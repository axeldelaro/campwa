import React, { useEffect, useRef, useState } from 'react';
import {
  AlertTriangle,
  AppWindow,
  ArrowLeft,
  Battery,
  BatteryCharging,
  Bell,
  BookUser,
  Camera,
  CheckCircle2,
  Clock,
  CloudOff,
  EyeOff,
  Globe,
  Home,
  Image as ImageIcon,
  KeyRound,
  MapPin,
  MessageSquare,
  Moon,
  Phone,
  RefreshCw,
  ShieldAlert,
  ShieldCheck,
  Smartphone,
  Sun,
  Trash2,
  Video,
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
import { clearOfflineQueue } from '../services/offlineCommandQueue';
import { ParentPairingSession } from '../services/parentPairingService';
import type { BrokerHealth } from '../services/signalingService';
import { SentinelWebRtcController } from '../services/webrtcController';
import type {
  ActiveAccessGrant,
  AppUsageEntry,
  AuthErrMsg,
  CameraFacingMode,
  DataCallLogMsg,
  DataScreenTimeMsg,
  DataSocialMessagesMsg,
  DataSocialThreadsMsg,
  DataSystemStatusMsg,
  DeviceTelemetry,
  GalleryAlbumItem,
  GalleryPhotoItem,
  LocationHistoryBundle,
  MediaSourceMode,
  PortalOperationalState,
  SharedContactItem,
  SharedLocationData,
  SmsMessageItem,
  SmsThreadItem,
  SnapshotItem,
  SocialThreadItem,
} from '../types/sentinel';
import { CallsTab } from './CallsTab';
import { ContactsTab } from './ContactsTab';
import { DnsFirewallCard } from './DnsFirewallCard';
import { GalleryTab } from './GalleryTab';
import { KidsloxAppsTab } from './KidsloxAppsTab';
import { KidsloxTimeTab } from './KidsloxTimeTab';
import { LiveMediaTab } from './LiveMediaTab';
import { MobileHomeView } from './MobileHomeView';
import { ParentFamilyHub } from './ParentFamilyHub';
import { ParentPushAlertsCard } from './ParentPushAlertsCard';
import { SimpleLocationView } from './SimpleLocationView';
import { SmsMessagesTab } from './SmsMessagesTab';
import { SocialMessagesTab } from './SocialMessagesTab';
import { SystemCommandCard } from './SystemCommandCard';
import { WallpaperCard } from './WallpaperCard';

interface ControlStationViewProps {
  onBrokerHealthChange: (connected: boolean, brokers: BrokerHealth[]) => void;
  onSessionOpenChange?: (open: boolean) => void;
  initialCode?: string | null;
}

type ViewerTab = 'home' | 'rules' | 'comms' | 'media' | 'device';
type RulesSubTab = 'time' | 'apps' | 'web';
type CommsSubTab = 'sms' | 'calls' | 'contacts' | 'social';
type MediaSubTab = 'location' | 'photos' | 'live' | 'wallpaper';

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

  // Unified Flat 5-Tab Architecture: Accueil | Règles | Comms | Médias | Appareil
  const [viewerTab, setViewerTab] = useState<ViewerTab>('home');
  const [rulesSubTab, setRulesSubTab] = useState<RulesSubTab>('time');
  const [commsSubTab, setCommsSubTab] = useState<CommsSubTab>('sms');
  const [mediaSubTab, setMediaSubTab] = useState<MediaSubTab>('location');
  const [newPinInput, setNewPinInput] = useState('');

  // System & MDM State
  const [systemStatus, setSystemStatus] = useState<DataSystemStatusMsg | null>(null);
  const [systemStatusLoading, setSystemStatusLoading] = useState(false);

  // Contacts, SMS, Call Log & Social State
  const [contacts, setContacts] = useState<SharedContactItem[]>([]);
  const [contactsLoading, setContactsLoading] = useState(false);
  const [contactsError, setContactsError] = useState<string | null>(null);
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
  const [smsComposeTarget, setSmsComposeTarget] = useState<{
    phone: string;
    name: string;
    nonce: number;
  } | null>(null);
  const [callLogData, setCallLogData] = useState<DataCallLogMsg | null>(null);
  const [callLogLoading, setCallLogLoading] = useState(false);
  const [socialThreadsData, setSocialThreadsData] = useState<DataSocialThreadsMsg | null>(null);
  const [socialMessagesData, setSocialMessagesData] = useState<DataSocialMessagesMsg | null>(null);
  const [socialThreadsLoading, setSocialThreadsLoading] = useState(false);
  const [socialMessagesLoading, setSocialMessagesLoading] = useState(false);
  const [socialReplyFeedback, setSocialReplyFeedback] = useState<{
    ok: boolean;
    text: string;
  } | null>(null);
  const [darkMode, setDarkMode] = useState<boolean>(() => {
    try {
      return (
        document.documentElement.classList.contains('dark') ||
        localStorage.getItem(THEME_KEY) === 'dark'
      );
    } catch {
      return false;
    }
  });

  // Add Device Pairing (Simple 6-char code)
  const [pairingActiveCode, setPairingActiveCode] = useState<string | null>(null);
  const [pairingStatus, setPairingStatus] = useState<string | null>(null);
  const pairingSessionRef = useRef<ParentPairingSession | null>(null);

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
  const [galleryActionFeedback, setGalleryActionFeedback] = useState<{
    ok: boolean;
    text: string;
  } | null>(null);
  const pendingGalleryTargetIdRef = useRef<string | null>(null);
  const [lightboxPhoto, setLightboxPhoto] = useState<{
    item: GalleryPhotoItem;
    base64?: string;
    loading: boolean;
    error?: string;
  } | null>(null);

  // Location Ping, Offline Trails & Lost Mode Form State
  const [locationData, setLocationData] = useState<SharedLocationData | null>(null);
  const [locationLoading, setLocationLoading] = useState(false);
  const [locationError, setLocationError] = useState<string | null>(null);
  const [locationHistory, setLocationHistory] = useState<LocationHistoryBundle | null>(null);
  const [locationHistoryLoading, setLocationHistoryLoading] = useState(false);
  const [lostMessageInput, setLostMessageInput] = useState(
    'Ce téléphone est égaré. Merci d’appeler le numéro ci-dessous.'
  );
  const [lostPhoneInput, setLostPhoneInput] = useState('');

  // Screen Time, Schedules, Apps & DNS Rules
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

  const isSessionOpen =
    sessionConnected || portalState === 'standby' || portalState === 'streaming';

  useEffect(() => {
    onSessionOpenChange?.(isSessionOpen);
  }, [isSessionOpen, onSessionOpenChange]);

  useEffect(() => {
    const syncNow = () => {
      if (!document.hidden) setNowMs(Date.now());
    };
    const t = window.setInterval(syncNow, 15_000);
    document.addEventListener('visibilitychange', syncNow);
    return () => {
      window.clearInterval(t);
      document.removeEventListener('visibilitychange', syncNow);
    };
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
            expiresAt:
              t.accessExpiresAt !== undefined ? t.accessExpiresAt : (prev?.expiresAt ?? null),
            allowAudio: t.allowAudio ?? prev?.allowAudio ?? true,
            allowSwitchCamera: t.allowSwitchCamera ?? prev?.allowSwitchCamera ?? true,
            allowScreenShare: t.allowScreenShare ?? prev?.allowScreenShare ?? false,
            allowContacts: t.allowContacts ?? prev?.allowContacts ?? true,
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
          void ctrl.sendSystemControl({ action: 'get_status' });
          window.setTimeout(() => setScreenTimeLoading(false), 8000);
        } else {
          setViewerTab('media');
          setMediaSubTab('live');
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
      onLocationData: (data) => {
        setLocationLoading(false);
        if (data.error || !data.location) {
          setLocationError(data.error || 'Position indisponible pour le moment.');
        } else {
          setLocationError(null);
          setLocationData(data.location);
        }
      },
      onLocationHistoryData: (bundle) => {
        setLocationHistoryLoading(false);
        setLocationHistory(bundle);
      },
      onSmsThreadsData: (data) => {
        setSmsThreadsLoading(false);
        if (data.error) {
          setSmsThreadsError(data.error);
        } else {
          setSmsThreadsError(null);
          setSmsThreads(data.threads || []);
        }
      },
      onSmsMessagesData: (data) => {
        setSmsMessagesLoading(false);
        if (data.error) {
          setSmsMessagesError(data.error);
        } else {
          setSmsMessagesError(null);
          setSmsMessages(data.messages || []);
        }
      },
      onSmsResult: (res) => {
        setSmsSending(false);
        if (res.success) {
          setSmsSendFeedback({
            ok: true,
            text: `SMS envoyé vers ${res.phoneNumber}.`,
          });
          void ctrl.requestSmsThreads();
          const cur = activeSmsThreadRef.current;
          if (cur) {
            window.setTimeout(() => {
              void ctrl.requestSmsMessages(cur.threadId, cur.address);
            }, 600);
          }
        } else {
          setSmsSendFeedback({
            ok: false,
            text: res.error || 'Échec de l’envoi SMS.',
          });
        }
      },
      onCallLogData: (data) => {
        setCallLogLoading(false);
        setCallLogData(data);
      },
      onSocialThreadsData: (data) => {
        setSocialThreadsLoading(false);
        setSocialThreadsData(data);
      },
      onSocialMessagesData: (data) => {
        setSocialMessagesLoading(false);
        setSocialMessagesData(data);
      },
      onSystemStatusData: (data) => {
        setSystemStatusLoading(false);
        setSystemStatus(data);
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
        if (res.action === 'social_reply') {
          setSocialReplyFeedback({
            ok: res.success,
            text: res.error || (res.success ? 'Réponse envoyée.' : 'Échec de la réponse.'),
          });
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
            clear_locks: 'Toutes les applications ont été débloquées.',
            set_admin_pin: 'Code PIN administrateur mis à jour.',
            app_quota: 'Quota enregistré.',
            app_group_quota: 'Quota de groupe enregistré.',
            geofence: 'Zones GPS mises à jour.',
            lost_mode: 'Mode Perdu mis à jour.',
            time_request: 'Réponse envoyée.',
            flash_screen: res.error || 'Affiché sur l’écran.',
            advanced_controls: res.error || 'Réglage appliqué.',
            set_wallpaper: res.error || 'Fond d’écran appliqué.',
            call_block: res.error || 'Filtrage d’appels mis à jour.',
            system_control: res.error || 'Commande système appliquée.',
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
          if (data.canManageFiles !== undefined)
            setGalleryCanManageFiles(Boolean(data.canManageFiles));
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
    setRulesSubTab('time');
    setCommsSubTab('sms');
    setMediaSubTab('location');
    setContacts([]);
    setContactsError(null);
    setSmsThreads([]);
    setSmsThreadsError(null);
    setActiveSmsThread(null);
    setSmsMessages([]);
    setSmsMessagesError(null);
    setSmsSendFeedback(null);
    setSmsComposeTarget(null);
    setCallLogData(null);
    setSocialThreadsData(null);
    setSocialMessagesData(null);
    setSocialReplyFeedback(null);
    setSystemStatus(null);
    setGalleryItems([]);
    setQuarantineItems([]);
    setGalleryCanManageFiles(true);
    setGalleryActionBusy(false);
    setGalleryActionFeedback(null);
    setLocationData(null);
    setLocationError(null);
    setLocationHistory(null);
    setLocationHistoryLoading(false);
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
    setPairingStatus('En attente de l’appareil…');
    await session.start();
  };

  const handleCancelParentPairing = () => {
    pairingSessionRef.current?.stop();
    pairingSessionRef.current = null;
    setPairingActiveCode(null);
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
      setControlFeedback({ ok: true, text: 'Retrait des droits sur l’appareil…' });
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
  const canViewContacts = accessGrant ? accessGrant.allowContacts : true;
  const canViewLocation = accessGrant ? accessGrant.allowLocation : false;
  const canUseIntercom = accessGrant ? accessGrant.allowIntercom : true;
  const canSendSms = accessGrant ? accessGrant.allowSmsRelay : false;
  const canUseDeviceControl = accessGrant ? accessGrant.allowDeviceControl : true;

  const handleFetchScreenTime = async () => {
    setScreenTimeLoading(true);
    setControlFeedback(null);
    await controllerRef.current?.requestScreenTime();
    window.setTimeout(() => setScreenTimeLoading(false), 8000);
  };

  const handleFetchContacts = async (query = '') => {
    setContactsLoading(true);
    setContactsError(null);
    await controllerRef.current?.requestContacts(query);
    window.setTimeout(() => setContactsLoading(false), 9000);
  };

  const handleFetchSmsThreads = async () => {
    setSmsThreadsLoading(true);
    setSmsThreadsError(null);
    await controllerRef.current?.requestSmsThreads();
    window.setTimeout(() => setSmsThreadsLoading(false), 9000);
  };

  const handleOpenSmsThread = async (thread: SmsThreadItem) => {
    setActiveSmsThread(thread);
    setSmsMessages([]);
    setSmsMessagesLoading(true);
    setSmsMessagesError(null);
    await controllerRef.current?.requestSmsMessages(thread.threadId, thread.address);
    window.setTimeout(() => setSmsMessagesLoading(false), 9000);
  };

  const handleSendSmsReply = async (address: string, contactName: string, body: string) => {
    setSmsSending(true);
    setSmsSendFeedback(null);
    await controllerRef.current?.sendRemoteSms({
      phoneNumber: address,
      contactName: contactName || undefined,
      message: body,
      includeGpsLink: false,
    });
    window.setTimeout(() => setSmsSending(false), 10000);
  };

  const handleFetchCallLog = async () => {
    setCallLogLoading(true);
    await controllerRef.current?.requestCallLog();
    window.setTimeout(() => setCallLogLoading(false), 9000);
  };

  const handleFetchSocialThreads = async (appFilter = '') => {
    setSocialThreadsLoading(true);
    await controllerRef.current?.performSocialAction({ action: 'list_threads', appFilter });
    window.setTimeout(() => setSocialThreadsLoading(false), 9000);
  };

  const handleOpenSocialThread = async (thread: SocialThreadItem) => {
    setSocialMessagesLoading(true);
    await controllerRef.current?.performSocialAction({
      action: 'get_messages',
      threadKey: thread.threadKey,
    });
    window.setTimeout(() => setSocialMessagesLoading(false), 9000);
  };

  const handleFetchSystemStatus = async () => {
    setSystemStatusLoading(true);
    await controllerRef.current?.sendSystemControl({ action: 'get_status' });
    window.setTimeout(() => setSystemStatusLoading(false), 9000);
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

  /* ==================== SCREEN 1: ADMIN LOGIN & DEVICES HUB ==================== */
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
        onLogin={handleLoginParentAccount}
        onRegister={handleRegisterParentAccount}
        onLogout={handleLogoutParentAccount}
        onSyncLive={() => handleSyncAccountLive()}
        onSelectChild={(code) => void handleConnect(code)}
        onRenameChild={handleRenameChild}
        onRemoveChild={handleRemoveChild}
        onStartAddChild={handleStartAddChild}
        onCancelAddChild={handleCancelParentPairing}
        onDirectConnect={(code) => void handleConnect(code)}
        onSendWakePush={() => void handleSendPushInvite()}
        onCancelConnecting={handleDisconnect}
      />
    );
  }

  /* ==================== SCREEN 2: UNIFIED 5-TAB CONSOLE WORKSPACE ==================== */
  const openCommsSubTab = (sub: CommsSubTab) => {
    setCommsSubTab(sub);
    if (sub === 'sms' && smsThreads.length === 0 && !smsThreadsLoading) {
      void handleFetchSmsThreads();
    } else if (sub === 'calls' && !callLogData && !callLogLoading) {
      void handleFetchCallLog();
    } else if (sub === 'contacts' && contacts.length === 0 && canViewContacts && !contactsLoading) {
      void handleFetchContacts();
    } else if (sub === 'social' && !socialThreadsData && !socialThreadsLoading) {
      void handleFetchSocialThreads();
    }
  };

  const openMediaSubTab = (sub: MediaSubTab) => {
    setMediaSubTab(sub);
    if (sub === 'location' && !locationData && canViewLocation && !locationLoading) {
      void handlePingLocation();
    } else if (sub === 'photos' && galleryItems.length === 0 && !galleryLoading) {
      void handleFetchGallery(0, '');
    }
  };

  const openTab = (tab: ViewerTab) => {
    setViewerTab(tab);
    if ((tab === 'home' || tab === 'rules') && !screenTime && !screenTimeLoading && canUseDeviceControl) {
      void handleFetchScreenTime();
    } else if (tab === 'comms') {
      openCommsSubTab(commsSubTab);
    } else if (tab === 'media') {
      openMediaSubTab(mediaSubTab);
    } else if (tab === 'device' && !systemStatus && !systemStatusLoading) {
      void handleFetchSystemStatus();
    }
  };

  const navItems: Array<{
    id: ViewerTab;
    label: string;
    Icon: typeof Home;
    disabled?: boolean;
    badge?: string;
  }> = [
    {
      id: 'home',
      label: 'Accueil',
      Icon: Home,
      disabled: !canUseDeviceControl,
      badge: telemetry?.unpairRequestPending
        ? '!'
        : (telemetry?.pendingRequestsCount ?? 0) > 0
          ? `${telemetry?.pendingRequestsCount}`
          : undefined,
    },
    {
      id: 'rules',
      label: 'Règles',
      Icon: Clock,
      disabled: !canUseDeviceControl,
    },
    {
      id: 'comms',
      label: 'Comms',
      Icon: MessageSquare,
      disabled: !canUseDeviceControl,
    },
    {
      id: 'media',
      label: 'Médias',
      Icon: Camera,
    },
    {
      id: 'device',
      label: 'Appareil',
      Icon: Smartphone,
      disabled: !canUseDeviceControl,
    },
  ];

  const handleGlobalRefresh = () => {
    if (viewerTab === 'home' || viewerTab === 'rules') {
      void handleFetchScreenTime();
    } else if (viewerTab === 'comms') {
      if (commsSubTab === 'sms') void handleFetchSmsThreads();
      else if (commsSubTab === 'calls') void handleFetchCallLog();
      else if (commsSubTab === 'contacts') void handleFetchContacts();
      else void handleFetchSocialThreads();
    } else if (viewerTab === 'media') {
      if (mediaSubTab === 'location') void handlePingLocation();
      else if (mediaSubTab === 'photos') void handleFetchGallery(0, galleryAlbum);
      else void handleFetchScreenTime();
    } else {
      void handleFetchSystemStatus();
      void handleFetchScreenTime();
    }
  };

  const ph = telemetry?.permissionsHealth;
  const incognitoOn = screenTime?.incognitoBlockEnabled ?? true;
  const securityEvents = screenTime?.securityEvents ?? [];

  return (
    <div className="min-h-screen pb-24 lg:pb-10">
      {/* SINGLE STICKY TOP APP BAR */}
      <header className="sticky top-0 z-40 border-b border-gray-200/90 bg-white/95 pt-[env(safe-area-inset-top)] backdrop-blur-md dark:border-white/[0.08] dark:bg-[#0b0e14]/95">
        <div className="mx-auto flex h-14 max-w-5xl items-center justify-between gap-2 px-3 sm:px-6">
          <div className="flex min-w-0 items-center gap-2">
            <button
              type="button"
              onClick={handleDisconnect}
              className="inline-flex h-9 w-9 shrink-0 items-center justify-center rounded-xl text-gray-600 transition hover:bg-gray-100 dark:text-gray-300 dark:hover:bg-white/[0.07]"
              title={account ? 'Retour aux appareils' : 'Changer d’appareil'}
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
                {isOnline && screenTime?.currentAppName && (
                  <span className="hidden truncate font-medium text-blue-600 dark:text-blue-400 sm:inline">
                    · {screenTime.currentAppName}
                  </span>
                )}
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
                  screenTimeLoading || locationLoading || galleryLoading ? 'animate-spin' : ''
                }`}
              />
            </button>
            <button
              type="button"
              onClick={toggleTheme}
              className="inline-flex h-9 w-9 items-center justify-center rounded-xl text-gray-600 transition hover:bg-gray-100 dark:text-gray-300 dark:hover:bg-white/[0.07]"
              title={darkMode ? 'Thème clair' : 'Thème sombre'}
            >
              {darkMode ? (
                <Sun className="h-4 w-4 text-amber-400" />
              ) : (
                <Moon className="h-4 w-4" />
              )}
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
          {/* Global Offline Command Queue Strip */}
          {offlineQueueCount > 0 && (
            <div className="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-amber-200 bg-amber-50 px-3.5 py-2.5 text-xs text-amber-900 dark:border-amber-500/30 dark:bg-amber-500/10 dark:text-amber-200">
              <span className="inline-flex items-center gap-2 font-medium">
                <CloudOff className="h-4 w-4 shrink-0 text-amber-600 dark:text-amber-400" />
                <span>
                  {offlineQueueCount} règle{offlineQueueCount > 1 ? 's' : ''} en attente de
                  reconnexion de l’appareil
                </span>
              </span>
              <div className="flex items-center gap-1.5">
                <button
                  type="button"
                  onClick={() => void handleSendPushInvite()}
                  className="rounded-lg bg-amber-600 px-2.5 py-1 text-[11px] font-semibold text-white sc-solid-white transition hover:bg-amber-700"
                >
                  Réveiller
                </button>
                <button
                  type="button"
                  onClick={() => {
                    clearOfflineQueue(fullCode);
                    setOfflineQueueCount(0);
                  }}
                  className="rounded-lg border border-amber-300 bg-white/80 px-2.5 py-1 text-[11px] font-semibold text-amber-900 transition hover:bg-white dark:border-amber-500/40 dark:bg-black/20 dark:text-amber-200"
                >
                  Annuler
                </button>
              </div>
            </div>
          )}

          {/* Global Command Feedback Toast */}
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

          {/* TAB 1: ACCUEIL (KIDSLOX 3-MODE SWITCHER + REWARDS + QUICK ACTIONS) */}
          {viewerTab === 'home' && (
            <MobileHomeView
              portalState={portalState}
              telemetry={telemetry}
              screenTime={screenTime}
              screenTimeLoading={screenTimeLoading}
              nowMs={nowMs}
              offlineQueueCount={offlineQueueCount}
              onRefresh={handleFetchScreenTime}
              onSelectMode={async (mode, durationMin = 60) => {
                setControlFeedback(null);
                const res = await controllerRef.current?.setAdvancedControls({
                  deviceMode: mode,
                  lockMinutes: durationMin,
                  parentFreeMinutes: durationMin,
                });
                if (res?.queued) {
                  setControlFeedback({
                    ok: true,
                    text: 'Mode enregistré en file d’attente hors ligne.',
                  });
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
              onFlashDismiss={async () => {
                setControlFeedback(null);
                await controllerRef.current?.flashRemoteDismiss();
              }}
              onSpeakText={
                canUseIntercom
                  ? async (txt) => {
                      await controllerRef.current?.speakText(txt);
                      setControlFeedback({
                        ok: true,
                        text: 'Annonce vocale envoyée sur le haut-parleur.',
                      });
                    }
                  : undefined
              }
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
                  setControlFeedback({
                    ok: true,
                    text: 'Règle enregistrée en file d’attente hors ligne.',
                  });
                }
              }}
              onNavigateTab={(t) => {
                setViewerTab('rules');
                setRulesSubTab(t);
                if (!screenTime && !screenTimeLoading && canUseDeviceControl) {
                  void handleFetchScreenTime();
                }
              }}
            />
          )}

          {/* TAB 2: RÈGLES (TEMPS | APPLIS | WEB) */}
          {viewerTab === 'rules' && (
            <div className="space-y-4">
              <div className="sc-segment grid-cols-3">
                {[
                  { id: 'time' as const, label: 'Temps', Icon: Clock },
                  { id: 'apps' as const, label: 'Applis', Icon: AppWindow },
                  { id: 'web' as const, label: 'Web', Icon: Globe },
                ].map(({ id, label, Icon }) => (
                  <button
                    key={id}
                    type="button"
                    onClick={() => setRulesSubTab(id)}
                    className={`inline-flex items-center justify-center gap-1.5 rounded-lg py-2 text-xs font-semibold transition ${
                      rulesSubTab === id
                        ? 'bg-white text-gray-900 shadow-sm dark:bg-[#232a38] dark:text-white'
                        : 'text-gray-600 dark:text-gray-300'
                    }`}
                  >
                    <Icon className="h-3.5 w-3.5 shrink-0" />
                    <span>{label}</span>
                  </button>
                ))}
              </div>

              {rulesSubTab === 'time' && (
                <KidsloxTimeTab
                  screenTime={screenTime}
                  onUpdateAdvanced={async (opts) => {
                    setControlFeedback(null);
                    await controllerRef.current?.setAdvancedControls(opts);
                  }}
                />
              )}

              {rulesSubTab === 'apps' && (
                <KidsloxAppsTab
                  screenTime={screenTime}
                  loading={screenTimeLoading}
                  nowMs={nowMs}
                  onApplyAppLock={async (
                    app: AppUsageEntry,
                    minutes: number,
                    explicitUntilMs?: number
                  ) => {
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
                  onLaunchApp={async (packageName) => {
                    setControlFeedback(null);
                    await controllerRef.current?.sendSystemControl({
                      action: 'launch_app',
                      packageName,
                    });
                  }}
                  onSaveGroupQuota={async (opts) => {
                    setControlFeedback(null);
                    await controllerRef.current?.saveRemoteAppGroupQuota(opts);
                  }}
                  onUninstallApp={async (packageName) => {
                    setControlFeedback(null);
                    await controllerRef.current?.sendSystemControl({
                      action: 'uninstall_app',
                      packageName,
                    });
                  }}
                  onUpdateAdvanced={async (opts) => {
                    setControlFeedback(null);
                    await controllerRef.current?.setAdvancedControls(opts);
                  }}
                />
              )}

              {rulesSubTab === 'web' && (
                <div className="space-y-3.5">
                  <div className="sc-card divide-y divide-gray-100 overflow-hidden dark:divide-white/[0.06]">
                    <button
                      type="button"
                      onClick={() =>
                        void controllerRef.current?.setAdvancedControls({
                          incognitoBlockEnabled: !incognitoOn,
                        })
                      }
                      className="flex w-full items-center justify-between gap-3 px-4 py-3.5 text-left transition hover:bg-gray-50 dark:hover:bg-white/[0.02]"
                    >
                      <div className="flex min-w-0 items-center gap-3">
                        <div className="flex h-9 w-9 shrink-0 items-center justify-center rounded-xl bg-slate-100 text-slate-700 dark:bg-white/[0.06] dark:text-slate-300">
                          <EyeOff className="h-4 w-4" />
                        </div>
                        <div className="min-w-0">
                          <div className="text-xs font-semibold text-gray-900 dark:text-white">
                            Bloquer la navigation privée
                          </div>
                          <div className="truncate text-[11px] text-gray-500 dark:text-gray-400">
                            Ferme automatiquement les onglets Incognito (Chrome, Firefox, Edge…)
                          </div>
                        </div>
                      </div>
                      <span className="sc-switch" data-checked={incognitoOn ? 'true' : 'false'}>
                        <span className="sc-switch-thumb" />
                      </span>
                    </button>

                    <button
                      type="button"
                      onClick={() =>
                        void controllerRef.current?.setAdvancedControls({
                          webKeywordGuardEnabled: !(screenTime?.webKeywordGuardEnabled ?? true),
                        })
                      }
                      className="flex w-full items-center justify-between gap-3 px-4 py-3.5 text-left transition hover:bg-gray-50 dark:hover:bg-white/[0.02]"
                    >
                      <div className="flex min-w-0 items-center gap-3">
                        <div className="flex h-9 w-9 shrink-0 items-center justify-center rounded-xl bg-blue-50 text-blue-600 dark:bg-blue-500/15 dark:text-blue-400">
                          <ShieldAlert className="h-4 w-4" />
                        </div>
                        <div className="min-w-0">
                          <div className="text-xs font-semibold text-gray-900 dark:text-white">
                            Alerte recherches sensibles Web
                          </div>
                          <div className="truncate text-[11px] text-gray-500 dark:text-gray-400">
                            Journalise et alerte si un terme sensible est recherché dans le navigateur
                          </div>
                        </div>
                      </div>
                      <span
                        className="sc-switch"
                        data-checked={
                          (screenTime?.webKeywordGuardEnabled ?? true) ? 'true' : 'false'
                        }
                      >
                        <span className="sc-switch-thumb" />
                      </span>
                    </button>
                  </div>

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
                      setControlFeedback(null);
                      await controllerRef.current?.setAdvancedControls(patch);
                    }}
                  />
                </div>
              )}
            </div>
          )}

          {/* TAB 3: COMMS (SMS | APPELS | CONTACTS | RÉSEAUX) */}
          {viewerTab === 'comms' && (
            <div className="space-y-3.5">
                  <div className="sc-segment grid-cols-4">
                    {[
                      { id: 'sms' as const, label: 'SMS', Icon: MessageSquare },
                      { id: 'calls' as const, label: 'Appels', Icon: Phone },
                      { id: 'contacts' as const, label: 'Contacts', Icon: BookUser },
                      { id: 'social' as const, label: 'Réseaux', Icon: Bell },
                    ].map(({ id, label, Icon }) => (
                      <button
                        key={id}
                        type="button"
                        onClick={() => openCommsSubTab(id)}
                        className={`inline-flex items-center justify-center gap-1 rounded-lg py-2 text-[11px] font-semibold transition sm:text-xs ${
                          commsSubTab === id
                            ? 'bg-white text-gray-900 shadow-sm dark:bg-[#232a38] dark:text-white'
                            : 'text-gray-600 dark:text-gray-300'
                        }`}
                      >
                        <Icon className="h-3.5 w-3.5 shrink-0" />
                        <span className="truncate">{label}</span>
                      </button>
                    ))}
                  </div>

                  {commsSubTab === 'sms' && (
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
                      canSendSms={canSendSms}
                      onRefreshThreads={handleFetchSmsThreads}
                      onOpenThread={handleOpenSmsThread}
                      onCloseThread={() => setActiveSmsThread(null)}
                      onReply={handleSendSmsReply}
                      onLoadContacts={handleFetchContacts}
                      composeTarget={smsComposeTarget}
                    />
                  )}

                  {commsSubTab === 'calls' && (
                    <CallsTab
                      data={callLogData}
                      loading={callLogLoading}
                      onRefresh={handleFetchCallLog}
                      onAddBlock={async (number, label) => {
                        await controllerRef.current?.updateCallBlockRule({
                          action: 'add_block',
                          number,
                          label,
                        });
                      }}
                      onRemoveBlock={async (number) => {
                        await controllerRef.current?.updateCallBlockRule({
                          action: 'remove_block',
                          number,
                        });
                      }}
                      onAddAllow={async (number, label) => {
                        await controllerRef.current?.updateCallBlockRule({
                          action: 'add_allow',
                          number,
                          label,
                        });
                      }}
                      onRemoveAllow={async (number) => {
                        await controllerRef.current?.updateCallBlockRule({
                          action: 'remove_allow',
                          number,
                        });
                      }}
                      onSetFlags={async (opts) => {
                        await controllerRef.current?.updateCallBlockRule({
                          action: 'set_flags',
                          ...opts,
                        });
                      }}
                    />
                  )}

                  {commsSubTab === 'contacts' && (
                    <ContactsTab
                      contacts={contacts}
                      loading={contactsLoading}
                      error={contactsError}
                      canSendSms={canSendSms}
                      onRefresh={handleFetchContacts}
                      onSendSmsToContact={(phone, name) => {
                        setSmsComposeTarget({ phone, name, nonce: Date.now() });
                        setCommsSubTab('sms');
                        if (smsThreads.length === 0) void handleFetchSmsThreads();
                      }}
                    />
                  )}

                  {commsSubTab === 'social' && (
                    <SocialMessagesTab
                      threadsData={socialThreadsData}
                      messagesData={socialMessagesData}
                      loadingThreads={socialThreadsLoading}
                      loadingMessages={socialMessagesLoading}
                      replyFeedback={socialReplyFeedback}
                      onDismissReplyFeedback={() => setSocialReplyFeedback(null)}
                      onRefreshThreads={handleFetchSocialThreads}
                      onOpenThread={handleOpenSocialThread}
                      onReplyThread={async (threadKey, body) => {
                        setSocialReplyFeedback(null);
                        await controllerRef.current?.performSocialAction({
                          action: 'reply',
                          threadKey,
                          body,
                        });
                      }}
                      onSaveKeywords={async (keywords) => {
                        await controllerRef.current?.performSocialAction({
                          action: 'set_keywords',
                          keywords,
                        });
                      }}
                      onClearArchive={async () => {
                        await controllerRef.current?.performSocialAction({ action: 'clear' });
                      }}
                    />
                  )}
            </div>
          )}

          {/* TAB 4: MÉDIAS (POSITION | PHOTOS | DIRECT | ÉCRAN) */}
          {viewerTab === 'media' && (
            <div className="space-y-3.5">
              <div className="sc-segment grid-cols-4">
                {[
                  { id: 'location' as const, label: 'Position', Icon: MapPin },
                  { id: 'photos' as const, label: 'Photos', Icon: ImageIcon },
                  { id: 'live' as const, label: 'Direct', Icon: Video },
                  { id: 'wallpaper' as const, label: 'Écran', Icon: ImageIcon },
                ].map(({ id, label, Icon }) => (
                  <button
                    key={id}
                    type="button"
                    onClick={() => openMediaSubTab(id)}
                    className={`inline-flex items-center justify-center gap-1 rounded-lg px-1 py-2 text-[11px] font-semibold transition sm:gap-1.5 sm:text-xs ${
                      mediaSubTab === id
                        ? 'bg-white text-gray-900 shadow-sm dark:bg-[#232a38] dark:text-white'
                        : 'text-gray-600 dark:text-gray-300'
                    }`}
                  >
                    <Icon className="h-3.5 w-3.5 shrink-0" />
                    <span className="truncate">{label}</span>
                  </button>
                ))}
              </div>

              {mediaSubTab === 'location' ? (
                <SimpleLocationView
                  location={locationData}
                  loading={locationLoading}
                  error={locationError}
                  canViewLocation={canViewLocation}
                  canManageGeofences={canUseDeviceControl}
                  history={locationHistory}
                  historyLoading={locationHistoryLoading}
                  geofences={screenTime?.geofences ?? []}
                  onPingLocation={handlePingLocation}
                  onFetchHistory={async (fromTs, toTs) => {
                    setLocationHistoryLoading(true);
                    await controllerRef.current?.requestLocationHistory(fromTs, toTs, 1800);
                    window.setTimeout(() => setLocationHistoryLoading(false), 12000);
                  }}
                  onClearHistory={async () => {
                    await controllerRef.current?.clearRemoteLocationHistory();
                    setLocationHistory(null);
                  }}
                  onSaveGeofence={async (opts) => {
                    setControlFeedback(null);
                    await controllerRef.current?.saveRemoteGeofence(opts);
                  }}
                  onDeleteGeofence={async (id) => {
                    setControlFeedback(null);
                    await controllerRef.current?.saveRemoteGeofence({ id, delete: true });
                  }}
                />
              ) : mediaSubTab === 'wallpaper' ? (
                    <WallpaperCard
                      onApplyWallpaper={async (base64Jpeg, target) => {
                        setControlFeedback(null);
                        await controllerRef.current?.setRemoteWallpaper(base64Jpeg, target);
                      }}
                    />
                  ) : mediaSubTab === 'photos' ? (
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
                        await controllerRef.current?.performGalleryAction(
                          'restore_quarantine',
                          item.id
                        );
                        window.setTimeout(() => setGalleryActionBusy(false), 12000);
                      }}
                      onDeleteQuarantine={async (item) => {
                        setGalleryActionFeedback(null);
                        setGalleryActionBusy(true);
                        pendingGalleryTargetIdRef.current = item.id;
                        await controllerRef.current?.performGalleryAction(
                          'delete_quarantine',
                          item.id
                        );
                        window.setTimeout(() => setGalleryActionBusy(false), 12000);
                      }}
                      onCloseLightbox={() => {
                        setLightboxPhoto(null);
                        setGalleryActionBusy(false);
                      }}
                      onDismissFeedback={() => setGalleryActionFeedback(null)}
                    />
                  ) : (
                    <LiveMediaTab
                      streamNotice={streamNotice}
                      videoContainerRef={videoContainerRef}
                      videoRef={videoRef}
                      isStreaming={isStreaming}
                      mediaMode={mediaMode}
                      cameraFacing={cameraFacing}
                      localAudioMuted={localAudioMuted}
                      canViewScreen={canViewScreen}
                      canSwitchCam={canSwitchCam}
                      canUseAudio={canUseAudio}
                      canUseIntercom={canUseIntercom}
                      remoteMicEnabled={remoteMicEnabled}
                      talkieActive={talkieActive}
                      talkieLocked={talkieLocked}
                      telemetry={telemetry}
                      snapshots={snapshots}
                      onWakeMedia={handleWakeMedia}
                      onStopStream={async () => {
                        await controllerRef.current?.stopCameraStream();
                      }}
                      onToggleFacing={handleToggleFacing}
                      onToggleRemoteMic={handleToggleRemoteMic}
                      onToggleTorch={async () => {
                        await controllerRef.current?.toggleTorch(!(telemetry?.torchEnabled ?? false));
                      }}
                      onCaptureSnapshot={handleCaptureSnapshot}
                      onToggleLocalAudioMuted={() => setLocalAudioMuted((m) => !m)}
                      onFullscreen={handleFullscreen}
                      onToggleTalkie={() => {
                        if (talkieActive) {
                          setTalkieLocked(false);
                          void controllerRef.current?.stopTalkie();
                        } else {
                          setTalkieLocked(true);
                          void controllerRef.current?.startTalkie();
                        }
                      }}
                    />
                  )}
            </div>
          )}

          {/* TAB 5: APPAREIL & SÉCURITÉ */}
          {viewerTab === 'device' && (
            <div className="space-y-4">
              <SystemCommandCard
                data={systemStatus}
                loading={systemStatusLoading}
                onRefresh={handleFetchSystemStatus}
                onSetVolume={async (stream, percent) => {
                  await controllerRef.current?.sendSystemControl({
                    action: 'set_volume',
                    stream,
                    percent,
                  });
                }}
                onSetRinger={async (mode) => {
                  await controllerRef.current?.sendSystemControl({
                    action: 'set_ringer',
                    mode,
                  });
                }}
                onSetBrightness={async (percent) => {
                  await controllerRef.current?.sendSystemControl({
                    action: 'set_brightness',
                    percent,
                  });
                }}
              />

              <ParentPushAlertsCard
                familyKey={account?.familyKey}
                childCode={fullCode}
              />

              {/* Surgical Total Accessibility & Protection Card */}
              <div className="sc-card space-y-3 p-4">
                <div className="flex items-center gap-2.5">
                  <div className="flex h-9 w-9 shrink-0 items-center justify-center rounded-xl bg-blue-50 text-blue-600 dark:bg-blue-500/15 dark:text-blue-400">
                    <ShieldCheck className="h-5 w-5" />
                  </div>
                  <div>
                    <h3 className="text-sm font-semibold text-gray-900 dark:text-white">
                      Protection chirurgicale & Accessibilité
                    </h3>
                    <p className="text-xs text-gray-500 dark:text-gray-400">
                      Paramètres généraux & Play Store ouverts · AdminHub & onglet
                      Administrateur verrouillés par PIN
                    </p>
                  </div>
                </div>

                <div className="grid grid-cols-2 gap-2 text-xs">
                  {[
                    {
                      label: 'Service d’accessibilité',
                      ok: Boolean(ph?.accessibilityService),
                    },
                    {
                      label: 'Droits administrateur',
                      ok: Boolean(ph?.deviceAdmin),
                    },
                    {
                      label: 'Données d’utilisation',
                      ok: Boolean(ph?.usageAccess),
                    },
                    {
                      label: 'Superposition écran',
                      ok: Boolean(ph?.overlay),
                    },
                  ].map((item) => (
                    <div
                      key={item.label}
                      className={`flex items-center gap-2 rounded-xl border px-3 py-2.5 ${
                        item.ok
                          ? 'border-emerald-200 bg-emerald-50/70 text-emerald-800 dark:border-emerald-500/25 dark:bg-emerald-500/10 dark:text-emerald-300'
                          : 'border-amber-200 bg-amber-50/70 text-amber-800 dark:border-amber-500/25 dark:bg-amber-500/10 dark:text-amber-300'
                      }`}
                    >
                      {item.ok ? (
                        <CheckCircle2 className="h-4 w-4 shrink-0" />
                      ) : (
                        <AlertTriangle className="h-4 w-4 shrink-0" />
                      )}
                      <span className="truncate font-medium">{item.label}</span>
                    </div>
                  ))}
                </div>
              </div>

              {/* Lost Mode / Emergency Recovery Card */}
              {canUseDeviceControl && (
                <div className="sc-card space-y-3 p-4">
                  <div className="flex items-center justify-between gap-2">
                    <div className="flex items-center gap-2.5">
                      <div
                        className={`flex h-9 w-9 shrink-0 items-center justify-center rounded-xl ${
                          screenTime?.lostMode?.enabled || telemetry?.lostModeEnabled
                            ? 'bg-rose-50 text-rose-600 dark:bg-rose-500/15 dark:text-rose-400'
                            : 'bg-slate-100 text-slate-700 dark:bg-white/[0.06] dark:text-slate-300'
                        }`}
                      >
                        <Smartphone className="h-4.5 w-4.5" />
                      </div>
                      <div>
                        <h3 className="text-sm font-semibold text-gray-900 dark:text-white">
                          Mode Téléphone Perdu
                        </h3>
                        <p className="text-xs text-gray-500 dark:text-gray-400">
                          Verrouille l’appareil avec un message et un numéro d’appel d’urgence
                        </p>
                      </div>
                    </div>

                    {(screenTime?.lostMode?.enabled || telemetry?.lostModeEnabled) && (
                      <button
                        type="button"
                        onClick={() =>
                          void controllerRef.current?.setRemoteLostMode({ enabled: false })
                        }
                        className="rounded-xl bg-emerald-600 px-3 py-1.5 text-xs font-semibold text-white sc-solid-white transition hover:bg-emerald-700"
                      >
                        Désactiver
                      </button>
                    )}
                  </div>

                  <form
                    onSubmit={(e) => {
                      e.preventDefault();
                      setControlFeedback(null);
                      void controllerRef.current?.setRemoteLostMode({
                        enabled: true,
                        message:
                          lostMessageInput.trim() ||
                          screenTime?.lostMode?.message ||
                          'Ce téléphone est égaré. Merci d’appeler le propriétaire.',
                        phoneNumber:
                          lostPhoneInput.trim() || screenTime?.lostMode?.phoneNumber || '',
                        ringNow: true,
                      });
                    }}
                    className="space-y-2"
                  >
                    <input
                      type="text"
                      maxLength={140}
                      value={lostMessageInput}
                      onChange={(e) => setLostMessageInput(e.target.value)}
                      placeholder="Message affiché sur l’écran verrouillé…"
                      className="sc-input w-full"
                    />
                    <div className="flex gap-2">
                      <input
                        type="tel"
                        maxLength={24}
                        value={lostPhoneInput}
                        onChange={(e) => setLostPhoneInput(e.target.value)}
                        placeholder={
                          screenTime?.lostMode?.phoneNumber || 'Numéro à appeler (optionnel)'
                        }
                        className="sc-input min-w-0 flex-1 font-mono"
                      />
                      <button
                        type="submit"
                        className="shrink-0 rounded-xl bg-rose-600 px-3.5 py-2 text-xs font-semibold text-white sc-solid-white transition hover:bg-rose-700"
                      >
                        Activer & sonner
                      </button>
                    </div>
                  </form>
                </div>
              )}

              {/* Admin PIN Card */}
              <div className="sc-card space-y-2.5 p-4">
                <div className="flex items-center gap-2 text-xs font-semibold text-gray-900 dark:text-white">
                  <KeyRound className="h-4 w-4 text-gray-500" />
                  <span>Code PIN administrateur</span>
                </div>
                <p className="text-[11px] text-gray-500 dark:text-gray-400">
                  Requis sur l’appareil pour ouvrir les réglages AdminHub, l’onglet
                  Administrateur ou retirer l’application.
                </p>
                <form
                  onSubmit={(e) => {
                    e.preventDefault();
                    if (newPinInput.trim().length < 4) return;
                    setControlFeedback(null);
                    void controllerRef.current?.setRemoteAdminPin(newPinInput.trim(), true);
                    setNewPinInput('');
                  }}
                  className="flex gap-2"
                >
                  <input
                    type="password"
                    maxLength={12}
                    value={newPinInput}
                    onChange={(e) => setNewPinInput(e.target.value)}
                    placeholder="Nouveau code PIN (4 à 12 car.)"
                    className="sc-input min-w-0 flex-1"
                  />
                  <button
                    type="submit"
                    disabled={newPinInput.trim().length < 4}
                    className="shrink-0 rounded-xl bg-slate-900 px-4 py-2.5 text-xs font-semibold text-white sc-solid-white disabled:opacity-35 dark:bg-blue-600"
                  >
                    Enregistrer
                  </button>
                </form>
              </div>

              {/* Recent Security Events */}
              {securityEvents.length > 0 && (
                <div className="sc-card overflow-hidden">
                  <div className="flex items-center justify-between border-b border-gray-100 px-4 py-3 dark:border-white/[0.06]">
                    <span className="text-xs font-semibold text-gray-900 dark:text-white">
                      Journal récent ({securityEvents.length})
                    </span>
                    <button
                      type="button"
                      onClick={() => void controllerRef.current?.clearRemoteSecurityEvents()}
                      className="inline-flex items-center gap-1 rounded-lg px-2 py-1 text-[11px] font-semibold text-gray-500 transition hover:bg-gray-100 hover:text-rose-600 dark:text-gray-400 dark:hover:bg-white/[0.06] dark:hover:text-rose-400"
                    >
                      <Trash2 className="h-3 w-3" />
                      <span>Effacer</span>
                    </button>
                  </div>
                  <div className="max-h-60 divide-y divide-gray-100 overflow-y-auto dark:divide-white/[0.05]">
                    {securityEvents.slice(0, 15).map((ev) => (
                      <div key={ev.id} className="px-4 py-2.5 text-xs">
                        <div className="flex items-center justify-between gap-2">
                          <span className="font-semibold text-gray-900 dark:text-white">
                            {ev.title}
                          </span>
                          <span className="sc-tabular shrink-0 text-[10px] text-gray-400">
                            {new Date(ev.timestamp).toLocaleTimeString('fr-FR', {
                              hour: '2-digit',
                              minute: '2-digit',
                            })}
                          </span>
                        </div>
                        <p className="mt-0.5 text-[11px] text-gray-500 dark:text-gray-400">
                          {ev.detail}
                        </p>
                        {ev.photoBase64 && (
                          <img
                            src={`data:image/jpeg;base64,${ev.photoBase64}`}
                            alt="Capture sécurité"
                            className="mt-2 max-h-36 rounded-xl border border-gray-200 object-cover dark:border-white/10"
                          />
                        )}
                      </div>
                    ))}
                  </div>
                </div>
              )}
            </div>
          )}
        </div>
      </div>

      {/* MOBILE FIXED BOTTOM 5-TAB KIDSLOX BAR (< lg) */}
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
              <span className="truncate">{label}</span>
            </button>
          ))}
        </div>
      </nav>
    </div>
  );
};
