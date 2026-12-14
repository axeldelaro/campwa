import React, { useRef, useState } from 'react';
import {
  CheckCircle2,
  Image as ImageIcon,
  Send,
  Type,
  Upload,
  Volume2,
  X,
} from 'lucide-react';

interface ScreenFlashCardProps {
  onFlashText: (text: string, durationSec: number) => Promise<void>;
  onFlashImage: (base64Jpeg: string, durationSec: number, caption: string) => Promise<void>;
  onFlashDismiss?: () => Promise<void>;
  onSendMandatoryMessage?: (text: string) => Promise<void>;
  onClearMandatoryMessage?: () => Promise<void>;
  onSpeakText?: (text: string) => Promise<void>;
  mandatoryPending?: boolean;
  mandatoryText?: string;
  mandatoryAckAtMs?: number;
  embedded?: boolean;
  onClose?: () => void;
}

async function compressFileToBase64Jpeg(
  file: File,
  maxDim = 900,
  quality = 0.76
): Promise<string> {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onerror = () => reject(new Error('Lecture du fichier impossible.'));
    reader.onload = () => {
      const img = new Image();
      img.onerror = () => reject(new Error('Image invalide.'));
      img.onload = () => {
        const scale = Math.min(1, maxDim / Math.max(img.width, img.height, 1));
        const w = Math.max(1, Math.round(img.width * scale));
        const h = Math.max(1, Math.round(img.height * scale));
        const canvas = document.createElement('canvas');
        canvas.width = w;
        canvas.height = h;
        const ctx = canvas.getContext('2d');
        if (!ctx) {
          reject(new Error('Traitement image impossible.'));
          return;
        }
        ctx.drawImage(img, 0, 0, w, h);
        resolve(canvas.toDataURL('image/jpeg', quality));
      };
      img.src = String(reader.result);
    };
    reader.readAsDataURL(file);
  });
}

const VOICE_PRESETS = [
  'À table !',
  'Il est l’heure de poser le téléphone.',
  'Appelle-moi dès que tu entends ce message.',
];

export const ScreenFlashCard: React.FC<ScreenFlashCardProps> = ({
  onFlashText,
  onFlashImage,
  onFlashDismiss,
  onSendMandatoryMessage,
  onClearMandatoryMessage,
  onSpeakText,
  mandatoryPending = false,
  mandatoryText = '',
  mandatoryAckAtMs = 0,
  embedded = false,
  onClose,
}) => {
  const [mode, setMode] = useState<'image' | 'text' | 'mandatory' | 'voice'>('image');
  const [text, setText] = useState('');
  const [durationSec, setDurationSec] = useState(10);
  const [imagePreview, setImagePreview] = useState<string | null>(null);
  const [caption, setCaption] = useState('');
  const [sending, setSending] = useState(false);
  const fileInputRef = useRef<HTMLInputElement | null>(null);

  const handlePickImage = async (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    if (!file) return;
    try {
      const dataUrl = await compressFileToBase64Jpeg(file);
      setImagePreview(dataUrl);
    } catch {
      // Ignore invalid image
    } finally {
      if (fileInputRef.current) fileInputRef.current.value = '';
    }
  };

  const handleSend = async (e: React.FormEvent) => {
    e.preventDefault();
    setSending(true);
    try {
      const sec = durationSec <= 0 ? 0 : Math.max(1, Math.min(86_400, Math.round(durationSec)));
      if (mode === 'image') {
        if (!imagePreview) return;
        await onFlashImage(imagePreview, sec, caption.trim());
        setCaption('');
      } else if (mode === 'text') {
        if (!text.trim()) return;
        await onFlashText(text.trim(), sec);
        setText('');
      } else if (mode === 'mandatory' && onSendMandatoryMessage) {
        if (!text.trim()) return;
        await onSendMandatoryMessage(text.trim());
        setText('');
      } else if (mode === 'voice' && onSpeakText) {
        if (!text.trim()) return;
        await onSpeakText(text.trim());
        setText('');
      }
    } finally {
      window.setTimeout(() => setSending(false), 400);
    }
  };

  const tabCols =
    2 + (onSendMandatoryMessage ? 1 : 0) + (onSpeakText ? 1 : 0);

  return (
    <div className={embedded ? 'space-y-3.5' : 'sc-card space-y-3.5 p-4'}>
      <div className="flex items-center justify-between gap-2">
        <div>
          <div className="text-sm font-semibold text-gray-900 dark:text-white">
            Écran & annonce vocale
          </div>
          <div className="text-xs text-gray-500 dark:text-gray-400">
            Affiche une image/message sur l’écran ou lit un message sur le haut-parleur
          </div>
        </div>
        {onClose && (
          <button
            type="button"
            onClick={onClose}
            className="inline-flex h-8 w-8 items-center justify-center rounded-lg text-gray-500 hover:bg-gray-100 hover:text-gray-900 dark:hover:bg-white/[0.06] dark:hover:text-white"
            aria-label="Fermer"
          >
            <X className="h-4 w-4" />
          </button>
        )}
      </div>

      {/* Mode Selector */}
      <div
        className={`sc-segment ${
          tabCols === 4 ? 'grid-cols-4' : tabCols === 3 ? 'grid-cols-3' : 'grid-cols-2'
        }`}
      >
        <button
          type="button"
          onClick={() => {
            setMode('image');
            if (durationSec < 5) setDurationSec(10);
          }}
          className={`inline-flex items-center justify-center gap-1 rounded-lg py-2 text-[11px] font-semibold transition sm:text-xs ${
            mode === 'image'
              ? 'bg-white text-gray-900 shadow-sm dark:bg-[#232a38] dark:text-white'
              : 'text-gray-600 dark:text-gray-300'
          }`}
        >
          <ImageIcon className="h-3.5 w-3.5 shrink-0" />
          <span className="truncate">Image</span>
        </button>

        <button
          type="button"
          onClick={() => {
            setMode('text');
            setDurationSec(5);
          }}
          className={`inline-flex items-center justify-center gap-1 rounded-lg py-2 text-[11px] font-semibold transition sm:text-xs ${
            mode === 'text'
              ? 'bg-white text-gray-900 shadow-sm dark:bg-[#232a38] dark:text-white'
              : 'text-gray-600 dark:text-gray-300'
          }`}
        >
          <Type className="h-3.5 w-3.5 shrink-0" />
          <span className="truncate">Flash</span>
        </button>

        {onSendMandatoryMessage && (
          <button
            type="button"
            onClick={() => setMode('mandatory')}
            className={`inline-flex items-center justify-center gap-1 rounded-lg py-2 text-[11px] font-semibold transition sm:text-xs ${
              mode === 'mandatory'
                ? 'bg-white text-gray-900 shadow-sm dark:bg-[#232a38] dark:text-white'
                : 'text-gray-600 dark:text-gray-300'
            }`}
          >
            <CheckCircle2 className="h-3.5 w-3.5 shrink-0" />
            <span className="truncate">Obligatoire</span>
          </button>
        )}

        {onSpeakText && (
          <button
            type="button"
            onClick={() => setMode('voice')}
            className={`inline-flex items-center justify-center gap-1 rounded-lg py-2 text-[11px] font-semibold transition sm:text-xs ${
              mode === 'voice'
                ? 'bg-white text-gray-900 shadow-sm dark:bg-[#232a38] dark:text-white'
                : 'text-gray-600 dark:text-gray-300'
            }`}
          >
            <Volume2 className="h-3.5 w-3.5 shrink-0" />
            <span className="truncate">Voix</span>
          </button>
        )}
      </div>

      <form onSubmit={(e) => void handleSend(e)} className="space-y-3">
        {mode === 'image' ? (
          <div className="space-y-2.5">
            <input
              ref={fileInputRef}
              type="file"
              accept="image/*"
              onChange={(e) => void handlePickImage(e)}
              className="hidden"
            />
            {imagePreview ? (
              <div className="relative overflow-hidden rounded-xl border border-gray-200 bg-black dark:border-white/10">
                <img
                  src={imagePreview}
                  alt="Aperçu"
                  className="mx-auto max-h-44 w-auto object-contain"
                />
                <button
                  type="button"
                  onClick={() => fileInputRef.current?.click()}
                  className="absolute bottom-2 right-2 rounded-lg bg-black/75 px-2.5 py-1 text-xs font-medium text-white sc-solid-white"
                >
                  Changer
                </button>
              </div>
            ) : (
              <button
                type="button"
                onClick={() => fileInputRef.current?.click()}
                className="flex w-full items-center justify-center gap-2 rounded-xl border border-dashed border-gray-300 bg-gray-50 py-6 text-xs font-medium text-gray-700 transition hover:bg-gray-100 dark:border-white/15 dark:bg-white/[0.03] dark:text-gray-200"
              >
                <Upload className="h-4 w-4 text-blue-600 dark:text-blue-400" />
                <span>Choisir une image sur cet appareil</span>
              </button>
            )}
            <input
              type="text"
              maxLength={160}
              value={caption}
              onChange={(e) => setCaption(e.target.value)}
              placeholder="Texte sous l’image (optionnel)"
              className="sc-input w-full"
            />
          </div>
        ) : (
          <div className="space-y-2">
            {mode === 'voice' && (
              <div className="flex flex-wrap gap-1.5">
                {VOICE_PRESETS.map((preset) => (
                  <button
                    key={preset}
                    type="button"
                    onClick={() => setText(preset)}
                    className="rounded-lg border border-gray-200 bg-white px-2.5 py-1 text-[11px] font-medium text-gray-700 transition hover:border-blue-500 hover:text-blue-600 dark:border-white/10 dark:bg-[#131720] dark:text-gray-200"
                  >
                    {preset}
                  </button>
                ))}
              </div>
            )}

            <textarea
              rows={2}
              maxLength={240}
              value={text}
              onChange={(e) => setText(e.target.value)}
              placeholder={
                mode === 'voice'
                  ? 'Texte prononcé à voix haute sur le haut-parleur du téléphone…'
                  : mode === 'mandatory'
                    ? 'Bloque l’écran jusqu’à validation « J’ai lu et compris »…'
                    : 'Message affiché en grand sur fond noir…'
              }
              className="sc-input w-full p-3"
            />
            {mode === 'mandatory' && mandatoryPending && mandatoryText && (
              <div className="flex items-center justify-between gap-2 rounded-xl border border-amber-200 bg-amber-50 px-3 py-2 text-xs text-amber-900 dark:border-amber-500/25 dark:bg-amber-500/10 dark:text-amber-200">
                <span className="truncate">En attente : « {mandatoryText} »</span>
                {onClearMandatoryMessage && (
                  <button
                    type="button"
                    onClick={() => void onClearMandatoryMessage()}
                    className="shrink-0 font-semibold underline"
                  >
                    Retirer
                  </button>
                )}
              </div>
            )}
            {mode === 'mandatory' && !mandatoryPending && mandatoryAckAtMs > 0 && (
              <div className="text-[11px] text-emerald-700 dark:text-emerald-400">
                Dernier message lu à{' '}
                {new Date(mandatoryAckAtMs).toLocaleTimeString('fr-FR', {
                  hour: '2-digit',
                  minute: '2-digit',
                })}
              </div>
            )}
          </div>
        )}

        {/* Duration + Submit */}
        <div className="flex flex-wrap items-center justify-between gap-2">
          {mode === 'image' || mode === 'text' ? (
            <div className="flex flex-wrap items-center gap-1.5">
              {[
                { s: 5, label: '5s' },
                { s: 10, label: '10s' },
                { s: 30, label: '30s' },
                { s: 60, label: '1m' },
                { s: 180, label: '3m' },
                { s: 0, label: '∞' },
              ].map((opt) => (
                <button
                  key={opt.s}
                  type="button"
                  onClick={() => setDurationSec(opt.s)}
                  className={`sc-tabular rounded-lg border px-2.5 py-1.5 text-xs font-medium transition ${
                    durationSec === opt.s
                      ? 'border-blue-600 bg-blue-600 text-white sc-solid-white'
                      : 'border-gray-200 bg-white text-gray-700 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-300'
                  }`}
                >
                  {opt.label}
                </button>
              ))}
            </div>
          ) : (
            <span className="text-[11px] text-gray-500 dark:text-gray-400">
              {mode === 'voice'
                ? 'Lecture vocale immédiate en français'
                : 'Reste affiché jusqu’à validation'}
            </span>
          )}

          <div className="flex items-center gap-1.5">
            {(mode === 'image' || mode === 'text') && onFlashDismiss && (
              <button
                type="button"
                disabled={sending}
                onClick={() => {
                  setSending(true);
                  void onFlashDismiss().finally(() => {
                    window.setTimeout(() => setSending(false), 300);
                  });
                }}
                className="inline-flex items-center gap-1 rounded-xl border border-gray-200 bg-white px-3 py-2 text-xs font-medium text-gray-700 transition hover:bg-gray-100 disabled:opacity-40 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200"
              >
                <X className="h-3.5 w-3.5" />
                <span>Retirer</span>
              </button>
            )}
            <button
              type="submit"
              disabled={sending || (mode === 'image' ? !imagePreview : !text.trim())}
              className="inline-flex items-center gap-1.5 rounded-xl bg-blue-600 px-4 py-2 text-xs font-semibold text-white sc-solid-white transition hover:bg-blue-700 disabled:opacity-40"
            >
              {mode === 'voice' ? <Volume2 className="h-3.5 w-3.5" /> : <Send className="h-3.5 w-3.5" />}
              <span>{sending ? 'Envoi…' : mode === 'voice' ? 'Prononcer' : 'Afficher'}</span>
            </button>
          </div>
        </div>
      </form>
    </div>
  );
};
