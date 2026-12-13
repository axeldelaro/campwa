import React, { useRef, useState } from 'react';
import {
  Activity,
  BatteryCharging,
  Bell,
  BellOff,
  Brain,
  Camera,
  CheckCircle2,
  Cpu,
  Eye,
  Film,
  FolderLock,
  Footprints,
  Globe,
  Image as ImageIcon,
  KeyRound,
  Layers,
  Lock,
  LogOut,
  MonitorPlay,
  PhoneCall,
  ShieldAlert,
  ShieldCheck,
  Snowflake,
  Sun,
  Unlock,
  Users,
} from 'lucide-react';
import { SentinelNative } from '../../native/sentinelPlugin';
import type { CoachState } from '../../types/coach';
import type { NativePortalState } from '../../types/sentinel';
import { CoachAvatar, compressAvatarFile, getMoodAccent } from './CoachAvatar';
import { PhotoBankPickerCard } from './PhotoBankPickerCard';

interface CoachSettingsTabProps {
  state: CoachState;
  portal: NativePortalState | null;
  onStateUpdated: (next: CoachState) => void;
  onRefreshPortal: () => void;
  onDeactivated: (next: CoachState) => void;
}

export const CoachSettingsTab: React.FC<CoachSettingsTabProps> = ({
  state,
  portal,
  onStateUpdated,
  onRefreshPortal,
  onDeactivated,
}) => {
  const [feedback, setFeedback] = useState<{ ok: boolean; text: string } | null>(null);
  const [diagBusy, setDiagBusy] = useState<string | null>(null);

  // Emergency PIN pause / reset state
  const [exitPin, setExitPin] = useState('');
  const [exitBusy, setExitBusy] = useState(false);
  const [showFactoryReset, setShowFactoryReset] = useState(false);
  const [resetPin, setResetPin] = useState('');

  // PIN-gated technical drawer (API keys, Media Folder, Portraits ONLY after valid Emergency PIN!)
  const [techPinInput, setTechPinInput] = useState('');
  const [verifiedTechPin, setVerifiedTechPin] = useState<string | null>(null);
  const [verifyingTechPin, setVerifyingTechPin] = useState(false);
  const [geminiInput, setGeminiInput] = useState('');
  const [groqInput, setGroqInput] = useState('');
  const [savingKeys, setSavingKeys] = useState(false);
  const [testingKey, setTestingKey] = useState<'gemini' | 'groq' | null>(null);
  const memberFileRef = useRef<HTMLInputElement | null>(null);
  const [avatarTargetMemberId, setAvatarTargetMemberId] = useState<string | null>(null);

  const now = Date.now();
  const periodExpired = state.commitmentEndMs > 0 && now >= state.commitmentEndMs;
  const daysLeft = Math.max(0, Math.ceil((state.commitmentEndMs - now) / (24 * 3600_000)));
  const moodAccent = getMoodAccent(state.moodState);

  const handleDeactivate = async (e: React.FormEvent) => {
    e.preventDefault();
    setExitBusy(true);
    setFeedback(null);
    try {
      const next = await SentinelNative.deactivateCoachWithPin({ pin: exitPin.trim() });
      onDeactivated(next);
    } catch (err) {
      setFeedback({ ok: false, text: err instanceof Error ? err.message : 'Code PIN incorrect.' });
    } finally {
      setExitBusy(false);
    }
  };

  const handleUnlockTechDrawer = async (e: React.FormEvent) => {
    e.preventDefault();
    const clean = techPinInput.trim();
    if (clean.length < 4) return;
    setVerifyingTechPin(true);
    setFeedback(null);
    try {
      const res = await SentinelNative.verifyAdminPin({ pin: clean });
      if (res.valid) {
        setVerifiedTechPin(clean);
        setTechPinInput('');
        setFeedback({ ok: true, text: 'Accès technique déverrouillé par code PIN ✓' });
      } else {
        setFeedback({ ok: false, text: 'Code PIN d’urgence incorrect.' });
      }
    } catch (err) {
      setFeedback({ ok: false, text: err instanceof Error ? err.message : 'Vérification PIN impossible.' });
    } finally {
      setVerifyingTechPin(false);
    }
  };

  const handleSaveApiConfig = async () => {
    if (!verifiedTechPin) return;
    setSavingKeys(true);
    setFeedback(null);
    try {
      const next = await SentinelNative.updateCoachApiKeys({
        geminiApiKey: geminiInput.trim() ? geminiInput.trim() : '__KEEP__',
        groqApiKey: groqInput.trim() ? groqInput.trim() : '__KEEP__',
        preferredProvider: 'auto',
        pin: verifiedTechPin,
      });
      setGeminiInput('');
      setGroqInput('');
      onStateUpdated(next);
      setFeedback({ ok: true, text: 'Clés API enregistrées (chiffrées localement) ✓' });
    } catch (err) {
      setFeedback({ ok: false, text: err instanceof Error ? err.message : 'Erreur sauvegarde.' });
    } finally {
      setSavingKeys(false);
    }
  };

  const handleTestKey = async (prov: 'gemini' | 'groq') => {
    const k = prov === 'gemini' ? geminiInput.trim() : groqInput.trim();
    if (!k) {
      setFeedback({ ok: false, text: 'Saisis une clé dans le champ pour la tester.' });
      return;
    }
    setTestingKey(prov);
    setFeedback(null);
    try {
      const res = await SentinelNative.testCoachApiKey({ provider: prov, apiKey: k });
      setFeedback({ ok: res.ok, text: res.message });
    } catch (err) {
      setFeedback({ ok: false, text: err instanceof Error ? err.message : 'Test impossible.' });
    } finally {
      setTestingKey(null);
    }
  };

  const perms = portal?.permissions;
  const isXiaomi = (portal?.deviceManufacturer || '').toLowerCase().match(/xiaomi|redmi|poco/) != null;
  const missingPerms = [
    !perms?.overlay && {
      title: 'Superposition écran',
      icon: Layers,
      onClick: () => SentinelNative.requestOverlayPermission().finally(onRefreshPortal),
    },
    !perms?.storageManage && {
      title: 'Accès fichiers (Dossier)',
      icon: FolderLock,
      onClick: () => SentinelNative.requestStorageManagePermission().finally(onRefreshPortal),
    },
    !perms?.accessibilityService && {
      title: 'Accessibilité',
      icon: ShieldCheck,
      onClick: () => SentinelNative.requestAccessibilityPermission().finally(onRefreshPortal),
    },
    !perms?.usageAccess && {
      title: 'Temps d’écran',
      icon: ShieldCheck,
      onClick: () => SentinelNative.requestUsageAccessPermission().finally(onRefreshPortal),
    },
    !perms?.notifications && {
      title: 'Notifications',
      icon: Bell,
      onClick: () => SentinelNative.requestAllPermissions().finally(onRefreshPortal),
    },
    !(perms?.batteryOptimizationIgnored && (!isXiaomi || portal?.oemBatterySetupDone)) && {
      title: isXiaomi ? 'Batterie Xiaomi' : 'Batterie',
      icon: BatteryCharging,
      onClick: () => SentinelNative.openManufacturerBatterySettings().finally(onRefreshPortal),
    },
    !perms?.vpnConsent && {
      title: 'Pare-feu Web DNS',
      icon: Globe,
      onClick: () => SentinelNative.requestVpnPermission().finally(onRefreshPortal),
    },
    !perms?.writeSettings && {
      title: 'Luminosité système',
      icon: Sun,
      onClick: () => SentinelNative.requestWriteSettingsPermission().finally(onRefreshPortal),
    },
    !perms?.notificationListener && {
      title: 'Bouclier Notifications',
      icon: BellOff,
      onClick: () => SentinelNative.requestNotificationShieldPermission().finally(onRefreshPortal),
    },
    !perms?.activityRecognition && {
      title: 'Podomètre pas',
      icon: Footprints,
      onClick: () => SentinelNative.requestActivityRecognitionPermission().finally(onRefreshPortal),
    },
  ].filter(Boolean) as Array<{ title: string; icon: React.ComponentType<{ className?: string }>; onClick: () => void }>;

  const shortFolder = state.photoBankFolderPath
    ? state.photoBankFolderPath.replace(/^\/storage\/emulated\/0\/?/, 'Stockage / ')
    : 'Portrait du Conseil (aucun dossier choisi)';

  return (
    <div className="mx-auto max-w-md space-y-4 px-4 pb-24 pt-[max(1rem,env(safe-area-inset-top))]">
      {/* Header — Zero User Settings Outside PIN */}
      <div className="flex items-center justify-between gap-2">
        <div>
          <p className="text-[11px] font-semibold uppercase tracking-wider text-rose-600 dark:text-rose-400">
            Mode Extrême · 100 % IA
          </p>
          <h1 className="text-lg font-bold text-slate-900 dark:text-white">
            {state.coachName} & le Conseil
          </h1>
        </div>
        <span className="inline-flex items-center gap-1 rounded-full bg-rose-50 px-2.5 py-1 text-[10.5px] font-bold text-rose-700 dark:bg-rose-500/15 dark:text-rose-300">
          <Lock className="h-3 w-3" />
          Zéro réglage
        </span>
      </div>

      {feedback && (
        <div
          className={`rounded-xl border px-3.5 py-2.5 text-xs font-medium ${
            feedback.ok
              ? 'border-emerald-200 bg-emerald-50 text-emerald-700 dark:border-emerald-500/30 dark:bg-emerald-500/15 dark:text-emerald-300'
              : 'border-rose-200 bg-rose-50 text-rose-700 dark:border-rose-500/30 dark:bg-rose-500/15 dark:text-rose-200'
          }`}
        >
          {feedback.text}
        </div>
      )}

      {/* Read-Only Portrait & Live Mood / Trust Card */}
      <div className="sc-card p-4">
        <div className="flex items-center gap-4">
          <div className="shrink-0">
            <CoachAvatar
              name={state.coachName}
              avatarDataUrl={state.avatarDataUrl}
              moodState={state.moodState}
              size="lg"
            />
          </div>
          <div className="min-w-0 flex-1">
            <div className="flex items-center gap-2">
              <p className="truncate text-sm font-bold text-slate-900 dark:text-white">{state.coachName}</p>
              <span className={`rounded-full border px-2 py-0.5 text-[10px] font-bold ${moodAccent.badge}`}>
                {moodAccent.short} ({state.moodScore}/100)
              </span>
            </div>
            <p className="mt-1 text-xs text-slate-500 dark:text-slate-400">
              {state.moodReason}
            </p>
            <p className="mt-1 text-[11px] font-medium text-slate-400">
              {periodExpired
                ? 'Période d’engagement terminée'
                : `Engagement actif · ${daysLeft} j restant(s) · Rang ${state.rankName || 'Recrue'}`}
            </p>
          </div>
        </div>

        {/* Dual Adaptive Trust & Strictness Gauges */}
        <div className="mt-4 grid grid-cols-2 gap-3 border-t border-slate-100 pt-3.5 dark:border-white/[0.06]">
          <div>
            <div className="flex items-center justify-between text-[11px]">
              <span className="font-semibold text-slate-600 dark:text-slate-300">Confiance</span>
              <span className="font-bold sc-tabular text-emerald-600 dark:text-emerald-400">
                {state.trustScore}/100
              </span>
            </div>
            <div className="mt-1.5 h-1.5 w-full overflow-hidden rounded-full bg-slate-100 dark:bg-white/[0.08]">
              <div
                className="h-full rounded-full bg-emerald-500 transition-all"
                style={{ width: `${state.trustScore}%` }}
              />
            </div>
            <p className="mt-1 truncate text-[10px] text-slate-400">{state.trustLabel}</p>
          </div>

          <div>
            <div className="flex items-center justify-between text-[11px]">
              <span className="font-semibold text-slate-600 dark:text-slate-300">Intensité IA</span>
              <span className="font-bold sc-tabular text-rose-600 dark:text-rose-400">
                EXTRÊME
              </span>
            </div>
            <div className="mt-1.5 h-1.5 w-full overflow-hidden rounded-full bg-slate-100 dark:bg-white/[0.08]">
              <div
                className="h-full rounded-full bg-rose-500 transition-all"
                style={{ width: `${Math.max(85, state.moodScore)}%` }}
              />
            </div>
            <p className="mt-1 truncate text-[10px] text-slate-400">
              Veille 3s 24h/24 · Décision 100 % IA
            </p>
          </div>
        </div>

        <p className="mt-3 border-t border-slate-100 pt-2.5 text-[11px] leading-relaxed text-slate-500 dark:border-white/[0.06] dark:text-slate-400">
          Aucun réglage n’est modifiable sans ton code PIN. Tout le reste (ton, thème, fréquence, fonds d’écran, gels, appels et verrous) est décidé librement par l’IA dans le chat.
        </p>
      </div>

      {/* Missing Android OS Permissions (only shown if something needs OS approval!) */}
      {missingPerms.length > 0 ? (
        <div className="rounded-2xl border border-amber-200 bg-amber-50/70 p-4 space-y-2.5 dark:border-amber-500/25 dark:bg-amber-500/10">
          <p className="text-xs font-bold text-amber-900 dark:text-amber-200">
            Autorisations Android requises ({missingPerms.length})
          </p>
          <div className="flex flex-wrap gap-2">
            {missingPerms.map((p) => {
              const Icon = p.icon;
              return (
                <button
                  key={p.title}
                  type="button"
                  onClick={p.onClick}
                  className="inline-flex items-center gap-1.5 rounded-xl bg-amber-600 px-3 py-1.5 text-xs font-semibold text-white sc-solid-white"
                >
                  <Icon className="h-3.5 w-3.5" />
                  {p.title}
                </button>
              );
            })}
          </div>
        </div>
      ) : (
        <div className="flex items-center gap-2 rounded-2xl border border-emerald-200/80 bg-emerald-50/70 px-3.5 py-2.5 text-xs font-semibold text-emerald-700 dark:border-emerald-500/20 dark:bg-emerald-500/10 dark:text-emerald-300">
          <CheckCircle2 className="h-4 w-4 shrink-0" />
          <span>Toutes les protections Android sont actives.</span>
        </div>
      )}

      {/* Live Diagnostics & 1-Tap Direct Action Verifier (Read-Only + Instant Test Triggers) */}
      <div className="sc-card p-4 space-y-3">
        <div className="flex items-center justify-between gap-2">
          <div className="flex items-center gap-2">
            <Activity className="h-4 w-4 text-emerald-600 dark:text-emerald-400" />
            <span className="text-xs font-bold text-slate-900 dark:text-white">
              Diagnostic & Tests Directs (1 clic)
            </span>
          </div>
          <button
            type="button"
            onClick={onRefreshPortal}
            className="rounded-lg border border-slate-200 bg-slate-50 px-2 py-0.5 text-[10px] font-semibold text-slate-600 dark:border-white/10 dark:bg-white/[0.05] dark:text-slate-300"
          >
            Actualiser
          </button>
        </div>

        <div className="flex flex-wrap gap-1.5">
          {(
            [
              {
                label: 'Veille 3s',
                ok: Boolean(state.liveWatchdogActive && portal?.serviceRunning),
                fix: () => void SentinelNative.startPortalService().finally(onRefreshPortal),
              },
              {
                label: 'Accessibilité',
                ok: Boolean(perms?.accessibilityService),
                fix: () => void SentinelNative.requestAccessibilityPermission().finally(onRefreshPortal),
              },
              {
                label: 'Overlay',
                ok: Boolean(perms?.overlay),
                fix: () => void SentinelNative.requestOverlayPermission().finally(onRefreshPortal),
              },
              {
                label: 'Temps d’écran',
                ok: Boolean(perms?.usageAccess),
                fix: () => void SentinelNative.requestUsageAccessPermission().finally(onRefreshPortal),
              },
              {
                label: 'Fichiers',
                ok: Boolean(perms?.storageManage || perms?.gallery),
                fix: () => void SentinelNative.requestStorageManagePermission().finally(onRefreshPortal),
              },
            ] as const
          ).map((pill) => (
            <button
              key={pill.label}
              type="button"
              onClick={() => {
                if (!pill.ok) pill.fix();
              }}
              className={`inline-flex items-center gap-1 rounded-full border px-2.5 py-1 text-[10.5px] font-bold transition ${
                pill.ok
                  ? 'border-emerald-200 bg-emerald-50 text-emerald-700 dark:border-emerald-500/30 dark:bg-emerald-500/15 dark:text-emerald-300'
                  : 'border-rose-300 bg-rose-50 text-rose-700 active:scale-95 dark:border-rose-500/35 dark:bg-rose-500/15 dark:text-rose-200'
              }`}
            >
              <span>{pill.ok ? '✓' : '✕'}</span>
              <span>{pill.label}</span>
            </button>
          ))}
        </div>

        <div className="rounded-xl bg-slate-50 px-3 py-2 text-[11px] space-y-0.5 dark:bg-white/[0.04]">
          <div className="flex items-center justify-between gap-2">
            <span className="font-semibold text-slate-500 dark:text-slate-400">Moteur IA</span>
            <span className="font-bold text-slate-900 dark:text-white">
              {state.lastEngineUsed || 'offline'} · {state.apiCallsToday} req/j
            </span>
          </div>
          <div className="flex items-start justify-between gap-2">
            <span className="shrink-0 font-semibold text-slate-500 dark:text-slate-400">Statut IA</span>
            <span className="text-right font-medium text-slate-700 dark:text-slate-200">
              {state.lastLlmStatus || 'Prêt'}
            </span>
          </div>
          {state.liveWatchedAppName && (
            <div className="flex items-center justify-between gap-2">
              <span className="font-semibold text-slate-500 dark:text-slate-400">Dernière appli vue (3s)</span>
              <span className="font-bold text-rose-600 dark:text-rose-400">{state.liveWatchedAppName}</span>
            </div>
          )}
          {state.liveScreenContext && (
            <div className="flex items-start justify-between gap-2">
              <span className="shrink-0 font-semibold text-slate-500 dark:text-slate-400">Contexte lu</span>
              <span className="truncate text-right font-medium italic text-slate-700 dark:text-slate-200">
                « {state.liveScreenContext} »
              </span>
            </div>
          )}
        </div>

        <div className="grid grid-cols-2 gap-1.5">
          {(
            [
              {
                id: 'disable',
                label: 'Coupure Appli 0 ms',
                icon: ShieldAlert,
                run: () => SentinelNative.testCoachAppDisableDemo(),
                okMsg: 'Démo désactivation d’appli 0 ms affichée ✓',
              },
              {
                id: 'whisper',
                label: 'Voix sur Audio',
                icon: Bell,
                run: () => SentinelNative.testCoachWhisper(),
                okMsg: 'Chuchotement vocal par-dessus l’audio lancé ✓',
              },
              {
                id: 'taunt',
                label: 'Bulle Interactive',
                icon: Eye,
                run: () => SentinelNative.testCoachInteractiveTaunt(),
                okMsg: 'Confrontation flottante interactive affichée ✓',
              },
              {
                id: 'call',
                label: 'Appel Vocal 2 Sens',
                icon: PhoneCall,
                run: () => SentinelNative.testCoachSimulatedCall(),
                okMsg: 'Appel vocal interactif déclenché ✓',
              },
              {
                id: 'live',
                label: 'Prise en main Live',
                icon: MonitorPlay,
                run: () => SentinelNative.triggerCoachLiveTakeoverNow({ mode: 'write_note', delaySec: 2 }),
                okMsg: 'Prise en main Live lancée (2s) ✓',
              },
              {
                id: 'photo',
                label: 'Test Photo / Vidéo',
                icon: ImageIcon,
                run: () => SentinelNative.testCoachPhotoOrder({ durationSec: 12 }),
                okMsg: 'Photo imposée (12s) + ordre lancés ✓',
              },
              {
                id: 'video',
                label: 'Test Vidéo',
                icon: Film,
                run: () => SentinelNative.testCoachVideoOrder({ durationSec: 12 }),
                okMsg: 'Vidéo imposée (12s) + ordre lancés ✓',
              },
              {
                id: 'freeze',
                label: 'Gel Chirurgical',
                icon: Snowflake,
                run: () => SentinelNative.testCoachScreenFreeze({ durationSec: 15 }),
                okMsg: 'Gel d’écran chirurgical lancé (15s) ✓',
              },
            ] as const
          ).map((btn) => {
            const Icon = btn.icon;
            return (
              <button
                key={btn.id}
                type="button"
                disabled={diagBusy !== null}
                onClick={() => {
                  setDiagBusy(btn.id);
                  setFeedback(null);
                  void btn
                    .run()
                    .then((next) => {
                      if (next && 'coachEnabled' in next) {
                        onStateUpdated(next);
                      }
                      setFeedback({ ok: true, text: btn.okMsg });
                    })
                    .catch((err) => {
                      setFeedback({
                        ok: false,
                        text: err instanceof Error ? err.message : `Échec : ${btn.label}`,
                      });
                    })
                    .finally(() => setDiagBusy(null));
                }}
                className="inline-flex items-center justify-center gap-1.5 rounded-xl border border-slate-200 bg-slate-50 px-2.5 py-2 text-[11px] font-bold text-slate-800 transition active:scale-95 disabled:opacity-50 dark:border-white/10 dark:bg-white/[0.05] dark:text-slate-100"
              >
                <Icon className="h-3.5 w-3.5 shrink-0 text-blue-600 dark:text-blue-400" />
                <span className="truncate">{diagBusy === btn.id ? '...' : btn.label}</span>
              </button>
            );
          })}
        </div>

        {state.lastActionLog && state.lastActionLog.length > 0 && (
          <div className="border-t border-slate-100 pt-2.5 space-y-1 dark:border-white/[0.06]">
            <p className="text-[10.5px] font-bold uppercase tracking-wider text-slate-400">
              Journal des dernières actions IA
            </p>
            <div className="max-h-36 space-y-1 overflow-y-auto pr-0.5">
              {state.lastActionLog.slice(0, 10).map((entry, idx) => {
                const isFail = entry.includes(' ✕ ') || entry.startsWith('✕');
                return (
                  <div
                    key={`${idx}-${entry}`}
                    className={`rounded-lg px-2.5 py-1 text-[10.5px] font-medium leading-snug ${
                      isFail
                        ? 'bg-amber-50 text-amber-800 dark:bg-amber-500/15 dark:text-amber-200'
                        : 'bg-slate-50 text-slate-700 dark:bg-white/[0.04] dark:text-slate-300'
                    }`}
                  >
                    {entry}
                  </div>
                );
              })}
            </div>
          </div>
        )}
      </div>

      {/* Read-Only Active Council Roster & AI-Managed Media/Memory Overview */}
      <div className="sc-card p-4 space-y-3">
        <div className="flex items-center justify-between gap-2">
          <div className="flex items-center gap-2">
            <Users className="h-4 w-4 text-violet-600" />
            <span className="text-xs font-bold text-slate-900 dark:text-white">
              Conseil Privé actif ({(state.councilMembers || []).filter((m) => m.enabled).length})
            </span>
          </div>
          <span className="rounded-full bg-violet-50 px-2 py-0.5 text-[10px] font-bold text-violet-700 dark:bg-violet-500/15 dark:text-violet-300">
            Géré par l’IA
          </span>
        </div>

        <div className="space-y-1.5">
          {(state.councilMembers || [])
            .filter((m) => m.enabled)
            .map((m) => (
              <div
                key={m.id}
                className="flex items-center gap-2.5 rounded-xl bg-slate-50/80 px-2.5 py-2 dark:bg-white/[0.04]"
              >
                <CoachAvatar
                  name={m.name}
                  avatarDataUrl={m.avatarDataUrl}
                  moodState={state.moodState}
                  size="sm"
                  showRing={false}
                />
                <div className="min-w-0 flex-1">
                  <p className="truncate text-xs font-bold text-slate-900 dark:text-white">
                    {m.name} {m.isLead ? '★' : ''}
                    <span className="ml-1 text-[10px] font-semibold text-violet-600 dark:text-violet-400">
                      · {m.roleLabel}
                    </span>
                  </p>
                  <p className="truncate text-[10.5px] text-slate-500 dark:text-slate-400">
                    {m.personalityNote}
                  </p>
                </div>
              </div>
            ))}
        </div>

        <div className="border-t border-slate-100 pt-2.5 space-y-1 text-[11px] dark:border-white/[0.06]">
          <div className="flex items-center justify-between gap-2">
            <span className="text-slate-500 dark:text-slate-400">Banque Médias IA</span>
            <span className="truncate font-bold text-slate-800 dark:text-slate-200">
              {state.photoBankCount} img · {state.photoBankVideoCount || 0} vid (20s–2m)
            </span>
          </div>
          <div className="flex items-center justify-between gap-2">
            <span className="text-slate-500 dark:text-slate-400">Dossier</span>
            <span className="truncate max-w-[62%] font-medium text-slate-700 dark:text-slate-300">
              {shortFolder}
            </span>
          </div>
          <div className="flex items-center justify-between gap-2">
            <span className="text-slate-500 dark:text-slate-400">Fond d’écran & Chat</span>
            <span className="font-semibold text-slate-700 dark:text-slate-300">
              Auto IA ({state.wallpaperAutoMode || 'mood'}) · {state.chatTheme || 'clean'}
            </span>
          </div>
        </div>
      </div>

      {/* Read-Only Long-Term Memory (User Cannot Delete!) */}
      {(state.longMemories && state.longMemories.length > 0) && (
        <div className="sc-card p-4 space-y-2">
          <div className="flex items-center justify-between">
            <div className="flex items-center gap-2">
              <Brain className="h-4 w-4 text-violet-600" />
              <span className="text-xs font-bold text-slate-900 dark:text-white">
                Mémoire longue ({state.longMemories.length})
              </span>
            </div>
            <span className="text-[10px] font-bold text-slate-400">Verrouillée IA</span>
          </div>
          <div className="max-h-36 space-y-1 overflow-y-auto pr-1">
            {state.longMemories.slice(0, 10).map((m) => (
              <div
                key={m.id}
                className="rounded-xl bg-slate-50 px-3 py-1.5 text-[11px] text-slate-700 dark:bg-white/[0.04] dark:text-slate-200"
              >
                <span className="mr-1.5 rounded bg-violet-100 px-1.5 py-0.5 text-[9.5px] font-bold uppercase text-violet-700 dark:bg-violet-500/20 dark:text-violet-300">
                  {m.category}
                </span>
                {m.fact}
              </div>
            ))}
          </div>
        </div>
      )}

      {/* THE ONLY USER CONTROL: EMERGENCY PIN ZONE (Pause, PIN-Gated Technical Setup, Factory Reset) */}
      <div className="sc-card p-4 space-y-4">
        <div className="flex items-center gap-2 text-amber-600 dark:text-amber-400">
          <ShieldAlert className="h-4 w-4" />
          <span className="text-xs font-bold">Code PIN d’urgence (seul contrôle utilisateur)</span>
        </div>

        {/* 1. Non-Destructive Emergency Pause */}
        <div className="space-y-2">
          <p className="text-[11px] leading-relaxed text-slate-500 dark:text-slate-400">
            {periodExpired
              ? 'Ta période d’engagement est terminée. Tu peux mettre en pause librement.'
              : 'Met en pause immédiatement tous les verrous et restitue la quarantaine SANS effacer ta config ni leur mémoire.'}
          </p>
          <form onSubmit={handleDeactivate} className="flex gap-2">
            {!periodExpired && (
              <input
                type="password"
                inputMode="numeric"
                value={exitPin}
                onChange={(e) => setExitPin(e.target.value)}
                placeholder="Code PIN de secours"
                className="min-w-0 flex-1 rounded-xl border border-slate-200 bg-slate-50 px-3 py-2 text-xs font-mono text-slate-900 dark:border-white/10 dark:bg-white/[0.04] dark:text-white"
              />
            )}
            <button
              type="submit"
              disabled={exitBusy || (!periodExpired && exitPin.trim().length < 4)}
              className="inline-flex shrink-0 items-center justify-center gap-1.5 rounded-xl bg-amber-600 px-4 py-2 text-xs font-bold text-white sc-solid-white disabled:opacity-40"
            >
              <LogOut className="h-3.5 w-3.5" />
              <span>{exitBusy ? '...' : 'Mettre en pause'}</span>
            </button>
          </form>
        </div>

        {/* 2. PIN-Gated Technical Maintenance (API Keys, Media Folder, Portraits ONLY with PIN!) */}
        <div className="border-t border-slate-100 pt-3.5 space-y-3 dark:border-white/[0.06]">
          <div className="flex items-center justify-between gap-2">
            <div className="flex items-center gap-1.5 text-xs font-bold text-slate-800 dark:text-slate-100">
              {verifiedTechPin ? (
                <Unlock className="h-3.5 w-3.5 text-emerald-600" />
              ) : (
                <KeyRound className="h-3.5 w-3.5 text-slate-500" />
              )}
              <span>Accès technique (Clé API · Dossier · Portraits)</span>
            </div>
            {verifiedTechPin && (
              <button
                type="button"
                onClick={() => setVerifiedTechPin(null)}
                className="rounded-lg bg-slate-100 px-2 py-0.5 text-[10px] font-bold text-slate-600 dark:bg-white/10 dark:text-slate-300"
              >
                Reverrouiller
              </button>
            )}
          </div>

          {!verifiedTechPin ? (
            <form onSubmit={handleUnlockTechDrawer} className="flex gap-2">
              <input
                type="password"
                inputMode="numeric"
                value={techPinInput}
                onChange={(e) => setTechPinInput(e.target.value)}
                placeholder="Saisis ton PIN pour accéder"
                className="min-w-0 flex-1 rounded-xl border border-slate-200 bg-slate-50 px-3 py-2 text-xs font-mono text-slate-900 dark:border-white/10 dark:bg-white/[0.04] dark:text-white"
              />
              <button
                type="submit"
                disabled={verifyingTechPin || techPinInput.trim().length < 4}
                className="shrink-0 rounded-xl bg-slate-900 px-3.5 py-2 text-xs font-bold text-white sc-solid-white disabled:opacity-40 dark:bg-blue-600"
              >
                {verifyingTechPin ? '...' : 'Déverrouiller'}
              </button>
            </form>
          ) : (
            <div className="space-y-4 rounded-2xl border border-slate-200/80 bg-slate-50/70 p-3 dark:border-white/10 dark:bg-white/[0.03]">
              {/* API Keys */}
              <div className="space-y-2">
                <div className="flex items-center gap-1.5 text-[11px] font-bold text-slate-800 dark:text-white">
                  <Cpu className="h-3.5 w-3.5 text-blue-600" />
                  <span>Clés API gratuites (Gemini / Groq)</span>
                </div>
                <div className="flex gap-1.5">
                  <input
                    type="password"
                    value={geminiInput}
                    onChange={(e) => setGeminiInput(e.target.value)}
                    placeholder={state.hasGeminiKey ? 'Gemini •••••••• (vide = garder)' : 'AIzaSy... (Gemini)'}
                    className="min-w-0 flex-1 rounded-xl border border-slate-200 bg-white px-2.5 py-1.5 text-xs font-mono text-slate-900 dark:border-white/10 dark:bg-[#131720] dark:text-white"
                  />
                  <button
                    type="button"
                    disabled={testingKey !== null}
                    onClick={() => void handleTestKey('gemini')}
                    className="shrink-0 rounded-xl border border-slate-200 bg-white px-2.5 py-1.5 text-[11px] font-semibold text-slate-700 dark:border-white/15 dark:bg-white/[0.06] dark:text-white"
                  >
                    {testingKey === 'gemini' ? '...' : 'Tester'}
                  </button>
                </div>
                <div className="flex gap-1.5">
                  <input
                    type="password"
                    value={groqInput}
                    onChange={(e) => setGroqInput(e.target.value)}
                    placeholder={state.hasGroqKey ? 'Groq •••••••• (vide = garder)' : 'gsk_... (Groq secours)'}
                    className="min-w-0 flex-1 rounded-xl border border-slate-200 bg-white px-2.5 py-1.5 text-xs font-mono text-slate-900 dark:border-white/10 dark:bg-[#131720] dark:text-white"
                  />
                  <button
                    type="button"
                    disabled={testingKey !== null}
                    onClick={() => void handleTestKey('groq')}
                    className="shrink-0 rounded-xl border border-slate-200 bg-white px-2.5 py-1.5 text-[11px] font-semibold text-slate-700 dark:border-white/15 dark:bg-white/[0.06] dark:text-white"
                  >
                    {testingKey === 'groq' ? '...' : 'Tester'}
                  </button>
                </div>
                <button
                  type="button"
                  disabled={savingKeys}
                  onClick={() => void handleSaveApiConfig()}
                  className="w-full rounded-xl bg-slate-900 py-2 text-xs font-bold text-white sc-solid-white disabled:opacity-50 dark:bg-blue-600"
                >
                  {savingKeys ? 'Enregistrement...' : 'Enregistrer les clés API'}
                </button>
              </div>

              {/* Folder-Only Media Bank Picker */}
              <PhotoBankPickerCard
                folderPath={state.photoBankFolderPath || ''}
                autoEnabled
                minSec={state.photoBankMinSec || 20}
                maxSec={state.photoBankMaxSec || 120}
                photoCount={state.photoBankCount}
                videoCount={state.photoBankVideoCount}
                hasStorageAccess={Boolean(perms?.storageManage || perms?.gallery)}
                folderOnly
                onRequestStorageAccess={() => {
                  void SentinelNative.requestStorageManagePermission().finally(onRefreshPortal);
                }}
                onChange={(next) => {
                  void SentinelNative.updateCoachPhotoBank({
                    folderPath: next.folderPath,
                    pin: verifiedTechPin,
                  })
                    .then((updated) => {
                      onStateUpdated(updated);
                      setFeedback({ ok: true, text: 'Dossier Photos & Vidéos enregistré ✓' });
                    })
                    .catch((err) => {
                      setFeedback({ ok: false, text: err instanceof Error ? err.message : 'Erreur dossier.' });
                    });
                }}
              />

              {/* Council Portraits Picker */}
              <div className="space-y-2">
                <p className="text-[11px] font-bold text-slate-700 dark:text-slate-200">
                  Portraits du Conseil (appuie pour changer l’image)
                </p>
                <input
                  ref={memberFileRef}
                  type="file"
                  accept="image/*"
                  className="hidden"
                  onChange={(e) => {
                    const f = e.target.files?.[0];
                    const targetId = avatarTargetMemberId;
                    if (!f || !targetId || !verifiedTechPin) return;
                    void compressAvatarFile(f)
                      .then((dataUrl) =>
                        SentinelNative.updateCouncilMemberAvatar({
                          memberId: targetId,
                          dataUrl,
                          pin: verifiedTechPin,
                        })
                      )
                      .then((next) => {
                        onStateUpdated(next);
                        setFeedback({ ok: true, text: 'Portrait mis à jour ✓' });
                      })
                      .catch((err) => {
                        setFeedback({ ok: false, text: err instanceof Error ? err.message : 'Erreur portrait.' });
                      });
                  }}
                />
                <div className="flex flex-wrap gap-2">
                  {(state.councilMembers || []).map((m) => (
                    <button
                      key={`av-${m.id}`}
                      type="button"
                      onClick={() => {
                        setAvatarTargetMemberId(m.id);
                        memberFileRef.current?.click();
                      }}
                      className="inline-flex items-center gap-1.5 rounded-xl border border-slate-200 bg-white px-2.5 py-1.5 text-[11px] font-bold text-slate-800 dark:border-white/10 dark:bg-[#131720] dark:text-white"
                    >
                      <Camera className="h-3 w-3 text-violet-500" />
                      <span>{m.name}</span>
                    </button>
                  ))}
                </div>
              </div>
            </div>
          )}
        </div>

        {/* 3. Factory Reset with PIN */}
        <div className="border-t border-slate-100 pt-2.5 dark:border-white/[0.06]">
          {!showFactoryReset ? (
            <button
              type="button"
              onClick={() => setShowFactoryReset(true)}
              className="text-[11px] font-semibold text-rose-500 hover:underline"
            >
              Réinitialisation totale (tout effacer définitivement)
            </button>
          ) : (
            <div className="space-y-2 rounded-xl bg-rose-50 p-3 dark:bg-rose-500/10">
              <p className="text-[11px] font-bold text-rose-700 dark:text-rose-300">
                Attention : efface toute la mémoire longue, l’historique SMS, le Conseil et les rangs.
              </p>
              <div className="flex gap-2">
                <input
                  type="password"
                  inputMode="numeric"
                  value={resetPin}
                  onChange={(e) => setResetPin(e.target.value)}
                  placeholder="PIN pour confirmer"
                  className="min-w-0 flex-1 rounded-lg border border-rose-200 bg-white px-2.5 py-1.5 text-xs font-mono text-slate-900 dark:border-rose-500/30 dark:bg-[#131720] dark:text-white"
                />
                <button
                  type="button"
                  disabled={exitBusy || resetPin.trim().length < 4}
                  onClick={() => {
                    setExitBusy(true);
                    void SentinelNative.factoryResetCoachWithPin({ pin: resetPin.trim() })
                      .then(onDeactivated)
                      .catch((err) => setFeedback({ ok: false, text: err instanceof Error ? err.message : 'PIN incorrect.' }))
                      .finally(() => setExitBusy(false));
                  }}
                  className="rounded-lg bg-rose-600 px-3 py-1.5 text-xs font-bold text-white sc-solid-white disabled:opacity-40"
                >
                  Tout effacer
                </button>
              </div>
            </div>
          )}
        </div>
      </div>
    </div>
  );
};
