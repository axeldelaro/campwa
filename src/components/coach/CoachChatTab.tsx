import React, { useEffect, useMemo, useRef, useState } from 'react';
import {
  Check,
  Clock,
  CreditCard,
  Send,
  Snowflake,
  Sparkles,
  Target,
  X,
} from 'lucide-react';
import { SentinelNative } from '../../native/sentinelPlugin';
import type { CoachChallengeItem, CoachQuoteItem, CoachState } from '../../types/coach';
import { CoachAvatar, getMoodAccent } from './CoachAvatar';

interface CoachChatTabProps {
  state: CoachState;
  onStateUpdated: (next: CoachState) => void;
  onJumpToBank: () => void;
  prefillPrompt?: string | null;
  onClearPrefill?: () => void;
}

function formatTime(ts: number): string {
  try {
    return new Date(ts).toLocaleTimeString('fr-FR', { hour: '2-digit', minute: '2-digit' });
  } catch {
    return '';
  }
}

export const CoachChatTab: React.FC<CoachChatTabProps> = ({
  state,
  onStateUpdated,
  onJumpToBank,
  prefillPrompt,
  onClearPrefill,
}) => {
  const [draft, setDraft] = useState('');
  const [optimisticText, setOptimisticText] = useState<string | null>(null);
  const [sending, setSending] = useState(false);
  const [actionBusyId, setActionBusyId] = useState<string | null>(null);
  const [inlineNotice, setInlineNotice] = useState<string | null>(null);
  const endRef = useRef<HTMLDivElement | null>(null);

  const quotesById = useMemo(() => {
    const map = new Map<string, CoachQuoteItem>();
    for (const q of state.quotes || []) map.set(q.id, q);
    return map;
  }, [state.quotes]);

  const challengesById = useMemo(() => {
    const map = new Map<string, CoachChallengeItem>();
    for (const c of state.challenges || []) map.set(c.id, c);
    return map;
  }, [state.challenges]);

  useEffect(() => {
    if (prefillPrompt) {
      setDraft(prefillPrompt);
      onClearPrefill?.();
    }
  }, [prefillPrompt, onClearPrefill]);

  // If user tapped "Négocier avec <Coach>" from a blocked app overlay, prefill smoothly!
  useEffect(() => {
    if (state.pendingNegotiateAppName) {
      setDraft(`Peux-tu m’ouvrir ${state.pendingNegotiateAppName} pour 15 min ?`);
      void SentinelNative.clearPendingNegotiation().catch(() => {});
    }
  }, [state.pendingNegotiateAppName]);

  useEffect(() => {
    endRef.current?.scrollIntoView({ behavior: 'smooth' });
  }, [state.messages?.length, sending, optimisticText]);

  const sendText = async (rawText: string) => {
    const clean = rawText.trim();
    if (!clean || sending) return;
    setDraft('');
    setOptimisticText(clean);
    setInlineNotice(null);
    setSending(true);
    try {
      const next = await SentinelNative.sendCoachMessage({ text: clean });
      setOptimisticText(null);
      onStateUpdated(next);
    } catch (err) {
      setOptimisticText(null);
      setInlineNotice(err instanceof Error ? err.message : 'Envoi impossible.');
    } finally {
      setSending(false);
    }
  };

  const handleAcceptQuote = async (quoteId: string) => {
    setActionBusyId(quoteId);
    setInlineNotice(null);
    try {
      const next = await SentinelNative.acceptCoachQuote({ quoteId });
      onStateUpdated(next);
    } catch (err) {
      setInlineNotice(err instanceof Error ? err.message : 'Paiement refusé.');
    } finally {
      setActionBusyId(null);
    }
  };

  const handleDeclineQuote = async (quoteId: string) => {
    setActionBusyId(quoteId);
    setInlineNotice(null);
    try {
      const next = await SentinelNative.declineCoachQuote({ quoteId });
      onStateUpdated(next);
    } catch (err) {
      setInlineNotice(err instanceof Error ? err.message : 'Action impossible.');
    } finally {
      setActionBusyId(null);
    }
  };

  const handleStartChallenge = async (challengeId: string) => {
    setActionBusyId(challengeId);
    setInlineNotice(null);
    try {
      const next = await SentinelNative.startCoachChallenge({ challengeId });
      onStateUpdated(next);
    } catch (err) {
      setInlineNotice(err instanceof Error ? err.message : 'Impossible de démarrer ce défi.');
    } finally {
      setActionBusyId(null);
    }
  };

  const handleCompleteChallenge = async (challengeId: string) => {
    setActionBusyId(challengeId);
    setInlineNotice(null);
    try {
      const next = await SentinelNative.completeCoachChallenge({ challengeId });
      onStateUpdated(next);
    } catch (err) {
      setInlineNotice(err instanceof Error ? err.message : 'Pas encore prêt.');
    } finally {
      setActionBusyId(null);
    }
  };

  const moodAccent = getMoodAccent(state.moodState);
  const frozen = state.spendingFreezeUntilMs > Date.now();
  const hasPendingCheckin = Boolean(state.pendingCheckinQuestion && state.pendingCheckinDeadlineMs > 0);
  const quickChips = [
    'Quitte ou double',
    'Donne-moi un ordre',
    'Pomodoro 45m',
    'Bilan 7j',
    'Mon rang',
    'Un plan',
  ];

  return (
    <div className="flex h-[calc(100dvh-64px)] flex-col bg-[#f5f6f8] dark:bg-[#0b0e14]">
      {/* Authentic SMS Conversation Top Bar */}
      <div className="sticky top-0 z-20 flex items-center justify-between gap-3 border-b border-slate-200/80 bg-white/95 px-4 pb-3 pt-[max(0.75rem,env(safe-area-inset-top))] backdrop-blur-md dark:border-white/[0.08] dark:bg-[#11151e]/95">
        <div className="flex min-w-0 items-center gap-3">
          <CoachAvatar
            name={state.coachName}
            avatarDataUrl={state.avatarDataUrl}
            moodState={state.moodState}
            size="md"
          />
          <div className="min-w-0">
            <div className="flex items-center gap-1.5">
              <h1 className="truncate text-[15px] font-bold text-slate-900 dark:text-white">
                {state.coachName}
              </h1>
              <span className={`h-2 w-2 shrink-0 rounded-full ${moodAccent.dot}`} />
            </div>
            <p className="truncate text-[11px] font-medium text-slate-500 dark:text-slate-400">
              {state.postureLabel || state.moodLabel}
              {state.loyaltyDiscountPct > 0 ? ` · -${state.loyaltyDiscountPct}% fidélité` : ''}
              {state.activePasses.length > 0 ? ` · ${state.activePasses.length} pass actif` : ''}
            </p>
          </div>
        </div>

        <button
          type="button"
          onClick={onJumpToBank}
          className="inline-flex shrink-0 items-center gap-1.5 rounded-full border border-slate-200 bg-slate-50 px-3 py-1.5 text-xs font-bold sc-tabular text-slate-900 transition active:scale-95 dark:border-white/10 dark:bg-white/[0.06] dark:text-white"
        >
          <span>{state.balance}</span>
          <span className="text-[11px] font-medium text-slate-500 dark:text-slate-400">
            {state.currencyLabel}
          </span>
        </button>
      </div>

      {/* Spending Freeze Slim Alert */}
      {frozen && (
        <div className="flex items-center justify-center gap-1.5 bg-rose-600 px-3 py-1.5 text-[11px] font-semibold text-white sc-solid-white">
          <Snowflake className="h-3.5 w-3.5" />
          <span>
            Achats gelés encore {Math.max(1, Math.ceil((state.spendingFreezeUntilMs - Date.now()) / 60000))} min
          </span>
        </div>
      )}

      {/* Active Mandatory Check-In Banner */}
      {hasPendingCheckin && (
        <div className="flex items-center justify-between gap-2 bg-amber-500 px-3.5 py-1.5 text-[11px] font-bold text-white sc-solid-white">
          <span className="truncate">📋 Pointage attendu — réponds-lui ici</span>
          <span className="shrink-0 sc-tabular">
            {Math.max(1, Math.ceil((state.pendingCheckinDeadlineMs - Date.now()) / 60000))} min
          </span>
        </div>
      )}

      {/* Scrollable Message Thread */}
      <div className="flex-1 space-y-3 overflow-y-auto px-3.5 py-4">
        {(state.messages || []).map((msg) => {
          const isUser = msg.sender === 'user';
          const quote = msg.quoteId ? quotesById.get(msg.quoteId) : undefined;
          const chal = msg.challengeId ? challengesById.get(msg.challengeId) : undefined;
          const badges = (msg.actions || []).filter((b) => Boolean(b && b.trim()));

          return (
            <div key={msg.id} className={`flex flex-col ${isUser ? 'items-end' : 'items-start'}`}>
              <div className={`flex max-w-[86%] items-end gap-2 ${isUser ? 'flex-row-reverse' : 'flex-row'}`}>
                {!isUser && (
                  <CoachAvatar
                    name={state.coachName}
                    avatarDataUrl={state.avatarDataUrl}
                    moodState={msg.moodState}
                    size="sm"
                    showRing={false}
                  />
                )}
                <div
                  className={`rounded-2xl px-3.5 py-2.5 text-[13.5px] leading-relaxed shadow-xs ${
                    isUser
                      ? 'rounded-br-md bg-slate-900 text-white sc-solid-white dark:bg-blue-600'
                      : 'rounded-bl-md border border-slate-200/80 bg-white text-slate-900 dark:border-white/[0.08] dark:bg-[#171c28] dark:text-slate-100'
                  }`}
                >
                  <p className="whitespace-pre-wrap break-words">{msg.body}</p>
                  <div
                    className={`mt-1 flex items-center justify-end gap-1.5 text-[10px] ${
                      isUser ? 'text-white/65' : 'text-slate-400 dark:text-slate-500'
                    }`}
                  >
                    <span>{formatTime(msg.timestamp)}</span>
                  </div>
                </div>
              </div>

              {/* Subtle Executed Control Action Pills */}
              {!isUser && badges.length > 0 && (
                <div className="mt-1.5 ml-10 flex max-w-[82%] flex-wrap gap-1">
                  {badges.map((b, idx) => (
                    <span
                      key={`${msg.id}-b-${idx}`}
                      className="rounded-full border border-slate-200/90 bg-slate-100/90 px-2.5 py-0.5 text-[10.5px] font-semibold text-slate-700 dark:border-white/10 dark:bg-white/[0.06] dark:text-slate-300"
                    >
                      {b}
                    </span>
                  ))}
                </div>
              )}

              {/* Interactive Payable Quote Card */}
              {!isUser && quote && (
                <div className="mt-2 ml-10 w-[82%] max-w-xs rounded-2xl border border-slate-200 bg-white p-3 shadow-xs dark:border-white/10 dark:bg-[#171c28]">
                  <div className="flex items-center justify-between gap-2">
                    <div className="flex items-center gap-1.5 text-xs font-bold text-slate-900 dark:text-white">
                      <CreditCard className="h-3.5 w-3.5 text-blue-600" />
                      <span className="truncate">{quote.targetName}</span>
                    </div>
                    <span className="rounded-full bg-slate-100 px-2 py-0.5 text-[11px] font-bold sc-tabular text-slate-800 dark:bg-white/10 dark:text-white">
                      {quote.durationMin} min
                    </span>
                  </div>
                  <p className="mt-1 text-xs font-semibold sc-tabular text-slate-600 dark:text-slate-300">
                    Tarif : <span className="text-slate-900 dark:text-white">{quote.price} {state.currencyLabel}</span>
                  </p>

                  {quote.status === 'pending' ? (
                    <div className="mt-2.5 flex gap-2">
                      <button
                        type="button"
                        disabled={actionBusyId === quote.id || frozen || state.balance < quote.price}
                        onClick={() => void handleAcceptQuote(quote.id)}
                        className="inline-flex flex-1 items-center justify-center gap-1 rounded-xl bg-slate-900 px-3 py-2 text-xs font-bold text-white sc-solid-white disabled:opacity-40 dark:bg-emerald-600"
                      >
                        <Check className="h-3.5 w-3.5" />
                        <span>{state.balance < quote.price ? 'Solde insuffisant' : `Payer ${quote.price} ${state.currencyLabel}`}</span>
                      </button>
                      <button
                        type="button"
                        disabled={actionBusyId === quote.id}
                        onClick={() => void handleDeclineQuote(quote.id)}
                        className="inline-flex items-center justify-center rounded-xl border border-slate-200 px-3 py-2 text-xs font-semibold text-slate-600 dark:border-white/10 dark:text-slate-300"
                      >
                        <X className="h-3.5 w-3.5" />
                      </button>
                    </div>
                  ) : (
                    <p className="mt-2 text-[11px] font-semibold text-slate-400">
                      {quote.status === 'accepted' && '✓ Pass payé et activé'}
                      {quote.status === 'declined' && 'Refusé'}
                      {quote.status === 'expired' && 'Devis expiré'}
                    </p>
                  )}
                </div>
              )}

              {/* Interactive Challenge / Quitte ou Double Card */}
              {!isUser && chal && (
                <div
                  className={`mt-2 ml-10 w-[82%] max-w-xs rounded-2xl border p-3 ${
                    chal.category === 'double_or_nothing'
                      ? 'border-violet-300/90 bg-violet-50/75 dark:border-violet-500/35 dark:bg-violet-500/15'
                      : 'border-emerald-200/80 bg-emerald-50/60 dark:border-emerald-500/25 dark:bg-emerald-500/10'
                  }`}
                >
                  <div className="flex items-center justify-between gap-2">
                    <div
                      className={`flex items-center gap-1.5 text-xs font-bold ${
                        chal.category === 'double_or_nothing'
                          ? 'text-violet-950 dark:text-violet-200'
                          : 'text-emerald-950 dark:text-emerald-200'
                      }`}
                    >
                      <Target
                        className={`h-3.5 w-3.5 shrink-0 ${
                          chal.category === 'double_or_nothing' ? 'text-violet-600' : 'text-emerald-600'
                        }`}
                      />
                      <span className="truncate">{chal.title}</span>
                    </div>
                    <span
                      className={`shrink-0 rounded-full px-2 py-0.5 text-[11px] font-bold text-white sc-solid-white ${
                        chal.category === 'double_or_nothing' ? 'bg-violet-600' : 'bg-emerald-600'
                      }`}
                    >
                      +{chal.rewardCredits} {state.currencyLabel}
                    </span>
                  </div>
                  <p className="mt-1 text-[11px] text-emerald-900/80 dark:text-emerald-200/80">
                    {chal.description}
                  </p>
                  <div className="mt-2 flex items-center justify-between gap-2">
                    <span className="inline-flex items-center gap-1 text-[11px] font-semibold text-emerald-700 dark:text-emerald-300">
                      <Clock className="h-3 w-3" />
                      {chal.durationMin} min
                    </span>
                    {chal.status === 'proposed' && (
                      <button
                        type="button"
                        disabled={actionBusyId === chal.id}
                        onClick={() => void handleStartChallenge(chal.id)}
                        className="rounded-xl bg-emerald-600 px-3 py-1.5 text-xs font-bold text-white sc-solid-white"
                      >
                        Accepter le défi
                      </button>
                    )}
                    {chal.status === 'active' && (
                      <button
                        type="button"
                        disabled={actionBusyId === chal.id}
                        onClick={() => void handleCompleteChallenge(chal.id)}
                        className="rounded-xl bg-slate-900 px-3 py-1.5 text-xs font-bold text-white sc-solid-white dark:bg-emerald-500"
                      >
                        Valider
                      </button>
                    )}
                    {chal.status === 'completed' && (
                      <span className="text-[11px] font-bold text-emerald-700 dark:text-emerald-300">
                        ✓ Réussi
                      </span>
                    )}
                    {chal.status === 'failed' && (
                      <span className="text-[11px] font-bold text-rose-600">
                        ✕ Échoué
                      </span>
                    )}
                  </div>
                </div>
              )}
            </div>
          );
        })}

        {/* Optimistic User Message Bubble (0-ms instant feedback) */}
        {optimisticText && !(state.messages || []).slice(-2).some((m) => m.sender === 'user' && m.body === optimisticText) && (
          <div className="flex flex-col items-end">
            <div className="max-w-[86%] rounded-2xl rounded-br-md bg-slate-900 px-3.5 py-2.5 text-[13.5px] leading-relaxed text-white sc-solid-white opacity-90 dark:bg-blue-600">
              <p className="whitespace-pre-wrap break-words">{optimisticText}</p>
            </div>
          </div>
        )}

        {/* Natural Typing Bubble */}
        {sending && (
          <div className="flex items-end gap-2">
            <CoachAvatar
              name={state.coachName}
              avatarDataUrl={state.avatarDataUrl}
              moodState={state.moodState}
              size="sm"
              showRing={false}
            />
            <div className="rounded-2xl rounded-bl-md border border-slate-200/80 bg-white px-3.5 py-2.5 text-xs text-slate-400 dark:border-white/[0.08] dark:bg-[#171c28]">
              <span className="inline-flex items-center gap-1">
                <Sparkles className="h-3 w-3 animate-pulse" />
                {state.coachName} écrit...
              </span>
            </div>
          </div>
        )}

        {inlineNotice && (
          <div className="mx-auto max-w-xs rounded-xl bg-rose-50 px-3 py-2 text-center text-[11px] font-medium text-rose-700 dark:bg-rose-500/15 dark:text-rose-200">
            {inlineNotice}
          </div>
        )}
        <div ref={endRef} />
      </div>

      {/* Quick Chips + SMS Composer */}
      <div className="border-t border-slate-200/80 bg-white px-3 pb-2.5 pt-2 dark:border-white/[0.08] dark:bg-[#11151e]">
        <div className="mb-2 flex gap-1.5 overflow-x-auto pb-0.5">
          {quickChips.map((chip) => (
            <button
              key={chip}
              type="button"
              disabled={sending}
              onClick={() => void sendText(chip)}
              className="shrink-0 rounded-full border border-slate-200 bg-slate-50 px-3 py-1 text-[11px] font-medium text-slate-700 transition active:scale-95 dark:border-white/10 dark:bg-white/[0.05] dark:text-slate-200"
            >
              {chip}
            </button>
          ))}
        </div>

        <form
          onSubmit={(e) => {
            e.preventDefault();
            void sendText(draft);
          }}
          className="flex items-end gap-2"
        >
          <input
            type="text"
            value={draft}
            onChange={(e) => setDraft(e.target.value)}
            placeholder={`Écrire à ${state.coachName}...`}
            disabled={sending}
            className="min-w-0 flex-1 rounded-2xl border border-slate-200 bg-slate-50 px-4 py-2.5 text-sm text-slate-900 outline-none focus:border-slate-900 dark:border-white/10 dark:bg-white/[0.05] dark:text-white dark:focus:border-blue-500"
          />
          <button
            type="submit"
            disabled={sending || !draft.trim()}
            className="flex h-10 w-10 shrink-0 items-center justify-center rounded-full bg-slate-900 text-white sc-solid-white transition active:scale-95 disabled:opacity-40 dark:bg-blue-600"
            aria-label="Envoyer"
          >
            <Send className="h-4 w-4" />
          </button>
        </form>
      </div>
    </div>
  );
};
