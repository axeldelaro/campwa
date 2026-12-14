import React, { useEffect, useRef, useState } from 'react';
import {
  AlertTriangle,
  Battery,
  ExternalLink,
  MapPin,
  MessageCircleHeart,
  RefreshCw,
  Send,
  Trash2,
} from 'lucide-react';
import type { FamilyChatMessageItem } from '../types/sentinel';

interface FamilyChatTabProps {
  messages: FamilyChatMessageItem[];
  loading: boolean;
  deviceName: string;
  onRefresh: () => Promise<void>;
  onSendMessage: (text: string) => Promise<void>;
  onClearChat: () => Promise<void>;
}

const QUICK_REPLIES = [
  'Bien reçu ✓',
  'J’arrive tout de suite.',
  'Appelle-moi dès que tu vois ce message.',
  'Il est l’heure de rentrer.',
];

export const FamilyChatTab: React.FC<FamilyChatTabProps> = ({
  messages,
  loading,
  deviceName,
  onRefresh,
  onSendMessage,
  onClearChat,
}) => {
  const [text, setText] = useState('');
  const [sending, setSending] = useState(false);
  const endRef = useRef<HTMLDivElement | null>(null);

  useEffect(() => {
    endRef.current?.scrollIntoView({ behavior: 'smooth' });
  }, [messages.length]);

  const handleSend = async (e: React.FormEvent) => {
    e.preventDefault();
    const clean = text.trim();
    if (!clean || sending) return;
    setSending(true);
    setText('');
    try {
      await onSendMessage(clean);
    } finally {
      setSending(false);
    }
  };

  return (
    <div className="sc-card overflow-hidden">
      {/* Header */}
      <div className="flex items-center justify-between gap-2 border-b border-gray-100 px-4 py-3 dark:border-white/[0.06]">
        <div className="flex items-center gap-2.5">
          <div className="flex h-9 w-9 shrink-0 items-center justify-center rounded-xl bg-rose-50 text-rose-600 dark:bg-rose-500/15 dark:text-rose-400">
            <MessageCircleHeart className="h-4.5 w-4.5" />
          </div>
          <div>
            <h2 className="text-sm font-semibold text-gray-900 dark:text-white">
              Chat direct & Alertes SOS
            </h2>
            <p className="text-[11px] text-gray-500 dark:text-gray-400">
              Chiffré de bout en bout avec {deviceName} (fonctionne même sans carte SIM)
            </p>
          </div>
        </div>

        <div className="flex items-center gap-1.5">
          {messages.length > 0 && (
            <button
              type="button"
              onClick={() => void onClearChat()}
              className="inline-flex h-8 w-8 items-center justify-center rounded-xl border border-gray-200 bg-white text-gray-500 transition hover:border-rose-300 hover:text-rose-600 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-300"
              title="Effacer la discussion"
            >
              <Trash2 className="h-3.5 w-3.5" />
            </button>
          )}
          <button
            type="button"
            disabled={loading}
            onClick={() => void onRefresh()}
            className="inline-flex h-8 w-8 items-center justify-center rounded-xl border border-gray-200 bg-white text-gray-600 transition hover:bg-gray-50 disabled:opacity-45 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-300"
            title="Actualiser"
          >
            <RefreshCw className={`h-3.5 w-3.5 ${loading ? 'animate-spin' : ''}`} />
          </button>
        </div>
      </div>

      {/* Messages Feed */}
      <div className="max-h-[52vh] min-h-[280px] space-y-2.5 overflow-y-auto bg-gray-50/50 p-4 dark:bg-black/15">
        {messages.length === 0 ? (
          <div className="flex flex-col items-center justify-center py-14 text-center text-xs text-gray-500 dark:text-gray-400">
            <MessageCircleHeart className="mb-2 h-8 w-8 text-gray-300 dark:text-gray-600" />
            <p className="max-w-xs">
              Envoyez un message instantané vers l’application AdminHub de l’appareil. Les alertes{' '}
              <strong>SOS Urgence</strong> déclenchées depuis l’appareil s’affichent ici avec la
              position GPS.
            </p>
          </div>
        ) : (
          messages.map((m) => {
            const isParent = m.sender === 'parent';
            if (m.isSos) {
              return (
                <div
                  key={m.id}
                  className="rounded-2xl border-2 border-rose-500 bg-rose-50 p-3.5 text-xs text-rose-950 shadow-sm dark:border-rose-500/70 dark:bg-rose-500/15 dark:text-rose-100"
                >
                  <div className="flex items-center justify-between gap-2 font-bold text-rose-700 dark:text-rose-300">
                    <span className="inline-flex items-center gap-1.5">
                      <AlertTriangle className="h-4 w-4 shrink-0" />
                      <span>ALERTE SOS URGENCE</span>
                    </span>
                    <span className="sc-tabular text-[11px] font-medium opacity-80">
                      {new Date(m.timestamp).toLocaleTimeString('fr-FR', {
                        hour: '2-digit',
                        minute: '2-digit',
                      })}
                    </span>
                  </div>
                  <p className="mt-1.5 font-medium leading-relaxed">{m.text}</p>
                  <div className="mt-2.5 flex flex-wrap items-center gap-2">
                    {typeof m.batteryLevel === 'number' && (
                      <span className="inline-flex items-center gap-1 rounded-lg bg-white/80 px-2 py-1 text-[11px] font-semibold text-rose-900 dark:bg-black/30 dark:text-rose-200">
                        <Battery className="h-3 w-3" />
                        Batterie {m.batteryLevel}%
                      </span>
                    )}
                    {typeof m.latitude === 'number' && typeof m.longitude === 'number' && (
                      <a
                        href={`https://www.google.com/maps?q=${m.latitude},${m.longitude}`}
                        target="_blank"
                        rel="noopener noreferrer"
                        className="inline-flex items-center gap-1 rounded-lg bg-rose-600 px-2.5 py-1 text-[11px] font-semibold text-white sc-solid-white transition hover:bg-rose-700"
                      >
                        <MapPin className="h-3 w-3" />
                        <span>Ouvrir la position GPS</span>
                        <ExternalLink className="h-3 w-3" />
                      </a>
                    )}
                  </div>
                </div>
              );
            }

            return (
              <div
                key={m.id}
                className={`flex flex-col ${isParent ? 'items-end' : 'items-start'}`}
              >
                <div
                  className={`max-w-[82%] whitespace-pre-wrap break-words rounded-2xl px-3.5 py-2 text-xs leading-relaxed shadow-xs ${
                    isParent
                      ? 'rounded-br-md bg-blue-600 font-medium text-white sc-solid-white'
                      : 'rounded-bl-md border border-gray-200 bg-white text-gray-900 dark:border-white/[0.08] dark:bg-[#1a202c] dark:text-gray-100'
                  }`}
                >
                  {m.text}
                </div>
                <span className="sc-tabular mt-1 px-1 text-[10px] text-gray-400">
                  {isParent ? 'Console · ' : `${deviceName} · `}
                  {new Date(m.timestamp).toLocaleTimeString('fr-FR', {
                    hour: '2-digit',
                    minute: '2-digit',
                  })}
                </span>
              </div>
            );
          })
        )}
        <div ref={endRef} />
      </div>

      {/* Quick Replies + Input */}
      <div className="space-y-2 border-t border-gray-100 bg-white p-3 dark:border-white/[0.06] dark:bg-[#131720]">
        <div className="flex gap-1.5 overflow-x-auto pb-0.5">
          {QUICK_REPLIES.map((preset) => (
            <button
              key={preset}
              type="button"
              onClick={() => void onSendMessage(preset)}
              className="shrink-0 rounded-lg border border-gray-200 bg-gray-50 px-2.5 py-1 text-[11px] font-medium text-gray-700 transition hover:border-blue-500 hover:text-blue-600 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-300"
            >
              {preset}
            </button>
          ))}
        </div>

        <form onSubmit={(e) => void handleSend(e)} className="flex items-center gap-2">
          <input
            type="text"
            maxLength={500}
            value={text}
            onChange={(e) => setText(e.target.value)}
            placeholder={`Écrire à ${deviceName}…`}
            className="sc-input min-w-0 flex-1"
          />
          <button
            type="submit"
            disabled={sending || !text.trim()}
            className="inline-flex h-9 w-9 shrink-0 items-center justify-center rounded-xl bg-blue-600 text-white sc-solid-white transition hover:bg-blue-700 disabled:opacity-35"
            title="Envoyer"
          >
            <Send className="h-4 w-4" />
          </button>
        </form>
      </div>
    </div>
  );
};
