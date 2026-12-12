import React, { useCallback, useEffect, useState } from 'react';
import { BellRing, ExternalLink, RefreshCw, ShieldAlert } from 'lucide-react';
import { AndroidEmitterView } from './components/AndroidEmitterView';
import { CoachHomeView } from './components/coach/CoachHomeView';
import { ControlStationView } from './components/ControlStationView';
import { HeaderBar } from './components/HeaderBar';
import { normalizePairingCode } from './crypto/cryptoEngine';
import { isAndroidNativeApp, SentinelNative } from './native/sentinelPlugin';
import { warmUpSignalingPool, type BrokerHealth } from './services/signalingService';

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
  const [inChildSession, setInChildSession] = useState(false);
  const [legacyWebMode, setLegacyWebMode] = useState(false);
  const [modeResolved, setModeResolved] = useState(!nativeAndroid);
  const [inviteCode, setInviteCode] = useState<string | null>(null);
  const [sharedAccessCode, setSharedAccessCode] = useState<string | null>(null);

  useEffect(() => {
    try {
      const savedTheme = localStorage.getItem('sentinelcam_ui_theme_v27');
      if (savedTheme === 'dark') document.documentElement.classList.add('dark');
      else document.documentElement.classList.remove('dark');
    } catch {
      // ignore
    }
  }, []);

  useEffect(() => {
    if (nativeAndroid) {
      Promise.all([
        SentinelNative.getCoachState().catch(() => null),
        SentinelNative.getPortalState().catch(() => null),
      ])
        .then(([coach, portal]) => {
          // Only fall back to legacy Web Console emitter view if already paired with a parent web console AND Coach mode is off!
          if (portal?.parentManaged && !coach?.coachEnabled) {
            setLegacyWebMode(true);
          } else {
            setLegacyWebMode(false);
          }
        })
        .finally(() => setModeResolved(true));
      return;
    }

    warmUpSignalingPool();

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
  }, [nativeAndroid]);

  const handleBrokerHealth = useCallback((connected: boolean, _health: BrokerHealth[]) => {
    setBrokerConnected(connected);
  }, []);

  const androidIntentHref = inviteCode
    ? `intent://wake?code=${inviteCode}#Intent;scheme=sentinelcam;package=com.sentinelcam.app;end`
    : '#';

  const showCoachMode = nativeAndroid && !legacyWebMode;

  return (
    <AppErrorBoundary>
      <div className="min-h-screen overflow-x-hidden bg-[#f5f6f8] text-gray-900 dark:bg-[#0b0e14] dark:text-gray-100">
        {!inChildSession && !showCoachMode && (
          <HeaderBar
            isNativeAndroid={nativeAndroid}
            brokerConnected={brokerConnected}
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
          {nativeAndroid ? (
            !modeResolved ? (
              <div className="flex min-h-screen items-center justify-center">
                <div className="h-7 w-7 animate-spin rounded-full border-2 border-slate-300 border-t-slate-900 dark:border-white/20 dark:border-t-white" />
              </div>
            ) : legacyWebMode ? (
              <AndroidEmitterView isNativeAndroid={true} />
            ) : (
              <CoachHomeView onOpenLegacyWebMode={() => setLegacyWebMode(true)} />
            )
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
