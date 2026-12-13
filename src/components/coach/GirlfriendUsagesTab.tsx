import React, { useEffect, useState } from 'react';
import {
  Bell,
  Clock,
  Film,
  Flame,
  Layers,
  Pencil,
  Play,
  Plus,
  ShieldAlert,
  Sparkles,
  Square,
  Timer,
  Trash2,
  X,
} from 'lucide-react';
import { SentinelNative } from '../../native/sentinelPlugin';
import type { CoachState, GirlfriendAppRuleItem } from '../../types/coach';
import type { NativePortalState } from '../../types/sentinel';
import type { InstalledAppEntry } from '../../types/coach';

interface GirlfriendUsagesTabProps {
  state: CoachState;
  portal: NativePortalState | null;
  onStateChange: (next: CoachState) => void;
  onRefreshAll: () => Promise<void>;
}

const TRIGGER_LABELS: Record<GirlfriendAppRuleItem['triggerKind'], string> = {
  on_open: 'À l’ouverture',
  session_minutes: 'Session continue',
  daily_minutes: 'Total du jour',
  scroll_count: 'Scrolls / Vidéos',
};

const ACTION_LABELS: Record<GirlfriendAppRuleItem['actionKind'], string> = {
  slideshow: '🎞 Lancer un Diapo',
  overlay_photo: '📸 Photo imposée',
  overlay_video: '🎬 Vidéo imposée',
  floating_bubble: '💬 Bulle flottante',
  voice_call: '📞 Appel de ta copine',
  chat_message: '💌 Message + photo chat',
  gentle_pause: '⏸ Pause douce + accueil',
};

const POPULAR_FOCUS_APPS = [
  { pkg: 'com.zhiliaoapp.musically', label: 'TikTok' },
  { pkg: 'com.instagram.android', label: 'Instagram' },
  { pkg: 'com.google.android.youtube', label: 'YouTube' },
  { pkg: 'com.snapchat.android', label: 'Snapchat' },
];

export const GirlfriendUsagesTab: React.FC<GirlfriendUsagesTabProps> = ({
  state,
  portal,
  onStateChange,
  onRefreshAll,
}) => {
  const [installedApps, setInstalledApps] = useState<InstalledAppEntry[]>([]);
  const [statusMsg, setStatusMsg] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  // Focus State
  const [focusDurMin, setFocusDurMin] = useState(25);
  const [focusApps, setFocusApps] = useState<string[]>([
    'com.zhiliaoapp.musically',
    'com.instagram.android',
    'com.google.android.youtube',
  ]);
  const [focusSlideId, setFocusSlideId] = useState(state.gfFocusSlideshowId || '');

  // Rule Editor Modal
  const [ruleModalOpen, setRuleModalOpen] = useState(false);
  const [editRuleId, setEditRuleId] = useState<string | undefined>(undefined);
  const [rulePkg, setRulePkg] = useState('com.zhiliaoapp.musically');
  const [ruleAppName, setRuleAppName] = useState('TikTok');
  const [ruleTrig, setRuleTrig] = useState<GirlfriendAppRuleItem['triggerKind']>('session_minutes');
  const [ruleThresh, setRuleThresh] = useState(10);
  const [ruleAction, setRuleAction] = useState<GirlfriendAppRuleItem['actionKind']>('slideshow');
  const [ruleSlideId, setRuleSlideId] = useState('');
  const [ruleDurSec, setRuleDurSec] = useState(45);
  const [ruleCooldown, setRuleCooldown] = useState(10);
  const [ruleMsg, setRuleMsg] = useState('');
  const [ruleNightOnly, setRuleNightOnly] = useState(false);

  useEffect(() => {
    void SentinelNative.listInstalledAppsSimple()
      .then((res) => setInstalledApps(res.apps || []))
      .catch(() => {});
  }, []);

  const slideshows = state.slideshows || [];
  const rules = state.appUsageRules || [];
  const a11yOk = portal?.permissions?.accessibilityService ?? false;
  const usageOk = portal?.permissions?.usageAccess ?? false;
  const overlayOk = portal?.permissions?.overlay ?? false;
  const missingAnyPerm = !a11yOk || !usageOk || !overlayOk;

  const focusRemainingMin =
    state.gfFocusUntilMs && state.gfFocusUntilMs > Date.now()
      ? Math.max(1, Math.ceil((state.gfFocusUntilMs - Date.now()) / 60_000))
      : 0;

  const openNewRuleForApp = (pkg: string, appName: string) => {
    setEditRuleId(undefined);
    setRulePkg(pkg);
    setRuleAppName(appName);
    setRuleTrig('session_minutes');
    setRuleThresh(10);
    setRuleAction(slideshows.length > 0 ? 'slideshow' : 'overlay_photo');
    setRuleSlideId(slideshows[0]?.id || '');
    setRuleDurSec(45);
    setRuleCooldown(10);
    setRuleMsg('');
    setRuleNightOnly(false);
    setRuleModalOpen(true);
  };

  const openEditRule = (r: GirlfriendAppRuleItem) => {
    setEditRuleId(r.id);
    setRulePkg(r.packageName);
    setRuleAppName(r.appName);
    setRuleTrig(r.triggerKind);
    setRuleThresh(r.thresholdValue || 10);
    setRuleAction(r.actionKind);
    setRuleSlideId(r.slideshowId);
    setRuleDurSec(r.overlayDurationSec);
    setRuleCooldown(r.cooldownMin);
    setRuleMsg(r.customMessage);
    setRuleNightOnly(r.scheduleStartMin >= 0 && r.scheduleEndMin >= 0);
    setRuleModalOpen(true);
  };

  const handleSaveRule = async () => {
    setBusy(true);
    try {
      const next = await SentinelNative.saveGirlfriendAppRule({
        id: editRuleId,
        packageName: rulePkg,
        appName: ruleAppName,
        enabled: true,
        triggerKind: ruleTrig,
        thresholdValue: ruleTrig === 'on_open' ? 1 : Math.max(1, ruleThresh),
        actionKind: ruleAction,
        slideshowId: ruleSlideId,
        overlayDurationSec: ruleDurSec,
        cooldownMin: ruleCooldown,
        customMessage: ruleMsg.trim(),
        scheduleStartMin: ruleNightOnly ? 23 * 60 : -1,
        scheduleEndMin: ruleNightOnly ? 7 * 60 : -1,
      });
      onStateChange(next);
      setRuleModalOpen(false);
      setStatusMsg(`Règle ${ruleAppName} enregistrée ❤️`);
    } catch (e: unknown) {
      setStatusMsg(e instanceof Error ? e.message : 'Erreur enregistrement.');
    } finally {
      setBusy(false);
    }
  };

  const formatRuleSummary = (r: GirlfriendAppRuleItem) => {
    const trigStr =
      r.triggerKind === 'on_open'
        ? 'Dès ouverture'
        : r.triggerKind === 'scroll_count'
          ? `Après ${r.thresholdValue} scrolls`
          : r.triggerKind === 'daily_minutes'
            ? `Après ${r.thresholdValue}m/jour`
            : `Après ${r.thresholdValue}m de suite`;
    const durStr =
      r.actionKind === 'floating_bubble' || r.actionKind === 'voice_call' || r.actionKind === 'chat_message'
        ? ''
        : r.overlayDurationSec <= 0
          ? ' · ♾️'
          : ` · ${r.overlayDurationSec}s`;
    return `${trigStr} → ${ACTION_LABELS[r.actionKind]}${durStr}`;
  };

  return (
    <div className="h-full overflow-y-auto px-3 pt-3 pb-24 space-y-3 bg-[#09090d]">
      {statusMsg && (
        <div className="rounded-xl bg-rose-500/15 border border-rose-400/30 px-3 py-2 text-[12px] text-rose-200 flex items-center justify-between">
          <span>{statusMsg}</span>
          <button type="button" onClick={() => setStatusMsg(null)} className="px-1 text-white/60">
            ✕
          </button>
        </div>
      )}

      {/* Missing Permissions Banner */}
      {missingAnyPerm && (
        <div className="rounded-2xl bg-amber-500/10 border border-amber-400/30 p-3 space-y-2">
          <div className="text-[12px] font-bold text-amber-200 flex items-center gap-1.5">
            <ShieldAlert className="w-4 h-4 text-amber-400 shrink-0" />
            Autorisations requises pour détecter TikTok & tes applis
          </div>
          <div className="flex flex-wrap gap-1.5">
            {!a11yOk && (
              <button
                type="button"
                onClick={() => void SentinelNative.requestAccessibilityPermission().then(() => onRefreshAll())}
                className="px-2.5 py-1.5 rounded-xl bg-amber-500/20 text-amber-100 text-[11px] font-semibold"
              >
                + Accessibilité (TikTok/Scrolls)
              </button>
            )}
            {!usageOk && (
              <button
                type="button"
                onClick={() => void SentinelNative.requestUsageAccessPermission().then(() => onRefreshAll())}
                className="px-2.5 py-1.5 rounded-xl bg-amber-500/20 text-amber-100 text-[11px] font-semibold"
              >
                + Temps d’écran
              </button>
            )}
            {!overlayOk && (
              <button
                type="button"
                onClick={() => void SentinelNative.requestOverlayPermission().then(() => onRefreshAll())}
                className="px-2.5 py-1.5 rounded-xl bg-amber-500/20 text-amber-100 text-[11px] font-semibold"
              >
                + Overlay
              </button>
            )}
          </div>
        </div>
      )}

      {/* Focus With Girlfriend */}
      <div className="rounded-2xl bg-white/[0.04] border border-white/10 p-3.5 space-y-2.5">
        <div className="flex items-center justify-between gap-2">
          <div>
            <h2 className="text-[14px] font-bold text-white flex items-center gap-1.5">
              <Flame className="w-4 h-4 text-rose-400" />
              Mode Focus avec {state.coachName}
            </h2>
            <p className="text-[11px] text-white/55">
              Si tu ouvres ces applis pendant le Focus, {state.coachName} s’affiche pour te ramener avec elle.
            </p>
          </div>
          {focusRemainingMin > 0 && (
            <span className="rounded-full bg-rose-500/25 border border-rose-400/40 px-2.5 py-1 text-[11px] font-bold text-rose-200 shrink-0">
              {focusRemainingMin}m
            </span>
          )}
        </div>

        {focusRemainingMin > 0 ? (
          <button
            type="button"
            onClick={async () => {
              const next = await SentinelNative.stopGirlfriendFocus();
              onStateChange(next);
            }}
            className="w-full py-2.5 rounded-xl bg-rose-500/20 border border-rose-400/35 text-rose-100 text-[12px] font-bold flex items-center justify-center gap-1.5"
          >
            <Square className="w-3.5 h-3.5 fill-rose-300" />
            Arrêter le Focus ({focusRemainingMin} min restantes)
          </button>
        ) : (
          <>
            <div className="flex flex-wrap gap-1.5">
              {POPULAR_FOCUS_APPS.map((a) => {
                const active = focusApps.includes(a.pkg);
                return (
                  <button
                    key={a.pkg}
                    type="button"
                    onClick={() =>
                      setFocusApps((prev) =>
                        prev.includes(a.pkg) ? prev.filter((p) => p !== a.pkg) : [...prev, a.pkg]
                      )
                    }
                    className={`px-2.5 py-1 rounded-xl text-[11px] font-semibold border ${
                      active ? 'bg-rose-500 text-white border-rose-400' : 'bg-white/5 text-white/65 border-white/10'
                    }`}
                  >
                    {a.label}
                  </button>
                );
              })}
            </div>

            {slideshows.length > 0 && (
              <select
                value={focusSlideId}
                onChange={(e) => setFocusSlideId(e.target.value)}
                className="w-full rounded-xl bg-white/5 border border-white/15 px-3 py-2 text-[12px] text-white outline-none"
              >
                <option value="" className="bg-[#14141d]">Rappel avec photo de la galerie</option>
                {slideshows.map((s) => (
                  <option key={s.id} value={s.id} className="bg-[#14141d]">
                    Diapo : {s.name}
                  </option>
                ))}
              </select>
            )}

            <div className="flex items-center gap-1.5">
              {[15, 25, 45, 60].map((m) => (
                <button
                  key={m}
                  type="button"
                  onClick={() => setFocusDurMin(m)}
                  className={`flex-1 py-1.5 rounded-xl text-[11px] font-bold border ${
                    focusDurMin === m ? 'bg-rose-500/25 border-rose-400 text-white' : 'bg-white/5 border-white/10 text-white/65'
                  }`}
                >
                  {m === 60 ? '1h' : `${m}m`}
                </button>
              ))}
              <button
                type="button"
                disabled={busy}
                onClick={async () => {
                  setBusy(true);
                  try {
                    const next = await SentinelNative.startGirlfriendFocus({
                      durationMin: focusDurMin,
                      apps: focusApps.length > 0 ? focusApps : ['__any_social__'],
                      slideshowId: focusSlideId,
                    });
                    onStateChange(next);
                    setStatusMsg(`Focus ${focusDurMin} min lancé avec ${state.coachName} ❤️`);
                  } finally {
                    setBusy(false);
                  }
                }}
                className="px-4 py-1.5 rounded-xl bg-gradient-to-r from-rose-500 to-fuchsia-600 text-white text-[11px] font-bold flex items-center gap-1"
              >
                <Play className="w-3 h-3 fill-white" />
                Lancer
              </button>
            </div>
          </>
        )}
      </div>

      {/* 1-Tap Presets */}
      <div className="rounded-2xl bg-white/[0.04] border border-white/10 p-3.5 space-y-2">
        <div className="text-[13px] font-bold text-white flex items-center gap-1.5">
          <Sparkles className="w-4 h-4 text-rose-400" />
          Routines rapides (1 tap)
        </div>
        <div className="grid grid-cols-1 gap-1.5">
          {([
            {
              key: 'tiktok_jalouse',
              title: '🎬 TikTok Jalouse',
              desc: 'Bulle après 5 min sur TikTok + Diapo après 15 min',
            },
            {
              key: 'anti_scroll_reels',
              title: '📜 Anti-Scroll TikTok / Reels / Shorts',
              desc: 'Photo imposée (20s) tous les 15 scrolls',
            },
            {
              key: 'soiree_douce',
              title: '🌙 Soirée Douce (23h–7h)',
              desc: 'Diapo d’elle si tu ouvres les réseaux tard le soir',
            },
          ] as const).map((p) => (
            <button
              key={p.key}
              type="button"
              disabled={busy}
              onClick={async () => {
                setBusy(true);
                try {
                  const next = await SentinelNative.applyGirlfriendPresetRoutine({ presetKey: p.key });
                  onStateChange(next);
                  setStatusMsg(`${p.title} ajoutée !`);
                } finally {
                  setBusy(false);
                }
              }}
              className="text-left rounded-xl bg-white/5 border border-white/10 px-3 py-2 flex items-center justify-between gap-2 active:scale-[0.99]"
            >
              <div className="min-w-0">
                <div className="text-[12px] font-bold text-white">{p.title}</div>
                <div className="text-[10px] text-white/55 truncate">{p.desc}</div>
              </div>
              <span className="text-[11px] font-bold text-rose-300 shrink-0">+ Ajouter</span>
            </button>
          ))}
        </div>
      </div>

      {/* Today's App Usage Quick Tap */}
      {state.topUsageToday && state.topUsageToday.length > 0 && (
        <div className="rounded-2xl bg-white/[0.04] border border-white/10 p-3.5 space-y-2">
          <div className="text-[12px] font-bold text-white flex items-center gap-1.5">
            <Clock className="w-3.5 h-3.5 text-rose-400" />
            Tes applis aujourd’hui (touche pour créer une règle)
          </div>
          <div className="flex flex-wrap gap-1.5">
            {state.topUsageToday.slice(0, 8).map((u) => (
              <button
                key={u.packageName}
                type="button"
                onClick={() => openNewRuleForApp(u.packageName, u.appName)}
                className="rounded-full bg-white/[0.06] border border-white/10 px-2.5 py-1 text-[11px] text-white/85 flex items-center gap-1"
              >
                <span className="font-semibold">{u.appName}</span>
                <span className="text-rose-300 font-bold">{u.usedMinutes}m</span>
              </button>
            ))}
          </div>
        </div>
      )}

      {/* Custom Per-App Rules */}
      <div className="rounded-2xl bg-white/[0.04] border border-white/10 p-3.5 space-y-2.5">
        <div className="flex items-center justify-between gap-2">
          <div className="text-[13px] font-bold text-white flex items-center gap-1.5">
            <Layers className="w-4 h-4 text-rose-400" />
            Mes Règles par appli ({rules.length})
          </div>
          <button
            type="button"
            onClick={() => openNewRuleForApp('com.zhiliaoapp.musically', 'TikTok')}
            className="px-2.5 py-1.5 rounded-xl bg-rose-500 text-white text-[11px] font-bold flex items-center gap-1"
          >
            <Plus className="w-3.5 h-3.5" />
            Règle
          </button>
        </div>

        {rules.length === 0 ? (
          <p className="text-[11px] text-white/50 text-center py-3">
            Aucune règle personnalisée. Utilise « + Règle » ou une routine rapide ci-dessus !
          </p>
        ) : (
          <div className="space-y-2">
            {rules.map((r) => (
              <div
                key={r.id}
                className={`rounded-xl border p-2.5 space-y-1.5 ${
                  r.enabled ? 'bg-white/[0.05] border-white/15' : 'bg-white/[0.02] border-white/5 opacity-60'
                }`}
              >
                <div className="flex items-center justify-between gap-2">
                  <div className="min-w-0">
                    <div className="text-[12px] font-bold text-white truncate flex items-center gap-1.5">
                      <span>{r.appName}</span>
                      {r.triggerCountToday > 0 && (
                        <span className="text-[9px] rounded-full bg-rose-500/20 text-rose-200 px-1.5 py-0.5">
                          {r.triggerCountToday}× auj.
                        </span>
                      )}
                    </div>
                    <div className="text-[11px] text-white/65 truncate">{formatRuleSummary(r)}</div>
                  </div>
                  <div className="flex items-center gap-1 shrink-0">
                    <button
                      type="button"
                      onClick={async () => {
                        const next = await SentinelNative.toggleGirlfriendAppRule({ id: r.id, enabled: !r.enabled });
                        onStateChange(next);
                      }}
                      className={`px-2 py-1 rounded-lg text-[10px] font-bold ${
                        r.enabled ? 'bg-rose-500 text-white' : 'bg-white/10 text-white/50'
                      }`}
                    >
                      {r.enabled ? 'ON' : 'OFF'}
                    </button>
                    <button
                      type="button"
                      onClick={() => openEditRule(r)}
                      className="p-1.5 rounded-lg bg-white/10 text-white/75"
                    >
                      <Pencil className="w-3.5 h-3.5" />
                    </button>
                    <button
                      type="button"
                      onClick={async () => {
                        const next = await SentinelNative.deleteGirlfriendAppRule({ id: r.id });
                        onStateChange(next);
                      }}
                      className="p-1.5 rounded-lg bg-white/10 text-rose-300"
                    >
                      <Trash2 className="w-3.5 h-3.5" />
                    </button>
                  </div>
                </div>
              </div>
            ))}
          </div>
        )}
      </div>

      {/* Periodic Auto-Diapo */}
      <div className="rounded-2xl bg-white/[0.04] border border-white/10 p-3.5 space-y-2.5">
        <div className="flex items-center justify-between gap-2">
          <div>
            <div className="text-[13px] font-bold text-white flex items-center gap-1.5">
              <Film className="w-4 h-4 text-rose-400" />
              Diapo surprise automatique
            </div>
            <p className="text-[11px] text-white/55">
              Lance un diapo automatiquement toutes les {state.gfAutoDiapoIntervalMin ?? 30} min quand ton écran est allumé.
            </p>
          </div>
          <button
            type="button"
            onClick={async () => {
              const next = await SentinelNative.updateAutoDiapoSettings({
                enabled: !state.gfAutoDiapoEnabled,
              });
              onStateChange(next);
            }}
            className={`px-3 py-1 rounded-xl text-[11px] font-bold shrink-0 ${
              state.gfAutoDiapoEnabled ? 'bg-rose-500 text-white' : 'bg-white/10 text-white/55'
            }`}
          >
            {state.gfAutoDiapoEnabled ? 'OUI' : 'NON'}
          </button>
        </div>

        <div className="grid grid-cols-2 gap-2">
          <select
            value={state.gfAutoDiapoIntervalMin ?? 30}
            onChange={async (e) => {
              const next = await SentinelNative.updateAutoDiapoSettings({
                intervalMin: Number(e.target.value),
              });
              onStateChange(next);
            }}
            className="rounded-xl bg-white/5 border border-white/15 px-2.5 py-1.5 text-[11px] text-white outline-none"
          >
            {[10, 20, 30, 45, 60, 120].map((m) => (
              <option key={m} value={m} className="bg-[#14141d]">
                Toutes les {m} min
              </option>
            ))}
          </select>

          <select
            value={state.gfAutoDiapoSlideshowId || ''}
            onChange={async (e) => {
              const next = await SentinelNative.updateAutoDiapoSettings({
                slideshowId: e.target.value,
              });
              onStateChange(next);
            }}
            className="rounded-xl bg-white/5 border border-white/15 px-2.5 py-1.5 text-[11px] text-white outline-none"
          >
            <option value="" className="bg-[#14141d]">Toute la galerie</option>
            {slideshows.map((s) => (
              <option key={s.id} value={s.id} className="bg-[#14141d]">
                {s.name}
              </option>
            ))}
          </select>
        </div>
      </div>

      {/* Rule Modal Editor */}
      {ruleModalOpen && (
        <div className="fixed inset-0 z-50 bg-black/80 backdrop-blur-sm flex items-end justify-center p-3">
          <div className="w-full max-w-md rounded-3xl bg-[#14141d] border border-white/15 p-4 space-y-3 shadow-2xl max-h-[90vh] overflow-y-auto">
            <div className="flex items-center justify-between">
              <h3 className="text-[14px] font-bold text-white flex items-center gap-1.5">
                <Bell className="w-4 h-4 text-rose-400" />
                {editRuleId ? `Modifier règle (${ruleAppName})` : 'Nouvelle règle d’usage'}
              </h3>
              <button type="button" onClick={() => setRuleModalOpen(false)} className="p-1.5 rounded-full bg-white/10 text-white/75">
                <X className="w-4 h-4" />
              </button>
            </div>

            {/* App Picker */}
            <div className="space-y-1">
              <label className="text-[11px] font-semibold text-white/70">Application ciblée</label>
              <select
                value={rulePkg}
                onChange={(e) => {
                  const val = e.target.value;
                  setRulePkg(val);
                  if (val === '__any_social__') {
                    setRuleAppName('Tous les réseaux');
                  } else {
                    const hit =
                      installedApps.find((a) => a.packageName === val) ||
                      POPULAR_FOCUS_APPS.find((a) => a.pkg === val);
                    setRuleAppName(hit && 'appName' in hit ? hit.appName : hit?.label || val);
                  }
                }}
                className="w-full rounded-xl bg-white/5 border border-white/15 px-3 py-2 text-[12px] text-white outline-none"
              >
                <option value="__any_social__" className="bg-[#14141d]">🌐 Tous les réseaux (TikTok, Insta, YouTube, Snap)</option>
                {POPULAR_FOCUS_APPS.map((a) => (
                  <option key={a.pkg} value={a.pkg} className="bg-[#14141d]">
                    {a.label}
                  </option>
                ))}
                {installedApps
                  .filter((a) => !POPULAR_FOCUS_APPS.some((p) => p.pkg === a.packageName))
                  .map((a) => (
                    <option key={a.packageName} value={a.packageName} className="bg-[#14141d]">
                      {a.appName}
                    </option>
                  ))}
              </select>
            </div>

            {/* Trigger */}
            <div className="grid grid-cols-2 gap-1.5">
              {(Object.keys(TRIGGER_LABELS) as GirlfriendAppRuleItem['triggerKind'][]).map((tk) => (
                <button
                  key={tk}
                  type="button"
                  onClick={() => setRuleTrig(tk)}
                  className={`py-2 px-2 rounded-xl text-[11px] font-semibold border ${
                    ruleTrig === tk ? 'bg-rose-500 text-white border-rose-400' : 'bg-white/5 text-white/70 border-white/10'
                  }`}
                >
                  {TRIGGER_LABELS[tk]}
                </button>
              ))}
            </div>

            {ruleTrig !== 'on_open' && (
              <div className="flex items-center justify-between gap-3 rounded-xl bg-white/5 border border-white/10 px-3 py-2">
                <span className="text-[12px] text-white/80">
                  {ruleTrig === 'scroll_count' ? 'Nombre de scrolls/vidéos :' : 'Seuil en minutes :'}
                </span>
                <input
                  type="number"
                  min={1}
                  max={600}
                  value={ruleThresh}
                  onChange={(e) => setRuleThresh(Math.max(1, Number(e.target.value) || 1))}
                  className="w-20 rounded-lg bg-white/10 border border-white/15 px-2.5 py-1 text-[12px] text-white text-center outline-none"
                />
              </div>
            )}

            {/* Girlfriend Action */}
            <div className="space-y-1">
              <label className="text-[11px] font-semibold text-white/70">Ce que fait {state.coachName}</label>
              <select
                value={ruleAction}
                onChange={(e) => setRuleAction(e.target.value as GirlfriendAppRuleItem['actionKind'])}
                className="w-full rounded-xl bg-white/5 border border-white/15 px-3 py-2 text-[12px] text-white outline-none"
              >
                {(Object.keys(ACTION_LABELS) as GirlfriendAppRuleItem['actionKind'][]).map((ak) => (
                  <option key={ak} value={ak} className="bg-[#14141d]">
                    {ACTION_LABELS[ak]}
                  </option>
                ))}
              </select>
            </div>

            {(ruleAction === 'slideshow' || ruleAction === 'gentle_pause') && slideshows.length > 0 && (
              <select
                value={ruleSlideId}
                onChange={(e) => setRuleSlideId(e.target.value)}
                className="w-full rounded-xl bg-white/5 border border-white/15 px-3 py-2 text-[12px] text-white outline-none"
              >
                <option value="" className="bg-[#14141d]">Diapo par défaut (toute la galerie)</option>
                {slideshows.map((s) => (
                  <option key={s.id} value={s.id} className="bg-[#14141d]">
                    Diapo : {s.name}
                  </option>
                ))}
              </select>
            )}

            {(ruleAction === 'slideshow' || ruleAction === 'overlay_photo' || ruleAction === 'overlay_video' || ruleAction === 'gentle_pause') && (
              <div className="space-y-1">
                <span className="text-[11px] text-white/65 flex items-center gap-1">
                  <Timer className="w-3.5 h-3.5 text-rose-400" /> Durée d’affichage
                </span>
                <div className="grid grid-cols-5 gap-1">
                  {[
                    { l: '♾️', v: 0 },
                    { l: '20s', v: 20 },
                    { l: '45s', v: 45 },
                    { l: '2m', v: 120 },
                    { l: '5m', v: 300 },
                  ].map((d) => (
                    <button
                      key={d.l}
                      type="button"
                      onClick={() => setRuleDurSec(d.v)}
                      className={`py-1.5 rounded-lg text-[11px] font-bold border ${
                        ruleDurSec === d.v ? 'bg-rose-500 text-white border-rose-400' : 'bg-white/5 text-white/65 border-white/10'
                      }`}
                    >
                      {d.l}
                    </button>
                  ))}
                </div>
              </div>
            )}

            <div className="grid grid-cols-2 gap-2">
              <div className="rounded-xl bg-white/5 border border-white/10 px-2.5 py-1.5 flex items-center justify-between text-[11px] text-white/80">
                <span>Pause entre 2 :</span>
                <select
                  value={ruleCooldown}
                  onChange={(e) => setRuleCooldown(Number(e.target.value))}
                  className="bg-transparent text-rose-300 font-bold outline-none"
                >
                  {[2, 5, 10, 15, 30, 60].map((c) => (
                    <option key={c} value={c} className="bg-[#14141d]">
                      {c}m
                    </option>
                  ))}
                </select>
              </div>
              <button
                type="button"
                onClick={() => setRuleNightOnly((v) => !v)}
                className={`rounded-xl border px-2.5 py-1.5 text-[11px] font-semibold ${
                  ruleNightOnly ? 'bg-rose-500/25 border-rose-400 text-white' : 'bg-white/5 border-white/10 text-white/65'
                }`}
              >
                🌙 Nuit seulement (23h–7h)
              </button>
            </div>

            <input
              type="text"
              placeholder={`Phrase perso de ${state.coachName} (optionnel)…`}
              value={ruleMsg}
              onChange={(e) => setRuleMsg(e.target.value)}
              className="w-full rounded-xl bg-white/5 border border-white/15 px-3 py-2 text-[12px] text-white outline-none"
            />

            <button
              type="button"
              disabled={busy}
              onClick={() => void handleSaveRule()}
              className="w-full py-3 rounded-2xl bg-gradient-to-r from-rose-500 to-fuchsia-600 text-white font-bold text-[13px]"
            >
              {busy ? 'Enregistrement…' : 'Enregistrer cette règle ❤️'}
            </button>
          </div>
        </div>
      )}
    </div>
  );
};
