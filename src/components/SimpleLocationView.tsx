import React, { useEffect, useRef, useState } from 'react';
import L from 'leaflet';
import 'leaflet/dist/leaflet.css';
import { ExternalLink, Layers, MapPin, Navigation, RefreshCw } from 'lucide-react';
import type { SharedLocationData } from '../types/sentinel';

interface SimpleLocationViewProps {
  location: SharedLocationData | null;
  loading: boolean;
  error: string | null;
  canViewLocation: boolean;
  onPingLocation: () => Promise<void>;
}

/**
 * Ultra-Clean Simple Location Screen with 1-Tap GPS Ping Refresh:
 * - Full-width crisp interactive map with live pin + accuracy radius
 * - Big mobile-friendly "Envoyer un Ping GPS" button
 * - Clear timestamp, accuracy, battery and "Ouvrir dans Google Maps" action
 */
export const SimpleLocationView: React.FC<SimpleLocationViewProps> = ({
  location,
  loading,
  error,
  canViewLocation,
  onPingLocation,
}) => {
  const mapElRef = useRef<HTMLDivElement | null>(null);
  const mapRef = useRef<L.Map | null>(null);
  const tileRef = useRef<L.TileLayer | null>(null);
  const markerRef = useRef<L.CircleMarker | null>(null);
  const circleRef = useRef<L.Circle | null>(null);
  const [satellite, setSatellite] = useState(false);

  useEffect(() => {
    if (!mapElRef.current || mapRef.current) return;
    const map = L.map(mapElRef.current, {
      zoomControl: false,
      attributionControl: false,
    }).setView([46.603354, 1.888334], 5);

    const tile = L.tileLayer('https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png', {
      maxZoom: 19,
    }).addTo(map);

    mapRef.current = map;
    tileRef.current = tile;

    return () => {
      map.remove();
      mapRef.current = null;
      tileRef.current = null;
      markerRef.current = null;
      circleRef.current = null;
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

  useEffect(() => {
    const map = mapRef.current;
    if (!map || !location) return;
    const latLng: [number, number] = [location.latitude, location.longitude];

    if (circleRef.current) map.removeLayer(circleRef.current);
    if (markerRef.current) map.removeLayer(markerRef.current);

    circleRef.current = L.circle(latLng, {
      radius: Math.max(12, Math.min(250, location.accuracyMeters || 25)),
      color: '#2563eb',
      fillColor: '#3b82f6',
      fillOpacity: 0.14,
      weight: 1.5,
    }).addTo(map);

    markerRef.current = L.circleMarker(latLng, {
      radius: 9,
      color: '#ffffff',
      weight: 3,
      fillColor: '#2563eb',
      fillOpacity: 1,
    }).addTo(map);

    map.setView(latLng, 16, { animate: true });
    window.setTimeout(() => map.invalidateSize(), 120);
  }, [location]);

  return (
    <div className="space-y-3.5">
      {/* Primary Ping Action Card */}
      <div className="sc-card p-4">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="flex items-center gap-2.5">
            <div className="flex h-10 w-10 shrink-0 items-center justify-center rounded-xl bg-blue-50 text-blue-600 dark:bg-blue-500/15 dark:text-blue-400">
              <MapPin className="h-5 w-5" />
            </div>
            <div>
              <h2 className="text-sm font-semibold text-gray-900 dark:text-white">
                Position de l’appareil
              </h2>
              <p className="sc-tabular text-xs text-gray-500 dark:text-gray-400">
                {location
                  ? `Relevée à ${new Date(location.timestamp).toLocaleTimeString('fr-FR', {
                      hour: '2-digit',
                      minute: '2-digit',
                      second: '2-digit',
                    })} · ±${Math.round(location.accuracyMeters)} m`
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

        {!canViewLocation && (
          <div className="mt-3 rounded-xl border border-amber-200 bg-amber-50 px-3 py-2 text-xs text-amber-800 dark:border-amber-500/25 dark:bg-amber-500/10 dark:text-amber-200">
            La permission Localisation doit être accordée sur le téléphone enfant.
          </div>
        )}

        {error && (
          <div className="mt-3 rounded-xl border border-rose-200 bg-rose-50 px-3 py-2 text-xs text-rose-700 dark:border-rose-500/25 dark:bg-rose-500/10 dark:text-rose-200">
            {error}
          </div>
        )}
      </div>

      {/* Clean Interactive Map */}
      <div className="sc-card relative overflow-hidden">
        <div ref={mapElRef} className="h-[340px] w-full bg-gray-100 dark:bg-[#0f131b] sm:h-[420px]" />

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
            <div className="sc-tabular text-xs text-gray-600 dark:text-gray-300">
              <span className="font-mono font-medium text-gray-900 dark:text-white">
                {location.latitude.toFixed(5)}, {location.longitude.toFixed(5)}
              </span>
              {typeof location.batteryLevel === 'number' && (
                <span className="ml-2 text-gray-500">· Batterie {location.batteryLevel}%</span>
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
