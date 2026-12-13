import React, { useCallback, useEffect, useState } from 'react';
import { FolderOpen, Film, Image as ImageIcon, Play, Sparkles, Timer, Tv, Volume2, VolumeX, X } from 'lucide-react';
import { SentinelNative } from '../../native/sentinelPlugin';
import type { CoachState, GalleryMediaItem } from '../../types/coach';
import { PhotoBankPickerCard } from './PhotoBankPickerCard';

interface GirlfriendGalleryTabProps {
  state: CoachState;
  onStateChange: (next: CoachState) => void;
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

export const GirlfriendGalleryTab: React.FC<GirlfriendGalleryTabProps> = ({ state, onStateChange }) => {
  const [filter, setFilter] = useState<'all' | 'photo' | 'video'>('all');
  const [items, setItems] = useState<GalleryMediaItem[]>([]);
  const [totalCount, setTotalCount] = useState(0);
  const [photoCount, setPhotoCount] = useState(state.photoBankCount ?? 0);
  const [videoCount, setVideoCount] = useState(state.photoBankVideoCount ?? 0);
  const [hasMore, setHasMore] = useState(false);
  const [loading, setLoading] = useState(false);
  const [showFolderPicker, setShowFolderPicker] = useState(!state.photoBankFolderPath);
  const [statusMsg, setStatusMsg] = useState<string | null>(null);

  // Overlay sheet modal state
  const [sheetTarget, setSheetTarget] = useState<{
    mode: 'photo' | 'video' | 'slideshow';
    item?: GalleryMediaItem;
  } | null>(null);
  const [selectedPresetSec, setSelectedPresetSec] = useState<number>(0);
  const [customVal, setCustomVal] = useState<string>('');
  const [customUnit, setCustomUnit] = useState<'sec' | 'min' | 'hour'>('min');
  const [withAudio, setWithAudio] = useState(true);
  const [slideIntervalSec, setSlideIntervalSec] = useState(15);
  const [caption, setCaption] = useState('');
  const [launching, setLaunching] = useState(false);

  const loadGallery = useCallback(
    async (offset: number, append: boolean, activeFilter: 'all' | 'photo' | 'video') => {
      if (!state.photoBankFolderPath) {
        setItems([]);
        setTotalCount(0);
        setHasMore(false);
        return;
      }
      setLoading(true);
      try {
        const res = await SentinelNative.listCoachMediaGallery({
          offset,
          limit: 24,
          filter: activeFilter,
        });
        setItems((prev) => (append ? [...prev, ...res.items] : res.items));
        setTotalCount(res.totalCount);
        setPhotoCount(res.photoCount);
        setVideoCount(res.videoCount);
        setHasMore(res.hasMore);
      } catch (e: unknown) {
        setStatusMsg(e instanceof Error ? e.message : 'Erreur lecture dossier.');
      } finally {
        setLoading(false);
      }
    },
    [state.photoBankFolderPath]
  );

  useEffect(() => {
    void loadGallery(0, false, filter);
  }, [filter, state.photoBankFolderPath, loadGallery]);

  const effectiveDurationSec = (): number => {
    const parsed = parseInt(customVal.trim(), 10);
    if (!Number.isNaN(parsed) && parsed > 0) {
      if (customUnit === 'hour') return Math.min(604800, parsed * 3600);
      if (customUnit === 'min') return Math.min(604800, parsed * 60);
      return Math.min(604800, parsed);
    }
    return selectedPresetSec;
  };

  const handleLaunchOverlay = async () => {
    if (!sheetTarget) return;
    setLaunching(true);
    setStatusMsg(null);
    try {
      const dur = effectiveDurationSec();
      const res = await SentinelNative.launchMediaOverlay({
        filePath: sheetTarget.item?.path,
        mediaType: sheetTarget.mode,
        durationSec: dur,
        withAudio,
        slideIntervalSec,
        caption: caption.trim(),
      });
      if (!res.ok) {
        setStatusMsg(res.detail || 'Autorise la superposition par-dessus les applis.');
      } else {
        setStatusMsg(dur <= 0 ? 'Écran imposé lancé sans limite ❤️' : 'Écran imposé lancé ❤️');
        setSheetTarget(null);
        const fresh = await SentinelNative.getCoachState();
        onStateChange(fresh);
      }
    } catch (e: unknown) {
      setStatusMsg(e instanceof Error ? e.message : 'Erreur lancement overlay.');
    } finally {
      setLaunching(false);
    }
  };

  const handleDismissOverlay = async () => {
    try {
      await SentinelNative.dismissMediaOverlay();
      const fresh = await SentinelNative.getCoachState();
      onStateChange(fresh);
    } catch {
      // ignore
    }
  };

  const formatVideoDur = (sec: number) => {
    if (!sec || sec <= 0) return '';
    const m = Math.floor(sec / 60);
    const s = sec % 60;
    return `${m}:${String(s).padStart(2, '0')}`;
  };

  return (
    <div className="h-full overflow-y-auto px-3 pt-3 pb-24 space-y-3 bg-[#09090d]">
      {/* Active Overlay Status Banner */}
      {state.activeOverlayShowing && (
        <div className="rounded-2xl bg-gradient-to-r from-rose-500/20 to-fuchsia-500/15 border border-rose-400/35 px-3.5 py-2.5 flex items-center justify-between gap-2">
          <div className="min-w-0">
            <div className="text-[11px] font-bold text-rose-200 flex items-center gap-1.5">
              <Tv className="w-3.5 h-3.5 text-rose-400 shrink-0" />
              <span className="truncate">Écran imposé actif</span>
            </div>
            <div className="text-[11px] text-white/75 truncate">{state.activeOverlaySummary || 'Affichage en cours'}</div>
          </div>
          <button
            type="button"
            onClick={() => void handleDismissOverlay()}
            className="px-3 py-1.5 rounded-xl bg-rose-500 text-white text-[11px] font-bold shrink-0 active:scale-95"
          >
            ✕ Fermer
          </button>
        </div>
      )}

      {/* Header + Folder Toggle */}
      <div className="rounded-2xl bg-white/[0.04] border border-white/10 p-3 space-y-2.5">
        <div className="flex items-center justify-between gap-2">
          <div className="min-w-0">
            <h2 className="text-[14px] font-bold text-white flex items-center gap-1.5">
              <Sparkles className="w-4 h-4 text-rose-400" />
              Galerie de {state.coachName}
            </h2>
            <p className="text-[11px] text-white/55 truncate">
              {photoCount} photo(s) · {videoCount} vidéo(s)
              {state.photoBankFolderPath ? ` · ${state.photoBankFolderPath.split('/').pop() || 'Dossier'}` : ''}
            </p>
          </div>
          <div className="flex items-center gap-1.5 shrink-0">
            {photoCount > 0 && (
              <button
                type="button"
                onClick={() => {
                  setCaption('');
                  setSelectedPresetSec(0);
                  setCustomVal('');
                  setSheetTarget({ mode: 'slideshow' });
                }}
                className="px-2.5 py-1.5 rounded-xl bg-rose-500/20 border border-rose-400/35 text-rose-200 text-[11px] font-semibold"
              >
                🎞 Diaporama
              </button>
            )}
            <button
              type="button"
              onClick={() => setShowFolderPicker((v) => !v)}
              className="px-2.5 py-1.5 rounded-xl bg-white/10 text-white/85 text-[11px] font-semibold flex items-center gap-1"
            >
              <FolderOpen className="w-3.5 h-3.5" />
              Dossier
            </button>
          </div>
        </div>

        {/* Filter pills */}
        <div className="flex items-center gap-1.5">
          {([
            { id: 'all', label: `Tout (${photoCount + videoCount})` },
            { id: 'photo', label: `Photos (${photoCount})`, icon: ImageIcon },
            { id: 'video', label: `Vidéos (${videoCount})`, icon: Film },
          ] as const).map((tab) => (
            <button
              key={tab.id}
              type="button"
              onClick={() => setFilter(tab.id)}
              className={`px-3 py-1.5 rounded-xl text-[11px] font-semibold transition ${
                filter === tab.id
                  ? 'bg-rose-500 text-white shadow-sm'
                  : 'bg-white/5 text-white/60 hover:text-white'
              }`}
            >
              {tab.label}
            </button>
          ))}
        </div>
      </div>

      {statusMsg && (
        <div className="rounded-xl bg-rose-500/15 border border-rose-400/30 px-3 py-2 text-[12px] text-rose-200 flex items-center justify-between">
          <span>{statusMsg}</span>
          <button type="button" onClick={() => setStatusMsg(null)} className="text-white/60 px-1">
            ✕
          </button>
        </div>
      )}

      {showFolderPicker && (
        <PhotoBankPickerCard
          folderPath={state.photoBankFolderPath || ''}
          autoEnabled={state.photoBankAutoEnabled ?? true}
          minSec={state.photoBankMinSec ?? 15}
          maxSec={state.photoBankMaxSec ?? 90}
          photoCount={state.photoBankCount ?? 0}
          videoCount={state.photoBankVideoCount ?? 0}
          hasStorageAccess={true}
          onRequestStorageAccess={() => void SentinelNative.requestStorageManagePermission()}
          folderOnly={true}
          onChange={async (cfg) => {
            const next = await SentinelNative.updateCoachPhotoBank({ folderPath: cfg.folderPath });
            onStateChange(next);
            setShowFolderPicker(false);
            void loadGallery(0, false, filter);
          }}
        />
      )}

      {/* Grid */}
      {!state.photoBankFolderPath ? (
        <div className="rounded-2xl bg-white/[0.03] border border-dashed border-white/15 p-6 text-center space-y-2">
          <p className="text-[13px] font-semibold text-white/85">Choisis le dossier de photos & vidéos</p>
          <p className="text-[11px] text-white/50">
            Inclus sous-dossiers et dossiers masqués (.hidden). {state.coachName} pourra t’y piocher ses photos en chat ou en écran imposé.
          </p>
        </div>
      ) : items.length === 0 && !loading ? (
        <div className="rounded-2xl bg-white/[0.03] border border-white/10 p-6 text-center text-[12px] text-white/55">
          Aucun média dans ce filtre pour le moment.
        </div>
      ) : (
        <>
          <div className="grid grid-cols-3 gap-1.5">
            {items.map((item) => (
              <button
                key={item.path}
                type="button"
                onClick={() => {
                  setCaption('');
                  setSelectedPresetSec(0);
                  setCustomVal('');
                  setSheetTarget({ mode: item.isVideo ? 'video' : 'photo', item });
                }}
                className="relative aspect-[3/4] rounded-xl overflow-hidden bg-white/5 border border-white/10 active:scale-95 transition"
              >
                {item.thumbDataUrl ? (
                  <img src={item.thumbDataUrl} alt={item.name} className="w-full h-full object-cover" loading="lazy" />
                ) : (
                  <div className="w-full h-full flex items-center justify-center text-white/30 text-xs">
                    {item.isVideo ? '🎬' : '🖼'}
                  </div>
                )}
                {item.isVideo && (
                  <div className="absolute inset-x-0 bottom-0 bg-gradient-to-t from-black/80 via-black/30 to-transparent px-1.5 py-1 flex items-center justify-between text-[10px] text-white font-semibold">
                    <span className="inline-flex items-center gap-0.5">
                      <Play className="w-2.5 h-2.5 fill-white" /> Vidéo
                    </span>
                    {item.durationSec > 0 && <span>{formatVideoDur(item.durationSec)}</span>}
                  </div>
                )}
              </button>
            ))}
          </div>

          {hasMore && (
            <button
              type="button"
              disabled={loading}
              onClick={() => void loadGallery(items.length, true, filter)}
              className="w-full py-2.5 rounded-xl bg-white/10 text-white text-[12px] font-semibold"
            >
              {loading ? 'Chargement…' : `Charger plus (${items.length}/${totalCount})`}
            </button>
          )}
        </>
      )}

      {/* Unlimited / Custom Overlay Duration Sheet */}
      {sheetTarget && (
        <div className="fixed inset-0 z-50 bg-black/75 backdrop-blur-sm flex items-end justify-center p-3">
          <div className="w-full max-w-md rounded-3xl bg-[#14141d] border border-white/15 p-4 space-y-3.5 shadow-2xl max-h-[88vh] overflow-y-auto">
            <div className="flex items-center justify-between">
              <div className="min-w-0">
                <h3 className="text-[15px] font-bold text-white flex items-center gap-1.5">
                  <Tv className="w-4 h-4 text-rose-400" />
                  {sheetTarget.mode === 'slideshow'
                    ? 'Diaporama en écran imposé'
                    : sheetTarget.mode === 'video'
                      ? 'Vidéo en écran imposé'
                      : 'Photo en écran imposé'}
                </h3>
                {sheetTarget.item && <p className="text-[11px] text-white/50 truncate">{sheetTarget.item.name}</p>}
              </div>
              <button
                type="button"
                onClick={() => setSheetTarget(null)}
                className="p-1.5 rounded-full bg-white/10 text-white/75"
              >
                <X className="w-4 h-4" />
              </button>
            </div>

            {sheetTarget.item?.thumbDataUrl && (
              <div className="h-36 rounded-2xl overflow-hidden bg-black/40 border border-white/10">
                <img src={sheetTarget.item.thumbDataUrl} alt="" className="w-full h-full object-contain" />
              </div>
            )}

            {/* Presets */}
            <div className="space-y-1.5">
              <div className="text-[11px] font-semibold text-white/70 flex items-center gap-1.5">
                <Timer className="w-3.5 h-3.5 text-rose-400" />
                Durée sur l’écran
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
                      className={`py-2 px-1 rounded-xl text-[11px] font-bold border transition ${
                        active
                          ? 'bg-rose-500 text-white border-rose-400 shadow'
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
            </div>

            {/* Custom Duration */}
            <div className="flex items-center gap-2">
              <input
                type="number"
                min={1}
                placeholder="Durée perso…"
                value={customVal}
                onChange={(e) => setCustomVal(e.target.value)}
                className="flex-1 rounded-xl bg-white/5 border border-white/15 px-3 py-2 text-[12px] text-white outline-none"
              />
              <select
                value={customUnit}
                onChange={(e) => setCustomUnit(e.target.value as 'sec' | 'min' | 'hour')}
                className="rounded-xl bg-white/10 border border-white/15 px-2.5 py-2 text-[12px] text-white outline-none"
              >
                <option value="sec" className="bg-[#14141d]">secondes</option>
                <option value="min" className="bg-[#14141d]">minutes</option>
                <option value="hour" className="bg-[#14141d]">heures</option>
              </select>
            </div>

            {sheetTarget.mode === 'video' && (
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

            {sheetTarget.mode === 'slideshow' && (
              <div className="flex items-center justify-between gap-3 rounded-xl bg-white/5 border border-white/10 px-3 py-2">
                <span className="text-[12px] text-white/80">Changer de photo toutes les</span>
                <div className="flex items-center gap-1.5">
                  {[8, 15, 30, 60].map((s) => (
                    <button
                      key={s}
                      type="button"
                      onClick={() => setSlideIntervalSec(s)}
                      className={`px-2 py-1 rounded-lg text-[11px] font-bold ${
                        slideIntervalSec === s ? 'bg-rose-500 text-white' : 'bg-white/10 text-white/65'
                      }`}
                    >
                      {s}s
                    </button>
                  ))}
                </div>
              </div>
            )}

            <input
              type="text"
              placeholder={`Petit mot de ${state.coachName} affiché en bas (optionnel)…`}
              value={caption}
              onChange={(e) => setCaption(e.target.value)}
              className="w-full rounded-xl bg-white/5 border border-white/15 px-3 py-2 text-[12px] text-white outline-none"
            />

            <button
              type="button"
              disabled={launching}
              onClick={() => void handleLaunchOverlay()}
              className="w-full py-3 rounded-2xl bg-gradient-to-r from-rose-500 to-fuchsia-600 text-white font-bold text-[13px] shadow-lg active:scale-[0.98]"
            >
              {launching
                ? 'Lancement…'
                : effectiveDurationSec() <= 0
                  ? '📺 Afficher en écran imposé (♾️ Sans limite)'
                  : '📺 Afficher en écran imposé'}
            </button>
          </div>
        </div>
      )}
    </div>
  );
};
