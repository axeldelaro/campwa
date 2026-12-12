import React from 'react';
import type { CoachMoodState } from '../../types/coach';

interface CoachAvatarProps {
  name: string;
  avatarDataUrl?: string | null;
  moodState?: CoachMoodState;
  size?: 'sm' | 'md' | 'lg' | 'xl';
  showRing?: boolean;
}

const SIZE_CLASSES = {
  sm: 'h-8 w-8 text-xs',
  md: 'h-10 w-10 text-sm',
  lg: 'h-14 w-14 text-lg',
  xl: 'h-24 w-24 text-2xl',
};

export function getMoodAccent(mood?: CoachMoodState): {
  ring: string;
  dot: string;
  badge: string;
  short: string;
} {
  switch (mood) {
    case 'INFLEXIBLE':
      return {
        ring: 'ring-2 ring-rose-500 ring-offset-2 ring-offset-white dark:ring-offset-[#131720]',
        dot: 'bg-rose-500',
        badge: 'bg-rose-50 text-rose-700 border-rose-200 dark:bg-rose-500/15 dark:text-rose-300 dark:border-rose-500/30',
        short: 'Inflexible',
      };
    case 'SEVERITE':
      return {
        ring: 'ring-2 ring-amber-500 ring-offset-2 ring-offset-white dark:ring-offset-[#131720]',
        dot: 'bg-amber-500',
        badge: 'bg-amber-50 text-amber-700 border-amber-200 dark:bg-amber-500/15 dark:text-amber-300 dark:border-amber-500/30',
        short: 'Sévère',
      };
    case 'VIGILANTE':
      return {
        ring: 'ring-2 ring-indigo-500 ring-offset-2 ring-offset-white dark:ring-offset-[#131720]',
        dot: 'bg-indigo-500',
        badge: 'bg-indigo-50 text-indigo-700 border-indigo-200 dark:bg-indigo-500/15 dark:text-indigo-300 dark:border-indigo-500/30',
        short: 'Vigilante',
      };
    default:
      return {
        ring: 'ring-2 ring-emerald-500 ring-offset-2 ring-offset-white dark:ring-offset-[#131720]',
        dot: 'bg-emerald-500',
        badge: 'bg-emerald-50 text-emerald-700 border-emerald-200 dark:bg-emerald-500/15 dark:text-emerald-300 dark:border-emerald-500/30',
        short: 'Calme',
      };
  }
}

export const CoachAvatar: React.FC<CoachAvatarProps> = ({
  name,
  avatarDataUrl,
  moodState,
  size = 'md',
  showRing = true,
}) => {
  const accent = getMoodAccent(moodState);
  const initial = (name.trim()[0] || 'C').toUpperCase();

  return (
    <div
      className={`relative shrink-0 overflow-hidden rounded-full bg-slate-900 text-white sc-solid-white flex items-center justify-center font-semibold select-none ${SIZE_CLASSES[size]} ${showRing ? accent.ring : ''}`}
    >
      {avatarDataUrl ? (
        <img
          src={avatarDataUrl}
          alt={name}
          className="h-full w-full object-cover"
          draggable={false}
        />
      ) : (
        <span>{initial}</span>
      )}
    </div>
  );
};

/** Locally crops & compresses an uploaded gallery image into a crisp 512x512 JPEG data URL. */
export function compressAvatarFile(file: File): Promise<string> {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onerror = () => reject(new Error('Impossible de lire cette image.'));
    reader.onload = () => {
      const img = new Image();
      img.onerror = () => reject(new Error('Format image non pris en charge.'));
      img.onload = () => {
        try {
          const side = Math.min(img.width, img.height);
          const sx = Math.max(0, Math.floor((img.width - side) / 2));
          const sy = Math.max(0, Math.floor((img.height - side) / 2));
          const target = Math.min(512, side);
          const canvas = document.createElement('canvas');
          canvas.width = target;
          canvas.height = target;
          const ctx = canvas.getContext('2d');
          if (!ctx) {
            reject(new Error('Canvas indisponible.'));
            return;
          }
          ctx.drawImage(img, sx, sy, side, side, 0, 0, target, target);
          resolve(canvas.toDataURL('image/jpeg', 0.85));
        } catch (err) {
          reject(err instanceof Error ? err : new Error('Erreur de traitement image.'));
        }
      };
      img.src = String(reader.result || '');
    };
    reader.readAsDataURL(file);
  });
}

/** Locally resizes an uploaded gallery image (preserving aspect ratio up to 1440px) for full-screen Android wallpaper. */
export function compressWallpaperFile(file: File, maxDim = 1440): Promise<string> {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onerror = () => reject(new Error('Impossible de lire cette image.'));
    reader.onload = () => {
      const img = new Image();
      img.onerror = () => reject(new Error('Format image non pris en charge.'));
      img.onload = () => {
        try {
          const longest = Math.max(img.width, img.height, 1);
          const scale = longest > maxDim ? maxDim / longest : 1;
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
          resolve(canvas.toDataURL('image/jpeg', 0.88));
        } catch (err) {
          reject(err instanceof Error ? err : new Error('Erreur de traitement image.'));
        }
      };
      img.src = String(reader.result || '');
    };
    reader.readAsDataURL(file);
  });
}
