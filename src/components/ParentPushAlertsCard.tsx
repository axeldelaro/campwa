import React, { useEffect, useState } from 'react';
import {
  Bell,
  BellRing,
  Check,
  ChevronDown,
  ChevronUp,
  Copy,
  ExternalLink,
  Send,
  Smartphone,
} from 'lucide-react';
import {
  deriveChildAlertTopic,
  deriveFamilyAlertTopic,
  sendTestParentPushAlert,
  subscribeParentAlertSse,
} from '../services/parentPushAlerts';

interface ParentPushAlertsCardProps {
  familyKey?: string;
  childCode?: string;
  childCodes?: string[];
  compact?: boolean;
}

export const ParentPushAlertsCard: React.FC<ParentPushAlertsCardProps> = ({
  familyKey,
  childCode,
  childCodes = [],
  compact = false,
}) => {
  const [open, setOpen] = useState(false);
  const [primaryTopic, setPrimaryTopic] = useState('');
  const [allTopics, setAllTopics] = useState<string[]>([]);
  const [copied, setCopied] = useState(false);
  const [testing, setTesting] = useState(false);
  const [testSent, setTestSent] = useState(false);
  const [notifPerm, setNotifPerm] = useState<NotificationPermission>(() =>
    typeof window !== 'undefined' && 'Notification' in window ? Notification.permission : 'default'
  );
  const [latestBanner, setLatestBanner] = useState<{ title: string; message: string } | null>(null);

  useEffect(() => {
    let active = true;
    const compute = async () => {
      const list: string[] = [];
      let main = '';
      if (familyKey && familyKey.length === 12) {
        const ft = await deriveFamilyAlertTopic(familyKey);
        if (ft) {
          list.push(ft);
          main = ft;
        }
      }
      if (childCode && childCode.length === 6) {
        const ct = await deriveChildAlertTopic(childCode);
        if (ct) {
          list.push(ct);
          if (!main) main = ct;
        }
      }
      for (const c of childCodes) {
        const ct = await deriveChildAlertTopic(c);
        if (ct) list.push(ct);
      }
      if (active) {
        setPrimaryTopic(main || list[0] || '');
        setAllTopics(Array.from(new Set(list)));
      }
    };
    void compute();
    return () => {
      active = false;
    };
  }, [familyKey, childCode, JSON.stringify(childCodes)]);

  useEffect(() => {
    if (allTopics.length === 0) return;
    return subscribeParentAlertSse(allTopics, (title, message) => {
      setLatestBanner({ title, message });
    });
  }, [JSON.stringify(allTopics)]);

  const handleRequestBrowserNotif = async () => {
    if (typeof window === 'undefined' || !('Notification' in window)) return;
    try {
      const res = await Notification.requestPermission();
      setNotifPerm(res);
      if (res === 'granted' && primaryTopic) {
        void sendTestParentPushAlert(primaryTopic, 'AdminHub');
      }
    } catch {
      // Ignore
    }
  };

  const handleCopyTopic = async () => {
    if (!primaryTopic) return;
    try {
      await navigator.clipboard.writeText(primaryTopic);
      setCopied(true);
      window.setTimeout(() => setCopied(false), 2500);
    } catch {
      // Ignore
    }
  };

  const handleTestPush = async () => {
    if (!primaryTopic) return;
    setTesting(true);
    setTestSent(false);
    try {
      const ok = await sendTestParentPushAlert(primaryTopic, 'AdminHub');
      if (ok) {
        setTestSent(true);
        window.setTimeout(() => setTestSent(false), 3500);
      }
    } finally {
      setTesting(false);
    }
  };

  if (!primaryTopic) return null;

  return (
    <div className="space-y-2.5">
      {latestBanner && (
        <div className="flex items-center justify-between gap-2 rounded-xl border border-amber-200 bg-amber-50 px-3.5 py-2.5 text-xs text-amber-900 dark:border-amber-500/40 dark:bg-amber-500/15 dark:text-amber-100">
          <div className="min-w-0">
            <span className="font-semibold">{latestBanner.title}</span> · {latestBanner.message}
          </div>
          <button
            type="button"
            onClick={() => setLatestBanner(null)}
            className="shrink-0 text-[11px] font-medium text-amber-700 hover:underline dark:text-amber-300"
          >
            Fermer
          </button>
        </div>
      )}

      <div className="sc-card overflow-hidden">
        <button
          type="button"
          onClick={() => setOpen((v) => !v)}
          className="flex w-full items-center justify-between gap-3 px-4 py-3.5 text-left transition hover:bg-gray-50 dark:hover:bg-white/[0.02]"
        >
          <div className="flex min-w-0 items-center gap-2.5">
            <div className="flex h-9 w-9 shrink-0 items-center justify-center rounded-xl bg-blue-50 text-blue-600 dark:bg-blue-500/15 dark:text-blue-400">
              <BellRing className="h-4 w-4" />
            </div>
            <div className="min-w-0">
              <div className="flex items-center gap-1.5 text-xs font-semibold text-gray-900 dark:text-white">
                <span>Alertes Push en direct</span>
                {notifPerm === 'granted' && (
                  <span className="rounded-md bg-emerald-50 px-1.5 py-0.5 text-[10px] font-semibold text-emerald-700 dark:bg-emerald-500/20 dark:text-emerald-300">
                    Actif
                  </span>
                )}
              </div>
              {!compact && (
                <p className="truncate text-[11px] text-gray-500 dark:text-gray-400">
                  Demandes (+15 min), alertes mots-clés et tentatives sur le téléphone
                </p>
              )}
            </div>
          </div>
          {open ? (
            <ChevronUp className="h-4 w-4 shrink-0 text-gray-400" />
          ) : (
            <ChevronDown className="h-4 w-4 shrink-0 text-gray-400" />
          )}
        </button>

        {open && (
          <div className="space-y-3 border-t border-gray-100 bg-gray-50/60 p-4 text-xs dark:border-white/[0.06] dark:bg-white/[0.02]">
            <div className="space-y-2.5 rounded-xl border border-blue-200 bg-blue-50/70 p-3 dark:border-blue-500/25 dark:bg-blue-500/[0.08]">
              <div className="flex items-center justify-between gap-2">
                <span className="inline-flex items-center gap-1.5 font-semibold text-blue-900 dark:text-blue-100">
                  <Smartphone className="h-3.5 w-3.5 text-blue-600 dark:text-blue-400" />
                  Notifications mobiles (ntfy)
                </span>
                <span className="rounded-md bg-blue-100 px-1.5 py-0.5 text-[10px] font-medium text-blue-800 dark:bg-blue-500/20 dark:text-blue-200">
                  Android & iPhone
                </span>
              </div>
              <p className="text-[11px] leading-relaxed text-gray-600 dark:text-gray-300">
                Recevez les alertes sur votre téléphone même lorsque la console web est fermée via
                l’application gratuite <strong>ntfy</strong> (sans compte) :
              </p>

              <div className="flex flex-wrap items-center gap-2 pt-0.5">
                <a
                  href={`ntfy://ntfy.sh/${primaryTopic}`}
                  className="inline-flex items-center gap-1.5 rounded-xl bg-blue-600 px-3 py-2 text-xs font-semibold text-white sc-solid-white transition hover:bg-blue-700"
                >
                  <Bell className="h-3.5 w-3.5" />
                  Abonner en 1 clic
                </a>

                <button
                  type="button"
                  onClick={() => void handleCopyTopic()}
                  className="inline-flex items-center gap-1.5 rounded-xl border border-gray-200 bg-white px-3 py-2 text-xs font-medium text-gray-700 hover:bg-gray-50 dark:border-white/15 dark:bg-white/[0.05] dark:text-gray-200"
                >
                  {copied ? (
                    <>
                      <Check className="h-3.5 w-3.5 text-emerald-600" />
                      Copié
                    </>
                  ) : (
                    <>
                      <Copy className="h-3.5 w-3.5 text-gray-400" />
                      Canal ({primaryTopic.slice(0, 12)}…)
                    </>
                  )}
                </button>

                <button
                  type="button"
                  disabled={testing}
                  onClick={() => void handleTestPush()}
                  className="inline-flex items-center gap-1.5 rounded-xl border border-emerald-200 bg-emerald-50 px-3 py-2 text-xs font-semibold text-emerald-700 hover:bg-emerald-100 disabled:opacity-40 dark:border-emerald-500/35 dark:bg-emerald-500/15 dark:text-emerald-200"
                >
                  <Send className="h-3.5 w-3.5" />
                  {testSent ? 'Envoyé !' : testing ? 'Envoi…' : 'Tester'}
                </button>
              </div>

              <div className="flex flex-wrap items-center gap-3 pt-0.5 text-[11px] text-gray-500 dark:text-gray-400">
                <a
                  href="https://play.google.com/store/apps/details?id=io.heckel.ntfy"
                  target="_blank"
                  rel="noopener noreferrer"
                  className="inline-flex items-center gap-1 text-blue-600 hover:underline dark:text-blue-400"
                >
                  <span>ntfy Google Play</span>
                  <ExternalLink className="h-3 w-3" />
                </a>
                <span>·</span>
                <a
                  href="https://apps.apple.com/app/ntfy/id1625396347"
                  target="_blank"
                  rel="noopener noreferrer"
                  className="inline-flex items-center gap-1 text-blue-600 hover:underline dark:text-blue-400"
                >
                  <span>ntfy App Store</span>
                  <ExternalLink className="h-3 w-3" />
                </a>
              </div>
            </div>

            <div className="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-gray-200 bg-white p-3 dark:border-white/[0.08] dark:bg-white/[0.03]">
              <div>
                <div className="font-semibold text-gray-900 dark:text-white">
                  Notifications Navigateur / Web App
                </div>
                <div className="text-[11px] text-gray-500 dark:text-gray-400">
                  {notifPerm === 'granted'
                    ? 'Activées dans ce navigateur.'
                    : 'Bannière instantanée quand la console est ouverte.'}
                </div>
              </div>
              {notifPerm !== 'granted' && (
                <button
                  type="button"
                  onClick={() => void handleRequestBrowserNotif()}
                  className="rounded-xl bg-slate-900 px-3 py-2 text-xs font-semibold text-white sc-solid-white hover:bg-slate-800 dark:bg-blue-600"
                >
                  Autoriser
                </button>
              )}
            </div>
          </div>
        )}
      </div>
    </div>
  );
};
