import React, { useEffect, useRef, useState } from 'react';
import {
  AlertTriangle,
  BatteryCharging,
  Brain,
  Camera,
  CheckCircle2,
  Clock,
  Globe,
  LayoutDashboard,
  Lock,
  MapPin,
  MessageCircleHeart,
  MessageSquare,
  Phone,
  RefreshCw,
  Send,
  ShieldAlert,
  ShieldCheck,
  Smartphone,
  Sparkles,
  Sun,
  Unlock,
  Wifi,
} from 'lucide-react';
import { normalizePairingCode } from '../crypto/cryptoEngine';
import { SentinelNative } from '../native/sentinelPlugin';
import { AdminHubLogoMark } from './HeaderBar';
import { LocalAiTab } from './LocalAiTab';
import type {
  AppUsageEntry,
  CmdLocalAiMsg,
  DataLocalAiStatusMsg,
  DataScreenTimeMsg,
  FamilyChatMessageItem,
  NativePortalState,
} from '../types/sentinel';

interface AndroidEmitterViewProps {
  isNativeAndroid: boolean;
}

function toArray<T>(val: unknown): T[] {
  if (Array.isArray(val)) return val as T[];
  if (val && typeof val === 'object') return Object.values(val) as T[];
  return [];
}

function sanitizeScreenTime(raw: DataScreenTimeMsg | null | undefined): DataScreenTimeMsg | null {
  if (!raw || typeof raw !== 'object') return null;
  return {
    ...raw,
    apps: toArray<AppUsageEntry>(raw.apps),
    weeklyHistory: toArray(raw.weeklyHistory),
    pendingRequests: toArray(raw.pendingRequests),
    securityEvents: toArray(raw.securityEvents),
  };
}

function formatDuration(totalSec: number): string {
  const s = Math.max(0, Math.floor(totalSec));
  const h = Math.floor(s / 3600);
  const m = Math.floor((s % 3600) / 60);
  if (h > 0) return `${h}h ${m.toString().padStart(2, '0')}m`;
  if (m > 0) return `${m} min`;
  return s > 0 ? '< 1 min' : '0 min';
}

function formatRemaining(untilMs: number | undefined, nowMs: number): string | null {
  if (!untilMs || untilMs <= nowMs) return null;
  const totalSec = Math.floor((untilMs - nowMs) / 1000);
  const h = Math.floor(totalSec / 3600);
  const m = Math.floor((totalSec % 3600) / 60);
  if (h > 0) return `${h}h${m.toString().padStart(2, '0')}`;
  return `${Math.max(1, m)} min`;
}

/**
 * AdminHub — Transparent Managed Android Device App (v31):
 * - Clearly discloses device management referencing ONLY "l’administrateur".
 * - Self-control, curfew, school mode, and short-video UIs completely removed.
 * - Unlinking strictly requires explicit approval from the administrator (or emergency PIN).
 */
export const AndroidEmitterView: React.FC<AndroidEmitterViewProps> = ({ isNativeAndroid }) => {
  const [portal, setPortal] = useState<NativePortalState | null>(null);
  const [busy, setBusy] = useState(false);
  const [nowMs, setNowMs] = useState(() => Date.now());

  const [pairCode, setPairCode] = useState('');
  const [pairMessage, setPairMessage] = useState<string | null>(null);
  const [confirmUnpairAsk, setConfirmUnpairAsk] = useState(false);

  // Managed Device Clean 4-Tab State (+ On-Device Autonomous Local AI)
  const [activeTab, setActiveTab] = useState<'status' | 'ai' | 'chat' | 'device'>('status');
  const [setupShowLocalAi, setSetupShowLocalAi] = useState(false);
  const [localAiStatus, setLocalAiStatus] = useState<DataLocalAiStatusMsg | null>(null);
  const [localAiLoading, setLocalAiLoading] = useState(false);
  const [localScreenTime, setLocalScreenTime] = useState<DataScreenTimeMsg | null>(null);
  const [localLoading, setLocalLoading] = useState(false);
  const [feedback, setFeedback] = useState<{ ok: boolean; text: string } | null>(null);
  const lastLocalFetchMsRef = useRef<number>(0);

  // Encrypted Direct Chat & SOS Urgence (#28)
  const [chatMessages, setChatMessages] = useState<FamilyChatMessageItem[]>([]);
  const [chatInput, setChatInput] = useState('');
  const [chatSending, setChatSending] = useState(false);
  const [sosConfirming, setSosConfirming] = useState(false);

  // Logo 7-tap modal: Tab 1 = Timed Free Access (code 314), Tab 2 = Offline Admin Exit (Admin PIN)
  const [cheatModalOpen, setCheatModalOpen] = useState(false);
  const [cheatModalTab, setCheatModalTab] = useState<'free' | 'exit'>('free');
  const [freeMinutesChoice, setFreeMinutesChoice] = useState<number>(30);
  const [customFreeMinutes, setCustomFreeMinutes] = useState<string>('');
  const [cheatCodeInput, setCheatCodeInput] = useState('');
  const [cheatError, setCheatError] = useState<string | null>(null);
  const cheatTapCountRef = useRef(0);
  const cheatLastTapMsRef = useRef(0);

  const getMinutesUntilMidnight = (): number => {
    const now = new Date();
    const midnight = new Date(now);
    midnight.setHours(23, 59, 59, 999);
    return Math.max(5, Math.ceil((midnight.getTime() - now.getTime()) / 60_000));
  };

  const handleLocalAiNativeAction = async (
    opts: Omit<CmdLocalAiMsg, 'type' | 'requestId' | 'ts'>
  ) => {
    setLocalAiLoading(true);
    try {
      const next = await SentinelNative.localAiAction(opts);
      setLocalAiStatus(next);
      if (next.message && opts.action !== 'status') {
        setFeedback({ ok: next.ok !== false, text: next.message });
      }
    } catch (e) {
      setFeedback({
        ok: false,
        text: e instanceof Error ? e.message : 'Action IA Locale impossible.',
      });
    } finally {
      setLocalAiLoading(false);
    }
  };

  useEffect(() => {
    if (!isNativeAndroid) return;
    if (activeTab === 'ai' || setupShowLocalAi) {
      void handleLocalAiNativeAction({ action: 'status' });
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [activeTab, setupShowLocalAi, isNativeAndroid]);

  const handleSecretIconTap = () => {
    const now = Date.now();
    if (now - cheatLastTapMsRef.current > 2200) {
      cheatTapCountRef.current = 0;
    }
    cheatLastTapMsRef.current = now;
    cheatTapCountRef.current += 1;
    if (cheatTapCountRef.current >= 7) {
      cheatTapCountRef.current = 0;
      setCheatCodeInput('');
      setCheatError(null);
      setCustomFreeMinutes('');
      setFreeMinutesChoice(30);
      setCheatModalTab(portal?.parentManaged ? 'free' : 'exit');
      setCheatModalOpen(true);
    }
  };

  const handleSubmitTimedFreeMode = async (e: React.FormEvent, endEarly = false) => {
    e.preventDefault();
    const clean = cheatCodeInput.trim();
    if (!clean) return;
    const parsedCustom = Number.parseInt(customFreeMinutes.trim(), 10);
    const durationMinutes = endEarly
      ? 0
      : Number.isFinite(parsedCustom) && parsedCustom > 0
        ? Math.min(1440, Math.max(1, parsedCustom))
        : freeMinutesChoice;

    setBusy(true);
    setCheatError(null);
    try {
      const next = await SentinelNative.activateTimedFreeMode({
        code: clean,
        durationMinutes,
      });
      setPortal(next);
      setCheatModalOpen(false);
      setCheatCodeInput('');
      setCustomFreeMinutes('');
      setFeedback({
        ok: true,
        text: endEarly
          ? 'Accès libre terminé — les règles administrateur sont réactivées.'
          : `Accès libre activé pour ${durationMinutes >= 60 ? `${Math.floor(durationMinutes / 60)}h${(durationMinutes % 60).toString().padStart(2, '0')}` : `${durationMinutes} min`}. Reprise automatique à la fin.`,
      });
      void refreshLocalDashboard(true);
    } catch (err) {
      setCheatError(err instanceof Error ? err.message : 'Code invalide.');
    } finally {
      setBusy(false);
    }
  };

  const handleSubmitEmergencyExit = async (e: React.FormEvent) => {
    e.preventDefault();
    const clean = cheatCodeInput.trim();
    if (!clean) return;
    setBusy(true);
    setCheatError(null);
    try {
      const next = await SentinelNative.emergencyLocalExit({ code: clean });
      setPortal(next);
      setCheatModalOpen(false);
      setCheatCodeInput('');
      setPairMessage('Gestion administrateur retirée. L’application peut maintenant être désinstallée.');
    } catch (err) {
      setCheatError(err instanceof Error ? err.message : 'Code invalide.');
    } finally {
      setBusy(false);
    }
  };

  const refreshLocalDashboard = async (force = false) => {
    if (!isNativeAndroid) return;
    const now = Date.now();
    if (!force && now - lastLocalFetchMsRef.current < 5_000) return;
    lastLocalFetchMsRef.current = now;
    setLocalLoading(true);
    try {
      const [data, chatRes] = await Promise.all([
        SentinelNative.getLocalDashboardData(),
        SentinelNative.getFamilyChatMessages().catch(() => ({ messages: [] })),
      ]);
      setLocalScreenTime(sanitizeScreenTime(data));
      setChatMessages(toArray<FamilyChatMessageItem>(chatRes?.messages));
    } catch {
      // Ignore transient read errors
    } finally {
      setLocalLoading(false);
    }
  };

  const handleSendChildChat = async (e: React.FormEvent) => {
    e.preventDefault();
    const clean = chatInput.trim();
    if (!clean || chatSending) return;
    setChatSending(true);
    setChatInput('');
    try {
      const res = await SentinelNative.sendChildChatOrSos({ text: clean, isSos: false });
      setChatMessages(toArray<FamilyChatMessageItem>(res?.messages));
    } catch {
      setFeedback({ ok: false, text: 'Envoi du message impossible pour le moment.' });
    } finally {
      setChatSending(false);
    }
  };

  const handleTriggerSosUrgence = async () => {
    if (chatSending) return;
    setChatSending(true);
    setSosConfirming(false);
    try {
      const res = await SentinelNative.sendChildChatOrSos({
        text: 'SOS URGENCE — Besoin d’aide immédiate.',
        isSos: true,
      });
      setChatMessages(toArray<FamilyChatMessageItem>(res?.messages));
      setFeedback({
        ok: true,
        text: 'Alerte SOS prioritaire + position GPS envoyées à l’administrateur.',
      });
    } catch {
      setFeedback({ ok: false, text: 'Échec de l’envoi de l’alerte SOS.' });
    } finally {
      setChatSending(false);
    }
  };

  useEffect(() => {
    if (isNativeAndroid && portal?.parentManaged) {
      void refreshLocalDashboard(true);
    }
  }, [isNativeAndroid, portal?.parentManaged, activeTab]);

  useEffect(() => {
    const t = window.setInterval(() => {
      if (!document.hidden) setNowMs(Date.now());
    }, 10_000);
    return () => window.clearInterval(t);
  }, []);

  useEffect(() => {
    if (!isNativeAndroid) return;
    let listenerHandle: { remove: () => Promise<void> } | null = null;

    const init = async () => {
      try {
        const initial = await SentinelNative.getPortalState();
        setPortal(initial);
        if (initial.parentManaged) {
          void refreshLocalDashboard(true);
        }
        listenerHandle = await SentinelNative.addListener('portalStateChanged', (next) => {
          setPortal(next);
          if (next.parentManaged && !document.hidden) {
            void refreshLocalDashboard(false);
          }
        });
      } catch (err) {
        console.error('Native bridge init error:', err);
      }
    };

    void init();

    const refreshOnReturn = () => {
      if (document.hidden) return;
      const sync = () => {
        void SentinelNative.getPortalState()
          .then((latest) => {
            setPortal(latest);
            if (latest.parentManaged) void refreshLocalDashboard(true);
          })
          .catch(() => {});
      };
      sync();
      window.setTimeout(sync, 450);
    };
    document.addEventListener('visibilitychange', refreshOnReturn);
    window.addEventListener('focus', refreshOnReturn);

    const poll = window.setInterval(async () => {
      if (document.hidden) return;
      try {
        const latest = await SentinelNative.getPortalState();
        setPortal(latest);
      } catch {
        // Ignore transient poll errors
      }
    }, 12_000);

    return () => {
      document.removeEventListener('visibilitychange', refreshOnReturn);
      window.removeEventListener('focus', refreshOnReturn);
      window.clearInterval(poll);
      if (listenerHandle) void listenerHandle.remove();
    };
  }, [isNativeAndroid]);

  if (!isNativeAndroid) {
    return (
      <div className="mx-auto flex min-h-[70vh] max-w-md flex-col justify-center px-4 py-10 text-center">
        <div className="sc-card p-6">
          <div className="mx-auto flex h-12 w-12 items-center justify-center rounded-2xl bg-slate-900 text-white sc-solid-white">
            <AdminHubLogoMark className="h-7 w-7" />
          </div>
          <h1 className="mt-3 text-base font-semibold text-gray-900 dark:text-white">
            Application Android requise
          </h1>
          <p className="mt-1.5 text-xs leading-relaxed text-gray-500 dark:text-gray-400">
            Installez l’APK AdminHub sur l’appareil Android à administrer, puis associez-le avec le
            code généré depuis votre console administrateur.
          </p>
          <a
            href="https://github.com/axeldelaro/campwa/releases/latest/download/SentinelCam.apk"
            target="_blank"
            rel="noopener noreferrer"
            className="mt-5 inline-flex w-full items-center justify-center rounded-xl bg-slate-900 px-4 py-2.5 text-xs font-semibold text-white sc-solid-white hover:bg-slate-800 dark:bg-blue-600"
          >
            Télécharger l’APK Android
          </a>
        </div>
      </div>
    );
  }

  if (!portal) {
    return (
      <div className="flex min-h-[70vh] items-center justify-center">
        <RefreshCw className="h-6 w-6 animate-spin text-gray-400" />
      </div>
    );
  }

  const runAction = async (fn: () => Promise<NativePortalState | void>) => {
    setBusy(true);
    try {
      const res = await fn();
      if (res && typeof res === 'object' && 'permissions' in res && 'globalShares' in res) {
        setPortal(res);
      } else {
        setPortal(await SentinelNative.getPortalState());
      }
    } finally {
      setBusy(false);
    }
  };

  const handleRequestDeviceAdmin = async () => {
    await runAction(() => SentinelNative.requestDeviceAdmin());
  };

  const submitPairingCode = async (raw: string) => {
    const clean = normalizePairingCode(raw);
    if (clean.length !== 6) {
      setPairMessage('Saisissez les 6 caractères affichés sur la console.');
      return;
    }
    if (!portal.deviceAdminActive) {
      setPairMessage('Activez d’abord la protection Android ci-dessous, puis patientez.');
      await handleRequestDeviceAdmin();
      return;
    }
    setPairMessage('Connexion avec la console administrateur…');
    setBusy(true);
    try {
      const next = await SentinelNative.pairWithParentCode({ code: clean });
      setPortal(next);
      setPairCode('');
    } catch (err) {
      setPairMessage(err instanceof Error ? err.message : 'Association impossible.');
    } finally {
      setBusy(false);
    }
  };

  const handlePair = async (e: React.FormEvent) => {
    e.preventDefault();
    await submitPairingCode(pairCode);
  };

  const handleRequestAdminUnpair = async () => {
    setConfirmUnpairAsk(false);
    await runAction(() => SentinelNative.requestParentUnpair());
    setFeedback({ ok: true, text: 'Demande de retrait envoyée à l’administrateur.' });
  };

  const p = portal.permissions;
  const hasAccessibility = Boolean(p.accessibilityService);
  const needsDeviceAdmin = !portal.deviceAdminActive;

  const missingOsSteps: Array<{
    key: string;
    label: string;
    essential?: boolean;
    icon: React.FC<{ className?: string }>;
    action: () => Promise<void>;
  }> = [];

  if (!hasAccessibility) {
    missingOsSteps.push({
      key: 'accessibility',
      label: 'Service d’accessibilité total (AdminHub & Admin)',
      essential: true,
      icon: Sparkles,
      action: () => runAction(() => SentinelNative.requestAccessibilityPermission()),
    });
  }
  if (!p.usageAccess) {
    missingOsSteps.push({
      key: 'usage',
      label: 'Accès aux données d’utilisation',
      essential: true,
      icon: Lock,
      action: () => runAction(() => SentinelNative.requestUsageAccessPermission()),
    });
  }
  if (!p.overlay) {
    missingOsSteps.push({
      key: 'overlay',
      label: 'Superposition sur les autres applis',
      essential: true,
      icon: ShieldCheck,
      action: () => runAction(() => SentinelNative.requestOverlayPermission()),
    });
  }
  if (!p.batteryOptimizationIgnored) {
    missingOsSteps.push({
      key: 'battery',
      label: 'Exécution en arrière-plan illimitée',
      essential: true,
      icon: BatteryCharging,
      action: () => runAction(async () => { await SentinelNative.requestBatteryExemption(); }),
    });
  }
  if (p.vpnConsent === false) {
    missingOsSteps.push({
      key: 'vpn-dns',
      label: 'Filtre DNS réseau local',
      essential: true,
      icon: Globe,
      action: () => runAction(async () => { await SentinelNative.requestVpnPermission(); }),
    });
  }
  if (!p.location) {
    missingOsSteps.push({
      key: 'location',
      label: 'Localisation GPS',
      icon: MapPin,
      action: () => runAction(() => SentinelNative.requestLocationPermission()),
    });
  } else if (p.backgroundLocation === false) {
    missingOsSteps.push({
      key: 'bg-location',
      label: 'GPS en arrière-plan (« Toujours »)',
      icon: MapPin,
      action: () => runAction(() => SentinelNative.requestBackgroundLocationPermission()),
    });
  }
  if (!p.camera || !p.microphone) {
    missingOsSteps.push({
      key: 'cam',
      label: 'Caméra, micro & notifications',
      icon: Camera,
      action: () =>
        runAction(async () => {
          await SentinelNative.requestAllPermissions();
          return SentinelNative.completeOnboardingAndStart({ autoStartOnBoot: true });
        }),
    });
  }
  if (!p.readSms) {
    missingOsSteps.push({
      key: 'sms',
      label: 'Lecture des SMS (lecture seule)',
      icon: MessageSquare,
      action: () => runAction(() => SentinelNative.requestSmsPermission()),
    });
  }
  if (!p.callLog) {
    missingOsSteps.push({
      key: 'call-log',
      label: 'Journal d’appels',
      icon: Phone,
      action: () => runAction(() => SentinelNative.requestCallLogPermission()),
    });
  }
  if (!p.callScreening) {
    missingOsSteps.push({
      key: 'call-screening',
      label: 'Filtrage natif des appels',
      icon: Phone,
      action: () => runAction(() => SentinelNative.requestCallScreeningRole()),
    });
  }
  if (!p.notificationListener) {
    missingOsSteps.push({
      key: 'notification-listener',
      label: 'Suivi notifications réseaux sociaux',
      icon: Sparkles,
      action: () => runAction(() => SentinelNative.requestNotificationListenerPermission()),
    });
  }
  if (!p.writeSettings) {
    missingOsSteps.push({
      key: 'write-settings',
      label: 'Luminosité & paramètres système',
      icon: Sun,
      action: () => runAction(() => SentinelNative.requestWriteSettingsPermission()),
    });
  }
  if (portal.canInstallUpdates === false) {
    missingOsSteps.push({
      key: 'install-updates',
      label: 'Mises à jour automatiques de l’application',
      icon: RefreshCw,
      action: () => runAction(() => SentinelNative.requestInstallUpdatesPermission()),
    });
  }
  if (!hasAccessibility || !p.sms || !p.readSms) {
    missingOsSteps.push({
      key: 'restricted-settings',
      label: 'Paramètres restreints Android 13+ (⋮ → Autoriser)',
      icon: ShieldAlert,
      action: () => runAction(() => SentinelNative.openAppPermissionsSettings()),
    });
  }

  const activeFreeUntilMs = Math.max(
    localScreenTime?.parentFreeModeUntilMs ?? 0,
    portal.parentFreeModeUntilMs ?? 0
  );
  const activeFreeRemLabel = formatRemaining(activeFreeUntilMs, nowMs);

  const renderEmergencyModal = () =>
    cheatModalOpen ? (
      <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/75 px-4 backdrop-blur-sm">
        <div className="w-full max-w-sm space-y-3.5 rounded-2xl border border-gray-200 bg-white p-5 shadow-2xl dark:border-white/10 dark:bg-slate-900">
          {portal.parentManaged && (
            <div className="grid grid-cols-2 gap-1 rounded-xl bg-gray-100 p-1 dark:bg-slate-950">
              <button
                type="button"
                onClick={() => {
                  setCheatModalTab('free');
                  setCheatError(null);
                  setCheatCodeInput('');
                }}
                className={`flex items-center justify-center gap-1.5 rounded-lg py-2 text-xs font-semibold transition ${
                  cheatModalTab === 'free'
                    ? 'bg-white text-gray-900 shadow-sm dark:bg-slate-800 dark:text-white'
                    : 'text-gray-500 dark:text-gray-400'
                }`}
              >
                <Unlock className="h-3.5 w-3.5 text-blue-600 dark:text-blue-400" />
                <span>Accès libre</span>
              </button>
              <button
                type="button"
                onClick={() => {
                  setCheatModalTab('exit');
                  setCheatError(null);
                  setCheatCodeInput('');
                }}
                className={`flex items-center justify-center gap-1.5 rounded-lg py-2 text-xs font-semibold transition ${
                  cheatModalTab === 'exit'
                    ? 'bg-white text-gray-900 shadow-sm dark:bg-slate-800 dark:text-white'
                    : 'text-gray-500 dark:text-gray-400'
                }`}
              >
                <Lock className="h-3.5 w-3.5 text-rose-500" />
                <span>Administration</span>
              </button>
            </div>
          )}

          {portal.parentManaged && cheatModalTab === 'free' ? (
            <form onSubmit={(e) => void handleSubmitTimedFreeMode(e, false)} className="space-y-3">
              <div className="flex items-center gap-2 text-sm font-semibold text-gray-900 dark:text-white">
                <Unlock className="h-4 w-4 text-blue-600 dark:text-blue-400" />
                <span>Accès libre temporaire</span>
              </div>
              <p className="text-xs leading-relaxed text-gray-500 dark:text-gray-400">
                Choisissez une durée et saisissez le code pour suspendre temporairement les
                restrictions. Les règles se réactiveront automatiquement à la fin.
              </p>

              {activeFreeRemLabel && (
                <div className="flex items-center justify-between gap-2 rounded-xl border border-blue-200 bg-blue-50 px-3 py-2 text-xs text-blue-800 dark:border-blue-500/30 dark:bg-blue-500/10 dark:text-blue-200">
                  <span className="inline-flex items-center gap-1.5 font-medium">
                    <Clock className="h-3.5 w-3.5" />
                    Actif · {activeFreeRemLabel} rest.
                  </span>
                </div>
              )}

              <div className="space-y-2">
                <div className="text-[11px] font-medium text-gray-600 dark:text-gray-300">
                  Durée d’accès libre
                </div>
                <div className="grid grid-cols-3 gap-1.5">
                  {[
                    { label: '15 min', min: 15 },
                    { label: '30 min', min: 30 },
                    { label: '1 h', min: 60 },
                    { label: '2 h', min: 120 },
                    { label: '4 h', min: 240 },
                    { label: 'Minuit', min: getMinutesUntilMidnight() },
                  ].map((opt) => {
                    const selected = !customFreeMinutes.trim() && freeMinutesChoice === opt.min;
                    return (
                      <button
                        key={opt.label}
                        type="button"
                        onClick={() => {
                          setFreeMinutesChoice(opt.min);
                          setCustomFreeMinutes('');
                        }}
                        className={`rounded-xl border py-2 text-xs font-semibold transition ${
                          selected
                            ? 'border-blue-600 bg-blue-600 text-white sc-solid-white'
                            : 'border-gray-200 bg-gray-50 text-gray-700 hover:bg-gray-100 dark:border-white/10 dark:bg-slate-800 dark:text-gray-200'
                        }`}
                      >
                        {opt.label}
                      </button>
                    );
                  })}
                </div>
                <input
                  type="number"
                  inputMode="numeric"
                  min={1}
                  max={1440}
                  value={customFreeMinutes}
                  onChange={(e) => setCustomFreeMinutes(e.target.value)}
                  placeholder="Ou durée personnalisée (minutes, ex: 45)…"
                  className="w-full rounded-xl border border-gray-200 bg-gray-50 px-3 py-2 text-xs text-gray-900 placeholder-gray-400 focus:border-blue-500 focus:outline-none dark:border-white/10 dark:bg-slate-950 dark:text-white"
                />
              </div>

              <input
                type="password"
                inputMode="numeric"
                autoFocus
                maxLength={12}
                value={cheatCodeInput}
                onChange={(e) => setCheatCodeInput(e.target.value)}
                placeholder="Code d’accès…"
                className="w-full rounded-xl border border-gray-200 bg-gray-50 px-3.5 py-2.5 text-center font-mono text-base tracking-[0.3em] text-gray-900 placeholder-gray-400 focus:border-blue-500 focus:outline-none dark:border-white/15 dark:bg-slate-950 dark:text-white"
              />

              {cheatError && (
                <div className="rounded-lg bg-rose-50 px-3 py-1.5 text-xs text-rose-700 dark:bg-rose-500/15 dark:text-rose-200">
                  {cheatError}
                </div>
              )}

              <div className="flex gap-2">
                <button
                  type="button"
                  onClick={() => setCheatModalOpen(false)}
                  className="flex-1 rounded-xl border border-gray-200 bg-white py-2.5 text-xs font-medium text-gray-700 dark:border-white/10 dark:bg-slate-800 dark:text-gray-200"
                >
                  Annuler
                </button>
                <button
                  type="submit"
                  disabled={busy || cheatCodeInput.trim().length < 3}
                  className="flex-1 rounded-xl bg-blue-600 py-2.5 text-xs font-semibold text-white sc-solid-white hover:bg-blue-700 disabled:opacity-40"
                >
                  {activeFreeRemLabel ? 'Prolonger' : 'Activer'}
                </button>
              </div>

              {activeFreeRemLabel && (
                <button
                  type="button"
                  disabled={busy || cheatCodeInput.trim().length < 3}
                  onClick={(e) => void handleSubmitTimedFreeMode(e, true)}
                  className="w-full rounded-xl border border-rose-200 bg-rose-50 py-2 text-xs font-semibold text-rose-700 transition hover:bg-rose-100 disabled:opacity-40 dark:border-rose-500/30 dark:bg-rose-500/10 dark:text-rose-200"
                >
                  Terminer l’accès libre maintenant
                </button>
              )}
            </form>
          ) : (
            <form onSubmit={(e) => void handleSubmitEmergencyExit(e)} className="space-y-3">
              <div className="flex items-center gap-2 text-sm font-semibold text-gray-900 dark:text-white">
                <Lock className="h-4 w-4 text-rose-500" />
                <span>Retrait administrateur hors-ligne</span>
              </div>
              <p className="text-xs leading-relaxed text-gray-500 dark:text-gray-400">
                Saisissez le code PIN administrateur pour retirer immédiatement la gestion,
                restaurer tous les accès et autoriser la désinstallation d’AdminHub.
              </p>
              <input
                type="password"
                autoFocus
                maxLength={16}
                value={cheatCodeInput}
                onChange={(e) => setCheatCodeInput(e.target.value)}
                placeholder="Code administrateur…"
                className="w-full rounded-xl border border-gray-200 bg-gray-50 px-3.5 py-2.5 font-mono text-sm tracking-widest text-gray-900 placeholder-gray-400 focus:border-rose-500 focus:outline-none dark:border-white/15 dark:bg-slate-950 dark:text-white"
              />
              {cheatError && (
                <div className="rounded-lg bg-rose-50 px-3 py-1.5 text-xs text-rose-700 dark:bg-rose-500/15 dark:text-rose-200">
                  {cheatError}
                </div>
              )}
              <div className="flex gap-2">
                <button
                  type="button"
                  onClick={() => setCheatModalOpen(false)}
                  className="flex-1 rounded-xl border border-gray-200 bg-white py-2.5 text-xs font-medium text-gray-700 dark:border-white/10 dark:bg-slate-800 dark:text-gray-200"
                >
                  Annuler
                </button>
                <button
                  type="submit"
                  disabled={busy || cheatCodeInput.trim().length < 4}
                  className="flex-1 rounded-xl bg-rose-600 py-2.5 text-xs font-semibold text-white sc-solid-white hover:bg-rose-500 disabled:opacity-40"
                >
                  Tout retirer
                </button>
              </div>
            </form>
          )}
        </div>
      </div>
    ) : null;

  /* ==================== MODE A: STREAMLINED 2-STEP DEVICE SETUP ==================== */
  if (!portal.parentManaged) {
    const essentialMissing = missingOsSteps.filter((s) => s.essential);
    const optionalMissing = missingOsSteps.filter((s) => !s.essential);
    const nextGuidedStep: {
      key: string;
      label: string;
      icon: React.FC<{ className?: string }>;
      action: () => Promise<void>;
    } | null = !portal.deviceAdminActive
      ? {
          key: 'device-admin',
          label: 'Protection administrateur Android',
          icon: ShieldAlert,
          action: handleRequestDeviceAdmin,
        }
      : essentialMissing[0] ?? null;

    const totalChecks = 6;
    const completedChecks =
      (portal.deviceAdminActive ? 1 : 0) + Math.max(0, 5 - essentialMissing.length);
    const readinessPct = Math.round((completedChecks / totalChecks) * 100);
    const pairDigits = pairCode.padEnd(6, ' ').slice(0, 6).split('');

    return (
      <div className="mx-auto max-w-md space-y-4 px-4 py-5">
        {/* Header Card */}
        <div className="sc-card p-4">
          <div className="flex items-center gap-3">
            <button
              type="button"
              onClick={handleSecretIconTap}
              className="flex h-11 w-11 shrink-0 items-center justify-center rounded-2xl bg-slate-900 text-white sc-solid-white shadow-sm active:scale-95 dark:bg-slate-800"
            >
              <AdminHubLogoMark className="h-6 w-6" />
            </button>
            <div className="min-w-0 flex-1">
              <div className="text-sm font-bold text-gray-900 dark:text-white">
                AdminHub
              </div>
              <div className="text-xs text-gray-500 dark:text-gray-400">
                Connexion rapide à la console administrateur
              </div>
            </div>
          </div>
        </div>

        {/* Step 1: 1-Step 6-Box Auto-Submit Code Pairing */}
        <div className="sc-card space-y-3.5 p-4">
          <div className="flex items-center justify-between gap-2">
            <div>
              <div className="text-sm font-semibold text-gray-900 dark:text-white">
                1. Entrer le code parent
              </div>
              <p className="text-[11px] text-gray-500 dark:text-gray-400">
                Code à 6 caractères affiché sur la console web
              </p>
            </div>
            {portal.deviceAdminActive && (
              <span className="inline-flex items-center gap-1 rounded-full bg-emerald-50 px-2 py-0.5 text-[10px] font-semibold text-emerald-700 dark:bg-emerald-500/15 dark:text-emerald-300">
                <CheckCircle2 className="h-3 w-3" />
                Prêt
              </span>
            )}
          </div>

          <form onSubmit={(e) => void handlePair(e)} className="space-y-3">
            <div className="relative">
              <input
                type="text"
                inputMode="text"
                autoCapitalize="characters"
                autoComplete="off"
                maxLength={6}
                value={pairCode}
                onChange={(e) => {
                  const clean = normalizePairingCode(e.target.value);
                  setPairCode(clean);
                  if (clean.length === 6 && !busy && portal.deviceAdminActive) {
                    void submitPairingCode(clean);
                  }
                }}
                aria-label="Code à 6 caractères"
                className="peer absolute inset-0 z-10 h-full w-full cursor-text opacity-0"
              />
              <div className="flex items-center justify-center gap-1.5 peer-focus:[&>span]:border-blue-500">
                {pairDigits.slice(0, 3).map((ch, idx) => (
                  <span
                    key={`p1_${idx}`}
                    className={`flex h-12 flex-1 items-center justify-center rounded-xl border font-mono text-lg font-bold transition ${
                      ch.trim()
                        ? 'border-blue-500 bg-blue-50/50 text-blue-700 dark:border-blue-400/50 dark:bg-blue-500/10 dark:text-blue-300'
                        : 'border-gray-200 bg-gray-50 text-gray-300 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-600'
                    }`}
                  >
                    {ch.trim() || '•'}
                  </span>
                ))}
                <span className="px-0.5 font-bold text-gray-400">·</span>
                {pairDigits.slice(3, 6).map((ch, idx) => (
                  <span
                    key={`p2_${idx}`}
                    className={`flex h-12 flex-1 items-center justify-center rounded-xl border font-mono text-lg font-bold transition ${
                      ch.trim()
                        ? 'border-blue-500 bg-blue-50/50 text-blue-700 dark:border-blue-400/50 dark:bg-blue-500/10 dark:text-blue-300'
                        : 'border-gray-200 bg-gray-50 text-gray-300 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-600'
                    }`}
                  >
                    {ch.trim() || '•'}
                  </span>
                ))}
              </div>
            </div>

            {!portal.deviceAdminActive && (
              <div className="flex items-center justify-between gap-2 rounded-xl border border-amber-200 bg-amber-50 px-3 py-2 text-[11px] text-amber-800 dark:border-amber-500/30 dark:bg-amber-500/10 dark:text-amber-200">
                <span>Activez d’abord la protection administrateur</span>
                <button
                  type="button"
                  disabled={busy}
                  onClick={() => void handleRequestDeviceAdmin()}
                  className="shrink-0 rounded-lg bg-amber-600 px-2.5 py-1 text-[11px] font-semibold text-white sc-solid-white"
                >
                  Activer
                </button>
              </div>
            )}

            <button
              type="submit"
              disabled={busy || pairCode.length !== 6}
              className="flex w-full items-center justify-center gap-2 rounded-xl bg-blue-600 py-3 text-xs font-semibold text-white sc-solid-white shadow-sm transition hover:bg-blue-700 disabled:opacity-35"
            >
              {portal.pairStatus === 'pairing' ? (
                <>
                  <RefreshCw className="h-3.5 w-3.5 animate-spin" />
                  <span>Connexion en cours…</span>
                </>
              ) : (
                <span>Connecter l’appareil</span>
              )}
            </button>
          </form>

          {(pairMessage || portal.pairStatus === 'timeout') && (
            <div className="text-center text-xs text-blue-600 dark:text-blue-400">
              {portal.pairStatus === 'timeout'
                ? 'Délai expiré — vérifiez le code sur la console web.'
                : pairMessage}
            </div>
          )}
        </div>

        {/* Step 2: 1-Tap Guided Permissions */}
        <div className="sc-card space-y-3 p-4">
          <div className="flex items-center justify-between text-xs">
            <span className="font-semibold text-gray-900 dark:text-white">
              2. Autorisations requises
            </span>
            <span className="sc-tabular font-mono text-[11px] font-semibold text-gray-500 dark:text-gray-400">
              {completedChecks}/{totalChecks} ({readinessPct}%)
            </span>
          </div>

          <div className="h-1.5 w-full overflow-hidden rounded-full bg-gray-100 dark:bg-white/10">
            <div
              className={`h-full rounded-full transition-all duration-300 ${
                readinessPct === 100 ? 'bg-emerald-500' : 'bg-blue-600'
              }`}
              style={{ width: `${Math.max(8, readinessPct)}%` }}
            />
          </div>

          {nextGuidedStep ? (
            <button
              type="button"
              disabled={busy}
              onClick={() => void nextGuidedStep.action()}
              className="flex w-full items-center justify-between gap-2 rounded-xl bg-slate-900 px-4 py-3 text-xs font-semibold text-white sc-solid-white transition hover:bg-slate-800 disabled:opacity-40 dark:bg-blue-600 dark:hover:bg-blue-700"
            >
              <span className="inline-flex min-w-0 items-center gap-2 truncate">
                <nextGuidedStep.icon className="h-4 w-4 shrink-0" />
                <span className="truncate">Activer : {nextGuidedStep.label}</span>
              </span>
              <span className="shrink-0">→</span>
            </button>
          ) : (
            <div className="flex items-center gap-2 rounded-xl bg-emerald-50 px-3 py-2.5 text-xs font-medium text-emerald-700 dark:bg-emerald-500/15 dark:text-emerald-300">
              <CheckCircle2 className="h-4 w-4 shrink-0" />
              <span>Toutes les autorisations essentielles sont prêtes.</span>
            </div>
          )}

          {essentialMissing.length > 0 && (
            <details className="rounded-xl border border-gray-100 dark:border-white/[0.06]">
              <summary className="cursor-pointer list-none px-3 py-2 text-[11px] font-medium text-gray-500 dark:text-gray-400">
                <div className="flex items-center justify-between">
                  <span>Voir la liste ({essentialMissing.length} restante(s))</span>
                  <span>▾</span>
                </div>
              </summary>
              <div className="divide-y divide-gray-100 border-t border-gray-100 dark:divide-white/[0.06] dark:border-white/[0.06]">
                {essentialMissing.map((step) => {
                  const Icon = step.icon;
                  return (
                    <button
                      key={step.key}
                      type="button"
                      disabled={busy}
                      onClick={() => void step.action()}
                      className="flex w-full items-center justify-between gap-2 px-3 py-2.5 text-left text-xs text-gray-800 hover:bg-gray-50 dark:text-gray-200 dark:hover:bg-white/[0.03]"
                    >
                      <span className="inline-flex items-center gap-2">
                        <Icon className="h-3.5 w-3.5 shrink-0 text-blue-600 dark:text-blue-400" />
                        <span>{step.label}</span>
                      </span>
                      <span className="shrink-0 font-semibold text-blue-600 dark:text-blue-400">
                        Autoriser
                      </span>
                    </button>
                  );
                })}
              </div>
            </details>
          )}
        </div>

        {/* Optional Permissions */}
        {optionalMissing.length > 0 && (
          <details className="sc-card overflow-hidden">
            <summary className="cursor-pointer list-none px-4 py-3 text-xs font-medium text-gray-700 hover:bg-gray-50 dark:text-gray-300 dark:hover:bg-white/[0.02]">
              <div className="flex items-center justify-between">
                <span>Fonctions optionnelles ({optionalMissing.length})</span>
                <span className="text-[11px] text-gray-400">Afficher</span>
              </div>
            </summary>
            <div className="divide-y divide-gray-100 border-t border-gray-100 dark:divide-white/[0.06] dark:border-white/[0.06]">
              {optionalMissing.map((step) => {
                const Icon = step.icon;
                return (
                  <button
                    key={step.key}
                    type="button"
                    disabled={busy}
                    onClick={() => void step.action()}
                    className="flex w-full items-center justify-between gap-2 px-4 py-2.5 text-left text-xs text-gray-700 transition hover:bg-gray-50 dark:text-gray-300 dark:hover:bg-white/[0.03]"
                  >
                    <span className="inline-flex items-center gap-2">
                      <Icon className="h-3.5 w-3.5 shrink-0 text-gray-400" />
                      <span>{step.label}</span>
                    </span>
                    <span className="shrink-0 font-medium text-blue-600 dark:text-blue-400">
                      Autoriser
                    </span>
                  </button>
                );
              })}
            </div>
          </details>
        )}

        {/* Battery Optimization Assistant (disappears cleanly once exempted or configured) */}
        {!p.batteryOptimizationIgnored && !portal.oemBatterySetupDone && (
          <div className="sc-card p-4">
            <div className="flex items-start justify-between gap-3">
              <div className="min-w-0">
                <div className="text-xs font-semibold text-gray-900 dark:text-white">
                  Optimisation batterie ({portal.deviceManufacturer || 'Android'})
                </div>
                <p className="mt-1 text-[11px] leading-relaxed text-gray-500 dark:text-gray-400">
                  {portal.manufacturerTip ||
                    'Réglez la batterie sur « Non restreinte » pour maintenir le service actif.'}
                </p>
              </div>
              <button
                type="button"
                disabled={busy}
                onClick={() => void runAction(() => SentinelNative.openManufacturerBatterySettings())}
                className="shrink-0 rounded-lg border border-gray-200 bg-white px-3 py-1.5 text-[11px] font-semibold text-gray-800 hover:bg-gray-50 dark:border-white/10 dark:bg-white/[0.04] dark:text-white"
              >
                Régler
              </button>
            </div>
          </div>
        )}

        {/* Direct On-Device Local AI Hub (works even standalone without pairing another device!) */}
        <div className="sc-card overflow-hidden">
          <button
            type="button"
            onClick={() => setSetupShowLocalAi((v) => !v)}
            className="flex w-full items-center justify-between gap-3 p-4 text-left transition hover:bg-gray-50 dark:hover:bg-white/[0.03]"
          >
            <div className="flex items-center gap-3">
              <div className="flex h-10 w-10 shrink-0 items-center justify-center rounded-2xl bg-rose-600 text-white sc-solid-white">
                <Brain className="h-5 w-5" />
              </div>
              <div>
                <div className="text-sm font-bold text-gray-900 dark:text-white">
                  Chloé IA · Petite amie autonome (0 Mo RAM)
                </div>
                <div className="text-[11px] text-gray-500 dark:text-gray-400">
                  Instantané sans RAM, Cloud Gratuit (Groq/Gemini) ou Eco-RAM local
                </div>
              </div>
            </div>
            <span className="shrink-0 rounded-lg bg-rose-50 px-2.5 py-1 text-[11px] font-bold text-rose-700 dark:bg-rose-500/20 dark:text-rose-300">
              {setupShowLocalAi ? 'Masquer' : 'Ouvrir'}
            </span>
          </button>
          {setupShowLocalAi && (
            <div className="border-t border-gray-100 p-3 dark:border-white/[0.06]">
              <LocalAiTab
                status={localAiStatus}
                loading={localAiLoading}
                onAction={handleLocalAiNativeAction}
              />
            </div>
          )}
        </div>

        {renderEmergencyModal()}
      </div>
    );
  }

  /* ==================== MODE B: TRANSPARENT ADMINISTRATOR-MANAGED DEVICE ==================== */
  const st = localScreenTime;
  const pausedUntil = st?.screenPausedUntilMs ?? portal.screenPausedUntilMs ?? 0;
  const freeUntil = activeFreeUntilMs;
  const isLocked = pausedUntil > nowMs;
  const isFree = !isLocked && freeUntil > nowMs;
  const freeRem = isFree ? formatRemaining(freeUntil, nowMs) : null;

  const dailyLimit = st?.globalDailyLimitMinutes ?? 0;
  const dailyEffective = st?.globalDailyEffectiveMinutes ?? dailyLimit;
  const usedMin = Math.floor((st?.totalScreenTimeSec ?? 0) / 60);
  const dailyPct = dailyEffective > 0 ? Math.min(100, Math.round((usedMin / dailyEffective) * 100)) : 0;
  const restrictedApps = (st?.apps ?? []).filter(
    (a) => a.blockedUntilMs > nowMs || a.quotaExceeded || (a.dailyLimitMinutes ?? 0) > 0
  );

  const sendAdminTimeRequest = async (pkg: string, appName: string) => {
    try {
      const next = await SentinelNative.submitChildChangeRequest({
        targetKey: pkg,
        label: appName,
        requestedMinutes: 15,
      });
      setPortal(next);
      setFeedback({ ok: true, text: `Demande envoyée à l’administrateur pour ${appName}.` });
      void refreshLocalDashboard(true);
    } catch {
      setFeedback({ ok: false, text: 'Impossible d’envoyer la demande à l’administrateur.' });
    }
  };

  return (
    <div className="mx-auto max-w-md space-y-4 px-4 pb-12 pt-4">
      {/* Transparent Administrator Management Hero Card (7-tap emblem -> offline PIN exit) */}
      <div className="sc-card overflow-hidden">
        <div className="flex items-center justify-between gap-3 p-4">
          <div className="flex min-w-0 items-center gap-3">
            <button
              type="button"
              onClick={handleSecretIconTap}
              className="flex h-11 w-11 shrink-0 items-center justify-center rounded-2xl bg-slate-900 text-white sc-solid-white shadow-sm active:scale-95 dark:bg-slate-800"
            >
              <AdminHubLogoMark className="h-6 w-6" />
            </button>
            <div className="min-w-0">
              <div className="flex flex-wrap items-center gap-1.5">
                <h1 className="truncate text-sm font-bold text-gray-900 dark:text-white">
                  {portal.deviceName}
                </h1>
                <span
                  className={`rounded-md px-1.5 py-0.5 text-[10px] font-semibold ${
                    isLocked
                      ? 'bg-rose-50 text-rose-700 dark:bg-rose-500/15 dark:text-rose-300'
                      : isFree
                        ? 'bg-blue-50 text-blue-700 dark:bg-blue-500/15 dark:text-blue-300'
                        : 'bg-emerald-50 text-emerald-700 dark:bg-emerald-500/15 dark:text-emerald-300'
                  }`}
                >
                  {isLocked ? 'Verrouillé' : isFree ? `Accès libre${freeRem ? ` · ${freeRem}` : ''}` : 'Géré'}
                </span>
              </div>
              <p className="mt-0.5 truncate text-[11px] font-medium text-gray-500 dark:text-gray-400">
                Appareil géré par l’administrateur
              </p>
            </div>
          </div>

          <span
            className={`inline-flex shrink-0 items-center gap-1 rounded-full px-2.5 py-1 font-mono text-[10px] font-semibold ${
              portal.mqttConnected
                ? 'bg-emerald-50 text-emerald-700 dark:bg-emerald-500/15 dark:text-emerald-300'
                : 'bg-amber-50 text-amber-700 dark:bg-amber-500/15 dark:text-amber-300'
            }`}
          >
            <Wifi className="h-3 w-3" />
            {portal.mqttConnected ? 'En ligne' : 'Hors ligne'}
          </span>
        </div>

        {/* Live Timed Free Mode Banner */}
        {isFree && freeRem && (
          <div className="flex items-center justify-between gap-2 border-t border-blue-200/80 bg-blue-50/85 px-4 py-2.5 text-xs dark:border-blue-500/25 dark:bg-blue-500/10">
            <span className="inline-flex items-center gap-1.5 text-[11px] font-medium text-blue-900 dark:text-blue-200">
              <Unlock className="h-3.5 w-3.5 shrink-0 text-blue-600 dark:text-blue-400" />
              Accès libre temporaire · reprise automatique dans {freeRem}
            </span>
          </div>
        )}

        {/* Clear Transparent Management Notice (Strictly Administrator-Only Wording) */}
        <div className="border-t border-gray-100 bg-slate-50/80 px-4 py-3 text-[11px] leading-relaxed text-gray-600 dark:border-white/[0.06] dark:bg-white/[0.02] dark:text-gray-300">
          Cet appareil est administré à distance par <strong>l’administrateur</strong>. Les règles
          système, les restrictions d’applications, le filtrage réseau et les accès sont gérés depuis
          la console administrateur.
        </div>

        {!p.batteryOptimizationIgnored && (
          <div className="flex items-center justify-between gap-2 border-t border-amber-200/80 bg-amber-50/80 px-4 py-2.5 text-xs dark:border-amber-500/25 dark:bg-amber-500/10">
            <span className="text-[11px] font-medium text-amber-900 dark:text-amber-200">
              Batterie en arrière-plan ({portal.deviceManufacturer || 'Android'}) à autoriser
            </span>
            <button
              type="button"
              disabled={busy}
              onClick={() =>
                void runAction(async () => {
                  await SentinelNative.requestBatteryExemption();
                })
              }
              className="shrink-0 rounded-lg bg-amber-500 px-2.5 py-1 text-[11px] font-semibold text-white sc-solid-white"
            >
              Autoriser
            </button>
          </div>
        )}
      </div>

      {feedback && (
        <div
          className={`rounded-xl border px-3.5 py-2.5 text-xs ${
            feedback.ok
              ? 'border-emerald-200 bg-emerald-50 text-emerald-800 dark:border-emerald-500/30 dark:bg-emerald-500/10 dark:text-emerald-200'
              : 'border-rose-200 bg-rose-50 text-rose-800 dark:border-rose-500/30 dark:bg-rose-500/10 dark:text-rose-200'
          }`}
        >
          {feedback.text}
        </div>
      )}

      {/* Clean 4-Tab Navigation: Statut | IA Locale | Messages & SOS | Appareil */}
      <div className="sc-segment grid-cols-4">
        <button
          type="button"
          onClick={() => setActiveTab('status')}
          className={`flex items-center justify-center gap-1 rounded-lg py-2.5 text-[11px] font-semibold transition ${
            activeTab === 'status'
              ? 'bg-white text-gray-900 shadow-sm dark:bg-[#232a38] dark:text-white'
              : 'text-gray-600 dark:text-gray-300'
          }`}
        >
          <LayoutDashboard className="h-3.5 w-3.5 shrink-0" />
          <span className="truncate">Statut</span>
        </button>
        <button
          type="button"
          onClick={() => setActiveTab('ai')}
          className={`flex items-center justify-center gap-1 rounded-lg py-2.5 text-[11px] font-semibold transition ${
            activeTab === 'ai'
              ? 'bg-white text-indigo-700 shadow-sm dark:bg-[#232a38] dark:text-indigo-300'
              : 'text-gray-600 dark:text-gray-300'
          }`}
        >
          <Brain className="h-3.5 w-3.5 shrink-0 text-indigo-500" />
          <span className="truncate">IA Locale</span>
        </button>
        <button
          type="button"
          onClick={() => setActiveTab('chat')}
          className={`flex items-center justify-center gap-1 rounded-lg py-2.5 text-[11px] font-semibold transition ${
            activeTab === 'chat'
              ? 'bg-white text-gray-900 shadow-sm dark:bg-[#232a38] dark:text-white'
              : 'text-gray-600 dark:text-gray-300'
          }`}
        >
          <MessageCircleHeart className="h-3.5 w-3.5 shrink-0 text-rose-500" />
          <span className="truncate">SOS</span>
        </button>
        <button
          type="button"
          onClick={() => setActiveTab('device')}
          className={`flex items-center justify-center gap-1 rounded-lg py-2.5 text-[11px] font-semibold transition ${
            activeTab === 'device'
              ? 'bg-white text-gray-900 shadow-sm dark:bg-[#232a38] dark:text-white'
              : 'text-gray-600 dark:text-gray-300'
          }`}
        >
          <Smartphone className="h-3.5 w-3.5 shrink-0" />
          <span className="truncate">Appareil</span>
          {(missingOsSteps.length > 0 || needsDeviceAdmin) && (
            <span className="sc-tabular rounded-full bg-amber-500 px-1 text-[9px] font-bold text-white sc-solid-white">
              {missingOsSteps.length + (needsDeviceAdmin ? 1 : 0)}
            </span>
          )}
        </button>
      </div>

      {/* TAB IA LOCALE AUTONOME */}
      {activeTab === 'ai' && (
        <LocalAiTab
          status={localAiStatus}
          loading={localAiLoading}
          onAction={handleLocalAiNativeAction}
        />
      )}

      {/* TAB 1: STATUT (SCREEN TIME, POLICIES & RESTRICTED APPS) */}
      {activeTab === 'status' && (
        <div className="space-y-4">
          {/* Screen Time Card */}
          <div className="sc-card space-y-3.5 p-4">
            <div className="flex items-start justify-between gap-2">
              <div>
                <div className="text-xs font-medium text-gray-500 dark:text-gray-400">
                  Temps d’utilisation aujourd’hui
                </div>
                <div className="sc-tabular mt-1 text-3xl font-bold tracking-tight text-gray-900 dark:text-white">
                  {formatDuration(st?.totalScreenTimeSec ?? 0)}
                </div>
              </div>
              <button
                type="button"
                disabled={localLoading}
                onClick={() => void refreshLocalDashboard(true)}
                className="inline-flex h-8 w-8 items-center justify-center rounded-lg border border-gray-200 bg-white text-gray-500 dark:border-white/10 dark:bg-white/[0.04]"
                aria-label="Actualiser"
              >
                <RefreshCw className={`h-3.5 w-3.5 ${localLoading ? 'animate-spin' : ''}`} />
              </button>
            </div>

            {dailyLimit > 0 && (
              <div className="space-y-1">
                <div className="sc-tabular flex justify-between text-[11px] text-gray-500 dark:text-gray-400">
                  <span>
                    Limite administrateur : {usedMin} / {dailyEffective} min
                  </span>
                  <span>{dailyPct}%</span>
                </div>
                <div className="h-1.5 w-full overflow-hidden rounded-full bg-gray-100 dark:bg-white/10">
                  <div
                    className={`h-full rounded-full ${
                      dailyPct >= 100 ? 'bg-rose-600' : dailyPct >= 80 ? 'bg-amber-500' : 'bg-blue-600'
                    }`}
                    style={{ width: `${Math.max(4, dailyPct)}%` }}
                  />
                </div>
              </div>
            )}

            {st?.weeklyHistory && st.weeklyHistory.length > 0 && (
              <div className="grid grid-cols-7 items-end gap-1.5 border-t border-gray-100 pt-3 dark:border-white/[0.06]">
                {(() => {
                  const maxSec = Math.max(1800, ...st.weeklyHistory.map((d) => d.totalSeconds));
                  return st.weeklyHistory.map((day) => {
                    const pct = Math.max(8, Math.round((day.totalSeconds / maxSec) * 100));
                    return (
                      <div key={day.dateKey} className="flex flex-col items-center gap-1">
                        <span className="sc-tabular text-[10px] text-gray-500">
                          {day.totalSeconds >= 3600
                            ? `${(day.totalSeconds / 3600).toFixed(1)}h`
                            : `${Math.round(day.totalSeconds / 60)}m`}
                        </span>
                        <div className="flex h-12 w-full items-end rounded-md bg-gray-100 p-0.5 dark:bg-white/[0.05]">
                          <div
                            className={`w-full rounded ${
                              day.isToday ? 'bg-blue-600' : 'bg-gray-300 dark:bg-gray-600'
                            }`}
                            style={{ height: `${pct}%` }}
                          />
                        </div>
                        <span
                          className={`text-[10px] ${
                            day.isToday ? 'font-semibold text-gray-900 dark:text-white' : 'text-gray-500'
                          }`}
                        >
                          {day.dayLabel}
                        </span>
                      </div>
                    );
                  });
                })()}
              </div>
            )}
          </div>

          {/* Active Policies Summary */}
          <div className="sc-card p-4">
            <div className="mb-2.5 text-xs font-semibold text-gray-900 dark:text-white">
              Règles actives de l’administrateur
            </div>
            <div className="flex flex-wrap gap-1.5 text-[11px]">
              <span className="inline-flex items-center gap-1 rounded-lg bg-emerald-50 px-2.5 py-1 font-medium text-emerald-700 dark:bg-emerald-500/15 dark:text-emerald-300">
                <ShieldCheck className="h-3.5 w-3.5" />
                Administration active
              </span>
              {st?.dnsVpnEnabled && (
                <span className="inline-flex items-center gap-1 rounded-lg bg-slate-100 px-2.5 py-1 font-medium text-slate-700 dark:bg-white/[0.07] dark:text-slate-200">
                  <Globe className="h-3.5 w-3.5" />
                  Filtre DNS actif
                </span>
              )}
              {st?.activeScheduleName && (
                <span className="inline-flex items-center gap-1 rounded-lg bg-rose-50 px-2.5 py-1 font-medium text-rose-700 dark:bg-rose-500/15 dark:text-rose-300">
                  <Clock className="h-3.5 w-3.5" />
                  Planning : {st.activeScheduleName}
                </span>
              )}
              {(st?.schedules ?? []).filter((s) => s.enabled).length > 0 && !st?.activeScheduleName && (
                <span className="inline-flex items-center gap-1 rounded-lg bg-indigo-50 px-2.5 py-1 font-medium text-indigo-700 dark:bg-indigo-500/15 dark:text-indigo-300">
                  <Clock className="h-3.5 w-3.5" />
                  {(st?.schedules ?? []).filter((s) => s.enabled).length} planning(s) actif(s)
                </span>
              )}
            </div>
          </div>

          {/* Restricted Apps List */}
          {restrictedApps.length > 0 && (
            <div className="sc-card overflow-hidden">
              <div className="border-b border-gray-100 px-4 py-3 text-xs font-semibold text-gray-900 dark:border-white/[0.06] dark:text-white">
                Applications restreintes ({restrictedApps.length})
              </div>
              <div className="divide-y divide-gray-100 dark:divide-white/[0.06]">
                {restrictedApps.map((app) => {
                  const isBlocked = app.blockedUntilMs > nowMs || Boolean(app.quotaExceeded);
                  return (
                    <div
                      key={app.packageName}
                      className="flex items-center justify-between gap-2 px-4 py-3 text-xs"
                    >
                      <div className="min-w-0">
                        <div className="truncate font-semibold text-gray-900 dark:text-white">
                          {app.appName}
                        </div>
                        <div className="sc-tabular text-[11px] text-gray-500 dark:text-gray-400">
                          {app.blockedUntilMs > nowMs
                            ? `Verrouillée (${formatRemaining(app.blockedUntilMs, nowMs) || 'actif'})`
                            : app.quotaExceeded
                              ? 'Quota quotidien atteint'
                              : `Limite ${app.dailyLimitMinutes} min/j`}
                        </div>
                      </div>
                      {isBlocked && (
                        <button
                          type="button"
                          onClick={() => void sendAdminTimeRequest(app.packageName, app.appName)}
                          className="shrink-0 rounded-lg border border-gray-200 bg-gray-50 px-2.5 py-1.5 text-[11px] font-semibold text-gray-800 hover:bg-gray-100 dark:border-white/10 dark:bg-white/[0.05] dark:text-gray-200"
                        >
                          Demander +15m
                        </button>
                      )}
                    </div>
                  );
                })}
              </div>
            </div>
          )}
        </div>
      )}

      {/* TAB 2: MESSAGES CHIFFRÉS & BOUTON SOS URGENCE (#28) */}
      {activeTab === 'chat' && (
        <div className="space-y-3.5">
          {/* SOS Urgence Card */}
          <div className="sc-card space-y-3 border-rose-200/80 p-4 dark:border-rose-500/25">
            <div className="flex items-center justify-between gap-2">
              <div className="flex items-center gap-2.5">
                <div className="flex h-9 w-9 shrink-0 items-center justify-center rounded-xl bg-rose-50 text-rose-600 dark:bg-rose-500/15 dark:text-rose-400">
                  <AlertTriangle className="h-4.5 w-4.5" />
                </div>
                <div>
                  <h2 className="text-sm font-semibold text-gray-900 dark:text-white">
                    Bouton SOS Urgence
                  </h2>
                  <p className="text-[11px] text-gray-500 dark:text-gray-400">
                    Envoie une alerte prioritaire + position GPS + batterie à l’administrateur
                  </p>
                </div>
              </div>
            </div>

            {!sosConfirming ? (
              <button
                type="button"
                disabled={chatSending}
                onClick={() => setSosConfirming(true)}
                className="flex w-full items-center justify-center gap-2 rounded-xl bg-rose-600 py-3 text-xs font-bold uppercase tracking-wider text-white sc-solid-white shadow-sm transition hover:bg-rose-700 active:scale-[0.99] disabled:opacity-40"
              >
                <AlertTriangle className="h-4 w-4" />
                <span>Envoyer un SOS d’urgence</span>
              </button>
            ) : (
              <div className="space-y-2 rounded-xl border border-rose-200 bg-rose-50/80 p-3 dark:border-rose-500/30 dark:bg-rose-500/10">
                <p className="text-xs font-medium text-rose-900 dark:text-rose-200">
                  Confirmer l’envoi immédiat de l’alerte SOS avec votre position GPS ?
                </p>
                <div className="grid grid-cols-2 gap-2">
                  <button
                    type="button"
                    disabled={chatSending}
                    onClick={() => void handleTriggerSosUrgence()}
                    className="rounded-xl bg-rose-600 py-2 text-xs font-bold text-white sc-solid-white"
                  >
                    Confirmer SOS
                  </button>
                  <button
                    type="button"
                    onClick={() => setSosConfirming(false)}
                    className="rounded-xl border border-gray-200 bg-white py-2 text-xs font-medium text-gray-700 dark:border-white/10 dark:bg-slate-800 dark:text-gray-200"
                  >
                    Annuler
                  </button>
                </div>
              </div>
            )}
          </div>

          {/* Direct Encrypted Chat with Administrator (Works without SIM) */}
          <div className="sc-card overflow-hidden">
            <div className="flex items-center justify-between border-b border-gray-100 px-4 py-3 dark:border-white/[0.06]">
              <span className="text-xs font-semibold text-gray-900 dark:text-white">
                Canal chiffré avec l’administrateur
              </span>
              <button
                type="button"
                disabled={localLoading}
                onClick={() => void refreshLocalDashboard(true)}
                className="inline-flex h-7 w-7 items-center justify-center rounded-lg border border-gray-200 bg-white text-gray-500 dark:border-white/10 dark:bg-white/[0.04]"
                aria-label="Actualiser"
              >
                <RefreshCw className={`h-3.5 w-3.5 ${localLoading ? 'animate-spin' : ''}`} />
              </button>
            </div>

            <div className="max-h-72 space-y-2.5 overflow-y-auto p-3.5">
              {chatMessages.length === 0 ? (
                <p className="py-8 text-center text-xs text-gray-400">
                  Aucun message échangé pour le moment. Fonctionne en Wi-Fi ou données sans carte SIM.
                </p>
              ) : (
                chatMessages.map((m) => {
                  const isChild = m.sender === 'child';
                  return (
                    <div
                      key={m.id}
                      className={`flex flex-col ${isChild ? 'items-end' : 'items-start'}`}
                    >
                      <div
                        className={`max-w-[84%] rounded-2xl px-3.5 py-2 text-xs ${
                          m.isSos
                            ? 'border border-rose-300 bg-rose-600 font-semibold text-white sc-solid-white'
                            : isChild
                              ? 'bg-blue-600 text-white sc-solid-white'
                              : 'border border-gray-200 bg-gray-50 text-gray-900 dark:border-white/10 dark:bg-white/[0.05] dark:text-white'
                        }`}
                      >
                        <div>{m.text}</div>
                        <div
                          className={`sc-tabular mt-1 text-[10px] ${
                            isChild || m.isSos ? 'text-white/75' : 'text-gray-400'
                          }`}
                        >
                          {isChild ? 'Appareil' : 'Administrateur'} ·{' '}
                          {new Date(m.timestamp).toLocaleTimeString('fr-FR', {
                            hour: '2-digit',
                            minute: '2-digit',
                          })}
                        </div>
                      </div>
                    </div>
                  );
                })
              )}
            </div>

            <form
              onSubmit={(e) => void handleSendChildChat(e)}
              className="flex items-center gap-2 border-t border-gray-100 p-3 dark:border-white/[0.06]"
            >
              <input
                type="text"
                maxLength={400}
                value={chatInput}
                onChange={(e) => setChatInput(e.target.value)}
                placeholder="Écrire à l’administrateur…"
                className="sc-input min-w-0 flex-1"
              />
              <button
                type="submit"
                disabled={chatSending || !chatInput.trim()}
                className="inline-flex shrink-0 items-center justify-center rounded-xl bg-blue-600 px-3.5 py-2.5 text-xs font-semibold text-white sc-solid-white transition hover:bg-blue-700 disabled:opacity-40"
              >
                <Send className="h-3.5 w-3.5" />
              </button>
            </form>
          </div>
        </div>
      )}

      {/* TAB 3: APPAREIL (PERMISSIONS, BATTERY & ADMIN UNPAIR REQUEST) */}
      {activeTab === 'device' && (
        <div className="space-y-4">
          {missingOsSteps.length > 0 || needsDeviceAdmin ? (
            <div className="sc-card overflow-hidden">
              <div className="flex items-center gap-2 border-b border-gray-100 px-4 py-3 text-xs font-semibold text-gray-900 dark:border-white/[0.06] dark:text-white">
                <ShieldAlert className="h-4 w-4 text-amber-500" />
                <span>Autorisations à finaliser</span>
              </div>
              <div className="divide-y divide-gray-100 dark:divide-white/[0.06]">
                {needsDeviceAdmin && (
                  <button
                    type="button"
                    disabled={busy}
                    onClick={() => void handleRequestDeviceAdmin()}
                    className="flex w-full items-center justify-between gap-2 px-4 py-3 text-left text-xs text-gray-800 dark:text-gray-200"
                  >
                    <span className="inline-flex items-center gap-2">
                      <Lock className="h-3.5 w-3.5 text-amber-500" />
                      <span className="font-medium">Activer les droits administrateur</span>
                    </span>
                    <span className="shrink-0 font-semibold text-blue-600 dark:text-blue-400">
                      Activer
                    </span>
                  </button>
                )}
                {missingOsSteps.map((step) => {
                  const Icon = step.icon;
                  return (
                    <button
                      key={step.key}
                      type="button"
                      disabled={busy}
                      onClick={() => void step.action()}
                      className="flex w-full items-center justify-between gap-2 px-4 py-3 text-left text-xs text-gray-800 transition hover:bg-gray-50 dark:text-gray-200 dark:hover:bg-white/[0.03]"
                    >
                      <span className="inline-flex items-center gap-2">
                        <Icon className="h-3.5 w-3.5 text-gray-400" />
                        <span>{step.label}</span>
                      </span>
                      <span className="shrink-0 font-semibold text-blue-600 dark:text-blue-400">
                        Autoriser
                      </span>
                    </button>
                  );
                })}
              </div>
            </div>
          ) : (
            <div className="flex items-center gap-2 rounded-2xl border border-emerald-200 bg-emerald-50 px-4 py-3 text-xs font-medium text-emerald-800 dark:border-emerald-500/25 dark:bg-emerald-500/10 dark:text-emerald-300">
              <CheckCircle2 className="h-4 w-4 shrink-0" />
              <span>Toutes les autorisations système sont actives.</span>
            </div>
          )}

          {/* Battery Assistant (hidden automatically once background battery is exempted or configured) */}
          {!p.batteryOptimizationIgnored && !portal.oemBatterySetupDone && (
            <div className="sc-card p-4">
              <div className="flex items-start justify-between gap-3">
                <div className="min-w-0">
                  <div className="flex items-center gap-1.5 text-xs font-semibold text-gray-900 dark:text-white">
                    <BatteryCharging className="h-3.5 w-3.5 text-emerald-600 dark:text-emerald-400" />
                    <span>Optimisation batterie ({portal.deviceManufacturer || 'Android'})</span>
                  </div>
                  <p className="mt-1 text-[11px] leading-relaxed text-gray-500 dark:text-gray-400">
                    {portal.manufacturerTip ||
                      'Réglez la batterie sur « Non restreinte » pour empêcher la coupure en arrière-plan.'}
                  </p>
                </div>
                <button
                  type="button"
                  disabled={busy}
                  onClick={() => void runAction(() => SentinelNative.openManufacturerBatterySettings())}
                  className="shrink-0 rounded-lg border border-gray-200 bg-white px-3 py-1.5 text-[11px] font-semibold text-gray-800 hover:bg-gray-50 dark:border-white/10 dark:bg-white/[0.04] dark:text-white"
                >
                  Régler
                </button>
              </div>
            </div>
          )}

          {/* Administrator-Authorized Unpair Request */}
          <div className="sc-card p-4">
            {portal.unpairRequestPending ? (
              <div className="flex items-start gap-2.5 text-xs text-amber-800 dark:text-amber-200">
                <Clock className="mt-0.5 h-4 w-4 shrink-0 text-amber-500" />
                <div>
                  <div className="font-semibold">Demande en attente de validation</div>
                  <p className="mt-0.5 text-[11px] opacity-85">
                    L’administrateur doit approuver le retrait de la gestion depuis sa console.
                  </p>
                </div>
              </div>
            ) : confirmUnpairAsk ? (
              <div className="space-y-2.5">
                <p className="text-xs text-gray-700 dark:text-gray-300">
                  Envoyer une demande à l’administrateur pour retirer la gestion de cet appareil ?
                </p>
                <div className="grid grid-cols-2 gap-2">
                  <button
                    type="button"
                    disabled={busy}
                    onClick={() => void handleRequestAdminUnpair()}
                    className="rounded-xl bg-rose-600 py-2 text-xs font-semibold text-white sc-solid-white"
                  >
                    Envoyer
                  </button>
                  <button
                    type="button"
                    onClick={() => setConfirmUnpairAsk(false)}
                    className="rounded-xl border border-gray-200 bg-white py-2 text-xs font-medium text-gray-700 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200"
                  >
                    Annuler
                  </button>
                </div>
              </div>
            ) : (
              <div className="space-y-2">
                <button
                  type="button"
                  disabled={busy}
                  onClick={async () => {
                    setBusy(true);
                    try {
                      const res = await SentinelNative.checkAppUpdate();
                      setFeedback({ ok: res.ok, text: res.message });
                    } catch (err) {
                      setFeedback({
                        ok: false,
                        text: err instanceof Error ? err.message : 'Vérification impossible.',
                      });
                    } finally {
                      setBusy(false);
                    }
                  }}
                  className="inline-flex w-full items-center justify-center gap-1.5 rounded-xl border border-blue-200 bg-blue-50 py-2.5 text-xs font-semibold text-blue-700 transition hover:bg-blue-100 disabled:opacity-50 dark:border-blue-500/30 dark:bg-blue-500/10 dark:text-blue-300"
                >
                  <RefreshCw className={`h-3.5 w-3.5 ${busy ? 'animate-spin' : ''}`} />
                  <span>
                    Vérifier / Mettre à jour AdminHub
                    {portal.appVersionName ? ` (v${portal.appVersionName})` : ''}
                  </span>
                </button>
                <button
                  type="button"
                  onClick={() => setConfirmUnpairAsk(true)}
                  className="w-full rounded-xl border border-gray-200 bg-gray-50 py-2.5 text-xs font-medium text-gray-700 transition hover:bg-gray-100 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-300"
                >
                  Demander le retrait de la gestion à l’administrateur
                </button>
              </div>
            )}
          </div>
        </div>
      )}

      {renderEmergencyModal()}
    </div>
  );
};
