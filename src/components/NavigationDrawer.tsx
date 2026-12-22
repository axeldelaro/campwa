import React from 'react';
import {
  AppWindow,
  ArrowLeft,
  Battery,
  BatteryCharging,
  Bell,
  BellRing,
  Brain,
  Camera,
  Clock,
  Disc,
  Globe,
  Hand,
  Home,
  KeyRound,
  Layers,
  MapPin,
  MessageCircleHeart,
  MessageSquare,
  Moon,
  Phone,
  RefreshCw,
  ShieldAlert,
  ShieldCheck,
  Sliders,
  Smartphone,
  Sun,
  X,
  Zap,
} from 'lucide-react';
import type { DeviceTelemetry } from '../types/sentinel';
import { AdminHubLogoMark } from './HeaderBar';

export type DrawerTarget = {
  tab: 'home' | 'rules' | 'comms' | 'media' | 'device';
  sub?: string;
  innerSub?: string;
};

interface NavigationDrawerProps {
  open: boolean;
  onClose: () => void;
  deviceName: string;
  isOnline: boolean;
  isCachedPreview: boolean;
  p2pOpen: boolean;
  telemetry: DeviceTelemetry | null;
  activeAppName?: string | null;
  viewerTab: 'home' | 'rules' | 'comms' | 'media' | 'device';
  darkMode: boolean;
  pwaNotifsEnabled: boolean;
  pendingAlertsCount: number;
  sosUnreadCount: number;
  onNavigate: (target: DrawerTarget) => void;
  onToggleTheme: () => void;
  onTogglePwaNotifs: () => void;
  onRefreshAll: () => void;
  onSwitchDevice: () => void;
}

export const NavigationDrawer: React.FC<NavigationDrawerProps> = ({
  open,
  onClose,
  deviceName,
  isOnline,
  isCachedPreview,
  p2pOpen,
  telemetry,
  activeAppName,
  viewerTab,
  darkMode,
  pwaNotifsEnabled,
  pendingAlertsCount,
  sosUnreadCount,
  onNavigate,
  onToggleTheme,
  onTogglePwaNotifs,
  onRefreshAll,
  onSwitchDevice,
}) => {
  if (!open) return null;

  const go = (target: DrawerTarget) => {
    onNavigate(target);
    onClose();
  };

  return (
    <div
      className="fixed inset-0 z-50 flex bg-black/50 backdrop-blur-xs transition-opacity"
      onClick={onClose}
    >
      <aside
        className="flex h-full w-[86vw] max-w-[330px] flex-col border-r border-gray-200 bg-white shadow-2xl dark:border-white/[0.08] dark:bg-[#0f131b]"
        onClick={(e) => e.stopPropagation()}
      >
        {/* Top Brand & Close */}
        <div className="flex items-center justify-between border-b border-gray-100 px-4 py-3.5 pt-[max(0.875rem,env(safe-area-inset-top))] dark:border-white/[0.06]">
          <div className="flex items-center gap-2.5">
            <div className="flex h-8 w-8 items-center justify-center rounded-xl bg-slate-900 text-white sc-solid-white dark:bg-blue-600">
              <AdminHubLogoMark className="h-4.5 w-4.5" />
            </div>
            <div>
              <div className="text-sm font-bold tracking-tight text-gray-900 dark:text-white">
                AdminHub
              </div>
              <div className="text-[10px] font-medium text-gray-500 dark:text-gray-400">
                Menu rapide & sous-sections
              </div>
            </div>
          </div>
          <button
            type="button"
            onClick={onClose}
            className="inline-flex h-8 w-8 items-center justify-center rounded-xl text-gray-500 hover:bg-gray-100 dark:text-gray-400 dark:hover:bg-white/[0.06]"
            aria-label="Fermer le menu"
          >
            <X className="h-4.5 w-4.5" />
          </button>
        </div>

        {/* Active Device Summary Card */}
        <div className="border-b border-gray-100 p-3.5 dark:border-white/[0.06]">
          <div className="rounded-2xl border border-gray-200/80 bg-gray-50/80 p-3 dark:border-white/[0.07] dark:bg-white/[0.03]">
            <div className="flex items-center justify-between gap-2">
              <div className="flex min-w-0 items-center gap-2">
                <span
                  className={`h-2.5 w-2.5 shrink-0 rounded-full ${
                    isOnline ? 'bg-emerald-500' : isCachedPreview ? 'bg-amber-400' : 'bg-gray-400'
                  }`}
                />
                <span className="truncate text-xs font-bold text-gray-900 dark:text-white">
                  {deviceName}
                </span>
              </div>
              {p2pOpen && (
                <span className="inline-flex shrink-0 items-center gap-1 rounded-full bg-blue-50 px-2 py-0.5 text-[10px] font-semibold text-blue-700 dark:bg-blue-500/15 dark:text-blue-300">
                  <Zap className="h-2.5 w-2.5" />
                  P2P Direct
                </span>
              )}
            </div>

            <div className="sc-tabular mt-1.5 flex flex-wrap items-center gap-x-2.5 gap-y-1 text-[11px] text-gray-500 dark:text-gray-400">
              {telemetry && (
                <span className="inline-flex items-center gap-1">
                  {telemetry.isCharging ? (
                    <BatteryCharging className="h-3 w-3 text-emerald-500" />
                  ) : (
                    <Battery className="h-3 w-3" />
                  )}
                  {telemetry.batteryLevel}%
                </span>
              )}
              {telemetry?.networkType && <span>· {telemetry.networkType}</span>}
              {activeAppName && (
                <span className="truncate font-medium text-blue-600 dark:text-blue-400">
                  · {activeAppName}
                </span>
              )}
            </div>

            <div className="mt-2.5 flex items-center gap-1.5">
              <button
                type="button"
                onClick={() => {
                  onClose();
                  onSwitchDevice();
                }}
                className="inline-flex flex-1 items-center justify-center gap-1.5 rounded-xl border border-gray-200 bg-white py-1.5 text-[11px] font-semibold text-gray-700 transition hover:bg-gray-50 dark:border-white/10 dark:bg-[#131720] dark:text-gray-200"
              >
                <ArrowLeft className="h-3.5 w-3.5" />
                <span>Tous les appareils</span>
              </button>
              <button
                type="button"
                onClick={() => {
                  onRefreshAll();
                  onClose();
                }}
                className="inline-flex items-center justify-center gap-1 rounded-xl border border-gray-200 bg-white px-2.5 py-1.5 text-[11px] font-semibold text-gray-700 transition hover:bg-gray-50 dark:border-white/10 dark:bg-[#131720] dark:text-gray-200"
                title="Actualiser"
              >
                <RefreshCw className="h-3.5 w-3.5" />
              </button>
            </div>
          </div>
        </div>

        {/* Structured Sub-Menus Scroll Area */}
        <div className="flex-1 space-y-4 overflow-y-auto px-3 py-3.5 text-xs">
          {/* Group 1: Pilotage & Règles */}
          <div className="space-y-1">
            <div className="px-2.5 text-[10px] font-bold uppercase tracking-wider text-gray-400">
              Pilotage & Règles
            </div>
            <button
              type="button"
              onClick={() => go({ tab: 'home' })}
              className={`flex w-full items-center justify-between rounded-xl px-2.5 py-2 font-medium transition ${
                viewerTab === 'home'
                  ? 'bg-blue-50 text-blue-700 dark:bg-blue-500/15 dark:text-blue-300'
                  : 'text-gray-700 hover:bg-gray-100 dark:text-gray-200 dark:hover:bg-white/[0.04]'
              }`}
            >
              <span className="inline-flex items-center gap-2.5">
                <Home className="h-4 w-4 shrink-0" />
                <span>Vue d’ensemble & Modes</span>
              </span>
              {pendingAlertsCount > 0 && (
                <span className="rounded-full bg-rose-600 px-1.5 py-0.5 text-[10px] font-bold text-white sc-solid-white">
                  {pendingAlertsCount}
                </span>
              )}
            </button>
            <button
              type="button"
              onClick={() => go({ tab: 'rules', sub: 'time', innerSub: 'limit' })}
              className="flex w-full items-center gap-2.5 rounded-xl px-2.5 py-2 text-gray-700 transition hover:bg-gray-100 dark:text-gray-200 dark:hover:bg-white/[0.04]"
            >
              <Clock className="h-4 w-4 shrink-0 text-blue-600 dark:text-blue-400" />
              <span>Temps & Plannings horaires</span>
            </button>
            <button
              type="button"
              onClick={() => go({ tab: 'rules', sub: 'apps', innerSub: 'list' })}
              className="flex w-full items-center gap-2.5 rounded-xl px-2.5 py-2 text-gray-700 transition hover:bg-gray-100 dark:text-gray-200 dark:hover:bg-white/[0.04]"
            >
              <AppWindow className="h-4 w-4 shrink-0 text-blue-600 dark:text-blue-400" />
              <span>Applications & Anti-Scroll</span>
            </button>
            <button
              type="button"
              onClick={() => go({ tab: 'rules', sub: 'apps', innerSub: 'groups' })}
              className="flex w-full items-center gap-2.5 rounded-xl px-2.5 py-2 text-gray-700 transition hover:bg-gray-100 dark:text-gray-200 dark:hover:bg-white/[0.04]"
            >
              <Layers className="h-4 w-4 shrink-0 text-slate-500" />
              <span>Quotas cumulés par groupe</span>
            </button>
            <button
              type="button"
              onClick={() => go({ tab: 'rules', sub: 'web' })}
              className="flex w-full items-center gap-2.5 rounded-xl px-2.5 py-2 text-gray-700 transition hover:bg-gray-100 dark:text-gray-200 dark:hover:bg-white/[0.04]"
            >
              <Globe className="h-4 w-4 shrink-0 text-emerald-600 dark:text-emerald-400" />
              <span>Pare-feu DNS & Filtrage Web</span>
            </button>
          </div>

          {/* Group 2: Direct, Médias & Boîte Noire */}
          <div className="space-y-1">
            <div className="px-2.5 text-[10px] font-bold uppercase tracking-wider text-gray-400">
              Terrain, Écran & Médias
            </div>
            <button
              type="button"
              onClick={() => go({ tab: 'media', sub: 'live', innerSub: 'remote' })}
              className="flex w-full items-center justify-between rounded-xl bg-blue-50/80 px-2.5 py-2 font-semibold text-blue-700 transition hover:bg-blue-100 dark:bg-blue-500/15 dark:text-blue-300 dark:hover:bg-blue-500/20"
            >
              <span className="inline-flex items-center gap-2.5">
                <Hand className="h-4 w-4 shrink-0 text-blue-600 dark:text-blue-400" />
                <span>Télécommande Écran Pro</span>
              </span>
              <span className="rounded-md bg-blue-600 px-1.5 py-0.5 text-[9px] font-bold text-white sc-solid-white">
                MAX
              </span>
            </button>
            <button
              type="button"
              onClick={() => go({ tab: 'media', sub: 'live', innerSub: 'camera' })}
              className="flex w-full items-center gap-2.5 rounded-xl px-2.5 py-2 text-gray-700 transition hover:bg-gray-100 dark:text-gray-200 dark:hover:bg-white/[0.04]"
            >
              <Camera className="h-4 w-4 shrink-0 text-rose-500" />
              <span>Caméra & Talkie en direct</span>
            </button>
            <button
              type="button"
              onClick={() => go({ tab: 'media', sub: 'location' })}
              className="flex w-full items-center gap-2.5 rounded-xl px-2.5 py-2 text-gray-700 transition hover:bg-gray-100 dark:text-gray-200 dark:hover:bg-white/[0.04]"
            >
              <MapPin className="h-4 w-4 shrink-0 text-blue-600 dark:text-blue-400" />
              <span>Position GPS, Trajets & Zones</span>
            </button>
            <button
              type="button"
              onClick={() => go({ tab: 'media', sub: 'blackbox' })}
              className="flex w-full items-center gap-2.5 rounded-xl px-2.5 py-2 text-gray-700 transition hover:bg-gray-100 dark:text-gray-200 dark:hover:bg-white/[0.04]"
            >
              <Disc className="h-4 w-4 shrink-0 text-amber-500" />
              <span>Boîte noire Audio / Caméra hors-ligne</span>
            </button>
            <button
              type="button"
              onClick={() => go({ tab: 'media', sub: 'wallpaper' })}
              className="flex w-full items-center gap-2.5 rounded-xl px-2.5 py-2 text-gray-700 transition hover:bg-gray-100 dark:text-gray-200 dark:hover:bg-white/[0.04]"
            >
              <Smartphone className="h-4 w-4 shrink-0 text-slate-500" />
              <span>Fond d’écran à distance</span>
            </button>
          </div>

          {/* Group 3: Communications */}
          <div className="space-y-1">
            <div className="px-2.5 text-[10px] font-bold uppercase tracking-wider text-gray-400">
              Communications
            </div>
            <button
              type="button"
              onClick={() => go({ tab: 'comms', sub: 'chat' })}
              className="flex w-full items-center justify-between rounded-xl px-2.5 py-2 font-medium text-gray-700 transition hover:bg-gray-100 dark:text-gray-200 dark:hover:bg-white/[0.04]"
            >
              <span className="inline-flex items-center gap-2.5">
                <MessageCircleHeart className="h-4 w-4 shrink-0 text-rose-500" />
                <span>Chat Familial Chiffré & SOS</span>
              </span>
              {sosUnreadCount > 0 && (
                <span className="rounded-full bg-rose-600 px-1.5 py-0.5 text-[10px] font-bold text-white sc-solid-white">
                  {sosUnreadCount}
                </span>
              )}
            </button>
            <button
              type="button"
              onClick={() => go({ tab: 'comms', sub: 'sms' })}
              className="flex w-full items-center gap-2.5 rounded-xl px-2.5 py-2 text-gray-700 transition hover:bg-gray-100 dark:text-gray-200 dark:hover:bg-white/[0.04]"
            >
              <MessageSquare className="h-4 w-4 shrink-0 text-blue-600 dark:text-blue-400" />
              <span>Messages SMS</span>
            </button>
            <button
              type="button"
              onClick={() => go({ tab: 'comms', sub: 'calls' })}
              className="flex w-full items-center gap-2.5 rounded-xl px-2.5 py-2 text-gray-700 transition hover:bg-gray-100 dark:text-gray-200 dark:hover:bg-white/[0.04]"
            >
              <Phone className="h-4 w-4 shrink-0 text-emerald-600 dark:text-emerald-400" />
              <span>Journal & Filtrage d’appels</span>
            </button>
            <button
              type="button"
              onClick={() => go({ tab: 'comms', sub: 'social' })}
              className="flex w-full items-center gap-2.5 rounded-xl px-2.5 py-2 text-gray-700 transition hover:bg-gray-100 dark:text-gray-200 dark:hover:bg-white/[0.04]"
            >
              <Bell className="h-4 w-4 shrink-0 text-amber-500" />
              <span>Notifications Réseaux sociaux</span>
            </button>
          </div>

          {/* Group 4: Système & Sécurité */}
          <div className="space-y-1">
            <div className="px-2.5 text-[10px] font-bold uppercase tracking-wider text-gray-400">
              IA Locale, Appareil & Sécurité
            </div>
            <button
              type="button"
              onClick={() => go({ tab: 'device', sub: 'ai' })}
              className="flex w-full items-center justify-between rounded-xl bg-indigo-50/80 px-2.5 py-2 font-semibold text-indigo-700 transition hover:bg-indigo-100 dark:bg-indigo-500/15 dark:text-indigo-300 dark:hover:bg-indigo-500/20"
            >
              <span className="inline-flex items-center gap-2.5">
                <Brain className="h-4 w-4 shrink-0 text-indigo-600 dark:text-indigo-400" />
                <span>IA Locale Autonome</span>
              </span>
              <span className="rounded-md bg-indigo-600 px-1.5 py-0.5 text-[9px] font-bold text-white sc-solid-white">
                LLM
              </span>
            </button>
            <button
              type="button"
              onClick={() => go({ tab: 'device', sub: 'controls' })}
              className="flex w-full items-center gap-2.5 rounded-xl px-2.5 py-2 text-gray-700 transition hover:bg-gray-100 dark:text-gray-200 dark:hover:bg-white/[0.04]"
            >
              <Sliders className="h-4 w-4 shrink-0 text-blue-600 dark:text-blue-400" />
              <span>Audio, Sonnerie & Luminosité</span>
            </button>
            <button
              type="button"
              onClick={() => go({ tab: 'device', sub: 'security' })}
              className="flex w-full items-center gap-2.5 rounded-xl px-2.5 py-2 text-gray-700 transition hover:bg-gray-100 dark:text-gray-200 dark:hover:bg-white/[0.04]"
            >
              <KeyRound className="h-4 w-4 shrink-0 text-slate-500" />
              <span>Protection chirurgicale & Code PIN</span>
            </button>
            <button
              type="button"
              onClick={() => go({ tab: 'device', sub: 'emergency' })}
              className="flex w-full items-center gap-2.5 rounded-xl px-2.5 py-2 text-gray-700 transition hover:bg-gray-100 dark:text-gray-200 dark:hover:bg-white/[0.04]"
            >
              <ShieldAlert className="h-4 w-4 shrink-0 text-rose-500" />
              <span>Mode Perdu & Alertes Push</span>
            </button>
            <button
              type="button"
              onClick={() => go({ tab: 'device', sub: 'logs' })}
              className="flex w-full items-center gap-2.5 rounded-xl px-2.5 py-2 text-gray-700 transition hover:bg-gray-100 dark:text-gray-200 dark:hover:bg-white/[0.04]"
            >
              <ShieldCheck className="h-4 w-4 shrink-0 text-emerald-600 dark:text-emerald-400" />
              <span>Journal d’événements & Intrusions</span>
            </button>
          </div>
        </div>

        {/* Footer Preferences (#18 PWA Notifications + Theme) */}
        <div className="space-y-2 border-t border-gray-100 p-3 pb-[max(0.75rem,env(safe-area-inset-bottom))] dark:border-white/[0.06]">
          <button
            type="button"
            onClick={onTogglePwaNotifs}
            className="flex w-full items-center justify-between rounded-xl border border-gray-200 bg-gray-50/70 px-3 py-2 text-xs font-medium text-gray-800 transition hover:bg-gray-100 dark:border-white/[0.08] dark:bg-white/[0.03] dark:text-gray-200"
          >
            <span className="inline-flex items-center gap-2">
              <BellRing
                className={`h-3.5 w-3.5 ${
                  pwaNotifsEnabled ? 'text-blue-600 dark:text-blue-400' : 'text-gray-400'
                }`}
              />
              <span>Notifications système PWA</span>
            </span>
            <span className="sc-switch" data-checked={pwaNotifsEnabled ? 'true' : 'false'}>
              <span className="sc-switch-thumb" />
            </span>
          </button>

          <button
            type="button"
            onClick={onToggleTheme}
            className="flex w-full items-center justify-between rounded-xl border border-gray-200 bg-gray-50/70 px-3 py-2 text-xs font-medium text-gray-800 transition hover:bg-gray-100 dark:border-white/[0.08] dark:bg-white/[0.03] dark:text-gray-200"
          >
            <span className="inline-flex items-center gap-2">
              {darkMode ? (
                <Sun className="h-3.5 w-3.5 text-amber-400" />
              ) : (
                <Moon className="h-3.5 w-3.5 text-slate-600" />
              )}
              <span>{darkMode ? 'Mode sombre actif' : 'Mode clair actif'}</span>
            </span>
            <span className="text-[11px] font-semibold text-blue-600 dark:text-blue-400">
              Basculer
            </span>
          </button>
        </div>
      </aside>
    </div>
  );
};
