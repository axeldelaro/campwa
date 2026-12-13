import React, { useEffect, useRef, useState } from 'react';
import {
  Camera,
  Check,
  CheckCheck,
  Film,
  Image as ImageIcon,
  Images,
  Play,
  Send,
  Square,
  Timer,
  Tv,
  Volume2,
  VolumeX,
  X,
} from 'lucide-react';
import { SentinelNative } from '../../native/sentinelPlugin';
import type { CoachMessageItem, CoachState } from '../../types/coach';
import { CoachAvatar, compressWallpaperFile } from './CoachAvatar';

interface CoachChatTabProps {
  state: CoachState;
  onStateChange: (next: CoachState) => void;
  prefillPrompt?: string | null;
  onConsumedPrefill?: () => void;
  onOpenGalleryTab?: () => void;
}

const DURATION_PRESETS: Array<{ label: string; sec: number; highlight?: boolean }> = [
  { label: '♾️ Sans limite', sec: 0, highlight: true },
  { label: '30s', sec: 30 },
  { label: '2 min', sec: 120 },
  { label: '5 min', sec: 300 },
  { label: '15 min', sec: 900 },
  { label: '30 min', sec: 1800 },
  { label: '1h', sec: 3600 },
  { label: '3h', sec: 10800 },
];

const QUICK_CHIPS = [
  { label: '📸 Photo de toi', prompt: 'Envoie-moi une photo de toi ❤️' },
  { label: '🎬 Vidéo', prompt: 'Envoie-moi une petite vidéo de toi 😉' },
  { label: '♾️ Écran imposé', prompt: 'Affiche une photo de toi en écran imposé sans limite ❤️' },
  { label: '🎞 Diaporama', prompt: 'Lance un diaporama de tes photos en écran imposé sans limite ✨' },
  { label: '🎯 Focus 25m', prompt: 'Lance une session Focus de 25 min avec moi sur les réseaux ❤️' },
  { label: '📱 Règle TikTok', prompt: 'Après 10 min sur TikTok, lance un diaporama pendant 45s ❤️' },
  { label: '📞 Appelle-moi', prompt: 'Appelle-moi ❤️' },
];

export const CoachChatTab: React.FC<CoachChatTabProps> = ({
  state,
  onStateChange,
  prefillPrompt,
  onConsumedPrefill,
  onOpenGalleryTab,
}) => {
  const [input, setInput] = useState('');
  const [sending, setSending] = useState(false);
  const [capturingPhoto, setCapturingPhoto] = useState(false);
  const [errMsg, setErrMsg] = useState<string | null>(null);
  const [playingVoiceId, setPlayingVoiceId] = useState<string | null>(null);
  const [lightboxMsg, setLightboxMsg] = useState<CoachMessageItem | null>(null);
  const [overlaySheetMsg, setOverlaySheetMsg] = useState<CoachMessageItem | null>(null);
  const [selectedPresetSec, setSelectedPresetSec] = useState(0);
  const [customVal, setCustomVal] = useState('');
  const [customUnit, setCustomUnit] = useState<'sec' | 'min' | 'hour'>('min');
  const [withAudio, setWithAudio] = useState(true);
  const [launchingOverlay, setLaunchingOverlay] = useState(false);

  const listEndRef = useRef<HTMLDivElement | null>(null);

  useEffect(() => {
    if (prefillPrompt) {
      setInput(prefillPrompt);
      onConsumedPrefill?.();
    }
  }, [prefillPrompt, onConsumedPrefill]);

  useEffect(() => {
    listEndRef.current?.scrollIntoView({ behavior: 'smooth' });
  }, [state.messages.length, state.isCoachTyping]);

  const sendText = async (overrideText?: string) => {
    const clean = (overrideText ?? input).trim();
    if (!clean || sending) return;
    if (!overrideText) setInput('');
    setSending(true);
    setErrMsg(null);
    try {
      const next = await SentinelNative.sendCoachMessage({ text: clean });
      onStateChange(next);
    } catch (err: unknown) {
      if (!overrideText) setInput(clean);
      setErrMsg(err instanceof Error ? err.message : 'Envoi impossible.');
    } finally {
      setSending(false);
    }
  };

  const handleGalleryUpload = async (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    e.target.value = '';
    if (!file || capturingPhoto) return;
    setCapturingPhoto(true);
    setErrMsg(null);
    try {
      const dataUrl = await compressWallpaperFile(file, 1080);
      const next = await SentinelNative.sendUserGalleryPhoto({ dataUrl, caption: '' });
      onStateChange(next);
    } catch (err: unknown) {
      setErrMsg(err instanceof Error ? err.message : 'Photo illisible.');
    } finally {
      setCapturingPhoto(false);
    }
  };

  const handleCameraShot = async () => {
    if (capturingPhoto) return;
    setCapturingPhoto(true);
    setErrMsg(null);
    try {
      const next = await SentinelNative.captureCoachPhotoProof({ caption: '' });
      onStateChange(next);
    } catch (err: unknown) {
      setErrMsg(err instanceof Error ? err.message : 'Caméra indisponible.');
    } finally {
      setCapturingPhoto(false);
    }
  };

  const toggleVoiceNote = async (m: CoachMessageItem) => {
    if (!m.voiceNoteText) return;
    if (playingVoiceId === m.id) {
      setPlayingVoiceId(null);
      await SentinelNative.stopCoachVoiceNote().catch(() => {});
      return;
    }
    setPlayingVoiceId(m.id);
    await SentinelNative.playCoachVoiceNote({
      text: m.voiceNoteText,
      speakerId: m.speakerId || 'lead',
      speakerName: m.speakerName || state.coachName,
    }).catch(() => {});
    window.setTimeout(() => {
      setPlayingVoiceId((cur) => (cur === m.id ? null : cur));
    }, 6500);
  };

  const effectiveDurationSec = () => {
    const parsed = parseInt(customVal.trim(), 10);
    if (!Number.isNaN(parsed) && parsed > 0) {
      if (customUnit === 'hour') return Math.min(604800, parsed * 3600);
      if (customUnit === 'min') return Math.min(604800, parsed * 60);
      return Math.min(604800, parsed);
    }
    return selectedPresetSec;
  };

  const handleLaunchFromMedia = async () => {
    if (!overlaySheetMsg) return;
    setLaunchingOverlay(true);
    try {
      const dur = effectiveDurationSec();
      const res = await SentinelNative.launchMediaOverlay({
        filePath: overlaySheetMsg.mediaPath || undefined,
        mediaType: overlaySheetMsg.mediaType === 'video' ? 'video' : 'photo',
        durationSec: dur,
        withAudio,
        caption: overlaySheetMsg.body || '',
      });
      if (!res.ok) {
        setErrMsg(res.detail || 'Autorise la superposition par-dessus les applis.');
      } else {
        setOverlaySheetMsg(null);
        setLightboxMsg(null);
        const fresh = await SentinelNative.getCoachState();
        onStateChange(fresh);
      }
    } catch (err: unknown) {
      setErrMsg(err instanceof Error ? err.message : 'Erreur lancement overlay.');
    } finally {
      setLaunchingOverlay(false);
    }
  };

  const isLight = state.chatTheme === 'clean';
  const bgStyle =
    state.chatTheme === 'obsidian'
      ? 'bg-[#070709]'
      : isLight
        ? 'bg-[#f4f2f7] text-slate-900'
        : 'bg-gradient-to-b from-[#130d18] via-[#0b0a12] to-[#09090d]';

  const formatTime = (ts: number) =>
    new Date(ts).toLocaleTimeString('fr-FR', { hour: '2-digit', minute: '2-digit' });

  return (
    <div className={`relative flex flex-col h-full overflow-hidden ${bgStyle}`}>
      {state.chatTheme === 'portrait_blur' && state.avatarDataUrl && (
        <div
          className="pointer-events-none absolute inset-0 opacity-20 blur-2xl scale-110 bg-cover bg-center"
          style={{ backgroundImage: `url(${state.avatarDataUrl})` }}
        />
      )}

      {/* Messages */}
      <div className="relative z-10 flex-1 overflow-y-auto px-3 pt-3 pb-2 space-y-2.5">
        {state.messages.length === 0 && (
          <div className="mt-10 mx-auto max-w-xs text-center space-y-2 rounded-3xl bg-white/[0.04] border border-white/10 p-5">
            <CoachAvatar
              name={state.coachName}
              avatarDataUrl={state.avatarDataUrl}
              moodState="SATISFAITE"
              size="lg"
              showRing={false}
            />
            <p className={`text-[13px] font-bold ${isLight ? 'text-slate-900' : 'text-white'}`}>
              Dis bonjour à {state.coachName} ❤️
            </p>
            <p className={`text-[11px] ${isLight ? 'text-slate-500' : 'text-white/55'}`}>
              Demande-lui une photo, une vidéo, ou de s’afficher en écran imposé sans limite !
            </p>
          </div>
        )}

        {state.messages.map((m) => {
          const isUser = m.sender === 'user';
          const isVideo = m.mediaType === 'video';
          return (
            <div key={m.id} className={`flex ${isUser ? 'justify-end' : 'justify-start items-end gap-2'}`}>
              {!isUser && (
                <CoachAvatar
                  name={m.speakerName || state.coachName}
                  avatarDataUrl={state.avatarDataUrl}
                  moodState="SATISFAITE"
                  size="sm"
                  showRing={false}
                />
              )}

              <div className={`max-w-[78%] space-y-1 ${isUser ? 'items-end' : 'items-start'} flex flex-col`}>
                <div
                  className={`relative rounded-2xl px-3.5 py-2 shadow-sm ${
                    isUser
                      ? 'bg-gradient-to-br from-rose-500 to-fuchsia-600 text-white rounded-br-sm'
                      : isLight
                        ? 'bg-white text-slate-900 border border-slate-200 rounded-bl-sm'
                        : 'bg-white/[0.09] text-white border border-white/10 rounded-bl-sm'
                  }`}
                >
                  {/* Shared Photo / Video Thumbnail (Mimico Style) */}
                  {m.imageThumb && (
                    <button
                      type="button"
                      onClick={() => setLightboxMsg(m)}
                      className="relative block w-52 max-w-full rounded-xl overflow-hidden mb-1.5 border border-black/15 active:scale-[0.98] transition"
                    >
                      <img src={m.imageThumb} alt="Média" className="w-full max-h-64 object-cover" />
                      {isVideo && (
                        <div className="absolute inset-0 bg-black/25 flex items-center justify-center">
                          <span className="h-10 w-10 rounded-full bg-black/70 text-white flex items-center justify-center backdrop-blur-sm">
                            <Play className="w-5 h-5 fill-white ml-0.5" />
                          </span>
                        </div>
                      )}
                      {!isUser && (
                        <span className="absolute bottom-1.5 right-1.5 rounded-lg bg-black/70 px-2 py-0.5 text-[10px] font-bold text-white flex items-center gap-1">
                          <Tv className="w-3 h-3 text-rose-400" />
                          Overlay
                        </span>
                      )}
                    </button>
                  )}

                  {/* Voice Note */}
                  {m.voiceNoteText && (
                    <button
                      type="button"
                      onClick={() => void toggleVoiceNote(m)}
                      className="mb-1.5 w-full rounded-xl bg-black/20 px-2.5 py-1.5 flex items-center gap-2 text-[11px] font-semibold text-white"
                    >
                      {playingVoiceId === m.id ? (
                        <Square className="w-3.5 h-3.5 fill-rose-400 text-rose-400 shrink-0" />
                      ) : (
                        <Play className="w-3.5 h-3.5 fill-white shrink-0" />
                      )}
                      <span>{playingVoiceId === m.id ? 'Lecture vocale…' : 'Écouter le vocal'}</span>
                    </button>
                  )}

                  {m.body && <p className="text-[13px] leading-snug whitespace-pre-wrap">{m.body}</p>}

                  {/* Subtle Badges */}
                  {m.actions && m.actions.length > 0 && (
                    <div className="mt-1.5 flex flex-wrap gap-1">
                      {m.actions.map((b, idx) => (
                        <span
                          key={idx}
                          className={`rounded-full px-2 py-0.5 text-[10px] font-semibold ${
                            isLight ? 'bg-rose-50 text-rose-700' : 'bg-rose-500/20 text-rose-200'
                          }`}
                        >
                          {b}
                        </span>
                      ))}
                    </div>
                  )}

                  {m.reaction && (
                    <span className="absolute -bottom-2 right-2 rounded-full bg-[#1a1a24] border border-white/15 px-1.5 py-0.5 text-[11px] shadow">
                      {m.reaction}
                    </span>
                  )}
                </div>

                {/* Timestamp & read status */}
                <div className={`px-1 flex items-center gap-1 text-[10px] ${isLight ? 'text-slate-400' : 'text-white/40'}`}>
                  <span>{formatTime(m.timestamp)}</span>
                  {isUser &&
                    (m.readAt && m.readAt > 0 ? (
                      <CheckCheck className="w-3 h-3 text-rose-400" />
                    ) : (
                      <Check className="w-3 h-3" />
                    ))}
                </div>
              </div>
            </div>
          );
        })}

        {state.isCoachTyping && (
          <div className="flex items-end gap-2">
            <CoachAvatar name={state.coachName} avatarDataUrl={state.avatarDataUrl} moodState="SATISFAITE" size="sm" showRing={false} />
            <div className="rounded-2xl rounded-bl-sm bg-white/[0.09] border border-white/10 px-3.5 py-2 text-xs text-white/70">
              <span className="inline-flex gap-1 items-center">
                <span className="h-1.5 w-1.5 rounded-full bg-rose-400 animate-bounce" />
                <span className="h-1.5 w-1.5 rounded-full bg-rose-400 animate-bounce [animation-delay:120ms]" />
                <span className="h-1.5 w-1.5 rounded-full bg-rose-400 animate-bounce [animation-delay:240ms]" />
              </span>
            </div>
          </div>
        )}
        <div ref={listEndRef} />
      </div>

      {/* Error Bar */}
      {errMsg && (
        <div className="relative z-10 mx-3 mb-1 rounded-xl bg-rose-500/20 border border-rose-400/35 px-3 py-1.5 text-[11px] text-rose-200 flex items-center justify-between">
          <span>{errMsg}</span>
          <button type="button" onClick={() => setErrMsg(null)} className="px-1">
            ✕
          </button>
        </div>
      )}

      {/* Quick Mimico Action Chips */}
      <div className="relative z-10 px-3 py-1.5 flex items-center gap-1.5 overflow-x-auto no-scrollbar">
        {QUICK_CHIPS.map((c) => (
          <button
            key={c.label}
            type="button"
            disabled={sending}
            onClick={() => void sendText(c.prompt)}
            className={`shrink-0 rounded-full px-3 py-1 text-[11px] font-semibold border transition active:scale-95 ${
              isLight
                ? 'bg-white text-slate-700 border-slate-200'
                : 'bg-white/[0.06] text-white/85 border-white/10 hover:bg-rose-500/20'
            }`}
          >
            {c.label}
          </button>
        ))}
        {onOpenGalleryTab && (
          <button
            type="button"
            onClick={onOpenGalleryTab}
            className="shrink-0 rounded-full px-3 py-1 text-[11px] font-semibold bg-rose-500/20 text-rose-200 border border-rose-400/30 flex items-center gap-1"
          >
            <Images className="w-3 h-3" />
            Galerie
          </button>
        )}
      </div>

      {/* Bottom Input */}
      <div
        className={`relative z-10 px-3 pb-2.5 pt-1.5 border-t flex items-end gap-1.5 ${
          isLight ? 'bg-white border-slate-200' : 'bg-[#111119]/95 border-white/10'
        }`}
      >
        <label
          title="Envoyer une photo"
          className={`p-2.5 rounded-full cursor-pointer shrink-0 ${
            isLight ? 'bg-slate-100 text-slate-700' : 'bg-white/10 text-white/80'
          }`}
        >
          <ImageIcon className="w-4 h-4" />
          <input type="file" accept="image/*" onChange={handleGalleryUpload} className="hidden" />
        </label>

        <button
          type="button"
          disabled={capturingPhoto}
          onClick={() => void handleCameraShot()}
          title="Prendre une photo en direct"
          className={`p-2.5 rounded-full shrink-0 ${
            isLight ? 'bg-slate-100 text-slate-700' : 'bg-white/10 text-white/80'
          }`}
        >
          <Camera className="w-4 h-4" />
        </button>

        <input
          type="text"
          value={input}
          onChange={(e) => setInput(e.target.value)}
          onKeyDown={(e) => {
            if (e.key === 'Enter' && !e.shiftKey) {
              e.preventDefault();
              void sendText();
            }
          }}
          placeholder={`Écris à ${state.coachName}…`}
          className={`flex-1 min-w-0 rounded-2xl px-3.5 py-2 text-[13px] outline-none ${
            isLight
              ? 'bg-slate-100 text-slate-900 placeholder:text-slate-400'
              : 'bg-white/[0.08] text-white placeholder:text-white/40 border border-white/10'
          }`}
        />

        <button
          type="button"
          disabled={sending || !input.trim()}
          onClick={() => void sendText()}
          className="p-2.5 rounded-full bg-gradient-to-br from-rose-500 to-fuchsia-600 text-white shrink-0 disabled:opacity-40 active:scale-95"
        >
          <Send className="w-4 h-4" />
        </button>
      </div>

      {/* Lightbox for In-Chat Media */}
      {lightboxMsg && lightboxMsg.imageThumb && (
        <div className="fixed inset-0 z-50 bg-black/90 backdrop-blur-md flex flex-col justify-between p-4">
          <div className="flex items-center justify-between text-white">
            <div className="flex items-center gap-2 text-xs text-white/75">
              {lightboxMsg.mediaType === 'video' ? <Film className="w-4 h-4 text-rose-400" /> : <ImageIcon className="w-4 h-4 text-rose-400" />}
              <span>{lightboxMsg.mediaType === 'video' ? 'Vidéo de ' : 'Photo de '}{lightboxMsg.speakerName || state.coachName}</span>
            </div>
            <button type="button" onClick={() => setLightboxMsg(null)} className="p-2 rounded-full bg-white/10 text-white">
              <X className="w-5 h-5" />
            </button>
          </div>

          <div className="flex-1 flex items-center justify-center overflow-hidden my-3">
            <img src={lightboxMsg.imageThumb} alt="" className="max-h-full max-w-full rounded-2xl object-contain" />
          </div>

          <div className="flex items-center gap-2">
            {lightboxMsg.mediaPath && (
              <button
                type="button"
                onClick={() => {
                  setSelectedPresetSec(0);
                  setCustomVal('');
                  setOverlaySheetMsg(lightboxMsg);
                }}
                className="flex-1 py-3 rounded-2xl bg-gradient-to-r from-rose-500 to-fuchsia-600 text-white text-[13px] font-bold flex items-center justify-center gap-1.5"
              >
                <Tv className="w-4 h-4" />
                Écran imposé (sans limite / durée)
              </button>
            )}
          </div>
        </div>
      )}

      {/* Duration Picker Sheet for In-Chat Media */}
      {overlaySheetMsg && (
        <div className="fixed inset-0 z-[60] bg-black/80 backdrop-blur-sm flex items-end justify-center p-3">
          <div className="w-full max-w-md rounded-3xl bg-[#14141d] border border-white/15 p-4 space-y-3 shadow-2xl">
            <div className="flex items-center justify-between">
              <h3 className="text-[14px] font-bold text-white flex items-center gap-1.5">
                <Timer className="w-4 h-4 text-rose-400" />
                Choisir la durée en écran imposé
              </h3>
              <button type="button" onClick={() => setOverlaySheetMsg(null)} className="p-1.5 rounded-full bg-white/10 text-white/75">
                <X className="w-4 h-4" />
              </button>
            </div>

            <div className="grid grid-cols-4 gap-1.5">
              {DURATION_PRESETS.map((p) => {
                const active = !customVal.trim() && selectedPresetSec === p.sec;
                return (
                  <button
                    key={p.label}
                    type="button"
                    onClick={() => {
                      setSelectedPresetSec(p.sec);
                      setCustomVal('');
                    }}
                    className={`py-2 px-1 rounded-xl text-[11px] font-bold border ${
                      active
                        ? 'bg-rose-500 text-white border-rose-400'
                        : p.highlight
                          ? 'bg-rose-500/15 text-rose-200 border-rose-400/30'
                          : 'bg-white/5 text-white/75 border-white/10'
                    }`}
                  >
                    {p.label}
                  </button>
                );
              })}
            </div>

            <div className="flex items-center gap-2">
              <input
                type="number"
                min={1}
                placeholder="Durée personnalisée…"
                value={customVal}
                onChange={(e) => setCustomVal(e.target.value)}
                className="flex-1 rounded-xl bg-white/5 border border-white/15 px-3 py-2 text-[12px] text-white outline-none"
              />
              <select
                value={customUnit}
                onChange={(e) => setCustomUnit(e.target.value as 'sec' | 'min' | 'hour')}
                className="rounded-xl bg-white/10 border border-white/15 px-2.5 py-2 text-[12px] text-white outline-none"
              >
                <option value="sec" className="bg-[#14141d]">sec</option>
                <option value="min" className="bg-[#14141d]">min</option>
                <option value="hour" className="bg-[#14141d]">heures</option>
              </select>
            </div>

            {overlaySheetMsg.mediaType === 'video' && (
              <button
                type="button"
                onClick={() => setWithAudio((v) => !v)}
                className="w-full rounded-xl bg-white/5 border border-white/10 px-3 py-2 flex items-center justify-between text-[12px] text-white/85"
              >
                <span className="flex items-center gap-2">
                  {withAudio ? <Volume2 className="w-4 h-4 text-rose-400" /> : <VolumeX className="w-4 h-4 text-white/50" />}
                  Son vidéo activé
                </span>
                <span className="text-[11px] font-bold text-rose-300">{withAudio ? 'OUI' : 'MUET'}</span>
              </button>
            )}

            <button
              type="button"
              disabled={launchingOverlay}
              onClick={() => void handleLaunchFromMedia()}
              className="w-full py-3 rounded-2xl bg-gradient-to-r from-rose-500 to-fuchsia-600 text-white font-bold text-[13px]"
            >
              {launchingOverlay
                ? 'Lancement…'
                : effectiveDurationSec() <= 0
                  ? '📺 Lancer en ♾️ Sans limite'
                  : '📺 Lancer maintenant'}
            </button>
          </div>
        </div>
      )}
    </div>
  );
};
