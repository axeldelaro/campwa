import React, { useState } from 'react';
import { Bell, Camera, CheckCircle2, Cpu, FolderOpen, Heart, Layers, Palette, RefreshCw, Sparkles, Trash2 } from 'lucide-react';
import { SentinelNative } from '../../native/sentinelPlugin';
import type { CoachState, GirlfriendPersonality } from '../../types/coach';
import type { NativePortalState } from '../../types/sentinel';
import { CoachAvatar, compressAvatarFile } from './CoachAvatar';
import { PhotoBankPickerCard } from './PhotoBankPickerCard';

interface CoachSettingsTabProps {
  state: CoachState;
  portal: NativePortalState | null;
  onStateChange: (next: CoachState) => void;
  onRefreshAll: () => Promise<void>;
  onRestartWizard: () => void;
}

const PERSONALITIES: Array<{ id: GirlfriendPersonality; label: string; emoji: string }> = [
  { id: 'caline', label: 'Câline', emoji: '🥰' },
  { id: 'taquine', label: 'Taquine', emoji: '😉' },
  { id: 'romantique', label: 'Romantique', emoji: '❤️' },
  { id: 'complice', label: 'Complice', emoji: '✨' },
];

const THEMES = [
  { id: 'velvet', label: 'Velours' },
  { id: 'obsidian', label: 'Obsidienne' },
  { id: 'portrait_blur', label: 'Portrait flouté' },
  { id: 'clean', label: 'Clair' },
];

export const CoachSettingsTab: React.FC<CoachSettingsTabProps> = ({
  state,
  portal,
  onStateChange,
  onRefreshAll,
  onRestartWizard,
}) => {
  const [coachName, setCoachName] = useState(state.coachName || 'Léa');
  const [userName, setUserName] = useState(state.userName || '');
  const [personality, setPersonality] = useState<string>(state.gfPersonality || 'caline');
  const [chatTheme, setChatTheme] = useState<string>(state.chatTheme || 'velvet');
  const [proMsgs, setProMsgs] = useState(state.gfProactiveMessagesEnabled !== false);
  const [proMedia, setProMedia] = useState(state.gfProactiveMediaEnabled !== false);
  const [proOverlay, setProOverlay] = useState(state.gfSpontaneousOverlayEnabled === true);
  const [provider, setProvider] = useState<'auto' | 'gemini' | 'groq' | 'offline'>(state.preferredProvider || 'gemini');
  const [customGemini, setCustomGemini] = useState('');
  const [customGroq, setCustomGroq] = useState('');
  const [status, setStatus] = useState<string | null>(null);
  const [testingAi, setTestingAi] = useState(false);
  const [saving, setSaving] = useState(false);

  const handleSaveProfile = async (override?: Partial<{
    coachName: string;
    userName: string;
    gfPersonality: string;
    chatTheme: string;
    gfProactiveMessagesEnabled: boolean;
    gfProactiveMediaEnabled: boolean;
    gfSpontaneousOverlayEnabled: boolean;
  }>) => {
    setSaving(true);
    try {
      const next = await SentinelNative.updateGirlfriendProfile({
        coachName: override?.coachName ?? (coachName.trim() || 'Léa'),
        userName: override?.userName ?? userName.trim(),
        gfPersonality: override?.gfPersonality ?? personality,
        chatTheme: override?.chatTheme ?? chatTheme,
        gfProactiveMessagesEnabled: override?.gfProactiveMessagesEnabled ?? proMsgs,
        gfProactiveMediaEnabled: override?.gfProactiveMediaEnabled ?? proMedia,
        gfSpontaneousOverlayEnabled: override?.gfSpontaneousOverlayEnabled ?? proOverlay,
      });
      onStateChange(next);
      setStatus('Profil enregistré ❤️');
    } catch (e: unknown) {
      setStatus(e instanceof Error ? e.message : 'Erreur sauvegarde.');
    } finally {
      setSaving(false);
    }
  };

  const handleAvatarUpload = async (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    if (!file) return;
    try {
      const dataUrl = await compressAvatarFile(file);
      const next = await SentinelNative.updateCoachAvatar({ dataUrl });
      onStateChange(next);
      setStatus('Photo de profil mise à jour !');
    } catch (err: unknown) {
      setStatus(err instanceof Error ? err.message : 'Image invalide.');
    }
  };

  const handleTestAi = async () => {
    setTestingAi(true);
    try {
      const res = await SentinelNative.testCoachApiKey({
        provider: provider === 'groq' ? 'groq' : 'gemini',
        apiKey: (provider === 'groq' ? customGroq.trim() : customGemini.trim()) || '__KEEP__',
      });
      setStatus(res.ok ? `✓ ${res.message}` : `⚠️ ${res.message}`);
    } catch (err: unknown) {
      setStatus(err instanceof Error ? err.message : 'Test impossible.');
    } finally {
      setTestingAi(false);
    }
  };

  const handleSaveKeys = async () => {
    setSaving(true);
    try {
      const next = await SentinelNative.updateCoachApiKeys({
        geminiApiKey: customGemini.trim() || '__KEEP__',
        groqApiKey: customGroq.trim() || '__KEEP__',
        preferredProvider: provider,
      });
      onStateChange(next);
      setCustomGemini('');
      setCustomGroq('');
      setStatus('Moteur IA mis à jour ✓');
    } catch (err: unknown) {
      setStatus(err instanceof Error ? err.message : 'Erreur clés IA.');
    } finally {
      setSaving(false);
    }
  };

  const handleClearChat = async () => {
    try {
      const next = await SentinelNative.clearCoachConversation();
      onStateChange(next);
      setStatus('Historique effacé ✨');
    } catch {
      // ignore
    }
  };

  const overlayOk = portal?.permissions?.overlay ?? false;
  const storageOk = (portal?.permissions?.storageManage ?? false) || (portal?.permissions?.gallery ?? false);

  return (
    <div className="h-full overflow-y-auto px-3 pt-3 pb-24 space-y-3 bg-[#09090d]">
      {status && (
        <div className="rounded-xl bg-rose-500/15 border border-rose-400/30 px-3 py-2 text-[12px] text-rose-200 flex items-center justify-between">
          <span>{status}</span>
          <button type="button" onClick={() => setStatus(null)} className="px-1 text-white/60">
            ✕
          </button>
        </div>
      )}

      {/* Identity & Avatar */}
      <div className="rounded-2xl bg-white/[0.04] border border-white/10 p-3.5 space-y-3">
        <div className="flex items-center gap-3">
          <CoachAvatar name={state.coachName} avatarDataUrl={state.avatarDataUrl} moodState="SATISFAITE" size="lg" showRing={false} />
          <div className="flex-1 min-w-0 space-y-1">
            <h2 className="text-[14px] font-bold text-white flex items-center gap-1.5">
              <Heart className="w-4 h-4 text-rose-400" />
              Identité de {state.coachName}
            </h2>
            <label className="inline-flex items-center gap-1.5 rounded-xl bg-white/10 px-2.5 py-1.5 text-[11px] font-semibold text-white cursor-pointer">
              <Camera className="w-3.5 h-3.5 text-rose-400" />
              <span>Changer sa photo</span>
              <input type="file" accept="image/*" onChange={handleAvatarUpload} className="hidden" />
            </label>
          </div>
        </div>

        <div className="grid grid-cols-2 gap-2">
          <div>
            <label className="block text-[10px] text-white/60 mb-1">Son prénom</label>
            <input
              type="text"
              value={coachName}
              onChange={(e) => setCoachName(e.target.value)}
              className="w-full rounded-xl bg-white/5 border border-white/15 px-3 py-2 text-[12px] text-white outline-none"
            />
          </div>
          <div>
            <label className="block text-[10px] text-white/60 mb-1">Ton surnom</label>
            <input
              type="text"
              value={userName}
              onChange={(e) => setUserName(e.target.value)}
              placeholder="mon cœur…"
              className="w-full rounded-xl bg-white/5 border border-white/15 px-3 py-2 text-[12px] text-white outline-none"
            />
          </div>
        </div>

        {/* Personality */}
        <div className="grid grid-cols-2 gap-1.5">
          {PERSONALITIES.map((p) => (
            <button
              key={p.id}
              type="button"
              onClick={() => {
                setPersonality(p.id);
                void handleSaveProfile({ gfPersonality: p.id });
              }}
              className={`py-2 px-2.5 rounded-xl text-[12px] font-semibold border transition ${
                personality === p.id
                  ? 'bg-rose-500/25 border-rose-400 text-white'
                  : 'bg-white/5 border-white/10 text-white/65'
              }`}
            >
              {p.emoji} {p.label}
            </button>
          ))}
        </div>

        {/* Theme */}
        <div className="space-y-1">
          <span className="text-[11px] text-white/65 flex items-center gap-1.5">
            <Palette className="w-3.5 h-3.5 text-rose-400" /> Thème du chat
          </span>
          <div className="grid grid-cols-4 gap-1.5">
            {THEMES.map((t) => (
              <button
                key={t.id}
                type="button"
                onClick={() => {
                  setChatTheme(t.id);
                  void handleSaveProfile({ chatTheme: t.id });
                }}
                className={`py-1.5 px-1 rounded-xl text-[11px] font-semibold border ${
                  chatTheme === t.id ? 'bg-rose-500 text-white border-rose-400' : 'bg-white/5 text-white/65 border-white/10'
                }`}
              >
                {t.label}
              </button>
            ))}
          </div>
        </div>

        <button
          type="button"
          disabled={saving}
          onClick={() => void handleSaveProfile()}
          className="w-full py-2.5 rounded-xl bg-rose-500 text-white text-[12px] font-bold"
        >
          {saving ? 'Enregistrement…' : 'Enregistrer les infos'}
        </button>
      </div>

      {/* Proactivity */}
      <div className="rounded-2xl bg-white/[0.04] border border-white/10 p-3.5 space-y-2">
        <div className="text-[13px] font-bold text-white flex items-center gap-1.5">
          <Bell className="w-4 h-4 text-rose-400" />
          Spontanéité
        </div>
        {[
          {
            label: 'Petits messages matin & soir',
            val: proMsgs,
            toggle: () => {
              const next = !proMsgs;
              setProMsgs(next);
              void handleSaveProfile({ gfProactiveMessagesEnabled: next });
            },
          },
          {
            label: 'Envoi spontané de photos dans le chat',
            val: proMedia,
            toggle: () => {
              const next = !proMedia;
              setProMedia(next);
              void handleSaveProfile({ gfProactiveMediaEnabled: next });
            },
          },
          {
            label: 'Surprises en écran imposé (sur demande surtout)',
            val: proOverlay,
            toggle: () => {
              const next = !proOverlay;
              setProOverlay(next);
              void handleSaveProfile({ gfSpontaneousOverlayEnabled: next });
            },
          },
        ].map((row) => (
          <button
            key={row.label}
            type="button"
            onClick={row.toggle}
            className="w-full rounded-xl bg-white/5 border border-white/10 px-3 py-2 flex items-center justify-between text-[12px] text-white/85"
          >
            <span className="text-left pr-2">{row.label}</span>
            <span className={`text-[11px] font-bold px-2 py-0.5 rounded-lg ${row.val ? 'bg-rose-500 text-white' : 'bg-white/10 text-white/50'}`}>
              {row.val ? 'OUI' : 'NON'}
            </span>
          </button>
        ))}
      </div>

      {/* Media Folder */}
      <PhotoBankPickerCard
        folderPath={state.photoBankFolderPath || ''}
        autoEnabled={state.photoBankAutoEnabled ?? true}
        minSec={state.photoBankMinSec ?? 15}
        maxSec={state.photoBankMaxSec ?? 90}
        photoCount={state.photoBankCount ?? 0}
        videoCount={state.photoBankVideoCount ?? 0}
        hasStorageAccess={storageOk}
        onRequestStorageAccess={() => void SentinelNative.requestStorageManagePermission().then(() => onRefreshAll())}
        folderOnly={true}
        onChange={async (cfg) => {
          const next = await SentinelNative.updateCoachPhotoBank({ folderPath: cfg.folderPath });
          onStateChange(next);
          setStatus('Dossier galerie mis à jour ✓');
        }}
      />

      {/* Android Permissions */}
      <div className="rounded-2xl bg-white/[0.04] border border-white/10 p-3.5 space-y-2">
        <div className="text-[13px] font-bold text-white">Autorisations Android</div>
        <div className="grid grid-cols-2 gap-2">
          <button
            type="button"
            onClick={async () => {
              await SentinelNative.requestOverlayPermission();
              await onRefreshAll();
            }}
            className={`rounded-xl px-3 py-2 text-[11px] font-semibold flex items-center justify-center gap-1.5 border ${
              overlayOk ? 'bg-emerald-500/15 border-emerald-400/30 text-emerald-200' : 'bg-white/10 border-white/10 text-white'
            }`}
          >
            <Layers className="w-3.5 h-3.5" />
            {overlayOk ? 'Overlay ✓' : 'Activer Overlay'}
          </button>
          <button
            type="button"
            onClick={async () => {
              await SentinelNative.requestStorageManagePermission();
              await onRefreshAll();
            }}
            className={`rounded-xl px-3 py-2 text-[11px] font-semibold flex items-center justify-center gap-1.5 border ${
              storageOk ? 'bg-emerald-500/15 border-emerald-400/30 text-emerald-200' : 'bg-white/10 border-white/10 text-white'
            }`}
          >
            <FolderOpen className="w-3.5 h-3.5" />
            {storageOk ? 'Fichiers ✓' : 'Accès Fichiers'}
          </button>
        </div>
      </div>

      {/* AI Engine */}
      <div className="rounded-2xl bg-white/[0.04] border border-white/10 p-3.5 space-y-2.5">
        <div className="flex items-center justify-between gap-2">
          <div className="text-[13px] font-bold text-white flex items-center gap-1.5">
            <Cpu className="w-4 h-4 text-rose-400" />
            Moteur IA
          </div>
          <span className="text-[10px] text-white/60">{state.lastEngineUsed || 'gemini-2.5-flash'}</span>
        </div>

        <div className="rounded-xl bg-emerald-500/15 border border-emerald-400/30 px-3 py-2 text-[11px] text-emerald-200 flex items-center gap-2">
          <CheckCircle2 className="w-4 h-4 shrink-0" />
          <span>
            {state.hasFixedDefaultGeminiKey
              ? 'Clé Gemini fixe intégrée active · Gemini 2.5 Flash rapide'
              : state.hasGeminiKey
                ? 'Clé Gemini personnelle active'
                : 'Mode local actif (ou ajoute une clé Gemini ci-dessous)'}
          </span>
        </div>

        <div className="grid grid-cols-4 gap-1">
          {(['gemini', 'auto', 'groq', 'offline'] as const).map((m) => (
            <button
              key={m}
              type="button"
              onClick={() => setProvider(m)}
              className={`py-1.5 rounded-lg text-[10px] font-bold border uppercase ${
                provider === m ? 'bg-rose-500 text-white border-rose-400' : 'bg-white/5 text-white/60 border-white/10'
              }`}
            >
              {m}
            </button>
          ))}
        </div>

        <div className="grid grid-cols-1 gap-2">
          <input
            type="password"
            placeholder="Clé Gemini perso (optionnel)"
            value={customGemini}
            onChange={(e) => setCustomGemini(e.target.value)}
            className="w-full rounded-xl bg-white/5 border border-white/15 px-3 py-1.5 text-[11px] text-white outline-none"
          />
          <input
            type="password"
            placeholder="Clé Groq secours (optionnel)"
            value={customGroq}
            onChange={(e) => setCustomGroq(e.target.value)}
            className="w-full rounded-xl bg-white/5 border border-white/15 px-3 py-1.5 text-[11px] text-white outline-none"
          />
        </div>

        <div className="flex items-center gap-2">
          <button
            type="button"
            disabled={testingAi}
            onClick={() => void handleTestAi()}
            className="flex-1 py-2 rounded-xl bg-white/10 text-white text-[11px] font-semibold flex items-center justify-center gap-1"
          >
            <Sparkles className="w-3.5 h-3.5 text-rose-400" />
            {testingAi ? 'Test…' : 'Tester l’IA'}
          </button>
          <button
            type="button"
            disabled={saving}
            onClick={() => void handleSaveKeys()}
            className="flex-1 py-2 rounded-xl bg-rose-500 text-white text-[11px] font-bold"
          >
            Appliquer IA
          </button>
        </div>
      </div>

      {/* Maintenance */}
      <div className="grid grid-cols-2 gap-2">
        <button
          type="button"
          onClick={() => void handleClearChat()}
          className="py-2.5 rounded-xl bg-white/5 border border-white/10 text-white/75 text-[11px] font-semibold flex items-center justify-center gap-1.5"
        >
          <Trash2 className="w-3.5 h-3.5 text-rose-400" />
          Effacer le chat
        </button>
        <button
          type="button"
          onClick={onRestartWizard}
          className="py-2.5 rounded-xl bg-white/5 border border-white/10 text-white/75 text-[11px] font-semibold flex items-center justify-center gap-1.5"
        >
          <RefreshCw className="w-3.5 h-3.5" />
          Refaire l’intro
        </button>
      </div>
    </div>
  );
};
