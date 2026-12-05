import React, { useState } from 'react';
import {
  Download,
  Image as ImageIcon,
  Lock,
  RefreshCw,
  RotateCcw,
  ShieldAlert,
  Trash2,
  X,
} from 'lucide-react';
import type { GalleryAlbumItem, GalleryPhotoItem } from '../types/sentinel';

interface GalleryTabProps {
  items: GalleryPhotoItem[];
  quarantineItems: GalleryPhotoItem[];
  albums: GalleryAlbumItem[];
  activeAlbum: string;
  totalCount: number;
  quarantineCount: number;
  hasMore: boolean;
  loading: boolean;
  quarantineLoading: boolean;
  error: string | null;
  actionFeedback: { ok: boolean; text: string } | null;
  actionBusy: boolean;
  canViewGallery: boolean;
  canManageFiles: boolean;
  lightboxPhoto: { item: GalleryPhotoItem; base64?: string; loading: boolean; error?: string } | null;
  onRefresh: (album?: string) => Promise<void>;
  onLoadMore: () => Promise<void>;
  onRefreshQuarantine: () => Promise<void>;
  onSelectPhoto: (item: GalleryPhotoItem) => Promise<void>;
  onQuarantinePhoto: (item: GalleryPhotoItem) => Promise<void>;
  onDeletePhoto: (item: GalleryPhotoItem) => Promise<void>;
  onRestoreQuarantine: (item: GalleryPhotoItem) => Promise<void>;
  onDeleteQuarantine: (item: GalleryPhotoItem) => Promise<void>;
  onCloseLightbox: () => void;
  onDismissFeedback: () => void;
}

export const GalleryTab: React.FC<GalleryTabProps> = ({
  items,
  quarantineItems,
  albums,
  activeAlbum,
  totalCount,
  quarantineCount,
  hasMore,
  loading,
  quarantineLoading,
  error,
  actionFeedback,
  actionBusy,
  canViewGallery,
  canManageFiles,
  lightboxPhoto,
  onRefresh,
  onLoadMore,
  onRefreshQuarantine,
  onSelectPhoto,
  onQuarantinePhoto,
  onDeletePhoto,
  onRestoreQuarantine,
  onDeleteQuarantine,
  onCloseLightbox,
  onDismissFeedback,
}) => {
  const [viewMode, setViewMode] = useState<'public' | 'quarantine'>('public');
  const [confirmDeleteId, setConfirmDeleteId] = useState<string | null>(null);

  const handleSwitchMode = (mode: 'public' | 'quarantine') => {
    setViewMode(mode);
    setConfirmDeleteId(null);
    if (mode === 'quarantine') {
      void onRefreshQuarantine();
    } else if (items.length === 0) {
      void onRefresh(activeAlbum);
    }
  };

  const shownItems = viewMode === 'public' ? items : quarantineItems;
  const isBusy = viewMode === 'public' ? loading : quarantineLoading;

  return (
    <div className="sc-card space-y-3.5 p-4">
      <div className="flex flex-wrap items-center justify-between gap-2.5">
        <div className="sc-segment grid-cols-2">
          <button
            type="button"
            onClick={() => handleSwitchMode('public')}
            className={`inline-flex items-center justify-center gap-1.5 rounded-lg px-3 py-1.5 text-xs font-semibold transition ${
              viewMode === 'public'
                ? 'bg-white text-gray-900 shadow-sm dark:bg-[#232a38] dark:text-white'
                : 'text-gray-500 hover:text-gray-900 dark:text-gray-400 dark:hover:text-white'
            }`}
          >
            <ImageIcon className="h-3.5 w-3.5" />
            <span>Galerie</span>
            {totalCount > 0 && <span className="sc-tabular opacity-65">({totalCount})</span>}
          </button>
          <button
            type="button"
            onClick={() => handleSwitchMode('quarantine')}
            className={`inline-flex items-center justify-center gap-1.5 rounded-lg px-3 py-1.5 text-xs font-semibold transition ${
              viewMode === 'quarantine'
                ? 'bg-white text-gray-900 shadow-sm dark:bg-[#232a38] dark:text-white'
                : 'text-gray-500 hover:text-gray-900 dark:text-gray-400 dark:hover:text-white'
            }`}
          >
            <Lock className="h-3.5 w-3.5" />
            <span>Quarantaine</span>
            {quarantineCount > 0 && <span className="sc-tabular opacity-65">({quarantineCount})</span>}
          </button>
        </div>

        <button
          type="button"
          disabled={isBusy}
          onClick={() =>
            viewMode === 'public' ? void onRefresh(activeAlbum) : void onRefreshQuarantine()
          }
          className="inline-flex items-center gap-1.5 rounded-xl border border-gray-200 bg-white px-3 py-1.5 text-xs font-medium text-gray-700 transition hover:bg-gray-50 disabled:opacity-45 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200 dark:hover:bg-white/[0.08]"
        >
          <RefreshCw className={`h-3.5 w-3.5 ${isBusy ? 'animate-spin' : ''}`} />
          <span>Actualiser</span>
        </button>
      </div>

      {viewMode === 'quarantine' && (
        <div className="flex items-center gap-2 rounded-xl border border-gray-200 bg-gray-50 px-3 py-2 text-[11px] text-gray-600 dark:border-white/[0.06] dark:bg-white/[0.03] dark:text-gray-300">
          <Lock className="h-3.5 w-3.5 shrink-0 text-emerald-600 dark:text-emerald-400" />
          <span>Dossier verrouillé inaccessible depuis la galerie de l’appareil.</span>
        </div>
      )}

      {canViewGallery && !canManageFiles && (
        <div className="flex items-center gap-2 rounded-xl border border-amber-200 bg-amber-50 px-3 py-2 text-[11px] text-amber-800 dark:border-amber-500/30 dark:bg-amber-500/10 dark:text-amber-200">
          <ShieldAlert className="h-3.5 w-3.5 shrink-0 text-amber-600 dark:text-amber-400" />
          <span>
            Pour mettre en quarantaine ou supprimer des photos, autorisez « Gestion des fichiers
            médias » dans AdminHub sur l’appareil géré.
          </span>
        </div>
      )}

      {actionFeedback && (
        <div
          className={`flex items-center justify-between gap-2 rounded-xl border px-3.5 py-2 text-xs ${
            actionFeedback.ok
              ? 'border-emerald-200 bg-emerald-50 text-emerald-800 dark:border-emerald-500/35 dark:bg-emerald-500/10 dark:text-emerald-200'
              : 'border-rose-200 bg-rose-50 text-rose-800 dark:border-rose-500/35 dark:bg-rose-500/10 dark:text-rose-200'
          }`}
        >
          <span>{actionFeedback.text}</span>
          <button type="button" onClick={onDismissFeedback} className="opacity-70 hover:opacity-100">
            <X className="h-3.5 w-3.5" />
          </button>
        </div>
      )}

      {viewMode === 'public' && albums.length > 0 && (
        <div className="flex flex-wrap gap-1.5">
          <button
            type="button"
            onClick={() => void onRefresh('')}
            className={`rounded-lg px-2.5 py-1 text-[11px] font-semibold transition ${
              activeAlbum === ''
                ? 'bg-slate-900 text-white sc-solid-white dark:bg-blue-600'
                : 'border border-gray-200 bg-gray-50 text-gray-600 hover:bg-gray-100 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-300'
            }`}
          >
            Toutes
          </button>
          {albums.map((alb) => (
            <button
              key={alb.name}
              type="button"
              onClick={() => void onRefresh(alb.name)}
              className={`rounded-lg px-2.5 py-1 text-[11px] font-medium transition ${
                activeAlbum === alb.name
                  ? 'bg-slate-900 text-white sc-solid-white dark:bg-blue-600'
                  : 'border border-gray-200 bg-gray-50 text-gray-600 hover:bg-gray-100 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-300'
              }`}
            >
              {alb.name} <span className="sc-tabular opacity-65">({alb.count})</span>
            </button>
          ))}
        </div>
      )}

      {error && (
        <div className="rounded-xl border border-rose-200 bg-rose-50 p-3 text-xs text-rose-700 dark:border-rose-500/35 dark:bg-rose-500/10 dark:text-rose-200">
          {error}
        </div>
      )}

      {!canViewGallery && !error && (
        <div className="rounded-xl border border-gray-200 bg-gray-50 p-4 text-xs text-gray-600 dark:border-white/[0.06] dark:bg-white/[0.03] dark:text-gray-400">
          Autorisez « Accès médias & photos » dans AdminHub (onglet Appareil) sur l’appareil géré.
        </div>
      )}

      {isBusy && shownItems.length === 0 ? (
        <div className="flex items-center justify-center py-12 text-xs text-gray-500">
          <RefreshCw className="mr-2 h-4 w-4 animate-spin" />
          Chargement…
        </div>
      ) : shownItems.length === 0 && !error ? (
        <div className="py-10 text-center text-xs text-gray-500 dark:text-gray-400">
          {viewMode === 'quarantine' ? 'Aucune photo en quarantaine.' : 'Aucune photo trouvée.'}
        </div>
      ) : (
        <>
          <div className="grid grid-cols-3 gap-2 sm:grid-cols-4 md:grid-cols-6">
            {shownItems.map((item) => (
              <button
                key={item.id}
                type="button"
                onClick={() => {
                  setConfirmDeleteId(null);
                  void onSelectPhoto(item);
                }}
                className="group relative aspect-square overflow-hidden rounded-xl border border-gray-200 bg-gray-100 text-left transition hover:border-blue-400 dark:border-white/[0.08] dark:bg-white/[0.04]"
              >
                <img
                  src={`data:image/jpeg;base64,${item.thumbBase64}`}
                  alt={item.name}
                  loading="lazy"
                  className="h-full w-full object-cover transition duration-200 group-hover:scale-105"
                />
                {item.quarantined && (
                  <span className="absolute right-1.5 top-1.5 rounded-md bg-black/75 p-1 text-amber-300">
                    <Lock className="h-3 w-3" />
                  </span>
                )}
              </button>
            ))}
          </div>

          {viewMode === 'public' && hasMore && (
            <div className="pt-1 text-center">
              <button
                type="button"
                disabled={loading}
                onClick={() => void onLoadMore()}
                className="rounded-xl border border-gray-200 bg-white px-4 py-2 text-xs font-semibold text-gray-700 transition hover:bg-gray-50 disabled:opacity-45 dark:border-white/10 dark:bg-white/[0.05] dark:text-gray-200"
              >
                {loading ? 'Chargement…' : 'Charger plus'}
              </button>
            </div>
          )}
        </>
      )}

      {/* Fullscreen Photo Viewer */}
      {lightboxPhoto && (
        <div
          className="fixed inset-0 z-50 flex items-center justify-center bg-black/80 p-3 backdrop-blur-sm sm:p-4"
          onClick={onCloseLightbox}
        >
          <div
            className="w-full max-w-2xl overflow-hidden rounded-2xl border border-gray-200 bg-white shadow-2xl dark:border-white/10 dark:bg-[#131720]"
            onClick={(e) => e.stopPropagation()}
          >
            <div className="flex items-center justify-between gap-2 border-b border-gray-100 px-4 py-3 text-xs dark:border-white/[0.07]">
              <div className="min-w-0 truncate">
                <span className="font-semibold text-gray-900 dark:text-white">
                  {lightboxPhoto.item.name}
                </span>
                <span className="ml-2 text-gray-500">
                  {new Date(lightboxPhoto.item.dateTaken).toLocaleDateString('fr-FR')}
                </span>
              </div>
              <button
                type="button"
                onClick={onCloseLightbox}
                className="rounded-lg p-1 text-gray-500 hover:bg-gray-100 hover:text-gray-900 dark:text-gray-400 dark:hover:bg-white/10 dark:hover:text-white"
              >
                <X className="h-4 w-4" />
              </button>
            </div>

            <div className="flex min-h-[240px] items-center justify-center bg-black p-2">
              {lightboxPhoto.loading ? (
                <div className="flex items-center gap-2 text-xs text-gray-300">
                  <RefreshCw className="h-4 w-4 animate-spin" />
                  <span>Chargement…</span>
                </div>
              ) : lightboxPhoto.error ? (
                <div className="text-xs text-rose-300">{lightboxPhoto.error}</div>
              ) : lightboxPhoto.base64 ? (
                <img
                  src={`data:image/jpeg;base64,${lightboxPhoto.base64}`}
                  alt={lightboxPhoto.item.name}
                  className="max-h-[62vh] w-auto object-contain"
                />
              ) : null}
            </div>

            {actionFeedback && (
              <div
                className={`mx-4 mt-3 flex items-center justify-between gap-2 rounded-xl border px-3 py-2 text-xs ${
                  actionFeedback.ok
                    ? 'border-emerald-200 bg-emerald-50 text-emerald-800 dark:border-emerald-500/35 dark:bg-emerald-500/10 dark:text-emerald-200'
                    : 'border-rose-200 bg-rose-50 text-rose-800 dark:border-rose-500/35 dark:bg-rose-500/10 dark:text-rose-200'
                }`}
              >
                <span>{actionFeedback.text}</span>
                <button type="button" onClick={onDismissFeedback} className="opacity-70 hover:opacity-100">
                  <X className="h-3.5 w-3.5" />
                </button>
              </div>
            )}

            <div className="flex flex-wrap items-center justify-between gap-2 border-t border-gray-100 px-4 py-3 text-xs dark:border-white/[0.07]">
              <div className="flex flex-wrap items-center gap-2">
                {lightboxPhoto.item.quarantined ? (
                  <button
                    type="button"
                    disabled={actionBusy}
                    onClick={() => void onRestoreQuarantine(lightboxPhoto.item)}
                    className="inline-flex items-center gap-1.5 rounded-xl border border-emerald-200 bg-emerald-50 px-3 py-2 font-semibold text-emerald-700 transition hover:bg-emerald-100 disabled:opacity-45 dark:border-emerald-500/40 dark:bg-emerald-500/15 dark:text-emerald-200"
                  >
                    {actionBusy ? (
                      <RefreshCw className="h-3.5 w-3.5 animate-spin" />
                    ) : (
                      <RotateCcw className="h-3.5 w-3.5" />
                    )}
                    <span>{actionBusy ? 'Traitement…' : 'Restaurer'}</span>
                  </button>
                ) : (
                  <button
                    type="button"
                    disabled={actionBusy}
                    onClick={() => void onQuarantinePhoto(lightboxPhoto.item)}
                    className="inline-flex items-center gap-1.5 rounded-xl border border-amber-200 bg-amber-50 px-3 py-2 font-semibold text-amber-800 transition hover:bg-amber-100 disabled:opacity-45 dark:border-amber-500/40 dark:bg-amber-500/15 dark:text-amber-200"
                  >
                    {actionBusy ? (
                      <RefreshCw className="h-3.5 w-3.5 animate-spin" />
                    ) : (
                      <ShieldAlert className="h-3.5 w-3.5" />
                    )}
                    <span>{actionBusy ? 'Traitement…' : 'Quarantaine'}</span>
                  </button>
                )}

                {confirmDeleteId === lightboxPhoto.item.id ? (
                  <button
                    type="button"
                    disabled={actionBusy}
                    onClick={() => {
                      setConfirmDeleteId(null);
                      if (lightboxPhoto.item.quarantined) {
                        void onDeleteQuarantine(lightboxPhoto.item);
                      } else {
                        void onDeletePhoto(lightboxPhoto.item);
                      }
                    }}
                    className="inline-flex items-center gap-1.5 rounded-xl bg-rose-600 px-3 py-2 font-semibold text-white sc-solid-white hover:bg-rose-500 disabled:opacity-45"
                  >
                    {actionBusy ? (
                      <RefreshCw className="h-3.5 w-3.5 animate-spin" />
                    ) : (
                      <Trash2 className="h-3.5 w-3.5" />
                    )}
                    <span>{actionBusy ? 'Suppression…' : 'Confirmer'}</span>
                  </button>
                ) : (
                  <button
                    type="button"
                    disabled={actionBusy}
                    onClick={() => setConfirmDeleteId(lightboxPhoto.item.id)}
                    className="inline-flex items-center gap-1.5 rounded-xl border border-rose-200 bg-rose-50 px-3 py-2 font-semibold text-rose-700 transition hover:bg-rose-100 disabled:opacity-45 dark:border-rose-500/35 dark:bg-rose-500/10 dark:text-rose-200"
                  >
                    <Trash2 className="h-3.5 w-3.5" />
                    <span>Supprimer</span>
                  </button>
                )}
              </div>

              {lightboxPhoto.base64 && (
                <a
                  href={`data:image/jpeg;base64,${lightboxPhoto.base64}`}
                  download={lightboxPhoto.item.name || `photo-${lightboxPhoto.item.id}.jpg`}
                  className="inline-flex items-center gap-1.5 rounded-xl bg-blue-600 px-3.5 py-2 font-semibold text-white sc-solid-white hover:bg-blue-700"
                >
                  <Download className="h-3.5 w-3.5" />
                  <span>Enregistrer</span>
                </a>
              )}
            </div>
          </div>
        </div>
      )}
    </div>
  );
};
