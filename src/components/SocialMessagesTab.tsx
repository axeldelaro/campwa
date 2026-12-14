import React, { useMemo, useState } from 'react';
import {
  AlertTriangle,
  ArrowLeft,
  Bell,
  Check,
  Film,
  Image as ImageIcon,
  MessageSquare,
  Mic,
  Paperclip,
  Plus,
  RefreshCw,
  Search,
  Send,
  Trash2,
  X,
} from 'lucide-react';
import type {
  DataSocialMessagesMsg,
  DataSocialThreadsMsg,
  SocialThreadItem,
} from '../types/sentinel';

interface SocialMessagesTabProps {
  threadsData: DataSocialThreadsMsg | null;
  messagesData: DataSocialMessagesMsg | null;
  loadingThreads: boolean;
  loadingMessages: boolean;
  replyFeedback: { ok: boolean; text: string } | null;
  onDismissReplyFeedback: () => void;
  onRefreshThreads: (appFilter?: string) => Promise<void>;
  onOpenThread: (thread: SocialThreadItem) => Promise<void>;
  onReplyThread: (threadKey: string, body: string) => Promise<void>;
  onSaveKeywords: (keywords: string[]) => Promise<void>;
  onClearArchive: () => Promise<void>;
}

function appBadgeColor(appLabel: string): string {
  const low = appLabel.toLowerCase();
  if (low.includes('whatsapp'))
    return 'border-emerald-200 bg-emerald-50 text-emerald-700 dark:border-emerald-500/30 dark:bg-emerald-500/15 dark:text-emerald-300';
  if (low.includes('instagram'))
    return 'border-pink-200 bg-pink-50 text-pink-700 dark:border-pink-500/30 dark:bg-pink-500/15 dark:text-pink-300';
  if (low.includes('snapchat'))
    return 'border-amber-200 bg-amber-50 text-amber-800 dark:border-amber-400/30 dark:bg-amber-400/15 dark:text-amber-200';
  if (low.includes('discord'))
    return 'border-indigo-200 bg-indigo-50 text-indigo-700 dark:border-indigo-400/30 dark:bg-indigo-500/15 dark:text-indigo-300';
  if (low.includes('messenger'))
    return 'border-blue-200 bg-blue-50 text-blue-700 dark:border-sky-500/30 dark:bg-sky-500/15 dark:text-sky-300';
  if (low.includes('tiktok'))
    return 'border-purple-200 bg-purple-50 text-purple-700 dark:border-fuchsia-500/30 dark:bg-fuchsia-500/15 dark:text-fuchsia-300';
  if (low.includes('telegram'))
    return 'border-cyan-200 bg-cyan-50 text-cyan-700 dark:border-cyan-500/30 dark:bg-cyan-500/15 dark:text-cyan-300';
  return 'border-gray-200 bg-gray-100 text-gray-700 dark:border-white/15 dark:bg-white/10 dark:text-gray-200';
}

function renderMediaPill(mediaType?: string) {
  if (!mediaType) return null;
  switch (mediaType) {
    case 'photo':
      return (
        <span className="inline-flex items-center gap-1 rounded bg-blue-50 px-1.5 py-0.5 text-[10px] font-medium text-blue-700 dark:bg-sky-500/15 dark:text-sky-300">
          <ImageIcon className="h-2.5 w-2.5" />
          Photo
        </span>
      );
    case 'audio':
      return (
        <span className="inline-flex items-center gap-1 rounded bg-violet-50 px-1.5 py-0.5 text-[10px] font-medium text-violet-700 dark:bg-violet-500/15 dark:text-violet-300">
          <Mic className="h-2.5 w-2.5" />
          Vocal
        </span>
      );
    case 'video':
      return (
        <span className="inline-flex items-center gap-1 rounded bg-purple-50 px-1.5 py-0.5 text-[10px] font-medium text-purple-700 dark:bg-fuchsia-500/15 dark:text-fuchsia-300">
          <Film className="h-2.5 w-2.5" />
          Vidéo
        </span>
      );
    default:
      return (
        <span className="inline-flex items-center gap-1 rounded bg-gray-100 px-1.5 py-0.5 text-[10px] font-medium text-gray-600 dark:bg-white/10 dark:text-gray-300">
          <Paperclip className="h-2.5 w-2.5" />
          Fichier
        </span>
      );
  }
}

function formatShortTime(ts: number): string {
  if (!ts) return '';
  const d = new Date(ts);
  const now = new Date();
  const sameDay =
    d.getDate() === now.getDate() &&
    d.getMonth() === now.getMonth() &&
    d.getFullYear() === now.getFullYear();
  if (sameDay) {
    return d.toLocaleTimeString('fr-FR', { hour: '2-digit', minute: '2-digit' });
  }
  return `${d.toLocaleDateString('fr-FR', { day: '2-digit', month: '2-digit' })} ${d.toLocaleTimeString(
    'fr-FR',
    { hour: '2-digit', minute: '2-digit' }
  )}`;
}

export const SocialMessagesTab: React.FC<SocialMessagesTabProps> = ({
  threadsData,
  messagesData,
  loadingThreads,
  loadingMessages,
  replyFeedback,
  onDismissReplyFeedback,
  onRefreshThreads,
  onOpenThread,
  onReplyThread,
  onSaveKeywords,
  onClearArchive,
}) => {
  const [selectedApp, setSelectedApp] = useState<string>('');
  const [search, setSearch] = useState('');
  const [activeThread, setActiveThread] = useState<SocialThreadItem | null>(null);
  const [replyText, setReplyText] = useState('');
  const [sendingReply, setSendingReply] = useState(false);

  const [showKeywords, setShowKeywords] = useState(false);
  const [newKeyword, setNewKeyword] = useState('');
  const [savingKw, setSavingKw] = useState(false);
  const [confirmClear, setConfirmClear] = useState(false);

  const threads = threadsData?.threads ?? [];
  const apps = threadsData?.apps ?? [];
  const keywords = threadsData?.keywords ?? [];
  const hasAccess = threadsData?.hasNotificationAccess ?? true;

  const filteredThreads = useMemo(() => {
    const q = search.trim().toLowerCase();
    return threads.filter((t) => {
      if (selectedApp && t.appLabel.toLowerCase() !== selectedApp.toLowerCase()) return false;
      if (!q) return true;
      return (
        t.sender.toLowerCase().includes(q) ||
        (t.lastAuthor || '').toLowerCase().includes(q) ||
        t.snippet.toLowerCase().includes(q) ||
        t.appLabel.toLowerCase().includes(q)
      );
    });
  }, [threads, selectedApp, search]);

  const activeMessages =
    activeThread && messagesData?.threadKey === activeThread.threadKey
      ? messagesData.messages
      : [];
  const canReplyActive =
    activeThread && messagesData?.threadKey === activeThread.threadKey
      ? messagesData.canReply
      : Boolean(activeThread?.canReply);

  const handleSelectThread = async (t: SocialThreadItem) => {
    onDismissReplyFeedback();
    setActiveThread(t);
    setReplyText('');
    await onOpenThread(t);
  };

  const handleSendReply = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!activeThread || !replyText.trim() || sendingReply) return;
    setSendingReply(true);
    onDismissReplyFeedback();
    try {
      await onReplyThread(activeThread.threadKey, replyText.trim());
      setReplyText('');
    } finally {
      setSendingReply(false);
    }
  };

  const handleAddKeyword = async (e: React.FormEvent) => {
    e.preventDefault();
    const clean = newKeyword.trim();
    if (!clean || savingKw) return;
    const next = Array.from(new Set([...keywords, clean]));
    setSavingKw(true);
    try {
      await onSaveKeywords(next);
      setNewKeyword('');
    } finally {
      setSavingKw(false);
    }
  };

  const handleRemoveKeyword = async (kw: string) => {
    if (savingKw) return;
    const next = keywords.filter((k) => k !== kw);
    setSavingKw(true);
    try {
      await onSaveKeywords(next);
    } finally {
      setSavingKw(false);
    }
  };

  return (
    <div className="sc-card space-y-3.5 p-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div>
          <h3 className="flex items-center gap-2 text-sm font-semibold text-gray-900 dark:text-white">
            <MessageSquare className="h-4 w-4 text-blue-600 dark:text-blue-400" />
            Réseaux sociaux & Messageries
          </h3>
          <p className="text-[11px] text-gray-500 dark:text-gray-400">
            WhatsApp, Instagram, Snapchat, Discord, Messenger — lecture & réponse directe
          </p>
        </div>

        <div className="flex items-center gap-1.5">
          <button
            type="button"
            onClick={() => setShowKeywords((v) => !v)}
            className={`inline-flex h-8 items-center gap-1.5 rounded-xl border px-2.5 text-xs font-medium transition ${
              showKeywords
                ? 'border-amber-200 bg-amber-50 text-amber-800 dark:border-amber-400/40 dark:bg-amber-500/15 dark:text-amber-200'
                : 'border-gray-200 bg-white text-gray-700 hover:bg-gray-50 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200'
            }`}
          >
            <Bell className="h-3.5 w-3.5" />
            <span>Mots-clés ({keywords.length})</span>
          </button>

          <button
            type="button"
            onClick={() => void onRefreshThreads(selectedApp)}
            disabled={loadingThreads}
            className="inline-flex h-8 items-center gap-1.5 rounded-xl border border-gray-200 bg-white px-2.5 text-xs font-medium text-gray-700 transition hover:bg-gray-50 disabled:opacity-40 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200"
          >
            <RefreshCw className={`h-3.5 w-3.5 ${loadingThreads ? 'animate-spin' : ''}`} />
            <span>Actualiser</span>
          </button>
        </div>
      </div>

      {threadsData && !hasAccess && (
        <div className="flex items-start gap-2.5 rounded-xl border border-amber-200 bg-amber-50 p-3 text-xs text-amber-800 dark:border-amber-500/30 dark:bg-amber-500/10 dark:text-amber-200">
          <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0 text-amber-600 dark:text-amber-400" />
          <div>
            <p className="font-semibold">Accès aux notifications désactivé sur le téléphone</p>
            <p className="mt-0.5 text-[11px] opacity-85">
              Activez « Suivi notifications réseaux sociaux » une fois dans AdminHub sur l’appareil.
            </p>
          </div>
        </div>
      )}

      {showKeywords && (
        <div className="space-y-2.5 rounded-xl border border-amber-200 bg-amber-50/70 p-3 dark:border-amber-500/25 dark:bg-amber-500/[0.06]">
          <div className="flex items-center justify-between text-xs">
            <span className="font-semibold text-amber-900 dark:text-amber-200">
              Alertes sur mots sensibles
            </span>
            <span className="text-[10px] text-amber-700/80 dark:text-amber-300/70">
              Réseaux sociaux & SMS
            </span>
          </div>

          <form onSubmit={handleAddKeyword} className="flex gap-2">
            <input
              type="text"
              value={newKeyword}
              onChange={(e) => setNewKeyword(e.target.value)}
              placeholder="Ex : secret, fugue, harcèlement…"
              maxLength={40}
              className="sc-input flex-1 bg-white dark:bg-[#131720]"
            />
            <button
              type="submit"
              disabled={!newKeyword.trim() || savingKw}
              className="inline-flex shrink-0 items-center gap-1 rounded-xl bg-blue-600 px-3 py-2 text-xs font-semibold text-white sc-solid-white transition hover:bg-blue-700 disabled:opacity-40"
            >
              <Plus className="h-3.5 w-3.5" />
              Ajouter
            </button>
          </form>

          {keywords.length > 0 && (
            <div className="flex flex-wrap gap-1.5">
              {keywords.map((kw) => (
                <span
                  key={kw}
                  className="inline-flex items-center gap-1 rounded-full border border-amber-200 bg-white px-2.5 py-0.5 text-[11px] font-medium text-amber-900 dark:border-amber-500/30 dark:bg-amber-500/15 dark:text-amber-200"
                >
                  {kw}
                  <button
                    type="button"
                    onClick={() => void handleRemoveKeyword(kw)}
                    className="rounded-full p-0.5 hover:bg-amber-100 dark:hover:bg-amber-500/20"
                    title="Retirer"
                  >
                    <X className="h-3 w-3" />
                  </button>
                </span>
              ))}
            </div>
          )}
        </div>
      )}

      {activeThread ? (
        <div className="space-y-3">
          <div className="flex items-center justify-between gap-2 rounded-xl border border-gray-200 bg-gray-50 px-3 py-2 dark:border-white/[0.08] dark:bg-white/[0.03]">
            <div className="flex min-w-0 items-center gap-2">
              <button
                type="button"
                onClick={() => {
                  setActiveThread(null);
                  onDismissReplyFeedback();
                }}
                className="inline-flex items-center gap-1 rounded-lg border border-gray-200 bg-white px-2 py-1 text-xs font-medium text-gray-700 hover:bg-gray-100 dark:border-white/10 dark:bg-white/[0.05] dark:text-gray-200"
              >
                <ArrowLeft className="h-3.5 w-3.5" />
                Retour
              </button>
              <div className="min-w-0">
                <p className="truncate text-xs font-semibold text-gray-900 dark:text-white">
                  {activeThread.sender}
                </p>
                <div className="flex flex-wrap items-center gap-1.5">
                  <span
                    className={`rounded-md border px-1.5 py-0.5 text-[10px] font-medium ${appBadgeColor(
                      activeThread.appLabel
                    )}`}
                  >
                    {activeThread.appLabel}
                  </span>
                  {canReplyActive && (
                    <span className="inline-flex items-center gap-1 text-[10px] font-medium text-emerald-600 dark:text-emerald-400">
                      <Check className="h-3 w-3" />
                      Réponse directe active
                    </span>
                  )}
                </div>
              </div>
            </div>
            <button
              type="button"
              onClick={() => void onOpenThread(activeThread)}
              disabled={loadingMessages}
              className="rounded-lg border border-gray-200 bg-white p-1.5 text-gray-500 hover:text-gray-900 dark:border-white/10 dark:bg-white/[0.05] dark:text-gray-400 dark:hover:text-white"
              title="Actualiser"
            >
              <RefreshCw className={`h-3.5 w-3.5 ${loadingMessages ? 'animate-spin' : ''}`} />
            </button>
          </div>

          <div className="max-h-[400px] space-y-2.5 overflow-y-auto rounded-xl border border-gray-200 bg-gray-50/70 p-3 dark:border-white/[0.08] dark:bg-white/[0.02]">
            {loadingMessages && activeMessages.length === 0 ? (
              <p className="py-8 text-center text-xs text-gray-400">Chargement des messages…</p>
            ) : activeMessages.length === 0 ? (
              <p className="py-8 text-center text-xs text-gray-400">
                Aucun message dans cette conversation.
              </p>
            ) : (
              activeMessages.map((m) => {
                const isOut = m.direction === 'out';
                return (
                  <div key={m.id} className={`flex ${isOut ? 'justify-end' : 'justify-start'}`}>
                    <div
                      className={`max-w-[85%] space-y-1.5 rounded-2xl px-3.5 py-2 text-xs leading-relaxed ${
                        isOut
                          ? 'rounded-br-sm bg-blue-600 text-white sc-solid-white'
                          : 'rounded-bl-sm border border-gray-200 bg-white text-gray-900 dark:border-white/[0.08] dark:bg-[#1c2230] dark:text-gray-100'
                      }`}
                    >
                      {!isOut && (m.author || m.mediaType) && (
                        <div className="flex flex-wrap items-center gap-1.5">
                          {m.author && (
                            <span className="text-[10px] font-semibold text-blue-600 dark:text-blue-400">
                              {m.author}
                            </span>
                          )}
                          {renderMediaPill(m.mediaType)}
                        </div>
                      )}
                      {m.thumbBase64 && (
                        <img
                          src={`data:image/jpeg;base64,${m.thumbBase64}`}
                          alt="Pièce jointe"
                          className="max-h-44 rounded-lg border border-gray-200 object-cover dark:border-white/10"
                        />
                      )}
                      <p className="whitespace-pre-wrap break-words">{m.body}</p>
                      <p
                        className={`sc-tabular text-[10px] ${
                          isOut ? 'text-right text-blue-100' : 'text-gray-400'
                        }`}
                      >
                        {isOut ? 'Répondu à distance · ' : ''}
                        {m.subText && !isOut ? `${m.subText} · ` : ''}
                        {formatShortTime(m.timestamp)}
                      </p>
                    </div>
                  </div>
                );
              })
            )}
          </div>

          {replyFeedback && (
            <div
              className={`flex items-center justify-between gap-2 rounded-xl border px-3 py-2 text-xs ${
                replyFeedback.ok
                  ? 'border-emerald-200 bg-emerald-50 text-emerald-700 dark:border-emerald-500/35 dark:bg-emerald-500/10 dark:text-emerald-200'
                  : 'border-rose-200 bg-rose-50 text-rose-700 dark:border-rose-500/35 dark:bg-rose-500/10 dark:text-rose-200'
              }`}
            >
              <span>{replyFeedback.text}</span>
              <button
                type="button"
                onClick={onDismissReplyFeedback}
                className="opacity-70 hover:opacity-100"
              >
                <X className="h-3.5 w-3.5" />
              </button>
            </div>
          )}

          <form onSubmit={handleSendReply} className="space-y-1.5">
            <div className="flex gap-2">
              <input
                type="text"
                value={replyText}
                onChange={(e) => setReplyText(e.target.value)}
                disabled={!canReplyActive || sendingReply}
                placeholder={
                  canReplyActive
                    ? `Répondre sur ${activeThread.appLabel}…`
                    : 'Disponible dès le prochain message entrant…'
                }
                maxLength={500}
                className="sc-input flex-1 disabled:opacity-50"
              />
              <button
                type="submit"
                disabled={!canReplyActive || !replyText.trim() || sendingReply}
                className="inline-flex shrink-0 items-center gap-1.5 rounded-xl bg-blue-600 px-4 py-2 text-xs font-semibold text-white sc-solid-white transition hover:bg-blue-700 disabled:opacity-40"
              >
                <Send className="h-3.5 w-3.5" />
                {sendingReply ? '…' : 'Envoyer'}
              </button>
            </div>
          </form>
        </div>
      ) : (
        <div className="space-y-3">
          {apps.length > 0 && (
            <div className="flex flex-wrap items-center gap-1.5">
              <button
                type="button"
                onClick={() => setSelectedApp('')}
                className={`rounded-full px-3 py-1 text-[11px] font-semibold transition ${
                  selectedApp === ''
                    ? 'bg-slate-900 text-white sc-solid-white dark:bg-blue-600'
                    : 'border border-gray-200 bg-white text-gray-600 hover:bg-gray-50 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-300'
                }`}
              >
                Tous ({threads.length})
              </button>
              {apps.map((app) => (
                <button
                  key={app}
                  type="button"
                  onClick={() => setSelectedApp(app === selectedApp ? '' : app)}
                  className={`rounded-full border px-3 py-1 text-[11px] font-semibold transition ${
                    selectedApp === app
                      ? 'border-blue-600 bg-blue-600 text-white sc-solid-white'
                      : 'border-gray-200 bg-white text-gray-700 hover:bg-gray-50 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-300'
                  }`}
                >
                  {app}
                </button>
              ))}
            </div>
          )}

          <div className="relative">
            <Search className="pointer-events-none absolute left-3 top-1/2 h-3.5 w-3.5 -translate-y-1/2 text-gray-400" />
            <input
              type="text"
              value={search}
              onChange={(e) => setSearch(e.target.value)}
              placeholder="Rechercher un contact, un groupe, une appli…"
              className="sc-input pl-9"
            />
          </div>

          {filteredThreads.length === 0 ? (
            <div className="rounded-xl border border-dashed border-gray-200 bg-gray-50/70 px-4 py-10 text-center dark:border-white/10 dark:bg-white/[0.02]">
              <MessageSquare className="mx-auto mb-2 h-6 w-6 text-gray-300 dark:text-gray-600" />
              <p className="text-xs font-medium text-gray-500 dark:text-gray-400">
                {loadingThreads
                  ? 'Chargement des conversations…'
                  : 'Aucun message réseau archivé pour le moment'}
              </p>
            </div>
          ) : (
            <div className="max-h-[420px] divide-y divide-gray-100 overflow-y-auto rounded-xl border border-gray-200 bg-white dark:divide-white/[0.06] dark:border-white/[0.08] dark:bg-white/[0.02]">
              {filteredThreads.map((t) => (
                <button
                  key={t.threadKey}
                  type="button"
                  onClick={() => void handleSelectThread(t)}
                  className="flex w-full items-start justify-between gap-3 px-3.5 py-3 text-left transition hover:bg-gray-50 dark:hover:bg-white/[0.04]"
                >
                  <div className="min-w-0 flex-1">
                    <div className="flex flex-wrap items-center gap-1.5">
                      <span className="truncate text-xs font-semibold text-gray-900 dark:text-white">
                        {t.sender}
                      </span>
                      <span
                        className={`rounded-md border px-1.5 py-0.5 text-[10px] font-medium ${appBadgeColor(
                          t.appLabel
                        )}`}
                      >
                        {t.appLabel}
                      </span>
                      {renderMediaPill(t.lastMediaType)}
                      {t.canReply && (
                        <span
                          className="h-2 w-2 rounded-full bg-emerald-500"
                          title="Réponse directe active"
                        />
                      )}
                    </div>
                    <p className="mt-1 truncate text-[11px] text-gray-500 dark:text-gray-400">
                      {t.lastDirection === 'out'
                        ? 'Vous : '
                        : t.lastAuthor
                          ? `${t.lastAuthor} : `
                          : ''}
                      {t.snippet}
                    </p>
                  </div>
                  <div className="shrink-0 text-right">
                    <p className="sc-tabular text-[10px] text-gray-400">
                      {formatShortTime(t.lastDate)}
                    </p>
                    <span className="sc-tabular mt-1 inline-block rounded-full bg-gray-100 px-1.5 py-0.5 text-[10px] font-semibold text-gray-600 dark:bg-white/[0.08] dark:text-gray-300">
                      {t.messageCount}
                    </span>
                  </div>
                </button>
              ))}
            </div>
          )}

          {threads.length > 0 && (
            <div className="flex items-center justify-between border-t border-gray-100 pt-2.5 text-[11px] text-gray-500 dark:border-white/[0.06] dark:text-gray-400">
              <span>{threadsData?.totalMessages ?? 0} message(s) archivé(s)</span>
              {confirmClear ? (
                <div className="flex items-center gap-1.5">
                  <button
                    type="button"
                    onClick={async () => {
                      await onClearArchive();
                      setConfirmClear(false);
                    }}
                    className="rounded-lg bg-rose-600 px-2.5 py-1 text-[11px] font-semibold text-white sc-solid-white"
                  >
                    Confirmer
                  </button>
                  <button
                    type="button"
                    onClick={() => setConfirmClear(false)}
                    className="rounded-lg border border-gray-200 px-2.5 py-1 text-[11px] text-gray-600 dark:border-white/10 dark:text-gray-300"
                  >
                    Annuler
                  </button>
                </div>
              ) : (
                <button
                  type="button"
                  onClick={() => setConfirmClear(true)}
                  className="inline-flex items-center gap-1 text-[11px] font-medium text-gray-500 hover:text-rose-600 dark:text-gray-400 dark:hover:text-rose-300"
                >
                  <Trash2 className="h-3 w-3" />
                  Vider l’archive
                </button>
              )}
            </div>
          )}
        </div>
      )}
    </div>
  );
};
