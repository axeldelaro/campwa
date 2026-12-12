import React, { useState } from 'react';
import {
  Activity,
  AlarmClock,
  BellOff,
  CheckCircle2,
  Clock,
  Droplets,
  Eye,
  Footprints,
  Globe,
  Lock,
  MessageSquare,
  Monitor,
  Moon,
  PauseCircle,
  PenLine,
  Plus,
  Scissors,
  ScrollText,
  Shield,
  Smartphone,
  Sparkles,
  Sun,
  Timer,
  Unlock,
  Volume2,
  VolumeX,
  Wind,
  X,
} from 'lucide-react';
import { SentinelNative } from '../../native/sentinelPlugin';
import type { CoachState } from '../../types/coach';

interface CoachControlsTabProps {
  state: CoachState;
  onNegotiateApp: (appName: string) => void;
  onStateUpdated?: (next: CoachState) => void;
}

const CAT_LABELS: Record<string, string> = {
  social: 'Réseaux sociaux',
  video: 'Vidéo & Streaming',
  games: 'Jeux',
  browsers: 'Navigateurs',
  shopping: 'Shopping',
};

function fmtClock(min: number): string {
  const h = Math.floor(min / 60) % 24;
  const m = min % 60;
  return `${h.toString().padStart(2, '0')}:${m.toString().padStart(2, '0')}`;
}

export const CoachControlsTab: React.FC<CoachControlsTabProps> = ({
  state,
  onNegotiateApp,
  onStateUpdated,
}) => {
  const [ritualBusy, setRitualBusy] = useState<string | null>(null);
  const [kwInput, setKwInput] = useState('');
  const [showNotifList, setShowNotifList] = useState(false);
  const now = Date.now();
  const maxUsage = Math.max(15, ...(state.topUsageToday || []).map((u) => u.usedMinutes));

  const patchAdvanced = async (patch: Parameters<typeof SentinelNative.updateCoachAdvancedControls>[0]) => {
    try {
      const next = await SentinelNative.updateCoachAdvancedControls(patch);
      onStateUpdated?.(next);
    } catch {
      // ignore
    }
  };

  const patchV42 = async (patch: Parameters<typeof SentinelNative.updateCoachV42Settings>[0]) => {
    try {
      const next = await SentinelNative.updateCoachV42Settings(patch);
      onStateUpdated?.(next);
    } catch {
      // ignore
    }
  };

  const patchV43 = async (patch: Parameters<typeof SentinelNative.updateCoachV43Controls>[0]) => {
    try {
      const next = await SentinelNative.updateCoachV43Controls(patch);
      onStateUpdated?.(next);
    } catch {
      // ignore
    }
  };

  const patchV44 = async (patch: Parameters<typeof SentinelNative.updateCoachLiveTakeoverSettings>[0]) => {
    try {
      const next = await SentinelNative.updateCoachLiveTakeoverSettings(patch);
      onStateUpdated?.(next);
    } catch {
      // ignore
    }
  };

  const [takeoverNotice, setTakeoverNotice] = useState<string | null>(null);

  const validateRitual = async (kind: 'morning' | 'focus' | 'evening') => {
    setRitualBusy(kind);
    try {
      const next = await SentinelNative.completeCoachRitual({ kind });
      onStateUpdated?.(next);
    } catch {
      // ignore if already validated
    } finally {
      setRitualBusy(null);
    }
  };

  return (
    <div className="mx-auto max-w-md space-y-4 px-4 pb-24 pt-[max(1rem,env(safe-area-inset-top))]">
      <div>
        <p className="text-[11px] font-semibold uppercase tracking-wider text-slate-500 dark:text-slate-400">
          Règles appliquées en direct
        </p>
        <h1 className="text-lg font-bold text-slate-900 dark:text-white">
          Contrôle de {state.coachName}
        </h1>
      </div>

      {/* Live 7-Day Average & Proactive Telemetry KPIs */}
      <div className="grid grid-cols-3 gap-2">
        <div className="sc-card p-3">
          <div className="flex items-center gap-1 text-[10.5px] font-semibold text-slate-500 dark:text-slate-400">
            <Activity className="h-3 w-3 text-blue-600" />
            <span>Aujourd’hui</span>
          </div>
          <p className="mt-1 text-base font-extrabold sc-tabular text-slate-900 dark:text-white">
            {state.todayTotalMinutes >= 60
              ? `${Math.floor(state.todayTotalMinutes / 60)}h${(state.todayTotalMinutes % 60).toString().padStart(2, '0')}`
              : `${state.todayTotalMinutes}m`}
          </p>
          <p
            className={`mt-0.5 text-[10px] font-bold sc-tabular ${
              state.deltaVsAvgPct >= 20
                ? 'text-rose-600 dark:text-rose-400'
                : state.deltaVsAvgPct <= -10
                  ? 'text-emerald-600 dark:text-emerald-400'
                  : 'text-slate-400'
            }`}
          >
            {state.avg7DayMinutes > 0
              ? `${state.deltaVsAvgPct >= 0 ? '+' : ''}${state.deltaVsAvgPct}% vs 7j`
              : 'Suivi actif'}
          </p>
        </div>

        <div className="sc-card p-3">
          <div className="flex items-center gap-1 text-[10.5px] font-semibold text-slate-500 dark:text-slate-400">
            <Timer className="h-3 w-3 text-indigo-500" />
            <span>Moy. 7 jours</span>
          </div>
          <p className="mt-1 text-base font-extrabold sc-tabular text-slate-900 dark:text-white">
            {state.avg7DayMinutes >= 60
              ? `${Math.floor(state.avg7DayMinutes / 60)}h${(state.avg7DayMinutes % 60).toString().padStart(2, '0')}`
              : `${state.avg7DayMinutes}m`}
          </p>
          <p className="mt-0.5 text-[10px] text-slate-400">
            Max {state.continuousSessionLimitMin}m / session
          </p>
        </div>

        <div className="sc-card p-3">
          <div className="flex items-center gap-1 text-[10.5px] font-semibold text-slate-500 dark:text-slate-400">
            <Smartphone className="h-3 w-3 text-amber-500" />
            <span>Ouvertures</span>
          </div>
          <p className="mt-1 text-base font-extrabold sc-tabular text-slate-900 dark:text-white">
            {state.pickupsToday}
            {state.dailyPickupLimit > 0 && (
              <span className="text-xs font-medium text-slate-400">/{state.dailyPickupLimit}</span>
            )}
          </p>
          <p className="mt-0.5 text-[10px] text-slate-400">
            {state.reelsSwipesToday} vidéos courtes
          </p>
        </div>
      </div>

      {/* Daily Rituals Checklist */}
      <div className="sc-card p-4 space-y-2.5">
        <div className="flex items-center justify-between">
          <div className="flex items-center gap-2 text-xs font-bold text-slate-900 dark:text-white">
            <Sparkles className="h-4 w-4 text-amber-500" />
            <span>Rituels du jour (+25 XP · +20 {state.currencyLabel})</span>
          </div>
          {state.escalationLevelToday > 0 && (
            <span className="rounded-full bg-rose-50 px-2 py-0.5 text-[10px] font-bold text-rose-700 dark:bg-rose-500/15 dark:text-rose-300">
              Alerte niv. {state.escalationLevelToday}/4
            </span>
          )}
        </div>
        <div className="grid grid-cols-3 gap-2">
          {[
            { kind: 'morning' as const, label: 'Matin propre', done: Boolean(state.ritualMorningDone) },
            { kind: 'focus' as const, label: 'Bloc Focus', done: Boolean(state.ritualFocusDone) },
            { kind: 'evening' as const, label: 'Coupure soir', done: Boolean(state.ritualEveningDone) },
          ].map((rit) => (
            <button
              key={rit.kind}
              type="button"
              disabled={rit.done || ritualBusy === rit.kind}
              onClick={() => void validateRitual(rit.kind)}
              className={`flex flex-col items-center justify-center gap-1 rounded-xl border px-2 py-2.5 text-center transition ${
                rit.done
                  ? 'border-emerald-200 bg-emerald-50/80 text-emerald-700 dark:border-emerald-500/30 dark:bg-emerald-500/15 dark:text-emerald-300'
                  : 'border-slate-200 bg-slate-50 text-slate-700 active:scale-95 dark:border-white/10 dark:bg-white/[0.04] dark:text-slate-200'
              }`}
            >
              <CheckCircle2 className={`h-4 w-4 ${rit.done ? 'text-emerald-600' : 'text-slate-300 dark:text-slate-600'}`} />
              <span className="text-[10.5px] font-bold leading-tight">{rit.label}</span>
              <span className="text-[9.5px] opacity-75">{rit.done ? 'Validé ✓' : 'Valider'}</span>
            </button>
          ))}
        </div>
      </div>

      {/* V44 Live Screen Takeover ("TeamViewer IA" + Gemini Vision + Animated Cursor + Ghost Typing) */}
      <div className="sc-card p-4 space-y-3 border border-rose-200/80 dark:border-rose-500/25">
        <div className="flex items-center justify-between gap-2">
          <div className="flex items-center gap-2 text-xs font-bold text-slate-900 dark:text-white">
            <Monitor className="h-4 w-4 text-rose-600" />
            <span>Prise en Main Live (TeamViewer IA)</span>
          </div>
          <button
            type="button"
            onClick={() => void patchV44({ liveTakeoverEnabled: !(state.liveTakeoverEnabled ?? true) })}
            className={`shrink-0 rounded-full px-2.5 py-1 text-[10.5px] font-bold ${
              (state.liveTakeoverEnabled ?? true)
                ? 'bg-rose-600 text-white sc-solid-white'
                : 'bg-slate-200 text-slate-600 dark:bg-white/10 dark:text-slate-300'
            }`}
          >
            {(state.liveTakeoverEnabled ?? true) ? 'Actif' : 'OFF'}
          </button>
        </div>

        <p className="text-[11px] leading-relaxed text-slate-500 dark:text-slate-400">
          Le Conseil gèle tes touches, fait apparaître un <strong>curseur animé</strong>, regarde ton écran (Vision Gemini + UI), scrolle, ferme les distractions ou <strong>écrit en direct</strong> dans tes Notes / sur l’écran.
        </p>

        {(state.liveTakeoverEnabled ?? true) && (
          <div className="space-y-2.5">
            <div className="grid grid-cols-2 gap-1.5">
              <button
                type="button"
                onClick={() => void patchV44({ liveTakeoverProactive: !(state.liveTakeoverProactive ?? true) })}
                className={`rounded-xl border px-2.5 py-2 text-[11px] font-semibold text-left ${
                  (state.liveTakeoverProactive ?? true)
                    ? 'border-rose-500/40 bg-rose-50 text-rose-800 dark:bg-rose-500/15 dark:text-rose-200'
                    : 'border-slate-200 bg-slate-50 text-slate-500 dark:border-white/10 dark:bg-white/[0.04] dark:text-slate-400'
                }`}
              >
                ⚡ Proactive : {(state.liveTakeoverProactive ?? true) ? 'ON' : 'OFF'}
              </button>
              <button
                type="button"
                onClick={() => void patchV44({ liveTakeoverVisionEnabled: !(state.liveTakeoverVisionEnabled ?? true) })}
                className={`rounded-xl border px-2.5 py-2 text-[11px] font-semibold text-left ${
                  (state.liveTakeoverVisionEnabled ?? true)
                    ? 'border-indigo-500/40 bg-indigo-50 text-indigo-800 dark:bg-indigo-500/15 dark:text-indigo-200'
                    : 'border-slate-200 bg-slate-50 text-slate-500 dark:border-white/10 dark:bg-white/[0.04] dark:text-slate-400'
                }`}
              >
                👁 Vision écran : {(state.liveTakeoverVisionEnabled ?? true) ? 'ON' : 'OFF'}
              </button>
              <button
                type="button"
                onClick={() => void patchV44({ liveTakeoverAllowTyping: !(state.liveTakeoverAllowTyping ?? true) })}
                className={`rounded-xl border px-2.5 py-2 text-[11px] font-semibold text-left ${
                  (state.liveTakeoverAllowTyping ?? true)
                    ? 'border-emerald-500/40 bg-emerald-50 text-emerald-800 dark:bg-emerald-500/15 dark:text-emerald-200'
                    : 'border-slate-200 bg-slate-50 text-slate-500 dark:border-white/10 dark:bg-white/[0.04] dark:text-slate-400'
                }`}
              >
                ✍️ Frappe live : {(state.liveTakeoverAllowTyping ?? true) ? 'ON' : 'OFF'}
              </button>
              <button
                type="button"
                onClick={() => void patchV44({ liveTakeoverVoiceEnabled: !state.liveTakeoverVoiceEnabled })}
                className={`rounded-xl border px-2.5 py-2 text-[11px] font-semibold text-left ${
                  state.liveTakeoverVoiceEnabled
                    ? 'border-amber-500/40 bg-amber-50 text-amber-800 dark:bg-amber-500/15 dark:text-amber-200'
                    : 'border-slate-200 bg-slate-50 text-slate-500 dark:border-white/10 dark:bg-white/[0.04] dark:text-slate-400'
                }`}
              >
                🔊 Voix live : {state.liveTakeoverVoiceEnabled ? 'ON' : 'OFF'}
              </button>
            </div>

            <div className="space-y-1">
              <p className="text-[10.5px] font-semibold text-slate-500 dark:text-slate-400">
                Fréquence proactive ({state.liveTakeoverCountToday || 0}× aujourd’hui)
              </p>
              <div className="grid grid-cols-3 gap-1.5">
                {[
                  { id: 1, label: 'Discret (~55m)' },
                  { id: 2, label: 'Actif (~25m)' },
                  { id: 3, label: 'Intense (~12m)' },
                ].map((f) => (
                  <button
                    key={f.id}
                    type="button"
                    onClick={() => void patchV44({ liveTakeoverFrequency: f.id })}
                    className={`rounded-xl border py-1.5 text-[10.5px] font-bold ${
                      (state.liveTakeoverFrequency || 2) === f.id
                        ? 'border-rose-600 bg-rose-600 text-white sc-solid-white'
                        : 'border-slate-200 bg-slate-50 text-slate-600 dark:border-white/10 dark:bg-white/[0.04] dark:text-slate-300'
                    }`}
                  >
                    {f.label}
                  </button>
                ))}
              </div>
            </div>

            <div className="grid grid-cols-2 gap-2 pt-0.5">
              <button
                type="button"
                onClick={async () => {
                  setTakeoverNotice('Prise en main dans 2s — tu peux changer d’appli ou regarder ici…');
                  try {
                    const next = await SentinelNative.triggerCoachLiveTakeoverNow({ mode: 'free_pilot', delaySec: 2 });
                    onStateUpdated?.(next);
                  } catch (e: unknown) {
                    setTakeoverNotice(e instanceof Error ? e.message : 'Service d’accessibilité requis.');
                  }
                }}
                className="flex items-center justify-center gap-1.5 rounded-xl bg-slate-900 py-2.5 text-[11px] font-bold text-white sc-solid-white dark:bg-rose-600"
              >
                <Eye className="h-3.5 w-3.5" />
                <span>Piloter mon écran</span>
              </button>
              <button
                type="button"
                onClick={async () => {
                  setTakeoverNotice('Elle prend la main pour écrire ses consignes…');
                  try {
                    const next = await SentinelNative.triggerCoachLiveTakeoverNow({ mode: 'write_note', delaySec: 1 });
                    onStateUpdated?.(next);
                  } catch (e: unknown) {
                    setTakeoverNotice(e instanceof Error ? e.message : 'Service d’accessibilité requis.');
                  }
                }}
                className="flex items-center justify-center gap-1.5 rounded-xl border border-indigo-200 bg-indigo-50 py-2.5 text-[11px] font-bold text-indigo-800 dark:border-indigo-500/30 dark:bg-indigo-500/15 dark:text-indigo-200"
              >
                <PenLine className="h-3.5 w-3.5" />
                <span>Écrire note live</span>
              </button>
            </div>

            {state.liveTakeoverRunning && (
              <button
                type="button"
                onClick={() => void SentinelNative.abortCoachLiveTakeoverNow().then((n) => onStateUpdated?.(n)).catch(() => {})}
                className="w-full rounded-xl bg-rose-600 py-2 text-xs font-bold text-white sc-solid-white"
              >
                ✕ Reprendre la main immédiatement
              </button>
            )}

            {takeoverNotice && (
              <p className="text-[11px] font-medium text-rose-600 dark:text-rose-300">{takeoverNotice}</p>
            )}

            {state.lastLiveTakeoverSummary && (
              <div className="rounded-xl bg-slate-50 px-3 py-2 text-[11px] text-slate-600 dark:bg-white/[0.04] dark:text-slate-300">
                <span className="font-bold text-slate-800 dark:text-slate-100">Dernière intervention : </span>
                {state.lastLiveTakeoverSummary}
              </div>
            )}

            <p className="text-[10px] leading-snug text-slate-400 dark:text-slate-500">
              🛡 Liste rouge blindée en dur : aucune capture ni clic dans banques, SMS/WhatsApp, mails, mots de passe, Play Store ou Paramètres. Bouton « ✕ Reprendre » toujours actif.
            </p>
          </div>
        )}
      </div>

      {/* V41 Surgical In-App Anti-Dopamine & Search Keyword Guard */}
      <div className="sc-card p-4 space-y-3">
        <div className="flex items-center justify-between">
          <div className="flex items-center gap-2 text-xs font-bold text-slate-900 dark:text-white">
            <Scissors className="h-4 w-4 text-rose-500" />
            <span>Anti-dopamine chirurgical (dans l’appli)</span>
          </div>
          {(state.surgicalKillsToday || 0) > 0 && (
            <span className="rounded-full bg-rose-50 px-2 py-0.5 text-[10px] font-bold text-rose-700 dark:bg-rose-500/15 dark:text-rose-300">
              {state.surgicalKillsToday} coupé(s)
            </span>
          )}
        </div>
        <p className="text-[11px] text-slate-500 dark:text-slate-400">
          Ferme instantanément les flux courts sans bloquer le reste (vidéos longues YouTube & DM Insta restent ouverts).
        </p>
        <div className="grid grid-cols-3 gap-1.5">
          {[
            { key: 'blockYoutubeShorts' as const, label: 'YT Shorts', val: Boolean(state.blockYoutubeShorts) },
            { key: 'blockInstagramReels' as const, label: 'Insta Reels', val: Boolean(state.blockInstagramReels) },
            { key: 'blockSnapSpotlight' as const, label: 'Spotlight', val: Boolean(state.blockSnapSpotlight) },
          ].map((item) => (
            <button
              key={item.key}
              type="button"
              onClick={() => void patchAdvanced({ [item.key]: !item.val })}
              className={`rounded-xl border py-2 text-[11px] font-bold transition ${
                item.val
                  ? 'border-rose-600 bg-rose-600 text-white sc-solid-white'
                  : 'border-slate-200 bg-slate-50 text-slate-600 dark:border-white/10 dark:bg-white/[0.04] dark:text-slate-300'
              }`}
            >
              {item.val ? '✓ ' : ''}
              {item.label}
            </button>
          ))}
        </div>

        <div className="pt-1 space-y-1.5">
          <div className="flex gap-1.5">
            <input
              type="text"
              value={kwInput}
              onChange={(e) => setKwInput(e.target.value)}
              placeholder="Ajouter un mot-clé bloqué (navigateurs & YT)..."
              className="min-w-0 flex-1 rounded-xl border border-slate-200 bg-slate-50 px-3 py-1.5 text-xs text-slate-900 outline-none dark:border-white/10 dark:bg-white/[0.04] dark:text-white"
            />
            <button
              type="button"
              onClick={() => {
                const clean = kwInput.trim().toLowerCase();
                if (clean.length < 3) return;
                const next = Array.from(new Set([...(state.coachBlockedKeywords || []), clean]));
                setKwInput('');
                void patchAdvanced({ coachBlockedKeywords: next });
              }}
              className="flex h-8 w-8 shrink-0 items-center justify-center rounded-xl bg-slate-900 text-white sc-solid-white dark:bg-blue-600"
              aria-label="Ajouter mot-clé"
            >
              <Plus className="h-4 w-4" />
            </button>
          </div>
          {(state.coachBlockedKeywords || []).length > 0 && (
            <div className="flex flex-wrap gap-1.5">
              {(state.coachBlockedKeywords || []).map((kw) => (
                <span
                  key={kw}
                  className="inline-flex items-center gap-1 rounded-full bg-slate-100 px-2.5 py-0.5 text-[11px] font-semibold text-slate-700 dark:bg-white/10 dark:text-slate-200"
                >
                  {kw}
                  <button
                    type="button"
                    onClick={() =>
                      void patchAdvanced({
                        coachBlockedKeywords: (state.coachBlockedKeywords || []).filter((w) => w !== kw),
                      })
                    }
                    className="text-slate-400 hover:text-rose-500"
                  >
                    <X className="h-3 w-3" />
                  </button>
                </span>
              ))}
            </div>
          )}
        </div>
      </div>

      {/* V41 Notification Shield + Deferred Digest */}
      <div className="sc-card p-4 space-y-2.5">
        <div className="flex items-center justify-between gap-2">
          <div className="flex items-center gap-2 text-xs font-bold text-slate-900 dark:text-white">
            <BellOff className="h-4 w-4 text-indigo-500" />
            <span>Bouclier Anti-Notifications</span>
          </div>
          {state.notifShieldConnected ? (
            <button
              type="button"
              onClick={() => void patchAdvanced({ notifShieldEnabled: !state.notifShieldEnabled })}
              className={`rounded-full px-2.5 py-0.5 text-[10.5px] font-bold ${
                state.notifShieldEnabled
                  ? 'bg-emerald-50 text-emerald-700 dark:bg-emerald-500/15 dark:text-emerald-300'
                  : 'bg-slate-100 text-slate-500 dark:bg-white/10 dark:text-slate-400'
              }`}
            >
              {state.notifShieldEnabled ? 'Actif' : 'En pause'}
            </button>
          ) : (
            <button
              type="button"
              onClick={() => void SentinelNative.requestNotificationShieldPermission()}
              className="rounded-full bg-amber-600 px-2.5 py-0.5 text-[10.5px] font-bold text-white sc-solid-white"
            >
              Activer l’accès
            </button>
          )}
        </div>
        <p className="text-[11px] text-slate-500 dark:text-slate-400">
          Met en sourdine les notifications des applis bloquées pendant Focus / Couvre-feu / Contrats et les regroupe ici.
        </p>
        {(state.shieldedNotifs || []).length > 0 && (
          <div className="space-y-2">
            <div className="flex items-center justify-between">
              <button
                type="button"
                onClick={() => {
                  setShowNotifList((v) => !v);
                  if (!showNotifList && (state.shieldedUndeliveredCount || 0) > 0) {
                    void SentinelNative.deliverCoachNotifDigest().then((n) => onStateUpdated?.(n)).catch(() => {});
                  }
                }}
                className="text-xs font-bold text-indigo-600 dark:text-indigo-400"
              >
                {showNotifList
                  ? 'Masquer le digest'
                  : `Voir le digest (${state.shieldedNotifs!.length} interceptée(s))`}
              </button>
              <button
                type="button"
                onClick={() =>
                  void SentinelNative.clearCoachShieldedNotifs().then((n) => onStateUpdated?.(n)).catch(() => {})
                }
                className="text-[11px] font-semibold text-slate-400"
              >
                Vider
              </button>
            </div>
            {showNotifList && (
              <div className="max-h-44 space-y-1.5 overflow-y-auto pr-1">
                {state.shieldedNotifs!.slice(0, 15).map((n) => (
                  <div key={n.id} className="rounded-xl bg-slate-50 px-3 py-2 text-[11px] dark:bg-white/[0.04]">
                    <p className="font-bold text-slate-800 dark:text-slate-100">
                      {n.appName} · {n.title}
                    </p>
                    <p className="truncate text-slate-500 dark:text-slate-400">{n.text}</p>
                  </div>
                ))}
              </div>
            )}
          </div>
        )}
      </div>

      {/* V41 Real-Life Anchors: Hardware Pedometer, Anti-Snooze Morning Routine & Procrastination Micro-Tax */}
      <div className="sc-card p-4 space-y-3">
        <div className="flex items-center justify-between">
          <div className="flex items-center gap-2 text-xs font-bold text-slate-900 dark:text-white">
            <Footprints className="h-4 w-4 text-emerald-600" />
            <span>Activité & Routine réelle</span>
          </div>
          <span className="text-xs font-bold sc-tabular text-emerald-600 dark:text-emerald-400">
            {state.stepsToday || 0} / {state.dailyStepGoal || 6000} pas
          </span>
        </div>
        <div className="h-1.5 w-full overflow-hidden rounded-full bg-slate-100 dark:bg-white/[0.08]">
          <div
            className="h-full rounded-full bg-emerald-500 transition-all"
            style={{
              width: `${Math.min(100, Math.round(((state.stepsToday || 0) / Math.max(1, state.dailyStepGoal || 6000)) * 100))}%`,
            }}
          />
        </div>
        <div className="grid grid-cols-2 gap-2">
          <button
            type="button"
            onClick={() => void patchAdvanced({ morningRoutineEnabled: !state.morningRoutineEnabled })}
            className={`flex items-center justify-center gap-1.5 rounded-xl border px-2.5 py-2 text-[11px] font-semibold ${
              state.morningRoutineEnabled
                ? 'border-amber-500 bg-amber-50 text-amber-800 dark:border-amber-500/40 dark:bg-amber-500/15 dark:text-amber-200'
                : 'border-slate-200 bg-slate-50 text-slate-600 dark:border-white/10 dark:bg-white/[0.04] dark:text-slate-300'
            }`}
          >
            <Sun className="h-3.5 w-3.5" />
            <span>Anti-Snooze {state.morningRoutineEnabled ? 'ON' : 'OFF'}</span>
          </button>
          <button
            type="button"
            onClick={() => void patchAdvanced({ procrastinationTaxEnabled: !state.procrastinationTaxEnabled })}
            className={`flex items-center justify-center gap-1.5 rounded-xl border px-2.5 py-2 text-[11px] font-semibold ${
              state.procrastinationTaxEnabled
                ? 'border-rose-500 bg-rose-50 text-rose-700 dark:border-rose-500/40 dark:bg-rose-500/15 dark:text-rose-200'
                : 'border-slate-200 bg-slate-50 text-slate-600 dark:border-white/10 dark:bg-white/[0.04] dark:text-slate-300'
            }`}
          >
            <span>Micro-taxe {state.procrastinationTaxEnabled ? 'ON' : 'OFF'}</span>
          </button>
        </div>
        {state.morningRoutinePending && (
          <button
            type="button"
            onClick={() =>
              void SentinelNative.completeMorningRoutineNow().then((n) => onStateUpdated?.(n)).catch(() => {})
            }
            className="w-full rounded-xl bg-amber-500 py-2 text-xs font-bold text-white sc-solid-white"
          >
            ☀️ Valider mon lever maintenant (+20 XP)
          </button>
        )}
      </div>

      {/* V42 Reversible Local Media Quarantine Vault (Chosen by the AI Council) */}
      <div className="sc-card p-4 space-y-3">
        <div className="flex items-center justify-between">
          <div className="flex items-center gap-2 text-xs font-bold text-slate-900 dark:text-white">
            <Lock className="h-4 w-4 text-violet-600" />
            <span>Quarantaine Médias IA (100 % réversible)</span>
          </div>
          <span className="rounded-full bg-violet-50 px-2 py-0.5 text-[10.5px] font-bold text-violet-700 dark:bg-violet-500/15 dark:text-violet-300">
            {(state.quarantinedMedia || []).length} au coffre
          </span>
        </div>
        <p className="text-[11px] text-slate-500 dark:text-slate-400">
          Les IA peuvent déplacer temporairement des photos/vidéos dans un coffre caché <code>.nomedia</code>. Zéro suppression : restitution auto à la fin du délai ou par PIN.
        </p>
        {(state.quarantinedMedia || []).length > 0 && (
          <div className="max-h-32 space-y-1.5 overflow-y-auto pr-1">
            {state.quarantinedMedia!.slice(0, 8).map((qm) => (
              <div key={qm.id} className="flex items-center justify-between rounded-xl bg-slate-50 px-3 py-1.5 text-[11px] dark:bg-white/[0.04]">
                <span className="truncate font-semibold text-slate-800 dark:text-slate-200">
                  {qm.mediaType === 'video' ? '🎬' : '🖼'} {qm.fileName}
                </span>
                <span className="shrink-0 text-[10px] font-bold text-violet-600 dark:text-violet-400">
                  {Math.max(1, Math.ceil((qm.releaseAt - now) / 3_600_000))}h rest.
                </span>
              </div>
            ))}
          </div>
        )}
        <div className="grid grid-cols-2 gap-2">
          <button
            type="button"
            onClick={() =>
              void SentinelNative.quarantineCoachMediaNow({ count: 2, durationHours: 12 })
                .then((n) => onStateUpdated?.(n))
                .catch(() => {})
            }
            className="rounded-xl bg-slate-900 py-2 text-[11px] font-bold text-white sc-solid-white dark:bg-violet-600"
          >
            📦 Quarantaine (2 · 12h)
          </button>
          <button
            type="button"
            disabled={(state.quarantinedMedia || []).length === 0}
            onClick={() =>
              void SentinelNative.releaseCoachQuarantinedMedia()
                .then((n) => onStateUpdated?.(n))
                .catch(() => {})
            }
            className="rounded-xl border border-slate-200 bg-slate-50 py-2 text-[11px] font-bold text-slate-700 disabled:opacity-40 dark:border-white/15 dark:bg-white/[0.06] dark:text-white"
          >
            📂 Tout restituer
          </button>
        </div>
      </div>

      {/* V42 Anti-Dopamine Tint (#8), Night Motion (#9), Heatmap Shield (#11) & Restored Native Controls */}
      <div className="sc-card p-4 space-y-3">
        <div className="flex items-center gap-2 text-xs font-bold text-slate-900 dark:text-white">
          <Shield className="h-4 w-4 text-blue-600" />
          <span>Protections avancées & Modes stricts</span>
        </div>

        <div className="space-y-1.5">
          <p className="text-[11px] font-semibold text-slate-600 dark:text-slate-300">
            Filtre écran Anti-Dopamine (laisse passer 100 % des touches)
          </p>
          <div className="grid grid-cols-3 gap-1.5">
            {(
              [
                { id: 'off', label: 'Désactivé' },
                { id: 'dim_gray', label: 'Voile Gris' },
                { id: 'amber_night', label: 'Ambre Nuit' },
              ] as const
            ).map((opt) => (
              <button
                key={opt.id}
                type="button"
                onClick={() => void patchV42({ screenTintMode: opt.id })}
                className={`rounded-xl border py-1.5 text-[11px] font-semibold ${
                  (state.screenTintMode || 'off') === opt.id
                    ? 'border-slate-900 bg-slate-900 text-white sc-solid-white dark:border-white dark:bg-white dark:text-slate-900'
                    : 'border-slate-200 bg-slate-50 text-slate-600 dark:border-white/10 dark:bg-white/[0.04] dark:text-slate-300'
                }`}
              >
                {opt.label}
              </button>
            ))}
          </div>
        </div>

        <div className="grid grid-cols-2 gap-1.5">
          {[
            { key: 'nightMotionGuardEnabled' as const, label: '🌙 Garde Nuit', val: Boolean(state.nightMotionGuardEnabled ?? true) },
            { key: 'heatmapAutoShieldEnabled' as const, label: '📊 Bouclier Heatmap', val: Boolean(state.heatmapAutoShieldEnabled ?? true) },
            { key: 'quickSettingsGuardEnabled' as const, label: '🛡 Volet Raccourcis', val: Boolean(state.quickSettingsGuardEnabled) },
            { key: 'quarantineNewApps' as const, label: '📥 Quarantaine Applis', val: Boolean(state.quarantineNewApps) },
            { key: 'incognitoBlockEnabled' as const, label: '🕵️ Anti-Incognito', val: Boolean(state.incognitoBlockEnabled ?? true) },
            { key: 'screenTintAutoEnabled' as const, label: '🎨 Voile Auto 22h30', val: Boolean(state.screenTintAutoEnabled ?? true) },
          ].map((sw) => (
            <button
              key={sw.key}
              type="button"
              onClick={() => void patchV42({ [sw.key]: !sw.val })}
              className={`rounded-xl border px-2.5 py-2 text-[11px] font-semibold text-left ${
                sw.val
                  ? 'border-blue-600 bg-blue-50 text-blue-800 dark:border-blue-500/40 dark:bg-blue-500/15 dark:text-blue-200'
                  : 'border-slate-200 bg-slate-50 text-slate-500 dark:border-white/10 dark:bg-white/[0.04] dark:text-slate-400'
              }`}
            >
              {sw.label} · {sw.val ? 'ON' : 'OFF'}
            </button>
          ))}
        </div>

        <div className="border-t border-slate-100 pt-2.5 space-y-1.5 dark:border-white/[0.06]">
          <p className="text-[11px] font-semibold text-slate-600 dark:text-slate-300">
            Déclencheurs rapides (anciens modes restaurés)
          </p>
          <div className="grid grid-cols-3 gap-1.5">
            <button
              type="button"
              onClick={() => void patchV42({ startExamModeMin: 60 })}
              className="rounded-xl border border-indigo-200 bg-indigo-50 py-2 text-[10.5px] font-bold text-indigo-800 dark:border-indigo-500/30 dark:bg-indigo-500/15 dark:text-indigo-200"
            >
              🎓 Examen 1h
            </button>
            <button
              type="button"
              onClick={() => void patchV42({ freezeScreenSec: 30 })}
              className="rounded-xl border border-cyan-200 bg-cyan-50 py-2 text-[10.5px] font-bold text-cyan-800 dark:border-cyan-500/30 dark:bg-cyan-500/15 dark:text-cyan-200"
            >
              🧊 Figer 30s
            </button>
            <button
              type="button"
              onClick={() => void patchV42({ startNuclearDetoxHours: 2 })}
              className="rounded-xl border border-rose-200 bg-rose-50 py-2 text-[10.5px] font-bold text-rose-700 dark:border-rose-500/30 dark:bg-rose-500/15 dark:text-rose-200"
            >
              ☢️ Détox 2h
            </button>
          </div>
        </div>
      </div>

      {/* V43 Suite: #3 Sedentary, #7 Scroll Quota, #12 Drip-Feed, #14 Volume Cap + #15 Kill Media, #17 Friction Gate, #18 Pickup Quota */}
      <div className="sc-card p-4 space-y-3.5">
        <div className="flex items-center justify-between">
          <div className="flex items-center gap-2 text-xs font-bold text-slate-900 dark:text-white">
            <Shield className="h-4 w-4 text-rose-600" />
            <span>Contrôles chirurgicaux & anti-réflexes</span>
          </div>
          <span className="rounded-full bg-rose-50 px-2 py-0.5 text-[10px] font-bold text-rose-700 dark:bg-rose-500/15 dark:text-rose-300">
            Pilotés par le Conseil
          </span>
        </div>

        {/* #7 Universal Feed Scroll / Swipe Quota (in addition to Shorts/Reels blocker) */}
        <div className="rounded-xl border border-slate-100 bg-slate-50/70 p-3 space-y-2 dark:border-white/[0.06] dark:bg-white/[0.03]">
          <div className="flex items-center justify-between gap-2">
            <div className="min-w-0">
              <p className="text-xs font-bold text-slate-900 dark:text-white">
                📜 Quota de Swipes universel
              </p>
              <p className="text-[10.5px] text-slate-500 dark:text-slate-400">
                En plus du bloqueur Reels/Shorts : compte tes scrolls sur Insta, TikTok, X, Reddit, YT… ({state.scrollSwipesToday || 0} auj.)
              </p>
            </div>
            <button
              type="button"
              onClick={() => void patchV43({ scrollQuotaEnabled: !state.scrollQuotaEnabled })}
              className={`shrink-0 rounded-full px-2.5 py-1 text-[10.5px] font-bold ${
                state.scrollQuotaEnabled
                  ? 'bg-rose-600 text-white sc-solid-white'
                  : 'bg-slate-200 text-slate-600 dark:bg-white/10 dark:text-slate-300'
              }`}
            >
              {state.scrollQuotaEnabled ? 'ON' : 'OFF'}
            </button>
          </div>
          {state.scrollQuotaEnabled && (
            <div className="grid grid-cols-3 gap-1.5">
              {[15, 25, 40].map((lim) => (
                <button
                  key={lim}
                  type="button"
                  onClick={() => void patchV43({ scrollQuotaLimit: lim })}
                  className={`rounded-lg border py-1 text-[10.5px] font-bold ${
                    (state.scrollQuotaLimit || 25) === lim
                      ? 'border-rose-600 bg-rose-600 text-white sc-solid-white'
                      : 'border-slate-200 bg-white text-slate-600 dark:border-white/10 dark:bg-white/[0.05] dark:text-slate-300'
                  }`}
                >
                  {lim} swipes
                </button>
              ))}
            </div>
          )}
        </div>

        {/* #12 Drip-Feed Mode ("Compte-gouttes") */}
        <div className="rounded-xl border border-slate-100 bg-slate-50/70 p-3 space-y-2 dark:border-white/[0.06] dark:bg-white/[0.03]">
          <div className="flex items-center justify-between gap-2">
            <div className="min-w-0">
              <div className="flex items-center gap-1.5 text-xs font-bold text-slate-900 dark:text-white">
                <Droplets className="h-3.5 w-3.5 text-sky-500" />
                <span>Mode Compte-gouttes</span>
              </div>
              <p className="text-[10.5px] text-slate-500 dark:text-slate-400">
                {state.dripFeedEnabled
                  ? `${state.dripSliceMin || 5} min max / ${Math.round((state.dripIntervalMin || 120) / 60)}h · ${Math.ceil((state.dripRemainingSec || 0) / 60)} min rest. sur cette tranche`
                  : 'Distribue ton accès par petites tranches (ex. 5 min toutes les 2h).'}
              </p>
            </div>
            <button
              type="button"
              onClick={() => void patchV43({ dripFeedEnabled: !state.dripFeedEnabled })}
              className={`shrink-0 rounded-full px-2.5 py-1 text-[10.5px] font-bold ${
                state.dripFeedEnabled
                  ? 'bg-sky-600 text-white sc-solid-white'
                  : 'bg-slate-200 text-slate-600 dark:bg-white/10 dark:text-slate-300'
              }`}
            >
              {state.dripFeedEnabled ? 'ON' : 'OFF'}
            </button>
          </div>
          {state.dripFeedEnabled && (
            <div className="grid grid-cols-3 gap-1.5">
              {[
                { s: 5, i: 120, lbl: '5m / 2h' },
                { s: 5, i: 60, lbl: '5m / 1h' },
                { s: 10, i: 120, lbl: '10m / 2h' },
              ].map((p) => (
                <button
                  key={p.lbl}
                  type="button"
                  onClick={() => void patchV43({ dripSliceMin: p.s, dripIntervalMin: p.i })}
                  className={`rounded-lg border py-1 text-[10.5px] font-bold ${
                    (state.dripSliceMin || 5) === p.s && (state.dripIntervalMin || 120) === p.i
                      ? 'border-sky-600 bg-sky-600 text-white sc-solid-white'
                      : 'border-slate-200 bg-white text-slate-600 dark:border-white/10 dark:bg-white/[0.05] dark:text-slate-300'
                  }`}
                >
                  {p.lbl}
                </button>
              ))}
            </div>
          )}
        </div>

        {/* #14 Persistent Audio Volume Cap + #15 Kill Media Playback */}
        <div className="rounded-xl border border-slate-100 bg-slate-50/70 p-3 space-y-2.5 dark:border-white/[0.06] dark:bg-white/[0.03]">
          <div className="flex items-center justify-between gap-2">
            <div className="min-w-0">
              <div className="flex items-center gap-1.5 text-xs font-bold text-slate-900 dark:text-white">
                {(state.volumeCapPct ?? 25) === 0 && state.volumeCapEnabled ? (
                  <VolumeX className="h-3.5 w-3.5 text-rose-500" />
                ) : (
                  <Volume2 className="h-3.5 w-3.5 text-indigo-500" />
                )}
                <span>Plafond Volume & Coupure Média</span>
              </div>
              <p className="text-[10.5px] text-slate-500 dark:text-slate-400">
                {state.volumeCapEnabled
                  ? `Volume bloqué à ${state.volumeCapPct ?? 25} % (${state.volumeCapOnlyDistractions !== false ? 'distractions' : 'global'})`
                  : 'Bride ou coupe le son média en continu + pause instantanée de la lecture.'}
              </p>
            </div>
            <button
              type="button"
              onClick={() => void patchV43({ volumeCapEnabled: !state.volumeCapEnabled })}
              className={`shrink-0 rounded-full px-2.5 py-1 text-[10.5px] font-bold ${
                state.volumeCapEnabled
                  ? 'bg-indigo-600 text-white sc-solid-white'
                  : 'bg-slate-200 text-slate-600 dark:bg-white/10 dark:text-slate-300'
              }`}
            >
              {state.volumeCapEnabled ? 'ON' : 'OFF'}
            </button>
          </div>
          {state.volumeCapEnabled && (
            <div className="space-y-1.5">
              <div className="grid grid-cols-4 gap-1.5">
                {[
                  { pct: 0, lbl: 'Mute 0%' },
                  { pct: 15, lbl: '15 %' },
                  { pct: 25, lbl: '25 %' },
                  { pct: 40, lbl: '40 %' },
                ].map((opt) => (
                  <button
                    key={opt.pct}
                    type="button"
                    onClick={() => void patchV43({ volumeCapPct: opt.pct })}
                    className={`rounded-lg border py-1 text-[10.5px] font-bold ${
                      (state.volumeCapPct ?? 25) === opt.pct
                        ? 'border-indigo-600 bg-indigo-600 text-white sc-solid-white'
                        : 'border-slate-200 bg-white text-slate-600 dark:border-white/10 dark:bg-white/[0.05] dark:text-slate-300'
                    }`}
                  >
                    {opt.lbl}
                  </button>
                ))}
              </div>
              <button
                type="button"
                onClick={() => void patchV43({ volumeCapOnlyDistractions: !(state.volumeCapOnlyDistractions !== false) })}
                className="w-full rounded-lg border border-slate-200 bg-white px-2.5 py-1 text-[10.5px] font-semibold text-slate-600 dark:border-white/10 dark:bg-white/[0.05] dark:text-slate-300"
              >
                Portée : {state.volumeCapOnlyDistractions !== false ? 'Distractions uniquement' : 'Tout l’appareil'}
              </button>
            </div>
          )}
          <div className="grid grid-cols-2 gap-1.5">
            <button
              type="button"
              onClick={() =>
                void SentinelNative.killCoachMediaNow()
                  .then((n) => onStateUpdated?.(n))
                  .catch(() => {})
              }
              className="flex items-center justify-center gap-1.5 rounded-xl bg-slate-900 py-2 text-[11px] font-bold text-white sc-solid-white dark:bg-indigo-600"
            >
              <PauseCircle className="h-3.5 w-3.5" />
              <span>Couper lecture</span>
            </button>
            <button
              type="button"
              onClick={() => void patchV43({ autoKillMediaOnOrder: !(state.autoKillMediaOnOrder !== false) })}
              className={`rounded-xl border py-2 text-[10.5px] font-semibold ${
                state.autoKillMediaOnOrder !== false
                  ? 'border-indigo-500/40 bg-indigo-50 text-indigo-700 dark:bg-indigo-500/15 dark:text-indigo-200'
                  : 'border-slate-200 bg-white text-slate-500 dark:border-white/10 dark:bg-white/[0.05] dark:text-slate-400'
              }`}
            >
              Auto sur ordre : {state.autoKillMediaOnOrder !== false ? 'ON' : 'OFF'}
            </button>
          </div>
        </div>

        {/* #17 Mindful Friction Gate (10-30s Breathing & Justification) */}
        <div className="rounded-xl border border-slate-100 bg-slate-50/70 p-3 space-y-2 dark:border-white/[0.06] dark:bg-white/[0.03]">
          <div className="flex items-center justify-between gap-2">
            <div className="min-w-0">
              <div className="flex items-center gap-1.5 text-xs font-bold text-slate-900 dark:text-white">
                <Wind className="h-3.5 w-3.5 text-emerald-500" />
                <span>Sas de Friction ({state.frictionGateSec || 15}s)</span>
                {(state.frictionResistedToday || 0) > 0 && (
                  <span className="rounded-full bg-emerald-100 px-1.5 py-0.5 text-[9.5px] font-bold text-emerald-700 dark:bg-emerald-500/20 dark:text-emerald-300">
                    {state.frictionResistedToday} résisté(s)
                  </span>
                )}
              </div>
              <p className="text-[10.5px] text-slate-500 dark:text-slate-400">
                Pause respiration + justification courte au Conseil avant d’ouvrir une distraction.
              </p>
            </div>
            <button
              type="button"
              onClick={() => void patchV43({ frictionGateEnabled: !state.frictionGateEnabled })}
              className={`shrink-0 rounded-full px-2.5 py-1 text-[10.5px] font-bold ${
                state.frictionGateEnabled
                  ? 'bg-emerald-600 text-white sc-solid-white'
                  : 'bg-slate-200 text-slate-600 dark:bg-white/10 dark:text-slate-300'
              }`}
            >
              {state.frictionGateEnabled ? 'ON' : 'OFF'}
            </button>
          </div>
          {state.frictionGateEnabled && (
            <div className="grid grid-cols-4 gap-1.5">
              {[10, 15, 20, 30].map((sec) => (
                <button
                  key={sec}
                  type="button"
                  onClick={() => void patchV43({ frictionGateSec: sec })}
                  className={`rounded-lg border py-1 text-[10.5px] font-bold ${
                    (state.frictionGateSec || 15) === sec
                      ? 'border-emerald-600 bg-emerald-600 text-white sc-solid-white'
                      : 'border-slate-200 bg-white text-slate-600 dark:border-white/10 dark:bg-white/[0.05] dark:text-slate-300'
                  }`}
                >
                  {sec}s
                </button>
              ))}
            </div>
          )}
        </div>

        {/* #18 Hourly & Daily Pickup Quota + Automatic Cooldown */}
        <div className="rounded-xl border border-slate-100 bg-slate-50/70 p-3 space-y-2 dark:border-white/[0.06] dark:bg-white/[0.03]">
          <div className="flex items-center justify-between gap-2">
            <div className="min-w-0">
              <div className="flex items-center gap-1.5 text-xs font-bold text-slate-900 dark:text-white">
                <Smartphone className="h-3.5 w-3.5 text-amber-500" />
                <span>Quota Déverrouillages ({state.pickupsThisHour || 0}/{state.maxPickupsPerHour || 8}/h)</span>
              </div>
              <p className="text-[10.5px] text-slate-500 dark:text-slate-400">
                {(state.pickupCooldownUntilMs || 0) > now
                  ? `Cooldown actif : ${Math.max(1, Math.ceil(((state.pickupCooldownUntilMs || 0) - now) / 60_000))} min restantes.`
                  : `Cooldown auto de ${state.pickupCooldownMin || 10} min si tu déverrouilles trop souvent.`}
              </p>
            </div>
            <button
              type="button"
              onClick={() => void patchV43({ pickupGuardEnabled: !state.pickupGuardEnabled })}
              className={`shrink-0 rounded-full px-2.5 py-1 text-[10.5px] font-bold ${
                state.pickupGuardEnabled
                  ? 'bg-amber-600 text-white sc-solid-white'
                  : 'bg-slate-200 text-slate-600 dark:bg-white/10 dark:text-slate-300'
              }`}
            >
              {state.pickupGuardEnabled ? 'ON' : 'OFF'}
            </button>
          </div>
          {state.pickupGuardEnabled && (
            <div className="grid grid-cols-3 gap-1.5">
              {[6, 8, 12].map((hrLim) => (
                <button
                  key={hrLim}
                  type="button"
                  onClick={() => void patchV43({ maxPickupsPerHour: hrLim })}
                  className={`rounded-lg border py-1 text-[10.5px] font-bold ${
                    (state.maxPickupsPerHour || 8) === hrLim
                      ? 'border-amber-600 bg-amber-600 text-white sc-solid-white'
                      : 'border-slate-200 bg-white text-slate-600 dark:border-white/10 dark:bg-white/[0.05] dark:text-slate-300'
                  }`}
                >
                  Max {hrLim}/h
                </button>
              ))}
            </div>
          )}
        </div>

        {/* #3 Anti-Sedentary Guard ("Bouge pour débloquer") */}
        <div className="rounded-xl border border-slate-100 bg-slate-50/70 p-3 space-y-2 dark:border-white/[0.06] dark:bg-white/[0.03]">
          <div className="flex items-center justify-between gap-2">
            <div className="min-w-0">
              <div className="flex items-center gap-1.5 text-xs font-bold text-slate-900 dark:text-white">
                <Footprints className="h-3.5 w-3.5 text-teal-600" />
                <span>Anti-Sédentarité (« Bouge pour débloquer »)</span>
              </div>
              <p className="text-[10.5px] text-slate-500 dark:text-slate-400">
                {state.sedentaryLockActive
                  ? `Verrou actif : ${state.sedentaryStepsDone || 0} / ${state.sedentaryRequiredSteps || 150} pas effectués.`
                  : `Après ${state.sedentaryScreenMin || 60} min d’écran sans marcher → ${state.sedentaryRequiredSteps || 150} pas requis.`}
              </p>
            </div>
            <button
              type="button"
              onClick={() => void patchV43({ sedentaryGuardEnabled: !state.sedentaryGuardEnabled })}
              className={`shrink-0 rounded-full px-2.5 py-1 text-[10.5px] font-bold ${
                state.sedentaryGuardEnabled
                  ? 'bg-teal-600 text-white sc-solid-white'
                  : 'bg-slate-200 text-slate-600 dark:bg-white/10 dark:text-slate-300'
              }`}
            >
              {state.sedentaryGuardEnabled ? 'ON' : 'OFF'}
            </button>
          </div>
          {state.sedentaryLockActive && (
            <div className="h-2 w-full overflow-hidden rounded-full bg-teal-100 dark:bg-teal-950">
              <div
                className="h-full rounded-full bg-teal-500 transition-all"
                style={{
                  width: `${Math.min(100, Math.round(((state.sedentaryStepsDone || 0) / Math.max(1, state.sedentaryRequiredSteps || 150)) * 100))}%`,
                }}
              />
            </div>
          )}
          <div className="grid grid-cols-3 gap-1.5">
            {[100, 150, 250].map((st) => (
              <button
                key={st}
                type="button"
                onClick={() => void patchV43({ sedentaryRequiredSteps: st })}
                className={`rounded-lg border py-1 text-[10.5px] font-bold ${
                  (state.sedentaryRequiredSteps || 150) === st
                    ? 'border-teal-600 bg-teal-600 text-white sc-solid-white'
                    : 'border-slate-200 bg-white text-slate-600 dark:border-white/10 dark:bg-white/[0.05] dark:text-slate-300'
                }`}
              >
                {st} pas
              </button>
            ))}
          </div>
          {!state.sedentaryLockActive && (
            <button
              type="button"
              onClick={() => void patchV43({ triggerSedentaryBreakSteps: state.sedentaryRequiredSteps || 150 })}
              className="w-full rounded-xl border border-teal-200 bg-teal-50 py-1.5 text-[11px] font-bold text-teal-800 dark:border-teal-500/30 dark:bg-teal-500/15 dark:text-teal-200"
            >
              🚶 Imposer une pause marche maintenant ({state.sedentaryRequiredSteps || 150} pas)
            </button>
          )}
        </div>
      </div>

      {/* Imposed House Rules & Scheduled Check-ins */}
      {((state.rules && state.rules.length > 0) || (state.upcomingPings && state.upcomingPings.length > 0)) && (
        <div className="sc-card p-4 space-y-2.5">
          {state.rules && state.rules.length > 0 && (
            <div className="space-y-1.5">
              <div className="flex items-center gap-2 text-xs font-bold text-slate-900 dark:text-white">
                <ScrollText className="h-4 w-4 text-rose-500" />
                <span>Règles imposées par {state.coachName}</span>
              </div>
              <ul className="space-y-1">
                {state.rules.map((r) => (
                  <li
                    key={r.id}
                    className="rounded-xl bg-slate-50 px-3 py-2 text-xs font-medium text-slate-800 dark:bg-white/[0.04] dark:text-slate-200"
                  >
                    • {r.text}
                  </li>
                ))}
              </ul>
            </div>
          )}

          {state.upcomingPings && state.upcomingPings.length > 0 && (
            <div className="border-t border-slate-100 pt-2.5 dark:border-white/[0.06]">
              <div className="mb-1.5 flex items-center gap-1.5 text-[11px] font-bold text-amber-700 dark:text-amber-300">
                <AlarmClock className="h-3.5 w-3.5" />
                <span>Prochaine vérification programmée</span>
              </div>
              {state.upcomingPings.slice(0, 2).map((p) => (
                <p key={p.id} className="text-[11px] text-slate-500 dark:text-slate-400">
                  Dans {Math.max(1, Math.ceil((p.triggerAt - now) / 60_000))} min — {p.promptText}
                </p>
              ))}
            </div>
          )}
        </div>
      )}

      {/* Active Paid Passes */}
      {state.activePasses.length > 0 && (
        <div className="rounded-2xl border border-emerald-200 bg-emerald-50/70 p-4 space-y-2.5 dark:border-emerald-500/25 dark:bg-emerald-500/10">
          <div className="flex items-center gap-2 text-xs font-bold text-emerald-800 dark:text-emerald-300">
            <Unlock className="h-4 w-4" />
            <span>Pass actifs en cours</span>
          </div>
          {state.activePasses.map((p) => {
            const remMin = Math.max(1, Math.ceil((p.expiresAt - now) / 60_000));
            return (
              <div
                key={p.id}
                className="flex items-center justify-between rounded-xl bg-white/90 px-3 py-2 text-xs dark:bg-black/25"
              >
                <span className="font-semibold text-slate-900 dark:text-white">{p.targetName}</span>
                <span className="font-bold sc-tabular text-emerald-700 dark:text-emerald-300">
                  {remMin} min restantes
                </span>
              </div>
            );
          })}
        </div>
      )}

      {/* Active Locks & Categories */}
      <div className="sc-card p-4 space-y-3">
        <div className="flex items-center justify-between">
          <div className="flex items-center gap-2">
            <Lock className="h-4 w-4 text-rose-500" />
            <span className="text-xs font-bold text-slate-900 dark:text-white">
              Applis & catégories verrouillées
            </span>
          </div>
          <span className="text-[11px] font-semibold text-slate-400">
            {state.blockedAttemptsToday} essai(s) bloqué(s)
          </span>
        </div>

        {state.blockedCategories.length > 0 && (
          <div className="flex flex-wrap gap-1.5">
            {state.blockedCategories.map((c) => (
              <button
                key={c}
                type="button"
                onClick={() => onNegotiateApp(CAT_LABELS[c] || c)}
                className="inline-flex items-center gap-1 rounded-full border border-rose-200 bg-rose-50 px-2.5 py-1 text-[11px] font-semibold text-rose-700 dark:border-rose-500/30 dark:bg-rose-500/15 dark:text-rose-300"
              >
                <Lock className="h-3 w-3" />
                {CAT_LABELS[c] || c}
              </button>
            ))}
          </div>
        )}

        {state.activeLocks.length === 0 && state.blockedCategories.length === 0 ? (
          <p className="text-xs text-slate-500 dark:text-slate-400">
            Aucun verrouillage d’application actif actuellement.
          </p>
        ) : (
          <div className="divide-y divide-slate-100 dark:divide-white/[0.06]">
            {state.activeLocks.map((lock) => (
              <div key={lock.packageName} className="flex items-center justify-between gap-2 py-2.5">
                <div className="min-w-0">
                  <p className="truncate text-xs font-semibold text-slate-900 dark:text-white">
                    {lock.appName}
                  </p>
                  <p className="text-[11px] text-slate-400">
                    Verrouillée par {state.coachName}
                  </p>
                </div>
                <button
                  type="button"
                  onClick={() => onNegotiateApp(lock.appName)}
                  className="inline-flex shrink-0 items-center gap-1 rounded-xl bg-slate-900 px-3 py-1.5 text-[11px] font-semibold text-white sc-solid-white dark:bg-blue-600"
                >
                  <MessageSquare className="h-3 w-3" />
                  Négocier
                </button>
              </div>
            ))}
          </div>
        )}
      </div>

      {/* Quotas, Schedules & Night Curfew */}
      <div className="sc-card p-4 space-y-3">
        <div className="flex items-center gap-2">
          <Clock className="h-4 w-4 text-indigo-500" />
          <span className="text-xs font-bold text-slate-900 dark:text-white">
            Quotas & plannings actifs
          </span>
        </div>

        <div className="space-y-2 text-xs">
          {state.globalDailyLimitMinutes > 0 && (
            <div className="flex items-center justify-between rounded-xl bg-slate-50 px-3 py-2 dark:bg-white/[0.04]">
              <span className="text-slate-600 dark:text-slate-300">Plafond écran quotidien</span>
              <span className="font-bold sc-tabular text-slate-900 dark:text-white">
                {state.globalDailyLimitMinutes} min/j
              </span>
            </div>
          )}

          {state.curfewEnabled && (
            <div className="flex items-center justify-between rounded-xl bg-indigo-50/80 px-3 py-2 text-indigo-800 dark:bg-indigo-500/15 dark:text-indigo-200">
              <span className="inline-flex items-center gap-1.5 font-semibold">
                <Moon className="h-3.5 w-3.5" /> Mode Nuit
              </span>
              <span className="font-bold sc-tabular">
                {fmtClock(state.curfewStartMin)} – {fmtClock(state.curfewEndMin)}
              </span>
            </div>
          )}

          {state.appQuotas.map((q) => (
            <div
              key={q.packageName}
              className="flex items-center justify-between rounded-xl bg-slate-50 px-3 py-2 dark:bg-white/[0.04]"
            >
              <span className="truncate font-medium text-slate-800 dark:text-slate-200">{q.appName}</span>
              <span className="shrink-0 font-bold sc-tabular text-slate-900 dark:text-white">
                {q.usedMinutes} / {q.dailyLimitMinutes} min
              </span>
            </div>
          ))}

          {state.schedules.map((s) => (
            <div
              key={s.id}
              className="flex items-center justify-between rounded-xl bg-slate-50 px-3 py-2 dark:bg-white/[0.04]"
            >
              <span className="truncate font-medium text-slate-800 dark:text-slate-200">{s.name}</span>
              <span className="shrink-0 font-bold sc-tabular text-slate-600 dark:text-slate-300">
                {fmtClock(s.startMin)} – {fmtClock(s.endMin)}
              </span>
            </div>
          ))}

          {state.globalDailyLimitMinutes === 0 &&
            !state.curfewEnabled &&
            state.appQuotas.length === 0 &&
            state.schedules.length === 0 && (
              <p className="text-slate-500 dark:text-slate-400">
                Aucun planning horaire figé — {state.coachName} adapte les règles en temps réel dans le chat.
              </p>
            )}
        </div>
      </div>

      {/* DNS Web Firewall */}
      <div className="sc-card p-4 space-y-2.5">
        <div className="flex items-center justify-between">
          <div className="flex items-center gap-2">
            <Globe className="h-4 w-4 text-blue-600" />
            <span className="text-xs font-bold text-slate-900 dark:text-white">Pare-feu Web DNS</span>
          </div>
          <span
            className={`rounded-full px-2 py-0.5 text-[10.5px] font-bold ${
              state.dnsVpnEnabled
                ? 'bg-emerald-50 text-emerald-700 dark:bg-emerald-500/15 dark:text-emerald-300'
                : 'bg-slate-100 text-slate-500 dark:bg-white/10 dark:text-slate-400'
            }`}
          >
            {state.dnsVpnEnabled ? 'Actif' : 'Inactif'}
          </span>
        </div>
        <div className="flex flex-wrap gap-1.5">
          {state.dnsCategories.map((c) => (
            <span
              key={c}
              className="rounded-full bg-blue-50 px-2.5 py-0.5 text-[11px] font-semibold text-blue-700 dark:bg-blue-500/15 dark:text-blue-300"
            >
              {c}
            </span>
          ))}
          {state.dnsBlacklist.map((d) => (
            <span
              key={d}
              className="rounded-full bg-rose-50 px-2.5 py-0.5 text-[11px] font-semibold text-rose-700 dark:bg-rose-500/15 dark:text-rose-300"
            >
              {d}
            </span>
          ))}
          {state.dnsCategories.length === 0 && state.dnsBlacklist.length === 0 && (
            <span className="text-xs text-slate-400">Aucun site ou catégorie DNS bloqué.</span>
          )}
        </div>
      </div>

      {/* Today's Screen Time */}
      <div className="sc-card p-4 space-y-3">
        <div className="flex items-center gap-2">
          <Timer className="h-4 w-4 text-slate-700 dark:text-slate-200" />
          <span className="text-xs font-bold text-slate-900 dark:text-white">
            Temps d’écran aujourd’hui
          </span>
        </div>
        {state.topUsageToday.length === 0 ? (
          <p className="text-xs text-slate-400">Aucune donnée d’utilisation relevée pour le moment.</p>
        ) : (
          <div className="space-y-2.5">
            {state.topUsageToday.slice(0, 8).map((u) => (
              <div key={u.packageName} className="space-y-1">
                <div className="flex items-center justify-between text-xs">
                  <span className="truncate font-medium text-slate-800 dark:text-slate-200">{u.appName}</span>
                  <span className="shrink-0 font-bold sc-tabular text-slate-600 dark:text-slate-300">
                    {u.usedMinutes} min
                  </span>
                </div>
                <div className="h-1.5 w-full overflow-hidden rounded-full bg-slate-100 dark:bg-white/[0.06]">
                  <div
                    className="h-full rounded-full bg-slate-900 dark:bg-blue-500"
                    style={{ width: `${Math.min(100, Math.round((u.usedMinutes / maxUsage) * 100))}%` }}
                  />
                </div>
              </div>
            ))}
          </div>
        )}
      </div>

      <p className="flex items-center justify-center gap-1.5 text-center text-[11px] text-slate-400">
        <Shield className="h-3.5 w-3.5" />
        Les règles ne se désactivent pas ici : négocie avec {state.coachName} dans Messages.
      </p>
    </div>
  );
};
