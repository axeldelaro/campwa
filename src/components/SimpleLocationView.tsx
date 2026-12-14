import React, { useEffect, useRef, useState } from 'react';
import L from 'leaflet';
import 'leaflet/dist/leaflet.css';
import {
  Check,
  Copy,
  ExternalLink,
  Layers,
  MapPin,
  Navigation,
  Plus,
  RefreshCw,
  Route,
  Shield,
  Trash2,
} from 'lucide-react';
import type {
  GeofenceZoneItem,
  LocationHistoryBundle,
  SharedLocationData,
} from '../types/sentinel';

interface SimpleLocationViewProps {
  location: SharedLocationData | null;
  loading: boolean;
  error: string | null;
  canViewLocation: boolean;
  canManageGeofences?: boolean;
  history?: LocationHistoryBundle | null;
  historyLoading?: boolean;
  geofences?: GeofenceZoneItem[];
  onPingLocation: () => Promise<void>;
  onFetchHistory?: (fromTs: number, toTs: number) => Promise<void>;
  onClearHistory?: () => Promise<void>;
  onSaveGeofence?: (opts: {
    id?: string;
    name: string;
    latitude: number;
    longitude: number;
    radiusMeters: number;
  }) => Promise<void>;
  onDeleteGeofence?: (id: string) => Promise<void>;
}

type LocationSubMode = 'live' | 'history' | 'zones';
type HistoryRangeKey = 'today' | '24h' | '7d';

function getRangeBounds(key: HistoryRangeKey): { fromTs: number; toTs: number } {
  const now = Date.now();
  if (key === 'today') {
    const start = new Date(now);
    start.setHours(0, 0, 0, 0);
    return { fromTs: start.getTime(), toTs: now };
  }
  if (key === '7d') {
    return { fromTs: now - 7 * 24 * 3600 * 1000, toTs: now };
  }
  return { fromTs: now - 24 * 3600 * 1000, toTs: now };
}

export const SimpleLocationView: React.FC<SimpleLocationViewProps> = ({
  location,
  loading,
  error,
  canViewLocation,
  canManageGeofences = true,
  history = null,
  historyLoading = false,
  geofences = [],
  onPingLocation,
  onFetchHistory,
  onClearHistory,
  onSaveGeofence,
  onDeleteGeofence,
}) => {
  const mapElRef = useRef<HTMLDivElement | null>(null);
  const mapRef = useRef<L.Map | null>(null);
  const tileRef = useRef<L.TileLayer | null>(null);
  const overlayGroupRef = useRef<L.LayerGroup | null>(null);

  const [mode, setMode] = useState<LocationSubMode>('live');
  const [satellite, setSatellite] = useState(false);
  const [rangeKey, setRangeKey] = useState<HistoryRangeKey>('today');
  const [copiedCoords, setCopiedCoords] = useState(false);

  // Geofence creator state
  const [zoneName, setZoneName] = useState('');
  const [zoneRadius, setZoneRadius] = useState(150);
  const [pickedCoords, setPickedCoords] = useState<{ lat: number; lng: number } | null>(null);

  useEffect(() => {
    if (!mapElRef.current || mapRef.current) return;
    const map = L.map(mapElRef.current, {
      zoomControl: false,
      attributionControl: false,
    }).setView([46.603354, 1.888334], 5);

    const tile = L.tileLayer('https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png', {
      maxZoom: 19,
    }).addTo(map);

    const group = L.layerGroup().addTo(map);

    map.on('click', (ev: L.LeafletMouseEvent) => {
      setPickedCoords({
        lat: Number(ev.latlng.lat.toFixed(6)),
        lng: Number(ev.latlng.lng.toFixed(6)),
      });
    });

    mapRef.current = map;
    tileRef.current = tile;
    overlayGroupRef.current = group;

    return () => {
      map.remove();
      mapRef.current = null;
      tileRef.current = null;
      overlayGroupRef.current = null;
    };
  }, []);

  useEffect(() => {
    const map = mapRef.current;
    if (!map) return;
    if (tileRef.current) {
      map.removeLayer(tileRef.current);
    }
    tileRef.current = L.tileLayer(
      satellite
        ? 'https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}'
        : 'https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png',
      { maxZoom: 19 }
    ).addTo(map);
  }, [satellite]);

  // Render live marker, history trail, geofence circles & picked zone pin cleanly
  useEffect(() => {
    const map = mapRef.current;
    const group = overlayGroupRef.current;
    if (!map || !group) return;

    group.clearLayers();
    const boundsPoints: L.LatLngExpression[] = [];

    // 1. Geofence safe zones (visible across modes for spatial awareness)
    for (const z of geofences) {
      const center: [number, number] = [z.latitude, z.longitude];
      const color = z.inside === true ? '#10b981' : z.inside === false ? '#f59e0b' : '#2563eb';
      L.circle(center, {
        radius: Math.max(50, z.radiusMeters),
        color,
        fillColor: color,
        fillOpacity: 0.12,
        weight: 1.8,
        dashArray: z.inside === true ? undefined : '5, 5',
      })
        .bindTooltip(`${z.name} (${z.radiusMeters} m)`, { direction: 'top' })
        .addTo(group);

      if (mode === 'zones') {
        boundsPoints.push(center);
      }
    }

    // 2. Picked draft zone preview when in 'zones' mode
    if (mode === 'zones') {
      const anchor =
        pickedCoords ??
        (location ? { lat: location.latitude, lng: location.longitude } : null);
      if (anchor) {
        L.circle([anchor.lat, anchor.lng], {
          radius: zoneRadius,
          color: '#2563eb',
          fillColor: '#3b82f6',
          fillOpacity: 0.1,
          weight: 1.5,
        }).addTo(group);
        L.circleMarker([anchor.lat, anchor.lng], {
          radius: 6,
          color: '#ffffff',
          weight: 2,
          fillColor: '#2563eb',
          fillOpacity: 1,
        }).addTo(group);
        boundsPoints.push([anchor.lat, anchor.lng]);
      }
    }

    // 3. Offline GPS Trail polyline & dwell stops when in 'history' mode
    if (mode === 'history' && history && history.points.length > 0) {
      const latLngs: [number, number][] = history.points.map((pt) => [pt.latitude, pt.longitude]);
      L.polyline(latLngs, {
        color: '#2563eb',
        weight: 3.5,
        opacity: 0.85,
      }).addTo(group);

      // Start marker (slate) & Latest marker (blue) + significant dwell stops (> 5 min)
      const first = history.points[0];
      const last = history.points[history.points.length - 1];
      L.circleMarker([first.latitude, first.longitude], {
        radius: 6,
        color: '#ffffff',
        weight: 2,
        fillColor: '#64748b',
        fillOpacity: 1,
      })
        .bindTooltip(
          `Départ · ${new Date(first.timestamp).toLocaleTimeString('fr-FR', {
            hour: '2-digit',
            minute: '2-digit',
          })}`
        )
        .addTo(group);

      for (const pt of history.points) {
        if (pt.dwellSeconds >= 300) {
          const dwellMin = Math.round(pt.dwellSeconds / 60);
          L.circleMarker([pt.latitude, pt.longitude], {
            radius: 5.5,
            color: '#ffffff',
            weight: 2,
            fillColor: '#f59e0b',
            fillOpacity: 0.95,
          })
            .bindTooltip(
              `Arrêt ~${dwellMin} min · ${new Date(pt.timestamp).toLocaleTimeString('fr-FR', {
                hour: '2-digit',
                minute: '2-digit',
              })}`
            )
            .addTo(group);
        }
      }

      L.circleMarker([last.latitude, last.longitude], {
        radius: 8,
        color: '#ffffff',
        weight: 3,
        fillColor: '#2563eb',
        fillOpacity: 1,
      })
        .bindTooltip(
          `Dernier point · ${new Date(last.timestamp).toLocaleTimeString('fr-FR', {
            hour: '2-digit',
            minute: '2-digit',
          })}`
        )
        .addTo(group);

      latLngs.forEach((ll) => boundsPoints.push(ll));
    }

    // 4. Live GPS fix marker
    if (location) {
      const latLng: [number, number] = [location.latitude, location.longitude];
      if (mode === 'live') {
        L.circle(latLng, {
          radius: Math.max(12, Math.min(250, location.accuracyMeters || 25)),
          color: '#2563eb',
          fillColor: '#3b82f6',
          fillOpacity: 0.14,
          weight: 1.5,
        }).addTo(group);
      }
      L.circleMarker(latLng, {
        radius: mode === 'live' ? 9 : 7,
        color: '#ffffff',
        weight: 3,
        fillColor: '#2563eb',
        fillOpacity: 1,
      }).addTo(group);

      if (mode === 'live') {
        map.setView(latLng, 16, { animate: true });
      } else if (boundsPoints.length === 0) {
        boundsPoints.push(latLng);
      }
    }

    if (mode !== 'live' && boundsPoints.length > 0) {
      if (boundsPoints.length === 1) {
        map.setView(boundsPoints[0], 15, { animate: true });
      } else {
        map.fitBounds(L.latLngBounds(boundsPoints), { padding: [28, 28], maxZoom: 16 });
      }
    }

    window.setTimeout(() => map.invalidateSize(), 100);
  }, [location, history, geofences, mode, pickedCoords, zoneRadius]);

  const handleSelectMode = (next: LocationSubMode) => {
    setMode(next);
    if (next === 'history' && onFetchHistory && !history && !historyLoading && canViewLocation) {
      const { fromTs, toTs } = getRangeBounds(rangeKey);
      void onFetchHistory(fromTs, toTs);
    }
  };

  const handleSelectRange = (nextRange: HistoryRangeKey) => {
    setRangeKey(nextRange);
    if (onFetchHistory && canViewLocation) {
      const { fromTs, toTs } = getRangeBounds(nextRange);
      void onFetchHistory(fromTs, toTs);
    }
  };

  const handleCopyCoords = () => {
    if (!location) return;
    try {
      void navigator.clipboard?.writeText(
        `${location.latitude.toFixed(6)}, ${location.longitude.toFixed(6)}`
      );
      setCopiedCoords(true);
      window.setTimeout(() => setCopiedCoords(false), 1500);
    } catch {
      // Ignore
    }
  };

  const handleCreateZone = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!onSaveGeofence) return;
    const anchor =
      pickedCoords ?? (location ? { lat: location.latitude, lng: location.longitude } : null);
    if (!anchor) return;
    const cleanName = zoneName.trim() || 'Zone de sécurité';
    await onSaveGeofence({
      name: cleanName,
      latitude: anchor.lat,
      longitude: anchor.lng,
      radiusMeters: zoneRadius,
    });
    setZoneName('');
    setPickedCoords(null);
  };

  const distKm = ((history?.totalDistanceMeters ?? 0) / 1000).toFixed(1);
  const effectiveAnchor =
    pickedCoords ?? (location ? { lat: location.latitude, lng: location.longitude } : null);

  return (
    <div className="space-y-3.5">
      {/* Sub-mode Selector + Header Action */}
      <div className="sc-card space-y-3.5 p-4">
        {onFetchHistory || onSaveGeofence ? (
          <div className="sc-segment grid-cols-3">
            <button
              type="button"
              onClick={() => handleSelectMode('live')}
              className={`inline-flex items-center justify-center gap-1.5 rounded-lg py-2 text-xs font-semibold transition ${
                mode === 'live'
                  ? 'bg-white text-gray-900 shadow-sm dark:bg-[#232a38] dark:text-white'
                  : 'text-gray-500 dark:text-gray-400'
              }`}
            >
              <MapPin className="h-3.5 w-3.5" />
              <span>En direct</span>
            </button>
            <button
              type="button"
              onClick={() => handleSelectMode('history')}
              className={`inline-flex items-center justify-center gap-1.5 rounded-lg py-2 text-xs font-semibold transition ${
                mode === 'history'
                  ? 'bg-white text-gray-900 shadow-sm dark:bg-[#232a38] dark:text-white'
                  : 'text-gray-500 dark:text-gray-400'
              }`}
            >
              <Route className="h-3.5 w-3.5" />
              <span>Trajets</span>
            </button>
            <button
              type="button"
              onClick={() => handleSelectMode('zones')}
              className={`inline-flex items-center justify-center gap-1.5 rounded-lg py-2 text-xs font-semibold transition ${
                mode === 'zones'
                  ? 'bg-white text-gray-900 shadow-sm dark:bg-[#232a38] dark:text-white'
                  : 'text-gray-500 dark:text-gray-400'
              }`}
            >
              <Shield className="h-3.5 w-3.5" />
              <span>Zones{geofences.length > 0 ? ` (${geofences.length})` : ''}</span>
            </button>
          </div>
        ) : null}

        {mode === 'live' && (
          <div className="flex flex-wrap items-center justify-between gap-3">
            <div className="flex items-center gap-2.5">
              <div className="flex h-10 w-10 shrink-0 items-center justify-center rounded-xl bg-blue-50 text-blue-600 dark:bg-blue-500/15 dark:text-blue-400">
                <MapPin className="h-5 w-5" />
              </div>
              <div>
                <h2 className="text-sm font-semibold text-gray-900 dark:text-white">
                  Position GPS en direct
                </h2>
                <p className="sc-tabular text-xs text-gray-500 dark:text-gray-400">
                  {location
                    ? `Relevée à ${new Date(location.timestamp).toLocaleTimeString('fr-FR', {
                        hour: '2-digit',
                        minute: '2-digit',
                        second: '2-digit',
                      })} · ±${Math.round(location.accuracyMeters)} m${
                        typeof location.speedKmh === 'number' && location.speedKmh >= 2
                          ? ` · ${Math.round(location.speedKmh)} km/h`
                          : ''
                      }`
                    : 'Appuyez sur Ping GPS pour localiser l’appareil'}
                </p>
              </div>
            </div>

            <button
              type="button"
              disabled={loading || !canViewLocation}
              onClick={() => void onPingLocation()}
              className="inline-flex w-full items-center justify-center gap-2 rounded-xl bg-blue-600 px-4 py-2.5 text-xs font-semibold text-white sc-solid-white transition hover:bg-blue-700 disabled:opacity-45 sm:w-auto"
            >
              {loading ? (
                <RefreshCw className="h-4 w-4 animate-spin" />
              ) : (
                <Navigation className="h-4 w-4" />
              )}
              <span>{loading ? 'Ping GPS en cours…' : 'Envoyer un Ping GPS'}</span>
            </button>
          </div>
        )}

        {mode === 'history' && (
          <div className="space-y-3">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div className="sc-segment grid-cols-3">
                {[
                  { id: 'today' as const, label: 'Aujourd’hui' },
                  { id: '24h' as const, label: '24 h' },
                  { id: '7d' as const, label: '7 jours' },
                ].map((r) => (
                  <button
                    key={r.id}
                    type="button"
                    onClick={() => handleSelectRange(r.id)}
                    className={`rounded-lg px-3 py-1.5 text-xs font-semibold transition ${
                      rangeKey === r.id
                        ? 'bg-white text-gray-900 shadow-sm dark:bg-[#232a38] dark:text-white'
                        : 'text-gray-500 dark:text-gray-400'
                    }`}
                  >
                    {r.label}
                  </button>
                ))}
              </div>

              <div className="flex items-center gap-1.5">
                {onClearHistory && history && history.points.length > 0 && (
                  <button
                    type="button"
                    onClick={() => void onClearHistory()}
                    className="inline-flex items-center gap-1 rounded-xl border border-gray-200 bg-white px-2.5 py-1.5 text-xs font-medium text-gray-600 transition hover:border-rose-300 hover:text-rose-600 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-300"
                    title="Effacer l’historique GPS"
                  >
                    <Trash2 className="h-3.5 w-3.5" />
                    <span>Effacer</span>
                  </button>
                )}
                <button
                  type="button"
                  disabled={historyLoading || !canViewLocation}
                  onClick={() => handleSelectRange(rangeKey)}
                  className="inline-flex items-center gap-1.5 rounded-xl bg-blue-600 px-3 py-1.5 text-xs font-semibold text-white sc-solid-white transition hover:bg-blue-700 disabled:opacity-45"
                >
                  <RefreshCw className={`h-3.5 w-3.5 ${historyLoading ? 'animate-spin' : ''}`} />
                  <span>Actualiser</span>
                </button>
              </div>
            </div>

            {history ? (
              <div className="grid grid-cols-4 gap-2 text-center">
                <div className="rounded-xl border border-gray-100 bg-gray-50/80 px-2 py-2 dark:border-white/[0.06] dark:bg-white/[0.03]">
                  <div className="sc-tabular text-xs font-bold text-gray-900 dark:text-white">
                    {distKm} km
                  </div>
                  <div className="text-[10px] text-gray-500">Distance</div>
                </div>
                <div className="rounded-xl border border-gray-100 bg-gray-50/80 px-2 py-2 dark:border-white/[0.06] dark:bg-white/[0.03]">
                  <div className="sc-tabular text-xs font-bold text-gray-900 dark:text-white">
                    {history.stopsCount}
                  </div>
                  <div className="text-[10px] text-gray-500">Arrêts</div>
                </div>
                <div className="rounded-xl border border-gray-100 bg-gray-50/80 px-2 py-2 dark:border-white/[0.06] dark:bg-white/[0.03]">
                  <div className="sc-tabular text-xs font-bold text-gray-900 dark:text-white">
                    {Math.round(history.maxSpeedKmh)} km/h
                  </div>
                  <div className="text-[10px] text-gray-500">Vitesse max</div>
                </div>
                <div className="rounded-xl border border-gray-100 bg-gray-50/80 px-2 py-2 dark:border-white/[0.06] dark:bg-white/[0.03]">
                  <div className="sc-tabular text-xs font-bold text-gray-900 dark:text-white">
                    {history.points.length}
                  </div>
                  <div className="text-[10px] text-gray-500">Points</div>
                </div>
              </div>
            ) : (
              <p className="text-xs text-gray-500 dark:text-gray-400">
                {historyLoading
                  ? 'Chargement des trajets enregistrés hors-ligne…'
                  : 'Appuyez sur Actualiser pour récupérer les déplacements enregistrés (mode Éco < 2% batterie/j).'}
              </p>
            )}
          </div>
        )}

        {mode === 'zones' && (
          <div className="space-y-3">
            <p className="text-xs text-gray-500 dark:text-gray-400">
              Touchez un point sur la carte ci-dessous (ou utilisez la position actuelle de
              l’appareil) pour recevoir une alerte d’entrée et de sortie.
            </p>

            {canManageGeofences && onSaveGeofence && (
              <form onSubmit={(e) => void handleCreateZone(e)} className="space-y-2.5">
                <div className="flex flex-wrap gap-1.5">
                  {['Maison', 'École', 'Sport'].map((preset) => (
                    <button
                      key={preset}
                      type="button"
                      onClick={() => setZoneName(preset)}
                      className={`rounded-lg border px-2.5 py-1 text-[11px] font-semibold transition ${
                        zoneName === preset
                          ? 'border-blue-600 bg-blue-600 text-white sc-solid-white'
                          : 'border-gray-200 bg-gray-50 text-gray-700 hover:bg-gray-100 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-300'
                      }`}
                    >
                      {preset}
                    </button>
                  ))}
                </div>

                <div className="flex flex-col gap-2 sm:flex-row">
                  <input
                    type="text"
                    maxLength={32}
                    value={zoneName}
                    onChange={(e) => setZoneName(e.target.value)}
                    placeholder="Nom de la zone (ex. Maison, Collège…)"
                    className="sc-input min-w-0 flex-1"
                  />
                  <div className="sc-segment grid-cols-3 sm:w-48">
                    {[100, 200, 500].map((r) => (
                      <button
                        key={r}
                        type="button"
                        onClick={() => setZoneRadius(r)}
                        className={`rounded-lg py-1.5 text-[11px] font-semibold transition ${
                          zoneRadius === r
                            ? 'bg-white text-gray-900 shadow-sm dark:bg-[#232a38] dark:text-white'
                            : 'text-gray-500 dark:text-gray-400'
                        }`}
                      >
                        {r} m
                      </button>
                    ))}
                  </div>
                </div>

                <div className="flex items-center justify-between gap-2">
                  <span className="sc-tabular truncate font-mono text-[11px] text-gray-500 dark:text-gray-400">
                    {effectiveAnchor
                      ? `${pickedCoords ? 'Point choisi' : 'Position appareil'} : ${effectiveAnchor.lat.toFixed(4)}, ${effectiveAnchor.lng.toFixed(4)}`
                      : 'Lancez un Ping GPS ou touchez la carte'}
                  </span>
                  <button
                    type="submit"
                    disabled={!effectiveAnchor}
                    className="inline-flex shrink-0 items-center gap-1 rounded-xl bg-blue-600 px-3.5 py-2 text-xs font-semibold text-white sc-solid-white transition hover:bg-blue-700 disabled:opacity-40"
                  >
                    <Plus className="h-3.5 w-3.5" />
                    <span>Créer la zone</span>
                  </button>
                </div>
              </form>
            )}

            {geofences.length > 0 && (
              <div className="divide-y divide-gray-100 rounded-xl border border-gray-200 dark:divide-white/[0.06] dark:border-white/[0.08]">
                {geofences.map((z) => (
                  <div
                    key={z.id}
                    className="flex items-center justify-between gap-2 px-3.5 py-2.5 text-xs"
                  >
                    <div className="min-w-0">
                      <div className="flex items-center gap-1.5">
                        <span className="truncate font-semibold text-gray-900 dark:text-white">
                          {z.name}
                        </span>
                        <span
                          className={`rounded-md px-1.5 py-0.5 text-[10px] font-semibold ${
                            z.inside === true
                              ? 'bg-emerald-50 text-emerald-700 dark:bg-emerald-500/15 dark:text-emerald-300'
                              : z.inside === false
                                ? 'bg-amber-50 text-amber-700 dark:bg-amber-500/15 dark:text-amber-300'
                                : 'bg-gray-100 text-gray-600 dark:bg-white/[0.06] dark:text-gray-400'
                          }`}
                        >
                          {z.inside === true ? 'Dans la zone' : z.inside === false ? 'Hors zone' : `${z.radiusMeters} m`}
                        </span>
                      </div>
                      <div className="sc-tabular text-[11px] text-gray-500">
                        Rayon {z.radiusMeters} m
                        {z.lastTransitionTs > 0
                          ? ` · ${new Date(z.lastTransitionTs).toLocaleTimeString('fr-FR', {
                              hour: '2-digit',
                              minute: '2-digit',
                            })}`
                          : ''}
                      </div>
                    </div>

                    {onDeleteGeofence && (
                      <button
                        type="button"
                        onClick={() => void onDeleteGeofence(z.id)}
                        className="rounded-lg p-1.5 text-gray-400 transition hover:bg-rose-50 hover:text-rose-600 dark:hover:bg-rose-500/15 dark:hover:text-rose-300"
                        title="Supprimer la zone"
                      >
                        <Trash2 className="h-3.5 w-3.5" />
                      </button>
                    )}
                  </div>
                ))}
              </div>
            )}
          </div>
        )}

        {!canViewLocation && (
          <div className="rounded-xl border border-amber-200 bg-amber-50 px-3 py-2 text-xs text-amber-800 dark:border-amber-500/25 dark:bg-amber-500/10 dark:text-amber-200">
            La permission Localisation doit être accordée sur l’appareil géré.
          </div>
        )}

        {(error || history?.error) && (
          <div className="rounded-xl border border-rose-200 bg-rose-50 px-3 py-2 text-xs text-rose-700 dark:border-rose-500/25 dark:bg-rose-500/10 dark:text-rose-200">
            {error || history?.error}
          </div>
        )}
      </div>

      {/* Interactive Map */}
      <div className="sc-card relative overflow-hidden">
        <div
          ref={mapElRef}
          className="h-[340px] w-full bg-gray-100 dark:bg-[#0f131b] sm:h-[420px]"
        />

        <button
          type="button"
          onClick={() => setSatellite((s) => !s)}
          className="absolute right-3 top-3 z-[400] inline-flex items-center gap-1.5 rounded-lg border border-gray-200 bg-white/95 px-2.5 py-1.5 text-xs font-medium text-gray-800 shadow-sm backdrop-blur dark:border-white/15 dark:bg-[#131720]/95 dark:text-white"
        >
          <Layers className="h-3.5 w-3.5" />
          <span>{satellite ? 'Plan' : 'Satellite'}</span>
        </button>

        {location && (
          <div className="flex flex-wrap items-center justify-between gap-2 border-t border-gray-100 bg-white px-4 py-3 dark:border-white/[0.06] dark:bg-[#131720]">
            <div className="flex items-center gap-2 sc-tabular text-xs text-gray-600 dark:text-gray-300">
              <span className="font-mono font-medium text-gray-900 dark:text-white">
                {location.latitude.toFixed(5)}, {location.longitude.toFixed(5)}
              </span>
              <button
                type="button"
                onClick={handleCopyCoords}
                className="inline-flex h-6 w-6 items-center justify-center rounded-md border border-gray-200 text-gray-500 hover:bg-gray-50 dark:border-white/10 dark:text-gray-400"
                title="Copier les coordonnées"
              >
                {copiedCoords ? (
                  <Check className="h-3 w-3 text-emerald-500" />
                ) : (
                  <Copy className="h-3 w-3" />
                )}
              </button>
              {typeof location.batteryLevel === 'number' && (
                <span className="text-gray-500">· Batterie {location.batteryLevel}%</span>
              )}
            </div>
            <a
              href={`https://www.google.com/maps?q=${location.latitude},${location.longitude}`}
              target="_blank"
              rel="noopener noreferrer"
              className="inline-flex items-center gap-1.5 rounded-lg border border-gray-200 bg-gray-50 px-3 py-1.5 text-xs font-medium text-gray-800 transition hover:bg-gray-100 dark:border-white/10 dark:bg-white/[0.05] dark:text-gray-200"
            >
              <span>Ouvrir dans Google Maps</span>
              <ExternalLink className="h-3.5 w-3.5" />
            </a>
          </div>
        )}
      </div>
    </div>
  );
};
