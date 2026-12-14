import React, { useEffect, useState } from 'react';
import {
  AlertTriangle,
  ChevronDown,
  ChevronUp,
  Clock,
  DownloadCloud,
  Eraser,
  ExternalLink,
  Eye,
  EyeOff,
  Lock,
  MessageSquareText,
  PauseCircle,
  Pin,
  PinOff,
  PlayCircle,
  Power,
  RefreshCw,
  Search,
  ShieldCheck,
  Sliders,
  Smartphone,
  Square,
  Sun,
  Trash2,
  Volume2,
  VolumeX,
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
  onMdmSetAppSuspended?: (
    packageName: string,
    suspended: boolean,
    message?: string
  ) => Promise<void>;
  onMdmForceStopApp?: (packageName: string) => Promise<void>;
  onMdmClearAppData?: (packageName: string) => Promise<void>;
  onMdmSetKioskApp?: (packageName: string) => Promise<void>;
  onMdmSetOtaPolicy?: (autoOtaEnabled: boolean, forceRebootOnUpdate: boolean) => Promise<void>;
  onMdmCheckUpdate?: () => Promise<void>;
  onMdmForceUpdate?: (forceReinstall?: boolean) => Promise<void>;
  onMdmSetRestriction?: (target: MdmRestrictionTarget, enabled: boolean) => Promise<void>;
  onMdmSetScreenTimeout?: (timeoutSec: number) => Promise<void>;
  onMdmSetLockMessage?: (lockMessage: string) => Promise<void>;
  onMdmLockNow?: () => Promise<void>;
  onMdmReboot?: () => Promise<void>;
  onMdmHardenAll?: () => Promise<void>;
}

const TIMEOUT_OPTIONS: Array<{ sec: number; label: string }> = [
  { sec: 0, label: 'Libre' },
  { sec: 15, label: '15s' },
  { sec: 30, label: '30s' },
  { sec: 60, label: '1m' },
  { sec: 120, label: '2m' },
  { sec: 300, label: '5m' },
];

const LATEST_APK_URL = 'https://github.com/axeldelaro/campwa/releases/latest/download/SentinelCam.apk';

export const SystemCommandCard: React.FC<SystemCommandCardProps> = ({
  data,
  loading,
  onRefresh,
  onSetVolume,
  onSetRinger,
  onSetBrightness,
  onLaunchApp,
  onUninstallApp,
  onMdmSetAppHidden,
  onMdmSetAppSuspended,
  onMdmForceStopApp,
  onMdmClearAppData,
  onMdmSetKioskApp,
  onMdmSetOtaPolicy,
  onMdmCheckUpdate,
  onMdmForceUpdate,
  onMdmSetRestriction,
  onMdmSetScreenTimeout,
  onMdmSetLockMessage,
  onMdmLockNow,
  onMdmReboot,
  onMdmHardenAll,
}) => {
  const [openSection, setOpenSection] = useState<string>('sec');
  const [appsOpen, setAppsOpen] = useState(false);
  const [audioOpen, setAudioOpen] = useState(false);
  const [appFilter, setAppFilter] = useState('');
  const [onlyFilter, setOnlyFilter] = useState<'all' | 'suspended' | 'hidden' | 'sideloaded'>('all');
  const [suspendMsg, setSuspendMsg] = useState('');
  const [lockMsgInput, setLockMsgInput] = useState('Appareil géré par l’administrateur');
  const [confirmReboot, setConfirmReboot] = useState(false);
  const [otaBusy, setOtaBusy] = useState(false);

  useEffect(() => {
    if (data?.mdmSuspendMessage !== undefined) {
      setSuspendMsg(data.mdmSuspendMessage);
    }
  }, [data?.mdmSuspendMessage]);

  useEffect(() => {
    if (data?.mdmLockScreenMessage !== undefined) {
      setLockMsgInput(data.mdmLockScreenMessage || 'Appareil géré par l’administrateur');
    }
  }, [data?.mdmLockScreenMessage]);

  useEffect(() => {
    if (!data && !loading) {
      void onRefresh();
    }
  }, [data, loading, onRefresh]);

  if (!data) {
    return (
      <div className="sc-card flex items-center justify-center gap-2 py-12 text-xs text-gray-500">
        <RefreshCw className="h-4 w-4 animate-spin" />
        <span>Chargement du MDM et du système…</span>
      </div>
    );
  }

  const apps = data.installedApps ?? [];
  const isMdm = Boolean(data.mdmDeviceOwner);
  const ota = data.otaStatus;
  const isLegacyApkWithoutOta = !ota;
  const kioskPkg = data.mdmKioskPackage || '';
  const otaInProgress =
    ota && ['checking', 'downloading', 'verifying', 'installing'].includes(ota.otaState);

  const sideloadCount = apps.filter((a) => a.sideloaded).length;
  const hiddenCount = apps.filter((a) => a.mdmHidden).length;
  const suspendedCount = apps.filter((a) => a.mdmSuspended).length;

  const filteredApps = apps.filter((a) => {
    if (onlyFilter === 'suspended' && !a.mdmSuspended) return false;
    if (onlyFilter === 'hidden' && !a.mdmHidden) return false;
    if (onlyFilter === 'sideloaded' && !a.sideloaded) return false;
    const q = appFilter.trim().toLowerCase();
    if (!q) return true;
    return a.appName.toLowerCase().includes(q) || a.packageName.toLowerCase().includes(q);
  });

  const mdmGroups: Array<{
    id: string;
    title: string;
    items: Array<{ key: MdmRestrictionTarget; label: string; active: boolean }>;
  }> = [
    {
      id: 'sec',
      title: 'Sécurité & Anti-désinstallation',
      items: [
        { key: 'apps_control', label: 'Bloquer Forcer l’arrêt & Effacer données', active: Boolean(data.mdmBlockAppsControl) },
        { key: 'uninstall_apps', label: 'Bloquer toute désinstallation', active: Boolean(data.mdmBlockUninstallApps) },
        { key: 'install_apps', label: 'Bloquer nouvelles installations', active: Boolean(data.mdmBlockInstallApps) },
        { key: 'unknown_sources', label: 'Bloquer APK hors Play Store', active: Boolean(data.mdmBlockUnknownSources) },
        { key: 'multi_user', label: 'Bloquer Invité, Second espace & Privé', active: Boolean(data.mdmBlockMultiUser) },
        { key: 'safe_boot', label: 'Bloquer mode sans échec', active: Boolean(data.mdmBlockSafeBoot) },
        { key: 'factory_reset', label: 'Bloquer réinitialisation usine', active: Boolean(data.mdmBlockFactoryReset) },
        { key: 'usb_debug', label: 'Bloquer USB / ADB / transfert PC', active: Boolean(data.mdmBlockUsbDebug) },
        { key: 'date_time', label: 'Verrouiller date & heure réseau', active: Boolean(data.mdmLockDateTime) },
        { key: 'block_modify_accounts', label: 'Verrouiller ajout/suppression de comptes', active: Boolean(data.mdmBlockModifyAccounts) },
        { key: 'block_config_credentials', label: 'Verrouiller certificats & identifiants', active: Boolean(data.mdmBlockConfigCredentials) },
        { key: 'block_network_reset', label: 'Bloquer réinitialisation réseau', active: Boolean(data.mdmBlockNetworkReset) },
      ],
    },
    {
      id: 'net',
      title: 'Réseau, VPN & Communications',
      items: [
        { key: 'always_on_vpn', label: 'Verrouiller DNS/VPN Always-On', active: Boolean(data.mdmAlwaysOnVpn) },
        { key: 'vpn_dns', label: 'Bloquer modif. VPN & DNS privé', active: Boolean(data.mdmBlockVpnDns) },
        { key: 'airplane_mode', label: 'Bloquer Mode Avion', active: Boolean(data.mdmBlockAirplaneMode) },
        { key: 'block_wifi', label: 'Verrouiller réglages Wi-Fi', active: Boolean(data.mdmBlockWifi) },
        { key: 'tethering', label: 'Bloquer partage de connexion', active: Boolean(data.mdmBlockTethering) },
        { key: 'block_config_mobile', label: 'Verrouiller réseaux mobiles (SIM / APN)', active: Boolean(data.mdmBlockConfigMobile) },
        { key: 'block_data_roaming', label: 'Bloquer itinérance données (roaming)', active: Boolean(data.mdmBlockDataRoaming) },
        { key: 'block_bluetooth', label: 'Désactiver Bluetooth', active: Boolean(data.mdmBlockBluetooth) },
        { key: 'block_nfc', label: 'Bloquer partage NFC', active: Boolean(data.mdmBlockNfc) },
        { key: 'block_sms', label: 'Bloquer SMS', active: Boolean(data.mdmBlockSms) },
        { key: 'block_calls', label: 'Bloquer appels sortants', active: Boolean(data.mdmBlockCalls) },
      ],
    },
    {
      id: 'hw',
      title: 'Matériel, Caméra, Audio & Écran',
      items: [
        { key: 'camera', label: 'Désactiver caméra système (MDM)', active: Boolean(data.mdmDisableCamera) },
        { key: 'status_bar', label: 'Désactiver barre d’état & tuiles', active: Boolean(data.mdmDisableStatusBar) },
        { key: 'screenshots', label: 'Bloquer captures d’écran', active: Boolean(data.mdmBlockScreenshots) },
        { key: 'mute_mic', label: 'Couper micro système', active: Boolean(data.mdmMuteMic) },
        { key: 'mute_master_volume', label: 'Muet global forcé (tout audio coupé)', active: Boolean(data.mdmMuteMasterVolume) },
        { key: 'block_volume', label: 'Verrouiller boutons volume', active: Boolean(data.mdmBlockVolume) },
        { key: 'lock_keyguard_camera', label: 'Bloquer caméra & notifs écran verrouillé', active: Boolean(data.mdmLockKeyguardCamera) },
        { key: 'disable_keyguard', label: 'Désactiver écran de verrouillage (si sans PIN)', active: Boolean(data.mdmDisableKeyguard) },
        { key: 'keep_screen_on_plugged', label: 'Garder écran allumé en charge', active: Boolean(data.mdmKeepScreenOnPlugged) },
        { key: 'block_config_brightness', label: 'Verrouiller réglage luminosité', active: Boolean(data.mdmBlockConfigBrightness) },
        { key: 'block_config_screen_timeout', label: 'Verrouiller délai mise en veille', active: Boolean(data.mdmBlockConfigScreenTimeout) },
        { key: 'block_ambient_display', label: 'Désactiver écran Always-On / ambiant', active: Boolean(data.mdmBlockAmbientDisplay) },
        { key: 'wallpaper', label: 'Verrouiller fond d’écran', active: Boolean(data.mdmLockWallpaper) },
        { key: 'usb_media', label: 'Bloquer USB OTG / SD & Partage BT', active: Boolean(data.mdmBlockUsbMedia) },
      ],
    },
    {
      id: 'priv',
      title: 'Confidentialité & Système',
      items: [
        { key: 'location', label: 'Verrouiller réglages GPS / Localisation', active: Boolean(data.mdmLockLocation) },
        { key: 'block_share_location', label: 'Bloquer partage position aux applis tierces', active: Boolean(data.mdmBlockShareLocation) },
        { key: 'block_autofill', label: 'Désactiver saisie automatique (Autofill)', active: Boolean(data.mdmBlockAutofill) },
        { key: 'block_create_windows', label: 'Bloquer fenêtres flottantes & bulles', active: Boolean(data.mdmBlockCreateWindows) },
        { key: 'block_print', label: 'Bloquer impression', active: Boolean(data.mdmBlockPrint) },
        { key: 'block_content_capture', label: 'Bloquer capture intelligente contenu', active: Boolean(data.mdmBlockContentCapture) },
      ],
    },
  ];

  const totalPolicies = mdmGroups.reduce((acc, g) => acc + g.items.length, 0);

  return (
    <div className="space-y-3.5">
      {/* ==================== CARD 1: DEVICE STATUS & QUICK MDM ACTIONS ==================== */}
      <div className="sc-card space-y-3.5 p-4">
        <div className="flex items-center justify-between gap-2">
          <div className="min-w-0">
            <div className="flex items-center gap-2">
              <span className="truncate text-sm font-semibold text-gray-900 dark:text-white">
                {data.model || 'Appareil Android'}
              </span>
              <span
                className={`shrink-0 rounded-md px-1.5 py-0.5 text-[10px] font-semibold ${
                  isMdm
                    ? 'bg-emerald-50 text-emerald-700 dark:bg-emerald-500/15 dark:text-emerald-300'
                    : 'bg-amber-50 text-amber-700 dark:bg-amber-500/15 dark:text-amber-300'
                }`}
              >
                {isMdm ? 'MDM Actif' : 'Sans MDM'}
              </span>
            </div>
            <div className="sc-tabular mt-0.5 truncate text-xs text-gray-500 dark:text-gray-400">
              Android {data.androidVersion} · {data.wifiSummary} · {(data.freeStorageMb / 1024).toFixed(1)} Go libres
            </div>
          </div>
          <button
            type="button"
            disabled={loading}
            onClick={() => void onRefresh()}
            className="inline-flex h-8 w-8 shrink-0 items-center justify-center rounded-lg border border-gray-200 bg-white text-gray-600 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-300"
            aria-label="Actualiser"
          >
            <RefreshCw className={`h-3.5 w-3.5 ${loading ? 'animate-spin' : ''}`} />
          </button>
        </div>

        {!isMdm && (
          <div className="rounded-xl border border-amber-200 bg-amber-50 px-3 py-2 text-xs text-amber-800 dark:border-amber-500/25 dark:bg-amber-500/10 dark:text-amber-200">
            Enrôlez l’appareil par <strong>QR Appareil Géré</strong> pour activer les {totalPolicies} politiques MDM, le mode Kiosque et les mises à jour auto.
          </div>
        )}

        {isMdm && kioskPkg && (
          <div className="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-blue-200 bg-blue-50 px-3 py-2.5 text-xs text-blue-900 dark:border-blue-500/30 dark:bg-blue-500/10 dark:text-blue-200">
            <span className="truncate">
              <strong>Mode Kiosque :</strong> {kioskPkg}
            </span>
            {onMdmSetKioskApp && (
              <button
                type="button"
                onClick={() => void onMdmSetKioskApp('')}
                className="inline-flex shrink-0 items-center gap-1 rounded-lg bg-blue-600 px-2.5 py-1 text-xs font-semibold text-white sc-solid-white"
              >
                <PinOff className="h-3.5 w-3.5" />
                Quitter
              </button>
            )}
          </div>
        )}

        {/* 3 Clean Action Buttons */}
        <div className="grid grid-cols-3 gap-2">
          <button
            type="button"
            disabled={!isMdm || !onMdmHardenAll}
            onClick={() => void onMdmHardenAll?.()}
            className="inline-flex items-center justify-center gap-1.5 rounded-xl bg-slate-900 py-2.5 text-xs font-semibold text-white sc-solid-white disabled:opacity-35 dark:bg-blue-600"
          >
            <ShieldCheck className="h-3.5 w-3.5 shrink-0" />
            <span className="truncate">Durcir</span>
          </button>

          <button
            type="button"
            disabled={!onMdmLockNow}
            onClick={() => void onMdmLockNow?.()}
            className="inline-flex items-center justify-center gap-1.5 rounded-xl border border-gray-200 bg-white py-2.5 text-xs font-semibold text-gray-800 disabled:opacity-35 dark:border-white/10 dark:bg-white/[0.04] dark:text-white"
          >
            <Lock className="h-3.5 w-3.5 shrink-0" />
            <span className="truncate">Verrouiller</span>
          </button>

          {confirmReboot ? (
            <button
              type="button"
              onClick={() => {
                setConfirmReboot(false);
                void onMdmReboot?.();
              }}
              className="inline-flex items-center justify-center gap-1 rounded-xl bg-rose-600 py-2.5 text-xs font-semibold text-white sc-solid-white"
            >
              Confirmer
            </button>
          ) : (
            <button
              type="button"
              disabled={!isMdm || !onMdmReboot}
              onClick={() => setConfirmReboot(true)}
              className="inline-flex items-center justify-center gap-1.5 rounded-xl border border-rose-200 bg-rose-50 py-2.5 text-xs font-semibold text-rose-700 disabled:opacity-35 dark:border-rose-500/30 dark:bg-rose-500/10 dark:text-rose-300"
            >
              <Power className="h-3.5 w-3.5 shrink-0" />
              <span className="truncate">Reboot</span>
            </button>
          )}
        </div>
      </div>

      {/* ==================== CARD 2: MDM AUTO-UPDATE & FORCED REBOOT ==================== */}
      <div className="sc-card overflow-hidden">
        <div className="space-y-3 p-4">
          <div className="flex items-start justify-between gap-2">
            <div className="flex items-start gap-2.5">
              <div className="flex h-9 w-9 shrink-0 items-center justify-center rounded-xl bg-blue-50 text-blue-600 dark:bg-blue-500/15 dark:text-blue-400">
                <DownloadCloud className="h-4 w-4" />
              </div>
              <div>
                <div className="text-sm font-semibold text-gray-900 dark:text-white">
                  Mises à jour à distance (MDM)
                </div>
                <div className="sc-tabular mt-0.5 flex flex-wrap items-center gap-1.5 text-xs text-gray-500 dark:text-gray-400">
                  <span>
                    {isLegacyApkWithoutOta
                      ? 'Ancienne version (< v29)'
                      : `v${ota.installedVersionName} (code ${ota.installedVersionCode})`}
                  </span>
                  {ota?.latestReleaseTag && (
                    <span
                      className={`rounded px-1.5 py-0.5 font-mono text-[10px] font-semibold ${
                        ota.updateAvailable
                          ? 'bg-blue-600 text-white sc-solid-white'
                          : 'bg-emerald-50 text-emerald-700 dark:bg-emerald-500/15 dark:text-emerald-300'
                      }`}
                    >
                      {ota.updateAvailable ? `Dispo : ${ota.latestReleaseTag}` : ota.latestReleaseTag}
                    </span>
                  )}
                </div>
              </div>
            </div>
          </div>

          {isLegacyApkWithoutOta && (
            <div className="space-y-2 rounded-xl border border-amber-200 bg-amber-50 p-3 text-xs text-amber-900 dark:border-amber-500/30 dark:bg-amber-500/10 dark:text-amber-200">
              <div className="flex items-start gap-2">
                <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0 text-amber-600" />
                <div>
                  <strong>Ancienne version détectée sur l’appareil</strong> : cette version ne contient
                  pas encore le moteur de mise à jour silencieuse OTA. Installez l’APK AdminHub v31 une
                  seule fois sur l’appareil, puis toutes les futures mises à jour se feront à distance
                  et automatiquement au redémarrage.
                </div>
              </div>
              <a
                href={LATEST_APK_URL}
                target="_blank"
                rel="noopener noreferrer"
                className="inline-flex items-center gap-1.5 rounded-lg bg-amber-600 px-3 py-1.5 text-[11px] font-semibold text-white sc-solid-white hover:bg-amber-700"
              >
                <DownloadCloud className="h-3.5 w-3.5" />
                Télécharger l’APK v31
              </a>
            </div>
          )}

          {ota?.otaMessage && (
            <div className="space-y-1.5">
              <div className="flex items-center justify-between gap-2 text-xs text-gray-600 dark:text-gray-300">
                <span className="leading-snug">{ota.otaMessage}</span>
                {otaInProgress && (
                  <span className="sc-tabular shrink-0 font-mono font-semibold">
                    {ota.otaProgressPct}%
                  </span>
                )}
              </div>
              {otaInProgress && (
                <div className="h-1.5 w-full overflow-hidden rounded-full bg-gray-100 dark:bg-white/10">
                  <div
                    className="h-full rounded-full bg-blue-600 transition-all"
                    style={{ width: `${Math.max(8, ota.otaProgressPct)}%` }}
                  />
                </div>
              )}
            </div>
          )}

          <div className="grid grid-cols-2 gap-2">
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
                className="rounded-xl border border-gray-200 bg-white py-2 text-xs font-semibold text-gray-800 disabled:opacity-40 dark:border-white/10 dark:bg-white/[0.04] dark:text-white"
              >
                Vérifier
              </button>
            )}
            {onMdmForceUpdate && (
              <button
                type="button"
                disabled={!isMdm || otaBusy || Boolean(otaInProgress)}
                onClick={async () => {
                  setOtaBusy(true);
                  try {
                    await onMdmForceUpdate(true);
                  } finally {
                    setOtaBusy(false);
                  }
                }}
                className="rounded-xl bg-blue-600 py-2 text-xs font-semibold text-white sc-solid-white disabled:opacity-40"
              >
                {otaInProgress ? 'Installation…' : 'Mettre à jour'}
              </button>
            )}
          </div>
        </div>

        <div className="divide-y divide-gray-100 border-t border-gray-100 dark:divide-white/[0.06] dark:border-white/[0.06]">
          <button
            type="button"
            disabled={!isMdm || !onMdmSetOtaPolicy}
            onClick={() =>
              void onMdmSetOtaPolicy?.(
                !(ota?.autoOtaEnabled ?? true),
                ota?.forceRebootOnUpdate ?? true
              )
            }
            className="flex w-full items-center justify-between gap-3 px-4 py-3 text-left disabled:opacity-45"
          >
            <div>
              <div className="text-xs font-medium text-gray-900 dark:text-white">
                Mise à jour auto au redémarrage
              </div>
              <div className="text-[11px] text-gray-500 dark:text-gray-400">
                Vérifie et installe silencieusement chaque nouvelle version dès le boot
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
            className="flex w-full items-center justify-between gap-3 px-4 py-3 text-left disabled:opacity-45"
          >
            <div>
              <div className="text-xs font-medium text-gray-900 dark:text-white">
                Redémarrage imposé si mise à jour
              </div>
              <div className="text-[11px] text-gray-500 dark:text-gray-400">
                Redémarre le téléphone dès que la version change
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

      {/* ==================== CARD 3: 43 OFFICIAL MDM RESTRICTIONS IN 4 CLEAN ACCORDIONS ==================== */}
      <div className="space-y-2.5">
        {mdmGroups.map((group) => {
          const isOpen = openSection === group.id;
          const activeCount = group.items.filter((i) => i.active).length;
          return (
            <div key={group.id} className="sc-card overflow-hidden">
              <button
                type="button"
                onClick={() => setOpenSection(isOpen ? '' : group.id)}
                className="flex w-full items-center justify-between gap-3 px-4 py-3.5 text-left transition hover:bg-gray-50 dark:hover:bg-white/[0.02]"
              >
                <div className="flex items-center gap-2">
                  <span className="text-xs font-semibold text-gray-900 dark:text-white">
                    {group.title}
                  </span>
                  <span className="sc-tabular rounded-md bg-gray-100 px-1.5 py-0.5 text-[10px] font-semibold text-gray-600 dark:bg-white/[0.07] dark:text-gray-300">
                    {activeCount}/{group.items.length}
                  </span>
                </div>
                {isOpen ? (
                  <ChevronUp className="h-4 w-4 text-gray-400" />
                ) : (
                  <ChevronDown className="h-4 w-4 text-gray-400" />
                )}
              </button>

              {isOpen && (
                <div className="divide-y divide-gray-100 border-t border-gray-100 dark:divide-white/[0.05] dark:border-white/[0.06]">
                  {group.items.map((item) => (
                    <button
                      key={item.key}
                      type="button"
                      disabled={!isMdm || !onMdmSetRestriction}
                      onClick={() => void onMdmSetRestriction?.(item.key, !item.active)}
                      className="flex w-full items-center justify-between gap-3 px-4 py-3 text-left text-xs transition hover:bg-gray-50 disabled:opacity-45 dark:hover:bg-white/[0.02]"
                    >
                      <span className="font-medium text-gray-800 dark:text-gray-200">
                        {item.label}
                      </span>
                      <span className="sc-switch" data-checked={item.active ? 'true' : 'false'}>
                        <span className="sc-switch-thumb" />
                      </span>
                    </button>
                  ))}

                  {group.id === 'hw' && (
                    <div className="space-y-2 p-4">
                      <div className="flex items-center justify-between text-xs">
                        <span className="inline-flex items-center gap-1.5 font-medium text-gray-700 dark:text-gray-300">
                          <Clock className="h-3.5 w-3.5 text-gray-400" />
                          Mise en veille max
                        </span>
                        <span className="sc-tabular font-mono font-medium text-blue-600 dark:text-blue-400">
                          {(data.mdmMaxScreenTimeoutSec ?? 0) > 0
                            ? `${data.mdmMaxScreenTimeoutSec}s`
                            : 'Libre'}
                        </span>
                      </div>
                      <div className="sc-segment grid-cols-6">
                        {TIMEOUT_OPTIONS.map((opt) => (
                          <button
                            key={opt.sec}
                            type="button"
                            disabled={!isMdm || !onMdmSetScreenTimeout}
                            onClick={() => void onMdmSetScreenTimeout?.(opt.sec)}
                            className={`rounded-lg py-1.5 text-[11px] font-medium disabled:opacity-40 ${
                              (data.mdmMaxScreenTimeoutSec ?? 0) === opt.sec
                                ? 'bg-white text-gray-900 shadow-sm dark:bg-[#232a38] dark:text-white'
                                : 'text-gray-500 dark:text-gray-400'
                            }`}
                          >
                            {opt.label}
                          </button>
                        ))}
                      </div>
                    </div>
                  )}

                  {group.id === 'priv' && isMdm && onMdmSetLockMessage && (
                    <div className="space-y-2 p-4">
                      <div className="flex items-center gap-1.5 text-xs font-medium text-gray-700 dark:text-gray-300">
                        <MessageSquareText className="h-3.5 w-3.5 text-gray-400" />
                        <span>Mention sur l’écran de verrouillage (MDM)</span>
                      </div>
                      <form
                        onSubmit={(e) => {
                          e.preventDefault();
                          void onMdmSetLockMessage(lockMsgInput);
                        }}
                        className="flex gap-2"
                      >
                        <input
                          type="text"
                          maxLength={140}
                          value={lockMsgInput}
                          onChange={(e) => setLockMsgInput(e.target.value)}
                          placeholder="Appareil géré par l’administrateur"
                          className="min-w-0 flex-1 rounded-xl border border-gray-200 bg-gray-50 px-3 py-2 text-xs text-gray-900 placeholder-gray-400 focus:border-blue-500 focus:bg-white focus:outline-none dark:border-white/10 dark:bg-white/[0.04] dark:text-white"
                        />
                        <button
                          type="submit"
                          className="shrink-0 rounded-xl bg-slate-900 px-3 py-2 text-xs font-semibold text-white sc-solid-white dark:bg-blue-600"
                        >
                          Appliquer
                        </button>
                      </form>
                    </div>
                  )}
                </div>
              )}
            </div>
          );
        })}
      </div>

      {/* ==================== CARD 4: MDM APPS MANAGER (ACCORDION) ==================== */}
      <div className="sc-card overflow-hidden">
        <button
          type="button"
          onClick={() => setAppsOpen((v) => !v)}
          className="flex w-full items-center justify-between gap-3 px-4 py-3.5 text-left transition hover:bg-gray-50 dark:hover:bg-white/[0.02]"
        >
          <div className="flex items-center gap-2.5">
            <Smartphone className="h-4 w-4 text-blue-600 dark:text-blue-400" />
            <div>
              <div className="text-xs font-semibold text-gray-900 dark:text-white">
                Applications MDM ({apps.length})
              </div>
              <div className="text-[11px] text-gray-500 dark:text-gray-400">
                Suspendre, masquer, Kiosque, fermer, effacer données, supprimer
              </div>
            </div>
          </div>
          {appsOpen ? (
            <ChevronUp className="h-4 w-4 text-gray-400" />
          ) : (
            <ChevronDown className="h-4 w-4 text-gray-400" />
          )}
        </button>

        {appsOpen && (
          <div className="space-y-3 border-t border-gray-100 p-4 dark:border-white/[0.06]">
            {/* Filter Pills */}
            <div className="flex flex-wrap gap-1.5">
              {(
                [
                  { id: 'all', label: `Toutes (${apps.length})` },
                  ...(suspendedCount > 0 ? [{ id: 'suspended', label: `Suspendues (${suspendedCount})` }] : []),
                  ...(hiddenCount > 0 ? [{ id: 'hidden', label: `Masquées (${hiddenCount})` }] : []),
                  ...(sideloadCount > 0 ? [{ id: 'sideloaded', label: `Hors Store (${sideloadCount})` }] : []),
                ] as Array<{ id: 'all' | 'suspended' | 'hidden' | 'sideloaded'; label: string }>
              ).map((f) => (
                <button
                  key={f.id}
                  type="button"
                  onClick={() => setOnlyFilter(f.id)}
                  className={`rounded-lg border px-2.5 py-1 text-xs font-medium ${
                    onlyFilter === f.id
                      ? 'border-blue-600 bg-blue-600 text-white sc-solid-white'
                      : 'border-gray-200 bg-white text-gray-600 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-300'
                  }`}
                >
                  {f.label}
                </button>
              ))}
            </div>

            {isMdm && onMdmSetAppSuspended && (
              <input
                type="text"
                maxLength={140}
                value={suspendMsg}
                onChange={(e) => setSuspendMsg(e.target.value)}
                placeholder="Message sur appli suspendue (optionnel)"
                className="w-full rounded-xl border border-gray-200 bg-gray-50 px-3 py-2 text-xs text-gray-900 placeholder-gray-400 focus:border-blue-500 focus:bg-white focus:outline-none dark:border-white/10 dark:bg-white/[0.04] dark:text-white"
              />
            )}

            <div className="relative">
              <Search className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-gray-400" />
              <input
                type="text"
                value={appFilter}
                onChange={(e) => setAppFilter(e.target.value)}
                placeholder="Rechercher une application…"
                className="w-full rounded-xl border border-gray-200 bg-gray-50 py-2.5 pl-9 pr-3 text-xs text-gray-900 placeholder-gray-400 focus:border-blue-500 focus:bg-white focus:outline-none dark:border-white/10 dark:bg-white/[0.04] dark:text-white"
              />
            </div>

            <div className="max-h-96 divide-y divide-gray-100 overflow-y-auto rounded-xl border border-gray-200 bg-white dark:divide-white/[0.05] dark:border-white/[0.08] dark:bg-white/[0.02]">
              {filteredApps.slice(0, 80).map((app) => {
                const isPinnedKiosk = kioskPkg === app.packageName;
                return (
                  <div key={app.packageName} className="space-y-2 px-3.5 py-3 text-xs">
                    <div className="flex items-center justify-between gap-2">
                      <div className="min-w-0">
                        <div className="flex flex-wrap items-center gap-1.5">
                          <span
                            className={`truncate font-semibold ${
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
                        </div>
                        <div className="truncate text-[11px] text-gray-400">{app.packageName}</div>
                      </div>
                    </div>

                    {/* Clean Wrapping Mobile Action Chips — Zero Horizontal Overflow! */}
                    <div className="flex flex-wrap items-center gap-1.5">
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
                          className="inline-flex items-center gap-1 rounded-lg border border-gray-200 bg-gray-50 px-2.5 py-1 text-[11px] font-medium text-gray-700 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200"
                        >
                          {app.mdmSuspended ? (
                            <>
                              <PlayCircle className="h-3.5 w-3.5 text-emerald-600" />
                              Réactiver
                            </>
                          ) : (
                            <>
                              <PauseCircle className="h-3.5 w-3.5 text-blue-600" />
                              Suspendre
                            </>
                          )}
                        </button>
                      )}
                      {isMdm && onMdmSetAppHidden && (
                        <button
                          type="button"
                          onClick={() => void onMdmSetAppHidden(app.packageName, !app.mdmHidden)}
                          className="inline-flex items-center gap-1 rounded-lg border border-gray-200 bg-gray-50 px-2.5 py-1 text-[11px] font-medium text-gray-700 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200"
                        >
                          {app.mdmHidden ? (
                            <>
                              <Eye className="h-3.5 w-3.5 text-emerald-600" />
                              Afficher
                            </>
                          ) : (
                            <>
                              <EyeOff className="h-3.5 w-3.5 text-purple-600" />
                              Masquer
                            </>
                          )}
                        </button>
                      )}
                      {isMdm && onMdmSetKioskApp && app.hasLauncher && !app.mdmHidden && (
                        <button
                          type="button"
                          onClick={() => void onMdmSetKioskApp(isPinnedKiosk ? '' : app.packageName)}
                          className={`inline-flex items-center gap-1 rounded-lg border px-2.5 py-1 text-[11px] font-medium ${
                            isPinnedKiosk
                              ? 'border-blue-600 bg-blue-600 text-white sc-solid-white'
                              : 'border-gray-200 bg-gray-50 text-gray-700 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200'
                          }`}
                        >
                          {isPinnedKiosk ? <PinOff className="h-3.5 w-3.5" /> : <Pin className="h-3.5 w-3.5" />}
                          {isPinnedKiosk ? 'Fin Kiosque' : 'Kiosque'}
                        </button>
                      )}
                      {onMdmForceStopApp && !app.mdmHidden && (
                        <button
                          type="button"
                          onClick={() => void onMdmForceStopApp(app.packageName)}
                          className="inline-flex items-center gap-1 rounded-lg border border-gray-200 bg-gray-50 px-2.5 py-1 text-[11px] font-medium text-gray-700 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200"
                        >
                          <Square className="h-3 w-3 text-amber-600" />
                          Fermer
                        </button>
                      )}
                      {isMdm && onMdmClearAppData && !app.isSystem && !app.mdmHidden && (
                        <button
                          type="button"
                          onClick={() => void onMdmClearAppData(app.packageName)}
                          className="inline-flex items-center gap-1 rounded-lg border border-gray-200 bg-gray-50 px-2.5 py-1 text-[11px] font-medium text-gray-700 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200"
                        >
                          <Eraser className="h-3 w-3 text-slate-500" />
                          Effacer données
                        </button>
                      )}
                      {app.hasLauncher && !app.mdmHidden && (
                        <button
                          type="button"
                          onClick={() => void onLaunchApp(app.packageName)}
                          className="inline-flex items-center gap-1 rounded-lg border border-gray-200 bg-gray-50 px-2.5 py-1 text-[11px] font-medium text-gray-700 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200"
                        >
                          <ExternalLink className="h-3 w-3" />
                          Ouvrir
                        </button>
                      )}
                      {!app.isSystem && !app.mdmHidden && (
                        <button
                          type="button"
                          onClick={() => void onUninstallApp(app.packageName)}
                          className="inline-flex items-center gap-1 rounded-lg border border-rose-200 bg-rose-50 px-2.5 py-1 text-[11px] font-medium text-rose-700 dark:border-rose-500/30 dark:bg-rose-500/10 dark:text-rose-300"
                        >
                          <Trash2 className="h-3 w-3" />
                          Supprimer
                        </button>
                      )}
                    </div>
                  </div>
                );
              })}
            </div>
          </div>
        )}
      </div>

      {/* ==================== CARD 5: AUDIO & BRIGHTNESS (ACCORDION) ==================== */}
      <div className="sc-card overflow-hidden">
        <button
          type="button"
          onClick={() => setAudioOpen((v) => !v)}
          className="flex w-full items-center justify-between gap-3 px-4 py-3.5 text-left transition hover:bg-gray-50 dark:hover:bg-white/[0.02]"
        >
          <div className="flex items-center gap-2.5">
            <Sliders className="h-4 w-4 text-gray-500" />
            <div>
              <div className="text-xs font-semibold text-gray-900 dark:text-white">
                Sonnerie, Volumes & Luminosité
              </div>
              <div className="sc-tabular text-[11px] text-gray-500 dark:text-gray-400">
                Média {data.volumeMusic}% · Sonnerie {data.volumeRing}% · Écran {data.brightnessPct}%
              </div>
            </div>
          </div>
          {audioOpen ? (
            <ChevronUp className="h-4 w-4 text-gray-400" />
          ) : (
            <ChevronDown className="h-4 w-4 text-gray-400" />
          )}
        </button>

        {audioOpen && (
          <div className="space-y-3.5 border-t border-gray-100 p-4 dark:border-white/[0.06]">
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
                  className={`inline-flex items-center justify-center gap-1.5 rounded-lg py-2 text-xs font-medium ${
                    data.ringerMode === id
                      ? 'bg-white text-gray-900 shadow-sm dark:bg-[#232a38] dark:text-white'
                      : 'text-gray-500 dark:text-gray-400'
                  }`}
                >
                  <Icon className="h-3.5 w-3.5" />
                  <span>{label}</span>
                </button>
              ))}
            </div>

            {(
              [
                { key: 'music', label: 'Volume Média', value: data.volumeMusic },
                { key: 'ring', label: 'Volume Sonnerie', value: data.volumeRing },
                { key: 'alarm', label: 'Volume Alarme', value: data.volumeAlarm },
              ] as const
            ).map((v) => (
              <div key={v.key} className="space-y-1">
                <div className="flex justify-between text-xs">
                  <span className="text-gray-700 dark:text-gray-300">{v.label}</span>
                  <span className="sc-tabular font-mono text-gray-500">{v.value}%</span>
                </div>
                <input
                  type="range"
                  min={0}
                  max={100}
                  value={v.value}
                  onChange={(e) => void onSetVolume(v.key, Number(e.target.value))}
                  className="h-1.5 w-full accent-blue-600"
                />
              </div>
            ))}

            <div className="space-y-1 border-t border-gray-100 pt-3 dark:border-white/[0.06]">
              <div className="flex justify-between text-xs">
                <span className="inline-flex items-center gap-1.5 text-gray-700 dark:text-gray-300">
                  <Sun className="h-3.5 w-3.5 text-amber-500" />
                  Luminosité écran
                </span>
                <span className="sc-tabular font-mono text-gray-500">{data.brightnessPct}%</span>
              </div>
              <input
                type="range"
                min={5}
                max={100}
                value={data.brightnessPct}
                onChange={(e) => void onSetBrightness(Number(e.target.value))}
                className="h-1.5 w-full accent-amber-500"
              />
            </div>
          </div>
        )}
      </div>
    </div>
  );
};
