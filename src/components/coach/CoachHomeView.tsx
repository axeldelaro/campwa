import React, { useCallback, useEffect, useState } from 'react';
import { MessageCircle, Shield, User, Wallet } from 'lucide-react';
import { SentinelNative } from '../../native/sentinelPlugin';
import type { CoachState } from '../../types/coach';
import type { NativePortalState } from '../../types/sentinel';
import { CoachAvatar } from './CoachAvatar';
import { CoachChatTab } from './CoachChatTab';
import { CoachControlsTab } from './CoachControlsTab';
import { CoachSettingsTab } from './CoachSettingsTab';
import { CoachSetupWizard } from './CoachSetupWizard';
import { CoachWalletTab } from './CoachWalletTab';

interface CoachHomeViewProps {
  onOpenLegacyWebMode: () => void;
}

export const CoachHomeView: React.FC<CoachHomeViewProps> = ({ onOpenLegacyWebMode }) => {
  const [coachState, setCoachState] = useState<CoachState | null>(null);
  const [portal, setPortal] = useState<NativePortalState | null>(null);
  const [loading, setLoading] = useState(true);
  const [tab, setTab] = useState<'chat' | 'bank' | 'controls' | 'profile'>('chat');
  const [prefillPrompt, setPrefillPrompt] = useState<string | null>(null);
  const [seenMsgCount, setSeenMsgCount] = useState<number>(0);
  const [forceWizard, setForceWizard] = useState(false);
  const [resuming, setResuming] = useState(false);
  const [, setLiveTick] = useState<number>(0);

  const refreshAll = useCallback(async () => {
    try {
      const [c, p] = await Promise.all([
        SentinelNative.getCoachState(),
        SentinelNative.getPortalState(),
      ]);
      setCoachState(c);
      setPortal(p);
      if (c.pendingNegotiateAppName) {
        setTab('chat');
      }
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
      if (next.pendingNegotiateAppName) {
        setTab('chat');
      }
    }).then((h) => {
      coachSub = h;
    });

    void SentinelNative.addListener('portalStateChanged', (next) => {
      setPortal(next);
    }).then((h) => {
      portalSub = h;
    });

    const onReturn = () => {
      if (!document.hidden) void refreshAll();
    };
    document.addEventListener('visibilitychange', onReturn);
    window.addEventListener('focus', onReturn);

    const ticker = window.setInterval(() => {
      if (!document.hidden) setLiveTick((v) => v + 1);
    }, 15_000);

    return () => {
      window.clearInterval(ticker);
      void coachSub?.remove();
      void portalSub?.remove();
      document.removeEventListener('visibilitychange', onReturn);
      window.removeEventListener('focus', onReturn);
    };
  }, [refreshAll]);

  useEffect(() => {
    if (tab === 'chat' && coachState?.messages) {
      setSeenMsgCount(coachState.messages.length);
    }
  }, [tab, coachState?.messages?.length]);

  if (loading) {
    return (
      <div className="flex min-h-screen items-center justify-center bg-[#f5f6f8] dark:bg-[#0b0e14]">
        <div className="h-7 w-7 animate-spin rounded-full border-2 border-slate-300 border-t-slate-900 dark:border-white/20 dark:border-t-white" />
      </div>
    );
  }

  if (!coachState || !coachState.coachEnabled) {
    if (coachState?.hasExistingSetup && !forceWizard) {
      const members = (coachState.councilMembers || []).filter((m) => m.enabled);
      return (
        <div className="mx-auto flex min-h-screen max-w-md flex-col items-center justify-center bg-[#f5f6f8] px-5 py-8 text-center dark:bg-[#0b0e14]">
          <div className="sc-card w-full space-y-5 p-6">
            <div className="flex justify-center -space-x-3">
              {(members.length > 0 ? members.slice(0, 4) : [{ id: 'lead', name: coachState.coachName, avatarDataUrl: coachState.avatarDataUrl }]).map((m) => (
                <div key={m.id} className="ring-2 ring-white rounded-full dark:ring-[#131720]">
                  <CoachAvatar
                    name={m.name}
                    avatarDataUrl={m.avatarDataUrl}
                    moodState={coachState.moodState}
                    size="lg"
                    showRing={false}
                  />
                </div>
              ))}
            </div>
            <div className="space-y-1.5">
              <span className="inline-block rounded-full bg-amber-50 px-3 py-1 text-[11px] font-bold text-amber-700 dark:bg-amber-500/15 dark:text-amber-300">
                Contrôle en pause · Mémoire conservée
              </span>
              <h1 className="text-lg font-bold text-slate-900 dark:text-white">
                {members.length >= 2
                  ? `${members.map((m) => m.name).join(', ')} t’attendent`
                  : `${coachState.coachName} t’attend`}
              </h1>
              <p className="text-xs leading-relaxed text-slate-500 dark:text-slate-400">
                Toute ta configuration, tes photos, ton Conseil, ton rang ({coachState.rankName || 'Recrue'}) et leur mémoire longue ({coachState.longMemories?.length || 0} souvenirs) sont intacts.
              </p>
            </div>
            <button
              type="button"
              disabled={resuming}
              onClick={() => {
                setResuming(true);
                void SentinelNative.resumeCoachAfterPause()
                  .then((next) => {
                    setCoachState(next);
                    setTab('chat');
                    void refreshAll();
                  })
                  .finally(() => setResuming(false));
              }}
              className="w-full rounded-2xl bg-slate-900 py-3.5 text-sm font-bold text-white sc-solid-white transition active:scale-[0.98] disabled:opacity-50 dark:bg-blue-600"
            >
              {resuming ? 'Réactivation...' : 'Reprendre avec ma config & leur mémoire'}
            </button>
            <button
              type="button"
              onClick={() => setForceWizard(true)}
              className="w-full text-xs font-semibold text-slate-500 hover:text-slate-800 dark:text-slate-400"
            >
              Refaire la configuration initiale
            </button>
          </div>
        </div>
      );
    }

    return (
      <CoachSetupWizard
        portal={portal}
        onActivated={(next) => {
          setForceWizard(false);
          setCoachState(next);
          setTab('chat');
          void refreshAll();
        }}
        onOpenLegacyWebMode={onOpenLegacyWebMode}
      />
    );
  }

  const jumpToNegotiate = (appName: string) => {
    setPrefillPrompt(`Peux-tu m’ouvrir ${appName} pour 15 min ?`);
    setTab('chat');
  };

  const jumpToChallengeRequest = () => {
    setPrefillPrompt('Propose-moi un défi pour gagner des crédits.');
    setTab('chat');
  };

  return (
    <div className="min-h-screen bg-[#f5f6f8] dark:bg-[#0b0e14]">
      {tab === 'chat' && (
        <CoachChatTab
          state={coachState}
          onStateUpdated={setCoachState}
          onJumpToBank={() => setTab('bank')}
          prefillPrompt={prefillPrompt}
          onClearPrefill={() => setPrefillPrompt(null)}
        />
      )}
      {tab === 'bank' && (
        <CoachWalletTab
          state={coachState}
          onStateUpdated={setCoachState}
          onAskChallenge={jumpToChallengeRequest}
        />
      )}
      {tab === 'controls' && (
        <CoachControlsTab
          state={coachState}
          onNegotiateApp={jumpToNegotiate}
          onStateUpdated={setCoachState}
          onRefreshPortal={() => void refreshAll()}
        />
      )}
      {tab === 'profile' && (
        <CoachSettingsTab
          state={coachState}
          portal={portal}
          onStateUpdated={setCoachState}
          onRefreshPortal={() => void refreshAll()}
          onDeactivated={(next) => {
            setCoachState(next);
            void refreshAll();
          }}
        />
      )}

      {/* Clean Native 4-Tab Bottom Navigation Bar */}
      <nav className="fixed bottom-0 left-0 right-0 z-30 border-t border-slate-200/90 bg-white/95 pb-[env(safe-area-inset-bottom)] backdrop-blur-md dark:border-white/[0.08] dark:bg-[#11151e]/95">
        <div className="mx-auto grid h-16 max-w-md grid-cols-4">
          {[
            { id: 'chat' as const, label: 'Messages', icon: MessageCircle },
            { id: 'bank' as const, label: 'Banque', icon: Wallet },
            { id: 'controls' as const, label: 'Contrôle', icon: Shield },
            { id: 'profile' as const, label: 'Profil', icon: User },
          ].map((item) => {
            const Icon = item.icon;
            const active = tab === item.id;
            const hasChatAlert =
              item.id === 'chat' &&
              tab !== 'chat' &&
              (Boolean(coachState.pendingCheckinQuestion) || (coachState.messages?.length || 0) > seenMsgCount);
            return (
              <button
                key={item.id}
                type="button"
                onClick={() => setTab(item.id)}
                className={`relative flex flex-col items-center justify-center gap-1 transition ${
                  active
                    ? 'text-slate-900 dark:text-white'
                    : 'text-slate-400 dark:text-slate-500'
                }`}
              >
                <span className="relative">
                  <Icon className={`h-5 w-5 ${active ? 'stroke-[2.4]' : 'stroke-[1.9]'}`} />
                  {hasChatAlert && (
                    <span className="absolute -right-1 -top-0.5 h-2 w-2 rounded-full bg-rose-500 ring-2 ring-white dark:ring-[#11151e]" />
                  )}
                </span>
                <span className={`text-[10.5px] ${active ? 'font-bold' : 'font-medium'}`}>
                  {item.label}
                </span>
              </button>
            );
          })}
        </div>
      </nav>
    </div>
  );
};
