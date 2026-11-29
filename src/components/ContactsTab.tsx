import React, { useMemo, useState } from 'react';
import {
  BookUser,
  Check,
  Copy,
  Mail,
  MessageSquare,
  Phone,
  RefreshCw,
  Search,
} from 'lucide-react';
import type { SharedContactItem } from '../types/sentinel';

interface ContactsTabProps {
  contacts: SharedContactItem[];
  loading: boolean;
  error: string | null;
  canSendSms: boolean;
  onRefresh: (query?: string) => Promise<void>;
  onSendSmsToContact: (phone: string, name: string) => void;
}

function initialsOf(name: string): string {
  const clean = name.trim();
  if (!clean) return '?';
  const parts = clean.split(/\s+/).filter(Boolean);
  if (parts.length >= 2) return (parts[0][0] + parts[1][0]).toUpperCase();
  return clean.slice(0, 2).toUpperCase();
}

export const ContactsTab: React.FC<ContactsTabProps> = ({
  contacts,
  loading,
  error,
  canSendSms,
  onRefresh,
  onSendSmsToContact,
}) => {
  const [search, setSearch] = useState('');
  const [copiedPhone, setCopiedPhone] = useState<string | null>(null);

  const filtered = useMemo(() => {
    const q = search.trim().toLowerCase();
    const list = contacts.filter((c) => {
      if (!q) return true;
      return (
        c.name.toLowerCase().includes(q) ||
        c.phones.some((p) => p.toLowerCase().includes(q)) ||
        c.emails.some((m) => m.toLowerCase().includes(q))
      );
    });
    return [...list].sort((a, b) => a.name.localeCompare(b.name, 'fr', { sensitivity: 'base' }));
  }, [contacts, search]);

  const handleCopy = (phone: string) => {
    try {
      void navigator.clipboard?.writeText(phone);
      setCopiedPhone(phone);
      window.setTimeout(() => setCopiedPhone((prev) => (prev === phone ? null : prev)), 1500);
    } catch {
      // ignore
    }
  };

  return (
    <div className="space-y-3.5">
      {/* Header & Search */}
      <div className="sc-card p-4">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <div className="flex items-center gap-2.5">
            <div className="flex h-9 w-9 items-center justify-center rounded-xl bg-blue-50 text-blue-600 dark:bg-blue-500/15 dark:text-blue-400">
              <BookUser className="h-4 w-4" />
            </div>
            <div>
              <h2 className="text-sm font-semibold text-gray-900 dark:text-white">
                Répertoire Contacts
              </h2>
              <p className="text-[11px] text-gray-500 dark:text-gray-400">
                {contacts.length > 0
                  ? `${filtered.length} affiché${filtered.length > 1 ? 's' : ''} sur ${contacts.length}`
                  : 'Carnet d’adresses de l’appareil géré'}
              </p>
            </div>
          </div>

          <button
            type="button"
            disabled={loading}
            onClick={() => void onRefresh('')}
            className="inline-flex items-center gap-1.5 rounded-xl bg-slate-900 px-3 py-2 text-xs font-semibold text-white sc-solid-white transition hover:bg-slate-800 disabled:opacity-50 dark:bg-blue-600"
          >
            <RefreshCw className={`h-3.5 w-3.5 ${loading ? 'animate-spin' : ''}`} />
            <span>Actualiser</span>
          </button>
        </div>

        <div className="relative mt-3">
          <Search className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-gray-400" />
          <input
            type="text"
            value={search}
            onChange={(e) => setSearch(e.target.value)}
            placeholder="Rechercher un nom, un numéro ou un e-mail…"
            className="w-full rounded-xl border border-gray-200 bg-gray-50 py-2.5 pl-9 pr-3 text-xs text-gray-900 placeholder-gray-400 focus:border-blue-500 focus:bg-white focus:outline-none dark:border-white/10 dark:bg-white/[0.04] dark:text-white"
          />
        </div>

        {error && (
          <div className="mt-3 rounded-xl border border-amber-200 bg-amber-50 px-3 py-2 text-xs text-amber-800 dark:border-amber-500/30 dark:bg-amber-500/10 dark:text-amber-200">
            {error}
          </div>
        )}
      </div>

      {/* Contacts List */}
      <div className="sc-card overflow-hidden">
        {loading && contacts.length === 0 ? (
          <div className="flex items-center justify-center py-12 text-xs text-gray-500">
            <RefreshCw className="mr-2 h-4 w-4 animate-spin" />
            Chargement des contacts de l’appareil…
          </div>
        ) : filtered.length === 0 ? (
          <div className="px-4 py-12 text-center">
            <BookUser className="mx-auto mb-2 h-7 w-7 text-gray-300 dark:text-gray-600" />
            <p className="text-xs font-medium text-gray-600 dark:text-gray-400">
              {contacts.length === 0
                ? 'Aucun contact chargé.'
                : 'Aucun contact ne correspond à votre recherche.'}
            </p>
            {contacts.length === 0 && (
              <button
                type="button"
                onClick={() => void onRefresh('')}
                className="mt-3 inline-flex items-center gap-1.5 rounded-xl bg-blue-600 px-3.5 py-2 text-xs font-semibold text-white sc-solid-white hover:bg-blue-700"
              >
                <RefreshCw className="h-3.5 w-3.5" />
                Charger le répertoire
              </button>
            )}
          </div>
        ) : (
          <div className="divide-y divide-gray-100 dark:divide-white/[0.06]">
            {filtered.map((contact) => {
              const primaryPhone = contact.phones[0] || '';
              return (
                <div
                  key={contact.id}
                  className="flex items-center justify-between gap-3 px-4 py-3 transition hover:bg-gray-50/70 dark:hover:bg-white/[0.02]"
                >
                  <div className="flex min-w-0 items-center gap-3">
                    <div className="flex h-10 w-10 shrink-0 items-center justify-center rounded-xl bg-gray-100 text-xs font-bold text-gray-700 dark:bg-white/[0.08] dark:text-gray-200">
                      {initialsOf(contact.name || primaryPhone)}
                    </div>
                    <div className="min-w-0">
                      <p className="truncate text-xs font-semibold text-gray-900 dark:text-white">
                        {contact.name || 'Sans nom'}
                      </p>
                      {contact.phones.length > 0 && (
                        <div className="mt-0.5 flex flex-wrap items-center gap-x-2 gap-y-0.5">
                          {contact.phones.slice(0, 2).map((phone) => (
                            <span
                              key={phone}
                              className="sc-tabular font-mono text-[11px] text-gray-500 dark:text-gray-400"
                            >
                              {phone}
                            </span>
                          ))}
                        </div>
                      )}
                      {contact.emails.length > 0 && (
                        <p className="mt-0.5 flex items-center gap-1 truncate text-[10px] text-gray-400">
                          <Mail className="h-2.5 w-2.5 shrink-0" />
                          <span className="truncate">{contact.emails[0]}</span>
                        </p>
                      )}
                    </div>
                  </div>

                  {primaryPhone && (
                    <div className="flex shrink-0 items-center gap-1.5">
                      <button
                        type="button"
                        onClick={() => handleCopy(primaryPhone)}
                        className="inline-flex h-8 w-8 items-center justify-center rounded-lg border border-gray-200 bg-white text-gray-500 transition hover:bg-gray-50 hover:text-gray-900 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-300"
                        title="Copier le numéro"
                      >
                        {copiedPhone === primaryPhone ? (
                          <Check className="h-3.5 w-3.5 text-emerald-500" />
                        ) : (
                          <Copy className="h-3.5 w-3.5" />
                        )}
                      </button>
                      <a
                        href={`tel:${primaryPhone}`}
                        className="inline-flex h-8 w-8 items-center justify-center rounded-lg border border-gray-200 bg-white text-gray-600 transition hover:bg-emerald-50 hover:text-emerald-700 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-300"
                        title={`Appeler ${contact.name || primaryPhone}`}
                      >
                        <Phone className="h-3.5 w-3.5" />
                      </a>
                      {canSendSms && (
                        <button
                          type="button"
                          onClick={() => onSendSmsToContact(primaryPhone, contact.name || primaryPhone)}
                          className="inline-flex items-center gap-1 rounded-lg bg-blue-600 px-2.5 py-2 text-[11px] font-semibold text-white sc-solid-white transition hover:bg-blue-700"
                          title={`Envoyer un SMS à ${contact.name || primaryPhone}`}
                        >
                          <MessageSquare className="h-3.5 w-3.5" />
                          <span className="hidden sm:inline">SMS</span>
                        </button>
                      )}
                    </div>
                  )}
                </div>
              );
            })}
          </div>
        )}
      </div>
    </div>
  );
};
