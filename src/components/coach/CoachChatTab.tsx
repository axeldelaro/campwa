import React, { useEffect, useMemo, useRef, useState } from 'react';
import {
  Camera,
  Check,
  CheckCheck,
  Clock,
  CreditCard,
  Mic,
  MicOff,
  ScrollText,
  Send,
  Snowflake,
  Target,
  X,
} from 'lucide-react';
import { SentinelNative } from '../../native/sentinelPlugin';
import type { CoachChallengeItem, CoachContractItem, CoachQuoteItem, CoachState } from '../../types/coach';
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
  const [capturingProof, setCapturingProof] = useState(false);
  const [listeningVoice, setListeningVoice] = useState(false);
  const [actionBusyId, setActionBusyId] = useState<string | null>(null);
  const [playingVoiceId, setPlayingVoiceId] = useState<string | null>(null);
  const [expandedTranscriptId, setExpandedTranscriptId] = useState<string | null>(null);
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

  const contractsById = useMemo(() => {
    const map = new Map<string, CoachContractItem>();
    for (const c of state.contracts || []) map.set(c.id, c);
    return map;
  }, [state.contracts]);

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
  }, [state.messages?.length, state.isCoachTyping, sending, optimisticText]);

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

  const handleSignContract = async (contractId: string) => {
    setActionBusyId(contractId);
    setInlineNotice(null);
    try {
      const next = await SentinelNative.signCoachContract({ contractId });
      onStateUpdated(next);
    } catch (err) {
      setInlineNotice(err instanceof Error ? err.message : 'Signature impossible.');
    } finally {
      setActionBusyId(null);
    }
  };

  const handleDeclineContract = async (contractId: string) => {
    setActionBusyId(contractId);
    setInlineNotice(null);
    try {
      const next = await SentinelNative.declineCoachContract({ contractId });
      onStateUpdated(next);
    } catch (err) {
      setInlineNotice(err instanceof Error ? err.message : 'Action impossible.');
    } finally {
      setActionBusyId(null);
    }
  };

  const handleCapturePhotoProof = async () => {
    if (capturingProof || sending) return;
    setCapturingProof(true);
    setInlineNotice(null);
    const cap = draft.trim();
    try {
      const next = await SentinelNative.captureCoachPhotoProof({ caption: cap });
      setDraft('');
      onStateUpdated(next);
    } catch (err) {
      const msg = err instanceof Error ? err.message : '';
      if (msg && !msg.toLowerCase().includes('annul')) {
        setInlineNotice(msg);
      }
    } finally {
      setCapturingProof(false);
    }
  };

  const handleToggleVoiceDictation = () => {
    const SpeechRec =
      (window as unknown as { SpeechRecognition?: new () => any; webkitSpeechRecognition?: new () => any })
        .SpeechRecognition ||
      (window as unknown as { webkitSpeechRecognition?: new () => any }).webkitSpeechRecognition;
    if (!SpeechRec) {
      setInlineNotice('Dictée vocale indisponible sur cette WebView.');
      return;
    }
    if (listeningVoice) return;
    try {
      const rec = new SpeechRec();
      rec.lang = 'fr-FR';
      rec.interimResults = false;
      rec.maxAlternatives = 1;
      setListeningVoice(true);
      rec.onresult = (ev: any) => {
        const transcript = ev?.results?.[0]?.[0]?.transcript || '';
        if (transcript) {
          setDraft((prev) => (prev ? `${prev} ${transcript}` : transcript));
        }
      };
      rec.onerror = () => setListeningVoice(false);
      rec.onend = () => setListeningVoice(false);
      rec.start();
    } catch {
      setListeningVoice(false);
    }
  };

  const moodAccent = getMoodAccent(state.moodState);
  const frozen = state.spendingFreezeUntilMs > Date.now();
  const hasPendingCheckin = Boolean(state.pendingCheckinQuestion && state.pendingCheckinDeadlineMs > 0);
  const isTypingNow = Boolean(state.isCoachTyping);
  const isDeliberating = Boolean(state.isCouncilDeliberating);
  const activeCouncil = useMemo(
    () => (state.councilEnabled ? (state.councilMembers || []).filter((m) => m.enabled) : []),
    [state.councilEnabled, state.councilMembers]
  );
  const councilById = useMemo(() => {
    const map = new Map<string, (typeof activeCouncil)[number]>();
    for (const m of state.councilMembers || []) map.set(m.id, m);
    return map;
  }, [state.councilMembers]);
  const messages = state.messages || [];
  const lastUserMsgId = useMemo(() => {
    for (let i = messages.length - 1; i >= 0; i -= 1) {
      if (messages[i].sender === 'user') return messages[i].id;
    }
    return null;
  }, [messages]);
  const quickChips = [
    'Gèle mon écran 25s',
    'Envoie une photo',
    'Envoie une vidéo',
    'Appelle-moi',
    'Prends la main Live',
    'Quitte ou double',
  ];

  const chatThemeClass =
    state.chatTheme === 'obsidian'
      ? 'bg-[#090c12]'
      : state.chatTheme === 'velvet'
        ? 'bg-gradient-to-b from-[#170e18] via-[#110d17] to-[#0b0e14]'
        : 'bg-[#f5f6f8] dark:bg-[#0b0e14]';

  return (
    <div className={`relative flex h-[calc(100dvh-64px)] flex-col overflow-hidden ${chatThemeClass}`}>
      {/* Subtle Portrait Blur Wallpaper Mode */}
      {(state.chatTheme === 'portrait_blur' || state.chatTheme === 'folder_blur') && state.avatarDataUrl && (
        <div
          className="pointer-events-none absolute inset-0 bg-cover bg-center opacity-15 blur-xl scale-110"
          style={{ backgroundImage: `url(${state.avatarDataUrl})` }}
        />
      )}
      {/* Authentic SMS / Multi-Persona Council Conversation Top Bar */}
      <div className="sticky top-0 z-20 flex items-center justify-between gap-3 border-b border-slate-200/80 bg-white/95 px-4 pb-3 pt-[max(0.75rem,env(safe-area-inset-top))] backdrop-blur-md dark:border-white/[0.08] dark:bg-[#11151e]/95">
        <div className="flex min-w-0 items-center gap-3">
          {activeCouncil.length >= 2 ? (
            <div className="flex shrink-0 -space-x-2.5">
              {activeCouncil.slice(0, 3).map((m) => (
                <div key={m.id} className="rounded-full ring-2 ring-white dark:ring-[#11151e]">
                  <CoachAvatar
                    name={m.name}
                    avatarDataUrl={m.avatarDataUrl}
                    moodState={state.moodState}
                    size="sm"
                    showRing={false}
                  />
                </div>
              ))}
            </div>
          ) : (
            <CoachAvatar
              name={state.coachName}
              avatarDataUrl={state.avatarDataUrl}
              moodState={state.moodState}
              size="md"
            />
          )}
          <div className="min-w-0">
            <div className="flex items-center gap-1.5">
              <h1 className="truncate text-[15px] font-bold text-slate-900 dark:text-white">
                {activeCouncil.length >= 2
                  ? `Conseil (${activeCouncil.map((m) => m.name).join(', ')})`
                  : state.coachName}
              </h1>
              <span className={`h-2 w-2 shrink-0 rounded-full ${moodAccent.dot}`} />
            </div>
            <p
              className={`truncate text-[11px] font-medium ${
                isDeliberating
                  ? 'text-violet-600 dark:text-violet-400 font-semibold animate-pulse'
                  : isTypingNow
                    ? 'text-emerald-600 dark:text-emerald-400 font-semibold'
                    : 'text-slate-500 dark:text-slate-400'
              }`}
            >
              {isDeliberating ? (
                state.presenceStatus || 'Délibération en privé...'
              ) : isTypingNow ? (
                'écrit...'
              ) : (
                <>
                  {state.presenceStatus || state.postureLabel || state.moodLabel}
                  {state.loyaltyDiscountPct > 0 ? ` · -${state.loyaltyDiscountPct}%` : ''}
                  {state.activePasses.length > 0 ? ` · ${state.activePasses.length} pass` : ''}
                </>
              )}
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

      {/* Austerity Mode Banner */}
      {state.austerityModeActive && (
        <div className="flex items-center justify-center gap-1.5 bg-amber-600 px-3 py-1.5 text-[11px] font-semibold text-white sc-solid-white">
          <span>⚠️ Mode Austérité actif (+35% tarifs) — valide un défi pour le lever</span>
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
      <div className="flex-1 overflow-y-auto px-3.5 py-4">
        {messages.map((msg, msgIdx) => {
          const isUser = msg.sender === 'user';
          const prev = msgIdx > 0 ? messages[msgIdx - 1] : null;
          const next = msgIdx < messages.length - 1 ? messages[msgIdx + 1] : null;
          const speakerKey = isUser ? 'user' : (msg.speakerId || 'lead');
          const prevKey = prev ? (prev.sender === 'user' ? 'user' : (prev.speakerId || 'lead')) : null;
          const nextKey = next ? (next.sender === 'user' ? 'user' : (next.speakerId || 'lead')) : null;
          const groupedWithPrev = Boolean(
            prev && prevKey === speakerKey && Math.abs(msg.timestamp - prev.timestamp) < 120_000
          );
          const groupedWithNext = Boolean(
            next && nextKey === speakerKey && Math.abs(next.timestamp - msg.timestamp) < 120_000
          );
          const speakerObj = !isUser && msg.speakerId ? councilById.get(msg.speakerId) : undefined;
          const speakerLabel = speakerObj?.name || msg.speakerName || state.coachName;
          const speakerAvatar = speakerObj?.avatarDataUrl ?? state.avatarDataUrl;
          const showSpeakerHeader = !isUser && activeCouncil.length >= 2 && !groupedWithPrev;
          const showCoachAvatar = !isUser && !groupedWithNext;
          const isRead = (msg.readAt || 0) > 0;
          const isLatestUserMsg = isUser && msg.id === lastUserMsgId;
          const quote = msg.quoteId ? quotesById.get(msg.quoteId) : undefined;
          const chal = msg.challengeId ? challengesById.get(msg.challengeId) : undefined;
          const contract = msg.contractId ? contractsById.get(msg.contractId) : undefined;
          const badges = (msg.actions || []).filter((b) => Boolean(b && b.trim()));

          return (
            <div
              key={msg.id}
              className={`flex flex-col ${isUser ? 'items-end' : 'items-start'} ${
                groupedWithPrev ? 'mt-1' : msgIdx > 0 ? 'mt-3' : ''
              } ${msg.reaction ? 'mb-2.5' : ''}`}
            >
              {showSpeakerHeader && (
                <div className="mb-1 ml-10 flex items-center gap-1.5">
                  <span className="text-[11px] font-bold text-slate-700 dark:text-slate-300">
                    {speakerLabel}
                  </span>
                  {speakerObj?.roleLabel && (
                    <span className="rounded bg-slate-200/80 px-1.5 py-0.5 text-[9.5px] font-semibold text-slate-600 dark:bg-white/10 dark:text-slate-400">
                      {speakerObj.roleLabel}
                    </span>
                  )}
                </div>
              )}
              <div className={`flex max-w-[86%] items-end gap-2 ${isUser ? 'flex-row-reverse' : 'flex-row'}`}>
                {!isUser && (
                  showCoachAvatar ? (
                    <CoachAvatar
                      name={speakerLabel}
                      avatarDataUrl={speakerAvatar}
                      moodState={msg.moodState}
                      size="sm"
                      showRing={false}
                    />
                  ) : (
                    <div className="w-8 shrink-0" />
                  )
                )}
                <div
                  className={`relative rounded-2xl px-3.5 py-2.5 text-[13.5px] leading-relaxed shadow-xs ${
                    isUser
                      ? 'rounded-br-md bg-slate-900 text-white sc-solid-white dark:bg-blue-600'
                      : `${groupedWithNext ? 'rounded-bl-xl' : 'rounded-bl-md'} border border-slate-200/80 bg-white text-slate-900 dark:border-white/[0.08] dark:bg-[#171c28] dark:text-slate-100`
                  }`}
                >
                  {msg.imageThumb && (
                    <div className="mb-1.5 overflow-hidden rounded-xl border border-white/15">
                      <img
                        src={msg.imageThumb}
                        alt="Preuve photo"
                        className="max-h-48 w-full object-cover"
                      />
                      {msg.proofStatus && (
                        <div
                          className={`px-2 py-1 text-[10px] font-bold text-center ${
                            msg.proofStatus === 'approved'
                              ? 'bg-emerald-600/90 text-white'
                              : msg.proofStatus === 'rejected'
                                ? 'bg-rose-600/90 text-white'
                                : 'bg-black/60 text-white/90'
                          }`}
                        >
                          {msg.proofStatus === 'approved' && '✓ Preuve vérifiée par Vision IA'}
                          {msg.proofStatus === 'rejected' && '✕ Preuve refusée'}
                          {msg.proofStatus === 'pending' && '🔍 Analyse Vision en cours...'}
                        </div>
                      )}
                    </div>
                  )}
                  {msg.isRetracted ? (
                    <p className="italic text-xs text-slate-400 dark:text-slate-500">
                      ⊘ {msg.body}
                    </p>
                  ) : msg.voiceNoteText ? (
                    <div className="space-y-1.5 min-w-[205px]">
                      <div className="flex items-center gap-2.5">
                        <button
                          type="button"
                          onClick={() => {
                            if (playingVoiceId === msg.id) {
                              setPlayingVoiceId(null);
                              void SentinelNative.stopCoachVoiceNote().catch(() => {});
                            } else {
                              setPlayingVoiceId(msg.id);
                              void SentinelNative.playCoachVoiceNote({
                                text: msg.voiceNoteText || msg.body,
                                speakerId: msg.speakerId || 'lead',
                                speakerName: msg.speakerName || state.coachName,
                              }).catch(() => {});
                              const estMs = Math.min(18_000, Math.max(3_500, (msg.voiceNoteText?.length || 40) * 65));
                              window.setTimeout(() => {
                                setPlayingVoiceId((cur) => (cur === msg.id ? null : cur));
                              }, estMs);
                            }
                          }}
                          className="flex h-8 w-8 shrink-0 items-center justify-center rounded-full bg-rose-600 text-xs font-bold text-white sc-solid-white shadow-xs active:scale-95"
                        >
                          {playingVoiceId === msg.id ? '■' : '▶'}
                        </button>
                        <div className="min-w-0 flex-1">
                          <div className="flex items-end gap-[2.5px] h-5">
                            {[5, 11, 8, 16, 12, 6, 14, 18, 9, 13, 7, 15, 10, 6, 12, 8].map((h, bIdx) => (
                              <span
                                key={bIdx}
                                style={{ height: `${h}px` }}
                                className={`w-[3px] rounded-full transition-colors ${
                                  playingVoiceId === msg.id
                                    ? 'bg-rose-500 animate-pulse'
                                    : 'bg-slate-400/70 dark:bg-slate-500'
                                }`}
                              />
                            ))}
                          </div>
                          <div className="mt-0.5 flex items-center justify-between text-[10px] text-slate-400">
                            <span>🎙 Message vocal · 0:{Math.max(4, Math.min(59, Math.round((msg.voiceNoteText.length || 40) / 14))).toString().padStart(2, '0')}</span>
                            <button
                              type="button"
                              onClick={() =>
                                setExpandedTranscriptId((cur) => (cur === msg.id ? null : msg.id))
                              }
                              className="font-semibold text-rose-500 hover:underline"
                            >
                              {expandedTranscriptId === msg.id ? 'Masquer' : 'Lire'}
                            </button>
                          </div>
                        </div>
                      </div>
                      {expandedTranscriptId === msg.id && (
                        <p className="border-t border-slate-200/70 pt-1.5 text-[11.5px] italic text-slate-600 dark:border-white/10 dark:text-slate-300">
                          « {msg.voiceNoteText} »
                        </p>
                      )}
                    </div>
                  ) : (
                    <p className="whitespace-pre-wrap break-words">{msg.body}</p>
                  )}
                  {(!groupedWithNext || isUser) && (
                    <div
                      className={`mt-1 flex items-center justify-end gap-1 text-[10px] ${
                        isUser ? 'text-white/65' : 'text-slate-400 dark:text-slate-500'
                      }`}
                    >
                      <span>{formatTime(msg.timestamp)}</span>
                      {isUser && (
                        isRead ? (
                          <span className="inline-flex items-center gap-0.5 text-sky-300">
                            <CheckCheck className="h-3 w-3" />
                            {isLatestUserMsg && <span className="font-semibold">Vu</span>}
                          </span>
                        ) : (
                          <Check className="h-3 w-3 text-white/55" />
                        )
                      )}
                    </div>
                  )}
                  {msg.reaction && (
                    <span
                      className={`absolute -bottom-2.5 ${
                        isUser ? 'left-2' : 'right-2'
                      } inline-flex h-5 min-w-[20px] items-center justify-center rounded-full border border-slate-200 bg-white px-1.5 text-[11px] leading-none shadow-xs dark:border-white/15 dark:bg-[#1d2433]`}
                    >
                      {msg.reaction}
                    </span>
                  )}
                </div>
              </div>

              {/* Subtle Executed Control Action Pills (Highlight ⚠️ failures clearly!) */}
              {!isUser && badges.length > 0 && (
                <div className="mt-1.5 ml-10 flex max-w-[82%] flex-wrap gap-1">
                  {badges.map((b, idx) => {
                    const isWarn = b.trim().startsWith('⚠️');
                    return (
                      <span
                        key={`${msg.id}-b-${idx}`}
                        className={`rounded-full border px-2.5 py-0.5 text-[10.5px] font-semibold ${
                          isWarn
                            ? 'border-amber-300 bg-amber-50 text-amber-800 dark:border-amber-500/35 dark:bg-amber-500/15 dark:text-amber-200'
                            : 'border-slate-200/90 bg-slate-100/90 text-slate-700 dark:border-white/10 dark:bg-white/[0.06] dark:text-slate-300'
                        }`}
                      >
                        {b}
                      </span>
                    );
                  })}
                </div>
              )}

              {/* V45 Interactive Negotiation / Dilemma Choice Chips */}
              {!isUser && Array.isArray(msg.choices) && msg.choices.length > 0 && msgIdx >= messages.length - 3 && (
                <div className="mt-2 ml-10 flex max-w-[86%] flex-wrap gap-1.5">
                  {msg.choices.slice(0, 3).map((choice, cIdx) => (
                    <button
                      key={`${msg.id}-ch-${cIdx}`}
                      type="button"
                      disabled={sending}
                      onClick={() => void sendText(choice)}
                      className="rounded-xl border border-rose-200 bg-rose-50/90 px-3 py-1.5 text-[11.5px] font-bold text-rose-800 shadow-xs transition active:scale-95 disabled:opacity-45 dark:border-rose-500/35 dark:bg-rose-500/15 dark:text-rose-200"
                    >
                      {choice}
                    </button>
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
                    Tarif :{' '}
                    <span className="text-slate-900 dark:text-white">
                      {quote.effectivePrice ?? quote.price} {state.currencyLabel}
                    </span>
                  </p>
                  {quote.quoteMode === 'escalating' && quote.status === 'pending' && (
                    <p className="mt-1 text-[10.5px] font-bold text-rose-600 dark:text-rose-400 animate-pulse">
                      ⏱ Prix sous pression : +15 % toutes les 20 s si tu hésites
                    </p>
                  )}
                  {quote.quoteMode === 'time_debt' && (quote.debtLockMin || 0) > 0 && (
                    <p className="mt-1 rounded-lg bg-amber-50 px-2 py-1 text-[10.5px] font-bold text-amber-800 dark:bg-amber-500/15 dark:text-amber-300">
                      ⚖️ Dette ce soir : verrouillage {quote.debtLockMin} min dès {quote.debtStartHour || 20}h00
                    </p>
                  )}

                  {quote.status === 'pending' ? (
                    <div className="mt-2.5 flex gap-2">
                      <button
                        type="button"
                        disabled={actionBusyId === quote.id || frozen || state.balance < (quote.effectivePrice ?? quote.price)}
                        onClick={() => void handleAcceptQuote(quote.id)}
                        className="inline-flex flex-1 items-center justify-center gap-1 rounded-xl bg-slate-900 px-3 py-2 text-xs font-bold text-white sc-solid-white disabled:opacity-40 dark:bg-emerald-600"
                      >
                        <Check className="h-3.5 w-3.5" />
                        <span>
                          {state.balance < (quote.effectivePrice ?? quote.price)
                            ? 'Solde insuffisant'
                            : `Payer ${quote.effectivePrice ?? quote.price} ${state.currencyLabel}`}
                        </span>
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

              {/* Interactive Signed Multi-Day Contract Card */}
              {!isUser && contract && (
                <div className="mt-2 ml-10 w-[82%] max-w-xs rounded-2xl border border-amber-300/90 bg-amber-50/85 p-3 shadow-xs dark:border-amber-500/35 dark:bg-amber-500/15">
                  <div className="flex items-center justify-between gap-2">
                    <div className="flex items-center gap-1.5 text-xs font-bold text-amber-950 dark:text-amber-200">
                      <ScrollText className="h-3.5 w-3.5 shrink-0 text-amber-600 dark:text-amber-400" />
                      <span className="truncate">{contract.title}</span>
                    </div>
                    <span className="shrink-0 rounded-full bg-amber-600 px-2 py-0.5 text-[10.5px] font-bold text-white sc-solid-white">
                      {contract.durationHours}h
                    </span>
                  </div>
                  <p className="mt-1 text-[11px] text-amber-900/85 dark:text-amber-100/80">
                    {contract.description}
                  </p>
                  <div className="mt-2 flex flex-wrap gap-1.5 text-[10.5px] font-bold">
                    <span className="rounded-lg bg-emerald-600/15 px-2 py-0.5 text-emerald-800 dark:text-emerald-300">
                      +{contract.rewardCredits} {state.currencyLabel} · -{contract.rewardDiscountPct}%
                    </span>
                    <span className="rounded-lg bg-rose-600/15 px-2 py-0.5 text-rose-700 dark:text-rose-300">
                      Échec : -{contract.penaltyCredits} {state.currencyLabel}
                    </span>
                  </div>
                  {contract.status === 'proposed' ? (
                    <div className="mt-2.5 flex gap-2">
                      <button
                        type="button"
                        disabled={actionBusyId === contract.id}
                        onClick={() => void handleSignContract(contract.id)}
                        className="flex-1 rounded-xl bg-slate-900 px-3 py-2 text-xs font-bold text-white sc-solid-white dark:bg-amber-500 dark:text-slate-950"
                      >
                        ✍️ Signer le contrat
                      </button>
                      <button
                        type="button"
                        disabled={actionBusyId === contract.id}
                        onClick={() => void handleDeclineContract(contract.id)}
                        className="rounded-xl border border-amber-300 px-3 py-2 text-xs font-semibold text-amber-900 dark:border-amber-500/30 dark:text-amber-200"
                      >
                        <X className="h-3.5 w-3.5" />
                      </button>
                    </div>
                  ) : (
                    <p className="mt-2 text-[11px] font-bold text-amber-800 dark:text-amber-300">
                      {contract.status === 'active' && '🔒 Contrat signé et actif'}
                      {contract.status === 'completed' && '🏆 Contrat honoré !'}
                      {contract.status === 'broken' && '✕ Contrat rompu'}
                      {contract.status === 'declined' && 'Refusé'}
                    </p>
                  )}
                </div>
              )}
            </div>
          );
        })}

        {/* Optimistic User Message Bubble (0-ms instant feedback before SQLite save) */}
        {optimisticText && !messages.slice(-2).some((m) => m.sender === 'user' && m.body === optimisticText) && (
          <div className="mt-3 flex flex-col items-end">
            <div className="max-w-[86%] rounded-2xl rounded-br-md bg-slate-900 px-3.5 py-2.5 text-[13.5px] leading-relaxed text-white sc-solid-white opacity-90 dark:bg-blue-600">
              <p className="whitespace-pre-wrap break-words">{optimisticText}</p>
              <div className="mt-1 flex items-center justify-end gap-1 text-[10px] text-white/55">
                <Check className="h-3 w-3" />
              </div>
            </div>
          </div>
        )}

        {/* Closed Private Deliberation Indicator (never shows internal debate!) */}
        {isDeliberating && !isTypingNow && (
          <div className="mt-2.5 flex items-center gap-2">
            <div className="rounded-2xl border border-violet-200/80 bg-violet-50/90 px-3.5 py-2 text-[11.5px] font-semibold text-violet-800 dark:border-violet-500/30 dark:bg-violet-500/15 dark:text-violet-200 animate-pulse">
              🔒 {state.presenceStatus || 'Le Conseil délibère en privé...'}
            </div>
          </div>
        )}

        {/* Realistic Animated 3-Dot SMS Typing Indicator (triggers right after "Vu ✓✓"!) */}
        {isTypingNow && (
          <div className="mt-2.5 flex items-end gap-2">
            <CoachAvatar
              name={state.coachName}
              avatarDataUrl={state.avatarDataUrl}
              moodState={state.moodState}
              size="sm"
              showRing={false}
            />
            <div className="flex items-center gap-1 rounded-2xl rounded-bl-md border border-slate-200/80 bg-white px-4 py-3 shadow-xs dark:border-white/[0.08] dark:bg-[#171c28]">
              <span className="h-1.5 w-1.5 animate-bounce rounded-full bg-slate-400 [animation-delay:0ms] dark:bg-slate-400" />
              <span className="h-1.5 w-1.5 animate-bounce rounded-full bg-slate-400 [animation-delay:150ms] dark:bg-slate-400" />
              <span className="h-1.5 w-1.5 animate-bounce rounded-full bg-slate-400 [animation-delay:300ms] dark:bg-slate-400" />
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

      {/* Quick Chips + @Mention Lobbying Chips + SMS Composer */}
      <div className="relative z-10 border-t border-slate-200/80 bg-white px-3 pb-2.5 pt-2 dark:border-white/[0.08] dark:bg-[#11151e]">
        <div className="mb-2 flex gap-1.5 overflow-x-auto pb-0.5">
          {activeCouncil.length >= 2 &&
            activeCouncil.map((m) => (
              <button
                key={`at-${m.id}`}
                type="button"
                disabled={sending}
                onClick={() => setDraft((prev) => (prev.startsWith(`@${m.name}`) ? prev : `@${m.name} ${prev}`))}
                className="shrink-0 rounded-full border border-violet-200 bg-violet-50 px-2.5 py-1 text-[11px] font-bold text-violet-700 transition active:scale-95 dark:border-violet-500/30 dark:bg-violet-500/15 dark:text-violet-300"
              >
                @{m.name}
              </button>
            ))}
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
          className="flex items-end gap-1.5"
        >
          <button
            type="button"
            disabled={sending || capturingProof}
            onClick={() => void handleCapturePhotoProof()}
            className="flex h-10 w-10 shrink-0 items-center justify-center rounded-full border border-slate-200 bg-slate-50 text-slate-700 transition active:scale-95 disabled:opacity-40 dark:border-white/10 dark:bg-white/[0.06] dark:text-slate-200"
            title="Envoyer une preuve photo en direct (Vision IA)"
            aria-label="Preuve photo"
          >
            <Camera className={`h-4 w-4 ${capturingProof ? 'animate-pulse text-blue-600' : ''}`} />
          </button>
          <input
            type="text"
            value={draft}
            onChange={(e) => setDraft(e.target.value)}
            placeholder={
              capturingProof
                ? 'Analyse photo Vision IA...'
                : state.awaitingJustification
                  ? `Réponds franchement à ${state.coachName}...`
                  : `Écrire à ${state.coachName}...`
            }
            disabled={sending || capturingProof}
            className="min-w-0 flex-1 rounded-2xl border border-slate-200 bg-slate-50 px-3.5 py-2.5 text-sm text-slate-900 outline-none focus:border-slate-900 dark:border-white/10 dark:bg-white/[0.05] dark:text-white dark:focus:border-blue-500"
          />
          <button
            type="button"
            disabled={sending || capturingProof}
            onClick={handleToggleVoiceDictation}
            className={`flex h-10 w-10 shrink-0 items-center justify-center rounded-full border transition active:scale-95 ${
              listeningVoice
                ? 'border-rose-500 bg-rose-500 text-white sc-solid-white animate-pulse'
                : 'border-slate-200 bg-slate-50 text-slate-600 dark:border-white/10 dark:bg-white/[0.06] dark:text-slate-300'
            }`}
            title="Dictée vocale"
            aria-label="Dictée vocale"
          >
            {listeningVoice ? <MicOff className="h-4 w-4" /> : <Mic className="h-4 w-4" />}
          </button>
          <button
            type="submit"
            disabled={sending || capturingProof || !draft.trim()}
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
