import React, { useCallback, useEffect, useState } from 'react';
import {
  CheckSquare,
  Film,
  FolderOpen,
  Image as ImageIcon,
  Pencil,
  Play,
  Plus,
  Shuffle,
  Sparkles,
  Square,
  Timer,
  Trash2,
  Tv,
  Volume2,
  VolumeX,
  X,
} from 'lucide-react';
import { SentinelNative } from '../../native/sentinelPlugin';
import type { CoachState, GalleryMediaItem, GirlfriendSlideshowItem } from '../../types/coach';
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
  const [subTab, setSubTab] = useState<'medias' | 'diapos'>('medias');
  const [filter, setFilter] = useState<'all' | 'photo' | 'video'>('all');
  const [items, setItems] = useState<GalleryMediaItem[]>([]);
  const [totalCount, setTotalCount] = useState(0);
  const [photoCount, setPhotoCount] = useState(state.photoBankCount ?? 0);
  const [videoCount, setVideoCount] = useState(state.photoBankVideoCount ?? 0);
  const [hasMore, setHasMore] = useState(false);
  const [loading, setLoading] = useState(false);
  const [showFolderPicker, setShowFolderPicker] = useState(!state.photoBankFolderPath);
  const [statusMsg, setStatusMsg] = useState<string | null>(null);

  // Multi-select mode for custom Diapos
  const [selectMode, setSelectMode] = useState(false);
  const [selectedPaths, setSelectedPaths] = useState<string[]>([]);

  // Single Media / Quick Slideshow Overlay Sheet
  const [sheetTarget, setSheetTarget] = useState<{
    mode: 'photo' | 'video' | 'slideshow';
    item?: GalleryMediaItem;
  } | null>(null);
  const [selectedPresetSec, setSelectedPresetSec] = useState<number>(0);
  const [customVal, setCustomVal] = useState<string>('');
  const [customUnit, setCustomUnit] = useState<'sec' | 'min' | 'hour'>('min');
  const [withAudio, setWithAudio] = useState(true);
  const [caption, setCaption] = useState('');
  const [launching, setLaunching] = useState(false);

  // Custom Diapo Builder Modal
  const [diapoModalOpen, setDiapoModalOpen] = useState(false);
  const [editDiapoId, setEditDiapoId] = useState<string | undefined>(undefined);
  const [diapoName, setDiapoName] = useState('Mon Diapo');
  const [diapoSource, setDiapoSource] = useState<'folder' | 'selection'>('folder');
  const [diapoFolderPath, setDiapoFolderPath] = useState('');
  const [diapoSelectionPaths, setDiapoSelectionPaths] = useState<string[]>([]);
  const [diapoIntervalSec, setDiapoIntervalSec] = useState(12);
  const [diapoDurPreset, setDiapoDurPreset] = useState(0);
  const [diapoCustomDurVal, setDiapoCustomDurVal] = useState('');
  const [diapoCustomDurUnit, setDiapoCustomDurUnit] = useState<'sec' | 'min' | 'hour'>('min');
  const [diapoShuffle, setDiapoShuffle] = useState(true);
  const [diapoIncludeVideos, setDiapoIncludeVideos] = useState(true);
  const [diapoWithAudio, setDiapoWithAudio] = useState(true);
  const [diapoCaptionsText, setDiapoCaptionsText] = useState('');
  const [diapoAutoCaptions, setDiapoAutoCaptions] = useState(true);
  const [savingDiapo, setSavingDiapo] = useState(false);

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

  const effectiveDurationSec = (preset: number, cVal: string, cUnit: 'sec' | 'min' | 'hour'): number => {
    const parsed = parseInt(cVal.trim(), 10);
    if (!Number.isNaN(parsed) && parsed > 0) {
      if (cUnit === 'hour') return Math.min(604800, parsed * 3600);
      if (cUnit === 'min') return Math.min(604800, parsed * 60);
      return Math.min(604800, parsed);
    }
    return preset;
  };

  const handleLaunchOverlay = async () => {
    if (!sheetTarget) return;
    setLaunching(true);
    setStatusMsg(null);
    try {
      const dur = effectiveDurationSec(selectedPresetSec, customVal, customUnit);
      const res = await SentinelNative.launchMediaOverlay({
        filePath: sheetTarget.item?.path,
        mediaType: sheetTarget.mode,
        durationSec: dur,
        withAudio,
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

  const openNewDiapoBuilder = (prefilledSelection?: string[]) => {
    setEditDiapoId(undefined);
    setDiapoName('');
    if (prefilledSelection && prefilledSelection.length > 0) {
      setDiapoSource('selection');
      setDiapoSelectionPaths(prefilledSelection);
      setDiapoFolderPath(state.photoBankFolderPath || '');
    } else {
      setDiapoSource('folder');
      setDiapoSelectionPaths([]);
      setDiapoFolderPath(state.photoBankFolderPath || '');
    }
    setDiapoIntervalSec(12);
    setDiapoDurPreset(0);
    setDiapoCustomDurVal('');
    setDiapoShuffle(true);
    setDiapoIncludeVideos(true);
    setDiapoWithAudio(true);
    setDiapoCaptionsText('');
    setDiapoAutoCaptions(true);
    setDiapoModalOpen(true);
  };

  const openEditDiapo = (d: GirlfriendSlideshowItem) => {
    setEditDiapoId(d.id);
    setDiapoName(d.name);
    setDiapoSource(d.sourceMode);
    setDiapoFolderPath(d.folderPath || state.photoBankFolderPath || '');
    setDiapoSelectionPaths(d.mediaPaths || []);
    setDiapoIntervalSec(d.slideIntervalSec);
    setDiapoDurPreset(d.durationSec);
    setDiapoCustomDurVal('');
    setDiapoShuffle(d.shuffle);
    setDiapoIncludeVideos(d.includeVideos);
    setDiapoWithAudio(d.withAudio);
    setDiapoCaptionsText((d.captions || []).join('\n'));
    setDiapoAutoCaptions(d.autoCaptions);
    setDiapoModalOpen(true);
  };

  const handleSaveDiapo = async () => {
    setSavingDiapo(true);
    try {
      const dur = effectiveDurationSec(diapoDurPreset, diapoCustomDurVal, diapoCustomDurUnit);
      const captions = diapoCaptionsText
        .split('\n')
        .map((l) => l.trim())
        .filter(Boolean);
      const next = await SentinelNative.saveGirlfriendSlideshow({
        id: editDiapoId,
        name: diapoName.trim() || 'Mon Diapo',
        sourceMode: diapoSource,
        folderPath: diapoFolderPath,
        mediaPaths: diapoSelectionPaths,
        slideIntervalSec: diapoIntervalSec,
        durationSec: dur,
        shuffle: diapoShuffle,
        includeVideos: diapoIncludeVideos,
        withAudio: diapoWithAudio,
        captions,
        autoCaptions: diapoAutoCaptions,
      });
      onStateChange(next);
      setDiapoModalOpen(false);
      setSelectMode(false);
      setSelectedPaths([]);
      setSubTab('diapos');
      setStatusMsg('Diaporama enregistré ❤️');
    } catch (e: unknown) {
      setStatusMsg(e instanceof Error ? e.message : 'Erreur sauvegarde diapo.');
    } finally {
      setSavingDiapo(false);
    }
  };

  const toggleSelectItem = (path: string) => {
    setSelectedPaths((prev) =>
      prev.includes(path) ? prev.filter((p) => p !== path) : [...prev, path]
    );
  };

  const formatVideoDur = (sec: number) => {
    if (!sec || sec <= 0) return '';
    const m = Math.floor(sec / 60);
    const s = sec % 60;
    return `${m}:${String(s).padStart(2, '0')}`;
  };

  const formatDurLabel = (sec: number) => {
    if (sec <= 0) return '♾️ Sans limite';
    if (sec < 60) return `${sec}s`;
    const m = Math.round(sec / 60);
    return m >= 60 ? `${Math.round(m / 60)}h` : `${m}m`;
  };

  const slideshows = state.slideshows || [];
  const subfolders = state.subfolders || [];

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
            onClick={async () => {
              await SentinelNative.dismissMediaOverlay().catch(() => {});
              const fresh = await SentinelNative.getCoachState();
              onStateChange(fresh);
            }}
            className="px-3 py-1.5 rounded-xl bg-rose-500 text-white text-[11px] font-bold shrink-0 active:scale-95"
          >
            ✕ Fermer
          </button>
        </div>
      )}

      {/* Segmented Médias | Mes Diapos */}
      <div className="grid grid-cols-2 gap-1.5 rounded-2xl bg-white/[0.04] border border-white/10 p-1">
        <button
          type="button"
          onClick={() => setSubTab('medias')}
          className={`py-2 rounded-xl text-[12px] font-bold transition ${
            subTab === 'medias' ? 'bg-rose-500 text-white shadow' : 'text-white/65'
          }`}
        >
          🖼 Médias ({photoCount + videoCount})
        </button>
        <button
          type="button"
          onClick={() => setSubTab('diapos')}
          className={`py-2 rounded-xl text-[12px] font-bold transition ${
            subTab === 'diapos' ? 'bg-rose-500 text-white shadow' : 'text-white/65'
          }`}
        >
          🎞 Mes Diapos ({slideshows.length})
        </button>
      </div>

      {statusMsg && (
        <div className="rounded-xl bg-rose-500/15 border border-rose-400/30 px-3 py-2 text-[12px] text-rose-200 flex items-center justify-between">
          <span>{statusMsg}</span>
          <button type="button" onClick={() => setStatusMsg(null)} className="text-white/60 px-1">
            ✕
          </button>
        </div>
      )}

      {subTab === 'diapos' ? (
        <div className="space-y-3">
          <button
            type="button"
            onClick={() => openNewDiapoBuilder()}
            className="w-full py-3 rounded-2xl bg-gradient-to-r from-rose-500 to-fuchsia-600 text-white text-[13px] font-bold flex items-center justify-center gap-1.5 shadow"
          >
            <Plus className="w-4 h-4" />
            Créer un nouveau Diapo personnalisé
          </button>

          {slideshows.length === 0 ? (
            <div className="rounded-2xl bg-white/[0.03] border border-dashed border-white/15 p-6 text-center space-y-2">
              <Sparkles className="w-6 h-6 text-rose-400 mx-auto" />
              <p className="text-[13px] font-bold text-white/90">Aucun diapo personnalisé encore</p>
              <p className="text-[11px] text-white/55">
                Crée tes propres diaporamas photos + vidéos (d’un sous-dossier ou d’une sélection), avec cadence et légendes d’elle — puis lance-les ou associe-les à TikTok !
              </p>
            </div>
          ) : (
            <div className="space-y-2.5">
              {slideshows.map((d) => (
                <div
                  key={d.id}
                  className="rounded-2xl bg-white/[0.04] border border-white/10 p-3 flex items-center gap-3"
                >
                  <div className="h-16 w-14 rounded-xl overflow-hidden bg-white/10 shrink-0 flex items-center justify-center">
                    {d.coverThumb ? (
                      <img src={d.coverThumb} alt={d.name} className="w-full h-full object-cover" />
                    ) : (
                      <Film className="w-5 h-5 text-rose-300" />
                    )}
                  </div>

                  <div className="flex-1 min-w-0 space-y-1">
                    <div className="text-[13px] font-bold text-white truncate">{d.name}</div>
                    <div className="text-[11px] text-white/60 truncate">
                      {d.itemCount} média(s) · {d.slideIntervalSec}s/slide · {formatDurLabel(d.durationSec)}
                    </div>
                    <div className="flex flex-wrap gap-1 text-[10px]">
                      <span className="rounded-md bg-white/10 px-1.5 py-0.5 text-white/75">
                        {d.sourceMode === 'selection' ? 'Sélection' : 'Dossier'}
                      </span>
                      {d.includeVideos && (
                        <span className="rounded-md bg-white/10 px-1.5 py-0.5 text-white/75">🎬 Vidéos</span>
                      )}
                      {d.shuffle && (
                        <span className="rounded-md bg-white/10 px-1.5 py-0.5 text-white/75">🔀 Aléatoire</span>
                      )}
                    </div>
                  </div>

                  <div className="flex flex-col gap-1.5 shrink-0">
                    <button
                      type="button"
                      onClick={async () => {
                        try {
                          const res = await SentinelNative.launchGirlfriendSlideshow({ id: d.id });
                          if (!res.ok) setStatusMsg(res.detail || 'Lancement impossible.');
                          else {
                            const fresh = await SentinelNative.getCoachState();
                            onStateChange(fresh);
                          }
                        } catch (e: unknown) {
                          setStatusMsg(e instanceof Error ? e.message : 'Erreur.');
                        }
                      }}
                      className="px-3 py-1.5 rounded-xl bg-rose-500 text-white text-[11px] font-bold flex items-center gap-1"
                    >
                      <Play className="w-3 h-3 fill-white" />
                      Lancer
                    </button>
                    <div className="flex items-center justify-end gap-1">
                      <button
                        type="button"
                        onClick={() => openEditDiapo(d)}
                        className="p-1.5 rounded-lg bg-white/10 text-white/75"
                      >
                        <Pencil className="w-3.5 h-3.5" />
                      </button>
                      <button
                        type="button"
                        onClick={async () => {
                          const next = await SentinelNative.deleteGirlfriendSlideshow({ id: d.id });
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
      ) : (
        <>
          {/* Header + Folder Toggle + Selection Mode */}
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
                <button
                  type="button"
                  onClick={() => {
                    setSelectMode((v) => !v);
                    setSelectedPaths([]);
                  }}
                  className={`px-2.5 py-1.5 rounded-xl text-[11px] font-semibold flex items-center gap-1 ${
                    selectMode ? 'bg-rose-500 text-white' : 'bg-white/10 text-white/85'
                  }`}
                >
                  <CheckSquare className="w-3.5 h-3.5" />
                  Diapo
                </button>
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

            {selectMode && (
              <div className="rounded-xl bg-rose-500/15 border border-rose-400/30 px-3 py-2 flex items-center justify-between gap-2">
                <span className="text-[11px] font-semibold text-rose-100">
                  {selectedPaths.length} média(s) sélectionné(s)
                </span>
                <button
                  type="button"
                  disabled={selectedPaths.length === 0}
                  onClick={() => openNewDiapoBuilder(selectedPaths)}
                  className="px-3 py-1 rounded-lg bg-rose-500 text-white text-[11px] font-bold disabled:opacity-40"
                >
                  Créer Diapo ({selectedPaths.length})
                </button>
              </div>
            )}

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
                {items.map((item) => {
                  const isSel = selectedPaths.includes(item.path);
                  return (
                    <button
                      key={item.path}
                      type="button"
                      onClick={() => {
                        if (selectMode) {
                          toggleSelectItem(item.path);
                        } else {
                          setCaption('');
                          setSelectedPresetSec(0);
                          setCustomVal('');
                          setSheetTarget({ mode: item.isVideo ? 'video' : 'photo', item });
                        }
                      }}
                      className={`relative aspect-[3/4] rounded-xl overflow-hidden bg-white/5 border transition ${
                        isSel ? 'border-2 border-rose-400 scale-[0.97]' : 'border-white/10 active:scale-95'
                      }`}
                    >
                      {item.thumbDataUrl ? (
                        <img src={item.thumbDataUrl} alt={item.name} className="w-full h-full object-cover" loading="lazy" />
                      ) : (
                        <div className="w-full h-full flex items-center justify-center text-white/30 text-xs">
                          {item.isVideo ? '🎬' : '🖼'}
                        </div>
                      )}
                      {selectMode && (
                        <span className="absolute top-1.5 right-1.5 rounded-full bg-black/70 p-1 text-white">
                          {isSel ? (
                            <CheckSquare className="w-4 h-4 text-rose-400" />
                          ) : (
                            <Square className="w-4 h-4 text-white/60" />
                          )}
                        </span>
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
                  );
                })}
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
        </>
      )}

      {/* Custom Diapo Builder Modal */}
      {diapoModalOpen && (
        <div className="fixed inset-0 z-50 bg-black/80 backdrop-blur-sm flex items-end justify-center p-3">
          <div className="w-full max-w-md rounded-3xl bg-[#14141d] border border-white/15 p-4 space-y-3 shadow-2xl max-h-[90vh] overflow-y-auto">
            <div className="flex items-center justify-between">
              <h3 className="text-[15px] font-bold text-white flex items-center gap-1.5">
                <Film className="w-4 h-4 text-rose-400" />
                {editDiapoId ? 'Modifier le Diapo' : 'Nouveau Diapo personnalisé'}
              </h3>
              <button type="button" onClick={() => setDiapoModalOpen(false)} className="p-1.5 rounded-full bg-white/10 text-white/75">
                <X className="w-4 h-4" />
              </button>
            </div>

            <input
              type="text"
              placeholder="Nom du diapo (ex. Vacances, Soirée, Best-of…)"
              value={diapoName}
              onChange={(e) => setDiapoName(e.target.value)}
              className="w-full rounded-xl bg-white/5 border border-white/15 px-3 py-2 text-[13px] text-white outline-none"
            />

            {/* Source Selector */}
            <div className="grid grid-cols-2 gap-1.5">
              <button
                type="button"
                onClick={() => setDiapoSource('folder')}
                className={`py-2 rounded-xl text-[11px] font-bold border ${
                  diapoSource === 'folder' ? 'bg-rose-500 text-white border-rose-400' : 'bg-white/5 text-white/65 border-white/10'
                }`}
              >
                📁 Dossier / Sous-dossier
              </button>
              <button
                type="button"
                onClick={() => setDiapoSource('selection')}
                className={`py-2 rounded-xl text-[11px] font-bold border ${
                  diapoSource === 'selection' ? 'bg-rose-500 text-white border-rose-400' : 'bg-white/5 text-white/65 border-white/10'
                }`}
              >
                ✓ Sélection ({diapoSelectionPaths.length})
              </button>
            </div>

            {diapoSource === 'folder' && (
              <select
                value={diapoFolderPath}
                onChange={(e) => setDiapoFolderPath(e.target.value)}
                className="w-full rounded-xl bg-white/5 border border-white/15 px-3 py-2 text-[12px] text-white outline-none"
              >
                <option value={state.photoBankFolderPath || ''} className="bg-[#14141d]">
                  Toute la galerie ({photoCount} photos, {videoCount} vidéos)
                </option>
                {subfolders.map((sf) => (
                  <option key={sf.path} value={sf.path} className="bg-[#14141d]">
                    Sous-dossier : {sf.name}
                  </option>
                ))}
              </select>
            )}

            {/* Slide Interval */}
            <div className="space-y-1">
              <span className="text-[11px] text-white/65">Vitesse par slide</span>
              <div className="grid grid-cols-5 gap-1">
                {[5, 8, 12, 20, 45].map((s) => (
                  <button
                    key={s}
                    type="button"
                    onClick={() => setDiapoIntervalSec(s)}
                    className={`py-1.5 rounded-lg text-[11px] font-bold border ${
                      diapoIntervalSec === s ? 'bg-rose-500 text-white border-rose-400' : 'bg-white/5 text-white/65 border-white/10'
                    }`}
                  >
                    {s}s
                  </button>
                ))}
              </div>
            </div>

            {/* Total Duration */}
            <div className="space-y-1.5">
              <span className="text-[11px] text-white/65 flex items-center gap-1">
                <Timer className="w-3.5 h-3.5 text-rose-400" /> Durée totale d’affichage
              </span>
              <div className="grid grid-cols-4 gap-1.5">
                {DURATION_PRESETS.map((p) => {
                  const active = !diapoCustomDurVal.trim() && diapoDurPreset === p.sec;
                  return (
                    <button
                      key={p.label}
                      type="button"
                      onClick={() => {
                        setDiapoDurPreset(p.sec);
                        setDiapoCustomDurVal('');
                      }}
                      className={`py-1.5 rounded-xl text-[10px] font-bold border ${
                        active ? 'bg-rose-500 text-white border-rose-400' : 'bg-white/5 text-white/70 border-white/10'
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
                  placeholder="Durée perso…"
                  value={diapoCustomDurVal}
                  onChange={(e) => setDiapoCustomDurVal(e.target.value)}
                  className="flex-1 rounded-xl bg-white/5 border border-white/15 px-3 py-1.5 text-[12px] text-white outline-none"
                />
                <select
                  value={diapoCustomDurUnit}
                  onChange={(e) => setDiapoCustomDurUnit(e.target.value as 'sec' | 'min' | 'hour')}
                  className="rounded-xl bg-white/10 border border-white/15 px-2.5 py-1.5 text-[12px] text-white outline-none"
                >
                  <option value="sec" className="bg-[#14141d]">sec</option>
                  <option value="min" className="bg-[#14141d]">min</option>
                  <option value="hour" className="bg-[#14141d]">heures</option>
                </select>
              </div>
            </div>

            {/* Toggles */}
            <div className="grid grid-cols-3 gap-1.5">
              <button
                type="button"
                onClick={() => setDiapoShuffle((v) => !v)}
                className={`py-2 px-1.5 rounded-xl text-[11px] font-semibold border flex items-center justify-center gap-1 ${
                  diapoShuffle ? 'bg-rose-500/20 border-rose-400 text-white' : 'bg-white/5 border-white/10 text-white/55'
                }`}
              >
                <Shuffle className="w-3 h-3" />
                Aléatoire
              </button>
              <button
                type="button"
                onClick={() => setDiapoIncludeVideos((v) => !v)}
                className={`py-2 px-1.5 rounded-xl text-[11px] font-semibold border ${
                  diapoIncludeVideos ? 'bg-rose-500/20 border-rose-400 text-white' : 'bg-white/5 border-white/10 text-white/55'
                }`}
              >
                🎬 Vidéos
              </button>
              <button
                type="button"
                onClick={() => setDiapoWithAudio((v) => !v)}
                className={`py-2 px-1.5 rounded-xl text-[11px] font-semibold border ${
                  diapoWithAudio ? 'bg-rose-500/20 border-rose-400 text-white' : 'bg-white/5 border-white/10 text-white/55'
                }`}
              >
                🔊 Son
              </button>
            </div>

            <textarea
              rows={2}
              placeholder="Petits mots rotatifs (1 par ligne, optionnel)…"
              value={diapoCaptionsText}
              onChange={(e) => setDiapoCaptionsText(e.target.value)}
              className="w-full rounded-xl bg-white/5 border border-white/15 px-3 py-2 text-[12px] text-white outline-none"
            />

            <button
              type="button"
              onClick={() => setDiapoAutoCaptions((v) => !v)}
              className="w-full rounded-xl bg-white/5 border border-white/10 px-3 py-2 flex items-center justify-between text-[11px] text-white/80"
            >
              <span>Phrases tendres automatiques si vide</span>
              <span className="font-bold text-rose-300">{diapoAutoCaptions ? 'OUI' : 'NON'}</span>
            </button>

            <button
              type="button"
              disabled={savingDiapo}
              onClick={() => void handleSaveDiapo()}
              className="w-full py-3 rounded-2xl bg-gradient-to-r from-rose-500 to-fuchsia-600 text-white font-bold text-[13px]"
            >
              {savingDiapo ? 'Enregistrement…' : 'Enregistrer ce Diapo ❤️'}
            </button>
          </div>
        </div>
      )}

      {/* Unlimited / Custom Overlay Duration Sheet */}
      {sheetTarget && (
        <div className="fixed inset-0 z-50 bg-black/75 backdrop-blur-sm flex items-end justify-center p-3">
          <div className="w-full max-w-md rounded-3xl bg-[#14141d] border border-white/15 p-4 space-y-3.5 shadow-2xl max-h-[88vh] overflow-y-auto">
            <div className="flex items-center justify-between">
              <div className="min-w-0">
                <h3 className="text-[15px] font-bold text-white flex items-center gap-1.5">
                  <Tv className="w-4 h-4 text-rose-400" />
                  {sheetTarget.mode === 'video' ? 'Vidéo en écran imposé' : 'Photo en écran imposé'}
                </h3>
                {sheetTarget.item && <p className="text-[11px] text-white/50 truncate">{sheetTarget.item.name}</p>}
              </div>
              <button type="button" onClick={() => setSheetTarget(null)} className="p-1.5 rounded-full bg-white/10 text-white/75">
                <X className="w-4 h-4" />
              </button>
            </div>

            {sheetTarget.item?.thumbDataUrl && (
              <div className="h-36 rounded-2xl overflow-hidden bg-black/40 border border-white/10">
                <img src={sheetTarget.item.thumbDataUrl} alt="" className="w-full h-full object-contain" />
              </div>
            )}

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
                : effectiveDurationSec(selectedPresetSec, customVal, customUnit) <= 0
                  ? '📺 Afficher en écran imposé (♾️ Sans limite)'
                  : '📺 Afficher en écran imposé'}
            </button>
          </div>
        </div>
      )}
    </div>
  );
};
