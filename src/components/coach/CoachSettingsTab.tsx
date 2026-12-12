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
  LogOut,
  MonitorPlay,
  Moon,
  PhoneCall,
  Plus,
  ShieldAlert,
  ShieldCheck,
  Snowflake,
  Sun,
  Trash2,
  Users,
} from 'lucide-react';
import { SentinelNative } from '../../native/sentinelPlugin';
import type { CoachState, CoachVoiceStyle } from '../../types/coach';
import type { NativePortalState } from '../../types/sentinel';
import { CoachAvatar, compressAvatarFile, compressWallpaperFile, getMoodAccent } from './CoachAvatar';
import { PhotoBankPickerCard } from './PhotoBankPickerCard';

interface CoachSettingsTabProps {
  state: CoachState;
  portal: NativePortalState | null;
  onStateUpdated: (next: CoachState) => void;
  onRefreshPortal: () => void;
  onDeactivated: (next: CoachState) => void;
}

const THEME_KEY = 'sentinelcam_ui_theme_v27';

export const CoachSettingsTab: React.FC<CoachSettingsTabProps> = ({
  state,
  portal,
  onStateUpdated,
  onRefreshPortal,
  onDeactivated,
}) => {
  const fileRef = useRef<HTMLInputElement | null>(null);
  const wallFileRef = useRef<HTMLInputElement | null>(null);
  const [darkMode, setDarkMode] = useState(() => document.documentElement.classList.contains('dark'));

  const [geminiInput, setGeminiInput] = useState('');
  const [groqInput, setGroqInput] = useState('');
  const [provider, setProvider] = useState<'auto' | 'gemini' | 'groq' | 'offline'>(state.preferredProvider);
  const [savingKeys, setSavingKeys] = useState(false);
  const [testingKey, setTestingKey] = useState<'gemini' | 'groq' | null>(null);
  const [feedback, setFeedback] = useState<{ ok: boolean; text: string } | null>(null);

  const [exitPin, setExitPin] = useState('');
  const [exitBusy, setExitBusy] = useState(false);
  const [testingPhotoOrder, setTestingPhotoOrder] = useState(false);
  const [diagBusy, setDiagBusy] = useState<string | null>(null);
  const [bioDraft, setBioDraft] = useState(state.customBio || '');
  const [savingVoice, setSavingVoice] = useState(false);
  const [addingMember, setAddingMember] = useState(false);
  const [newMemberName, setNewMemberName] = useState('');
  const [newMemberRole, setNewMemberRole] = useState<'strategist' | 'psychologist' | 'financier' | 'wellness' | 'mentor'>('wellness');
  const [newMemberStrict, setNewMemberStrict] = useState(3);
  const [newMemberNote, setNewMemberNote] = useState('');
  const [showFactoryReset, setShowFactoryReset] = useState(false);
  const [resetPin, setResetPin] = useState('');
  const memberFileRef = useRef<HTMLInputElement | null>(null);
  const [avatarTargetMemberId, setAvatarTargetMemberId] = useState<string | null>(null);

  const now = Date.now();
  const periodExpired = state.commitmentEndMs > 0 && now >= state.commitmentEndMs;
  const daysLeft = Math.max(0, Math.ceil((state.commitmentEndMs - now) / (24 * 3600_000)));
  const moodAccent = getMoodAccent(state.moodState);

  const toggleTheme = () => {
    const next = !darkMode;
    setDarkMode(next);
    if (next) document.documentElement.classList.add('dark');
    else document.documentElement.classList.remove('dark');
    try {
      localStorage.setItem(THEME_KEY, next ? 'dark' : 'light');
    } catch {
      // ignore
    }
  };

  const handleAvatarUpload = async (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    if (!file) return;
    setFeedback(null);
    try {
      const dataUrl = await compressAvatarFile(file);
      const next = await SentinelNative.updateCoachAvatar({ dataUrl });
      onStateUpdated(next);
      setFeedback({ ok: true, text: `Photo de ${state.coachName} mise à jour ✓` });
    } catch (err) {
      setFeedback({ ok: false, text: err instanceof Error ? err.message : 'Erreur photo.' });
    }
  };

  const handleSaveApiConfig = async () => {
    setSavingKeys(true);
    setFeedback(null);
    try {
      const next = await SentinelNative.updateCoachApiKeys({
        geminiApiKey: geminiInput.trim() ? geminiInput.trim() : '__KEEP__',
        groqApiKey: groqInput.trim() ? groqInput.trim() : '__KEEP__',
        preferredProvider: provider,
      });
      setGeminiInput('');
      setGroqInput('');
      onStateUpdated(next);
      setFeedback({ ok: true, text: 'Configuration IA enregistrée (chiffrée localement) ✓' });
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

  return (
    <div className="mx-auto max-w-md space-y-4 px-4 pb-24 pt-[max(1rem,env(safe-area-inset-top))]">
      {/* Header */}
      <div className="flex items-center justify-between">
        <div>
          <p className="text-[11px] font-semibold uppercase tracking-wider text-slate-500 dark:text-slate-400">
            Profil & Moteur IA
          </p>
          <h1 className="text-lg font-bold text-slate-900 dark:text-white">
            {state.coachName}
          </h1>
        </div>
        <button
          type="button"
          onClick={toggleTheme}
          className="inline-flex h-9 w-9 items-center justify-center rounded-xl border border-slate-200 bg-white text-slate-700 dark:border-white/10 dark:bg-white/[0.05] dark:text-slate-200"
          title="Changer le thème"
        >
          {darkMode ? <Sun className="h-4 w-4 text-amber-400" /> : <Moon className="h-4 w-4" />}
        </button>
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

      {/* Portrait & Live Mood Card */}
      <div className="sc-card p-4">
        <div className="flex items-center gap-4">
          <button type="button" onClick={() => fileRef.current?.click()} className="relative shrink-0">
            <CoachAvatar
              name={state.coachName}
              avatarDataUrl={state.avatarDataUrl}
              moodState={state.moodState}
              size="lg"
            />
            <span className="absolute -bottom-1 -right-1 flex h-6 w-6 items-center justify-center rounded-full bg-slate-900 text-white sc-solid-white ring-2 ring-white dark:bg-blue-600 dark:ring-[#131720]">
              <Camera className="h-3 w-3" />
            </span>
          </button>
          <input
            ref={fileRef}
            type="file"
            accept="image/*"
            onChange={handleAvatarUpload}
            className="hidden"
          />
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
            <button
              type="button"
              onClick={() => {
                void SentinelNative.extendCoachCommitment({ days: 7 })
                  .then((next) => {
                    onStateUpdated(next);
                    setFeedback({ ok: true, text: 'Contrat prolongé de +7 jours (+40 XP) ✓' });
                  })
                  .catch(() => {});
              }}
              className="mt-1.5 text-[11px] font-bold text-blue-600 dark:text-blue-400"
            >
              + Prolonger de 7 jours (+40 XP)
            </button>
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
              <span className="font-semibold text-slate-600 dark:text-slate-300">Rigueur / Humeur</span>
              <span className="font-bold sc-tabular text-rose-600 dark:text-rose-400">
                {state.moodScore}/100
              </span>
            </div>
            <div className="mt-1.5 h-1.5 w-full overflow-hidden rounded-full bg-slate-100 dark:bg-white/[0.08]">
              <div
                className="h-full rounded-full bg-rose-500 transition-all"
                style={{ width: `${state.moodScore}%` }}
              />
            </div>
            <p className="mt-1 truncate text-[10px] text-slate-400">
              {state.grudgeActive
                ? 'Tension active · tolérance réduite'
                : state.softSpotActive
                  ? 'Élan positif · satisfaite de toi'
                  : state.manipulationCountToday > 0
                    ? `${state.manipulationCountToday} bluff(s) repéré(s) aujourd’hui`
                    : 'Comportement surveillé'}
            </p>
          </div>
        </div>

        {/* Live Proactivity Intensity (Read-Only — Managed by AI Council) */}
        <div className="mt-3.5 flex items-center justify-between border-t border-slate-100 pt-3 dark:border-white/[0.06]">
          <p className="text-[11px] font-semibold text-slate-600 dark:text-slate-300">
            Proactivité & sanctions autonomes
          </p>
          <span className="rounded-full bg-rose-50 px-2.5 py-0.5 text-[10px] font-bold text-rose-700 dark:bg-rose-500/15 dark:text-rose-300">
            Contrôle Total IA (niv. {state.proactivityLevel}/3)
          </span>
        </div>

        {/* Conversational Voice Style & Personal Directives */}
        <div className="mt-3.5 border-t border-slate-100 pt-3 dark:border-white/[0.06] space-y-2.5">
          <p className="text-[11px] font-semibold text-slate-600 dark:text-slate-300">
            Style de discussion
          </p>
          <div className="grid grid-cols-3 gap-1.5">
            {(
              [
                { id: 'teasing', label: 'Taquine' },
                { id: 'direct', label: 'Directe' },
                { id: 'mentor', label: 'Exigeante' },
              ] as Array<{ id: CoachVoiceStyle; label: string }>
            ).map((opt) => (
              <button
                key={opt.id}
                type="button"
                onClick={() => {
                  void SentinelNative.updateCoachVoiceProfile({ voiceStyle: opt.id })
                    .then((next) => {
                      onStateUpdated(next);
                      setFeedback({ ok: true, text: `Voix réglée sur « ${opt.label} » ✓` });
                    })
                    .catch(() => {});
                }}
                className={`rounded-xl border py-1.5 text-[11px] font-semibold ${
                  (state.voiceStyle || 'teasing') === opt.id
                    ? 'border-slate-900 bg-slate-900 text-white sc-solid-white dark:border-white dark:bg-white dark:text-slate-900'
                    : 'border-slate-200 bg-slate-50 text-slate-600 dark:border-white/10 dark:bg-white/[0.04] dark:text-slate-300'
                }`}
              >
                {opt.label}
              </button>
            ))}
          </div>

          <div className="space-y-1.5">
            <label className="block text-[11px] font-semibold text-slate-600 dark:text-slate-300">
              Directives & objectifs perso (mémorisés en discussion)
            </label>
            <textarea
              rows={2}
              maxLength={360}
              value={bioDraft}
              onChange={(e) => setBioDraft(e.target.value)}
              placeholder="Ex : Deep work le matin, sport 4×/sem., zéro scroll tard le soir..."
              className="w-full resize-none rounded-xl border border-slate-200 bg-slate-50 px-3 py-2 text-xs text-slate-900 outline-none focus:border-slate-900 dark:border-white/10 dark:bg-white/[0.04] dark:text-white"
            />
            <button
              type="button"
              disabled={savingVoice}
              onClick={() => {
                setSavingVoice(true);
                setFeedback(null);
                void SentinelNative.updateCoachVoiceProfile({ customBio: bioDraft })
                  .then((next) => {
                    onStateUpdated(next);
                    setFeedback({ ok: true, text: 'Directives enregistrées ✓' });
                  })
                  .catch((err) => {
                    setFeedback({ ok: false, text: err instanceof Error ? err.message : 'Erreur sauvegarde.' });
                  })
                  .finally(() => setSavingVoice(false));
              }}
              className="w-full rounded-xl border border-slate-200 bg-slate-100 py-1.5 text-xs font-bold text-slate-800 transition active:scale-[0.98] disabled:opacity-50 dark:border-white/10 dark:bg-white/[0.07] dark:text-white"
            >
              {savingVoice ? 'Enregistrement...' : 'Enregistrer les directives'}
            </button>
          </div>
        </div>
      </div>

      {/* Missing Permissions Alert (only shown if something needs fixing!) */}
      {missingPerms.length > 0 && (
        <div className="rounded-2xl border border-amber-200 bg-amber-50/70 p-4 space-y-2.5 dark:border-amber-500/25 dark:bg-amber-500/10">
          <p className="text-xs font-bold text-amber-900 dark:text-amber-200">
            Autorisations à compléter ({missingPerms.length})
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
      )}

      {missingPerms.length === 0 && (
        <div className="flex items-center gap-2 rounded-2xl border border-emerald-200/80 bg-emerald-50/70 px-3.5 py-2.5 text-xs font-semibold text-emerald-700 dark:border-emerald-500/20 dark:bg-emerald-500/10 dark:text-emerald-300">
          <CheckCircle2 className="h-4 w-4 shrink-0" />
          <span>Toutes les protections Android sont actives.</span>
        </div>
      )}

      {/* V47 Live Diagnostics & 1-Tap Direct Action Verifier */}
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

        {/* Live System Pillars (tap a red pill to fix immediately) */}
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

        {/* Live LLM Engine & Exact Status */}
        <div className="rounded-xl bg-slate-50 px-3 py-2 text-[11px] space-y-0.5 dark:bg-white/[0.04]">
          <div className="flex items-center justify-between gap-2">
            <span className="font-semibold text-slate-500 dark:text-slate-400">Moteur actif</span>
            <span className="font-bold text-slate-900 dark:text-white">{state.lastEngineUsed || 'offline'}</span>
          </div>
          <div className="flex items-start justify-between gap-2">
            <span className="shrink-0 font-semibold text-slate-500 dark:text-slate-400">Dernier statut IA</span>
            <span className="text-right font-medium text-slate-700 dark:text-slate-200">
              {state.lastLlmStatus || 'Prêt (en attente d’un message)'}
            </span>
          </div>
        </div>

        {/* 6 Live 1-Tap Action Tests */}
        <div className="grid grid-cols-2 gap-1.5">
          {(
            [
              {
                id: 'freeze',
                label: 'Gel Écran (15s)',
                icon: Snowflake,
                run: () => SentinelNative.testCoachScreenFreeze({ durationSec: 15 }),
                okMsg: 'Gel d’écran intense lancé (15s) ✓',
              },
              {
                id: 'photo',
                label: 'Test Photo',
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
                id: 'call',
                label: 'Test Appel',
                icon: PhoneCall,
                run: () => SentinelNative.testCoachSimulatedCall(),
                okMsg: 'Appel vocal simulé déclenché ✓',
              },
              {
                id: 'live',
                label: 'Prise en main Live',
                icon: MonitorPlay,
                run: () => SentinelNative.triggerCoachLiveTakeoverNow({ mode: 'write_note', delaySec: 2 }),
                okMsg: 'Prise en main Live lancée (2s) ✓',
              },
              {
                id: 'devil',
                label: 'Petit Diable',
                icon: Eye,
                run: () => SentinelNative.testCoachFloatingPresence(),
                okMsg: 'Apparition Petit Diable affichée ✓',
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
                      onStateUpdated(next);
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

        {/* Live Action Execution Log */}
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

      {/* AI Media Bank (Photos + Videos + Frequency) */}
      <PhotoBankPickerCard
        folderPath={state.photoBankFolderPath || ''}
        autoEnabled={Boolean(state.photoBankAutoEnabled)}
        minSec={state.photoBankMinSec || 15}
        maxSec={state.photoBankMaxSec || 90}
        photoCount={state.photoBankCount}
        videoCount={state.photoBankVideoCount}
        videosEnabled={state.photoBankVideosEnabled ?? true}
        videoAudioEnabled={state.photoBankVideoAudioEnabled ?? true}
        mediaDropFrequency={state.mediaDropFrequency ?? 2}
        hasStorageAccess={Boolean(perms?.storageManage || perms?.gallery)}
        lockAutoToggle={state.coachEnabled}
        onRequestStorageAccess={() => {
          void SentinelNative.requestStorageManagePermission().finally(onRefreshPortal);
        }}
        onChange={(next) => {
          void SentinelNative.updateCoachPhotoBank({
            folderPath: next.folderPath,
            autoEnabled: next.autoEnabled,
            minSec: next.minSec,
            maxSec: next.maxSec,
            videosEnabled: next.videosEnabled,
            videoAudioEnabled: next.videoAudioEnabled,
            mediaDropFrequency: next.mediaDropFrequency,
          })
            .then((updated) => {
              onStateUpdated(updated);
              setFeedback({ ok: true, text: 'Banque Photos & Vidéos enregistrée ✓' });
            })
            .catch((err) => {
              setFeedback({ ok: false, text: err instanceof Error ? err.message : 'Erreur banque média.' });
            });
        }}
        testing={testingPhotoOrder}
        onTestNow={() => {
          setTestingPhotoOrder(true);
          setFeedback(null);
          void SentinelNative.testCoachPhotoOrder({ durationSec: 10 })
            .then((updated) => {
              onStateUpdated(updated);
              setFeedback({ ok: true, text: 'Superposition photo (10s) + ordre lancés ✓' });
            })
            .catch((err) => {
              setFeedback({ ok: false, text: err instanceof Error ? err.message : 'Impossible de lancer le test.' });
            })
            .finally(() => setTestingPhotoOrder(false));
        }}
        onTestVideoNow={() => {
          setTestingPhotoOrder(true);
          setFeedback(null);
          void SentinelNative.testCoachVideoOrder({ durationSec: 15 })
            .then((updated) => {
              onStateUpdated(updated);
              setFeedback({ ok: true, text: 'Vidéo imposée (15s) + ordre lancés ✓' });
            })
            .catch((err) => {
              setFeedback({ ok: false, text: err instanceof Error ? err.message : 'Aucune vidéo lisible dans ce dossier.' });
            })
            .finally(() => setTestingPhotoOrder(false));
        }}
      />

      {/* V42 Private Council (2–5 AI Personas with Closed Deliberation Channel!) */}
      <div className="sc-card p-4 space-y-3">
        <div className="flex items-center justify-between gap-2">
          <div className="flex items-center gap-2">
            <Users className="h-4 w-4 text-violet-600" />
            <span className="text-xs font-bold text-slate-900 dark:text-white">
              Le Conseil Privé ({(state.councilMembers || []).filter((m) => m.enabled).length}/5 IA)
            </span>
          </div>
          <button
            type="button"
            onClick={() =>
              void SentinelNative.updateCoachV42Settings({ councilEnabled: !(state.councilEnabled ?? true) })
                .then((next) => {
                  onStateUpdated(next);
                  setFeedback({
                    ok: true,
                    text: (next.councilEnabled ?? true) ? 'Mode Conseil Privé activé ✓' : 'Mode Solo activé ✓',
                  });
                })
                .catch((err) => setFeedback({ ok: false, text: err instanceof Error ? err.message : 'Modification impossible.' }))
            }
            className={`rounded-full px-2.5 py-0.5 text-[10.5px] font-bold ${
              (state.councilEnabled ?? true)
                ? 'bg-violet-50 text-violet-700 dark:bg-violet-500/15 dark:text-violet-300'
                : 'bg-slate-100 text-slate-500 dark:bg-white/10 dark:text-slate-400'
            }`}
          >
            {(state.councilEnabled ?? true) ? 'Activé' : 'Solo'}
          </button>
        </div>
        <p className="text-[11px] leading-relaxed text-slate-500 dark:text-slate-400">
          Elles sont <strong>gentilles, chaleureuses et ultra à l’écoute</strong>, mais jalouses de tes applis et se disputent ton attention entre elles ! Tape <code>@Prénom</code> pour t’adresser directement à celle que tu veux.
        </p>

        <input
          ref={memberFileRef}
          type="file"
          accept="image/*"
          className="hidden"
          onChange={(e) => {
            const f = e.target.files?.[0];
            const targetId = avatarTargetMemberId;
            if (!f || !targetId) return;
            void compressAvatarFile(f)
              .then((dataUrl) => SentinelNative.updateCouncilMemberAvatar({ memberId: targetId, dataUrl }))
              .then((next) => {
                onStateUpdated(next);
                setFeedback({ ok: true, text: 'Portrait de la membre mis à jour ✓' });
              })
              .catch(() => {});
          }}
        />

        <div className="space-y-2">
          {(state.councilMembers || []).map((m) => (
            <div
              key={m.id}
              className="flex items-center justify-between gap-2.5 rounded-xl border border-slate-200/80 bg-slate-50/70 p-2.5 dark:border-white/10 dark:bg-white/[0.03]"
            >
              <button
                type="button"
                onClick={() => {
                  setAvatarTargetMemberId(m.id);
                  memberFileRef.current?.click();
                }}
                className="relative shrink-0"
                title="Changer sa photo"
              >
                <CoachAvatar
                  name={m.name}
                  avatarDataUrl={m.avatarDataUrl}
                  moodState={m.strictness >= 4 ? 'INFLEXIBLE' : m.strictness === 3 ? 'SEVERITE' : 'VIGILANTE'}
                  size="sm"
                  showRing={false}
                />
                <span className="absolute -bottom-0.5 -right-0.5 flex h-4 w-4 items-center justify-center rounded-full bg-slate-900 text-white sc-solid-white text-[8px]">
                  +
                </span>
              </button>
              <div className="min-w-0 flex-1">
                <p className="truncate text-xs font-bold text-slate-900 dark:text-white">
                  {m.name} {m.isLead ? '★' : ''}
                  <span className="ml-1 text-[10px] font-semibold text-violet-600 dark:text-violet-400">
                    · {m.roleLabel} ({m.strictness}/4)
                  </span>
                </p>
                <p className="truncate text-[10.5px] text-slate-500 dark:text-slate-400">
                  {m.personalityNote}
                </p>
              </div>
              {!m.isLead && (
                <div className="flex shrink-0 items-center gap-1">
                  <button
                    type="button"
                    onClick={() =>
                      void SentinelNative.upsertCouncilMember({ id: m.id, name: m.name, enabled: !m.enabled })
                        .then(onStateUpdated)
                    }
                    className={`rounded-lg px-2 py-1 text-[10px] font-bold ${
                      m.enabled
                        ? 'bg-emerald-100 text-emerald-700 dark:bg-emerald-500/20 dark:text-emerald-300'
                        : 'bg-slate-200 text-slate-500 dark:bg-white/10 dark:text-slate-400'
                    }`}
                  >
                    {m.enabled ? 'ON' : 'OFF'}
                  </button>
                  <button
                    type="button"
                    onClick={() => void SentinelNative.deleteCouncilMember({ id: m.id }).then(onStateUpdated)}
                    className="p-1 text-slate-400 hover:text-rose-500"
                    aria-label="Retirer"
                  >
                    <Trash2 className="h-3.5 w-3.5" />
                  </button>
                </div>
              )}
            </div>
          ))}
        </div>

        {(state.councilMembers || []).length < 5 && (
          addingMember ? (
            <div className="rounded-xl border border-violet-200 bg-violet-50/60 p-3 space-y-2 dark:border-violet-500/30 dark:bg-violet-500/10">
              <div className="grid grid-cols-2 gap-2">
                <input
                  type="text"
                  maxLength={24}
                  value={newMemberName}
                  onChange={(e) => setNewMemberName(e.target.value)}
                  placeholder="Prénom (ex : Chloé)"
                  className="rounded-lg border border-slate-200 bg-white px-2.5 py-1.5 text-xs text-slate-900 dark:border-white/10 dark:bg-[#131720] dark:text-white"
                />
                <select
                  value={newMemberRole}
                  onChange={(e) => setNewMemberRole(e.target.value as typeof newMemberRole)}
                  className="rounded-lg border border-slate-200 bg-white px-2 py-1.5 text-xs text-slate-900 dark:border-white/10 dark:bg-[#131720] dark:text-white"
                >
                  <option value="strategist">Attentionnée & Possessive</option>
                  <option value="psychologist">Complice & Taquine</option>
                  <option value="financier">Protectrice & Joueuse</option>
                  <option value="wellness">Énergie & Tendresse</option>
                  <option value="mentor">Douce & Dévouée</option>
                </select>
              </div>
              <div className="flex items-center gap-2 text-[11px]">
                <span className="font-semibold text-slate-600 dark:text-slate-300">Rigueur :</span>
                {[1, 2, 3, 4].map((lvl) => (
                  <button
                    key={lvl}
                    type="button"
                    onClick={() => setNewMemberStrict(lvl)}
                    className={`rounded-lg px-2.5 py-1 font-bold ${
                      newMemberStrict === lvl
                        ? 'bg-violet-600 text-white sc-solid-white'
                        : 'bg-white text-slate-600 dark:bg-white/10 dark:text-slate-300'
                    }`}
                  >
                    {lvl}/4
                  </button>
                ))}
              </div>
              <input
                type="text"
                maxLength={180}
                value={newMemberNote}
                onChange={(e) => setNewMemberNote(e.target.value)}
                placeholder="Trait de caractère particulier (optionnel)..."
                className="w-full rounded-lg border border-slate-200 bg-white px-2.5 py-1.5 text-xs text-slate-900 dark:border-white/10 dark:bg-[#131720] dark:text-white"
              />
              <div className="flex gap-2">
                <button
                  type="button"
                  disabled={newMemberName.trim().length < 2}
                  onClick={() => {
                    const n = newMemberName.trim();
                    setNewMemberName('');
                    setNewMemberNote('');
                    setAddingMember(false);
                    void SentinelNative.upsertCouncilMember({
                      name: n,
                      roleKey: newMemberRole,
                      strictness: newMemberStrict,
                      personalityNote: newMemberNote.trim() || undefined,
                    })
                      .then((next) => {
                        onStateUpdated(next);
                        setFeedback({ ok: true, text: `${n} a rejoint le Conseil Privé ✓` });
                      })
                      .catch((err) => setFeedback({ ok: false, text: err instanceof Error ? err.message : 'Erreur.' }));
                  }}
                  className="flex-1 rounded-lg bg-violet-600 py-1.5 text-xs font-bold text-white sc-solid-white disabled:opacity-40"
                >
                  Ajouter au Conseil
                </button>
                <button
                  type="button"
                  onClick={() => setAddingMember(false)}
                  className="rounded-lg border border-slate-200 px-3 py-1.5 text-xs font-semibold text-slate-600 dark:border-white/10 dark:text-slate-300"
                >
                  Annuler
                </button>
              </div>
            </div>
          ) : (
            <button
              type="button"
              onClick={() => setAddingMember(true)}
              className="inline-flex w-full items-center justify-center gap-1.5 rounded-xl border border-dashed border-violet-300 bg-violet-50/40 py-2 text-xs font-bold text-violet-700 dark:border-violet-500/40 dark:bg-violet-500/10 dark:text-violet-300"
            >
              <Plus className="h-3.5 w-3.5" />
              <span>Ajouter une personnalité (jusqu’à 5)</span>
            </button>
          )
        )}
      </div>

      {/* V42/V45 Simulated Audio Call & Floating Presence (Read-Only AI-Managed) */}
      <div className="sc-card p-4 space-y-2.5">
        <div className="flex items-center justify-between">
          <div className="flex items-center gap-2">
            <PhoneCall className="h-4 w-4 text-emerald-600" />
            <span className="text-xs font-bold text-slate-900 dark:text-white">
              Appels simulés & Présence flottante
            </span>
          </div>
          <span className="rounded-full bg-emerald-50 px-2.5 py-0.5 text-[10px] font-bold text-emerald-700 dark:bg-emerald-500/15 dark:text-emerald-300">
            ACTIF · IA
          </span>
        </div>
        <p className="text-[11px] text-slate-500 dark:text-slate-400">
          Le Conseil déclenche librement les coups de fil vocaux de recadrage et les apparitions flottantes selon ton comportement.
        </p>
      </div>

      {/* V41 Device Wallpaper & Chat Background Theme */}
      <div className="sc-card p-4 space-y-3">
        <div className="flex items-center gap-2">
          <ImageIcon className="h-4 w-4 text-blue-600" />
          <span className="text-xs font-bold text-slate-900 dark:text-white">
            Fond d’écran téléphone & Fond du chat
          </span>
        </div>

        <div className="space-y-1.5">
          <p className="text-[11px] font-semibold text-slate-600 dark:text-slate-300">
            Fond d’écran Android automatique (depuis ton dossier)
          </p>
          <div className="grid grid-cols-3 gap-1.5">
            {(
              [
                { id: 'off', label: 'Manuel' },
                { id: 'daily', label: 'Quotidien' },
                { id: 'mood', label: 'Sur contrat' },
              ] as const
            ).map((m) => (
              <button
                key={m.id}
                type="button"
                onClick={() =>
                  void SentinelNative.updateCoachAdvancedControls({ wallpaperAutoMode: m.id })
                    .then((next) => {
                      onStateUpdated(next);
                      setFeedback({ ok: true, text: `Fond d’écran auto : ${m.label} ✓` });
                    })
                    .catch((err) => setFeedback({ ok: false, text: err instanceof Error ? err.message : 'Erreur.' }))
                }
                className={`rounded-xl border py-1.5 text-[11px] font-semibold ${
                  (state.wallpaperAutoMode || 'off') === m.id
                    ? 'border-slate-900 bg-slate-900 text-white sc-solid-white dark:border-white dark:bg-white dark:text-slate-900'
                    : 'border-slate-200 bg-slate-50 text-slate-600 dark:border-white/10 dark:bg-white/[0.04] dark:text-slate-300'
                }`}
              >
                {m.label}
              </button>
            ))}
          </div>
          <div className="grid grid-cols-3 gap-1.5 pt-1">
            {(
              [
                { id: 'both', label: 'Accueil + Verrou' },
                { id: 'home', label: 'Accueil seul' },
                { id: 'lock', label: 'Verrou seul' },
              ] as const
            ).map((t) => (
              <button
                key={t.id}
                type="button"
                onClick={() =>
                  void SentinelNative.updateCoachAdvancedControls({ wallpaperTarget: t.id })
                    .then((next) => {
                      onStateUpdated(next);
                      setFeedback({ ok: true, text: `Cible fond d’écran : ${t.label} ✓` });
                    })
                    .catch((err) => setFeedback({ ok: false, text: err instanceof Error ? err.message : 'Erreur.' }))
                }
                className={`rounded-xl border py-1.5 text-[10.5px] font-semibold ${
                  (state.wallpaperTarget || 'both') === t.id
                    ? 'border-blue-600 bg-blue-600 text-white sc-solid-white'
                    : 'border-slate-200 bg-slate-50 text-slate-600 dark:border-white/10 dark:bg-white/[0.04] dark:text-slate-300'
                }`}
              >
                {t.label}
              </button>
            ))}
          </div>
          <div className="grid grid-cols-2 gap-2 pt-1">
            <button
              type="button"
              onClick={() => {
                void SentinelNative.applyCoachWallpaperNow({ target: state.wallpaperTarget || 'both' })
                  .then((next) => {
                    onStateUpdated(next);
                    setFeedback({ ok: true, text: 'Fond d’écran changé depuis ton dossier ✓' });
                  })
                  .catch((err) => setFeedback({ ok: false, text: err instanceof Error ? err.message : 'Erreur fond d’écran.' }));
              }}
              className="rounded-xl bg-slate-900 py-2 text-[11px] font-bold text-white sc-solid-white dark:bg-blue-600"
            >
              Photo du dossier
            </button>
            <button
              type="button"
              onClick={() => wallFileRef.current?.click()}
              className="rounded-xl border border-slate-200 bg-slate-50 py-2 text-[11px] font-bold text-slate-800 dark:border-white/15 dark:bg-white/[0.06] dark:text-white"
            >
              Choisir une image
            </button>
            <input
              ref={wallFileRef}
              type="file"
              accept="image/*"
              className="hidden"
              onChange={(e) => {
                const f = e.target.files?.[0];
                if (!f) return;
                void compressWallpaperFile(f, 1440)
                  .then((dataUrl) => SentinelNative.applyCoachWallpaperNow({ dataUrl, target: state.wallpaperTarget || 'both' }))
                  .then((next) => {
                    onStateUpdated(next);
                    setFeedback({ ok: true, text: 'Fond d’écran personnalisé appliqué ✓' });
                  })
                  .catch((err) => setFeedback({ ok: false, text: err instanceof Error ? err.message : 'Image invalide.' }));
              }}
            />
          </div>
        </div>

        <div className="border-t border-slate-100 pt-2.5 dark:border-white/[0.06] space-y-1.5">
          <p className="text-[11px] font-semibold text-slate-600 dark:text-slate-300">
            Fond de la discussion SMS
          </p>
          <div className="grid grid-cols-4 gap-1.5">
            {(
              [
                { id: 'clean', label: 'Épuré' },
                { id: 'obsidian', label: 'Obsidienne' },
                { id: 'velvet', label: 'Velours' },
                { id: 'portrait_blur', label: 'Portrait' },
              ] as const
            ).map((th) => (
              <button
                key={th.id}
                type="button"
                onClick={() =>
                  void SentinelNative.updateCoachAdvancedControls({ chatTheme: th.id })
                    .then((next) => {
                      onStateUpdated(next);
                      setFeedback({ ok: true, text: `Thème chat : ${th.label} ✓` });
                    })
                    .catch((err) => setFeedback({ ok: false, text: err instanceof Error ? err.message : 'Erreur.' }))
                }
                className={`rounded-xl border py-1.5 text-[10.5px] font-semibold ${
                  (state.chatTheme || 'clean') === th.id
                    ? 'border-slate-900 bg-slate-900 text-white sc-solid-white dark:border-white dark:bg-white dark:text-slate-900'
                    : 'border-slate-200 bg-slate-50 text-slate-600 dark:border-white/10 dark:bg-white/[0.04] dark:text-slate-300'
                }`}
              >
                {th.label}
              </button>
            ))}
          </div>
        </div>
      </div>

      {/* V41 Deep Long-Term Psychological Memory Viewer */}
      {((state.longMemories && state.longMemories.length > 0) || state.weakestHour != null) && (
        <div className="sc-card p-4 space-y-2.5">
          <div className="flex items-center justify-between">
            <div className="flex items-center gap-2">
              <Brain className="h-4 w-4 text-violet-600" />
              <span className="text-xs font-bold text-slate-900 dark:text-white">
                Mémoire psychologique ({state.longMemories?.length || 0})
              </span>
            </div>
            {state.weakestHour != null && (
              <span className="rounded-full bg-rose-50 px-2 py-0.5 text-[10px] font-bold text-rose-700 dark:bg-rose-500/15 dark:text-rose-300">
                Heure fragile : {state.weakestHour}h
              </span>
            )}
          </div>
          <div className="max-h-44 space-y-1.5 overflow-y-auto pr-1">
            {(state.longMemories || []).slice(0, 12).map((m) => (
              <div
                key={m.id}
                className="flex items-start justify-between gap-2 rounded-xl bg-slate-50 px-3 py-2 text-[11px] dark:bg-white/[0.04]"
              >
                <div className="min-w-0">
                  <span className="mr-1.5 rounded bg-violet-100 px-1.5 py-0.5 text-[9.5px] font-bold uppercase text-violet-700 dark:bg-violet-500/20 dark:text-violet-300">
                    {m.category}
                  </span>
                  <span className="text-slate-700 dark:text-slate-200">{m.fact}</span>
                </div>
                <button
                  type="button"
                  onClick={() => void SentinelNative.deleteCoachLongMemory({ id: m.id }).then(onStateUpdated)}
                  className="shrink-0 text-slate-400 hover:text-rose-500"
                  aria-label="Oublier ce souvenir"
                >
                  <Trash2 className="h-3.5 w-3.5" />
                </button>
              </div>
            ))}
          </div>
        </div>
      )}

      <div className="sc-card p-4 space-y-3">
        <div className="flex items-center justify-between">
          <div className="flex items-center gap-2">
            <Cpu className="h-4 w-4 text-blue-600" />
            <span className="text-xs font-bold text-slate-900 dark:text-white">
              Moteur IA & Clés API gratuites
            </span>
          </div>
          <span className="rounded-full bg-slate-100 px-2.5 py-0.5 text-[10.5px] font-semibold text-slate-600 dark:bg-white/10 dark:text-slate-300">
            {state.apiCallsToday} req/j · {state.lastEngineUsed}
          </span>
        </div>

        {(state.geminiCooldownSec > 0 || state.groqCooldownSec > 0) && (
          <p className="rounded-xl bg-amber-50 px-3 py-1.5 text-[11px] font-medium text-amber-800 dark:bg-amber-500/15 dark:text-amber-200">
            Quota temporairement plein — relais auto actif (
            {state.geminiCooldownSec > 0 ? `Gemini reprise ~${Math.ceil(state.geminiCooldownSec / 60)}m` : ''}
            {state.geminiCooldownSec > 0 && state.groqCooldownSec > 0 ? ' · ' : ''}
            {state.groqCooldownSec > 0 ? `Groq reprise ~${Math.ceil(state.groqCooldownSec / 60)}m` : ''}
            ).
          </p>
        )}

        <div className="grid grid-cols-4 gap-1.5">
          {(['auto', 'gemini', 'groq', 'offline'] as const).map((m) => (
            <button
              key={m}
              type="button"
              onClick={() => setProvider(m)}
              className={`rounded-xl border py-1.5 text-[11px] font-semibold ${
                provider === m
                  ? 'border-slate-900 bg-slate-900 text-white sc-solid-white dark:border-white dark:bg-white dark:text-slate-900'
                  : 'border-slate-200 bg-slate-50 text-slate-600 dark:border-white/10 dark:bg-white/[0.04] dark:text-slate-300'
              }`}
            >
              {m === 'auto' ? 'Auto' : m === 'offline' ? 'Local' : m === 'gemini' ? 'Gemini' : 'Groq'}
            </button>
          ))}
        </div>

        <div className="space-y-2">
          <div className="flex items-center justify-between text-[11px]">
            <span className="font-semibold text-slate-600 dark:text-slate-300">Google Gemini</span>
            <span className={state.hasGeminiKey ? 'text-emerald-600 font-semibold' : 'text-slate-400'}>
              {state.hasGeminiKey ? 'Clé enregistrée ✓' : 'Non configurée'}
            </span>
          </div>
          <div className="flex gap-2">
            <input
              type="password"
              value={geminiInput}
              onChange={(e) => setGeminiInput(e.target.value)}
              placeholder={state.hasGeminiKey ? '•••••••• (laisser vide pour garder)' : 'AIzaSy...'}
              className="min-w-0 flex-1 rounded-xl border border-slate-200 bg-slate-50 px-3 py-2 text-xs font-mono text-slate-900 dark:border-white/10 dark:bg-white/[0.04] dark:text-white"
            />
            <button
              type="button"
              disabled={testingKey !== null}
              onClick={() => void handleTestKey('gemini')}
              className="shrink-0 rounded-xl border border-slate-200 px-3 py-2 text-xs font-semibold text-slate-700 dark:border-white/15 dark:text-white"
            >
              {testingKey === 'gemini' ? '...' : 'Tester'}
            </button>
          </div>

          <div className="flex items-center justify-between pt-1 text-[11px]">
            <span className="font-semibold text-slate-600 dark:text-slate-300">Groq (secours)</span>
            <span className={state.hasGroqKey ? 'text-emerald-600 font-semibold' : 'text-slate-400'}>
              {state.hasGroqKey ? 'Clé enregistrée ✓' : 'Optionnelle'}
            </span>
          </div>
          <div className="flex gap-2">
            <input
              type="password"
              value={groqInput}
              onChange={(e) => setGroqInput(e.target.value)}
              placeholder={state.hasGroqKey ? '•••••••• (laisser vide pour garder)' : 'gsk_...'}
              className="min-w-0 flex-1 rounded-xl border border-slate-200 bg-slate-50 px-3 py-2 text-xs font-mono text-slate-900 dark:border-white/10 dark:bg-white/[0.04] dark:text-white"
            />
            <button
              type="button"
              disabled={testingKey !== null}
              onClick={() => void handleTestKey('groq')}
              className="shrink-0 rounded-xl border border-slate-200 px-3 py-2 text-xs font-semibold text-slate-700 dark:border-white/15 dark:text-white"
            >
              {testingKey === 'groq' ? '...' : 'Tester'}
            </button>
          </div>
        </div>

        <button
          type="button"
          disabled={savingKeys}
          onClick={() => void handleSaveApiConfig()}
          className="inline-flex w-full items-center justify-center gap-1.5 rounded-xl bg-slate-900 py-2.5 text-xs font-bold text-white sc-solid-white disabled:opacity-50 dark:bg-blue-600"
        >
          <KeyRound className="h-3.5 w-3.5" />
          {savingKeys ? 'Enregistrement...' : 'Enregistrer la configuration IA'}
        </button>
      </div>

      {/* Memories She Keeps */}
      {state.memories.length > 0 && (
        <div className="sc-card p-4 space-y-2">
          <div className="flex items-center gap-2">
            <Brain className="h-4 w-4 text-indigo-500" />
            <span className="text-xs font-bold text-slate-900 dark:text-white">
              Ce que {state.coachName} retient de toi
            </span>
          </div>
          <ul className="space-y-1.5 text-xs text-slate-600 dark:text-slate-300">
            {state.memories.slice(0, 6).map((m, idx) => (
              <li key={idx} className="rounded-lg bg-slate-50 px-2.5 py-1.5 dark:bg-white/[0.04]">
                {m}
              </li>
            ))}
          </ul>
        </div>
      )}

      {/* V42 Non-Destructive Emergency PIN Pause (Preserves 100% of Config & Memory!) + Optional Factory Reset */}
      <div className="sc-card p-4 space-y-3">
        <div className="flex items-center gap-2 text-amber-600 dark:text-amber-400">
          <ShieldAlert className="h-4 w-4" />
          <span className="text-xs font-bold">Pause d’urgence (configuration & mémoire conservées)</span>
        </div>
        <p className="text-[11px] leading-relaxed text-slate-500 dark:text-slate-400">
          {periodExpired
            ? 'Ta période d’engagement est terminée. Tu peux mettre en pause librement.'
            : 'Saisis ton code PIN pour déverrouiller immédiatement tout le téléphone et restituer la quarantaine, SANS effacer ta config, ton Conseil ni leur mémoire.'}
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
