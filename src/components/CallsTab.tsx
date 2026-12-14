import React, { useState } from 'react';
import {
  Ban,
  Check,
  Phone,
  PhoneIncoming,
  PhoneMissed,
  PhoneOff,
  PhoneOutgoing,
  Plus,
  RefreshCw,
  Search,
  ShieldAlert,
  ShieldCheck,
  Trash2,
} from 'lucide-react';
import type { DataCallLogMsg } from '../types/sentinel';

interface CallsTabProps {
  data: DataCallLogMsg | null;
  loading: boolean;
  onRefresh: () => Promise<void>;
  onAddBlock: (number: string, label?: string) => Promise<void>;
  onRemoveBlock: (number: string) => Promise<void>;
  onAddAllow: (number: string, label?: string) => Promise<void>;
  onRemoveAllow: (number: string) => Promise<void>;
  onSetFlags: (opts: { blockUnknownCalls?: boolean; callWhitelistOnly?: boolean }) => Promise<void>;
}

function formatCallDuration(sec: number): string {
  if (!sec || sec <= 0) return '0 s';
  const m = Math.floor(sec / 60);
  const s = sec % 60;
  if (m === 0) return `${s} s`;
  return `${m} min ${s.toString().padStart(2, '0')} s`;
}

export const CallsTab: React.FC<CallsTabProps> = ({
  data,
  loading,
  onRefresh,
  onAddBlock,
  onRemoveBlock,
  onAddAllow,
  onRemoveAllow,
  onSetFlags,
}) => {
  const [subView, setSubView] = useState<'log' | 'rules'>('log');
  const [search, setSearch] = useState('');
  const [newNum, setNewNum] = useState('');
  const [newLabel, setNewLabel] = useState('');
  const [allowNum, setAllowNum] = useState('');
  const [allowLabel, setAllowLabel] = useState('');

  const calls = data?.calls ?? [];
  const blockedNumbers = data?.blockedNumbers ?? [];
  const allowedNumbers = data?.allowedNumbers ?? [];

  const filteredCalls = calls.filter((c) => {
    const q = search.trim().toLowerCase();
    if (!q) return true;
    return c.number.toLowerCase().includes(q) || c.contactName.toLowerCase().includes(q);
  });

  const handleAddBlockSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!newNum.trim()) return;
    await onAddBlock(newNum.trim(), newLabel.trim());
    setNewNum('');
    setNewLabel('');
  };

  const handleAddAllowSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!allowNum.trim()) return;
    await onAddAllow(allowNum.trim(), allowLabel.trim());
    setAllowNum('');
    setAllowLabel('');
  };

  return (
    <div className="sc-card space-y-3.5 p-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="sc-segment grid-cols-2 flex-1 sm:flex-none sm:w-64">
          <button
            type="button"
            onClick={() => setSubView('log')}
            className={`inline-flex items-center justify-center gap-1.5 rounded-lg py-1.5 text-xs font-semibold transition ${
              subView === 'log'
                ? 'bg-white text-gray-900 shadow-sm dark:bg-[#232a38] dark:text-white'
                : 'text-gray-600 dark:text-gray-300'
            }`}
          >
            <Phone className="h-3.5 w-3.5 shrink-0" />
            <span>Journal{calls.length > 0 ? ` (${calls.length})` : ''}</span>
          </button>
          <button
            type="button"
            onClick={() => setSubView('rules')}
            className={`inline-flex items-center justify-center gap-1.5 rounded-lg py-1.5 text-xs font-semibold transition ${
              subView === 'rules'
                ? 'bg-white text-gray-900 shadow-sm dark:bg-[#232a38] dark:text-white'
                : 'text-gray-600 dark:text-gray-300'
            }`}
          >
            <Ban className="h-3.5 w-3.5 shrink-0" />
            <span>Filtrage{blockedNumbers.length > 0 ? ` (${blockedNumbers.length})` : ''}</span>
          </button>
        </div>

        <button
          type="button"
          disabled={loading}
          onClick={() => void onRefresh()}
          className="inline-flex h-8 items-center gap-1.5 rounded-xl border border-gray-200 bg-white px-3 text-xs font-medium text-gray-700 transition hover:bg-gray-50 disabled:opacity-40 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200"
        >
          <RefreshCw className={`h-3.5 w-3.5 ${loading ? 'animate-spin' : ''}`} />
          <span>Actualiser</span>
        </button>
      </div>

      {data && !data.hasCallScreeningRole && (
        <div className="flex items-start gap-2 rounded-xl border border-amber-200 bg-amber-50 px-3 py-2.5 text-[11px] text-amber-800 dark:border-amber-500/30 dark:bg-amber-500/10 dark:text-amber-200">
          <ShieldAlert className="mt-0.5 h-3.5 w-3.5 shrink-0 text-amber-600 dark:text-amber-400" />
          <span>
            Activez « Filtrage natif des appels » dans AdminHub sur le téléphone pour bloquer
            automatiquement les numéros indésirables.
          </span>
        </div>
      )}

      {data?.error && (
        <div className="rounded-xl border border-amber-200 bg-amber-50 p-3 text-xs text-amber-800 dark:border-amber-500/30 dark:bg-amber-500/10 dark:text-amber-200">
          {data.error}
        </div>
      )}

      {subView === 'log' ? (
        <div className="space-y-3">
          <div className="relative">
            <Search className="pointer-events-none absolute left-3 top-1/2 h-3.5 w-3.5 -translate-y-1/2 text-gray-400" />
            <input
              type="text"
              value={search}
              onChange={(e) => setSearch(e.target.value)}
              placeholder="Rechercher un nom ou un numéro…"
              className="sc-input pl-9"
            />
          </div>

          {loading && calls.length === 0 ? (
            <div className="flex items-center justify-center py-10 text-xs text-gray-500 dark:text-gray-400">
              <RefreshCw className="mr-2 h-4 w-4 animate-spin" />
              Chargement du journal d’appels…
            </div>
          ) : filteredCalls.length === 0 ? (
            <div className="py-10 text-center text-xs text-gray-400">Aucun appel enregistré.</div>
          ) : (
            <div className="max-h-[440px] divide-y divide-gray-100 overflow-y-auto rounded-xl border border-gray-200 bg-white dark:divide-white/[0.06] dark:border-white/[0.08] dark:bg-white/[0.02]">
              {filteredCalls.map((c) => {
                const isMissed = c.type === 'missed' || c.type === 'rejected' || c.type === 'blocked';
                const canBlock = c.number && c.number !== 'Numéro masqué';
                return (
                  <div key={c.id} className="flex items-center justify-between gap-2.5 px-3.5 py-2.5">
                    <div className="flex min-w-0 items-center gap-2.5">
                      <div
                        className={`flex h-8 w-8 shrink-0 items-center justify-center rounded-lg ${
                          c.type === 'blocked' || c.blocked
                            ? 'bg-rose-50 text-rose-600 dark:bg-rose-500/15 dark:text-rose-400'
                            : isMissed
                              ? 'bg-amber-50 text-amber-600 dark:bg-amber-500/15 dark:text-amber-300'
                              : c.type === 'outgoing'
                                ? 'bg-blue-50 text-blue-600 dark:bg-blue-500/15 dark:text-blue-300'
                                : 'bg-emerald-50 text-emerald-600 dark:bg-emerald-500/15 dark:text-emerald-300'
                        }`}
                      >
                        {c.type === 'outgoing' ? (
                          <PhoneOutgoing className="h-3.5 w-3.5" />
                        ) : c.type === 'missed' ? (
                          <PhoneMissed className="h-3.5 w-3.5" />
                        ) : c.type === 'rejected' || c.type === 'blocked' ? (
                          <PhoneOff className="h-3.5 w-3.5" />
                        ) : (
                          <PhoneIncoming className="h-3.5 w-3.5" />
                        )}
                      </div>
                      <div className="min-w-0">
                        <div className="flex items-center gap-1.5">
                          <span className="truncate text-xs font-semibold text-gray-900 dark:text-white">
                            {c.contactName || c.number}
                          </span>
                          {c.blocked && (
                            <span className="rounded bg-rose-50 px-1.5 py-0.5 text-[10px] font-semibold text-rose-700 dark:bg-rose-500/20 dark:text-rose-300">
                              Bloqué
                            </span>
                          )}
                        </div>
                        <div className="sc-tabular flex flex-wrap items-center gap-1.5 text-[11px] text-gray-500 dark:text-gray-400">
                          {c.contactName && <span className="font-mono">{c.number}</span>}
                          <span>
                            {new Date(c.date).toLocaleString('fr-FR', {
                              day: '2-digit',
                              month: '2-digit',
                              hour: '2-digit',
                              minute: '2-digit',
                            })}
                          </span>
                          <span>·</span>
                          <span>{formatCallDuration(c.durationSec)}</span>
                        </div>
                      </div>
                    </div>

                    {canBlock && (
                      <button
                        type="button"
                        onClick={() =>
                          c.blocked
                            ? void onRemoveBlock(c.number)
                            : void onAddBlock(c.number, c.contactName)
                        }
                        className={`shrink-0 rounded-lg border px-2.5 py-1.5 text-[11px] font-semibold transition ${
                          c.blocked
                            ? 'border-emerald-200 bg-emerald-50 text-emerald-700 hover:bg-emerald-100 dark:border-emerald-500/35 dark:bg-emerald-500/10 dark:text-emerald-200'
                            : 'border-rose-200 bg-rose-50 text-rose-700 hover:bg-rose-100 dark:border-rose-500/35 dark:bg-rose-500/10 dark:text-rose-200'
                        }`}
                      >
                        {c.blocked ? 'Débloquer' : 'Bloquer'}
                      </button>
                    )}
                  </div>
                );
              })}
            </div>
          )}
        </div>
      ) : (
        <div className="space-y-4">
          {/* Quick Global Call Filter Toggles */}
          <div className="grid gap-2 sm:grid-cols-2">
            <button
              type="button"
              onClick={() =>
                void onSetFlags({ blockUnknownCalls: !(data?.blockUnknownCalls ?? false) })
              }
              className={`flex items-center justify-between gap-2 rounded-xl border px-3.5 py-2.5 text-left text-xs font-medium transition ${
                data?.blockUnknownCalls
                  ? 'border-rose-200 bg-rose-50 text-rose-800 dark:border-rose-500/40 dark:bg-rose-500/10 dark:text-rose-200'
                  : 'border-gray-200 bg-gray-50 text-gray-700 dark:border-white/[0.08] dark:bg-white/[0.03] dark:text-gray-300'
              }`}
            >
              <span>Bloquer les numéros masqués</span>
              <span className="sc-switch" data-variant="danger" data-checked={data?.blockUnknownCalls ? 'true' : 'false'}>
                <span className="sc-switch-thumb" />
              </span>
            </button>

            <button
              type="button"
              onClick={() =>
                void onSetFlags({ callWhitelistOnly: !(data?.callWhitelistOnly ?? false) })
              }
              className={`flex items-center justify-between gap-2 rounded-xl border px-3.5 py-2.5 text-left text-xs font-medium transition ${
                data?.callWhitelistOnly
                  ? 'border-emerald-200 bg-emerald-50 text-emerald-800 dark:border-emerald-500/40 dark:bg-emerald-500/10 dark:text-emerald-200'
                  : 'border-gray-200 bg-gray-50 text-gray-700 dark:border-white/[0.08] dark:bg-white/[0.03] dark:text-gray-300'
              }`}
            >
              <span>Contacts & liste blanche uniquement</span>
              <span className="sc-switch" data-checked={data?.callWhitelistOnly ? 'true' : 'false'}>
                <span className="sc-switch-thumb" />
              </span>
            </button>
          </div>

          {/* Add Blocked Number Form */}
          <form
            onSubmit={(e) => void handleAddBlockSubmit(e)}
            className="space-y-2.5 rounded-xl border border-gray-200 bg-gray-50/80 p-3 dark:border-white/[0.08] dark:bg-white/[0.02]"
          >
            <div className="text-xs font-semibold text-gray-900 dark:text-white">
              Bloquer un numéro
            </div>
            <div className="grid gap-2 sm:grid-cols-[1fr_1fr_auto]">
              <input
                type="tel"
                required
                value={newNum}
                onChange={(e) => setNewNum(e.target.value)}
                placeholder="Numéro (ex. +33 6 12 34 56 78)"
                className="sc-input bg-white font-mono dark:bg-[#131720]"
              />
              <input
                type="text"
                value={newLabel}
                onChange={(e) => setNewLabel(e.target.value)}
                placeholder="Motif (optionnel)"
                className="sc-input bg-white dark:bg-[#131720]"
              />
              <button
                type="submit"
                className="inline-flex items-center justify-center gap-1 rounded-xl bg-rose-600 px-3.5 py-2 text-xs font-semibold text-white sc-solid-white transition hover:bg-rose-500"
              >
                <Ban className="h-3.5 w-3.5" />
                <span>Bloquer</span>
              </button>
            </div>

            {blockedNumbers.length > 0 && (
              <div className="divide-y divide-gray-200 pt-1 dark:divide-white/[0.06]">
                {blockedNumbers.map((b) => (
                  <div key={b.number} className="flex items-center justify-between gap-2 py-2 text-xs">
                    <div className="min-w-0">
                      <div className="font-mono font-semibold text-rose-700 dark:text-rose-200">
                        {b.number}
                      </div>
                      {b.label && (
                        <div className="text-[11px] text-gray-500 dark:text-gray-400">{b.label}</div>
                      )}
                    </div>
                    <button
                      type="button"
                      onClick={() => void onRemoveBlock(b.number)}
                      className="rounded-lg border border-gray-200 bg-white p-1.5 text-gray-500 hover:text-gray-900 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-400 dark:hover:text-white"
                      title="Débloquer"
                    >
                      <Trash2 className="h-3.5 w-3.5" />
                    </button>
                  </div>
                ))}
              </div>
            )}
          </form>

          {/* Optional Whitelist Section */}
          {data?.callWhitelistOnly && (
            <form
              onSubmit={(e) => void handleAddAllowSubmit(e)}
              className="space-y-2.5 rounded-xl border border-emerald-200 bg-emerald-50/70 p-3 dark:border-emerald-500/25 dark:bg-emerald-500/[0.06]"
            >
              <div className="flex items-center gap-1.5 text-xs font-semibold text-emerald-800 dark:text-emerald-200">
                <ShieldCheck className="h-3.5 w-3.5" />
                <span>Numéros toujours autorisés (en plus du répertoire)</span>
              </div>
              <div className="grid gap-2 sm:grid-cols-[1fr_1fr_auto]">
                <input
                  type="tel"
                  required
                  value={allowNum}
                  onChange={(e) => setAllowNum(e.target.value)}
                  placeholder="Numéro autorisé"
                  className="sc-input bg-white font-mono dark:bg-[#131720]"
                />
                <input
                  type="text"
                  value={allowLabel}
                  onChange={(e) => setAllowLabel(e.target.value)}
                  placeholder="Nom (ex. Maman)"
                  className="sc-input bg-white dark:bg-[#131720]"
                />
                <button
                  type="submit"
                  className="inline-flex items-center justify-center gap-1 rounded-xl bg-blue-600 px-3.5 py-2 text-xs font-semibold text-white sc-solid-white transition hover:bg-blue-700"
                >
                  <Plus className="h-3.5 w-3.5" />
                  <span>Ajouter</span>
                </button>
              </div>
              {allowedNumbers.length > 0 && (
                <div className="divide-y divide-emerald-200/70 pt-1 dark:divide-white/[0.06]">
                  {allowedNumbers.map((a) => (
                    <div key={a.number} className="flex items-center justify-between gap-2 py-2 text-xs">
                      <div className="flex items-center gap-2">
                        <Check className="h-3.5 w-3.5 text-emerald-600 dark:text-emerald-400" />
                        <span className="font-mono font-medium text-gray-900 dark:text-white">
                          {a.number}
                        </span>
                        {a.label && (
                          <span className="text-gray-500 dark:text-gray-400">· {a.label}</span>
                        )}
                      </div>
                      <button
                        type="button"
                        onClick={() => void onRemoveAllow(a.number)}
                        className="rounded-lg border border-gray-200 bg-white p-1.5 text-gray-500 hover:text-gray-900 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-400 dark:hover:text-white"
                      >
                        <Trash2 className="h-3.5 w-3.5" />
                      </button>
                    </div>
                  ))}
                </div>
              )}
            </form>
          )}
        </div>
      )}
    </div>
  );
};
