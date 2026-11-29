import React, { useEffect, useState } from 'react';
import {
  Car,
  ChevronDown,
  ChevronUp,
  Clock,
  Cpu,
  DownloadCloud,
  ExternalLink,
  Eye,
  EyeOff,
  HardDrive,
  Lock,
  PauseCircle,
  Pin,
  PinOff,
  PlayCircle,
  Power,
  RefreshCw,
  Search,
  ShieldCheck,
  Square,
  Sun,
  Trash2,
  Volume2,
  VolumeX,
  Wifi,
} from 'lucide-react';
import type { DataSystemStatusMsg, MdmRestrictionTarget } from '../types/sentinel';

interface SystemCommandCardProps {
  data: DataSystemStatusMsg | null;
  loading: boolean;
  defaultOpen?: boolean;
  onRefresh: () => Promise<void>;
  onSetVolume: (stream: 'music' | 'ring' | 'alarm', percent: number) => Promise<void>;
  onSetRinger: (mode: 'normal' | 'vibrate' | 'silent') => Promise<void>;
  onSetBrightness: (percent: number) => Promise<void>;
  onLaunchApp: (packageName: string) => Promise<void>;
  onUninstallApp: (packageName: string) => Promise<void>;
  onMdmSetAppHidden?: (packageName: string, hidden: boolean) => Promise<void>;
  onMdmSetAppSuspended?: (packageName: string, suspended: boolean, message?: string) => Promise<void>;
  onMdmForceStopApp?: (packageName: string) => Promise<void>;
  onMdmSetKioskApp?: (packageName: string) => Promise<void>;
  onMdmSetOtaPolicy?: (autoOtaEnabled: boolean, forceRebootOnUpdate: boolean) => Promise<void>;
  onMdmCheckUpdate?: () => Promise<void>;
  onMdmForceUpdate?: (forceReinstall?: boolean) => Promise<void>;
  onMdmSetRestriction?: (target: MdmRestrictionTarget, enabled: boolean) => Promise<void>;
  onMdmSetScreenTimeout?: (timeoutSec: number) => Promise<void>;
  onMdmLockNow?: () => Promise<void>;
  onMdmReboot?: () => Promise<void>;
  onMdmHardenAll?: () => Promise<void>;
  onSetDrivingSafety?: (opts: {
    enabled: boolean;
    thresholdKmh: number;
    suspendApps: boolean;
    silentRinger: boolean;
  }) => Promise<void>;
}

const TIMEOUT_OPTIONS: Array<{ sec: number; label: string }> = [
  { sec: 0, label: 'Libre' },
  { sec: 15, label: '15 s' },
  { sec: 30, label: '30 s' },
  { sec: 60, label: '1 min' },
  { sec: 120, label: '2 min' },
  { sec: 300, label: '5 min' },
];

export const SystemCommandCard: React.FC<SystemCommandCardProps> = ({
  data,
  loading,
  defaultOpen = true,
  onRefresh,
  onSetVolume,
  onSetRinger,
  onSetBrightness,
  onLaunchApp,
  onUninstallApp,
  onMdmSetAppHidden,
  onMdmSetAppSuspended,
  onMdmForceStopApp,
  onMdmSetKioskApp,
  onMdmSetOtaPolicy,
  onMdmCheckUpdate,
  onMdmForceUpdate,
  onMdmSetRestriction,
  onMdmSetScreenTimeout,
  onMdmLockNow,
  onMdmReboot,
  onMdmHardenAll,
  onSetDrivingSafety,
}) => {
  const [open, setOpen] = useState(defaultOpen);
  const [appFilter, setAppFilter] = useState('');
  const [onlySideloaded, setOnlySideloaded] = useState(false);
  const [onlyHidden, setOnlyHidden] = useState(false);
  const [onlySuspended, setOnlySuspended] = useState(false);
  const [suspendMsg, setSuspendMsg] = useState('');
  const [confirmReboot, setConfirmReboot] = useState(false);
  const [localSpeedThreshold, setLocalSpeedThreshold] = useState(25);
  const [otaBusy, setOtaBusy] = useState(false);

  useEffect(() => {
    if (data?.mdmSuspendMessage !== undefined) {
      setSuspendMsg(data.mdmSuspendMessage);
    }
    if (data?.drivingSafety?.thresholdKmh) {
      setLocalSpeedThreshold(data.drivingSafety.thresholdKmh);
    }
  }, [data?.mdmSuspendMessage, data?.drivingSafety?.thresholdKmh]);

  useEffect(() => {
    if (open && !data && !loading) {
      void onRefresh();
    }
  }, [open, data, loading, onRefresh]);

  const handleToggleOpen = () => {
    const next = !open;
    setOpen(next);
    if (next && !data && !loading) {
      void onRefresh();
    }
  };

  const apps = data?.installedApps ?? [];
  const isMdm = Boolean(data?.mdmDeviceOwner);
  const ota = data?.otaStatus;
  const kioskPkg = data?.mdmKioskPackage || '';
  const driving = data?.drivingSafety ?? {
    enabled: false,
    thresholdKmh: localSpeedThreshold,
    suspendApps: true,
    silentRinger: true,
    activeNow: false,
    lastSpeedKmh: 0,
  };
  const sideloadCount = apps.filter((a) => a.sideloaded).length;
  const hiddenCount = apps.filter((a) => a.mdmHidden).length;
  const suspendedCount = apps.filter((a) => a.mdmSuspended).length;
  const filteredApps = apps.filter((a) => {
    if (onlySideloaded && !a.sideloaded) return false;
    if (onlyHidden && !a.mdmHidden) return false;
    if (onlySuspended && !a.mdmSuspended) return false;
    const q = appFilter.trim().toLowerCase();
    if (!q) return true;
    return a.appName.toLowerCase().includes(q) || a.packageName.toLowerCase().includes(q);
  });

  const mdmGroups: Array<{
    title: string;
    items: Array<{ key: MdmRestrictionTarget; label: string; active: boolean }>;
  }> = [
    {
      title: 'Sécurité & Anti-désinstallation',
      items: [
        { key: 'apps_control', label: 'Bloquer Forcer l’arrêt & Effacer données', active: Boolean(data?.mdmBlockAppsControl) },
        { key: 'uninstall_apps', label: 'Bloquer toute désinstallation', active: Boolean(data?.mdmBlockUninstallApps) },
        { key: 'install_apps', label: 'Bloquer nouvelles installations', active: Boolean(data?.mdmBlockInstallApps) },
        { key: 'unknown_sources', label: 'Bloquer APK externes (hors Store)', active: Boolean(data?.mdmBlockUnknownSources) },
        { key: 'multi_user', label: 'Bloquer Invité, Second espace & Espace privé', active: Boolean(data?.mdmBlockMultiUser) },
        { key: 'safe_boot', label: 'Bloquer mode sans échec', active: Boolean(data?.mdmBlockSafeBoot) },
        { key: 'factory_reset', label: 'Bloquer réinitialisation usine (Paramètres)', active: Boolean(data?.mdmBlockFactoryReset) },
        { key: 'usb_debug', label: 'Bloquer USB / ADB / transfert PC', active: Boolean(data?.mdmBlockUsbDebug) },
        { key: 'date_time', label: 'Verrouiller date & heure réseau', active: Boolean(data?.mdmLockDateTime) },
      ],
    },
    {
      title: 'Réseau, VPN & Communications',
      items: [
        { key: 'always_on_vpn', label: 'Verrouiller DNS/VPN SentinelCam (Always-On)', active: Boolean(data?.mdmAlwaysOnVpn) },
        { key: 'vpn_dns', label: 'Interdire modification VPN & DNS privé', active: Boolean(data?.mdmBlockVpnDns) },
        { key: 'airplane_mode', label: 'Bloquer Mode Avion', active: Boolean(data?.mdmBlockAirplaneMode) },
        { key: 'block_wifi', label: 'Verrouiller réglages Wi-Fi', active: Boolean(data?.mdmBlockWifi) },
        { key: 'tethering', label: 'Bloquer partage de connexion', active: Boolean(data?.mdmBlockTethering) },
        { key: 'block_bluetooth', label: 'Désactiver Bluetooth', active: Boolean(data?.mdmBlockBluetooth) },
        { key: 'block_sms', label: 'Bloquer SMS', active: Boolean(data?.mdmBlockSms) },
        { key: 'block_calls', label: 'Bloquer appels sortants', active: Boolean(data?.mdmBlockCalls) },
      ],
    },
    {
      title: 'Système, Confidentialité & Matériel',
      items: [
        { key: 'status_bar', label: 'Désactiver barre d’état & tuiles rapides', active: Boolean(data?.mdmDisableStatusBar) },
        { key: 'screenshots', label: 'Bloquer captures d’écran', active: Boolean(data?.mdmBlockScreenshots) },
        { key: 'camera', label: 'Couper caméra système', active: Boolean(data?.mdmDisableCamera) },
        { key: 'mute_mic', label: 'Couper micro système', active: Boolean(data?.mdmMuteMic) },
        { key: 'block_volume', label: 'Verrouiller boutons de volume', active: Boolean(data?.mdmBlockVolume) },
        { key: 'location', label: 'Verrouiller la localisation GPS', active: Boolean(data?.mdmLockLocation) },
        { key: 'wallpaper', label: 'Verrouiller le fond d’écran', active: Boolean(data?.mdmLockWallpaper) },
        { key: 'usb_media', label: 'Bloquer USB OTG / SD & Partage BT', active: Boolean(data?.mdmBlockUsbMedia) },
      ],
    },
  ];

  const otaInProgress =
    ota && ['checking', 'downloading', 'verifying', 'installing'].includes(ota.otaState);

  return (
    <div className="sc-card overflow-hidden">
      <button
        type="button"
        onClick={handleToggleOpen}
        className="flex w-full items-center justify-between gap-3 px-4 py-3.5 text-left transition hover:bg-gray-50/70 dark:hover:bg-white/[0.02] sm:px-5"
      >
        <div className="flex min-w-0 items-center gap-2.5">
          <ShieldCheck
            className={`h-4 w-4 shrink-0 ${
              isMdm ? 'text-emerald-600 dark:text-emerald-400' : 'text-gray-400'
            }`}
          />
          <div className="min-w-0">
            <div className="flex items-center gap-2">
              <span className="text-sm font-semibold text-gray-900 dark:text-white">
                Administration MDM, Mises à jour & Système
              </span>
              {isMdm && (
                <span className="rounded-md bg-emerald-50 px-1.5 py-0.5 text-[10px] font-semibold text-emerald-700 dark:bg-emerald-500/15 dark:text-emerald-300">
                  MDM Actif
                </span>
              )}
            </div>
            <div className="truncate text-xs text-gray-500 dark:text-gray-400">
              {data
                ? `${data.model} · Android ${data.androidVersion} · ${(data.freeStorageMb / 1024).toFixed(1)} Go libres`
                : 'OTA auto, restrictions système, kiosque, volumes et applications'}
            </div>
          </div>
        </div>
        {open ? (
          <ChevronUp className="h-4 w-4 shrink-0 text-gray-400" />
        ) : (
          <ChevronDown className="h-4 w-4 shrink-0 text-gray-400" />
        )}
      </button>

      {open && (
        <div className="space-y-5 border-t border-gray-100 p-4 dark:border-white/[0.06] sm:p-5">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <span className="text-xs text-gray-500 dark:text-gray-400">
              {data ? `${data.wifiSummary} · RAM libre ${Math.round(data.freeRamMb)} Mo` : 'État appareil'}
            </span>
            <button
              type="button"
              disabled={loading}
              onClick={() => void onRefresh()}
              className="inline-flex items-center gap-1.5 rounded-lg border border-gray-200 bg-white px-2.5 py-1 text-xs font-medium text-gray-700 hover:bg-gray-50 disabled:opacity-40 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200"
            >
              <RefreshCw className={`h-3 w-3 ${loading ? 'animate-spin' : ''}`} />
              <span>Actualiser</span>
            </button>
          </div>

          {!data ? (
            <div className="flex items-center justify-center py-8 text-xs text-gray-500">
              <RefreshCw className="mr-2 h-4 w-4 animate-spin" />
              Chargement des paramètres MDM et système…
            </div>
          ) : (
            <>
              {/* ==================== V29 MDM SILENT AUTO-UPDATE & FORCED REBOOT ==================== */}
              <div className="rounded-xl border border-gray-200 bg-gray-50/70 p-4 dark:border-white/[0.08] dark:bg-white/[0.02]">
                <div className="flex flex-wrap items-start justify-between gap-3">
                  <div className="flex items-start gap-2.5">
                    <div className="flex h-8 w-8 shrink-0 items-center justify-center rounded-lg bg-blue-50 text-blue-600 dark:bg-blue-500/15 dark:text-blue-400">
                      <DownloadCloud className="h-4 w-4" />
                    </div>
                    <div>
                      <div className="flex flex-wrap items-center gap-2">
                        <span className="text-xs font-semibold text-gray-900 dark:text-white">
                          Mises à jour MDM automatiques
                        </span>
                        <span className="sc-tabular rounded-md border border-gray-200 bg-white px-1.5 py-0.5 font-mono text-[10px] font-medium text-gray-600 dark:border-white/10 dark:bg-white/[0.05] dark:text-gray-300">
                          v{ota?.installedVersionName || '29.0.0'}
                          {ota?.installedVersionCode ? ` (build ${ota.installedVersionCode})` : ''}
                        </span>
                        {ota?.latestReleaseTag && (
                          <span
                            className={`rounded-md px-1.5 py-0.5 font-mono text-[10px] font-semibold ${
                              ota.updateAvailable
                                ? 'bg-blue-600 text-white sc-solid-white'
                                : 'bg-emerald-50 text-emerald-700 dark:bg-emerald-500/15 dark:text-emerald-300'
                            }`}
                          >
                            {ota.updateAvailable
                              ? `Disponible : ${ota.latestReleaseTag}`
                              : `À jour (${ota.latestReleaseTag})`}
                          </span>
                        )}
                      </div>
                      <p className="mt-0.5 text-[11px] text-gray-500 dark:text-gray-400">
                        Vérifie les nouvelles versions au démarrage et toutes les 4 h, installe silencieusement et redémarre le téléphone en cas de changement de version.
                      </p>
                    </div>
                  </div>

                  <div className="flex shrink-0 items-center gap-1.5">
                    {onMdmCheckUpdate && (
                      <button
                        type="button"
                        disabled={otaBusy || Boolean(otaInProgress)}
                        onClick={async () => {
                          setOtaBusy(true);
                          try {
                            await onMdmCheckUpdate();
                          } finally {
                            setOtaBusy(false);
                          }
                        }}
                        className="rounded-lg border border-gray-200 bg-white px-2.5 py-1.5 text-xs font-medium text-gray-700 transition hover:bg-gray-100 disabled:opacity-40 dark:border-white/10 dark:bg-white/[0.05] dark:text-gray-200"
                      >
                        Vérifier
                      </button>
                    )}
                    {isMdm && onMdmForceUpdate && (
                      <button
                        type="button"
                        disabled={otaBusy || Boolean(otaInProgress)}
                        onClick={async () => {
                          setOtaBusy(true);
                          try {
                            await onMdmForceUpdate(false);
                          } finally {
                            setOtaBusy(false);
                          }
                        }}
                        className="inline-flex items-center gap-1 rounded-lg bg-blue-600 px-3 py-1.5 text-xs font-medium text-white sc-solid-white transition hover:bg-blue-700 disabled:opacity-40"
                      >
                        <DownloadCloud className="h-3.5 w-3.5" />
                        <span>{otaInProgress ? 'Mise à jour…' : 'Mettre à jour'}</span>
                      </button>
                    )}
                  </div>
                </div>

                {/* OTA Live Progress / Feedback */}
                {ota?.otaMessage && (
                  <div className="mt-3 space-y-1.5">
                    <div className="flex items-center justify-between text-[11px] text-gray-600 dark:text-gray-300">
                      <span>{ota.otaMessage}</span>
                      {otaInProgress && (
                        <span className="sc-tabular font-mono font-medium">{ota.otaProgressPct}%</span>
                      )}
                    </div>
                    {otaInProgress && (
                      <div className="h-1.5 w-full overflow-hidden rounded-full bg-gray-200 dark:bg-white/10">
                        <div
                          className="h-full rounded-full bg-blue-600 transition-all duration-300"
                          style={{ width: `${Math.max(8, ota.otaProgressPct)}%` }}
                        />
                      </div>
                    )}
                  </div>
                )}

                {/* OTA Policy Switches */}
                <div className="mt-3 divide-y divide-gray-200/70 rounded-xl border border-gray-200 bg-white dark:divide-white/[0.06] dark:border-white/[0.08] dark:bg-[#131720]">
                  <button
                    type="button"
                    disabled={!isMdm || !onMdmSetOtaPolicy}
                    onClick={() =>
                      void onMdmSetOtaPolicy?.(
                        !(ota?.autoOtaEnabled ?? true),
                        ota?.forceRebootOnUpdate ?? true
                      )
                    }
                    className="flex w-full items-center justify-between gap-3 px-3.5 py-2.5 text-left transition hover:bg-gray-50 disabled:opacity-50 dark:hover:bg-white/[0.02]"
                  >
                    <div>
                      <div className="text-xs font-medium text-gray-900 dark:text-white">
                        Mise à jour automatique au démarrage (MDM)
                      </div>
                      <div className="text-[11px] text-gray-500 dark:text-gray-400">
                        Télécharge et installe silencieusement toute nouvelle version publiée.
                      </div>
                    </div>
                    <span
                      className="sc-switch"
                      data-variant="accent"
                      data-checked={(ota?.autoOtaEnabled ?? true) ? 'true' : 'false'}
                    >
                      <span className="sc-switch-thumb" />
                    </span>
                  </button>

                  <button
                    type="button"
                    disabled={!isMdm || !onMdmSetOtaPolicy}
                    onClick={() =>
                      void onMdmSetOtaPolicy?.(
                        ota?.autoOtaEnabled ?? true,
                        !(ota?.forceRebootOnUpdate ?? true)
                      )
                    }
                    className="flex w-full items-center justify-between gap-3 px-3.5 py-2.5 text-left transition hover:bg-gray-50 disabled:opacity-50 dark:hover:bg-white/[0.02]"
                  >
                    <div>
                      <div className="text-xs font-medium text-gray-900 dark:text-white">
                        Redémarrage imposé après changement de version
                      </div>
                      <div className="text-[11px] text-gray-500 dark:text-gray-400">
                        Redémarre l’appareil via Android Enterprise immédiatement après l’installation.
                      </div>
                    </div>
                    <span
                      className="sc-switch"
                      data-variant="accent"
                      data-checked={(ota?.forceRebootOnUpdate ?? true) ? 'true' : 'false'}
                    >
                      <span className="sc-switch-thumb" />
                    </span>
                  </button>
                </div>
              </div>

              {/* ==================== ACTIVE KIOSK MODE BANNER ==================== */}
              {isMdm && kioskPkg && (
                <div className="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-blue-200 bg-blue-50 px-3.5 py-2.5 text-xs text-blue-900 dark:border-blue-500/30 dark:bg-blue-500/10 dark:text-blue-200">
                  <div className="flex items-center gap-2">
                    <Pin className="h-4 w-4 text-blue-600 dark:text-blue-400" />
                    <span>
                      <strong>Mode Kiosque actif</strong> · Appareil verrouillé sur{' '}
                      <code className="font-mono text-[11px]">{kioskPkg}</code>
                    </span>
                  </div>
                  {onMdmSetKioskApp && (
                    <button
                      type="button"
                      onClick={() => void onMdmSetKioskApp('')}
                      className="inline-flex items-center gap-1 rounded-lg bg-blue-600 px-2.5 py-1 text-xs font-medium text-white sc-solid-white hover:bg-blue-700"
                    >
                      <PinOff className="h-3 w-3" />
                      Quitter Kiosque
                    </button>
                  )}
                </div>
              )}

              {/* ==================== MDM POLICIES HEADER & QUICK ACTIONS ==================== */}
              <div className="space-y-3">
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <div className="flex items-center gap-2">
                    <Lock className="h-4 w-4 text-gray-500" />
                    <span className="text-xs font-semibold text-gray-900 dark:text-white">
                      Restrictions système MDM (25 politiques)
                    </span>
                  </div>
                  <div className="flex flex-wrap items-center gap-1.5">
                    {isMdm && onMdmHardenAll && (
                      <button
                        type="button"
                        onClick={() => void onMdmHardenAll()}
                        className="inline-flex items-center gap-1 rounded-lg bg-slate-900 px-2.5 py-1 text-[11px] font-medium text-white sc-solid-white hover:bg-slate-800 dark:bg-blue-600 dark:hover:bg-blue-700"
                      >
                        <ShieldCheck className="h-3 w-3" />
                        Durcir tout
                      </button>
                    )}
                    <button
                      type="button"
                      disabled={!onMdmLockNow}
                      onClick={() => void onMdmLockNow?.()}
                      className="inline-flex items-center gap-1 rounded-lg border border-gray-200 bg-white px-2.5 py-1 text-[11px] font-medium text-gray-700 hover:bg-gray-50 disabled:opacity-40 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200"
                    >
                      <Lock className="h-3 w-3" />
                      Verrouiller
                    </button>
                    {isMdm &&
                      onMdmReboot &&
                      (confirmReboot ? (
                        <button
                          type="button"
                          onClick={() => {
                            setConfirmReboot(false);
                            void onMdmReboot();
                          }}
                          className="inline-flex items-center gap-1 rounded-lg bg-rose-600 px-2.5 py-1 text-[11px] font-medium text-white sc-solid-white"
                        >
                          Confirmer reboot
                        </button>
                      ) : (
                        <button
                          type="button"
                          onClick={() => setConfirmReboot(true)}
                          className="inline-flex items-center gap-1 rounded-lg border border-rose-200 bg-rose-50 px-2.5 py-1 text-[11px] font-medium text-rose-700 hover:bg-rose-100 dark:border-rose-500/30 dark:bg-rose-500/10 dark:text-rose-300"
                        >
                          <Power className="h-3 w-3" />
                          Redémarrer
                        </button>
                      ))}
                  </div>
                </div>

                {!isMdm && (
                  <div className="rounded-xl border border-amber-200 bg-amber-50 px-3 py-2 text-xs text-amber-800 dark:border-amber-500/25 dark:bg-amber-500/10 dark:text-amber-200">
                    Mode Appareil Géré (MDM) non détecté. Enrôlez l’appareil par{' '}
                    <strong>QR Appareil Géré</strong> pour activer les 25 politiques MDM, le mode Kiosque et les mises à jour automatiques.
                  </div>
                )}

                {/* Grouped Native Switch Lists */}
                <div className="space-y-3">
                  {mdmGroups.map((group) => (
                    <div
                      key={group.title}
                      className="overflow-hidden rounded-xl border border-gray-200 bg-white dark:border-white/[0.08] dark:bg-white/[0.02]"
                    >
                      <div className="border-b border-gray-100 bg-gray-50/70 px-3.5 py-2 dark:border-white/[0.06] dark:bg-white/[0.02]">
                        <span className="sc-section-label">{group.title}</span>
                      </div>
                      <div className="grid grid-cols-1 divide-y divide-gray-100 dark:divide-white/[0.05] sm:grid-cols-2 sm:divide-y-0">
                        {group.items.map((item) => (
                          <button
                            key={item.key}
                            type="button"
                            disabled={!isMdm || !onMdmSetRestriction}
                            onClick={() => void onMdmSetRestriction?.(item.key, !item.active)}
                            className="flex items-center justify-between gap-3 border-b border-gray-100 px-3.5 py-2.5 text-left text-xs transition hover:bg-gray-50 disabled:opacity-45 dark:border-white/[0.05] dark:hover:bg-white/[0.03]"
                          >
                            <span className="truncate font-medium text-gray-800 dark:text-gray-200">
                              {item.label}
                            </span>
                            <span className="sc-switch" data-checked={item.active ? 'true' : 'false'}>
                              <span className="sc-switch-thumb" />
                            </span>
                          </button>
                        ))}
                      </div>
                    </div>
                  ))}
                </div>

                {/* Max Screen Timeout */}
                <div className="rounded-xl border border-gray-200 bg-gray-50/60 p-3 dark:border-white/[0.08] dark:bg-white/[0.02]">
                  <div className="mb-2 flex items-center justify-between text-xs">
                    <span className="inline-flex items-center gap-1.5 font-medium text-gray-700 dark:text-gray-300">
                      <Clock className="h-3.5 w-3.5 text-gray-400" />
                      Mise en veille écran maximale
                    </span>
                    <span className="sc-tabular font-mono text-xs font-medium text-blue-600 dark:text-blue-400">
                      {(data.mdmMaxScreenTimeoutSec ?? 0) > 0 ? `${data.mdmMaxScreenTimeoutSec} s` : 'Libre'}
                    </span>
                  </div>
                  <div className="sc-segment grid-cols-6">
                    {TIMEOUT_OPTIONS.map((opt) => {
                      const active = (data.mdmMaxScreenTimeoutSec ?? 0) === opt.sec;
                      return (
                        <button
                          key={opt.sec}
                          type="button"
                          disabled={!isMdm || !onMdmSetScreenTimeout}
                          onClick={() => void onMdmSetScreenTimeout?.(opt.sec)}
                          className={`rounded-lg py-1.5 text-[11px] font-medium transition disabled:opacity-40 ${
                            active
                              ? 'bg-white text-gray-900 shadow-sm dark:bg-[#232a38] dark:text-white'
                              : 'text-gray-500 hover:text-gray-900 dark:text-gray-400 dark:hover:text-white'
                          }`}
                        >
                          {opt.label}
                        </button>
                      );
                    })}
                  </div>
                </div>
              </div>

              {/* ==================== DRIVING SAFETY MODE ==================== */}
              <div className="space-y-3 rounded-xl border border-gray-200 bg-gray-50/60 p-4 dark:border-white/[0.08] dark:bg-white/[0.02]">
                <div className="flex items-center justify-between gap-2">
                  <div className="flex items-center gap-2">
                    <Car className="h-4 w-4 text-blue-600 dark:text-blue-400" />
                    <div>
                      <div className="text-xs font-semibold text-gray-900 dark:text-white">
                        Mode Trajet automatique (Sécurité route)
                      </div>
                      <div className="text-[11px] text-gray-500 dark:text-gray-400">
                        Seuil {localSpeedThreshold} km/h · {driving.activeNow ? `En cours (${driving.lastSpeedKmh} km/h)` : 'Rétablit 45 s après arrêt'}
                      </div>
                    </div>
                  </div>
                  <button
                    type="button"
                    disabled={!onSetDrivingSafety}
                    onClick={() =>
                      void onSetDrivingSafety?.({
                        enabled: !driving.enabled,
                        thresholdKmh: localSpeedThreshold,
                        suspendApps: driving.suspendApps,
                        silentRinger: driving.silentRinger,
                      })
                    }
                    className="sc-switch"
                    data-variant="accent"
                    data-checked={driving.enabled ? 'true' : 'false'}
                  >
                    <span className="sc-switch-thumb" />
                  </button>
                </div>

                <div className="space-y-1.5">
                  <input
                    type="range"
                    min={10}
                    max={130}
                    step={5}
                    value={localSpeedThreshold}
                    onChange={(e) => setLocalSpeedThreshold(parseInt(e.target.value, 10))}
                    onMouseUp={(e) => {
                      const val = parseInt((e.target as HTMLInputElement).value, 10);
                      void onSetDrivingSafety?.({
                        enabled: driving.enabled,
                        thresholdKmh: val,
                        suspendApps: driving.suspendApps,
                        silentRinger: driving.silentRinger,
                      });
                    }}
                    onTouchEnd={(e) => {
                      const val = parseInt((e.target as HTMLInputElement).value, 10);
                      void onSetDrivingSafety?.({
                        enabled: driving.enabled,
                        thresholdKmh: val,
                        suspendApps: driving.suspendApps,
                        silentRinger: driving.silentRinger,
                      });
                    }}
                    className="w-full accent-blue-600"
                  />
                  <div className="grid grid-cols-2 gap-2">
                    <button
                      type="button"
                      disabled={!onSetDrivingSafety}
                      onClick={() =>
                        void onSetDrivingSafety?.({
                          enabled: driving.enabled,
                          thresholdKmh: localSpeedThreshold,
                          suspendApps: !driving.suspendApps,
                          silentRinger: driving.silentRinger,
                        })
                      }
                      className="flex items-center justify-between rounded-lg border border-gray-200 bg-white px-3 py-2 text-xs dark:border-white/10 dark:bg-[#131720]"
                    >
                      <span className="text-gray-700 dark:text-gray-300">Suspendre distractions</span>
                      <span className="sc-switch" data-variant="accent" data-checked={driving.suspendApps ? 'true' : 'false'}>
                        <span className="sc-switch-thumb" />
                      </span>
                    </button>
                    <button
                      type="button"
                      disabled={!onSetDrivingSafety}
                      onClick={() =>
                        void onSetDrivingSafety?.({
                          enabled: driving.enabled,
                          thresholdKmh: localSpeedThreshold,
                          suspendApps: driving.suspendApps,
                          silentRinger: !driving.silentRinger,
                        })
                      }
                      className="flex items-center justify-between rounded-lg border border-gray-200 bg-white px-3 py-2 text-xs dark:border-white/10 dark:bg-[#131720]"
                    >
                      <span className="text-gray-700 dark:text-gray-300">Vibreur en roulant</span>
                      <span className="sc-switch" data-variant="accent" data-checked={driving.silentRinger ? 'true' : 'false'}>
                        <span className="sc-switch-thumb" />
                      </span>
                    </button>
                  </div>
                </div>
              </div>

              {/* ==================== TELEMETRY & AUDIO / BRIGHTNESS ==================== */}
              <div className="grid grid-cols-3 gap-2 text-center text-xs">
                <div className="rounded-xl border border-gray-200 bg-gray-50/70 p-2.5 dark:border-white/[0.06] dark:bg-white/[0.02]">
                  <Wifi className="mx-auto h-3.5 w-3.5 text-gray-500" />
                  <div className="mt-1 truncate font-medium text-gray-900 dark:text-white">{data.wifiSummary}</div>
                </div>
                <div className="rounded-xl border border-gray-200 bg-gray-50/70 p-2.5 dark:border-white/[0.06] dark:bg-white/[0.02]">
                  <HardDrive className="mx-auto h-3.5 w-3.5 text-gray-500" />
                  <div className="sc-tabular mt-1 font-medium text-gray-900 dark:text-white">
                    {(data.freeStorageMb / 1024).toFixed(1)} Go libres
                  </div>
                </div>
                <div className="rounded-xl border border-gray-200 bg-gray-50/70 p-2.5 dark:border-white/[0.06] dark:bg-white/[0.02]">
                  <Cpu className="mx-auto h-3.5 w-3.5 text-gray-500" />
                  <div className="sc-tabular mt-1 font-medium text-gray-900 dark:text-white">
                    {data.batteryTempC > 0 ? `${data.batteryTempC.toFixed(1)} °C` : `${Math.round(data.freeRamMb)} Mo`}
                  </div>
                </div>
              </div>

              <div className="space-y-3 rounded-xl border border-gray-200 bg-gray-50/60 p-3.5 dark:border-white/[0.08] dark:bg-white/[0.02]">
                <div className="sc-segment grid-cols-3">
                  {(
                    [
                      { id: 'normal', label: 'Normal', Icon: Volume2 },
                      { id: 'vibrate', label: 'Vibreur', Icon: Volume2 },
                      { id: 'silent', label: 'Silencieux', Icon: VolumeX },
                    ] as const
                  ).map(({ id, label, Icon }) => (
                    <button
                      key={id}
                      type="button"
                      onClick={() => void onSetRinger(id)}
                      className={`inline-flex items-center justify-center gap-1.5 rounded-lg py-1.5 text-xs font-medium transition ${
                        data.ringerMode === id
                          ? 'bg-white text-gray-900 shadow-sm dark:bg-[#232a38] dark:text-white'
                          : 'text-gray-500 hover:text-gray-900 dark:text-gray-400 dark:hover:text-white'
                      }`}
                    >
                      <Icon className="h-3.5 w-3.5" />
                      <span>{label}</span>
                    </button>
                  ))}
                </div>

                <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                  {(
                    [
                      { key: 'music', label: 'Volume Média', value: data.volumeMusic },
                      { key: 'ring', label: 'Volume Sonnerie', value: data.volumeRing },
                      { key: 'alarm', label: 'Volume Alarme', value: data.volumeAlarm },
                    ] as const
                  ).map((v) => (
                    <div key={v.key} className="space-y-1">
                      <div className="flex items-center justify-between text-xs">
                        <span className="text-gray-600 dark:text-gray-300">{v.label}</span>
                        <span className="sc-tabular font-mono text-gray-500">{v.value}%</span>
                      </div>
                      <input
                        type="range"
                        min={0}
                        max={100}
                        step={5}
                        defaultValue={v.value}
                        onMouseUp={(e) =>
                          void onSetVolume(v.key, parseInt((e.target as HTMLInputElement).value, 10))
                        }
                        onTouchEnd={(e) =>
                          void onSetVolume(v.key, parseInt((e.target as HTMLInputElement).value, 10))
                        }
                        className="w-full accent-blue-600"
                      />
                    </div>
                  ))}
                  <div className="space-y-1">
                    <div className="flex items-center justify-between text-xs">
                      <span className="inline-flex items-center gap-1 text-gray-600 dark:text-gray-300">
                        <Sun className="h-3.5 w-3.5 text-amber-500" />
                        Luminosité
                      </span>
                      <span className="sc-tabular font-mono text-gray-500">{data.brightnessPct}%</span>
                    </div>
                    <input
                      type="range"
                      min={10}
                      max={100}
                      step={5}
                      defaultValue={data.brightnessPct}
                      onMouseUp={(e) =>
                        void onSetBrightness(parseInt((e.target as HTMLInputElement).value, 10))
                      }
                      onTouchEnd={(e) =>
                        void onSetBrightness(parseInt((e.target as HTMLInputElement).value, 10))
                      }
                      className="w-full accent-amber-500"
                    />
                  </div>
                </div>
              </div>

              {/* ==================== INSTALLED APPS INVENTORY + KIOSK + FORCE-STOP ==================== */}
              <div className="space-y-2.5 border-t border-gray-100 pt-4 dark:border-white/[0.06]">
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <span className="text-xs font-semibold text-gray-900 dark:text-white">
                    Applications installées ({apps.length})
                  </span>
                  <div className="flex flex-wrap items-center gap-1.5">
                    {suspendedCount > 0 && (
                      <button
                        type="button"
                        onClick={() => setOnlySuspended((v) => !v)}
                        className={`rounded-md border px-2 py-0.5 text-[11px] font-medium ${
                          onlySuspended
                            ? 'border-blue-600 bg-blue-600 text-white sc-solid-white'
                            : 'border-gray-200 bg-white text-gray-600 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-300'
                        }`}
                      >
                        Suspendues ({suspendedCount})
                      </button>
                    )}
                    {hiddenCount > 0 && (
                      <button
                        type="button"
                        onClick={() => setOnlyHidden((v) => !v)}
                        className={`rounded-md border px-2 py-0.5 text-[11px] font-medium ${
                          onlyHidden
                            ? 'border-purple-600 bg-purple-600 text-white sc-solid-white'
                            : 'border-gray-200 bg-white text-gray-600 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-300'
                        }`}
                      >
                        Masquées ({hiddenCount})
                      </button>
                    )}
                    {sideloadCount > 0 && (
                      <button
                        type="button"
                        onClick={() => setOnlySideloaded((v) => !v)}
                        className={`rounded-md border px-2 py-0.5 text-[11px] font-medium ${
                          onlySideloaded
                            ? 'border-amber-500 bg-amber-500 text-white sc-solid-white'
                            : 'border-gray-200 bg-white text-gray-600 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-300'
                        }`}
                      >
                        Hors Store ({sideloadCount})
                      </button>
                    )}
                  </div>
                </div>

                {isMdm && onMdmSetAppSuspended && (
                  <input
                    type="text"
                    maxLength={140}
                    value={suspendMsg}
                    onChange={(e) => setSuspendMsg(e.target.value)}
                    placeholder="Message affiché si une application est suspendue (ex. Devoirs d’abord)"
                    className="w-full rounded-lg border border-gray-200 bg-white px-3 py-2 text-xs text-gray-900 placeholder-gray-400 focus:border-blue-500 focus:outline-none dark:border-white/10 dark:bg-white/[0.03] dark:text-white"
                  />
                )}

                <div className="relative">
                  <Search className="pointer-events-none absolute left-3 top-1/2 h-3.5 w-3.5 -translate-y-1/2 text-gray-400" />
                  <input
                    type="text"
                    value={appFilter}
                    onChange={(e) => setAppFilter(e.target.value)}
                    placeholder="Rechercher une application…"
                    className="w-full rounded-lg border border-gray-200 bg-white py-2 pl-8 pr-3 text-xs text-gray-900 placeholder-gray-400 focus:border-blue-500 focus:outline-none dark:border-white/10 dark:bg-white/[0.03] dark:text-white"
                  />
                </div>

                <div className="max-h-80 divide-y divide-gray-100 overflow-y-auto rounded-xl border border-gray-200 bg-white dark:divide-white/[0.05] dark:border-white/[0.08] dark:bg-white/[0.02]">
                  {filteredApps.slice(0, 90).map((app) => {
                    const isPinnedKiosk = kioskPkg === app.packageName;
                    return (
                      <div key={app.packageName} className="flex items-center justify-between gap-2 px-3 py-2 text-xs">
                        <div className="min-w-0">
                          <div className="flex flex-wrap items-center gap-1.5">
                            <span
                              className={`truncate font-medium ${
                                app.mdmHidden || app.mdmSuspended
                                  ? 'text-gray-400 line-through'
                                  : 'text-gray-900 dark:text-white'
                              }`}
                            >
                              {app.appName}
                            </span>
                            {isPinnedKiosk && (
                              <span className="rounded bg-blue-600 px-1.5 py-0.5 text-[10px] font-semibold text-white sc-solid-white">
                                Kiosque
                              </span>
                            )}
                            {app.mdmSuspended && (
                              <span className="rounded bg-blue-50 px-1.5 py-0.5 text-[10px] font-medium text-blue-700 dark:bg-blue-500/15 dark:text-blue-300">
                                Suspendue
                              </span>
                            )}
                            {app.mdmHidden && (
                              <span className="rounded bg-purple-50 px-1.5 py-0.5 text-[10px] font-medium text-purple-700 dark:bg-purple-500/15 dark:text-purple-300">
                                Masquée
                              </span>
                            )}
                            {app.sideloaded && (
                              <span className="rounded bg-amber-50 px-1.5 py-0.5 text-[10px] font-medium text-amber-700 dark:bg-amber-500/15 dark:text-amber-300">
                                Hors Store
                              </span>
                            )}
                          </div>
                          <div className="truncate text-[11px] text-gray-500">
                            {app.versionName ? `v${app.versionName} · ` : ''}
                            {new Date(app.installedAt).toLocaleDateString('fr-FR')}
                          </div>
                        </div>

                        <div className="flex shrink-0 items-center gap-1">
                          {isMdm && onMdmSetKioskApp && app.hasLauncher && !app.mdmHidden && (
                            <button
                              type="button"
                              onClick={() => void onMdmSetKioskApp(isPinnedKiosk ? '' : app.packageName)}
                              className={`rounded-md border p-1.5 transition ${
                                isPinnedKiosk
                                  ? 'border-blue-600 bg-blue-600 text-white sc-solid-white'
                                  : 'border-gray-200 bg-white text-gray-500 hover:text-blue-600 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-400'
                              }`}
                              title={isPinnedKiosk ? 'Quitter le Mode Kiosque' : 'Épingler en Mode Kiosque mono-app'}
                            >
                              {isPinnedKiosk ? <PinOff className="h-3.5 w-3.5" /> : <Pin className="h-3.5 w-3.5" />}
                            </button>
                          )}
                          {onMdmForceStopApp && !app.mdmHidden && (
                            <button
                              type="button"
                              onClick={() => void onMdmForceStopApp(app.packageName)}
                              className="rounded-md border border-gray-200 bg-white p-1.5 text-gray-500 transition hover:text-amber-600 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-400"
                              title="Forcer la fermeture immédiate"
                            >
                              <Square className="h-3.5 w-3.5" />
                            </button>
                          )}
                          {isMdm && onMdmSetAppSuspended && !app.mdmHidden && (
                            <button
                              type="button"
                              onClick={() =>
                                void onMdmSetAppSuspended(
                                  app.packageName,
                                  !app.mdmSuspended,
                                  suspendMsg.trim() || undefined
                                )
                              }
                              className={`rounded-md border p-1.5 transition ${
                                app.mdmSuspended
                                  ? 'border-emerald-200 bg-emerald-50 text-emerald-700 dark:border-emerald-500/30 dark:bg-emerald-500/15 dark:text-emerald-300'
                                  : 'border-gray-200 bg-white text-gray-500 hover:text-blue-600 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-400'
                              }`}
                              title={app.mdmSuspended ? 'Réactiver' : 'Suspendre (MDM)'}
                            >
                              {app.mdmSuspended ? (
                                <PlayCircle className="h-3.5 w-3.5" />
                              ) : (
                                <PauseCircle className="h-3.5 w-3.5" />
                              )}
                            </button>
                          )}
                          {isMdm && onMdmSetAppHidden && (
                            <button
                              type="button"
                              onClick={() => void onMdmSetAppHidden(app.packageName, !app.mdmHidden)}
                              className={`rounded-md border p-1.5 transition ${
                                app.mdmHidden
                                  ? 'border-emerald-200 bg-emerald-50 text-emerald-700 dark:border-emerald-500/30 dark:bg-emerald-500/15 dark:text-emerald-300'
                                  : 'border-gray-200 bg-white text-gray-500 hover:text-purple-600 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-400'
                              }`}
                              title={app.mdmHidden ? 'Réafficher' : 'Masquer (MDM)'}
                            >
                              {app.mdmHidden ? <Eye className="h-3.5 w-3.5" /> : <EyeOff className="h-3.5 w-3.5" />}
                            </button>
                          )}
                          {app.hasLauncher && !app.mdmHidden && (
                            <button
                              type="button"
                              onClick={() => void onLaunchApp(app.packageName)}
                              className="rounded-md border border-gray-200 bg-white p-1.5 text-gray-500 hover:text-gray-900 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-400"
                              title="Ouvrir sur le téléphone"
                            >
                              <ExternalLink className="h-3.5 w-3.5" />
                            </button>
                          )}
                          {!app.isSystem && !app.mdmHidden && (
                            <button
                              type="button"
                              onClick={() => void onUninstallApp(app.packageName)}
                              className="rounded-md border border-rose-200 bg-rose-50 p-1.5 text-rose-600 hover:bg-rose-100 dark:border-rose-500/30 dark:bg-rose-500/10 dark:text-rose-400"
                              title={isMdm ? 'Désinstallation silencieuse MDM' : 'Désinstaller'}
                            >
                              <Trash2 className="h-3.5 w-3.5" />
                            </button>
                          )}
                        </div>
                      </div>
                    );
                  })}
                </div>
              </div>
            </>
          )}
        </div>
      )}
    </div>
  );
};
