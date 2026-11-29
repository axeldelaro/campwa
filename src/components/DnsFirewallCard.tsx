import React, { useState } from 'react';
import {
  Ban,
  ChevronDown,
  ChevronUp,
  Coins,
  Download,
  Film,
  Gamepad2,
  Globe,
  Link2,
  Lock,
  Newspaper,
  Plus,
  SearchCheck,
  ShieldAlert,
  ShieldCheck,
  Sparkles,
  Trash2,
  Users,
} from 'lucide-react';
import type { DnsLogEntry } from '../types/sentinel';

export const DNS_CATEGORY_META: Array<{
  id: string;
  label: string;
  desc: string;
  Icon: React.FC<{ className?: string }>;
}> = [
  { id: 'adult', label: 'Adulte / 18+', desc: 'Sites X, cams', Icon: ShieldAlert },
  { id: 'social', label: 'Réseaux Web', desc: 'TikTok, Insta, X', Icon: Users },
  { id: 'streaming', label: 'Streaming', desc: 'YouTube, Twitch', Icon: Film },
  { id: 'gaming', label: 'Jeux Web', desc: 'Roblox, Steam', Icon: Gamepad2 },
  { id: 'gambling_crypto', label: 'Paris & Crypto', desc: 'Casino, trading', Icon: Coins },
  { id: 'news', label: 'Actus continues', desc: 'Sites info', Icon: Newspaper },
  { id: 'ai_unfiltered', label: 'IA sans filtre', desc: 'Chatbots RP', Icon: Sparkles },
  { id: 'apk_proxy', label: 'APK & Proxies', desc: 'VPN tiers, APK', Icon: Download },
];

interface DnsFirewallCardProps {
  dnsVpnEnabled: boolean;
  dnsVpnRunning: boolean;
  vpnConsented?: boolean;
  dnsCategories: string[];
  dnsForceSafeSearch: boolean;
  dnsCoupleAppWeb: boolean;
  dnsBlacklist: string[];
  dnsWhitelist: string[];
  dnsBlockedKeywords: string[];
  dnsBlockedTodayCount: number;
  recentDnsLogs: DnsLogEntry[];
  canWeaken: boolean;
  isNativeSelfControl?: boolean;
  onRequestVpnConsent?: () => Promise<void>;
  onUpdateDns: (patch: {
    dnsVpnEnabled?: boolean;
    dnsCategories?: string[];
    dnsForceSafeSearch?: boolean;
    dnsCoupleAppWeb?: boolean;
    dnsBlacklist?: string[];
    dnsWhitelist?: string[];
    dnsBlockedKeywords?: string[];
  }) => Promise<void>;
}

export const DnsFirewallCard: React.FC<DnsFirewallCardProps> = ({
  dnsVpnEnabled,
  dnsVpnRunning,
  vpnConsented = true,
  dnsCategories,
  dnsForceSafeSearch,
  dnsCoupleAppWeb,
  dnsBlacklist,
  dnsWhitelist,
  dnsBlockedKeywords,
  dnsBlockedTodayCount,
  recentDnsLogs,
  canWeaken,
  isNativeSelfControl = false,
  onRequestVpnConsent,
  onUpdateDns,
}) => {
  const [newBlacklist, setNewBlacklist] = useState('');
  const [newWhitelist, setNewWhitelist] = useState('');
  const [newKeyword, setNewKeyword] = useState('');
  const [domainsOpen, setDomainsOpen] = useState(false);
  const [logsOpen, setLogsOpen] = useState(false);
  const [busy, setBusy] = useState(false);

  const run = async (fn: () => Promise<void>) => {
    setBusy(true);
    try {
      await fn();
    } finally {
      setBusy(false);
    }
  };

  const toggleCategory = (catId: string) => {
    const exists = dnsCategories.includes(catId);
    if (exists && !canWeaken) return;
    const next = exists
      ? dnsCategories.filter((c) => c !== catId)
      : [...dnsCategories, catId];
    void run(() => onUpdateDns({ dnsCategories: next, dnsVpnEnabled: true }));
  };

  const addDomain = (kind: 'black' | 'white' | 'kw') => {
    const raw = (kind === 'black' ? newBlacklist : kind === 'white' ? newWhitelist : newKeyword)
      .trim()
      .toLowerCase()
      .replace(/^https?:\/\//, '')
      .replace(/^www\./, '')
      .split('/')[0];
    if (!raw || raw.length < 3) return;
    if (kind === 'black') {
      setNewBlacklist('');
      void run(() => onUpdateDns({ dnsBlacklist: Array.from(new Set([...dnsBlacklist, raw])) }));
    } else if (kind === 'white') {
      if (!canWeaken) return;
      setNewWhitelist('');
      void run(() => onUpdateDns({ dnsWhitelist: Array.from(new Set([...dnsWhitelist, raw])) }));
    } else {
      setNewKeyword('');
      void run(() =>
        onUpdateDns({ dnsBlockedKeywords: Array.from(new Set([...dnsBlockedKeywords, raw])) })
      );
    }
  };

  const customCount = dnsBlacklist.length + dnsWhitelist.length + dnsBlockedKeywords.length;

  return (
    <div className="space-y-3.5">
      {/* Main DNS Status & Master Switch */}
      <div className="sc-card overflow-hidden">
        <div className="flex items-center justify-between gap-3 px-4 py-3.5">
          <div className="flex min-w-0 items-center gap-3">
            <div
              className={`flex h-10 w-10 shrink-0 items-center justify-center rounded-xl ${
                dnsVpnRunning
                  ? 'bg-emerald-50 text-emerald-600 dark:bg-emerald-500/15 dark:text-emerald-400'
                  : 'bg-gray-100 text-gray-500 dark:bg-white/[0.06] dark:text-gray-400'
              }`}
            >
              <Globe className="h-5 w-5" />
            </div>
            <div className="min-w-0">
              <div className="flex items-center gap-2">
                <h3 className="text-sm font-semibold text-gray-900 dark:text-white">
                  Pare-feu DNS / VPN
                </h3>
                <span
                  className={`rounded-md px-1.5 py-0.5 text-[10px] font-semibold ${
                    dnsVpnRunning
                      ? 'bg-emerald-50 text-emerald-700 dark:bg-emerald-500/15 dark:text-emerald-300'
                      : dnsVpnEnabled
                        ? 'bg-amber-50 text-amber-700 dark:bg-amber-500/15 dark:text-amber-300'
                        : 'bg-gray-100 text-gray-500 dark:bg-white/[0.07] dark:text-gray-400'
                  }`}
                >
                  {dnsVpnRunning ? 'Actif' : dnsVpnEnabled ? 'En attente' : 'Désactivé'}
                </span>
              </div>
              <p className="sc-tabular mt-0.5 text-xs text-gray-500 dark:text-gray-400">
                Wi-Fi & 4G/5G · {dnsBlockedTodayCount} blocage(s) aujourd’hui
              </p>
            </div>
          </div>

          {isNativeSelfControl && onRequestVpnConsent && (!vpnConsented || !dnsVpnRunning) ? (
            <button
              type="button"
              disabled={busy}
              onClick={() => void run(onRequestVpnConsent)}
              className="inline-flex shrink-0 items-center gap-1.5 rounded-xl bg-blue-600 px-3 py-2 text-xs font-semibold text-white sc-solid-white"
            >
              <ShieldCheck className="h-3.5 w-3.5" />
              <span>Activer</span>
            </button>
          ) : (
            <button
              type="button"
              disabled={busy || (dnsVpnEnabled && !canWeaken)}
              onClick={() => void run(() => onUpdateDns({ dnsVpnEnabled: !dnsVpnEnabled }))}
              className="sc-switch"
              data-checked={dnsVpnEnabled ? 'true' : 'false'}
              aria-label="Activer le pare-feu DNS"
            >
              <span className="sc-switch-thumb" />
            </button>
          )}
        </div>

        {/* Clean Switch Rows: SafeSearch & App <-> Web Coupling */}
        <div className="divide-y divide-gray-100 border-t border-gray-100 dark:divide-white/[0.06] dark:border-white/[0.06]">
          <button
            type="button"
            disabled={busy || (dnsForceSafeSearch && !canWeaken)}
            onClick={() => void run(() => onUpdateDns({ dnsForceSafeSearch: !dnsForceSafeSearch }))}
            className="flex w-full items-center justify-between gap-3 px-4 py-3 text-left transition hover:bg-gray-50 disabled:opacity-50 dark:hover:bg-white/[0.02]"
          >
            <div className="flex min-w-0 items-center gap-2.5">
              <SearchCheck className="h-4 w-4 shrink-0 text-blue-600 dark:text-blue-400" />
              <div className="min-w-0">
                <div className="text-xs font-medium text-gray-900 dark:text-white">
                  SafeSearch & YouTube restreint
                </div>
                <div className="truncate text-[11px] text-gray-500 dark:text-gray-400">
                  Filtre Google, Bing et YouTube automatiquement
                </div>
              </div>
            </div>
            <span
              className="sc-switch"
              data-variant="accent"
              data-checked={dnsForceSafeSearch ? 'true' : 'false'}
            >
              <span className="sc-switch-thumb" />
            </span>
          </button>

          <button
            type="button"
            disabled={busy || (dnsCoupleAppWeb && !canWeaken)}
            onClick={() => void run(() => onUpdateDns({ dnsCoupleAppWeb: !dnsCoupleAppWeb }))}
            className="flex w-full items-center justify-between gap-3 px-4 py-3 text-left transition hover:bg-gray-50 disabled:opacity-50 dark:hover:bg-white/[0.02]"
          >
            <div className="flex min-w-0 items-center gap-2.5">
              <Link2 className="h-4 w-4 shrink-0 text-blue-600 dark:text-blue-400" />
              <div className="min-w-0">
                <div className="text-xs font-medium text-gray-900 dark:text-white">
                  Bloquer aussi la version Web
                </div>
                <div className="truncate text-[11px] text-gray-500 dark:text-gray-400">
                  Une appli bloquée est aussi coupée dans le navigateur
                </div>
              </div>
            </div>
            <span
              className="sc-switch"
              data-variant="accent"
              data-checked={dnsCoupleAppWeb ? 'true' : 'false'}
            >
              <span className="sc-switch-thumb" />
            </span>
          </button>
        </div>
      </div>

      {/* Categories Grid (Mobile-friendly 2 columns, zero text clipping) */}
      <div className="sc-card p-4">
        <div className="mb-3 flex items-center justify-between">
          <span className="text-xs font-semibold text-gray-900 dark:text-white">
            Catégories filtrées
          </span>
          <span className="sc-tabular text-[11px] text-gray-500 dark:text-gray-400">
            {dnsCategories.length}/{DNS_CATEGORY_META.length} bloquées
          </span>
        </div>

        <div className="grid grid-cols-2 gap-2">
          {DNS_CATEGORY_META.map(({ id, label, desc, Icon }) => {
            const active = dnsCategories.includes(id);
            const lockedOn = active && !canWeaken;
            return (
              <button
                key={id}
                type="button"
                disabled={busy || lockedOn}
                onClick={() => toggleCategory(id)}
                className={`flex flex-col items-start rounded-xl border p-3 text-left transition ${
                  active
                    ? 'border-rose-200 bg-rose-50/70 dark:border-rose-500/35 dark:bg-rose-500/10'
                    : 'border-gray-200 bg-white hover:bg-gray-50 dark:border-white/[0.08] dark:bg-white/[0.02]'
                }`}
              >
                <div className="flex w-full items-center justify-between gap-1">
                  <Icon
                    className={`h-4 w-4 ${
                      active ? 'text-rose-600 dark:text-rose-400' : 'text-gray-400'
                    }`}
                  />
                  {lockedOn ? (
                    <Lock className="h-3.5 w-3.5 text-rose-600" />
                  ) : (
                    <span
                      className={`h-2 w-2 rounded-full ${
                        active ? 'bg-rose-600' : 'bg-gray-300 dark:bg-gray-600'
                      }`}
                    />
                  )}
                </div>
                <div className="mt-2 text-xs font-semibold text-gray-900 dark:text-white">
                  {label}
                </div>
                <div className="mt-0.5 text-[11px] text-gray-500 dark:text-gray-400">{desc}</div>
              </button>
            );
          })}
        </div>
      </div>

      {/* Collapsible Custom Domains Accordion */}
      <div className="sc-card overflow-hidden">
        <button
          type="button"
          onClick={() => setDomainsOpen((v) => !v)}
          className="flex w-full items-center justify-between gap-2 px-4 py-3.5 text-left transition hover:bg-gray-50 dark:hover:bg-white/[0.02]"
        >
          <div>
            <div className="text-xs font-semibold text-gray-900 dark:text-white">
              Sites personnalisés ({customCount})
            </div>
            <div className="text-[11px] text-gray-500 dark:text-gray-400">
              Bloquer ou autoriser des domaines précis
            </div>
          </div>
          {domainsOpen ? (
            <ChevronUp className="h-4 w-4 text-gray-400" />
          ) : (
            <ChevronDown className="h-4 w-4 text-gray-400" />
          )}
        </button>

        {domainsOpen && (
          <div className="space-y-3 border-t border-gray-100 p-4 dark:border-white/[0.06]">
            {/* Blacklist */}
            <div className="flex gap-2">
              <input
                type="text"
                value={newBlacklist}
                onChange={(e) => setNewBlacklist(e.target.value)}
                placeholder="Bloquer un site (ex: twitch.tv)"
                className="min-w-0 flex-1 rounded-xl border border-gray-200 bg-white px-3 py-2 text-xs text-gray-900 placeholder-gray-400 focus:border-blue-500 focus:outline-none dark:border-white/10 dark:bg-white/[0.04] dark:text-white"
              />
              <button
                type="button"
                disabled={busy || newBlacklist.trim().length < 3}
                onClick={() => addDomain('black')}
                className="inline-flex shrink-0 items-center gap-1 rounded-xl bg-rose-600 px-3 py-2 text-xs font-medium text-white sc-solid-white disabled:opacity-40"
              >
                <Ban className="h-3.5 w-3.5" />
                <span>Bloquer</span>
              </button>
            </div>
            {dnsBlacklist.length > 0 && (
              <div className="flex flex-wrap gap-1.5">
                {dnsBlacklist.map((d) => (
                  <span
                    key={d}
                    className="inline-flex items-center gap-1 rounded-lg bg-rose-50 px-2.5 py-1 text-xs font-medium text-rose-700 dark:bg-rose-500/15 dark:text-rose-200"
                  >
                    <span>{d}</span>
                    {canWeaken && (
                      <button
                        type="button"
                        onClick={() =>
                          void run(() =>
                            onUpdateDns({ dnsBlacklist: dnsBlacklist.filter((x) => x !== d) })
                          )
                        }
                      >
                        <Trash2 className="h-3 w-3" />
                      </button>
                    )}
                  </span>
                ))}
              </div>
            )}

            {/* Keywords */}
            <div className="flex gap-2">
              <input
                type="text"
                value={newKeyword}
                onChange={(e) => setNewKeyword(e.target.value)}
                placeholder="Bloquer mot-clé URL (ex: casino)"
                className="min-w-0 flex-1 rounded-xl border border-gray-200 bg-white px-3 py-2 text-xs text-gray-900 placeholder-gray-400 focus:border-blue-500 focus:outline-none dark:border-white/10 dark:bg-white/[0.04] dark:text-white"
              />
              <button
                type="button"
                disabled={busy || newKeyword.trim().length < 3}
                onClick={() => addDomain('kw')}
                className="inline-flex shrink-0 items-center gap-1 rounded-xl bg-amber-600 px-3 py-2 text-xs font-medium text-white sc-solid-white disabled:opacity-40"
              >
                <Plus className="h-3.5 w-3.5" />
                <span>Mot</span>
              </button>
            </div>
            {dnsBlockedKeywords.length > 0 && (
              <div className="flex flex-wrap gap-1.5">
                {dnsBlockedKeywords.map((kw) => (
                  <span
                    key={kw}
                    className="inline-flex items-center gap-1 rounded-lg bg-amber-50 px-2.5 py-1 text-xs font-medium text-amber-800 dark:bg-amber-500/15 dark:text-amber-200"
                  >
                    <span>*{kw}*</span>
                    {canWeaken && (
                      <button
                        type="button"
                        onClick={() =>
                          void run(() =>
                            onUpdateDns({
                              dnsBlockedKeywords: dnsBlockedKeywords.filter((x) => x !== kw),
                            })
                          )
                        }
                      >
                        <Trash2 className="h-3 w-3" />
                      </button>
                    )}
                  </span>
                ))}
              </div>
            )}

            {/* Whitelist */}
            <div className="flex gap-2">
              <input
                type="text"
                disabled={!canWeaken}
                value={newWhitelist}
                onChange={(e) => setNewWhitelist(e.target.value)}
                placeholder="Autoriser un site (ex: wikipedia.org)"
                className="min-w-0 flex-1 rounded-xl border border-gray-200 bg-white px-3 py-2 text-xs text-gray-900 placeholder-gray-400 disabled:opacity-50 dark:border-white/10 dark:bg-white/[0.04] dark:text-white"
              />
              <button
                type="button"
                disabled={busy || !canWeaken || newWhitelist.trim().length < 3}
                onClick={() => addDomain('white')}
                className="inline-flex shrink-0 items-center gap-1 rounded-xl bg-emerald-600 px-3 py-2 text-xs font-medium text-white sc-solid-white disabled:opacity-40"
              >
                <Plus className="h-3.5 w-3.5" />
                <span>Autoriser</span>
              </button>
            </div>
            {dnsWhitelist.length > 0 && (
              <div className="flex flex-wrap gap-1.5">
                {dnsWhitelist.map((d) => (
                  <span
                    key={d}
                    className="inline-flex items-center gap-1 rounded-lg bg-emerald-50 px-2.5 py-1 text-xs font-medium text-emerald-700 dark:bg-emerald-500/15 dark:text-emerald-200"
                  >
                    <span>{d}</span>
                    <button
                      type="button"
                      onClick={() =>
                        void run(() =>
                          onUpdateDns({ dnsWhitelist: dnsWhitelist.filter((x) => x !== d) })
                        )
                      }
                    >
                      <Trash2 className="h-3 w-3" />
                    </button>
                  </span>
                ))}
              </div>
            )}
          </div>
        )}
      </div>

      {/* Collapsible Blocked DNS Log */}
      {recentDnsLogs.length > 0 && (
        <div className="sc-card overflow-hidden">
          <button
            type="button"
            onClick={() => setLogsOpen((v) => !v)}
            className="flex w-full items-center justify-between gap-2 px-4 py-3.5 text-left transition hover:bg-gray-50 dark:hover:bg-white/[0.02]"
          >
            <span className="text-xs font-semibold text-gray-900 dark:text-white">
              Derniers blocages DNS ({recentDnsLogs.length})
            </span>
            {logsOpen ? (
              <ChevronUp className="h-4 w-4 text-gray-400" />
            ) : (
              <ChevronDown className="h-4 w-4 text-gray-400" />
            )}
          </button>
          {logsOpen && (
            <div className="max-h-56 divide-y divide-gray-100 overflow-y-auto border-t border-gray-100 dark:divide-white/[0.05] dark:border-white/[0.06]">
              {recentDnsLogs.map((log, i) => (
                <div
                  key={`${log.timestamp}-${log.domain}-${i}`}
                  className="flex items-center justify-between gap-2 px-4 py-2 text-xs"
                >
                  <span className="truncate font-mono text-gray-800 dark:text-gray-200">
                    {log.domain}
                  </span>
                  <div className="flex shrink-0 items-center gap-2">
                    <span className="rounded bg-rose-50 px-1.5 py-0.5 text-[10px] font-medium text-rose-700 dark:bg-rose-500/15 dark:text-rose-300">
                      {log.category}
                    </span>
                    <span className="sc-tabular text-[11px] text-gray-400">
                      {new Date(log.timestamp).toLocaleTimeString('fr-FR', {
                        hour: '2-digit',
                        minute: '2-digit',
                      })}
                    </span>
                  </div>
                </div>
              ))}
            </div>
          )}
        </div>
      )}
    </div>
  );
};
