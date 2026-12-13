import React, { useState } from 'react';
import { Camera, Check, FolderOpen, Heart, Layers, ShieldCheck, Sparkles } from 'lucide-react';
import { SentinelNative } from '../../native/sentinelPlugin';
import type { CoachState, GirlfriendPersonality } from '../../types/coach';
import { CoachAvatar, compressAvatarFile } from './CoachAvatar';
import { PhotoBankPickerCard } from './PhotoBankPickerCard';

interface CoachSetupWizardProps {
  existingState?: CoachState | null;
  onCompleted: (state: CoachState) => void;
}

const PERSONALITIES: Array<{
  id: GirlfriendPersonality;
  label: string;
  desc: string;
  emoji: string;
}> = [
  { id: 'caline', label: 'Câline', desc: 'Douce, tendre, attentionnée et proche de toi.', emoji: '🥰' },
  { id: 'taquine', label: 'Taquine', desc: 'Joueuse, piquante et adorablement jalouse.', emoji: '😉' },
  { id: 'romantique', label: 'Romantique', desc: 'Passionnée, complice et pleine de petits mots.', emoji: '❤️' },
  { id: 'complice', label: 'Complice', desc: 'Naturelle, drôle et spontanée au quotidien.', emoji: '✨' },
];

export const CoachSetupWizard: React.FC<CoachSetupWizardProps> = ({ existingState, onCompleted }) => {
  const [step, setStep] = useState<1 | 2>(1);
  const [coachName, setCoachName] = useState(existingState?.coachName || 'Léa');
  const [userName, setUserName] = useState(existingState?.userName || '');
  const [personality, setPersonality] = useState<GirlfriendPersonality>(
    (existingState?.gfPersonality as GirlfriendPersonality) || 'caline'
  );
  const [avatarDataUrl, setAvatarDataUrl] = useState<string | null>(existingState?.avatarDataUrl ?? null);
  const [folderPath, setFolderPath] = useState(existingState?.photoBankFolderPath || '');
  const [saving, setSaving] = useState(false);
  const [err, setErr] = useState<string | null>(null);

  const handleAvatarPick = async (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    if (!file) return;
    try {
      const dataUrl = await compressAvatarFile(file);
      setAvatarDataUrl(dataUrl);
      setErr(null);
    } catch (error: unknown) {
      setErr(error instanceof Error ? error.message : 'Image invalide.');
    }
  };

  const handleFinish = async () => {
    setSaving(true);
    setErr(null);
    try {
      const next = await SentinelNative.setupCoachContract({
        coachName: coachName.trim() || 'Léa',
        userName: userName.trim(),
        gfPersonality: personality,
        avatarDataUrl: avatarDataUrl || '',
        photoBankFolderPath: folderPath.trim(),
      });
      onCompleted(next);
    } catch (error: unknown) {
      setErr(error instanceof Error ? error.message : 'Activation impossible.');
    } finally {
      setSaving(false);
    }
  };

  return (
    <div className="min-h-screen bg-[#09090d] text-white px-4 py-6 flex flex-col justify-between overflow-y-auto">
      <div className="mx-auto w-full max-w-md space-y-5">
        {/* Hero */}
        <div className="text-center space-y-1.5">
          <div className="inline-flex items-center gap-1.5 rounded-full bg-rose-500/15 border border-rose-400/30 px-3 py-1 text-[11px] font-semibold text-rose-200">
            <Sparkles className="w-3.5 h-3.5 text-rose-400" />
            Mimi IA · Étape {step}/2
          </div>
          <h1 className="text-xl font-bold text-white">
            {step === 1 ? 'Crée ta petite copine IA' : 'Sa galerie & permissions'}
          </h1>
          <p className="text-xs text-white/55">
            {step === 1
              ? 'Choisis son visage, son prénom et son tempérament.'
              : 'Sélectionne le dossier de ses photos & vidéos et autorise l’écran imposé.'}
          </p>
        </div>

        {step === 1 ? (
          <div className="space-y-4">
            {/* Avatar Picker */}
            <div className="flex flex-col items-center gap-2.5">
              <CoachAvatar
                name={coachName || 'Léa'}
                avatarDataUrl={avatarDataUrl}
                moodState="SATISFAITE"
                size="xl"
                showRing={false}
              />
              <label className="inline-flex items-center gap-1.5 rounded-xl bg-white/10 border border-white/15 px-3 py-1.5 text-[12px] font-semibold text-white cursor-pointer active:scale-95">
                <Camera className="w-3.5 h-3.5 text-rose-400" />
                <span>Choisir sa photo de profil</span>
                <input type="file" accept="image/*" onChange={handleAvatarPick} className="hidden" />
              </label>
            </div>

            {/* Names */}
            <div className="rounded-2xl bg-white/[0.04] border border-white/10 p-3.5 space-y-3">
              <div>
                <label className="block text-[11px] font-semibold text-white/70 mb-1">Son prénom</label>
                <input
                  type="text"
                  value={coachName}
                  onChange={(e) => setCoachName(e.target.value)}
                  placeholder="Léa"
                  className="w-full rounded-xl bg-white/5 border border-white/15 px-3 py-2 text-[13px] text-white outline-none focus:border-rose-400"
                />
              </div>
              <div>
                <label className="block text-[11px] font-semibold text-white/70 mb-1">Ton prénom ou surnom</label>
                <input
                  type="text"
                  value={userName}
                  onChange={(e) => setUserName(e.target.value)}
                  placeholder="Ex. Alex, mon cœur…"
                  className="w-full rounded-xl bg-white/5 border border-white/15 px-3 py-2 text-[13px] text-white outline-none focus:border-rose-400"
                />
              </div>
            </div>

            {/* Personalities */}
            <div className="space-y-2">
              <label className="block text-[11px] font-semibold text-white/70 flex items-center gap-1.5">
                <Heart className="w-3.5 h-3.5 text-rose-400" />
                Personnalité
              </label>
              <div className="grid grid-cols-2 gap-2">
                {PERSONALITIES.map((p) => {
                  const selected = personality === p.id;
                  return (
                    <button
                      key={p.id}
                      type="button"
                      onClick={() => setPersonality(p.id)}
                      className={`text-left rounded-2xl p-3 border transition ${
                        selected
                          ? 'bg-rose-500/20 border-rose-400 shadow'
                          : 'bg-white/[0.04] border-white/10'
                      }`}
                    >
                      <div className="flex items-center justify-between">
                        <span className="text-[13px] font-bold text-white">
                          {p.emoji} {p.label}
                        </span>
                        {selected && <Check className="w-4 h-4 text-rose-400" />}
                      </div>
                      <p className="text-[10px] text-white/55 mt-1 leading-snug">{p.desc}</p>
                    </button>
                  );
                })}
              </div>
            </div>
          </div>
        ) : (
          <div className="space-y-3.5">
            {/* Folder Picker */}
            <PhotoBankPickerCard
              folderPath={folderPath}
              autoEnabled={true}
              minSec={15}
              maxSec={90}
              photoCount={existingState?.photoBankCount ?? 0}
              videoCount={existingState?.photoBankVideoCount ?? 0}
              hasStorageAccess={true}
              onRequestStorageAccess={() => void SentinelNative.requestStorageManagePermission()}
              folderOnly={true}
              onChange={(cfg) => setFolderPath(cfg.folderPath)}
            />

            {/* Two Permissions */}
            <div className="rounded-2xl bg-white/[0.04] border border-white/10 p-3.5 space-y-2">
              <div className="text-[12px] font-bold text-white flex items-center gap-1.5">
                <ShieldCheck className="w-4 h-4 text-rose-400" />
                Permissions utiles
              </div>
              <div className="grid grid-cols-2 gap-2">
                <button
                  type="button"
                  onClick={() => void SentinelNative.requestOverlayPermission()}
                  className="rounded-xl bg-white/10 px-3 py-2 text-[11px] font-semibold text-white flex items-center justify-center gap-1.5"
                >
                  <Layers className="w-3.5 h-3.5 text-rose-400" />
                  Écran imposé
                </button>
                <button
                  type="button"
                  onClick={() => void SentinelNative.requestStorageManagePermission()}
                  className="rounded-xl bg-white/10 px-3 py-2 text-[11px] font-semibold text-white flex items-center justify-center gap-1.5"
                >
                  <FolderOpen className="w-3.5 h-3.5 text-rose-400" />
                  Accès fichiers
                </button>
              </div>
            </div>
          </div>
        )}

        {err && (
          <div className="rounded-xl bg-rose-500/20 border border-rose-400/40 px-3 py-2 text-[12px] text-rose-200">
            {err}
          </div>
        )}
      </div>

      {/* Bottom CTA */}
      <div className="mx-auto w-full max-w-md pt-4 flex items-center gap-2">
        {step === 2 && (
          <button
            type="button"
            onClick={() => setStep(1)}
            className="px-4 py-3 rounded-2xl bg-white/10 text-white text-[13px] font-semibold"
          >
            Retour
          </button>
        )}
        {step === 1 ? (
          <button
            type="button"
            onClick={() => setStep(2)}
            className="flex-1 py-3.5 rounded-2xl bg-gradient-to-r from-rose-500 to-fuchsia-600 text-white text-[14px] font-bold shadow-lg"
          >
            Suivant →
          </button>
        ) : (
          <button
            type="button"
            disabled={saving}
            onClick={() => void handleFinish()}
            className="flex-1 py-3.5 rounded-2xl bg-gradient-to-r from-rose-500 to-fuchsia-600 text-white text-[14px] font-bold shadow-lg"
          >
            {saving ? 'Démarrage…' : `Commencer avec ${coachName.trim() || 'Léa'} ❤️`}
          </button>
        )}
      </div>
    </div>
  );
};
