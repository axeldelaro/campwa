import React, { useEffect, useState } from 'react';
import {
  EyeOff,
  Flame,
  Layers,
  Lock,
  PackageCheck,
  PanelTopClose,
  RotateCcw,
  Scissors,
  ShieldAlert,
  ShieldCheck,
  Snowflake,
  Sparkles,
  Zap,
} from 'lucide-react';
import type { DataScreenTimeMsg, DataSystemStatusMsg } from '../types/sentinel';
import { DnsFirewallCard } from './DnsFirewallCard';

interface AdvancedShieldPanelProps {
  screenTime: DataScreenTimeMsg | null;
  systemStatus: DataSystemStatusMsg | null;
  nowMs: number;
  onUpdateAdvanced: (opts: {
    readOnlyMinutes?: number;
    reelsSwipeLimit?: number;
    reelsCooldownMin?: number;
    resetReelsCooldown?: boolean;
    incognitoBlockEnabled?: boolean;
    webKeywordGuardEnabled?: boolean;
    surgicalSettingsPinEnabled?: boolean;
    multiWindowGuardEnabled?: boolean;
    quickSettingsGuardEnabled?: boolean;
    backdoorGuardEnabled?: boolean;
    parentQuarantineNewApps?: boolean;
    dnsVpnEnabled?: boolean;
    dnsCategories?: string[];
    dnsForceSafeSearch?: boolean;
    dnsCoupleAppWeb?: boolean;
    dnsBlacklist?: string[];
    dnsWhitelist?: string[];
    dnsBlockedKeywords?: string[];
    feedKillerTargets?: string[];
  }) => Promise<void>;
  onMdmHardenAll?: () => Promise<void>;
}

const PARENT_FEED_KILLERS = [
  { id: 'tiktok_feed', label: 'TikTok' },
  { id: 'yt_shorts', label: 'YouTube Shorts' },
  { id: 'ig_reels', label: 'Instagram Reels' },
  { id: 'snap_spotlight', label: 'Snapchat Spotlight' },
  { id: 'fb_reels', label: 'Facebook Reels' },
  { id: 'x_foryou', label: 'X « Pour vous »' },
];

const REELS_PRESETS = [
  { val: 0, label: 'Illimité' },
  { val: 10, label: '10' },
  { val: 15, label: '15' },
  { val: 25, label: '25' },
  { val: 40, label: '40' },
];

const FREEZE_PRESETS = [
  { min: 0, label: 'Désactiver' },
  { min: 10, label: '10 min' },
  { min: 30, label: '30 min' },
  { min: 60, label: '1 heure' },
];

export const AdvancedShieldPanel: React.FC<AdvancedShieldPanelProps> = ({
  screenTime,
  systemStatus,
  nowMs,
  onUpdateAdvanced,
  onMdmHardenAll,
}) => {
  const [reelsCooldown, setReelsCooldown] = useState(15);
  const [busyKey, setBusyKey] = useState<string | null>(null);

  useEffect(() => {
    if (screenTime?.reelsCooldownMin) {
      setReelsCooldown(screenTime.reelsCooldownMin);
    }
  }, [screenTime?.reelsCooldownMin]);

  const shieldScore = screenTime?.shieldScore ?? systemStatus?.shieldScore ?? 0;
  const isMdm = Boolean(systemStatus?.mdmDeviceOwner);
  const readOnlyUntil = screenTime?.readOnlyUntilMs ?? 0;
  const isReadOnly = readOnlyUntil > nowMs;
  const reelsLimit = screenTime?.reelsSwipeLimit ?? 0;
  const reelsToday = screenTime?.reelsSwipesToday ?? 0;
  const reelsSession = screenTime?.reelsSwipesSession ?? 0;
  const reelsCooling = (screenTime?.reelsCooldownUntilMs ?? 0) > nowMs;

  const incognitoOn = screenTime?.incognitoBlockEnabled ?? true;
  const webKeywordsOn = screenTime?.webKeywordGuardEnabled ?? true;
  const surgicalPinOn = screenTime?.surgicalSettingsPinEnabled ?? true;
  const multiWindowOn = screenTime?.multiWindowGuardEnabled ?? true;
  const quickSettingsOn = screenTime?.quickSettingsGuardEnabled ?? true;
  const backdoorOn = screenTime?.backdoorGuardEnabled ?? true;
  const parentQuarantineOn = screenTime?.parentQuarantineNewApps ?? false;

  const runAction = async (key: string, fn: () => Promise<void>) => {
    setBusyKey(key);
    try {
      await fn();
    } finally {
      setBusyKey(null);
    }
  };

  const guardRows = [
    {
      key: 'quarantine',
      title: 'Quarantaine auto des nouvelles applis',
      desc: 'Bloque immédiatement toute nouvelle application installée jusqu’à votre validation.',
      active: parentQuarantineOn,
      Icon: PackageCheck,
      onToggle: () => onUpdateAdvanced({ parentQuarantineNewApps: !parentQuarantineOn }),
    },
    {
      key: 'backdoor',
      title: 'Protection anti-désinstallation & Play Store',
      desc: 'Bloque « Infos appli », gestionnaires OEM, barre de recherche Paramètres et Désinstaller dans le Store.',
      active: backdoorOn,
      Icon: ShieldAlert,
      onToggle: () => onUpdateAdvanced({ backdoorGuardEnabled: !backdoorOn }),
    },
    {
      key: 'surgical',
      title: 'Verrou chirurgical des Paramètres',
      desc: 'Laisse Wi-Fi et Son ouverts, mais bloque Admin, Accessibilité, Développeur, Date/Heure et Reset.',
      active: surgicalPinOn,
      Icon: Lock,
      onToggle: () => onUpdateAdvanced({ surgicalSettingsPinEnabled: !surgicalPinOn }),
    },
    {
      key: 'multiwin',
      title: 'Garde-fou Écran scindé & Fenêtres flottantes',
      desc: 'Inspecte toutes les fenêtres visibles simultanément pour bloquer les contournements multi-fenêtres.',
      active: multiWindowOn,
      Icon: Layers,
      onToggle: () => onUpdateAdvanced({ multiWindowGuardEnabled: !multiWindowOn }),
    },
    {
      key: 'quickshade',
      title: 'Verrouillage du volet Tuiles rapides',
      desc: 'Referme le volet système pendant le Couvre-feu, la Pause écran ou le Mode Perdu.',
      active: quickSettingsOn,
      Icon: PanelTopClose,
      onToggle: () => onUpdateAdvanced({ quickSettingsGuardEnabled: !quickSettingsOn }),
    },
    {
      key: 'incognito',
      title: 'Blocage de la navigation privée',
      desc: 'Ferme automatiquement les onglets Incognito dans Chrome, Firefox, Edge, Brave et Samsung Internet.',
      active: incognitoOn,
      Icon: EyeOff,
      onToggle: () => onUpdateAdvanced({ incognitoBlockEnabled: !incognitoOn }),
    },
    {
      key: 'webkw',
      title: 'Surveillance des mots-clés Web en direct',
      desc: 'Alerte le parent en cas de recherche sensible dans les navigateurs.',
      active: webKeywordsOn,
      Icon: Sparkles,
      onToggle: () => onUpdateAdvanced({ webKeywordGuardEnabled: !webKeywordsOn }),
    },
  ];

  return (
    <div className="space-y-4">
      {/* ==================== SHIELD HEALTH & 1-CLICK MDM HARDENING ==================== */}
      <div className="sc-card p-4 sm:p-5">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="flex items-center gap-3">
            <div className="flex h-11 w-11 shrink-0 items-center justify-center rounded-xl border border-gray-200 bg-gray-50 dark:border-white/10 dark:bg-white/[0.04]">
              <span
                className={`sc-tabular text-sm font-bold ${
                  shieldScore >= 80
                    ? 'text-emerald-600 dark:text-emerald-400'
                    : shieldScore >= 55
                      ? 'text-amber-600 dark:text-amber-400'
                      : 'text-rose-600 dark:text-rose-400'
                }`}
              >
                {shieldScore}%
              </span>
            </div>
            <div>
              <h3 className="text-sm font-semibold text-gray-900 dark:text-white">
                Indice de protection anti-désinstallation
              </h3>
              <p className="text-xs text-gray-500 dark:text-gray-400">
                {isMdm
                  ? 'Appareil entièrement géré (MDM) · Service d’accessibilité renforcé actif'
                  : 'Mode Code 6 chiffres · Protections Accessibilité et Admin actif'}
              </p>
            </div>
          </div>

          {isMdm && onMdmHardenAll && (
            <button
              type="button"
              disabled={busyKey === 'harden'}
              onClick={() => void runAction('harden', onMdmHardenAll)}
              className="inline-flex items-center gap-1.5 rounded-lg bg-slate-900 px-3.5 py-2 text-xs font-medium text-white sc-solid-white transition hover:bg-slate-800 disabled:opacity-50 dark:bg-blue-600 dark:hover:bg-blue-700"
            >
              <Zap className="h-3.5 w-3.5" />
              <span>{busyKey === 'harden' ? 'Application…' : 'Tout durcir (MDM)'}</span>
            </button>
          )}
        </div>

        <div className="mt-3.5 h-1.5 w-full overflow-hidden rounded-full bg-gray-100 dark:bg-white/[0.08]">
          <div
            className={`h-full rounded-full transition-all duration-300 ${
              shieldScore >= 80 ? 'bg-emerald-500' : shieldScore >= 55 ? 'bg-amber-500' : 'bg-rose-500'
            }`}
            style={{ width: `${Math.max(6, shieldScore)}%` }}
          />
        </div>
      </div>

      {/* ==================== PROTECTION SWITCHES (GROUPED NATIVE LIST) ==================== */}
      <div className="sc-card overflow-hidden">
        <div className="flex items-center gap-2 border-b border-gray-100 px-4 py-3 dark:border-white/[0.06] sm:px-5">
          <ShieldCheck className="h-4 w-4 text-emerald-600 dark:text-emerald-400" />
          <h3 className="text-sm font-semibold text-gray-900 dark:text-white">
            Protections Accessibilité & Anti-contournement
          </h3>
        </div>

        <div className="divide-y divide-gray-100 dark:divide-white/[0.06]">
          {guardRows.map(({ key, title, desc, active, Icon, onToggle }) => (
            <button
              key={key}
              type="button"
              disabled={busyKey === key}
              onClick={() => void runAction(key, onToggle)}
              className="flex w-full items-center justify-between gap-4 px-4 py-3 text-left transition hover:bg-gray-50/80 disabled:opacity-60 dark:hover:bg-white/[0.02] sm:px-5"
            >
              <div className="flex min-w-0 items-start gap-3">
                <Icon
                  className={`mt-0.5 h-4 w-4 shrink-0 ${
                    active ? 'text-gray-900 dark:text-white' : 'text-gray-400 dark:text-gray-500'
                  }`}
                />
                <div className="min-w-0">
                  <div className="text-[13px] font-medium text-gray-900 dark:text-white">{title}</div>
                  <div className="mt-0.5 text-xs leading-relaxed text-gray-500 dark:text-gray-400">
                    {desc}
                  </div>
                </div>
              </div>
              <span className="sc-switch" data-checked={active ? 'true' : 'false'}>
                <span className="sc-switch-thumb" />
              </span>
            </button>
          ))}
        </div>
      </div>

      {/* ==================== TIKTOK / SHORTS / REELS SWIPE QUOTA ==================== */}
      <div className="sc-card p-4 sm:p-5">
        <div className="flex flex-wrap items-start justify-between gap-3">
          <div className="flex items-start gap-3">
            <div className="flex h-9 w-9 shrink-0 items-center justify-center rounded-lg bg-rose-50 text-rose-600 dark:bg-rose-500/15 dark:text-rose-400">
              <Flame className="h-4 w-4" />
            </div>
            <div>
              <h3 className="text-sm font-semibold text-gray-900 dark:text-white">
                Limite de swipes — TikTok, Shorts & Reels
              </h3>
              <p className="mt-0.5 text-xs text-gray-500 dark:text-gray-400">
                Détection triple moteur (Scroll + Pager + Empreinte vidéo) : coupe automatiquement le flux après le quota.
              </p>
            </div>
          </div>

          <div className="flex items-center gap-2 text-xs">
            <span className="sc-tabular rounded-lg border border-gray-200 bg-gray-50 px-2.5 py-1 font-medium text-gray-700 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200">
              {reelsLimit > 0 ? `${reelsSession}/${reelsLimit} session` : 'Illimité'} · {reelsToday} auj.
            </span>
            {reelsCooling && (
              <button
                type="button"
                onClick={() =>
                  void runAction('reels_reset', () => onUpdateAdvanced({ resetReelsCooldown: true }))
                }
                className="inline-flex items-center gap-1 rounded-lg bg-emerald-600 px-2.5 py-1 font-medium text-white sc-solid-white hover:bg-emerald-700"
              >
                <RotateCcw className="h-3 w-3" />
                Débloquer
              </button>
            )}
          </div>
        </div>

        <div className="sc-segment mt-3.5 grid-cols-5">
          {REELS_PRESETS.map((opt) => (
            <button
              key={opt.val}
              type="button"
              onClick={() =>
                void runAction(`reels_${opt.val}`, () =>
                  onUpdateAdvanced({ reelsSwipeLimit: opt.val, reelsCooldownMin: reelsCooldown })
                )
              }
              className={`rounded-lg px-2 py-2 text-xs font-medium transition ${
                reelsLimit === opt.val
                  ? 'bg-white text-gray-900 shadow-sm dark:bg-[#232a38] dark:text-white'
                  : 'text-gray-600 hover:text-gray-900 dark:text-gray-300 dark:hover:text-white'
              }`}
            >
              {opt.val === 0 ? opt.label : `${opt.label} vidéos`}
            </button>
          ))}
        </div>

        {reelsLimit > 0 && (
          <div className="mt-3 flex flex-wrap items-center justify-between gap-2 rounded-xl border border-gray-100 bg-gray-50/70 px-3 py-2 text-xs dark:border-white/[0.06] dark:bg-white/[0.02]">
            <span className="text-gray-600 dark:text-gray-300">
              Pause obligatoire après {reelsLimit} vidéos :
            </span>
            <div className="flex gap-1">
              {[10, 15, 30, 60].map((m) => (
                <button
                  key={m}
                  type="button"
                  onClick={() => {
                    setReelsCooldown(m);
                    void onUpdateAdvanced({ reelsSwipeLimit: reelsLimit, reelsCooldownMin: m });
                  }}
                  className={`rounded-md px-2.5 py-1 text-xs font-medium transition ${
                    reelsCooldown === m
                      ? 'bg-blue-600 text-white sc-solid-white'
                      : 'border border-gray-200 bg-white text-gray-600 hover:bg-gray-50 dark:border-white/10 dark:bg-white/[0.05] dark:text-gray-300'
                  }`}
                >
                  {m}m
                </button>
              ))}
            </div>
          </div>
        )}
      </div>

      {/* ==================== IN-APP FEED KILLER (INCLUDES TIKTOK) ==================== */}
      <div className="sc-card p-4 sm:p-5">
        <div className="flex items-start gap-3">
          <div className="flex h-9 w-9 shrink-0 items-center justify-center rounded-lg bg-gray-100 text-gray-700 dark:bg-white/[0.06] dark:text-gray-300">
            <Scissors className="h-4 w-4" />
          </div>
          <div>
            <h3 className="text-sm font-semibold text-gray-900 dark:text-white">
              Coupe-circuit des flux infinis In-App
            </h3>
            <p className="mt-0.5 text-xs text-gray-500 dark:text-gray-400">
              Ferme instantanément les formats courts addictifs tout en laissant les vidéos longues et messageries utilisables.
            </p>
          </div>
        </div>

        <div className="mt-3.5 flex flex-wrap gap-2">
          {PARENT_FEED_KILLERS.map((fk) => {
            const current = screenTime?.feedKillerTargets ?? [];
            const active = current.includes(fk.id);
            return (
              <button
                key={fk.id}
                type="button"
                disabled={busyKey === `fk_${fk.id}`}
                onClick={() => {
                  const next = active ? current.filter((x) => x !== fk.id) : [...current, fk.id];
                  void runAction(`fk_${fk.id}`, () =>
                    onUpdateAdvanced({ feedKillerTargets: next })
                  );
                }}
                className={`inline-flex items-center gap-1.5 rounded-lg border px-3 py-1.5 text-xs font-medium transition ${
                  active
                    ? 'border-rose-600 bg-rose-600 text-white sc-solid-white'
                    : 'border-gray-200 bg-white text-gray-700 hover:bg-gray-50 dark:border-white/10 dark:bg-white/[0.03] dark:text-gray-200 dark:hover:bg-white/[0.07]'
                }`}
              >
                <span>{fk.label}</span>
                {active && <span className="text-[10px] opacity-85">· Bloqué</span>}
              </button>
            );
          })}
        </div>
      </div>

      {/* ==================== READ-ONLY TOUCH FREEZE ==================== */}
      <div className="sc-card p-4 sm:p-5">
        <div className="flex items-start justify-between gap-3">
          <div className="flex items-start gap-3">
            <div className="flex h-9 w-9 shrink-0 items-center justify-center rounded-lg bg-amber-50 text-amber-600 dark:bg-amber-500/15 dark:text-amber-400">
              <Snowflake className="h-4 w-4" />
            </div>
            <div>
              <div className="flex items-center gap-2">
                <h3 className="text-sm font-semibold text-gray-900 dark:text-white">
                  Gel tactile (Lecture seule)
                </h3>
                {isReadOnly && (
                  <span className="rounded-md bg-amber-500 px-1.5 py-0.5 text-[10px] font-semibold text-white sc-solid-white">
                    Actif
                  </span>
                )}
              </div>
              <p className="mt-0.5 text-xs text-gray-500 dark:text-gray-400">
                Laisse le contenu visible à l’écran mais bloque les interactions tactiles.
              </p>
            </div>
          </div>
        </div>

        <div className="sc-segment mt-3.5 grid-cols-4">
          {FREEZE_PRESETS.map((p) => {
            const active = p.min === 0 ? !isReadOnly : isReadOnly && p.min === 10;
            return (
              <button
                key={p.min}
                type="button"
                disabled={busyKey === `freeze_${p.min}`}
                onClick={() =>
                  void runAction(`freeze_${p.min}`, () =>
                    onUpdateAdvanced({ readOnlyMinutes: p.min })
                  )
                }
                className={`rounded-lg px-2 py-2 text-xs font-medium transition ${
                  p.min === 0 && isReadOnly
                    ? 'bg-rose-600 text-white sc-solid-white'
                    : active
                      ? 'bg-white text-gray-900 shadow-sm dark:bg-[#232a38] dark:text-white'
                      : 'text-gray-600 hover:text-gray-900 dark:text-gray-300 dark:hover:text-white'
                }`}
              >
                {p.label}
              </button>
            );
          })}
        </div>
      </div>

      {/* ==================== BUILT-IN LOCAL DNS / VPN FIREWALL ==================== */}
      <DnsFirewallCard
        dnsVpnEnabled={Boolean(screenTime?.dnsVpnEnabled)}
        dnsVpnRunning={Boolean(screenTime?.dnsVpnRunning)}
        vpnConsented={screenTime?.dnsVpnConsented ?? true}
        dnsCategories={screenTime?.dnsCategories ?? []}
        dnsForceSafeSearch={screenTime?.dnsForceSafeSearch ?? true}
        dnsCoupleAppWeb={screenTime?.dnsCoupleAppWeb ?? true}
        dnsBlacklist={screenTime?.dnsBlacklist ?? []}
        dnsWhitelist={screenTime?.dnsWhitelist ?? []}
        dnsBlockedKeywords={screenTime?.dnsBlockedKeywords ?? []}
        dnsBlockedTodayCount={screenTime?.dnsBlockedTodayCount ?? 0}
        recentDnsLogs={screenTime?.recentDnsLogs ?? []}
        canWeaken={true}
        onUpdateDns={async (patch) => {
          await onUpdateAdvanced(patch);
        }}
      />
    </div>
  );
};
