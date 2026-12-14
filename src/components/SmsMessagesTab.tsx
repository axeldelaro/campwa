import React, { useEffect, useMemo, useRef, useState } from 'react';
import {
  ArrowLeft,
  Check,
  Copy,
  Eye,
  MessageSquare,
  Phone,
  RefreshCw,
  Search,
} from 'lucide-react';
import type { SmsMessageItem, SmsThreadItem } from '../types/sentinel';

interface SmsMessagesTabProps {
  threads: SmsThreadItem[];
  threadsLoading: boolean;
  threadsError: string | null;
  activeThread: SmsThreadItem | null;
  messages: SmsMessageItem[];
  messagesLoading: boolean;
  messagesError: string | null;
  onRefreshThreads: () => Promise<void>;
  onOpenThread: (thread: SmsThreadItem) => Promise<void>;
  onCloseThread: () => void;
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
  onRefreshThreads,
  onOpenThread,
  onCloseThread,
}) => {
  const [search, setSearch] = useState('');
  const [filterMode, setFilterMode] = useState<'all' | 'unread'>('all');
  const [copiedAddr, setCopiedAddr] = useState(false);
  const chatEndRef = useRef<HTMLDivElement | null>(null);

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
      // Ignore clipboard failure
    }
  };

  /* ==================== VIEW 1: ACTIVE CONVERSATION (READ-ONLY) ==================== */
  if (activeThread) {
    const displayName = activeThread.contactName || activeThread.address;
    return (
      <div className="sc-card overflow-hidden">
        <div className="flex items-center justify-between gap-2 border-b border-gray-100 px-4 py-3 dark:border-white/[0.06]">
          <div className="flex min-w-0 items-center gap-2.5">
            <button
              type="button"
              onClick={onCloseThread}
              className="inline-flex h-8 w-8 shrink-0 items-center justify-center rounded-xl border border-gray-200 bg-white text-gray-600 transition hover:bg-gray-50 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200"
              aria-label="Retour aux SMS"
            >
              <ArrowLeft className="h-4 w-4" />
            </button>
            <div className="flex h-9 w-9 shrink-0 items-center justify-center rounded-xl bg-blue-50 text-xs font-bold text-blue-700 dark:bg-blue-500/15 dark:text-blue-300">
              {initialsOf(displayName)}
            </div>
            <div className="min-w-0">
              <div className="truncate text-xs font-bold text-gray-900 dark:text-white">
                {displayName}
              </div>
              <div className="sc-tabular truncate font-mono text-[11px] text-gray-500 dark:text-gray-400">
                {activeThread.address}
              </div>
            </div>
          </div>

          <div className="flex shrink-0 items-center gap-1.5">
            <button
              type="button"
              onClick={() => handleCopyAddress(activeThread.address)}
              className="inline-flex h-8 w-8 items-center justify-center rounded-lg border border-gray-200 bg-white text-gray-600 hover:bg-gray-50 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200"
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
              className="inline-flex h-8 w-8 items-center justify-center rounded-lg border border-gray-200 bg-white text-gray-600 hover:bg-emerald-50 hover:text-emerald-700 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200"
              title={`Appeler ${displayName}`}
            >
              <Phone className="h-3.5 w-3.5" />
            </a>
            <button
              type="button"
              disabled={messagesLoading}
              onClick={() => void onOpenThread(activeThread)}
              className="inline-flex h-8 w-8 items-center justify-center rounded-lg border border-gray-200 bg-white text-gray-600 hover:bg-gray-50 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200"
              title="Actualiser"
            >
              <RefreshCw className={`h-3.5 w-3.5 ${messagesLoading ? 'animate-spin' : ''}`} />
            </button>
          </div>
        </div>

        <div className="max-h-[58vh] space-y-2.5 overflow-y-auto bg-gray-50/50 p-4 dark:bg-black/20">
          {messagesLoading && messages.length === 0 ? (
            <div className="flex items-center justify-center py-12 text-xs text-gray-500">
              <RefreshCw className="mr-2 h-4 w-4 animate-spin" />
              Chargement de la conversation…
            </div>
          ) : messagesError ? (
            <div className="rounded-xl border border-amber-200 bg-amber-50 px-3 py-2 text-xs text-amber-800 dark:border-amber-500/30 dark:bg-amber-500/10 dark:text-amber-200">
              {messagesError}
            </div>
          ) : messages.length === 0 ? (
            <p className="py-12 text-center text-xs text-gray-500">
              Aucun message dans cette conversation.
            </p>
          ) : (
            messages.map((m) => {
              const isSent = m.type === 'sent';
              return (
                <div
                  key={m.id}
                  className={`flex flex-col ${isSent ? 'items-end' : 'items-start'}`}
                >
                  <div
                    className={`max-w-[84%] rounded-2xl px-3.5 py-2 text-xs leading-relaxed ${
                      isSent
                        ? 'bg-blue-600 text-white sc-solid-white'
                        : 'border border-gray-200 bg-white text-gray-900 dark:border-white/10 dark:bg-[#161c28] dark:text-white'
                    }`}
                  >
                    <p className="whitespace-pre-wrap break-words">{m.body}</p>
                    <div
                      className={`sc-tabular mt-1 text-[10px] ${
                        isSent ? 'text-white/75' : 'text-gray-400'
                      }`}
                    >
                      {new Date(m.date).toLocaleString('fr-FR', {
                        day: '2-digit',
                        month: '2-digit',
                        hour: '2-digit',
                        minute: '2-digit',
                      })}
                    </div>
                  </div>
                </div>
              );
            })
          )}
          <div ref={chatEndRef} />
        </div>

        <div className="flex items-center justify-center gap-1.5 border-t border-gray-100 bg-gray-50/70 px-4 py-2.5 text-[11px] font-medium text-gray-500 dark:border-white/[0.06] dark:bg-white/[0.02] dark:text-gray-400">
          <Eye className="h-3.5 w-3.5 text-blue-600 dark:text-blue-400" />
          <span>Consultation en lecture seule — aucun envoi de SMS à distance</span>
        </div>
      </div>
    );
  }

  /* ==================== VIEW 2: THREADS LIST (READ-ONLY) ==================== */
  return (
    <div className="space-y-3.5">
      <div className="sc-card space-y-3 p-4">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <div className="flex items-center gap-2.5">
            <div className="flex h-9 w-9 shrink-0 items-center justify-center rounded-xl bg-blue-50 text-blue-600 dark:bg-blue-500/15 dark:text-blue-400">
              <MessageSquare className="h-4.5 w-4.5" />
            </div>
            <div>
              <div className="flex items-center gap-2">
                <h2 className="text-sm font-semibold text-gray-900 dark:text-white">
                  Messages SMS
                </h2>
                <span className="inline-flex items-center gap-1 rounded-full bg-gray-100 px-2 py-0.5 text-[10px] font-semibold text-gray-600 dark:bg-white/[0.07] dark:text-gray-300">
                  <Eye className="h-2.5 w-2.5" />
                  Lecture seule
                </span>
              </div>
              <p className="text-[11px] text-gray-500 dark:text-gray-400">
                {threads.length > 0
                  ? `${threads.length} conversation${threads.length > 1 ? 's' : ''}`
                  : 'Consultation sécurisée des SMS reçus et envoyés'}
              </p>
            </div>
          </div>

          <button
            type="button"
            disabled={threadsLoading}
            onClick={() => void onRefreshThreads()}
            className="inline-flex items-center gap-1.5 rounded-xl bg-slate-900 px-3 py-2 text-xs font-semibold text-white sc-solid-white transition hover:bg-slate-800 disabled:opacity-50 dark:bg-blue-600"
          >
            <RefreshCw className={`h-3.5 w-3.5 ${threadsLoading ? 'animate-spin' : ''}`} />
            <span>Actualiser</span>
          </button>
        </div>

        <div className="flex flex-wrap items-center gap-2">
          <div className="relative min-w-0 flex-1">
            <Search className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-gray-400" />
            <input
              type="text"
              value={search}
              onChange={(e) => setSearch(e.target.value)}
              placeholder="Rechercher un contact, numéro ou texte…"
              className="sc-input w-full pl-9"
            />
          </div>

          <div className="sc-segment grid-cols-2">
            <button
              type="button"
              onClick={() => setFilterMode('all')}
              className={`rounded-lg px-2.5 py-1.5 text-[11px] font-semibold transition ${
                filterMode === 'all'
                  ? 'bg-white text-gray-900 shadow-sm dark:bg-[#232a38] dark:text-white'
                  : 'text-gray-500 dark:text-gray-400'
              }`}
            >
              Tous
            </button>
            <button
              type="button"
              onClick={() => setFilterMode('unread')}
              className={`rounded-lg px-2.5 py-1.5 text-[11px] font-semibold transition ${
                filterMode === 'unread'
                  ? 'bg-white text-gray-900 shadow-sm dark:bg-[#232a38] dark:text-white'
                  : 'text-gray-500 dark:text-gray-400'
              }`}
            >
              Non lus{unreadTotal > 0 ? ` (${unreadTotal})` : ''}
            </button>
          </div>
        </div>

        {threadsError && (
          <div className="rounded-xl border border-amber-200 bg-amber-50 px-3 py-2 text-xs text-amber-800 dark:border-amber-500/30 dark:bg-amber-500/10 dark:text-amber-200">
            {threadsError}
          </div>
        )}
      </div>

      <div className="sc-card overflow-hidden">
        {threadsLoading && threads.length === 0 ? (
          <div className="flex items-center justify-center py-12 text-xs text-gray-500">
            <RefreshCw className="mr-2 h-4 w-4 animate-spin" />
            Chargement des conversations SMS…
          </div>
        ) : filteredThreads.length === 0 ? (
          <div className="px-4 py-12 text-center">
            <MessageSquare className="mx-auto mb-2 h-7 w-7 text-gray-300 dark:text-gray-600" />
            <p className="text-xs font-medium text-gray-600 dark:text-gray-400">
              {threads.length === 0
                ? 'Aucune conversation SMS chargée.'
                : 'Aucune conversation ne correspond à ce filtre.'}
            </p>
          </div>
        ) : (
          <div className="max-h-[60vh] divide-y divide-gray-100 overflow-y-auto dark:divide-white/[0.06]">
            {filteredThreads.map((t) => {
              const title = t.contactName || t.address;
              const unread = (t.unreadCount ?? 0) > 0;
              return (
                <button
                  key={`${t.threadId}_${t.address}`}
                  type="button"
                  onClick={() => void onOpenThread(t)}
                  className="flex w-full items-center gap-3 px-4 py-3 text-left transition hover:bg-gray-50 dark:hover:bg-white/[0.03]"
                >
                  <div
                    className={`flex h-10 w-10 shrink-0 items-center justify-center rounded-xl text-xs font-bold ${
                      unread
                        ? 'bg-blue-600 text-white sc-solid-white'
                        : 'bg-gray-100 text-gray-700 dark:bg-white/[0.08] dark:text-gray-200'
                    }`}
                  >
                    {initialsOf(title)}
                  </div>
                  <div className="min-w-0 flex-1">
                    <div className="flex items-center justify-between gap-2">
                      <span
                        className={`truncate text-xs ${
                          unread
                            ? 'font-bold text-gray-900 dark:text-white'
                            : 'font-semibold text-gray-800 dark:text-gray-100'
                        }`}
                      >
                        {title}
                      </span>
                      <span className="sc-tabular shrink-0 text-[10px] text-gray-400">
                        {formatShortTime(t.lastDate)}
                      </span>
                    </div>
                    <div className="mt-0.5 flex items-center justify-between gap-2">
                      <p className="truncate text-[11px] text-gray-500 dark:text-gray-400">
                        {t.snippet || '—'}
                      </p>
                      {unread && (
                        <span className="sc-tabular shrink-0 rounded-full bg-blue-600 px-1.5 py-0.5 text-[10px] font-bold text-white sc-solid-white">
                          {t.unreadCount}
                        </span>
                      )}
                    </div>
                  </div>
                </button>
              );
            })}
          </div>
        )}
      </div>
    </div>
  );
};
