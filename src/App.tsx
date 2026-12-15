import React, { useCallback, useEffect, useState } from 'react';
import { BellRing, ExternalLink, RefreshCw, ShieldAlert } from 'lucide-react';
import { AndroidEmitterView } from './components/AndroidEmitterView';
import { ControlStationView } from './components/ControlStationView';
import { HeaderBar } from './components/HeaderBar';
import { normalizePairingCode } from './crypto/cryptoEngine';
import { isAndroidNativeApp } from './native/sentinelPlugin';
import {
  forceReconnectSignalingPool,
  subscribePoolHealth,
  type BrokerHealth,
} from './services/signalingService';

const APK_RELEASE_URL = 'https://github.com/axeldelaro/campwa/releases/latest';
const AUTO_RELOAD_GUARD_KEY = 'adminhub_chunk_reload_ts';

function isModuleChunkLoadError(msg: string): boolean {
  return /Importing a module script failed|Failed to fetch dynamically imported module|error loading dynamically imported module|Unable to preload CSS|Load failed/i.test(
    msg
  );
}

async function purgeCachesAndHardReload(): Promise<void> {
  try {
    if ('caches' in window) {
      const keys = await caches.keys();
      await Promise.all(keys.map((k) => caches.delete(k)));
    }
    if ('serviceWorker' in navigator) {
      const regs = await navigator.serviceWorker.getRegistrations();
      await Promise.all(regs.map((r) => r.update().catch(() => {})));
    }
  } catch {
    // Ignore cache cleanup errors
  }
  const url = new URL(window.location.href);
  url.searchParams.set('_v', String(Date.now()));
  window.location.replace(url.toString());
}

interface ErrorBoundaryState {
  hasError: boolean;
  errorMessage: string;
}

class AppErrorBoundary extends React.Component<
  { children: React.ReactNode },
  ErrorBoundaryState
> {
  constructor(props: { children: React.ReactNode }) {
    super(props);
    this.state = { hasError: false, errorMessage: '' };
  }

  static getDerivedStateFromError(error: unknown): ErrorBoundaryState {
    return {
      hasError: true,
      errorMessage: error instanceof Error ? error.message : 'Erreur d’affichage temporaire.',
    };
  }

  componentDidCatch(error: unknown): void {
    const msg = error instanceof Error ? error.message : String(error ?? '');
    if (isModuleChunkLoadError(msg)) {
      try {
        const lastReload = Number(sessionStorage.getItem(AUTO_RELOAD_GUARD_KEY) || '0');
        if (Date.now() - lastReload > 15_000) {
          sessionStorage.setItem(AUTO_RELOAD_GUARD_KEY, String(Date.now()));
          void purgeCachesAndHardReload();
        }
      } catch {
        void purgeCachesAndHardReload();
      }
    }
  }

  render() {
    if (this.state.hasError) {
      const isChunkErr = isModuleChunkLoadError(this.state.errorMessage);
      return (
        <div className="flex min-h-screen items-center justify-center bg-[#f5f6f8] p-4 dark:bg-[#0b0e14]">
          <div className="sc-card w-full max-w-sm space-y-3 p-5 text-center">
            <ShieldAlert className="mx-auto h-8 w-8 text-amber-500" />
            <h2 className="text-sm font-semibold text-gray-900 dark:text-white">
              {isChunkErr ? 'Mise à jour de l’application disponible' : 'L’interface a été réinitialisée'}
            </h2>
            <p className="text-xs text-gray-500 dark:text-gray-400">
              {isChunkErr
                ? 'Une nouvelle version d’AdminHub vient d’être publiée. Rechargez pour appliquer la mise à jour.'
                : this.state.errorMessage || 'Une reprise en arrière-plan a interrompu l’affichage.'}
            </p>
            <div className="flex justify-center gap-2 pt-1">
              {!isChunkErr && (
                <button
                  type="button"
                  onClick={() => this.setState({ hasError: false, errorMessage: '' })}
                  className="inline-flex items-center gap-1.5 rounded-xl bg-blue-600 px-4 py-2 text-xs font-semibold text-white sc-solid-white"
                >
                  <RefreshCw className="h-3.5 w-3.5" />
                  Reprendre
                </button>
              )}
              <button
                type="button"
                onClick={() => void purgeCachesAndHardReload()}
                className="inline-flex items-center gap-1.5 rounded-xl bg-blue-600 px-4 py-2 text-xs font-semibold text-white sc-solid-white"
              >
                <RefreshCw className="h-3.5 w-3.5" />
                Recharger la dernière version
              </button>
            </div>
          </div>
        </div>
      );
    }
    return this.props.children;
  }
}

export const App: React.FC = () => {
  const nativeAndroid = isAndroidNativeApp();
  const [brokerConnected, setBrokerConnected] = useState(false);
  const [brokerHealth, setBrokerHealth] = useState<BrokerHealth[]>([]);
  const [inChildSession, setInChildSession] = useState(false);
  const [inviteCode, setInviteCode] = useState<string | null>(null);
  const [sharedAccessCode, setSharedAccessCode] = useState<string | null>(null);

  useEffect(() => {
    if (!nativeAndroid) {
      // Clean temporary cache-buster param from URL bar if present
      if (window.location.search.includes('_v=')) {
        const cleanUrl = new URL(window.location.href);
        cleanUrl.searchParams.delete('_v');
        window.history.replaceState({}, '', cleanUrl.pathname + cleanUrl.search + cleanUrl.hash);
      }

      const unsubscribe = subscribePoolHealth((connected, brokers) => {
        setBrokerConnected(connected);
        setBrokerHealth(brokers);
      });

      const params = new URLSearchParams(window.location.search);
      const rawInvite = params.get('invite');
      if (rawInvite) {
        const clean = normalizePairingCode(rawInvite);
        if (clean.length === 6) {
          setInviteCode(clean);
          window.location.href = `sentinelcam://wake?code=${clean}`;
        }
      }

      const rawCode = params.get('code');
      if (rawCode) {
        const clean = normalizePairingCode(rawCode);
        if (clean.length === 6) {
          setSharedAccessCode(clean);
        }
      }

      return unsubscribe;
    }
    return undefined;
  }, [nativeAndroid]);

  const handleBrokerHealth = useCallback((connected: boolean, health: BrokerHealth[]) => {
    setBrokerConnected(connected);
    setBrokerHealth(health);
  }, []);

  const androidIntentHref = inviteCode
    ? `intent://wake?code=${inviteCode}#Intent;scheme=sentinelcam;package=com.sentinelcam.app;end`
    : '#';

  return (
    <AppErrorBoundary>
      <div className="min-h-screen overflow-x-hidden bg-[#f5f6f8] text-gray-900 dark:bg-[#0b0e14] dark:text-gray-100">
        {!inChildSession && (
          <HeaderBar
            isNativeAndroid={nativeAndroid}
            brokerConnected={brokerConnected}
            brokers={brokerHealth}
            onReconnectBrokers={forceReconnectSignalingPool}
            apkDownloadUrl={APK_RELEASE_URL}
          />
        )}

        {!nativeAndroid && inviteCode && (
          <div className="mx-auto mt-5 max-w-md px-4">
            <div className="sc-card p-5 text-center">
              <BellRing className="mx-auto h-7 w-7 text-blue-600" />
              <h2 className="mt-3 text-base font-semibold text-gray-900 dark:text-white">
                Ouvrir AdminHub
              </h2>
              <p className="mt-1 text-xs text-gray-500 dark:text-gray-400">
                Code{' '}
                <span className="font-mono font-semibold text-gray-900 dark:text-white">
                  {inviteCode}
                </span>
              </p>
              <a
                href={androidIntentHref}
                className="mt-4 inline-flex w-full items-center justify-center gap-2 rounded-xl bg-blue-600 px-5 py-2.5 text-xs font-semibold text-white sc-solid-white"
              >
                <ExternalLink className="h-3.5 w-3.5" />
                <span>Lancer l’application</span>
              </a>
              <button
                type="button"
                onClick={() => setInviteCode(null)}
                className="mt-3 text-xs text-gray-500 hover:text-gray-800 dark:text-gray-400"
              >
                Continuer sur le site
              </button>
            </div>
          </div>
        )}

        <main>
          {nativeAndroid ? (
            <AndroidEmitterView isNativeAndroid={true} />
          ) : (
            <ControlStationView
              onBrokerHealthChange={handleBrokerHealth}
              onSessionOpenChange={setInChildSession}
              initialCode={sharedAccessCode}
            />
          )}
        </main>
      </div>
    </AppErrorBoundary>
  );
};

export default App;
