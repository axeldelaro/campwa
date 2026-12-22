import React, { useEffect, useRef, useState } from 'react';
import {
  Activity,
  Bot,
  Brain,
  CheckCircle2,
  Cloud,
  Cpu,
  Download,
  Flame,
  Heart,
  History,
  KeyRound,
  Loader2,
  MessageCircle,
  Play,
  Power,
  RefreshCw,
  Send,
  Sliders,
  Sparkles,
  Square,
  Trash2,
  Unlock,
  Zap,
} from 'lucide-react';
import type {
  CmdLocalAiMsg,
  DataLocalAiStatusMsg,
  LocalAiCloudProvider,
  LocalAiEngineMode,
  LocalAiPersonality,
} from '../types/sentinel';

interface LocalAiTabProps {
  status: DataLocalAiStatusMsg | null;
  loading: boolean;
  onAction: (opts: Omit<CmdLocalAiMsg, 'type' | 'requestId' | 'ts'>) => Promise<void>;
}

const PERSONALITIES: Array<{
  id: LocalAiPersonality;
  label: string;
  desc: string;
  featured?: boolean;
}> = [
  {
    id: 'girlfriend',
    label: 'Petite amie ❤️😈',
    desc: 'Aidante, jalouse, possessive & légèrement vicieuse',
    featured: true,
  },
  { id: 'humain', label: 'Humain', desc: 'Naturel, nuancé & réaliste' },
  { id: 'bienveillant', label: 'Bienveillant', desc: 'Chaleureux & pédagogue' },
  { id: 'coach', label: 'Coach', desc: 'Direct & orienté discipline' },
  { id: 'strict', label: 'Ferme', desc: 'Exigeant & réactif' },
];

const CLOUD_PROVIDERS: Array<{
  id: LocalAiCloudProvider;
  label: string;
  badge: string;
  hint: string;
  defaultModel: string;
  keyUrl: string;
}> = [
  {
    id: 'groq',
    label: 'Groq Gratuit',
    badge: '0,3s · 70B',
    hint: 'Clé gratuite sans CB sur console.groq.com (14 400 req/j)',
    defaultModel: 'llama-3.3-70b-versatile',
    keyUrl: 'https://console.groq.com/keys',
  },
  {
    id: 'gemini',
    label: 'Gemini Gratuit',
    badge: 'Rapide',
    hint: 'Clé gratuite Google AI Studio sur aistudio.google.com',
    defaultModel: 'gemini-2.5-flash',
    keyUrl: 'https://aistudio.google.com/apikey',
  },
  {
    id: 'openrouter',
    label: 'OpenRouter',
    badge: 'Modèles :free',
    hint: 'Clé gratuite sur openrouter.ai/keys',
    defaultModel: 'meta-llama/llama-3.3-70b-instruct:free',
    keyUrl: 'https://openrouter.ai/keys',
  },
  {
    id: 'custom',
    label: 'Custom / PC',
    badge: 'OpenAI API',
    hint: 'Tout serveur compatible OpenAI (Mistral, Together, tunnel Ollama…)',
    defaultModel: 'llama-3.1-8b-instant',
    keyUrl: '',
  },
];

const INTERVAL_PRESETS = [
  { sec: 45, label: '45s' },
  { sec: 90, label: '90s' },
  { sec: 180, label: '3m' },
  { sec: 300, label: '5m' },
];

const QUICK_CHIPS = [
  'Coucou Chloé',
  'Je bosse 45 min',
  'Stp encore 5 min',
  'Bloque TikTok 30 min',
  'Gèle l’écran 3 min',
  'Bonne nuit ❤️',
];

export const LocalAiTab: React.FC<LocalAiTabProps> = ({ status, loading, onAction }) => {
  const [innerTab, setInnerTab] = useState<'chat' | 'engine' | 'config' | 'logs'>('chat');
  const [chatInput, setChatInput] = useState('');
  const [chatBusy, setChatBusy] = useState(false);

  const [directiveDraft, setDirectiveDraft] = useState('');
  const [directiveDirty, setDirectiveDirty] = useState(false);
  const [aiNameDraft, setAiNameDraft] = useState('Chloé');
  const [aiNameDirty, setAiNameDirty] = useState(false);

  const [apiKeyDraft, setApiKeyDraft] = useState('');
  const [cloudModelDraft, setCloudModelDraft] = useState('');
  const [cloudUrlDraft, setCloudUrlDraft] = useState('');
  const [cloudDraftDirty, setCloudDraftDirty] = useState(false);
  const [testingCloud, setTestingCloud] = useState(false);

  const chatEndRef = useRef<HTMLDivElement | null>(null);

  const engineMode: LocalAiEngineMode = status?.engineMode ?? 'instant_native';
  const personality: LocalAiPersonality = status?.personality ?? 'girlfriend';
  const aiName = status?.aiName?.trim() || 'Chloé';
  const isGf = personality === 'girlfriend';
  const cloudProvider: LocalAiCloudProvider = status?.cloudProvider ?? 'groq';

  useEffect(() => {
    if (status && !directiveDirty) setDirectiveDraft(status.customDirective || '');
  }, [status?.customDirective, directiveDirty, status]);

  useEffect(() => {
    if (status && !aiNameDirty) setAiNameDraft(status.aiName || 'Chloé');
  }, [status?.aiName, aiNameDirty, status]);

  useEffect(() => {
    if (status && !cloudDraftDirty) {
      setCloudModelDraft(status.cloudModel || '');
      setCloudUrlDraft(status.cloudBaseUrl || '');
    }
  }, [status?.cloudModel, status?.cloudBaseUrl, cloudDraftDirty, status]);

  useEffect(() => {
    const active =
      Boolean(status?.hardware?.isDownloading) ||
      status?.engineState === 'loading' ||
      status?.engineState === 'generating';
    if (!active) return;
    const t = window.setInterval(() => {
      if (!document.hidden) void onAction({ action: 'status' });
    }, 1_600);
    return () => window.clearInterval(t);
  }, [status?.hardware?.isDownloading, status?.engineState, onAction]);

  useEffect(() => {
    if (innerTab === 'chat') {
      chatEndRef.current?.scrollIntoView({ behavior: 'smooth', block: 'nearest' });
    }
  }, [status?.chatMessages?.length, innerTab]);

  const hw = status?.hardware;
  const models = hw?.models ?? [];
  const isBusy =
    loading ||
    chatBusy ||
    status?.engineState === 'loading' ||
    status?.engineState === 'generating';

  const sendChatText = async (text: string) => {
    const clean = text.trim();
    if (!clean || chatBusy) return;
    setChatInput('');
    setChatBusy(true);
    try {
      await onAction({ action: 'chat', text: clean });
    } finally {
      window.setTimeout(() => setChatBusy(false), 350);
    }
  };

  const handleSendChat = async (e: React.FormEvent) => {
    e.preventDefault();
    await sendChatText(chatInput);
  };

  const handleSaveCloud = async (e: React.FormEvent) => {
    e.preventDefault();
    setCloudDraftDirty(false);
    const payload: Omit<CmdLocalAiMsg, 'type' | 'requestId' | 'ts'> = {
      action: 'update_config',
      engineMode: 'cloud_api',
      cloudProvider,
      cloudModel: cloudModelDraft.trim(),
      cloudBaseUrl: cloudUrlDraft.trim(),
    };
    if (apiKeyDraft.trim()) {
      payload.cloudApiKey = apiKeyDraft.trim();
    }
    await onAction(payload);
    setApiKeyDraft('');
  };

  const handleTestCloud = async () => {
    setTestingCloud(true);
    try {
      if (apiKeyDraft.trim()) {
        await onAction({
          action: 'update_config',
          engineMode: 'cloud_api',
          cloudProvider,
          cloudApiKey: apiKeyDraft.trim(),
          cloudModel: cloudModelDraft.trim(),
          cloudBaseUrl: cloudUrlDraft.trim(),
        });
        setApiKeyDraft('');
      }
      await onAction({ action: 'test_cloud' });
    } finally {
      setTestingCloud(false);
    }
  };

  const handleSaveIdentityAndDirective = async (e: React.FormEvent) => {
    e.preventDefault();
    setDirectiveDirty(false);
    setAiNameDirty(false);
    await onAction({
      action: 'update_config',
      aiName: aiNameDraft.trim() || 'Chloé',
      customDirective: directiveDraft.trim(),
    });
  };

  const engineBadge = () => {
    if (status?.engineState === 'generating') {
      return (
        <span className="inline-flex items-center gap-1 rounded-full bg-blue-100 px-2 py-0.5 text-[10px] font-bold text-blue-700 dark:bg-blue-500/20 dark:text-blue-300">
          <Loader2 className="h-2.5 w-2.5 animate-spin" />
          Écrit…
        </span>
      );
    }
    if (status?.engineState === 'loading') {
      return (
        <span className="inline-flex items-center gap-1 rounded-full bg-amber-100 px-2 py-0.5 text-[10px] font-bold text-amber-700 dark:bg-amber-500/20 dark:text-amber-300">
          <Loader2 className="h-2.5 w-2.5 animate-spin" />
          Chargement…
        </span>
      );
    }
    if (engineMode === 'instant_native') {
      return (
        <span className="inline-flex items-center gap-1 rounded-full bg-emerald-100 px-2 py-0.5 text-[10px] font-bold text-emerald-700 dark:bg-emerald-500/20 dark:text-emerald-300">
          <Zap className="h-2.5 w-2.5" />
          Instantané · 0 Mo RAM
        </span>
      );
    }
    if (engineMode === 'cloud_api') {
      return (
        <span className="inline-flex items-center gap-1 rounded-full bg-sky-100 px-2 py-0.5 text-[10px] font-bold text-sky-700 dark:bg-sky-500/20 dark:text-sky-300">
          <Cloud className="h-2.5 w-2.5" />
          {status?.hasCloudApiKey || cloudProvider === 'custom'
            ? status?.activeBackend || 'Cloud · 0 Mo RAM'
            : 'Clé gratuite à coller'}
        </span>
      );
    }
    if (status?.engineState === 'ready') {
      return (
        <span className="inline-flex items-center gap-1 rounded-full bg-emerald-100 px-2 py-0.5 text-[10px] font-bold text-emerald-700 dark:bg-emerald-500/20 dark:text-emerald-300">
          <CheckCircle2 className="h-2.5 w-2.5" />
          {status?.activeBackend || 'Local Eco-RAM'}
          {status?.lastTokensPerSec ? ` · ${status.lastTokensPerSec} tok/s` : ''}
        </span>
      );
    }
    return (
      <span className="inline-flex items-center gap-1 rounded-full bg-gray-100 px-2 py-0.5 text-[10px] font-semibold text-gray-600 dark:bg-white/10 dark:text-gray-300">
        Local en veille (0 Mo RAM)
      </span>
    );
  };

  const activeProviderPreset =
    CLOUD_PROVIDERS.find((p) => p.id === cloudProvider) ?? CLOUD_PROVIDERS[0];

  return (
    <div className="space-y-3.5">
      {/* ==================== HEADER & STATUS CARD ==================== */}
      <div className="sc-card space-y-3 p-4">
        <div className="flex flex-wrap items-start justify-between gap-2.5">
          <div className="flex items-center gap-2.5">
            <div
              className={`flex h-10 w-10 shrink-0 items-center justify-center rounded-2xl text-white sc-solid-white shadow-sm ${
                isGf
                  ? status?.enabled
                    ? 'bg-rose-600'
                    : 'bg-rose-500/80'
                  : status?.enabled
                    ? 'bg-indigo-600'
                    : 'bg-slate-700'
              }`}
            >
              {isGf ? <Heart className="h-5 w-5" /> : <Brain className="h-5 w-5" />}
            </div>
            <div>
              <div className="flex flex-wrap items-center gap-1.5">
                <h3 className="text-sm font-bold text-gray-900 dark:text-white">
                  {isGf ? `${aiName} · Petite amie IA` : `${aiName} · IA Autonome`}
                </h3>
                {engineBadge()}
              </div>
              <p className="mt-0.5 text-[11px] text-gray-500 dark:text-gray-400">
                {isGf
                  ? 'Aidante, taquine, un peu jalouse & vicieuse · Contrôle total sans saturer la RAM'
                  : 'Contrôle total (écran, gel tactile, rideau, applis, quotas, voix, verrou)'}
              </p>
            </div>
          </div>

          <div className="flex items-center gap-1.5">
            <button
              type="button"
              onClick={() => void onAction({ action: 'status' })}
              className="inline-flex h-8 w-8 items-center justify-center rounded-xl border border-gray-200 bg-white text-gray-600 hover:bg-gray-50 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-300"
              title="Actualiser"
            >
              <RefreshCw className={`h-3.5 w-3.5 ${loading ? 'animate-spin' : ''}`} />
            </button>
            <button
              type="button"
              onClick={() =>
                void onAction({ action: 'update_config', enabled: !(status?.enabled ?? false) })
              }
              className={`inline-flex items-center gap-1.5 rounded-xl px-3 py-1.5 text-xs font-semibold transition ${
                status?.enabled
                  ? isGf
                    ? 'bg-rose-600 text-white sc-solid-white'
                    : 'bg-indigo-600 text-white sc-solid-white'
                  : 'border border-gray-200 bg-gray-100 text-gray-700 dark:border-white/10 dark:bg-white/[0.06] dark:text-gray-200'
              }`}
            >
              <Power className="h-3.5 w-3.5" />
              <span>{status?.enabled ? 'Veille 24h/24 ON' : 'Activer 24h/24'}</span>
            </button>
          </div>
        </div>

        {/* Live Gauges */}
        {status && (
          <div className="grid grid-cols-3 gap-2 border-t border-gray-100 pt-2.5 text-center dark:border-white/[0.06]">
            <div className="rounded-xl bg-gray-50 px-2 py-1.5 dark:bg-white/[0.03]">
              <div className="text-[10px] font-medium text-gray-500 dark:text-gray-400">
                {isGf ? 'Attachement' : 'Confiance'}
              </div>
              <div className="sc-tabular text-sm font-bold text-gray-900 dark:text-white">
                {status.trustScore}/100
              </div>
            </div>
            <div className="rounded-xl bg-gray-50 px-2 py-1.5 dark:bg-white/[0.03]">
              <div className="text-[10px] font-medium text-gray-500 dark:text-gray-400">Humeur</div>
              <div
                className={`truncate text-sm font-bold capitalize ${
                  isGf ? 'text-rose-600 dark:text-rose-400' : 'text-indigo-600 dark:text-indigo-400'
                }`}
              >
                {status.mood || 'taquine'}
              </div>
            </div>
            <div className="rounded-xl bg-gray-50 px-2 py-1.5 dark:bg-white/[0.03]">
              <div className="text-[10px] font-medium text-gray-500 dark:text-gray-400">RAM libre</div>
              <div className="sc-tabular truncate text-xs font-bold text-gray-900 dark:text-white">
                {hw ? `${hw.availableRamGb} / ${hw.totalRamGb} Go` : '—'}
              </div>
            </div>
          </div>
        )}

        {/* Active Promise Banner */}
        {status?.activePromiseSummary && status.activePromiseUntilMs > Date.now() && (
          <div className="flex items-center justify-between gap-2 rounded-xl border border-rose-200 bg-rose-50 px-3 py-2 text-xs text-rose-900 dark:border-rose-500/30 dark:bg-rose-500/10 dark:text-rose-200">
            <span className="inline-flex items-center gap-1.5 font-medium">
              <Flame className="h-3.5 w-3.5 shrink-0 text-rose-500" />
              <span>
                Promesse active : <strong>{status.activePromiseSummary}</strong> (
                {Math.max(1, Math.ceil((status.activePromiseUntilMs - Date.now()) / 60_000))} min)
              </span>
            </span>
          </div>
        )}

        {/* Quick Actions Bar */}
        <div className="flex flex-wrap items-center gap-2">
          <button
            type="button"
            disabled={isBusy}
            onClick={() => void onAction({ action: 'analyze_now' })}
            className={`inline-flex flex-1 items-center justify-center gap-1.5 rounded-xl px-3 py-2 text-xs font-semibold text-white sc-solid-white transition disabled:opacity-45 ${
              isGf ? 'bg-rose-600 hover:bg-rose-700' : 'bg-blue-600 hover:bg-blue-700'
            }`}
          >
            <Sparkles className="h-3.5 w-3.5" />
            <span>Analyser mon écran maintenant</span>
          </button>
          <button
            type="button"
            onClick={() => void onAction({ action: 'release_all' })}
            className="inline-flex items-center justify-center gap-1.5 rounded-xl border border-emerald-200 bg-emerald-50 px-3 py-2 text-xs font-semibold text-emerald-700 transition hover:bg-emerald-100 dark:border-emerald-500/30 dark:bg-emerald-500/10 dark:text-emerald-300"
            title="Lever immédiatement tous les gels, pauses et blocages"
          >
            <Unlock className="h-3.5 w-3.5" />
            <span>Tout relâcher</span>
          </button>
        </div>

        {/* Download Progress Strip */}
        {hw?.isDownloading && (
          <div className="space-y-1.5 rounded-xl border border-blue-200 bg-blue-50/80 p-3 dark:border-blue-500/30 dark:bg-blue-500/10">
            <div className="flex items-center justify-between text-xs font-semibold text-blue-900 dark:text-blue-200">
              <span className="inline-flex items-center gap-1.5">
                <Loader2 className="h-3.5 w-3.5 animate-spin" />
                Téléchargement modèle Eco-RAM… {hw.downloadProgressPct}%
              </span>
              <button
                type="button"
                onClick={() => void onAction({ action: 'cancel_download' })}
                className="rounded-lg bg-white/80 px-2 py-0.5 text-[11px] font-semibold text-rose-600 dark:bg-black/30 dark:text-rose-300"
              >
                Pause
              </button>
            </div>
            <div className="h-2 w-full overflow-hidden rounded-full bg-blue-200/70 dark:bg-white/10">
              <div
                className="h-full rounded-full bg-blue-600 transition-all"
                style={{ width: `${Math.max(2, hw.downloadProgressPct)}%` }}
              />
            </div>
            <div className="sc-tabular flex justify-between text-[10px] text-blue-700 dark:text-blue-300">
              <span>
                {hw.downloadedMb} Mo / {hw.totalMb} Mo
              </span>
              <span>{hw.downloadSpeedMbSec > 0 ? `${hw.downloadSpeedMbSec} Mo/s` : 'Connexion…'}</span>
            </div>
          </div>
        )}

        {status?.message && (
          <div className="rounded-xl border border-gray-200 bg-gray-50 px-3 py-1.5 text-[11px] text-gray-700 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200">
            {status.message}
          </div>
        )}

        {status?.engineError && (
          <div className="rounded-xl border border-amber-200 bg-amber-50 px-3 py-2 text-[11px] text-amber-800 dark:border-amber-500/30 dark:bg-amber-500/10 dark:text-amber-200">
            {status.engineError}
          </div>
        )}
      </div>

      {/* ==================== INNER NAVIGATION ==================== */}
      <div className="sc-segment grid-cols-4">
        {[
          { id: 'chat' as const, label: 'Chat', Icon: MessageCircle },
          { id: 'engine' as const, label: 'Moteur', Icon: Zap },
          { id: 'config' as const, label: 'Caractère', Icon: Sliders },
          { id: 'logs' as const, label: 'Journal', Icon: History },
        ].map(({ id, label, Icon }) => (
          <button
            key={id}
            type="button"
            onClick={() => setInnerTab(id)}
            className={`inline-flex items-center justify-center gap-1 rounded-lg px-1 py-2 text-[11px] font-semibold transition sm:text-xs ${
              innerTab === id
                ? 'bg-white text-gray-900 shadow-sm dark:bg-[#232a38] dark:text-white'
                : 'text-gray-600 dark:text-gray-300'
            }`}
          >
            <Icon className="h-3.5 w-3.5 shrink-0" />
            <span className="truncate">{label}</span>
          </button>
        ))}
      </div>

      {/* ==================== TAB 1: CHAT ==================== */}
      {innerTab === 'chat' && (
        <div className="sc-card flex flex-col overflow-hidden">
          <div className="flex items-center justify-between border-b border-gray-100 px-4 py-2.5 dark:border-white/[0.06]">
            <span className="inline-flex items-center gap-1.5 text-xs font-semibold text-gray-900 dark:text-white">
              {isGf ? (
                <Heart className="h-4 w-4 text-rose-500" />
              ) : (
                <Bot className="h-4 w-4 text-indigo-500" />
              )}
              Discussion avec {aiName}
            </span>
            {(status?.chatMessages?.length ?? 0) > 0 && (
              <button
                type="button"
                onClick={() => void onAction({ action: 'clear_chat' })}
                className="inline-flex items-center gap-1 text-[11px] font-semibold text-gray-400 hover:text-rose-500"
              >
                <Trash2 className="h-3 w-3" />
                Vider
              </button>
            )}
          </div>

          <div className="max-h-80 min-h-[210px] space-y-2.5 overflow-y-auto p-3.5">
            {!status?.chatMessages || status.chatMessages.length === 0 ? (
              <div className="flex h-44 flex-col items-center justify-center text-center text-xs text-gray-500 dark:text-gray-400">
                <Heart className="mb-2 h-7 w-7 text-rose-400" />
                <p className="font-semibold text-gray-800 dark:text-gray-100">
                  {aiName} est prête (0 Mo RAM, réponse instantanée)
                </p>
                <p className="mt-1 max-w-xs text-[11px]">
                  Parle-lui normalement, négocie du temps, demande un mode focus… ou provoque-la pour voir son côté possessif 😏
                </p>
              </div>
            ) : (
              status.chatMessages.map((m) => (
                <div
                  key={m.id}
                  className={`flex flex-col ${m.role === 'user' ? 'items-end' : 'items-start'}`}
                >
                  <div
                    className={`max-w-[86%] rounded-2xl px-3.5 py-2 text-xs leading-relaxed ${
                      m.role === 'user'
                        ? 'bg-blue-600 text-white sc-solid-white'
                        : isGf
                          ? 'border border-rose-200/80 bg-rose-50/70 text-gray-900 dark:border-rose-500/20 dark:bg-rose-500/10 dark:text-gray-100'
                          : 'border border-gray-200 bg-gray-50 text-gray-900 dark:border-white/10 dark:bg-white/[0.05] dark:text-gray-100'
                    }`}
                  >
                    <p className="whitespace-pre-wrap">{m.text}</p>
                    {m.actionsSummary && (
                      <div className="mt-1.5 inline-flex items-center gap-1 rounded-lg bg-rose-600/15 px-2 py-0.5 text-[10px] font-bold text-rose-700 dark:bg-rose-500/25 dark:text-rose-200">
                        <Zap className="h-2.5 w-2.5" />
                        <span>{m.actionsSummary}</span>
                      </div>
                    )}
                  </div>
                  <span className="mt-0.5 px-1 text-[10px] text-gray-400">
                    {new Date(m.timestamp).toLocaleTimeString('fr-FR', {
                      hour: '2-digit',
                      minute: '2-digit',
                    })}
                    {m.role === 'ai'
                      ? ` · ${m.engineLabel || (m.usedLlm ? 'LLM' : `${aiName} · 0 RAM`)}`
                      : ''}
                  </span>
                </div>
              ))
            )}
            <div ref={chatEndRef} />
          </div>

          {/* 1-Click Quick Chips */}
          <div className="flex gap-1.5 overflow-x-auto border-t border-gray-100 px-3 py-2 dark:border-white/[0.06]">
            {QUICK_CHIPS.map((chip) => (
              <button
                key={chip}
                type="button"
                disabled={chatBusy}
                onClick={() => void sendChatText(chip.replace('Chloé', aiName))}
                className="shrink-0 rounded-full border border-gray-200 bg-gray-50 px-2.5 py-1 text-[11px] font-medium text-gray-700 transition hover:border-rose-300 hover:bg-rose-50 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200"
              >
                {chip.replace('Chloé', aiName)}
              </button>
            ))}
          </div>

          <form
            onSubmit={(e) => void handleSendChat(e)}
            className="flex items-center gap-2 border-t border-gray-100 p-3 dark:border-white/[0.06]"
          >
            <input
              type="text"
              maxLength={800}
              value={chatInput}
              onChange={(e) => setChatInput(e.target.value)}
              placeholder={`Écrire à ${aiName}…`}
              className="sc-input min-w-0 flex-1"
            />
            <button
              type="submit"
              disabled={!chatInput.trim() || chatBusy}
              className={`inline-flex shrink-0 items-center gap-1.5 rounded-xl px-3.5 py-2 text-xs font-semibold text-white sc-solid-white transition disabled:opacity-40 ${
                isGf ? 'bg-rose-600 hover:bg-rose-700' : 'bg-indigo-600 hover:bg-indigo-700'
              }`}
            >
              {chatBusy ? (
                <Loader2 className="h-3.5 w-3.5 animate-spin" />
              ) : (
                <Send className="h-3.5 w-3.5" />
              )}
              <span>Envoyer</span>
            </button>
          </form>
        </div>
      )}

      {/* ==================== TAB 2: ENGINE MODE (ZERO-OOM SELECTOR) ==================== */}
      {innerTab === 'engine' && (
        <div className="space-y-3">
          {/* 3 Ultra-Clear Engine Cards */}
          <div className="grid grid-cols-1 gap-2 sm:grid-cols-3">
            {[
              {
                id: 'instant_native' as const,
                title: 'Instantané',
                badge: '0 Mo RAM · 2 ms',
                desc: '100 % hors-ligne, zéro téléchargement, zéro lag, marche tout de suite.',
                Icon: Zap,
              },
              {
                id: 'cloud_api' as const,
                title: 'Cloud Gratuit',
                badge: '0 Mo RAM · 70B',
                desc: 'Groq (0,3s) / Gemini / OpenRouter : vraie IA 70B ultra-vivante sans RAM.',
                Icon: Cloud,
              },
              {
                id: 'local_lite' as const,
                title: 'Local Eco-RAM',
                badge: '159–521 Mo',
                desc: 'Mini-LLM sur CPU XNNPACK avec auto-déchargement RAM après 4 min.',
                Icon: Cpu,
              },
            ].map(({ id, title, badge, desc, Icon }) => {
              const selected = engineMode === id;
              return (
                <button
                  key={id}
                  type="button"
                  onClick={() => void onAction({ action: 'update_config', engineMode: id })}
                  className={`sc-card flex flex-col items-start gap-1.5 p-3.5 text-left transition ${
                    selected
                      ? 'border-rose-500 bg-rose-50/60 dark:border-rose-400 dark:bg-rose-500/15'
                      : 'hover:bg-gray-50 dark:hover:bg-white/[0.04]'
                  }`}
                >
                  <div className="flex w-full items-center justify-between gap-1">
                    <span className="inline-flex items-center gap-1.5 text-xs font-bold text-gray-900 dark:text-white">
                      <Icon className={`h-3.5 w-3.5 ${selected ? 'text-rose-500' : 'text-gray-400'}`} />
                      {title}
                    </span>
                    <span className="rounded-md bg-emerald-100 px-1.5 py-0.5 text-[9px] font-bold text-emerald-700 dark:bg-emerald-500/20 dark:text-emerald-300">
                      {badge}
                    </span>
                  </div>
                  <p className="text-[11px] leading-snug text-gray-500 dark:text-gray-400">{desc}</p>
                </button>
              );
            })}
          </div>

          {/* CLOUD API SETUP (0 MB RAM, 0.3s, 70B!) */}
          {engineMode === 'cloud_api' && (
            <form onSubmit={(e) => void handleSaveCloud(e)} className="sc-card space-y-3 p-4">
              <div className="flex items-center justify-between">
                <span className="inline-flex items-center gap-1.5 text-xs font-bold text-gray-900 dark:text-white">
                  <KeyRound className="h-4 w-4 text-sky-500" />
                  Cloud Express Gratuit (0 Mo RAM sur le téléphone)
                </span>
                {status?.hasCloudApiKey && (
                  <span className="rounded-full bg-emerald-100 px-2 py-0.5 text-[10px] font-bold text-emerald-700 dark:bg-emerald-500/20 dark:text-emerald-300">
                    Clé active ({status.cloudApiKeyHint})
                  </span>
                )}
              </div>

              <div className="grid grid-cols-2 gap-1.5 sm:grid-cols-4">
                {CLOUD_PROVIDERS.map((p) => (
                  <button
                    key={p.id}
                    type="button"
                    onClick={() =>
                      void onAction({
                        action: 'update_config',
                        engineMode: 'cloud_api',
                        cloudProvider: p.id,
                      })
                    }
                    className={`rounded-xl border p-2 text-left transition ${
                      cloudProvider === p.id
                        ? 'border-sky-500 bg-sky-50 text-sky-900 dark:border-sky-400 dark:bg-sky-500/20 dark:text-sky-100'
                        : 'border-gray-200 bg-gray-50 text-gray-700 dark:border-white/10 dark:bg-white/[0.03] dark:text-gray-300'
                    }`}
                  >
                    <div className="text-[11px] font-bold">{p.label}</div>
                    <div className="text-[9px] opacity-75">{p.badge}</div>
                  </button>
                ))}
              </div>

              <div className="rounded-xl bg-sky-50/70 px-3 py-2 text-[11px] text-sky-900 dark:bg-sky-500/10 dark:text-sky-200">
                <p>{activeProviderPreset.hint}</p>
                {activeProviderPreset.keyUrl && (
                  <a
                    href={activeProviderPreset.keyUrl}
                    target="_blank"
                    rel="noreferrer"
                    className="mt-1 inline-block font-bold underline"
                  >
                    Créer ma clé gratuite en 10s → {activeProviderPreset.keyUrl}
                  </a>
                )}
              </div>

              <div className="space-y-2">
                <input
                  type="password"
                  value={apiKeyDraft}
                  onChange={(e) => setApiKeyDraft(e.target.value)}
                  placeholder={
                    status?.hasCloudApiKey
                      ? `Clé enregistrée (${status.cloudApiKeyHint}) — coller pour remplacer`
                      : `Coller la clé API ${activeProviderPreset.label}…`
                  }
                  className="sc-input w-full"
                />
                {cloudProvider === 'custom' && (
                  <input
                    type="url"
                    value={cloudUrlDraft}
                    onChange={(e) => {
                      setCloudUrlDraft(e.target.value);
                      setCloudDraftDirty(true);
                    }}
                    placeholder="URL compatible OpenAI (ex: https://api.groq.com/openai/v1/chat/completions)"
                    className="sc-input w-full"
                  />
                )}
                <input
                  type="text"
                  value={cloudModelDraft}
                  onChange={(e) => {
                    setCloudModelDraft(e.target.value);
                    setCloudDraftDirty(true);
                  }}
                  placeholder={`Modèle (vide = ${activeProviderPreset.defaultModel})`}
                  className="sc-input w-full"
                />
              </div>

              <div className="flex flex-wrap items-center justify-end gap-2">
                <button
                  type="button"
                  disabled={testingCloud}
                  onClick={() => void handleTestCloud()}
                  className="inline-flex items-center gap-1.5 rounded-xl border border-sky-200 bg-sky-50 px-3 py-1.5 text-xs font-semibold text-sky-700 hover:bg-sky-100 disabled:opacity-45 dark:border-sky-500/30 dark:bg-sky-500/10 dark:text-sky-300"
                >
                  {testingCloud ? (
                    <Loader2 className="h-3.5 w-3.5 animate-spin" />
                  ) : (
                    <Sparkles className="h-3.5 w-3.5" />
                  )}
                  <span>Tester la connexion</span>
                </button>
                <button
                  type="submit"
                  className="inline-flex items-center gap-1.5 rounded-xl bg-sky-600 px-3.5 py-1.5 text-xs font-semibold text-white sc-solid-white hover:bg-sky-700"
                >
                  <CheckCircle2 className="h-3.5 w-3.5" />
                  <span>Enregistrer</span>
                </button>
              </div>
            </form>
          )}

          {/* ECO-RAM LOCAL MODELS (ONLY SHOWN WHEN LOCAL_LITE SELECTED) */}
          {engineMode === 'local_lite' && (
            <div className="space-y-2.5">
              {hw && (
                <div className="sc-card flex flex-wrap items-center justify-between gap-2 px-4 py-3 text-xs">
                  <div className="flex items-center gap-2">
                    <Cpu className="h-4 w-4 text-indigo-500" />
                    <span className="font-semibold text-gray-900 dark:text-white">
                      {hw.deviceModel || 'Android'} · Mode CPU Eco-RAM
                    </span>
                  </div>
                  <div className="sc-tabular flex flex-wrap items-center gap-2 text-[11px] text-gray-500 dark:text-gray-400">
                    <span>RAM libre : {hw.availableRamGb} / {hw.totalRamGb} Go</span>
                    <span>·</span>
                    <span>Stockage : {hw.freeStorageGb} Go</span>
                  </div>
                </div>
              )}

              <div className="flex items-center justify-between rounded-xl border border-amber-200 bg-amber-50/70 px-3 py-2 text-[11px] text-amber-900 dark:border-amber-500/30 dark:bg-amber-500/10 dark:text-amber-200">
                <span>Ancien modèle lourd Phi-4 (3,7 Go) encore sur le disque ?</span>
                <button
                  type="button"
                  onClick={() => void onAction({ action: 'cleanup_legacy_models' })}
                  className="ml-2 shrink-0 rounded-lg bg-amber-600 px-2.5 py-1 font-bold text-white sc-solid-white"
                >
                  Nettoyer
                </button>
              </div>

              {hw?.downloadError && (
                <div className="rounded-xl border border-rose-200 bg-rose-50 px-3.5 py-2 text-xs text-rose-700 dark:border-rose-500/30 dark:bg-rose-500/10 dark:text-rose-200">
                  {hw.downloadError}
                </div>
              )}

              {models.map((m) => {
                const isLoaded = status?.loadedModelId === m.id && status?.engineState === 'ready';
                const isThisDl = hw?.isDownloading && hw?.downloadingModelId === m.id;
                const isRec = hw?.recommendedModelId === m.id;
                return (
                  <div
                    key={m.id}
                    className={`sc-card space-y-2 p-4 ${
                      isLoaded ? 'border-emerald-400 dark:border-emerald-500/50' : ''
                    }`}
                  >
                    <div className="flex flex-wrap items-center gap-1.5">
                      <span className="text-sm font-bold text-gray-900 dark:text-white">{m.name}</span>
                      <span className="rounded-md bg-indigo-50 px-1.5 py-0.5 text-[10px] font-bold text-indigo-700 dark:bg-indigo-500/20 dark:text-indigo-300">
                        {m.badge}
                      </span>
                      {isRec && (
                        <span className="rounded-md bg-emerald-50 px-1.5 py-0.5 text-[10px] font-bold text-emerald-700 dark:bg-emerald-500/20 dark:text-emerald-300">
                          Recommandé Eco-RAM
                        </span>
                      )}
                    </div>
                    <p className="text-[11px] text-gray-500 dark:text-gray-400">{m.subtitle}</p>
                    <div className="flex flex-wrap items-center justify-between gap-2 pt-1">
                      <span className="sc-tabular text-[11px] text-gray-500 dark:text-gray-400">
                        {m.downloaded
                          ? `Installé (${m.sizeMb} Mo)`
                          : m.partialMb > 0
                            ? `En pause (${m.partialMb} / ${m.expectedMb} Mo)`
                            : `Taille : ${m.expectedMb} Mo`}
                      </span>
                      <div className="flex items-center gap-1.5">
                        {!m.downloaded ? (
                          <button
                            type="button"
                            disabled={Boolean(hw?.isDownloading)}
                            onClick={() => void onAction({ action: 'download_model', modelId: m.id })}
                            className="inline-flex items-center gap-1.5 rounded-xl bg-indigo-600 px-3 py-1.5 text-xs font-semibold text-white sc-solid-white hover:bg-indigo-700 disabled:opacity-40"
                          >
                            <Download className="h-3.5 w-3.5" />
                            <span>{isThisDl ? 'En cours…' : m.partialMb > 0 ? 'Reprendre' : 'Télécharger'}</span>
                          </button>
                        ) : (
                          <>
                            {isLoaded ? (
                              <button
                                type="button"
                                onClick={() => void onAction({ action: 'unload_model' })}
                                className="inline-flex items-center gap-1 rounded-xl border border-gray-200 bg-white px-2.5 py-1.5 text-xs font-semibold text-gray-700 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200"
                              >
                                <Square className="h-3 w-3" />
                                <span>Décharger RAM</span>
                              </button>
                            ) : (
                              <button
                                type="button"
                                disabled={status?.engineState === 'loading'}
                                onClick={() => void onAction({ action: 'load_model', modelId: m.id })}
                                className="inline-flex items-center gap-1 rounded-xl bg-emerald-600 px-3 py-1.5 text-xs font-semibold text-white sc-solid-white hover:bg-emerald-700 disabled:opacity-45"
                              >
                                <Play className="h-3 w-3" />
                                <span>Charger (CPU)</span>
                              </button>
                            )}
                            <button
                              type="button"
                              onClick={() => void onAction({ action: 'delete_model', modelId: m.id })}
                              className="inline-flex h-8 w-8 items-center justify-center rounded-xl border border-rose-200 bg-rose-50 text-rose-600 hover:bg-rose-100 dark:border-rose-500/30 dark:bg-rose-500/10 dark:text-rose-300"
                              title="Supprimer le modèle"
                            >
                              <Trash2 className="h-3.5 w-3.5" />
                            </button>
                          </>
                        )}
                      </div>
                    </div>
                  </div>
                );
              })}
            </div>
          )}

          {engineMode === 'instant_native' && (
            <div className="sc-card space-y-2 p-4 text-xs text-gray-600 dark:text-gray-300">
              <div className="font-bold text-gray-900 dark:text-white">
                Mode Instantané actif — Zéro RAM, zéro attente !
              </div>
              <p>
                {aiName} tourne directement en natif dans ton téléphone sans charger de modèle géant en RAM : elle comprend tes messages en français, surveille tes applis, gère les promesses, taquine, bloque, gèle l’écran et parle à voix haute en moins de 2 ms.
              </p>
              <p className="text-[11px] text-gray-500 dark:text-gray-400">
                Astuce : pour des discussions 100 % libres encore plus poussées tout en restant à <strong>0 Mo de RAM</strong>, clique sur <strong>Cloud Gratuit</strong> ci-dessus et colle une clé gratuite Groq (Llama 3.3 70B en 0,3 s) !
              </p>
              <div className="pt-1">
                <button
                  type="button"
                  onClick={() => void onAction({ action: 'cleanup_legacy_models' })}
                  className="inline-flex items-center gap-1.5 rounded-xl border border-gray-200 bg-gray-50 px-3 py-1.5 text-[11px] font-semibold text-gray-700 hover:bg-gray-100 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-200"
                >
                  <Trash2 className="h-3 w-3" />
                  <span>Libérer l’espace des anciens modèles lourds (Phi-4)</span>
                </button>
              </div>
            </div>
          )}
        </div>
      )}

      {/* ==================== TAB 3: PERSONALITY & DIRECTIVE ==================== */}
      {innerTab === 'config' && (
        <div className="space-y-3">
          <div className="sc-card space-y-3 p-4">
            <button
              type="button"
              onClick={() =>
                void onAction({
                  action: 'update_config',
                  autonomousLoopEnabled: !(status?.autonomousLoopEnabled ?? true),
                })
              }
              className="flex w-full items-center justify-between gap-3 text-left"
            >
              <div>
                <div className="text-xs font-semibold text-gray-900 dark:text-white">
                  Surveillance autonome 24h/24
                </div>
                <div className="text-[11px] text-gray-500 dark:text-gray-400">
                  {aiName} surveille tes applis, tes excès nocturnes et tes promesses en continu
                </div>
              </div>
              <span
                className="sc-switch shrink-0"
                data-checked={(status?.autonomousLoopEnabled ?? true) ? 'true' : 'false'}
              >
                <span className="sc-switch-thumb" />
              </span>
            </button>

            <button
              type="button"
              onClick={() =>
                void onAction({
                  action: 'update_config',
                  allowFullControl: !(status?.allowFullControl ?? true),
                })
              }
              className="flex w-full items-center justify-between gap-3 border-t border-gray-100 pt-3 text-left dark:border-white/[0.06]"
            >
              <div>
                <div className="text-xs font-semibold text-gray-900 dark:text-white">
                  Contrôle total sans limite (Freeze, Rideau, Applis, Voix, Verrou)
                </div>
                <div className="text-[11px] text-gray-500 dark:text-gray-400">
                  Laisse {aiName} exécuter directement toutes les actions système
                </div>
              </div>
              <span
                className="sc-switch shrink-0"
                data-checked={(status?.allowFullControl ?? true) ? 'true' : 'false'}
              >
                <span className="sc-switch-thumb" />
              </span>
            </button>

            {/* Personality Picker */}
            <div className="space-y-2 border-t border-gray-100 pt-3 dark:border-white/[0.06]">
              <div className="text-xs font-semibold text-gray-900 dark:text-white">
                Personnalité de l’IA
              </div>
              <div className="grid grid-cols-2 gap-2">
                {PERSONALITIES.map((p) => {
                  const active = personality === p.id;
                  return (
                    <button
                      key={p.id}
                      type="button"
                      onClick={() => void onAction({ action: 'update_config', personality: p.id })}
                      className={`rounded-xl border p-2.5 text-left transition ${
                        p.featured ? 'col-span-2' : ''
                      } ${
                        active
                          ? p.featured
                            ? 'border-rose-500 bg-rose-50 text-rose-900 dark:border-rose-400 dark:bg-rose-500/20 dark:text-rose-100'
                            : 'border-indigo-500 bg-indigo-50 text-indigo-900 dark:border-indigo-400 dark:bg-indigo-500/20 dark:text-indigo-100'
                          : 'border-gray-200 bg-gray-50 text-gray-700 hover:bg-gray-100 dark:border-white/10 dark:bg-white/[0.03] dark:text-gray-200'
                      }`}
                    >
                      <div className="text-xs font-bold">{p.label}</div>
                      <div className="text-[10px] opacity-80">{p.desc}</div>
                    </button>
                  );
                })}
              </div>
            </div>

            {/* Check Interval */}
            <div className="border-t border-gray-100 pt-3 dark:border-white/[0.06]">
              <div className="mb-1.5 text-[11px] font-semibold text-gray-700 dark:text-gray-300">
                Fréquence d’observation
              </div>
              <div className="grid grid-cols-4 gap-1.5">
                {INTERVAL_PRESETS.map((it) => (
                  <button
                    key={it.sec}
                    type="button"
                    onClick={() =>
                      void onAction({ action: 'update_config', checkIntervalSec: it.sec })
                    }
                    className={`rounded-lg py-1.5 text-[11px] font-semibold transition ${
                      (status?.checkIntervalSec ?? 90) === it.sec
                        ? isGf
                          ? 'bg-rose-600 text-white sc-solid-white'
                          : 'bg-indigo-600 text-white sc-solid-white'
                        : 'bg-gray-100 text-gray-700 dark:bg-white/[0.06] dark:text-gray-300'
                    }`}
                  >
                    {it.label}
                  </button>
                ))}
              </div>
            </div>
          </div>

          {/* Name & Custom Directive */}
          <form onSubmit={(e) => void handleSaveIdentityAndDirective(e)} className="sc-card space-y-2.5 p-4">
            <div className="text-xs font-semibold text-gray-900 dark:text-white">
              Prénom & consignes spéciales
            </div>
            <input
              type="text"
              maxLength={24}
              value={aiNameDraft}
              onChange={(e) => {
                setAiNameDraft(e.target.value);
                setAiNameDirty(true);
              }}
              placeholder="Prénom de l’IA (ex: Chloé, Léa, Luna…)"
              className="sc-input w-full"
            />
            <textarea
              rows={3}
              maxLength={1200}
              value={directiveDraft}
              onChange={(e) => {
                setDirectiveDraft(e.target.value);
                setDirectiveDirty(true);
              }}
              placeholder="Ex : Sois très jalouse si je reste sur TikTok ou Instagram plus de 10 min, gèle l’écran 3 min avec une petite pique, mais récompense-moi quand je bosse bien."
              className="sc-input w-full resize-none"
            />
            <div className="flex justify-end">
              <button
                type="submit"
                className={`inline-flex items-center gap-1.5 rounded-xl px-3.5 py-2 text-xs font-semibold text-white sc-solid-white ${
                  isGf ? 'bg-rose-600 hover:bg-rose-700' : 'bg-indigo-600 hover:bg-indigo-700'
                }`}
              >
                <CheckCircle2 className="h-3.5 w-3.5" />
                <span>Enregistrer</span>
              </button>
            </div>
          </form>

          {/* Memory Notes */}
          <div className="sc-card space-y-2 p-4">
            <div className="flex items-center justify-between">
              <span className="text-xs font-semibold text-gray-900 dark:text-white">
                Mémoire de {aiName} ({status?.memoryNotes?.length ?? 0})
              </span>
              <button
                type="button"
                onClick={() => void onAction({ action: 'clear_memory' })}
                className="text-[11px] font-semibold text-gray-400 hover:text-rose-500"
              >
                Réinitialiser
              </button>
            </div>
            {!status?.memoryNotes || status.memoryNotes.length === 0 ? (
              <div className="text-[11px] text-gray-500 dark:text-gray-400">
                {aiName} retiendra ici tes promesses, tes sessions sérieuses et tes petits écarts.
              </div>
            ) : (
              <ul className="space-y-1 text-[11px] text-gray-700 dark:text-gray-300">
                {status.memoryNotes.map((n, idx) => (
                  <li key={idx} className="rounded-lg bg-gray-50 px-2.5 py-1.5 dark:bg-white/[0.03]">
                    • {n}
                  </li>
                ))}
              </ul>
            )}
          </div>
        </div>
      )}

      {/* ==================== TAB 4: DECISION JOURNAL ==================== */}
      {innerTab === 'logs' && (
        <div className="sc-card overflow-hidden">
          <div className="flex items-center justify-between border-b border-gray-100 px-4 py-3 dark:border-white/[0.06]">
            <span className="inline-flex items-center gap-1.5 text-xs font-semibold text-gray-900 dark:text-white">
              <Activity className="h-4 w-4 text-rose-500" />
              Actions exécutées par {aiName} ({status?.decisions?.length ?? 0})
            </span>
            {(status?.decisions?.length ?? 0) > 0 && (
              <button
                type="button"
                onClick={() => void onAction({ action: 'clear_decisions' })}
                className="inline-flex items-center gap-1 text-[11px] font-semibold text-gray-400 hover:text-rose-500"
              >
                <Trash2 className="h-3 w-3" />
                Effacer
              </button>
            )}
          </div>

          {!status?.decisions || status.decisions.length === 0 ? (
            <div className="p-8 text-center text-xs text-gray-500 dark:text-gray-400">
              Aucune action enregistrée pour le moment.
            </div>
          ) : (
            <div className="max-h-96 divide-y divide-gray-100 overflow-y-auto dark:divide-white/[0.05]">
              {status.decisions.map((d) => (
                <div key={d.id} className="space-y-1.5 px-4 py-3 text-xs">
                  <div className="flex items-center justify-between gap-2">
                    <span className="inline-flex items-center gap-1.5 font-semibold text-gray-900 dark:text-white">
                      <span className="rounded bg-gray-100 px-1.5 py-0.5 text-[10px] font-bold uppercase text-gray-600 dark:bg-white/10 dark:text-gray-300">
                        {d.trigger}
                      </span>
                      <span>{d.appName}</span>
                    </span>
                    <span className="sc-tabular text-[10px] text-gray-400">
                      {new Date(d.timestamp).toLocaleTimeString('fr-FR', {
                        hour: '2-digit',
                        minute: '2-digit',
                      })}
                    </span>
                  </div>
                  <p className="text-[11px] text-gray-600 dark:text-gray-300">{d.reasoning}</p>
                  {d.actions && d.actions.length > 0 && (
                    <div className="flex flex-wrap gap-1 pt-0.5">
                      {d.actions.map((a, idx) => (
                        <span
                          key={idx}
                          className="inline-flex items-center gap-1 rounded-md bg-rose-50 px-2 py-0.5 text-[10px] font-bold text-rose-700 dark:bg-rose-500/20 dark:text-rose-200"
                        >
                          <Zap className="h-2.5 w-2.5" />
                          {a}
                        </span>
                      ))}
                    </div>
                  )}
                </div>
              ))}
            </div>
          )}
        </div>
      )}
    </div>
  );
};
