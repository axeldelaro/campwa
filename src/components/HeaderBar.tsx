import React, { useEffect, useState } from 'react';
import { Download, Moon, Sun } from 'lucide-react';
import type { BrokerHealth } from '../services/signalingService';

interface BeforeInstallPromptEvent extends Event {
  prompt: () => Promise<void>;
  userChoice: Promise<{ outcome: 'accepted' | 'dismissed' }>;
}

interface HeaderBarProps {
  isNativeAndroid: boolean;
  brokerConnected: boolean;
  brokers?: BrokerHealth[];
  onReconnectBrokers?: () => void;
  apkDownloadUrl: string;
}

const THEME_KEY = 'sentinelcam_ui_theme_v27';

export const AdminHubLogoMark: React.FC<{ className?: string }> = ({ className = 'h-4 w-4' }) => (
  <svg viewBox="0 0 64 64" fill="none" className={className} aria-hidden="true">
    <path
      d="M32 6 L54 18.8 L54 45.2 L32 58 L10 45.2 L10 18.8 Z"
      stroke="currentColor"
      strokeWidth="4.2"
      strokeLinejoin="round"
    />
    <line x1="21" y1="24" x2="43" y2="24" stroke="#38bdf8" strokeWidth="3.8" strokeLinecap="round" />
    <circle cx="36" cy="24" r="3.8" fill="currentColor" />
    <line x1="21" y1="32" x2="43" y2="32" stroke="#94a3b8" strokeWidth="3.8" strokeLinecap="round" />
    <circle cx="27" cy="32" r="3.8" fill="#38bdf8" />
    <line x1="21" y1="40" x2="43" y2="40" stroke="#38bdf8" strokeWidth="3.8" strokeLinecap="round" />
    <circle cx="38" cy="40" r="3.8" fill="currentColor" />
  </svg>
);

export const HeaderBar: React.FC<HeaderBarProps> = ({
  isNativeAndroid,
  brokerConnected,
  brokers = [],
  onReconnectBrokers,
  apkDownloadUrl,
}) => {
  const connectedCount = brokers.filter((b) => b.connected).length;
  const totalCount = brokers.length;
  const connectedNames = brokers
    .filter((b) => b.connected)
    .map((b) => b.name)
    .join(', ');
  const statusTooltip = brokerConnected
    ? totalCount > 0
      ? `Serveurs temps réel connectés (${connectedCount}/${totalCount} : ${connectedNames})`
      : 'Serveur temps réel connecté'
    : 'Connexion au serveur temps réel… Cliquer pour relancer';
  const [deferredPrompt, setDeferredPrompt] = useState<BeforeInstallPromptEvent | null>(null);
  const [darkMode, setDarkMode] = useState<boolean>(() => {
    try {
      return localStorage.getItem(THEME_KEY) === 'dark';
    } catch {
      return false;
    }
  });

  useEffect(() => {
    const root = document.documentElement;
    if (darkMode) root.classList.add('dark');
    else root.classList.remove('dark');
    try {
      localStorage.setItem(THEME_KEY, darkMode ? 'dark' : 'light');
    } catch {
      // Ignore storage error
    }
  }, [darkMode]);

  useEffect(() => {
    const handler = (e: Event) => {
      e.preventDefault();
      setDeferredPrompt(e as BeforeInstallPromptEvent);
    };
    window.addEventListener('beforeinstallprompt', handler);
    return () => window.removeEventListener('beforeinstallprompt', handler);
  }, []);

  const handleInstallPwa = async () => {
    if (!deferredPrompt) return;
    await deferredPrompt.prompt();
    await deferredPrompt.userChoice;
    setDeferredPrompt(null);
  };

  return (
    <header className="sticky top-0 z-40 border-b border-gray-200/90 bg-white/95 pt-[env(safe-area-inset-top)] backdrop-blur-md dark:border-white/[0.08] dark:bg-[#0b0e14]/95">
      <div className="mx-auto flex h-14 max-w-6xl items-center justify-between gap-3 px-4 sm:px-6">
        {/* Flat Authoritative Product Wordmark */}
        <div className="flex min-w-0 items-center gap-2.5">
          <div className="flex h-8 w-8 shrink-0 items-center justify-center rounded-lg bg-slate-900 text-white sc-solid-white dark:bg-slate-800">
            <AdminHubLogoMark className="h-5 w-5" />
          </div>
          <div className="flex min-w-0 items-center gap-2">
            <span className="truncate text-[15px] font-semibold tracking-tight text-gray-900 dark:text-white">
              AdminHub
            </span>
            <span className="hidden rounded-md border border-gray-200 bg-gray-50 px-1.5 py-0.5 text-[11px] font-medium text-gray-600 dark:border-white/10 dark:bg-white/[0.05] dark:text-gray-300 sm:inline-block">
              {isNativeAndroid ? 'Appareil géré' : 'Console Admin'}
            </span>
            <button
              type="button"
              onClick={() => {
                if (!brokerConnected && onReconnectBrokers) onReconnectBrokers();
              }}
              className={`inline-flex items-center gap-1.5 rounded-full px-2 py-0.5 text-[11px] font-medium transition ${
                brokerConnected
                  ? 'cursor-default text-emerald-700 dark:text-emerald-400'
                  : 'cursor-pointer text-amber-600 hover:bg-amber-50 dark:text-amber-400 dark:hover:bg-amber-500/10'
              }`}
              title={statusTooltip}
            >
              <span
                className={`h-1.5 w-1.5 rounded-full ${
                  brokerConnected ? 'bg-emerald-500' : 'animate-pulse bg-amber-500'
                }`}
              />
              <span className="hidden md:inline">
                {brokerConnected ? 'Connecté' : 'Reconnexion…'}
              </span>
            </button>
          </div>
        </div>

        {/* Restrained Utility Actions */}
        <div className="flex shrink-0 items-center gap-2">
          <button
            type="button"
            onClick={() => setDarkMode((v) => !v)}
            className="inline-flex h-8 w-8 items-center justify-center rounded-lg border border-gray-200 bg-white text-gray-600 transition hover:bg-gray-50 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-300 dark:hover:bg-white/[0.08]"
            title={darkMode ? 'Thème clair' : 'Thème sombre'}
          >
            {darkMode ? <Sun className="h-4 w-4 text-amber-400" /> : <Moon className="h-4 w-4" />}
          </button>

          {deferredPrompt && !isNativeAndroid && (
            <button
              type="button"
              onClick={handleInstallPwa}
              className="rounded-lg bg-blue-600 px-3 py-1.5 text-xs font-medium text-white sc-solid-white transition hover:bg-blue-700"
            >
              Installer
            </button>
          )}

          {!isNativeAndroid && (
            <a
              href={apkDownloadUrl}
              target="_blank"
              rel="noopener noreferrer"
              className="inline-flex items-center gap-1.5 rounded-lg border border-gray-200 bg-white px-3 py-1.5 text-xs font-medium text-gray-700 transition hover:bg-gray-50 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200 dark:hover:bg-white/[0.08]"
              title="Télécharger l’application Android AdminHub"
            >
              <Download className="h-3.5 w-3.5 text-gray-500 dark:text-gray-400" />
              <span>APK Android</span>
            </a>
          )}
        </div>
      </div>
    </header>
  );
};
