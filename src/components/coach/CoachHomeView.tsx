import React, { useCallback, useEffect, useState } from 'react';
import { Flame, Heart, Images, MessageCircle, SlidersHorizontal, Tv, User } from 'lucide-react';
import { SentinelNative } from '../../native/sentinelPlugin';
import type { CoachState } from '../../types/coach';
import type { NativePortalState } from '../../types/sentinel';
import { CoachAvatar } from './CoachAvatar';
import { CoachChatTab } from './CoachChatTab';
import { CoachSettingsTab } from './CoachSettingsTab';
import { CoachSetupWizard } from './CoachSetupWizard';
import { GirlfriendGalleryTab } from './GirlfriendGalleryTab';
import { GirlfriendUsagesTab } from './GirlfriendUsagesTab';

interface CoachHomeViewProps {
  onOpenLegacyWebMode?: () => void;
}

const PERSONALITY_LABELS: Record<string, string> = {
  caline: 'Câline',
  taquine: 'Taquine',
  romantique: 'Romantique',
  complice: 'Complice',
};

export const CoachHomeView: React.FC<CoachHomeViewProps> = () => {
  const [coachState, setCoachState] = useState<CoachState | null>(null);
  const [portal, setPortal] = useState<NativePortalState | null>(null);
  const [loading, setLoading] = useState(true);
  const [tab, setTab] = useState<'chat' | 'galerie' | 'usages' | 'profil'>('chat');
  const [prefillPrompt, setPrefillPrompt] = useState<string | null>(null);
  const [seenMsgCount, setSeenMsgCount] = useState<number>(0);
  const [forceWizard, setForceWizard] = useState(false);

  const refreshAll = useCallback(async () => {
    try {
      const [c, p] = await Promise.all([
        SentinelNative.getCoachState(),
        SentinelNative.getPortalState(),
      ]);
      setCoachState(c);
      setPortal(p);
    } catch {
      // ignore transient errors
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void refreshAll();
    let coachSub: { remove: () => Promise<void> } | null = null;
    let portalSub: { remove: () => Promise<void> } | null = null;

    void SentinelNative.addListener('coachStateChanged', (next) => {
      setCoachState(next);
    }).then((h) => {
      coachSub = h;
    });

    void SentinelNative.addListener('portalStateChanged', (next) => {
      setPortal(next);
    }).then((h) => {
      portalSub = h;
    });

    const id = window.setInterval(() => {
      void refreshAll();
    }, 15_000);

    return () => {
      window.clearInterval(id);
      void coachSub?.remove();
      void portalSub?.remove();
    };
  }, [refreshAll]);

  useEffect(() => {
    if (tab === 'chat' && coachState) {
      setSeenMsgCount(coachState.messages.length);
    }
  }, [tab, coachState]);

  if (loading && !coachState) {
    return (
      <div className="flex min-h-screen items-center justify-center bg-[#09090d]">
        <div className="text-center space-y-2">
          <div className="mx-auto h-8 w-8 animate-spin rounded-full border-2 border-rose-400/25 border-t-rose-400" />
          <p className="text-xs text-white/60">Chargement de Mimi IA…</p>
        </div>
      </div>
    );
  }

  if (!coachState || !coachState.coachEnabled || forceWizard) {
    return (
      <CoachSetupWizard
        existingState={coachState}
        onCompleted={(next) => {
          setCoachState(next);
          setForceWizard(false);
          setTab('chat');
        }}
      />
    );
  }

  const unreadBadge = tab !== 'chat' ? Math.max(0, coachState.messages.length - seenMsgCount) : 0;
  const persLabel = PERSONALITY_LABELS[coachState.gfPersonality || 'caline'] || 'Câline';
  const focusActiveMin =
    coachState.gfFocusUntilMs && coachState.gfFocusUntilMs > Date.now()
      ? Math.max(1, Math.ceil((coachState.gfFocusUntilMs - Date.now()) / 60_000))
      : 0;

  const handleDismissOverlay = async () => {
    try {
      await SentinelNative.dismissMediaOverlay();
      await refreshAll();
    } catch {
      // ignore
    }
  };

  return (
    <div className="flex flex-col h-screen bg-[#09090d] text-white overflow-hidden">
      {/* Top Romantic Mimico Header */}
      <header className="shrink-0 bg-[#111119]/95 backdrop-blur-md border-b border-white/10 px-3.5 py-2.5 flex items-center justify-between gap-2">
        <div className="flex items-center gap-2.5 min-w-0">
          <div className="relative">
            <CoachAvatar
              name={coachState.coachName}
              avatarDataUrl={coachState.avatarDataUrl}
              moodState="SATISFAITE"
              size="md"
              showRing={false}
            />
            <span className="absolute bottom-0 right-0 h-2.5 w-2.5 rounded-full bg-emerald-400 ring-2 ring-[#111119]" />
          </div>
          <div className="min-w-0">
            <div className="flex items-center gap-1.5">
              <h1 className="text-[15px] font-bold text-white truncate">{coachState.coachName}</h1>
              <span className="inline-flex items-center gap-0.5 rounded-full bg-rose-500/20 border border-rose-400/30 px-2 py-0.5 text-[10px] font-semibold text-rose-200">
                <Heart className="w-2.5 h-2.5 fill-rose-400 text-rose-400" />
                {persLabel}
              </span>
            </div>
            <p className="text-[11px] text-white/55 truncate">
              {coachState.isCoachTyping ? 'En train d’écrire…' : 'En ligne pour toi ❤️'}
            </p>
          </div>
        </div>

        <div className="flex items-center gap-1.5 shrink-0">
          {focusActiveMin > 0 && (
            <button
              type="button"
              onClick={() => setTab('usages')}
              className="inline-flex items-center gap-1 rounded-full bg-amber-500/20 border border-amber-400/35 px-2.5 py-1 text-[10px] font-bold text-amber-200"
            >
              <Flame className="w-3 h-3 text-amber-400" />
              <span>Focus {focusActiveMin}m</span>
            </button>
          )}
          {coachState.activeOverlayShowing && (
            <button
              type="button"
              onClick={() => void handleDismissOverlay()}
              className="shrink-0 inline-flex items-center gap-1 rounded-full bg-rose-500/20 border border-rose-400/40 px-2.5 py-1 text-[11px] font-bold text-rose-200 active:scale-95"
            >
              <Tv className="w-3 h-3 text-rose-400" />
              <span>Fermer ✕</span>
            </button>
          )}
        </div>
      </header>

      {/* Main Content */}
      <div className="flex-1 min-h-0 overflow-hidden">
        {tab === 'chat' && (
          <CoachChatTab
            state={coachState}
            onStateChange={setCoachState}
            prefillPrompt={prefillPrompt}
            onConsumedPrefill={() => setPrefillPrompt(null)}
            onOpenGalleryTab={() => setTab('galerie')}
          />
        )}
        {tab === 'galerie' && (
          <GirlfriendGalleryTab state={coachState} onStateChange={setCoachState} />
        )}
        {tab === 'usages' && (
          <GirlfriendUsagesTab
            state={coachState}
            portal={portal}
            onStateChange={setCoachState}
            onRefreshAll={refreshAll}
          />
        )}
        {tab === 'profil' && (
          <CoachSettingsTab
            state={coachState}
            portal={portal}
            onStateChange={setCoachState}
            onRefreshAll={refreshAll}
            onRestartWizard={() => setForceWizard(true)}
          />
        )}
      </div>

      {/* Clean 4-Tab Bottom Navigation */}
      <nav className="shrink-0 bg-[#111119]/95 backdrop-blur-md border-t border-white/10 px-2 py-1.5 flex items-center justify-around">
        <button
          type="button"
          onClick={() => setTab('chat')}
          className={`relative flex flex-col items-center gap-0.5 px-4 py-1 rounded-xl transition ${
            tab === 'chat' ? 'text-rose-400' : 'text-white/50'
          }`}
        >
          <MessageCircle className="w-5 h-5" />
          <span className="text-[10px] font-semibold">Chat</span>
          {unreadBadge > 0 && (
            <span className="absolute -top-0.5 right-1 h-4 min-w-[16px] px-1 rounded-full bg-rose-500 text-white text-[9px] font-bold flex items-center justify-center">
              {unreadBadge > 9 ? '9+' : unreadBadge}
            </span>
          )}
        </button>

        <button
          type="button"
          onClick={() => setTab('galerie')}
          className={`flex flex-col items-center gap-0.5 px-4 py-1 rounded-xl transition ${
            tab === 'galerie' ? 'text-rose-400' : 'text-white/50'
          }`}
        >
          <Images className="w-5 h-5" />
          <span className="text-[10px] font-semibold">Galerie</span>
        </button>

        <button
          type="button"
          onClick={() => setTab('usages')}
          className={`flex flex-col items-center gap-0.5 px-4 py-1 rounded-xl transition ${
            tab === 'usages' ? 'text-rose-400' : 'text-white/50'
          }`}
        >
          <SlidersHorizontal className="w-5 h-5" />
          <span className="text-[10px] font-semibold">Usages</span>
        </button>

        <button
          type="button"
          onClick={() => setTab('profil')}
          className={`flex flex-col items-center gap-0.5 px-4 py-1 rounded-xl transition ${
            tab === 'profil' ? 'text-rose-400' : 'text-white/50'
          }`}
        >
          <User className="w-5 h-5" />
          <span className="text-[10px] font-semibold">Profil</span>
        </button>
      </nav>
    </div>
  );
};
