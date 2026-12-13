import React, { useState } from 'react';
import {
  Activity,
  AlarmClock,
  BellOff,
  CheckCircle2,
  Clock,
  Droplets,
  Footprints,
  Globe,
  Lock,
  MessageSquare,
  Monitor,
  Moon,
  Scissors,
  ScrollText,
  Shield,
  Smartphone,
  Sparkles,
  Timer,
  Unlock,
  Volume2,
  VolumeX,
  Wind,
} from 'lucide-react';
import { SentinelNative } from '../../native/sentinelPlugin';
import type { CoachState } from '../../types/coach';

interface CoachControlsTabProps {
  state: CoachState;
  onNegotiateApp: (appName: string) => void;
  onStateUpdated?: (next: CoachState) => void;
  onRefreshPortal?: () => void;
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
  onRefreshPortal,
}) => {
  const [ritualBusy, setRitualBusy] = useState<string | null>(null);
  const [ritualNotice, setRitualNotice] = useState<string | null>(null);
  const [showNotifList, setShowNotifList] = useState(false);
  const now = Date.now();
  const maxUsage = Math.max(15, ...(state.topUsageToday || []).map((u) => u.usedMinutes));

  const validateRitual = async (kind: 'morning' | 'focus' | 'evening') => {
    setRitualBusy(kind);
    setRitualNotice(null);
    try {
      const next = await SentinelNative.completeCoachRitual({ kind });
      onStateUpdated?.(next);
      setRitualNotice('Rituel validé (+25 XP · +20 cr) ✓');
    } catch (err) {
      setRitualNotice(err instanceof Error ? err.message : 'Rituel déjà validé.');
    } finally {
      setRitualBusy(null);
    }
  };

  const activeShieldRows = [
    {
      icon: Timer,
      color: 'text-rose-500',
      title: 'Directeur IA Temps Réel · Anti-Spam',
      detail: `${state.lastDirectorMove || 'Analyse comportementale 3s active'}${state.liveWatchedAppName ? ` · vu : ${state.liveWatchedAppName}` : ''}`,
      active: state.liveWatchdogActive !== false,
    },
    {
      icon: Monitor,
      color: 'text-rose-500',
      title: 'Prise en Main Live (TeamViewer IA)',
      detail: `Vision + frappe + voix en direct (${state.liveTakeoverCountToday || 0}× auj.)`,
      active: state.liveTakeoverEnabled !== false,
    },
    {
      icon: Scissors,
      color: 'text-rose-500',
      title: 'Anti-dopamine Shorts / Reels / Spotlight',
      detail: `${state.surgicalKillsToday || 0} flux court(s) coupé(s) · 12 vidéos max → 12 min pause`,
      active: Boolean(state.blockYoutubeShorts || state.blockInstagramReels || state.blockSnapSpotlight),
    },
    {
      icon: ScrollText,
      color: 'text-pink-500',
      title: 'Quota de Swipes universel',
      detail: `Max ${state.scrollQuotaLimit || 25} swipes · pause ${state.scrollQuotaCooldownMin || 10}m après grâce (${state.scrollSwipesToday || 0} auj.)`,
      active: state.scrollQuotaEnabled !== false,
    },
    {
      icon: Droplets,
      color: 'text-sky-500',
      title: 'Mode Compte-gouttes (Drip-Feed)',
      detail: `${state.dripSliceMin || 12} min / ${state.dripIntervalMin || 60}m sur applis ciblées · ${Math.ceil((state.dripRemainingSec || 0) / 60)} min rest.`,
      active: state.dripFeedEnabled !== false,
    },
    {
      icon: (state.volumeCapPct ?? 40) === 0 ? VolumeX : Volume2,
      color: 'text-indigo-500',
      title: 'Sabotage Volume & Voile Gris',
      detail:
        (state.volumeCapPct ?? 40) === 0
          ? 'Mute 0 % + écran grisé anti-dopamine sur distractions'
          : `Plafonné à ${state.volumeCapPct ?? 40} % + voile gris progressif`,
      active: state.volumeCapEnabled !== false,
    },
    {
      icon: Wind,
      color: 'text-emerald-500',
      title: 'Sas de Friction personnalisé IA',
      detail: `${state.frictionGateSec || 8}s · adapté à la tolérance (${state.frictionResistedToday || 0} résisté(s) auj.)`,
      active: state.frictionGateEnabled !== false,
    },
    {
      icon: Smartphone,
      color: 'text-amber-500',
      title: 'Quota Déverrouillages (Pickups)',
      detail:
        (state.pickupCooldownUntilMs || 0) > now
          ? `Cooldown actif (${Math.max(1, Math.ceil(((state.pickupCooldownUntilMs || 0) - now) / 60_000))} min rest.)`
          : `${state.pickupsThisHour || 0}/${state.maxPickupsPerHour || 14} cette heure · pause ${state.pickupCooldownMin || 8}m`,
      active: state.pickupGuardEnabled !== false,
    },
    {
      icon: Footprints,
      color: 'text-teal-500',
      title: 'Anti-Sédentarité (« Bouge pour débloquer »)',
      detail: state.sedentaryLockActive
        ? `Verrou actif : ${state.sedentaryStepsDone || 0}/${state.sedentaryRequiredSteps || 120} pas`
        : `${state.sedentaryScreenMin || 45} min sans marcher → ${state.sedentaryRequiredSteps || 120} pas requis`,
      active: state.sedentaryGuardEnabled !== false,
    },
    {
      icon: Shield,
      color: 'text-blue-500',
      title: 'Désactivation 0 ms · Quotas · Pièges · Nuit',
      detail: `Filtre : ${state.screenTintMode || 'auto'} · Nuit 23h30–07h · ${(state.armedTrapsCount || 0) > 0 ? 'Test actif 👀' : 'Suivi humain'} · Applis utiles préservées`,
      active: true,
    },
  ];

  const learnedProfiles = state.appProfiles || [];
  const tempDisabledApps = learnedProfiles.filter((p) => p.disabledUntilMs > now);

  return (
    <div className="mx-auto max-w-md space-y-4 px-4 pb-24 pt-[max(1rem,env(safe-area-inset-top))]">
      {/* Header */}
      <div className="flex items-center justify-between gap-2">
        <div>
          <p className="text-[11px] font-semibold uppercase tracking-wider text-rose-600 dark:text-rose-400">
            Contrôle total verrouillé
          </p>
          <h1 className="text-lg font-bold text-slate-900 dark:text-white">
            Cadre imposé par {state.coachName}
          </h1>
        </div>
        <button
          type="button"
          onClick={() => onNegotiateApp('mes réglages de contrôle')}
          className="inline-flex items-center gap-1.5 rounded-xl bg-slate-900 px-3 py-2 text-[11px] font-bold text-white sc-solid-white dark:bg-rose-600"
        >
          <MessageSquare className="h-3.5 w-3.5" />
          Négocier
        </button>
      </div>

      {/* Zero User Override Notice */}
      <div className="rounded-2xl border border-rose-200 bg-rose-50/80 p-3.5 text-[11.5px] leading-relaxed text-rose-900 dark:border-rose-500/30 dark:bg-rose-500/10 dark:text-rose-200">
        <div className="flex items-center gap-1.5 font-bold">
          <Lock className="h-3.5 w-3.5 shrink-0" />
          <span>Lecture seule — aucun bouton d’arrêt manuel</span>
        </div>
        <p className="mt-1 opacity-85">
          Tous les boucliers sont activés et ajustés exclusivement par le Conseil IA. Pour assouplir une règle ou lever une sanction, négocie dans le chat (seul ton code PIN d’urgence dans Profil permet de mettre en pause).
        </p>
      </div>

      {/* V52 Read-Only Human Control Climate Card */}
      {state.restrictionClimate && (() => {
        const c = state.restrictionClimate;
        const stanceCls =
          c.stance === 'relaxed'
            ? 'bg-emerald-100 text-emerald-700 dark:bg-emerald-500/20 dark:text-emerald-300'
            : c.stance === 'fair'
              ? 'bg-blue-100 text-blue-700 dark:bg-blue-500/20 dark:text-blue-300'
              : c.stance === 'firm'
                ? 'bg-amber-100 text-amber-700 dark:bg-amber-500/20 dark:text-amber-300'
                : 'bg-rose-100 text-rose-700 dark:bg-rose-500/20 dark:text-rose-300';
        const barCls =
          c.stance === 'relaxed'
            ? 'bg-emerald-500'
            : c.stance === 'fair'
              ? 'bg-blue-500'
              : c.stance === 'firm'
                ? 'bg-amber-500'
                : 'bg-rose-500';
        const freeM = Math.floor(c.freeBrowseSec / 60);
        const freeS = c.freeBrowseSec % 60;
        return (
          <div className="sc-card p-4 space-y-2.5">
            <div className="flex items-center justify-between gap-2">
              <div className="flex items-center gap-2 text-xs font-bold text-slate-900 dark:text-white">
                <Sparkles className="h-4 w-4 text-teal-500" />
                <span>Climat de Contrôle Humain</span>
              </div>
              <span className={`rounded-full px-2.5 py-0.5 text-[10px] font-bold ${stanceCls}`}>
                {c.stanceLabel} · {c.leniency}/100
              </span>
            </div>
            <div className="h-2 w-full overflow-hidden rounded-full bg-slate-100 dark:bg-white/10">
              <div
                className={`h-full rounded-full transition-all ${barCls}`}
                style={{ width: `${Math.min(100, Math.max(5, c.leniency))}%` }}
              />
            </div>
            <div className="grid grid-cols-3 gap-2 pt-0.5 text-center">
              <div className="rounded-xl bg-slate-50 px-2 py-1.5 dark:bg-white/[0.04]">
                <p className="text-[10px] text-slate-500 dark:text-slate-400">🃏 Jokers</p>
                <p className="text-xs font-extrabold sc-tabular text-slate-900 dark:text-white">
                  {c.jokersLeft}/{c.jokersMax}
                </p>
              </div>
              <div className="rounded-xl bg-slate-50 px-2 py-1.5 dark:bg-white/[0.04]">
                <p className="text-[10px] text-slate-500 dark:text-slate-400">⚖️ Coups durs/h</p>
                <p className="text-xs font-extrabold sc-tabular text-slate-900 dark:text-white">
                  {c.hardBudgetLeft}/{c.hardBudgetMax}
                </p>
              </div>
              <div className="rounded-xl bg-slate-50 px-2 py-1.5 dark:bg-white/[0.04]">
                <p className="text-[10px] text-slate-500 dark:text-slate-400">🍃 Liberté</p>
                <p className="text-xs font-extrabold sc-tabular text-slate-900 dark:text-white">
                  {freeM}m{freeS.toString().padStart(2, '0')}s
                </p>
              </div>
            </div>
            <p className="text-[10.5px] leading-snug text-slate-500 dark:text-slate-400">
              Avertit et laisse une fenêtre de grâce avant de couper, offre des jokers et protège tes applis utiles (Messages, GPS, Banques, Travail).
            </p>
          </div>
        );
      })()}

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
            <Footprints className="h-3 w-3 text-emerald-500" />
            <span>Pas réels</span>
          </div>
          <p className="mt-1 text-base font-extrabold sc-tabular text-slate-900 dark:text-white">
            {state.stepsToday || 0}
          </p>
          <p className="mt-0.5 text-[10px] text-slate-400">
            Obj. {state.dailyStepGoal || 6000}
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
            {state.pickupsThisHour || 0}/{state.maxPickupsPerHour || 10} cette h
          </p>
        </div>
      </div>

      {/* V50 Temporarily Disabled Apps & Live App Learning Dossier */}
      {tempDisabledApps.length > 0 && (
        <div className="sc-card border border-rose-200 bg-rose-50/60 p-4 space-y-2.5 dark:border-rose-500/30 dark:bg-rose-500/10">
          <div className="flex items-center justify-between">
            <span className="text-xs font-bold text-rose-800 dark:text-rose-200">
              🚫 Applis désactivées temporairement ({tempDisabledApps.length})
            </span>
          </div>
          <div className="space-y-2">
            {tempDisabledApps.map((ap) => {
              const remMin = Math.max(1, Math.ceil((ap.disabledUntilMs - now) / 60_000));
              return (
                <div
                  key={`dis-${ap.packageName}`}
                  className="rounded-xl bg-white/90 p-2.5 dark:bg-[#131720]/90"
                >
                  <div className="flex items-center justify-between gap-2">
                    <div className="min-w-0">
                      <p className="truncate text-xs font-bold text-slate-900 dark:text-white">
                        {ap.appName}{' '}
                        <span className="font-mono text-[10.5px] font-semibold text-rose-600 dark:text-rose-400">
                          · {remMin} min rest. · 🌐 Web coupé
                        </span>
                      </p>
                      {ap.disabledReason && (
                        <p className="mt-0.5 text-[10.5px] italic text-slate-600 dark:text-slate-300">
                          « {ap.disabledReason} »
                        </p>
                      )}
                    </div>
                    <button
                      type="button"
                      onClick={() => onNegotiateApp(ap.appName)}
                      className="shrink-0 rounded-lg bg-rose-600 px-2.5 py-1.5 text-[10.5px] font-bold text-white sc-solid-white"
                    >
                      Négocier
                    </button>
                  </div>
                </div>
              );
            })}
          </div>
        </div>
      )}

      {learnedProfiles.length > 0 && (
        <div className="sc-card p-4 space-y-2.5">
          <div className="flex items-center justify-between">
            <span className="text-xs font-bold text-slate-900 dark:text-white">
              🧠 Apprentissage des applis ({learnedProfiles.length} profilées)
            </span>
            {(state.armedTrapsCount || 0) > 0 && (
              <span className="rounded-full bg-violet-100 px-2 py-0.5 text-[10px] font-bold text-violet-700 dark:bg-violet-500/20 dark:text-violet-300">
                Piège actif 👀
              </span>
            )}
          </div>
          <div className="space-y-2">
            {learnedProfiles.slice(0, 8).map((ap) => (
              <div
                key={ap.packageName}
                className="rounded-xl border border-slate-100 bg-slate-50/80 px-3 py-2 dark:border-white/[0.06] dark:bg-white/[0.03]"
              >
                <div className="flex items-center justify-between gap-2">
                  <span className="truncate text-xs font-bold text-slate-900 dark:text-white">
                    {ap.appName}
                  </span>
                  <span className="shrink-0 rounded-full bg-slate-200/80 px-2 py-0.5 text-[10px] font-bold text-slate-700 dark:bg-white/10 dark:text-slate-200">
                    {ap.controlTierLabel}
                  </span>
                </div>
                <div className="mt-1 flex flex-wrap items-center gap-x-2.5 gap-y-0.5 text-[10.5px] text-slate-500 dark:text-slate-400">
                  <span>Risque <b className={ap.addictionScore >= 60 ? 'text-rose-600 dark:text-rose-400' : 'text-slate-700 dark:text-slate-200'}>{ap.addictionScore}/100</b></span>
                  <span>{ap.opensToday} ouv. auj.{ap.maxDailyOpens > 0 ? `/${ap.maxDailyOpens}` : ''}</span>
                  <span>{Math.round(ap.todaySec / 60)}m</span>
                  {ap.maxSessionMin > 0 && <span>max {ap.maxSessionMin}m/sess</span>}
                  {ap.topEscapeAppName && (
                    <span className="font-semibold text-amber-600 dark:text-amber-400">
                      fuit → {ap.topEscapeAppName}
                    </span>
                  )}
                </div>
              </div>
            ))}
          </div>
        </div>
      )}

      {/* V51 Live Psychological Dossier: Active Psych Arc, Verbatim Promises, Excuse Counter & Notification Hostages */}
      {(state.activeArcLabel ||
        (state.promises && state.promises.length > 0) ||
        (state.excuseStats && state.excuseStats.length > 0) ||
        (state.shieldedUndeliveredCount || 0) > 0) && (
        <div className="sc-card p-4 space-y-3">
          <div className="flex items-center justify-between gap-2">
            <span className="text-xs font-bold text-slate-900 dark:text-white">
              🎭 Dossier Psychologique Live
            </span>
            {state.activeArcLabel && (
              <span className="rounded-full bg-rose-100 px-2 py-0.5 text-[10px] font-bold text-rose-700 dark:bg-rose-500/20 dark:text-rose-300">
                {state.activeArcLabel}
              </span>
            )}
          </div>

          {(state.shieldedUndeliveredCount || 0) > 0 && (
            <div className="flex items-center justify-between gap-2 rounded-xl border border-amber-200 bg-amber-50/80 px-3 py-2 dark:border-amber-500/30 dark:bg-amber-500/10">
              <div className="min-w-0">
                <p className="text-[11px] font-bold text-amber-900 dark:text-amber-200">
                  🔕 {state.shieldedUndeliveredCount} notification(s) retenue(s) en otage
                </p>
                <p className="text-[10px] text-amber-700/90 dark:text-amber-300/80">
                  Négocie dans le chat si tu veux qu’elle te les libère.
                </p>
              </div>
              <button
                type="button"
                onClick={() => onNegotiateApp('mes notifications retenues en otage')}
                className="shrink-0 rounded-lg bg-amber-600 px-2.5 py-1.5 text-[10px] font-bold text-white sc-solid-white"
              >
                Négocier
              </button>
            </div>
          )}

          {state.promises && state.promises.length > 0 && (
            <div className="space-y-1.5">
              <p className="text-[10.5px] font-bold uppercase tracking-wider text-slate-400">
                Promesses surveillées
              </p>
              {state.promises.slice(0, 3).map((pr) => (
                <div
                  key={pr.id}
                  className="flex items-start justify-between gap-2 rounded-xl bg-slate-50 px-2.5 py-2 text-[11px] dark:bg-white/[0.03]"
                >
                  <div className="min-w-0">
                    <p className="italic text-slate-800 dark:text-slate-200">
                      « {pr.verbatimQuote} »
                    </p>
                    <p className="mt-0.5 text-[10px] text-slate-400">
                      Dit à {pr.clockLabel} · cible : {pr.targetName}
                    </p>
                  </div>
                  <span
                    className={`shrink-0 rounded-full px-2 py-0.5 text-[9.5px] font-bold ${
                      pr.status === 'broken'
                        ? 'bg-rose-100 text-rose-700 dark:bg-rose-500/20 dark:text-rose-300'
                        : pr.status === 'kept'
                          ? 'bg-emerald-100 text-emerald-700 dark:bg-emerald-500/20 dark:text-emerald-300'
                          : 'bg-blue-100 text-blue-700 dark:bg-blue-500/20 dark:text-blue-300'
                    }`}
                  >
                    {pr.status === 'broken' ? 'Trahie' : pr.status === 'kept' ? 'Tenue' : 'Active'}
                  </span>
                </div>
              ))}
            </div>
          )}

          {state.excuseStats && state.excuseStats.length > 0 && (
            <div className="space-y-1.5">
              <p className="text-[10.5px] font-bold uppercase tracking-wider text-slate-400">
                Excuses répétitives fichées
              </p>
              <div className="flex flex-wrap gap-1.5">
                {state.excuseStats.map((ex, idx) => (
                  <span
                    key={idx}
                    className="rounded-full border border-slate-200 bg-slate-50 px-2.5 py-0.5 text-[10.5px] font-semibold text-slate-700 dark:border-white/10 dark:bg-white/[0.04] dark:text-slate-300"
                  >
                    {ex.labelFr} <b className="text-rose-600 dark:text-rose-400">×{ex.count}</b>
                  </span>
                ))}
              </div>
            </div>
          )}
        </div>
      )}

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
        {ritualNotice && (
          <p className="text-[11px] font-semibold text-emerald-700 dark:text-emerald-300">{ritualNotice}</p>
        )}
      </div>

      {/* Unified Read-Only Live Shields Matrix */}
      <div className="sc-card p-4 space-y-2.5">
        <div className="flex items-center justify-between">
          <div className="flex items-center gap-2 text-xs font-bold text-slate-900 dark:text-white">
            <Shield className="h-4 w-4 text-rose-600" />
            <span>Boucliers actifs en direct</span>
          </div>
          <span className="rounded-full bg-emerald-50 px-2 py-0.5 text-[10px] font-bold text-emerald-700 dark:bg-emerald-500/15 dark:text-emerald-300">
            Tout armé · IA
          </span>
        </div>

        <div className="divide-y divide-slate-100 dark:divide-white/[0.06]">
          {activeShieldRows.map((row) => {
            const Icon = row.icon;
            return (
              <div key={row.title} className="flex items-start justify-between gap-2.5 py-2.5">
                <div className="flex min-w-0 items-start gap-2.5">
                  <Icon className={`mt-0.5 h-4 w-4 shrink-0 ${row.color}`} />
                  <div className="min-w-0">
                    <p className="text-xs font-bold text-slate-900 dark:text-white">{row.title}</p>
                    <p className="text-[10.5px] text-slate-500 dark:text-slate-400">{row.detail}</p>
                  </div>
                </div>
                <span
                  className={`shrink-0 rounded-full px-2 py-0.5 text-[9.5px] font-bold ${
                    row.active
                      ? 'bg-emerald-50 text-emerald-700 dark:bg-emerald-500/15 dark:text-emerald-300'
                      : 'bg-slate-100 text-slate-500 dark:bg-white/10 dark:text-slate-400'
                  }`}
                >
                  {row.active ? 'ACTIF' : 'PAUSE IA'}
                </span>
              </div>
            );
          })}
        </div>

        {state.lastLiveTakeoverSummary && (
          <div className="rounded-xl bg-slate-50 px-3 py-2 text-[11px] text-slate-600 dark:bg-white/[0.04] dark:text-slate-300">
            <span className="font-bold text-slate-800 dark:text-slate-100">Dernière prise en main Live : </span>
            {state.lastLiveTakeoverSummary}
          </div>
        )}
      </div>

      {/* Read-Only Media Quarantine Vault */}
      {(state.quarantinedMedia || []).length > 0 && (
        <div className="sc-card p-4 space-y-2.5">
          <div className="flex items-center justify-between">
            <div className="flex items-center gap-2 text-xs font-bold text-slate-900 dark:text-white">
              <Lock className="h-4 w-4 text-violet-600" />
              <span>Médias en quarantaine IA</span>
            </div>
            <span className="rounded-full bg-violet-50 px-2 py-0.5 text-[10.5px] font-bold text-violet-700 dark:bg-violet-500/15 dark:text-violet-300">
              {state.quarantinedMedia!.length} au coffre
            </span>
          </div>
          <p className="text-[11px] text-slate-500 dark:text-slate-400">
            Restitution automatique à la fin du délai ou par décision du Conseil dans le chat (zéro suppression).
          </p>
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
        </div>
      )}

      {/* Read-Only Notification Shield Digest */}
      <div className="sc-card p-4 space-y-2.5">
        <div className="flex items-center justify-between gap-2">
          <div className="flex items-center gap-2 text-xs font-bold text-slate-900 dark:text-white">
            <BellOff className="h-4 w-4 text-indigo-500" />
            <span>Bouclier Anti-Notifications</span>
          </div>
          {state.notifShieldConnected ? (
            <span className="rounded-full bg-emerald-50 px-2.5 py-0.5 text-[10px] font-bold text-emerald-700 dark:bg-emerald-500/15 dark:text-emerald-300">
              ACTIF
            </span>
          ) : (
            <button
              type="button"
              onClick={() => void SentinelNative.requestNotificationShieldPermission().finally(() => onRefreshPortal?.())}
              className="rounded-full bg-amber-600 px-2.5 py-0.5 text-[10.5px] font-bold text-white sc-solid-white"
            >
              Autoriser l’accès
            </button>
          )}
        </div>
        {(state.shieldedNotifs || []).length > 0 && (
          <div className="space-y-2">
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
                : `Consulter le digest (${state.shieldedNotifs!.length} interceptée(s))`}
            </button>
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

      {/* Locked Apps & Blocked Categories */}
      <div className="sc-card p-4 space-y-3">
        <div className="flex items-center justify-between">
          <div className="flex items-center gap-2">
            <Lock className="h-4 w-4 text-rose-500" />
            <span className="text-xs font-bold text-slate-900 dark:text-white">
              Applis & catégories verrouillées
            </span>
          </div>
          <span className="text-[11px] font-bold sc-tabular text-slate-500 dark:text-slate-400">
            {state.activeLocks.length + state.blockedCategories.length}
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
            Aucun verrouillage permanent supplémentaire (boucliers actifs ci-dessus).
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
            {state.dnsVpnEnabled ? 'ACTIF' : 'INACTIF'}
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
            <span className="text-xs text-slate-400">Aucun site DNS bloqué pour l’instant.</span>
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
    </div>
  );
};
