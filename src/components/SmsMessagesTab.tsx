import React, { useEffect, useMemo, useRef, useState } from 'react';
import {
  ArrowLeft,
  BookUser,
  Check,
  Copy,
  MessageSquare,
  Phone,
  Plus,
  RefreshCw,
  Search,
  Send,
  X,
} from 'lucide-react';
import type {
  SharedContactItem,
  SmsMessageItem,
  SmsThreadItem,
} from '../types/sentinel';

interface SmsMessagesTabProps {
  threads: SmsThreadItem[];
  threadsLoading: boolean;
  threadsError: string | null;
  activeThread: SmsThreadItem | null;
  messages: SmsMessageItem[];
  messagesLoading: boolean;
  messagesError: string | null;
  sending: boolean;
  sendFeedback: { ok: boolean; text: string } | null;
  contacts: SharedContactItem[];
  contactsLoading: boolean;
  canSendSms: boolean;
  onRefreshThreads: () => Promise<void>;
  onOpenThread: (thread: SmsThreadItem) => Promise<void>;
  onCloseThread: () => void;
  onReply: (address: string, contactName: string, body: string) => Promise<void>;
  onLoadContacts: (query?: string) => Promise<void>;
  composeTarget?: { phone: string; name: string; nonce: number } | null;
}

function formatShortTime(ts: number): string {
  if (!ts) return '';
  const d = new Date(ts);
  const now = new Date();
  const sameDay =
    d.getFullYear() === now.getFullYear() &&
    d.getMonth() === now.getMonth() &&
    d.getDate() === now.getDate();
  if (sameDay) {
    return d.toLocaleTimeString('fr-FR', { hour: '2-digit', minute: '2-digit' });
  }
  return d.toLocaleDateString('fr-FR', { day: '2-digit', month: '2-digit' });
}

function initialsOf(label: string): string {
  const clean = label.trim();
  if (!clean) return '?';
  const parts = clean.split(/\s+/).filter(Boolean);
  if (parts.length >= 2) return (parts[0][0] + parts[1][0]).toUpperCase();
  return clean.slice(0, 2).toUpperCase();
}

export const SmsMessagesTab: React.FC<SmsMessagesTabProps> = ({
  threads,
  threadsLoading,
  threadsError,
  activeThread,
  messages,
  messagesLoading,
  messagesError,
  sending,
  sendFeedback,
  contacts,
  contactsLoading,
  canSendSms,
  onRefreshThreads,
  onOpenThread,
  onCloseThread,
  onReply,
  onLoadContacts,
  composeTarget,
}) => {
  const [search, setSearch] = useState('');
  const [filterMode, setFilterMode] = useState<'all' | 'unread'>('all');
  const [replyText, setReplyText] = useState('');
  const [copiedAddr, setCopiedAddr] = useState(false);

  const [newMsgOpen, setNewMsgOpen] = useState(false);
  const [newPhone, setNewPhone] = useState('');
  const [newName, setNewName] = useState('');
  const [newBody, setNewBody] = useState('');
  const [contactFilter, setContactFilter] = useState('');
  const chatEndRef = useRef<HTMLDivElement | null>(null);

  useEffect(() => {
    if (composeTarget && composeTarget.phone) {
      setNewPhone(composeTarget.phone);
      setNewName(composeTarget.name || '');
      setNewMsgOpen(true);
    }
  }, [composeTarget?.nonce]);

  useEffect(() => {
    chatEndRef.current?.scrollIntoView({ behavior: 'smooth' });
  }, [messages.length, activeThread?.threadId]);

  const unreadTotal = useMemo(
    () => threads.filter((t) => (t.unreadCount ?? 0) > 0).length,
    [threads]
  );

  const filteredThreads = useMemo(() => {
    const q = search.trim().toLowerCase();
    return threads.filter((t) => {
      if (filterMode === 'unread' && (t.unreadCount ?? 0) <= 0) return false;
      if (!q) return true;
      return (
        t.contactName.toLowerCase().includes(q) ||
        t.address.toLowerCase().includes(q) ||
        t.snippet.toLowerCase().includes(q)
      );
    });
  }, [threads, search, filterMode]);

  const handleCopyAddress = (addr: string) => {
    try {
      void navigator.clipboard?.writeText(addr);
      setCopiedAddr(true);
      window.setTimeout(() => setCopiedAddr(false), 1500);
    } catch {
      // Ignore clipboard errors
    }
  };

  const handleSendReply = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!activeThread || !replyText.trim() || sending) return;
    const text = replyText.trim();
    setReplyText('');
    await onReply(activeThread.address, activeThread.contactName, text);
  };

  const handleOpenNewComposer = () => {
    setNewMsgOpen(true);
    if (contacts.length === 0 && !contactsLoading) {
      void onLoadContacts('');
    }
  };

  const handleSendNew = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!newPhone.trim() || !newBody.trim() || sending) return;
    await onReply(newPhone.trim(), newName.trim(), newBody.trim());
    setNewBody('');
    setNewPhone('');
    setNewName('');
    setNewMsgOpen(false);
    void onRefreshThreads();
  };

  return (
    <div className="sc-card overflow-hidden">
      <div className="grid min-h-[60vh] md:grid-cols-[310px_1fr]">
        {/* LEFT PANE: CONVERSATIONS LIST */}
        <div
          className={`flex flex-col border-gray-100 dark:border-white/[0.06] md:border-r ${
            activeThread ? 'hidden md:flex' : 'flex'
          }`}
        >
          <div className="flex items-center justify-between gap-2 border-b border-gray-100 px-4 py-3 dark:border-white/[0.06]">
            <div className="flex items-center gap-2">
              <div className="flex h-8 w-8 items-center justify-center rounded-xl bg-blue-50 text-blue-600 dark:bg-blue-500/15 dark:text-blue-400">
                <MessageSquare className="h-4 w-4" />
              </div>
              <div>
                <h2 className="text-sm font-semibold text-gray-900 dark:text-white">SMS</h2>
                <p className="sc-tabular text-[11px] text-gray-500 dark:text-gray-400">
                  {threads.length} conversation{threads.length > 1 ? 's' : ''}
                  {unreadTotal > 0 ? ` · ${unreadTotal} non lue${unreadTotal > 1 ? 's' : ''}` : ''}
                </p>
              </div>
            </div>

            <div className="flex items-center gap-1.5">
              <button
                type="button"
                onClick={handleOpenNewComposer}
                className="inline-flex items-center gap-1 rounded-xl bg-blue-600 px-2.5 py-1.5 text-xs font-semibold text-white sc-solid-white transition hover:bg-blue-700"
              >
                <Plus className="h-3.5 w-3.5" />
                <span>Nouveau</span>
              </button>
              <button
                type="button"
                disabled={threadsLoading}
                onClick={() => void onRefreshThreads()}
                className="inline-flex h-8 w-8 items-center justify-center rounded-xl border border-gray-200 bg-white text-gray-600 transition hover:bg-gray-50 disabled:opacity-45 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-300"
                title="Actualiser"
              >
                <RefreshCw className={`h-3.5 w-3.5 ${threadsLoading ? 'animate-spin' : ''}`} />
              </button>
            </div>
          </div>

          <div className="space-y-2 border-b border-gray-100 p-3 dark:border-white/[0.06]">
            <div className="relative">
              <Search className="pointer-events-none absolute left-3 top-1/2 h-3.5 w-3.5 -translate-y-1/2 text-gray-400" />
              <input
                type="text"
                value={search}
                onChange={(e) => setSearch(e.target.value)}
                placeholder="Rechercher un nom, numéro ou texte…"
                className="sc-input w-full pl-9"
              />
            </div>

            {unreadTotal > 0 && (
              <div className="sc-segment grid-cols-2">
                <button
                  type="button"
                  onClick={() => setFilterMode('all')}
                  className={`rounded-lg py-1.5 text-[11px] font-semibold transition ${
                    filterMode === 'all'
                      ? 'bg-white text-gray-900 shadow-sm dark:bg-[#232a38] dark:text-white'
                      : 'text-gray-500 dark:text-gray-400'
                  }`}
                >
                  Toutes ({threads.length})
                </button>
                <button
                  type="button"
                  onClick={() => setFilterMode('unread')}
                  className={`rounded-lg py-1.5 text-[11px] font-semibold transition ${
                    filterMode === 'unread'
                      ? 'bg-white text-gray-900 shadow-sm dark:bg-[#232a38] dark:text-white'
                      : 'text-gray-500 dark:text-gray-400'
                  }`}
                >
                  Non lues ({unreadTotal})
                </button>
              </div>
            )}
          </div>

          {threadsError && (
            <div className="m-3 rounded-xl border border-amber-200 bg-amber-50 p-3 text-xs text-amber-800 dark:border-amber-500/30 dark:bg-amber-500/10 dark:text-amber-200">
              {threadsError}
            </div>
          )}

          <div className="max-h-[56vh] flex-1 divide-y divide-gray-100 overflow-y-auto dark:divide-white/[0.05]">
            {threadsLoading && threads.length === 0 ? (
              <div className="flex items-center justify-center py-12 text-xs text-gray-500">
                <RefreshCw className="mr-2 h-4 w-4 animate-spin" />
                Chargement des messages…
              </div>
            ) : filteredThreads.length === 0 ? (
              <div className="px-4 py-12 text-center text-xs text-gray-500 dark:text-gray-400">
                Aucune conversation trouvée.
              </div>
            ) : (
              filteredThreads.map((t) => {
                const displayLabel = t.contactName || t.address;
                const selected = activeThread?.threadId === t.threadId;
                return (
                  <button
                    key={t.threadId}
                    type="button"
                    onClick={() => void onOpenThread(t)}
                    className={`flex w-full items-center gap-3 px-4 py-3 text-left transition ${
                      selected
                        ? 'bg-blue-50/70 dark:bg-blue-500/10'
                        : 'hover:bg-gray-50 dark:hover:bg-white/[0.03]'
                    }`}
                  >
                    <div
                      className={`flex h-10 w-10 shrink-0 items-center justify-center rounded-xl text-xs font-bold ${
                        selected
                          ? 'bg-blue-600 text-white sc-solid-white'
                          : 'bg-gray-100 text-gray-700 dark:bg-white/[0.08] dark:text-gray-200'
                      }`}
                    >
                      {initialsOf(displayLabel)}
                    </div>
                    <div className="min-w-0 flex-1">
                      <div className="flex items-center justify-between gap-2">
                        <span className="truncate text-xs font-semibold text-gray-900 dark:text-white">
                          {displayLabel}
                        </span>
                        <span className="sc-tabular shrink-0 text-[10px] text-gray-400">
                          {formatShortTime(t.lastDate)}
                        </span>
                      </div>
                      <div className="mt-0.5 flex items-center justify-between gap-2">
                        <p className="truncate text-[11px] text-gray-500 dark:text-gray-400">
                          {t.lastType === 'sent' ? 'Appareil : ' : ''}
                          {t.snippet}
                        </p>
                        {t.unreadCount > 0 && (
                          <span className="h-2 w-2 shrink-0 rounded-full bg-blue-600 dark:bg-blue-400" />
                        )}
                      </div>
                    </div>
                  </button>
                );
              })
            )}
          </div>
        </div>

        {/* RIGHT PANE: ACTIVE CONVERSATION BUBBLES + DIRECT REPLY */}
        <div className={`flex flex-col ${activeThread ? 'flex' : 'hidden md:flex'}`}>
          {!activeThread ? (
            <div className="flex flex-1 flex-col items-center justify-center p-8 text-center text-xs text-gray-500 dark:text-gray-400">
              <MessageSquare className="mb-2 h-7 w-7 text-gray-300 dark:text-gray-600" />
              Sélectionnez une conversation pour lire les échanges et répondre depuis la carte SIM de l’appareil.
            </div>
          ) : (
            <>
              {/* Thread Header */}
              <div className="flex items-center justify-between gap-2 border-b border-gray-100 px-4 py-3 dark:border-white/[0.06]">
                <div className="flex min-w-0 items-center gap-2.5">
                  <button
                    type="button"
                    onClick={onCloseThread}
                    className="inline-flex h-8 w-8 items-center justify-center rounded-xl border border-gray-200 bg-white text-gray-600 md:hidden dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-300"
                    aria-label="Retour"
                  >
                    <ArrowLeft className="h-4 w-4" />
                  </button>
                  <div className="min-w-0">
                    <div className="truncate text-sm font-semibold text-gray-900 dark:text-white">
                      {activeThread.contactName || activeThread.address}
                    </div>
                    {activeThread.contactName && (
                      <div className="truncate font-mono text-[11px] text-gray-500 dark:text-gray-400">
                        {activeThread.address}
                      </div>
                    )}
                  </div>
                </div>

                <div className="flex shrink-0 items-center gap-1.5">
                  {activeThread.address && (
                    <>
                      <button
                        type="button"
                        onClick={() => handleCopyAddress(activeThread.address)}
                        className="inline-flex h-8 w-8 items-center justify-center rounded-xl border border-gray-200 bg-white text-gray-600 transition hover:bg-gray-50 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-300"
                        title="Copier le numéro"
                      >
                        {copiedAddr ? (
                          <Check className="h-3.5 w-3.5 text-emerald-500" />
                        ) : (
                          <Copy className="h-3.5 w-3.5" />
                        )}
                      </button>
                      <a
                        href={`tel:${activeThread.address}`}
                        className="inline-flex h-8 w-8 items-center justify-center rounded-xl border border-gray-200 bg-white text-gray-600 transition hover:bg-emerald-50 hover:text-emerald-700 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-300"
                        title={`Appeler ${activeThread.address}`}
                      >
                        <Phone className="h-3.5 w-3.5" />
                      </a>
                    </>
                  )}
                  <button
                    type="button"
                    disabled={messagesLoading}
                    onClick={() => void onOpenThread(activeThread)}
                    className="inline-flex h-8 w-8 items-center justify-center rounded-xl border border-gray-200 bg-white text-gray-600 transition hover:bg-gray-50 disabled:opacity-45 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-300"
                    title="Actualiser la conversation"
                  >
                    <RefreshCw className={`h-3.5 w-3.5 ${messagesLoading ? 'animate-spin' : ''}`} />
                  </button>
                </div>
              </div>

              {/* Chat Bubbles */}
              <div className="max-h-[48vh] flex-1 space-y-2.5 overflow-y-auto bg-gray-50/50 p-4 dark:bg-black/15">
                {messagesError && (
                  <div className="rounded-xl border border-rose-200 bg-rose-50 p-3 text-xs text-rose-700 dark:border-rose-500/30 dark:bg-rose-500/10 dark:text-rose-200">
                    {messagesError}
                  </div>
                )}

                {messagesLoading && messages.length === 0 ? (
                  <div className="flex items-center justify-center py-12 text-xs text-gray-500">
                    <RefreshCw className="mr-2 h-4 w-4 animate-spin" />
                    Chargement…
                  </div>
                ) : (
                  messages.map((m) => {
                    const isSent = m.type === 'sent';
                    return (
                      <div
                        key={m.id}
                        className={`flex flex-col ${isSent ? 'items-end' : 'items-start'}`}
                      >
                        <div
                          className={`max-w-[82%] whitespace-pre-wrap break-words rounded-2xl px-3.5 py-2 text-xs leading-relaxed shadow-sm ${
                            isSent
                              ? 'rounded-br-md bg-blue-600 font-medium text-white sc-solid-white'
                              : 'rounded-bl-md border border-gray-200 bg-white text-gray-900 dark:border-white/[0.08] dark:bg-[#1a202c] dark:text-gray-100'
                          }`}
                        >
                          {m.body}
                        </div>
                        <span className="sc-tabular mt-1 px-1 text-[10px] text-gray-400">
                          {new Date(m.date).toLocaleString('fr-FR', {
                            day: '2-digit',
                            month: '2-digit',
                            hour: '2-digit',
                            minute: '2-digit',
                          })}
                        </span>
                      </div>
                    );
                  })
                )}
                <div ref={chatEndRef} />
              </div>

              {sendFeedback && (
                <div
                  className={`mx-4 my-2 rounded-xl border px-3 py-1.5 text-[11px] ${
                    sendFeedback.ok
                      ? 'border-emerald-200 bg-emerald-50 text-emerald-800 dark:border-emerald-500/30 dark:bg-emerald-500/10 dark:text-emerald-200'
                      : 'border-rose-200 bg-rose-50 text-rose-700 dark:border-rose-500/30 dark:bg-rose-500/10 dark:text-rose-200'
                  }`}
                >
                  {sendFeedback.text}
                </div>
              )}

              {/* Direct Reply Composer */}
              <form
                onSubmit={(e) => void handleSendReply(e)}
                className="flex items-center gap-2 border-t border-gray-100 bg-white p-3 dark:border-white/[0.06] dark:bg-[#131720]"
              >
                <input
                  type="text"
                  maxLength={640}
                  disabled={!canSendSms || sending}
                  value={replyText}
                  onChange={(e) => setReplyText(e.target.value)}
                  placeholder={
                    canSendSms
                      ? `Répondre à ${activeThread.contactName || activeThread.address}…`
                      : 'Autorisez « Messages SMS » dans AdminHub sur l’appareil géré'
                  }
                  className="sc-input min-w-0 flex-1 disabled:opacity-45"
                />
                <button
                  type="submit"
                  disabled={!canSendSms || sending || !replyText.trim()}
                  className="inline-flex h-9 w-9 shrink-0 items-center justify-center rounded-xl bg-blue-600 text-white sc-solid-white transition hover:bg-blue-700 disabled:opacity-35"
                  title="Envoyer"
                >
                  {sending ? (
                    <RefreshCw className="h-4 w-4 animate-spin" />
                  ) : (
                    <Send className="h-4 w-4" />
                  )}
                </button>
              </form>
            </>
          )}
        </div>
      </div>

      {/* NEW MESSAGE MODAL WITH CONTACT PICKER */}
      {newMsgOpen && (
        <div
          className="fixed inset-0 z-50 flex items-center justify-center bg-black/60 p-4 backdrop-blur-sm"
          onClick={() => setNewMsgOpen(false)}
        >
          <div
            className="sc-card w-full max-w-md space-y-3.5 p-5 shadow-2xl"
            onClick={(e) => e.stopPropagation()}
          >
            <div className="flex items-center justify-between">
              <h3 className="text-sm font-semibold text-gray-900 dark:text-white">
                Nouveau SMS depuis l’appareil
              </h3>
              <button
                type="button"
                onClick={() => setNewMsgOpen(false)}
                className="rounded-lg p-1 text-gray-400 hover:bg-gray-100 hover:text-gray-700 dark:hover:bg-white/[0.06] dark:hover:text-white"
              >
                <X className="h-4 w-4" />
              </button>
            </div>

            <form onSubmit={(e) => void handleSendNew(e)} className="space-y-3">
              <input
                type="tel"
                required
                value={newPhone}
                onChange={(e) => setNewPhone(e.target.value)}
                placeholder="Numéro (ex. +33 6 12 34 56 78)"
                className="sc-input w-full font-mono"
              />

              {/* Quick Contact Picker */}
              {contacts.length > 0 && (
                <div className="space-y-1.5 rounded-xl border border-gray-200 bg-gray-50 p-2.5 dark:border-white/[0.08] dark:bg-white/[0.03]">
                  <div className="flex items-center gap-1.5 text-[11px] text-gray-500 dark:text-gray-400">
                    <BookUser className="h-3.5 w-3.5 shrink-0" />
                    <input
                      type="text"
                      value={contactFilter}
                      onChange={(e) => setContactFilter(e.target.value)}
                      placeholder="Filtrer dans les contacts…"
                      className="w-full bg-transparent text-xs text-gray-900 placeholder-gray-400 focus:outline-none dark:text-white"
                    />
                  </div>
                  <div className="flex max-h-28 flex-wrap gap-1.5 overflow-y-auto pt-1">
                    {contacts
                      .filter(
                        (c) =>
                          c.phones.length > 0 &&
                          (!contactFilter.trim() ||
                            c.name.toLowerCase().includes(contactFilter.toLowerCase()))
                      )
                      .slice(0, 24)
                      .map((c) => (
                        <button
                          key={c.id}
                          type="button"
                          onClick={() => {
                            setNewPhone(c.phones[0]);
                            setNewName(c.name);
                          }}
                          className="rounded-lg border border-gray-200 bg-white px-2.5 py-1 text-[11px] font-medium text-gray-700 transition hover:border-blue-500 hover:text-blue-600 dark:border-white/10 dark:bg-[#131720] dark:text-gray-200"
                        >
                          {c.name}
                        </button>
                      ))}
                  </div>
                </div>
              )}

              <textarea
                rows={3}
                maxLength={640}
                required
                value={newBody}
                onChange={(e) => setNewBody(e.target.value)}
                placeholder="Votre message…"
                className="sc-input w-full p-3"
              />

              <button
                type="submit"
                disabled={!canSendSms || sending || !newPhone.trim() || !newBody.trim()}
                className="flex w-full items-center justify-center gap-2 rounded-xl bg-blue-600 py-2.5 text-xs font-semibold text-white sc-solid-white transition hover:bg-blue-700 disabled:opacity-35"
              >
                <Send className="h-3.5 w-3.5" />
                <span>{sending ? 'Envoi…' : 'Envoyer depuis le téléphone'}</span>
              </button>
            </form>
          </div>
        </div>
      )}
    </div>
  );
};
