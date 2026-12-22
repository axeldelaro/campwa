import React, { useEffect, useRef, useState } from 'react';
import {
  Activity,
  Bot,
  Brain,
  CheckCircle2,
  Cpu,
  Download,
  Heart,
  History,
  Loader2,
  MessageCircle,
  Play,
  Power,
  RefreshCw,
  Send,
  ShieldAlert,
  Sliders,
  Sparkles,
  Square,
  Trash2,
  Unlock,
  Zap,
} from 'lucide-react';
import type { CmdLocalAiMsg, DataLocalAiStatusMsg } from '../types/sentinel';

interface LocalAiTabProps {
  status: DataLocalAiStatusMsg | null;
  loading: boolean;
  onAction: (opts: Omit<CmdLocalAiMsg, 'type' | 'requestId' | 'ts'>) => Promise<void>;
}

const PERSONALITIES: Array<{
  id: 'humain' | 'bienveillant' | 'coach' | 'strict';
  label: string;
  desc: string;
}> = [
  { id: 'humain', label: 'Humain', desc: 'Naturel, nuancé & réaliste' },
  { id: 'bienveillant', label: 'Bienveillant', desc: 'Chaleureux & pédagogue' },
  { id: 'coach', label: 'Coach', desc: 'Direct & orienté discipline' },
  { id: 'strict', label: 'Ferme', desc: 'Exigeant & réactif' },
];

const INTERVAL_PRESETS = [
  { sec: 45, label: '45s' },
  { sec: 90, label: '90s' },
  { sec: 180, label: '3m' },
  { sec: 300, label: '5m' },
];

export const LocalAiTab: React.FC<LocalAiTabProps> = ({ status, loading, onAction }) => {
  const [innerTab, setInnerTab] = useState<'chat' | 'models' | 'config' | 'logs'>('chat');
  const [chatInput, setChatInput] = useState('');
  const [chatBusy, setChatBusy] = useState(false);
  const [directiveDraft, setDirectiveDraft] = useState('');
  const [directiveDirty, setDirectiveDirty] = useState(false);
  const chatEndRef = useRef<HTMLDivElement | null>(null);

  useEffect(() => {
    if (status && !directiveDirty) {
      setDirectiveDraft(status.customDirective || '');
    }
  }, [status?.customDirective, directiveDirty, status]);

  // Auto-poll live download / loading / generating progress
  useEffect(() => {
    const active =
      Boolean(status?.hardware?.isDownloading) ||
      status?.engineState === 'loading' ||
      status?.engineState === 'generating';
    if (!active) return;
    const t = window.setInterval(() => {
      if (!document.hidden) {
        void onAction({ action: 'status' });
      }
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
  const anyDownloaded = models.some((m) => m.downloaded);
  const isBusy =
    loading ||
    chatBusy ||
    status?.engineState === 'loading' ||
    status?.engineState === 'generating';

  const handleSendChat = async (e: React.FormEvent) => {
    e.preventDefault();
    const clean = chatInput.trim();
    if (!clean || chatBusy) return;
    setChatInput('');
    setChatBusy(true);
    try {
      await onAction({ action: 'chat', text: clean });
    } finally {
      window.setTimeout(() => setChatBusy(false), 600);
    }
  };

  const handleSaveDirective = async (e: React.FormEvent) => {
    e.preventDefault();
    setDirectiveDirty(false);
    await onAction({ action: 'update_config', customDirective: directiveDraft.trim() });
  };

  const engineBadge = () => {
    const st = status?.engineState ?? 'unloaded';
    if (st === 'generating') {
      return (
        <span className="inline-flex items-center gap-1 rounded-full bg-blue-100 px-2 py-0.5 text-[10px] font-bold text-blue-700 dark:bg-blue-500/20 dark:text-blue-300">
          <Loader2 className="h-2.5 w-2.5 animate-spin" />
          Réflexion…
        </span>
      );
    }
    if (st === 'loading') {
      return (
        <span className="inline-flex items-center gap-1 rounded-full bg-amber-100 px-2 py-0.5 text-[10px] font-bold text-amber-700 dark:bg-amber-500/20 dark:text-amber-300">
          <Loader2 className="h-2.5 w-2.5 animate-spin" />
          Chargement…
        </span>
      );
    }
    if (st === 'ready') {
      return (
        <span className="inline-flex items-center gap-1 rounded-full bg-emerald-100 px-2 py-0.5 text-[10px] font-bold text-emerald-700 dark:bg-emerald-500/20 dark:text-emerald-300">
          <CheckCircle2 className="h-2.5 w-2.5" />
          LLM Prêt · {status?.activeBackend || 'Local'}
          {status?.lastTokensPerSec ? ` · ${status.lastTokensPerSec} tok/s` : ''}
        </span>
      );
    }
    if (st === 'error') {
      return (
        <span className="inline-flex items-center gap-1 rounded-full bg-rose-100 px-2 py-0.5 text-[10px] font-bold text-rose-700 dark:bg-rose-500/20 dark:text-rose-300">
          Erreur moteur
        </span>
      );
    }
    return (
      <span className="inline-flex items-center gap-1 rounded-full bg-gray-100 px-2 py-0.5 text-[10px] font-semibold text-gray-600 dark:bg-white/10 dark:text-gray-300">
        {anyDownloaded ? 'Modèle en veille' : 'Modèle à télécharger'}
      </span>
    );
  };

  return (
    <div className="space-y-3.5">
      {/* ==================== HEADER & MASTER AUTONOMY CARD ==================== */}
      <div className="sc-card space-y-3 p-4">
        <div className="flex flex-wrap items-start justify-between gap-2.5">
          <div className="flex items-center gap-2.5">
            <div
              className={`flex h-10 w-10 shrink-0 items-center justify-center rounded-2xl text-white sc-solid-white shadow-sm ${
                status?.enabled ? 'bg-indigo-600' : 'bg-slate-700'
              }`}
            >
              <Brain className="h-5 w-5" />
            </div>
            <div>
              <div className="flex flex-wrap items-center gap-1.5">
                <h3 className="text-sm font-bold text-gray-900 dark:text-white">
                  IA Locale Autonome (100 % hors-ligne)
                </h3>
                {engineBadge()}
              </div>
              <p className="mt-0.5 text-[11px] text-gray-500 dark:text-gray-400">
                0 € · 0 quota · Contrôle total (écran, gel tactile, rideau, applis, quotas, voix, verrou)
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
                  ? 'bg-indigo-600 text-white sc-solid-white'
                  : 'border border-gray-200 bg-gray-100 text-gray-700 dark:border-white/10 dark:bg-white/[0.06] dark:text-gray-200'
              }`}
            >
              <Power className="h-3.5 w-3.5" />
              <span>{status?.enabled ? 'IA Active' : 'Activer IA'}</span>
            </button>
          </div>
        </div>

        {/* Live Behavioral Gauges + Hardware Chip */}
        {status && (
          <div className="grid grid-cols-3 gap-2 border-t border-gray-100 pt-2.5 text-center dark:border-white/[0.06]">
            <div className="rounded-xl bg-gray-50 px-2 py-1.5 dark:bg-white/[0.03]">
              <div className="text-[10px] font-medium text-gray-500 dark:text-gray-400">Confiance</div>
              <div className="sc-tabular text-sm font-bold text-gray-900 dark:text-white">
                {status.trustScore}/100
              </div>
            </div>
            <div className="rounded-xl bg-gray-50 px-2 py-1.5 dark:bg-white/[0.03]">
              <div className="text-[10px] font-medium text-gray-500 dark:text-gray-400">Humeur IA</div>
              <div className="truncate text-sm font-bold capitalize text-indigo-600 dark:text-indigo-400">
                {status.mood || 'calme'}
              </div>
            </div>
            <div className="rounded-xl bg-gray-50 px-2 py-1.5 dark:bg-white/[0.03]">
              <div className="text-[10px] font-medium text-gray-500 dark:text-gray-400">Matériel</div>
              <div className="sc-tabular truncate text-xs font-bold text-gray-900 dark:text-white">
                {hw ? `${hw.totalRamGb} Go RAM` : '—'}
              </div>
            </div>
          </div>
        )}

        {/* Active Negotiated Promise Banner */}
        {status?.activePromiseSummary && status.activePromiseUntilMs > Date.now() && (
          <div className="flex items-center justify-between gap-2 rounded-xl border border-amber-200 bg-amber-50 px-3 py-2 text-xs text-amber-900 dark:border-amber-500/30 dark:bg-amber-500/10 dark:text-amber-200">
            <span className="inline-flex items-center gap-1.5 font-medium">
              <Heart className="h-3.5 w-3.5 shrink-0 text-amber-500" />
              <span>
                Accord actif : <strong>{status.activePromiseSummary}</strong> (
                {Math.max(1, Math.ceil((status.activePromiseUntilMs - Date.now()) / 60_000))} min)
              </span>
            </span>
          </div>
        )}

        {/* Quick Actions Bar: Analyze Now + Release All */}
        <div className="flex flex-wrap items-center gap-2">
          <button
            type="button"
            disabled={isBusy}
            onClick={() => void onAction({ action: 'analyze_now' })}
            className="inline-flex flex-1 items-center justify-center gap-1.5 rounded-xl bg-blue-600 px-3 py-2 text-xs font-semibold text-white sc-solid-white transition hover:bg-blue-700 disabled:opacity-45"
          >
            <Sparkles className="h-3.5 w-3.5" />
            <span>Analyser l’écran & agir maintenant</span>
          </button>
          <button
            type="button"
            onClick={() => void onAction({ action: 'release_all' })}
            className="inline-flex items-center justify-center gap-1.5 rounded-xl border border-emerald-200 bg-emerald-50 px-3 py-2 text-xs font-semibold text-emerald-700 transition hover:bg-emerald-100 dark:border-emerald-500/30 dark:bg-emerald-500/10 dark:text-emerald-300"
            title="Lever immédiatement tous les gels, pauses et blocages appliqués"
          >
            <Unlock className="h-3.5 w-3.5" />
            <span>Tout relâcher</span>
          </button>
        </div>

        {/* Download Progress Strip (visible from any inner tab) */}
        {hw?.isDownloading && (
          <div className="space-y-1.5 rounded-xl border border-blue-200 bg-blue-50/80 p-3 dark:border-blue-500/30 dark:bg-blue-500/10">
            <div className="flex items-center justify-between text-xs font-semibold text-blue-900 dark:text-blue-200">
              <span className="inline-flex items-center gap-1.5">
                <Loader2 className="h-3.5 w-3.5 animate-spin" />
                Téléchargement du modèle local… {hw.downloadProgressPct}%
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

        {!anyDownloaded && !hw?.isDownloading && (
          <div className="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-indigo-200 bg-indigo-50/70 px-3 py-2 text-xs text-indigo-900 dark:border-indigo-500/30 dark:bg-indigo-500/10 dark:text-indigo-200">
            <span>
              Aucun modèle LLM encore téléchargé sur le téléphone (mode gouverneur léger actif).
            </span>
            <button
              type="button"
              onClick={() => {
                setInnerTab('models');
                void onAction({
                  action: 'download_model',
                  modelId: hw?.recommendedModelId || 'qwen25_1_5b',
                });
              }}
              className="inline-flex items-center gap-1 rounded-lg bg-indigo-600 px-2.5 py-1 text-[11px] font-bold text-white sc-solid-white"
            >
              <Download className="h-3 w-3" />
              <span>Télécharger le modèle recommandé</span>
            </button>
          </div>
        )}

        {status?.engineError && (
          <div className="rounded-xl border border-rose-200 bg-rose-50 px-3 py-2 text-[11px] text-rose-700 dark:border-rose-500/30 dark:bg-rose-500/10 dark:text-rose-200">
            {status.engineError}
          </div>
        )}
      </div>

      {/* ==================== INNER NAVIGATION (CHAT | MODÈLES | RÉGLAGES | JOURNAL) ==================== */}
      <div className="sc-segment grid-cols-4">
        {[
          { id: 'chat' as const, label: 'Chat IA', Icon: MessageCircle },
          { id: 'models' as const, label: 'Modèles', Icon: Cpu },
          { id: 'config' as const, label: 'Règles IA', Icon: Sliders },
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

      {/* ==================== TAB 1: DIRECT HUMAN CHAT & NEGOTIATION ==================== */}
      {innerTab === 'chat' && (
        <div className="sc-card flex flex-col overflow-hidden">
          <div className="flex items-center justify-between border-b border-gray-100 px-4 py-2.5 dark:border-white/[0.06]">
            <span className="inline-flex items-center gap-1.5 text-xs font-semibold text-gray-900 dark:text-white">
              <Bot className="h-4 w-4 text-indigo-500" />
              Discussion & Négociation directe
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
            {(!status?.chatMessages || status.chatMessages.length === 0) ? (
              <div className="flex h-44 flex-col items-center justify-center text-center text-xs text-gray-500 dark:text-gray-400">
                <Brain className="mb-2 h-7 w-7 text-indigo-400" />
                <p className="font-medium text-gray-700 dark:text-gray-200">
                  Parle naturellement à l’IA locale
                </p>
                <p className="mt-1 max-w-xs text-[11px]">
                  Exemples : « Donne-moi 10 min pour finir mon travail », « Gèle l’écran 5 min », « Bloque TikTok pendant 1h », « Active le Mode Rideau ».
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
                        : 'border border-gray-200 bg-gray-50 text-gray-900 dark:border-white/10 dark:bg-white/[0.05] dark:text-gray-100'
                    }`}
                  >
                    <p className="whitespace-pre-wrap">{m.text}</p>
                    {m.actionsSummary && (
                      <div className="mt-1.5 inline-flex items-center gap-1 rounded-lg bg-indigo-600/15 px-2 py-0.5 text-[10px] font-bold text-indigo-700 dark:bg-indigo-500/25 dark:text-indigo-300">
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
                    {m.role === 'ai' ? (m.usedLlm ? ' · LLM Local' : ' · Gouverneur') : ''}
                  </span>
                </div>
              ))
            )}
            <div ref={chatEndRef} />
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
              placeholder="Écrire à l’IA locale (négocier, demander une action…)"
              className="sc-input min-w-0 flex-1"
            />
            <button
              type="submit"
              disabled={!chatInput.trim() || chatBusy}
              className="inline-flex shrink-0 items-center gap-1.5 rounded-xl bg-indigo-600 px-3.5 py-2 text-xs font-semibold text-white sc-solid-white transition hover:bg-indigo-700 disabled:opacity-40"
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

      {/* ==================== TAB 2: ON-DEVICE MODELS HUB (100% FREE, UNGATED) ==================== */}
      {innerTab === 'models' && (
        <div className="space-y-3">
          {hw && (
            <div className="sc-card flex flex-wrap items-center justify-between gap-2 px-4 py-3 text-xs">
              <div className="flex items-center gap-2">
                <Cpu className="h-4 w-4 text-indigo-500" />
                <span className="font-semibold text-gray-900 dark:text-white">
                  {hw.deviceModel || 'Appareil Android'}
                </span>
              </div>
              <div className="sc-tabular flex flex-wrap items-center gap-2 text-[11px] text-gray-500 dark:text-gray-400">
                <span>RAM : {hw.availableRamGb} / {hw.totalRamGb} Go</span>
                <span>·</span>
                <span>Stockage libre : {hw.freeStorageGb} Go</span>
              </div>
            </div>
          )}

          {hw?.downloadError && (
            <div className="rounded-xl border border-amber-200 bg-amber-50 px-3.5 py-2.5 text-xs text-amber-800 dark:border-amber-500/30 dark:bg-amber-500/10 dark:text-amber-200">
              {hw.downloadError}
            </div>
          )}

          <div className="space-y-2.5">
            {models.map((m) => {
              const isSelected = status?.selectedModelId === m.id;
              const isLoaded = status?.loadedModelId === m.id && status?.engineState === 'ready';
              const isThisDl = hw?.isDownloading && hw?.downloadingModelId === m.id;
              const isRecommended = hw?.recommendedModelId === m.id;
              return (
                <div
                  key={m.id}
                  className={`sc-card space-y-2.5 p-4 ${
                    isLoaded
                      ? 'border-emerald-300 dark:border-emerald-500/40'
                      : isSelected
                        ? 'border-indigo-300 dark:border-indigo-500/40'
                        : ''
                  }`}
                >
                  <div className="flex items-start justify-between gap-2">
                    <div>
                      <div className="flex flex-wrap items-center gap-1.5">
                        <span className="text-sm font-bold text-gray-900 dark:text-white">
                          {m.name}
                        </span>
                        <span className="rounded-md bg-indigo-50 px-1.5 py-0.5 text-[10px] font-bold text-indigo-700 dark:bg-indigo-500/20 dark:text-indigo-300">
                          {m.badge}
                        </span>
                        {isRecommended && (
                          <span className="rounded-md bg-emerald-50 px-1.5 py-0.5 text-[10px] font-bold text-emerald-700 dark:bg-emerald-500/20 dark:text-emerald-300">
                            Recommandé pour cet appareil
                          </span>
                        )}
                      </div>
                      <p className="mt-1 text-[11px] text-gray-500 dark:text-gray-400">
                        {m.subtitle}
                      </p>
                    </div>
                  </div>

                  <div className="flex flex-wrap items-center justify-between gap-2 pt-1">
                    <span className="sc-tabular text-[11px] text-gray-500 dark:text-gray-400">
                      {m.downloaded
                        ? `Installé (${m.sizeMb} Mo)`
                        : m.partialMb > 0
                          ? `En pause (${m.partialMb} / ${m.expectedMb} Mo)`
                          : `Taille : ~${(m.expectedMb / 1024).toFixed(2)} Go · RAM min ${m.minRamGb} Go`}
                    </span>

                    <div className="flex items-center gap-1.5">
                      {!m.downloaded ? (
                        <button
                          type="button"
                          disabled={Boolean(hw?.isDownloading)}
                          onClick={() => void onAction({ action: 'download_model', modelId: m.id })}
                          className="inline-flex items-center gap-1.5 rounded-xl bg-indigo-600 px-3 py-1.5 text-xs font-semibold text-white sc-solid-white transition hover:bg-indigo-700 disabled:opacity-40"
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
                              <span>Charger en RAM</span>
                            </button>
                          )}
                          <button
                            type="button"
                            onClick={() => void onAction({ action: 'delete_model', modelId: m.id })}
                            className="inline-flex h-8 w-8 items-center justify-center rounded-xl border border-rose-200 bg-rose-50 text-rose-600 hover:bg-rose-100 dark:border-rose-500/30 dark:bg-rose-500/10 dark:text-rose-300"
                            title="Supprimer le fichier modèle"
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
        </div>
      )}

      {/* ==================== TAB 3: PERSONALITY, AUTONOMY & DIRECTIVE ==================== */}
      {innerTab === 'config' && (
        <div className="space-y-3">
          <div className="sc-card space-y-3 p-4">
            {/* Autonomous 24/7 Loop Toggle */}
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
                  Observation & intervention autonome 24h/24
                </div>
                <div className="text-[11px] text-gray-500 dark:text-gray-400">
                  Surveille l’écran, le temps passé et les promesses en continu
                </div>
              </div>
              <span
                className="sc-switch shrink-0"
                data-checked={(status?.autonomousLoopEnabled ?? true) ? 'true' : 'false'}
              >
                <span className="sc-switch-thumb" />
              </span>
            </button>

            {/* Full Control Toggle */}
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
                  Contrôle total sans limite (Écran, Freeze, Rideau, Applis, Verrou)
                </div>
                <div className="text-[11px] text-gray-500 dark:text-gray-400">
                  Autorise l’IA locale à exécuter directement toutes les actions système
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
                Personnalité humaine de l’IA
              </div>
              <div className="grid grid-cols-2 gap-2">
                {PERSONALITIES.map((p) => {
                  const active = (status?.personality ?? 'humain') === p.id;
                  return (
                    <button
                      key={p.id}
                      type="button"
                      onClick={() => void onAction({ action: 'update_config', personality: p.id })}
                      className={`rounded-xl border p-2.5 text-left transition ${
                        active
                          ? 'border-indigo-500 bg-indigo-50 text-indigo-900 dark:border-indigo-400 dark:bg-indigo-500/20 dark:text-indigo-100'
                          : 'border-gray-200 bg-gray-50 text-gray-700 hover:bg-gray-100 dark:border-white/10 dark:bg-white/[0.03] dark:text-gray-200'
                      }`}
                    >
                      <div className="text-xs font-bold">{p.label}</div>
                      <div className="text-[10px] opacity-75">{p.desc}</div>
                    </button>
                  );
                })}
              </div>
            </div>

            {/* Check Interval & Backend */}
            <div className="grid grid-cols-1 gap-3 border-t border-gray-100 pt-3 sm:grid-cols-2 dark:border-white/[0.06]">
              <div>
                <div className="mb-1.5 text-[11px] font-semibold text-gray-700 dark:text-gray-300">
                  Fréquence d’observation
                </div>
                <div className="grid grid-cols-4 gap-1">
                  {INTERVAL_PRESETS.map((it) => (
                    <button
                      key={it.sec}
                      type="button"
                      onClick={() =>
                        void onAction({ action: 'update_config', checkIntervalSec: it.sec })
                      }
                      className={`rounded-lg py-1.5 text-[11px] font-semibold transition ${
                        (status?.checkIntervalSec ?? 90) === it.sec
                          ? 'bg-indigo-600 text-white sc-solid-white'
                          : 'bg-gray-100 text-gray-700 dark:bg-white/[0.06] dark:text-gray-300'
                      }`}
                    >
                      {it.label}
                    </button>
                  ))}
                </div>
              </div>

              <div>
                <div className="mb-1.5 text-[11px] font-semibold text-gray-700 dark:text-gray-300">
                  Accélération matérielle
                </div>
                <div className="grid grid-cols-3 gap-1">
                  {(
                    [
                      { id: 'auto', label: 'Auto' },
                      { id: 'gpu', label: 'GPU' },
                      { id: 'cpu', label: 'CPU' },
                    ] as const
                  ).map((b) => (
                    <button
                      key={b.id}
                      type="button"
                      onClick={() =>
                        void onAction({ action: 'update_config', backendPreference: b.id })
                      }
                      className={`rounded-lg py-1.5 text-[11px] font-semibold transition ${
                        (status?.backendPreference ?? 'auto') === b.id
                          ? 'bg-indigo-600 text-white sc-solid-white'
                          : 'bg-gray-100 text-gray-700 dark:bg-white/[0.06] dark:text-gray-300'
                      }`}
                    >
                      {b.label}
                    </button>
                  ))}
                </div>
              </div>
            </div>
          </div>

          {/* Custom Free-Form Human Directive */}
          <form onSubmit={(e) => void handleSaveDirective(e)} className="sc-card space-y-2.5 p-4">
            <div className="text-xs font-semibold text-gray-900 dark:text-white">
              Consigne libre personnalisée (en français)
            </div>
            <p className="text-[11px] text-gray-500 dark:text-gray-400">
              Explique à l’IA exactement comment tu veux qu’elle gère ton téléphone au quotidien.
            </p>
            <textarea
              rows={3}
              maxLength={1200}
              value={directiveDraft}
              onChange={(e) => {
                setDirectiveDraft(e.target.value);
                setDirectiveDirty(true);
              }}
              placeholder="Ex : Après 23h sois très ferme et verrouille si je reste sur les réseaux. Si je scroll plus de 15 min, gèle l’écran 5 min avec un message motivant. Laisse les applis de travail ouvertes."
              className="sc-input w-full resize-none"
            />
            <div className="flex justify-end">
              <button
                type="submit"
                className="inline-flex items-center gap-1.5 rounded-xl bg-indigo-600 px-3.5 py-2 text-xs font-semibold text-white sc-solid-white hover:bg-indigo-700"
              >
                <CheckCircle2 className="h-3.5 w-3.5" />
                <span>Enregistrer la consigne</span>
              </button>
            </div>
          </form>

          {/* AI Memory Notes */}
          <div className="sc-card space-y-2 p-4">
            <div className="flex items-center justify-between">
              <span className="text-xs font-semibold text-gray-900 dark:text-white">
                Mémoire comportementale ({status?.memoryNotes?.length ?? 0})
              </span>
              <button
                type="button"
                onClick={() => void onAction({ action: 'clear_memory' })}
                className="text-[11px] font-semibold text-gray-400 hover:text-rose-500"
              >
                Réinitialiser
              </button>
            </div>
            {(!status?.memoryNotes || status.memoryNotes.length === 0) ? (
              <div className="text-[11px] text-gray-500 dark:text-gray-400">
                L’IA notera ici les promesses tenues, habitudes et observations au fil des jours.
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

      {/* ==================== TAB 4: TRANSPARENT AI DECISION JOURNAL ==================== */}
      {innerTab === 'logs' && (
        <div className="sc-card overflow-hidden">
          <div className="flex items-center justify-between border-b border-gray-100 px-4 py-3 dark:border-white/[0.06]">
            <span className="inline-flex items-center gap-1.5 text-xs font-semibold text-gray-900 dark:text-white">
              <Activity className="h-4 w-4 text-indigo-500" />
              Décisions & Actions exécutées ({status?.decisions?.length ?? 0})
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

          {(!status?.decisions || status.decisions.length === 0) ? (
            <div className="p-8 text-center text-xs text-gray-500 dark:text-gray-400">
              Aucune décision autonome enregistrée pour le moment.
            </div>
          ) : (
            <div className="max-h-96 divide-y divide-gray-100 overflow-y-auto dark:divide-white/[0.05]">
              {status.decisions.map((d) => (
                <div key={d.id} className="space-y-1.5 px-4 py-3 text-xs">
                  <div className="flex items-center justify-between gap-2">
                    <span className="inline-flex items-center gap-1.5 font-semibold text-gray-900 dark:text-white">
                      <ShieldAlert className="h-3.5 w-3.5 text-indigo-500" />
                      {d.appName || 'Système'}
                    </span>
                    <span className="sc-tabular text-[10px] text-gray-400">
                      {new Date(d.timestamp).toLocaleTimeString('fr-FR', {
                        hour: '2-digit',
                        minute: '2-digit',
                      })}
                      {d.usedLlm ? ' · LLM' : ''}
                    </span>
                  </div>
                  {d.reasoning && (
                    <p className="text-[11px] text-gray-600 dark:text-gray-300">{d.reasoning}</p>
                  )}
                  {d.actions && d.actions.length > 0 && (
                    <div className="flex flex-wrap gap-1">
                      {d.actions.map((a, idx) => (
                        <span
                          key={idx}
                          className="rounded-md bg-indigo-50 px-2 py-0.5 text-[10px] font-bold text-indigo-700 dark:bg-indigo-500/20 dark:text-indigo-300"
                        >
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
