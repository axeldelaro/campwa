import React, { useRef, useState } from 'react';
import { Check, Image as ImageIcon, Send, Smartphone, Type, Upload } from 'lucide-react';

interface WallpaperCardProps {
  onApplyWallpaper: (base64Jpeg: string, target: 'home' | 'lock' | 'both') => Promise<void>;
}

const PRESET_THEMES = [
  { id: 'night', label: 'Nuit', bg1: '#0f172a', bg2: '#1e1b4b', accent: '#38bdf8' },
  { id: 'emerald', label: 'Forêt', bg1: '#052e16', bg2: '#064e3b', accent: '#34d399' },
  { id: 'amber', label: 'Alerte', bg1: '#451a03', bg2: '#78350f', accent: '#fbbf24' },
  { id: 'rose', label: 'Urgent', bg1: '#4c0519', bg2: '#881337', accent: '#fb7185' },
];

function compressImageToWallpaperJpeg(file: File): Promise<string> {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onerror = () => reject(new Error('Lecture image impossible.'));
    reader.onload = () => {
      const img = new Image();
      img.onerror = () => reject(new Error('Format d’image non reconnu.'));
      img.onload = () => {
        const maxW = 900;
        const maxH = 1600;
        const scale = Math.min(maxW / img.width, maxH / img.height, 1);
        const w = Math.max(1, Math.round(img.width * scale));
        const h = Math.max(1, Math.round(img.height * scale));
        const canvas = document.createElement('canvas');
        canvas.width = w;
        canvas.height = h;
        const ctx = canvas.getContext('2d');
        if (!ctx) {
          reject(new Error('Canvas indisponible.'));
          return;
        }
        ctx.drawImage(img, 0, 0, w, h);
        resolve(canvas.toDataURL('image/jpeg', 0.8));
      };
      img.src = String(reader.result || '');
    };
    reader.readAsDataURL(file);
  });
}

function renderMessageWallpaperJpeg(
  headline: string,
  subtitle: string,
  theme: (typeof PRESET_THEMES)[number]
): string {
  const w = 720;
  const h = 1440;
  const canvas = document.createElement('canvas');
  canvas.width = w;
  canvas.height = h;
  const ctx = canvas.getContext('2d')!;

  const grad = ctx.createLinearGradient(0, 0, w, h);
  grad.addColorStop(0, theme.bg1);
  grad.addColorStop(1, theme.bg2);
  ctx.fillStyle = grad;
  ctx.fillRect(0, 0, w, h);

  const rad = ctx.createRadialGradient(w * 0.5, h * 0.44, 20, w * 0.5, h * 0.44, 340);
  rad.addColorStop(0, `${theme.accent}33`);
  rad.addColorStop(1, 'transparent');
  ctx.fillStyle = rad;
  ctx.fillRect(0, 0, w, h);

  ctx.fillStyle = '#ffffff';
  ctx.font = 'bold 54px system-ui, -apple-system, sans-serif';
  ctx.textAlign = 'center';
  const words = headline.trim().split(/\s+/);
  const lines: string[] = [];
  let line = '';
  for (const word of words) {
    const test = line ? `${line} ${word}` : word;
    if (ctx.measureText(test).width > w - 110 && line) {
      lines.push(line);
      line = word;
    } else {
      line = test;
    }
  }
  if (line) lines.push(line);

  const startY = h * 0.46 - ((lines.length - 1) * 68) / 2;
  lines.slice(0, 6).forEach((ln, idx) => {
    ctx.fillText(ln, w / 2, startY + idx * 68);
  });

  if (subtitle.trim()) {
    ctx.fillStyle = theme.accent;
    ctx.font = '500 30px system-ui, -apple-system, sans-serif';
    ctx.fillText(subtitle.trim().slice(0, 48), w / 2, startY + lines.slice(0, 6).length * 68 + 26);
  }

  return canvas.toDataURL('image/jpeg', 0.84);
}

export const WallpaperCard: React.FC<WallpaperCardProps> = ({ onApplyWallpaper }) => {
  const [mode, setMode] = useState<'photo' | 'message'>('photo');
  const [target, setTarget] = useState<'both' | 'home' | 'lock'>('both');
  const [previewUrl, setPreviewUrl] = useState<string | null>(null);
  const [headline, setHeadline] = useState('Pense à appeler Maman / Papa');
  const [subtitle, setSubtitle] = useState('Bonne journée !');
  const [themeId, setThemeId] = useState(PRESET_THEMES[0].id);
  const [sending, setSending] = useState(false);
  const [status, setStatus] = useState<{ ok: boolean; text: string } | null>(null);
  const fileRef = useRef<HTMLInputElement | null>(null);

  const activeTheme = PRESET_THEMES.find((t) => t.id === themeId) ?? PRESET_THEMES[0];

  const handleFilePick = async (e: React.ChangeEvent<HTMLInputElement>) => {
    const f = e.target.files?.[0];
    if (!f) return;
    setStatus(null);
    try {
      const dataUrl = await compressImageToWallpaperJpeg(f);
      setPreviewUrl(dataUrl);
    } catch (err) {
      setStatus({ ok: false, text: err instanceof Error ? err.message : 'Image invalide.' });
    }
    e.target.value = '';
  };

  const handleApply = async () => {
    setStatus(null);
    let dataUrl = previewUrl;
    if (mode === 'message') {
      if (!headline.trim()) return;
      dataUrl = renderMessageWallpaperJpeg(headline, subtitle, activeTheme);
    }
    if (!dataUrl) {
      setStatus({ ok: false, text: 'Choisissez d’abord une image.' });
      return;
    }
    setSending(true);
    try {
      await onApplyWallpaper(dataUrl, target);
      setStatus({ ok: true, text: 'Fond d’écran appliqué sur l’appareil.' });
    } catch (err) {
      setStatus({ ok: false, text: err instanceof Error ? err.message : 'Envoi impossible.' });
    } finally {
      setSending(false);
    }
  };

  return (
    <div className="sc-card space-y-4 p-4">
      <div className="flex flex-wrap items-center justify-between gap-2.5">
        <div className="flex items-center gap-2.5">
          <div className="flex h-9 w-9 shrink-0 items-center justify-center rounded-xl bg-blue-50 text-blue-600 dark:bg-blue-500/15 dark:text-blue-400">
            <Smartphone className="h-4 w-4" />
          </div>
          <div>
            <h3 className="text-sm font-semibold text-gray-900 dark:text-white">
              Fond d’écran à distance
            </h3>
            <p className="text-[11px] text-gray-500 dark:text-gray-400">
              Image ou message sur l’écran d’accueil et de verrouillage
            </p>
          </div>
        </div>

        <div className="sc-segment grid-cols-2 w-40">
          <button
            type="button"
            onClick={() => setMode('photo')}
            className={`inline-flex items-center justify-center gap-1 rounded-lg py-1.5 text-xs font-semibold transition ${
              mode === 'photo'
                ? 'bg-white text-gray-900 shadow-sm dark:bg-[#232a38] dark:text-white'
                : 'text-gray-600 dark:text-gray-300'
            }`}
          >
            <ImageIcon className="h-3.5 w-3.5" />
            Photo
          </button>
          <button
            type="button"
            onClick={() => setMode('message')}
            className={`inline-flex items-center justify-center gap-1 rounded-lg py-1.5 text-xs font-semibold transition ${
              mode === 'message'
                ? 'bg-white text-gray-900 shadow-sm dark:bg-[#232a38] dark:text-white'
                : 'text-gray-600 dark:text-gray-300'
            }`}
          >
            <Type className="h-3.5 w-3.5" />
            Texte
          </button>
        </div>
      </div>

      {/* Target screen picker */}
      <div className="grid grid-cols-3 gap-1.5">
        {(
          [
            { id: 'both', label: 'Les deux écrans' },
            { id: 'lock', label: 'Verrouillage' },
            { id: 'home', label: 'Accueil' },
          ] as const
        ).map((opt) => (
          <button
            key={opt.id}
            type="button"
            onClick={() => setTarget(opt.id)}
            className={`rounded-xl border px-2 py-2 text-[11px] font-semibold transition ${
              target === opt.id
                ? 'border-blue-600 bg-blue-50 text-blue-700 dark:border-blue-500/40 dark:bg-blue-500/15 dark:text-blue-300'
                : 'border-gray-200 bg-gray-50 text-gray-600 hover:bg-gray-100 dark:border-white/10 dark:bg-white/[0.03] dark:text-gray-300'
            }`}
          >
            {opt.label}
          </button>
        ))}
      </div>

      {mode === 'photo' ? (
        <div className="space-y-3">
          <input
            ref={fileRef}
            type="file"
            accept="image/*"
            onChange={(e) => void handleFilePick(e)}
            className="hidden"
          />
          <button
            type="button"
            onClick={() => fileRef.current?.click()}
            className="flex w-full items-center justify-center gap-2 rounded-xl border border-dashed border-gray-300 bg-gray-50 px-4 py-6 text-xs font-medium text-gray-700 transition hover:bg-gray-100 dark:border-white/15 dark:bg-white/[0.03] dark:text-gray-200"
          >
            <Upload className="h-4 w-4 text-blue-600 dark:text-blue-400" />
            {previewUrl ? 'Choisir une autre image' : 'Choisir une photo sur votre appareil'}
          </button>

          {previewUrl && (
            <div className="flex justify-center">
              <img
                src={previewUrl}
                alt="Aperçu fond d’écran"
                className="h-44 w-24 rounded-xl border border-gray-200 object-cover shadow-md dark:border-white/15"
              />
            </div>
          )}
        </div>
      ) : (
        <div className="space-y-2.5">
          <input
            type="text"
            value={headline}
            onChange={(e) => setHeadline(e.target.value)}
            maxLength={90}
            placeholder="Message affiché sur le fond d’écran…"
            className="sc-input"
          />
          <input
            type="text"
            value={subtitle}
            onChange={(e) => setSubtitle(e.target.value)}
            maxLength={48}
            placeholder="Sous-titre (optionnel)"
            className="sc-input"
          />
          <div className="flex flex-wrap items-center gap-1.5">
            {PRESET_THEMES.map((t) => (
              <button
                key={t.id}
                type="button"
                onClick={() => setThemeId(t.id)}
                className={`inline-flex items-center gap-1.5 rounded-lg border px-2.5 py-1.5 text-[11px] font-semibold transition ${
                  themeId === t.id
                    ? 'border-blue-600 bg-blue-50 text-blue-700 dark:border-blue-400/50 dark:bg-blue-500/15 dark:text-blue-200'
                    : 'border-gray-200 bg-white text-gray-600 hover:bg-gray-50 dark:border-white/10 dark:bg-white/[0.03] dark:text-gray-300'
                }`}
              >
                <span className="h-2.5 w-2.5 rounded-full" style={{ backgroundColor: t.accent }} />
                {t.label}
              </button>
            ))}
          </div>
        </div>
      )}

      {status && (
        <div
          className={`flex items-center gap-1.5 rounded-xl border px-3 py-2 text-xs ${
            status.ok
              ? 'border-emerald-200 bg-emerald-50 text-emerald-700 dark:border-emerald-500/35 dark:bg-emerald-500/10 dark:text-emerald-200'
              : 'border-rose-200 bg-rose-50 text-rose-700 dark:border-rose-500/35 dark:bg-rose-500/10 dark:text-rose-200'
          }`}
        >
          {status.ok && <Check className="h-3.5 w-3.5 shrink-0" />}
          <span>{status.text}</span>
        </div>
      )}

      <button
        type="button"
        disabled={sending || (mode === 'photo' ? !previewUrl : !headline.trim())}
        onClick={() => void handleApply()}
        className="flex w-full items-center justify-center gap-2 rounded-xl bg-blue-600 py-2.5 text-xs font-semibold text-white sc-solid-white shadow-sm transition hover:bg-blue-700 disabled:opacity-40"
      >
        <Send className="h-3.5 w-3.5" />
        {sending ? 'Application en cours…' : 'Appliquer le fond d’écran'}
      </button>
    </div>
  );
};
