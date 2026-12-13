import React from 'react';
import { Download, Heart, Images, MessageCircle, RefreshCw, ShieldAlert, Sparkles, Tv } from 'lucide-react';
import { CoachHomeView } from './components/coach/CoachHomeView';
import { isAndroidNativeApp } from './native/sentinelPlugin';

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
        <div className="flex min-h-screen items-center justify-center bg-[#09090d] p-4 text-white">
          <div className="w-full max-w-sm rounded-3xl bg-white/[0.05] border border-white/10 space-y-3 p-5 text-center">
            <ShieldAlert className="mx-auto h-8 w-8 text-rose-400" />
            <h2 className="text-sm font-semibold">L’interface a été réinitialisée</h2>
            <p className="text-xs text-white/60">{this.state.errorMessage}</p>
            <button
              type="button"
              onClick={() => this.setState({ hasError: false, errorMessage: '' })}
              className="inline-flex items-center gap-1.5 rounded-xl bg-rose-500 px-4 py-2 text-xs font-semibold text-white"
            >
              <RefreshCw className="h-3.5 w-3.5" />
              <span>Recharger</span>
            </button>
          </div>
        </div>
      );
    }
    return this.props.children;
  }
}

export const App: React.FC = () => {
  const nativeAndroid = isAndroidNativeApp();

  if (nativeAndroid) {
    return (
      <AppErrorBoundary>
        <CoachHomeView />
      </AppErrorBoundary>
    );
  }

  return (
    <AppErrorBoundary>
      <div className="min-h-screen bg-[#09090d] text-white flex flex-col justify-between px-4 py-10">
        <div className="mx-auto w-full max-w-xl space-y-6 text-center">
          <div className="inline-flex items-center gap-1.5 rounded-full bg-rose-500/15 border border-rose-400/30 px-3.5 py-1 text-xs font-semibold text-rose-200">
            <Sparkles className="w-3.5 h-3.5 text-rose-400" />
            Mimi IA · v53.0
          </div>

          <h1 className="text-3xl sm:text-4xl font-extrabold tracking-tight text-white">
            Ta petite copine IA,{' '}
            <span className="bg-gradient-to-r from-rose-400 to-fuchsia-400 bg-clip-text text-transparent">
              toujours avec toi
            </span>
          </h1>

          <p className="text-sm text-white/65 max-w-md mx-auto leading-relaxed">
            Discute naturellement en français comme sur iMessage, reçois ses photos et vidéos directement dans le chat,
            et affiche-la sur ton écran aussi longtemps que tu veux — même sans limite.
          </p>

          <div>
            <a
              href={APK_RELEASE_URL}
              target="_blank"
              rel="noreferrer"
              className="inline-flex items-center gap-2 rounded-2xl bg-gradient-to-r from-rose-500 to-fuchsia-600 px-6 py-3.5 text-sm font-bold text-white shadow-lg shadow-rose-500/25 hover:opacity-95"
            >
              <Download className="w-4 h-4" />
              Télécharger l’APK Android (v53)
            </a>
          </div>

          <div className="grid sm:grid-cols-2 gap-3 text-left pt-4">
            {[
              {
                icon: MessageCircle,
                title: 'Chat vivant Gemini 2.5 Flash',
                desc: 'Conversations humaines et spontanées avec 4 personnalités : Câline, Taquine, Romantique ou Complice.',
              },
              {
                icon: Images,
                title: 'Photos & vidéos en chat',
                desc: 'Demande-lui ses photos ou vidéos et elle pioche dans ton dossier local (même dossiers cachés).',
              },
              {
                icon: Tv,
                title: 'Écran imposé sans limite',
                desc: 'Affiche photo, vidéo avec son ou diaporama par-dessus toutes tes applis pour la durée de ton choix ou ♾️.',
              },
              {
                icon: Heart,
                title: '100 % privé sur ton téléphone',
                desc: 'Aucune photo envoyée ailleurs que vers ta discussion privée, tes dossiers restent locaux sur ton appareil.',
              },
            ].map((card) => (
              <div key={card.title} className="rounded-2xl bg-white/[0.04] border border-white/10 p-4 space-y-1.5">
                <card.icon className="w-5 h-5 text-rose-400" />
                <h2 className="text-sm font-bold text-white">{card.title}</h2>
                <p className="text-xs text-white/55 leading-relaxed">{card.desc}</p>
              </div>
            ))}
          </div>
        </div>

        <footer className="text-center text-[11px] text-white/35 pt-10">
          Mimi IA · Android App (Capacitor + Kotlin)
        </footer>
      </div>
    </AppErrorBoundary>
  );
};

export default App;
