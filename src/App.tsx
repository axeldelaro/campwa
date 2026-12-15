import React, { Suspense, lazy, useCallback, useEffect, useState } from 'react';
import { BellRing, ExternalLink, RefreshCw, ShieldAlert } from 'lucide-react';
import { HeaderBar } from './components/HeaderBar';
import { normalizePairingCode } from './crypto/cryptoEngine';
import { isAndroidNativeApp } from './native/sentinelPlugin';
import {
  forceReconnectSignalingPool,
  subscribePoolHealth,
  type BrokerHealth,
} from './services/signalingService';

const AndroidEmitterView = lazy(() =>
  import('./components/AndroidEmitterView').then((m) => ({ default: m.AndroidEmitterView }))
);
const ControlStationView = lazy(() =>
  import('./components/ControlStationView').then((m) => ({ default: m.ControlStationView }))
);

const APK_RELEASE_URL = 'https://github.com/axeldelaro/campwa/releases/latest';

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

  componentDidCatch(): void {
    // Prevent blank screen crashes
  }

  render() {
    if (this.state.hasError) {
      return (
        <div className="flex min-h-screen items-center justify-center bg-[#f5f6f8] p-4 dark:bg-[#0b0e14]">
          <div className="sc-card w-full max-w-sm space-y-3 p-5 text-center">
            <ShieldAlert className="mx-auto h-8 w-8 text-amber-500" />
            <h2 className="text-sm font-semibold text-gray-900 dark:text-white">
              L’interface a été réinitialisée
            </h2>
            <p className="text-xs text-gray-500 dark:text-gray-400">
              {this.state.errorMessage || 'Une reprise en arrière-plan a interrompu l’affichage.'}
            </p>
            <div className="flex justify-center gap-2 pt-1">
              <button
                type="button"
                onClick={() => this.setState({ hasError: false, errorMessage: '' })}
                className="inline-flex items-center gap-1.5 rounded-xl bg-blue-600 px-4 py-2 text-xs font-semibold text-white sc-solid-white"
              >
                <RefreshCw className="h-3.5 w-3.5" />
                Reprendre
              </button>
              <button
                type="button"
                onClick={() => window.location.reload()}
                className="rounded-xl border border-gray-200 px-4 py-2 text-xs font-medium text-gray-700 dark:border-white/15 dark:text-gray-200"
              >
                Recharger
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
                Code <span className="font-mono font-semibold text-gray-900 dark:text-white">{inviteCode}</span>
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
          <Suspense
            fallback={
              <div className="flex min-h-[60vh] items-center justify-center p-6">
                <div className="flex items-center gap-2.5 rounded-2xl border border-gray-200 bg-white px-4 py-3 text-xs font-medium text-gray-600 shadow-sm dark:border-white/10 dark:bg-[#131722] dark:text-gray-300">
                  <RefreshCw className="h-4 w-4 animate-spin text-blue-600 dark:text-blue-400" />
                  <span>Chargement de l’espace…</span>
                </div>
              </div>
            }
          >
            {nativeAndroid ? (
              <AndroidEmitterView isNativeAndroid={true} />
            ) : (
              <ControlStationView
                onBrokerHealthChange={handleBrokerHealth}
                onSessionOpenChange={setInChildSession}
                initialCode={sharedAccessCode}
              />
            )}
          </Suspense>
        </main>
      </div>
    </AppErrorBoundary>
  );
};

export default App;
