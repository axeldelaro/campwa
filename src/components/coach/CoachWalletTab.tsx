import React, { useState } from 'react';
import {
  ArrowDownLeft,
  ArrowUpRight,
  Award,
  Calendar,
  Flame,
  Lock,
  PiggyBank,
  Snowflake,
  Target,
  TrendingUp,
} from 'lucide-react';
import { SentinelNative } from '../../native/sentinelPlugin';
import type { CoachState } from '../../types/coach';

interface CoachWalletTabProps {
  state: CoachState;
  onStateUpdated: (next: CoachState) => void;
  onAskChallenge: () => void;
}

export const CoachWalletTab: React.FC<CoachWalletTabProps> = ({
  state,
  onStateUpdated,
  onAskChallenge,
}) => {
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState<{ ok: boolean; text: string } | null>(null);

  const cur = state.currencyLabel;
  const now = Date.now();
  const daysToPayday = Math.max(0, Math.ceil((state.nextPaydayMs - now) / (24 * 3600_000)));
  const frozen = state.spendingFreezeUntilMs > now;
  const salaryRatio = Math.min(100, Math.round((state.balance / Math.max(1, state.monthlySalary)) * 100));

  const runAction = async (fn: () => Promise<CoachState>, okText: string) => {
    setBusy(true);
    setNotice(null);
    try {
      const next = await fn();
      onStateUpdated(next);
      setNotice({ ok: true, text: okText });
    } catch (err) {
      setNotice({ ok: false, text: err instanceof Error ? err.message : 'Opération refusée.' });
    } finally {
      setBusy(false);
    }
  };

  const activeChallenges = (state.challenges || []).filter(
    (c) => c.status === 'active' || c.status === 'proposed'
  );

  return (
    <div className="mx-auto max-w-md space-y-4 px-4 pb-24 pt-[max(1rem,env(safe-area-inset-top))]">
      {/* Header */}
      <div className="flex items-center justify-between">
        <div>
          <p className="text-[11px] font-semibold uppercase tracking-wider text-slate-500 dark:text-slate-400">
            Budget mensuel fixe
          </p>
          <h1 className="text-lg font-bold text-slate-900 dark:text-white">
            Ma Banque
          </h1>
        </div>
        <span className="inline-flex items-center gap-1 rounded-full bg-amber-50 px-2.5 py-1 text-xs font-bold text-amber-700 dark:bg-amber-500/15 dark:text-amber-300">
          <Flame className="h-3.5 w-3.5" />
          {state.streakDays} j
        </span>
      </div>

      {/* Main Balance Card */}
      <div className="rounded-3xl bg-slate-900 p-5 text-white sc-solid-white shadow-sm dark:bg-[#171c28] dark:border dark:border-white/10">
        <div className="flex items-start justify-between">
          <div>
            <p className="text-xs text-white/70">Solde disponible</p>
            <p className="mt-1 text-3xl font-extrabold sc-tabular tracking-tight">
              {state.balance}{' '}
              <span className="text-base font-semibold text-white/70">{cur}</span>
            </p>
          </div>
          <div className="rounded-2xl bg-white/10 px-3 py-1.5 text-right">
            <p className="text-[10px] text-white/70">Salaire fixe</p>
            <p className="text-xs font-bold sc-tabular">{state.monthlySalary} {cur}/mois</p>
          </div>
        </div>

        <div className="mt-4 h-2 w-full overflow-hidden rounded-full bg-white/15">
          <div
            className="h-full rounded-full bg-emerald-400 transition-all"
            style={{ width: `${salaryRatio}%` }}
          />
        </div>

        <div className="mt-3.5 flex flex-wrap items-center justify-between gap-2 text-[11px] text-white/75">
          <span className="inline-flex items-center gap-1">
            <Calendar className="h-3.5 w-3.5" />
            Prochaine paie dans {daysToPayday} j
          </span>
          <span className="inline-flex items-center gap-1">
            <TrendingUp className="h-3.5 w-3.5" />
            15 min ≈ {state.basePass15Price} {cur} (×{state.priceMultiplier.toFixed(2)})
          </span>
        </div>

        {/* Budget Burn-Rate Pill */}
        <div className="mt-2.5 flex items-center justify-between rounded-xl bg-white/10 px-3 py-1.5 text-[11px]">
          <span className="text-white/80">
            Rythme mensuel : {state.budgetSpentPct}% dépensé à {state.budgetMonthPct}% du mois
          </span>
          <span
            className={`font-bold ${
              state.budgetHealth === 'CRITIQUE'
                ? 'text-rose-300'
                : state.budgetHealth === 'RAPIDE'
                  ? 'text-amber-300'
                  : 'text-emerald-300'
            }`}
          >
            {state.budgetHealth || 'SAIN'}
          </span>
        </div>

        {frozen && (
          <div className="mt-3 flex items-center gap-1.5 rounded-xl bg-rose-500/25 px-3 py-2 text-xs font-semibold text-rose-100">
            <Snowflake className="h-4 w-4 shrink-0" />
            <span>Achats gelés par {state.coachName}</span>
          </div>
        )}
      </div>

      {notice && (
        <div
          className={`rounded-xl border px-3.5 py-2.5 text-xs font-medium ${
            notice.ok
              ? 'border-emerald-200 bg-emerald-50 text-emerald-700 dark:border-emerald-500/30 dark:bg-emerald-500/15 dark:text-emerald-300'
              : 'border-rose-200 bg-rose-50 text-rose-700 dark:border-rose-500/30 dark:bg-rose-500/15 dark:text-rose-200'
          }`}
        >
          {notice.text}
        </div>
      )}

      {/* Discipline Rank & XP Progress Card */}
      <div className="sc-card p-4 space-y-2.5">
        <div className="flex items-center justify-between">
          <div className="flex items-center gap-2">
            <Award className="h-4 w-4 text-amber-500" />
            <span className="text-xs font-bold text-slate-900 dark:text-white">
              Rang : {state.rankName || 'Recrue'}
            </span>
          </div>
          <span className="text-[11px] font-bold sc-tabular text-slate-500 dark:text-slate-400">
            {state.disciplineXp || 0} / {state.nextRankXp || 35} XP
          </span>
        </div>
        <div className="h-1.5 w-full overflow-hidden rounded-full bg-slate-100 dark:bg-white/[0.08]">
          <div
            className="h-full rounded-full bg-amber-500 transition-all"
            style={{
              width: `${Math.min(100, Math.round(((state.disciplineXp || 0) / Math.max(1, state.nextRankXp || 35)) * 100))}%`,
            }}
          />
        </div>
        <div className="flex items-center justify-between text-[11px] text-slate-500 dark:text-slate-400">
          <span>Quitte ou Double : {state.wagersWon || 0}G / {state.wagersLost || 0}P</span>
          <span>Confiance : {state.trustScore}/100</span>
        </div>
      </div>

      {/* Savings Vault Card */}
      <div className="sc-card p-4 space-y-3">
        <div className="flex items-center justify-between">
          <div className="flex items-center gap-2.5">
            <div className="flex h-9 w-9 items-center justify-center rounded-xl bg-emerald-50 text-emerald-600 dark:bg-emerald-500/15 dark:text-emerald-400">
              <PiggyBank className="h-5 w-5" />
            </div>
            <div>
              <p className="text-xs font-bold text-slate-900 dark:text-white">
                Coffre d’épargne {state.savingsLockedUntilMs > now ? '🔐' : ''}
              </p>
              <p className="text-[11px] text-slate-500 dark:text-slate-400">
                {state.savingsLockedUntilMs > now
                  ? `Scellé ${Math.ceil((state.savingsLockedUntilMs - now) / (24 * 3600_000))} j · +10 %/sem.`
                  : '+5 % / semaine (+10 % si scellé 7j)'}
              </p>
            </div>
          </div>
          <span className="text-base font-extrabold sc-tabular text-emerald-600 dark:text-emerald-400">
            {state.savingsBalance} {cur}
          </span>
        </div>

        <div className="grid grid-cols-4 gap-2">
          {[50, 100, 200].map((amt) => (
            <button
              key={amt}
              type="button"
              disabled={busy || state.balance < amt}
              onClick={() =>
                void runAction(
                  () => SentinelNative.coachDepositSavings({ amount: amt }),
                  `+${amt} ${cur} placés dans le coffre.`
                )
              }
              className="rounded-xl border border-slate-200 bg-slate-50 py-2 text-xs font-bold sc-tabular text-slate-800 disabled:opacity-40 dark:border-white/10 dark:bg-white/[0.04] dark:text-white"
            >
              +{amt}
            </button>
          ))}
          <button
            type="button"
            disabled={busy || state.savingsBalance < 50 || state.savingsLockedUntilMs > now}
            onClick={() =>
              void runAction(
                () => SentinelNative.coachWithdrawSavings({ amount: Math.min(100, state.savingsBalance) }),
                'Retrait transféré sur ton compte.'
              )
            }
            className="rounded-xl border border-rose-200 bg-rose-50 py-2 text-xs font-semibold text-rose-700 disabled:opacity-40 dark:border-rose-500/30 dark:bg-rose-500/15 dark:text-rose-300"
          >
            {state.savingsLockedUntilMs > now ? 'Scellé' : 'Retirer'}
          </button>
        </div>

        {state.savingsBalance >= 50 && state.savingsLockedUntilMs <= now && (
          <button
            type="button"
            disabled={busy}
            onClick={() =>
              void runAction(
                () => SentinelNative.lockCoachSavingsVault({ days: 7 }),
                'Coffre scellé 7 jours : +10 % d’intérêts/sem. & +30 XP !'
              )
            }
            className="inline-flex w-full items-center justify-center gap-1.5 rounded-xl border border-emerald-200 bg-emerald-50/70 py-2 text-xs font-semibold text-emerald-800 dark:border-emerald-500/30 dark:bg-emerald-500/10 dark:text-emerald-300"
          >
            <Lock className="h-3.5 w-3.5" />
            <span>Sceller le coffre 7 jours (intérêts doublés +10 %)</span>
          </button>
        )}
      </div>

      {/* Active & Proposed Challenges */}
      <div className="sc-card p-4 space-y-3">
        <div className="flex items-center justify-between">
          <div className="flex items-center gap-2">
            <Target className="h-4 w-4 text-blue-600" />
            <span className="text-xs font-bold text-slate-900 dark:text-white">
              Défis & primes ({state.dailyChallengeEarnedToday}/{state.dailyChallengeEarnCap} {cur}/j)
            </span>
          </div>
          <button
            type="button"
            onClick={onAskChallenge}
            className="text-xs font-semibold text-blue-600 dark:text-blue-400"
          >
            Demander un défi
          </button>
        </div>

        {activeChallenges.length === 0 ? (
          <p className="text-xs text-slate-500 dark:text-slate-400">
            Aucun défi en cours. Demande à {state.coachName} un défi pour gagner des {cur}.
          </p>
        ) : (
          <div className="space-y-2.5">
            {activeChallenges.map((c) => {
              const remMin = Math.max(0, Math.ceil((c.expiresAt - now) / 60_000));
              return (
                <div
                  key={c.id}
                  className="rounded-xl border border-slate-200/80 bg-slate-50/70 p-3 dark:border-white/10 dark:bg-white/[0.03]"
                >
                  <div className="flex items-center justify-between gap-2">
                    <p className="text-xs font-bold text-slate-900 dark:text-white">{c.title}</p>
                    <span className="shrink-0 rounded-full bg-emerald-600 px-2 py-0.5 text-[11px] font-bold text-white sc-solid-white">
                      +{c.rewardCredits} {cur}
                    </span>
                  </div>
                  <p className="mt-1 text-[11px] text-slate-500 dark:text-slate-400">{c.description}</p>
                  <div className="mt-2.5 flex items-center justify-between">
                    <span className="text-[11px] font-semibold text-slate-500">
                      {c.status === 'active' ? `En cours · ${remMin} min rest.` : `Durée : ${c.durationMin} min`}
                    </span>
                    {c.status === 'proposed' ? (
                      <button
                        type="button"
                        disabled={busy}
                        onClick={() =>
                          void runAction(
                            () => SentinelNative.startCoachChallenge({ challengeId: c.id }),
                            'Défi lancé !'
                          )
                        }
                        className="rounded-lg bg-slate-900 px-3 py-1.5 text-xs font-bold text-white sc-solid-white dark:bg-blue-600"
                      >
                        Démarrer
                      </button>
                    ) : (
                      <button
                        type="button"
                        disabled={busy}
                        onClick={() =>
                          void runAction(
                            () => SentinelNative.completeCoachChallenge({ challengeId: c.id }),
                            'Défi validé ✓'
                          )
                        }
                        className="rounded-lg bg-emerald-600 px-3 py-1.5 text-xs font-bold text-white sc-solid-white"
                      >
                        Valider
                      </button>
                    )}
                  </div>
                </div>
              );
            })}
          </div>
        )}
      </div>

      {/* Ledger History */}
      <div className="sc-card p-4 space-y-2.5">
        <p className="text-xs font-bold text-slate-900 dark:text-white">Derniers mouvements</p>
        {(state.transactions || []).length === 0 ? (
          <p className="text-xs text-slate-400">Aucune transaction pour le moment.</p>
        ) : (
          <div className="divide-y divide-slate-100 dark:divide-white/[0.06]">
            {state.transactions.slice(0, 20).map((tx) => {
              const positive = tx.amount >= 0;
              return (
                <div key={tx.id} className="flex items-center justify-between gap-3 py-2.5">
                  <div className="flex min-w-0 items-center gap-2.5">
                    <div
                      className={`flex h-8 w-8 shrink-0 items-center justify-center rounded-xl ${
                        positive
                          ? 'bg-emerald-50 text-emerald-600 dark:bg-emerald-500/15 dark:text-emerald-400'
                          : 'bg-rose-50 text-rose-600 dark:bg-rose-500/15 dark:text-rose-400'
                      }`}
                    >
                      {positive ? (
                        <ArrowDownLeft className="h-4 w-4" />
                      ) : (
                        <ArrowUpRight className="h-4 w-4" />
                      )}
                    </div>
                    <div className="min-w-0">
                      <p className="truncate text-xs font-semibold text-slate-900 dark:text-white">
                        {tx.title}
                      </p>
                      <p className="truncate text-[11px] text-slate-400">{tx.detail}</p>
                    </div>
                  </div>
                  <div className="shrink-0 text-right">
                    <p
                      className={`text-xs font-bold sc-tabular ${
                        positive ? 'text-emerald-600 dark:text-emerald-400' : 'text-rose-600 dark:text-rose-400'
                      }`}
                    >
                      {positive ? `+${tx.amount}` : tx.amount} {cur}
                    </p>
                    <p className="text-[10px] sc-tabular text-slate-400">
                      Solde {tx.balanceAfter}
                    </p>
                  </div>
                </div>
              );
            })}
          </div>
        )}
      </div>
    </div>
  );
};
