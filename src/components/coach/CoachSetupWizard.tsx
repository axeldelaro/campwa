import React, { useEffect, useRef, useState } from 'react';
import {
  ArrowLeft,
  ArrowRight,
  BatteryCharging,
  Bell,
  Camera,
  CheckCircle2,
  Cpu,
  Flame,
  Globe,
  KeyRound,
  Layers,
  Lock,
  ShieldCheck,
  Sparkles,
  Wallet,
} from 'lucide-react';
import { SentinelNative } from '../../native/sentinelPlugin';
import type { CoachState, CoachVoiceStyle } from '../../types/coach';
import type { NativePortalState } from '../../types/sentinel';
import { CoachAvatar, compressAvatarFile } from './CoachAvatar';
import { PhotoBankPickerCard } from './PhotoBankPickerCard';

interface CoachSetupWizardProps {
  portal: NativePortalState | null;
  onActivated: (state: CoachState) => void;
  onOpenLegacyWebMode: () => void;
}

const ESSENTIAL_SAFE_TOKENS = [
  'dialer', 'phone', 'contacts', 'messaging', 'mms', 'clock', 'alarm', 'calculator',
  'calendar', 'maps', 'waze', 'camera', 'gallery', 'photos', 'files', 'documentsui',
  'settings', 'vending', 'banking', 'banque', 'bourso', 'revolut', 'paypal', 'lydia',
  'sncf', 'ratp', 'uber', 'doctolib', 'ameli', 'impots', 'authenticator', 'bitwarden',
];

function isSafeEssentialApp(pkg: string, name: string): boolean {
  const low = `${pkg} ${name}`.toLowerCase();
  return ESSENTIAL_SAFE_TOKENS.some((t) => low.includes(t));
}

export const CoachSetupWizard: React.FC<CoachSetupWizardProps> = ({
  portal,
  onActivated,
  onOpenLegacyWebMode,
}) => {
  const [step, setStep] = useState<1 | 2 | 3 | 4>(1);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  // Step 1: Identity & Portrait (Strictness, Volatility & Proactivity are ALL forced to EXTREME automatically!)
  const [coachName, setCoachName] = useState('Claire');
  const [userName, setUserName] = useState('');
  const [avatarDataUrl, setAvatarDataUrl] = useState<string | null>(null);
  const baseStrictness = 4;
  const moodVolatility = 3;
  const voiceStyle: CoachVoiceStyle = 'teasing';
  const fileInputRef = useRef<HTMLInputElement | null>(null);

  // Step 2: Fixed Salary, Duration, Emergency PIN & Optional Photo Folder (ALL shields forced to EXTREME!)
  const [monthlySalary, setMonthlySalary] = useState(1000);
  const [currencyLabel, setCurrencyLabel] = useState('cr');
  const [commitmentDays, setCommitmentDays] = useState(14);
  const [emergencyPin, setEmergencyPin] = useState('');
  const [selectedPackages, setSelectedPackages] = useState<string[]>([]);
  const selectedCategories = ['social', 'video', 'games', 'shopping'];
  const selectedDns = ['social', 'streaming', 'gaming', 'adult', 'gambling_crypto'];
  const [photoBankPath, setPhotoBankPath] = useState('');

  // Step 3: Free API Keys + Offline Brain
  const [geminiApiKey, setGeminiApiKey] = useState('');
  const [groqApiKey, setGroqApiKey] = useState('');
  const [testingProvider, setTestingProvider] = useState<'gemini' | 'groq' | null>(null);
  const [testResult, setTestResult] = useState<{ ok: boolean; text: string } | null>(null);

  // Step 4: Live Permissions
  const [localPortal, setLocalPortal] = useState<NativePortalState | null>(portal);

  useEffect(() => {
    setLocalPortal(portal);
  }, [portal]);

  useEffect(() => {
    let active = true;
    SentinelNative.getInstalledUserApps()
      .then((res) => {
        if (!active || !res?.apps) return;
        // Total Extreme Control by Default: ALL non-essential user apps automatically placed under AI control!
        const autoSelected = res.apps
          .filter((a) => !isSafeEssentialApp(a.packageName, a.appName))
          .map((a) => a.packageName);
        setSelectedPackages(autoSelected);
      })
      .catch(() => {});
    return () => {
      active = false;
    };
  }, []);

  const handleAvatarChange = async (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    if (!file) return;
    setError(null);
    try {
      const compressed = await compressAvatarFile(file);
      setAvatarDataUrl(compressed);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Image invalide.');
    }
  };

  const handleTestKey = async (provider: 'gemini' | 'groq') => {
    const key = provider === 'gemini' ? geminiApiKey.trim() : groqApiKey.trim();
    if (!key) {
      setTestResult({ ok: false, text: 'Colle d’abord ta clé API.' });
      return;
    }
    setTestingProvider(provider);
    setTestResult(null);
    try {
      const res = await SentinelNative.testCoachApiKey({ provider, apiKey: key });
      setTestResult({ ok: res.ok, text: res.message });
    } catch (err) {
      setTestResult({ ok: false, text: err instanceof Error ? err.message : 'Test impossible.' });
    } finally {
      setTestingProvider(null);
    }
  };

  const refreshPerms = async () => {
    try {
      const p = await SentinelNative.getPortalState();
      setLocalPortal(p);
    } catch {
      // ignore
    }
  };

  const runPermAction = async (fn: () => Promise<unknown>) => {
    try {
      await fn();
      window.setTimeout(() => void refreshPerms(), 450);
    } catch {
      // ignore
    }
  };

  const handleActivate = async () => {
    setError(null);
    if (emergencyPin.trim().length < 4) {
      setError('Définis un code PIN d’urgence d’au moins 4 chiffres à l’étape 2.');
      setStep(2);
      return;
    }
    setBusy(true);
    try {
      const state = await SentinelNative.setupCoachContract({
        coachName: coachName.trim() || 'Claire',
        userName: userName.trim(),
        baseStrictness,
        moodVolatility,
        monthlySalary,
        currencyLabel,
        commitmentDays,
        emergencyPin: emergencyPin.trim(),
        geminiApiKey: geminiApiKey.trim() || undefined,
        groqApiKey: groqApiKey.trim() || undefined,
        avatarDataUrl: avatarDataUrl || undefined,
        managedPackages: selectedPackages,
        blockedCategories: selectedCategories,
        dnsCategories: selectedDns,
        quarantineNewApps: true,
        photoBankFolderPath: photoBankPath || undefined,
        photoBankAutoEnabled: true,
        photoBankMinSec: 20,
        photoBankMaxSec: 120,
        proactivityLevel: 3,
        enableDefaultNightCurfew: true,
        enableReelsGuard: true,
        voiceStyle,
      });
      onActivated(state);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Impossible d’activer le contrôle autonome.');
    } finally {
      setBusy(false);
    }
  };

  const perms = localPortal?.permissions;
  const isXiaomi = (localPortal?.deviceManufacturer || '').toLowerCase().match(/xiaomi|redmi|poco/) != null;
  const batteryDone = Boolean(perms?.batteryOptimizationIgnored && (!isXiaomi || localPortal?.oemBatterySetupDone));

  return (
    <div className="mx-auto flex min-h-screen max-w-md flex-col bg-[#f5f6f8] px-4 pb-8 pt-[max(1rem,env(safe-area-inset-top))] dark:bg-[#0b0e14]">
      {/* Step Progress Header */}
      <div className="mb-5">
        <div className="flex items-center justify-between">
          <div>
            <p className="text-[11px] font-semibold uppercase tracking-wider text-slate-500 dark:text-slate-400">
              Étape {step} sur 4
            </p>
            <h1 className="text-lg font-bold text-slate-900 dark:text-white">
              {step === 1 && 'Créer ta directrice IA'}
              {step === 2 && 'Salaire fixe & règles'}
              {step === 3 && 'Clé API & Hors-ligne'}
              {step === 4 && 'Autorisations Android'}
            </h1>
          </div>
          <CoachAvatar
            name={coachName || 'C'}
            avatarDataUrl={avatarDataUrl}
            moodState="INFLEXIBLE"
            size="md"
          />
        </div>
        <div className="mt-3 grid grid-cols-4 gap-1.5">
          {[1, 2, 3, 4].map((idx) => (
            <div
              key={idx}
              className={`h-1.5 rounded-full transition-colors ${
                idx <= step ? 'bg-slate-900 dark:bg-white' : 'bg-slate-200 dark:bg-white/10'
              }`}
            />
          ))}
        </div>
      </div>

      {error && (
        <div className="mb-4 rounded-xl border border-rose-200 bg-rose-50 px-3.5 py-2.5 text-xs font-medium text-rose-700 dark:border-rose-500/30 dark:bg-rose-500/15 dark:text-rose-200">
          {error}
        </div>
      )}

      {/* STEP 1: IDENTITY, PHOTO & TEMPERAMENT */}
      {step === 1 && (
        <div className="space-y-4 flex-1">
          <div className="sc-card p-4">
            <div className="flex flex-col items-center text-center">
              <button
                type="button"
                onClick={() => fileInputRef.current?.click()}
                className="group relative"
              >
                <CoachAvatar
                  name={coachName || 'C'}
                  avatarDataUrl={avatarDataUrl}
                  moodState="INFLEXIBLE"
                  size="xl"
                />
                <span className="absolute bottom-0 right-0 flex h-8 w-8 items-center justify-center rounded-full bg-slate-900 text-white sc-solid-white shadow-md ring-2 ring-white dark:bg-blue-600 dark:ring-[#131720]">
                  <Camera className="h-4 w-4" />
                </span>
              </button>
              <input
                ref={fileInputRef}
                type="file"
                accept="image/*"
                onChange={handleAvatarChange}
                className="hidden"
              />
              <p className="mt-2.5 text-xs font-medium text-slate-600 dark:text-slate-300">
                {avatarDataUrl ? 'Appuie sur la photo pour la changer' : 'Choisir son image depuis ta galerie'}
              </p>
              <p className="text-[11px] text-slate-400">
                Affichée dans le chat, les notifications et les écrans de verrouillage (stockée uniquement sur ton téléphone).
              </p>
            </div>

            <div className="mt-4 grid grid-cols-2 gap-3">
              <div>
                <label className="mb-1 block text-[11px] font-semibold text-slate-600 dark:text-slate-300">
                  Son prénom
                </label>
                <input
                  type="text"
                  value={coachName}
                  onChange={(e) => setCoachName(e.target.value)}
                  maxLength={24}
                  placeholder="Claire"
                  className="w-full rounded-xl border border-slate-200 bg-slate-50 px-3 py-2.5 text-sm font-medium text-slate-900 outline-none focus:border-slate-900 dark:border-white/10 dark:bg-white/[0.04] dark:text-white"
                />
              </div>
              <div>
                <label className="mb-1 block text-[11px] font-semibold text-slate-600 dark:text-slate-300">
                  Ton prénom (optionnel)
                </label>
                <input
                  type="text"
                  value={userName}
                  onChange={(e) => setUserName(e.target.value)}
                  maxLength={24}
                  placeholder="Alex"
                  className="w-full rounded-xl border border-slate-200 bg-slate-50 px-3 py-2.5 text-sm font-medium text-slate-900 outline-none focus:border-slate-900 dark:border-white/10 dark:bg-white/[0.04] dark:text-white"
                />
              </div>
            </div>
          </div>

          <div className="sc-card border border-rose-200/80 bg-rose-50/60 p-4 space-y-2.5 dark:border-rose-500/25 dark:bg-rose-500/10">
            <div className="flex items-center gap-2">
              <Flame className="h-4 w-4 text-rose-600 dark:text-rose-400" />
              <span className="text-xs font-bold text-rose-900 dark:text-rose-200">
                IA Humaine &amp; Manipulatrice · 100 % Autonome
              </span>
            </div>
            <p className="text-[11px] leading-relaxed text-rose-800/90 dark:text-rose-200/90">
              Une fois lancé, tu n’as plus aucun réglage hors code PIN d’urgence : {coachName.trim() || 'Claire'} et le Conseil (Good Cop / Bad Cop) apprennent tes habitudes sur chaque appli, tendent des pièges psychologiques, désactivent temporairement tes applis et varient toutes les restrictions en temps réel — sans jamais spammer le gel d’écran.
            </p>
            <div className="grid grid-cols-2 gap-1.5 pt-1 text-[10px] font-semibold text-rose-900 dark:text-rose-200">
              <div className="rounded-lg bg-white/75 px-2.5 py-1.5 dark:bg-black/25">🧠 Apprentissage des applis</div>
              <div className="rounded-lg bg-white/75 px-2.5 py-1.5 dark:bg-black/25">🚫 Désactivation 0 ms ciblée</div>
              <div className="rounded-lg bg-white/75 px-2.5 py-1.5 dark:bg-black/25">🪤 Pièges &amp; Chaud/Froid</div>
              <div className="rounded-lg bg-white/75 px-2.5 py-1.5 dark:bg-black/25">🎭 Conseil Good/Bad Cop</div>
            </div>
          </div>
        </div>
      )}

      {/* STEP 2: FIXED SALARY, COMMITMENT, PIN & APPS */}
      {step === 2 && (
        <div className="space-y-4 flex-1">
          <div className="sc-card p-4 space-y-3">
            <div className="flex items-center gap-2">
              <Wallet className="h-4 w-4 text-emerald-600" />
              <span className="text-xs font-semibold text-slate-900 dark:text-white">
                Salaire mensuel fixe (verrouillé au départ)
              </span>
            </div>
            <div className="grid grid-cols-4 gap-2">
              {[500, 1000, 1500, 2000].map((val) => (
                <button
                  key={val}
                  type="button"
                  onClick={() => setMonthlySalary(val)}
                  className={`rounded-xl border py-2 text-xs font-bold sc-tabular ${
                    monthlySalary === val
                      ? 'border-slate-900 bg-slate-900 text-white sc-solid-white dark:border-white dark:bg-white dark:text-slate-900'
                      : 'border-slate-200 bg-slate-50 text-slate-700 dark:border-white/10 dark:bg-white/[0.04] dark:text-slate-200'
                  }`}
                >
                  {val}
                </button>
              ))}
            </div>
            <div className="grid grid-cols-3 gap-2">
              <div className="col-span-2">
                <input
                  type="number"
                  min={100}
                  max={50000}
                  value={monthlySalary}
                  onChange={(e) => setMonthlySalary(Math.max(100, Number(e.target.value) || 1000))}
                  className="w-full rounded-xl border border-slate-200 bg-slate-50 px-3 py-2 text-sm font-semibold sc-tabular text-slate-900 dark:border-white/10 dark:bg-white/[0.04] dark:text-white"
                />
              </div>
              <select
                value={currencyLabel}
                onChange={(e) => setCurrencyLabel(e.target.value)}
                className="rounded-xl border border-slate-200 bg-slate-50 px-2.5 py-2 text-xs font-semibold text-slate-900 dark:border-white/10 dark:bg-white/[0.04] dark:text-white"
              >
                <option value="cr">Crédits (cr)</option>
                <option value="€v">Euros (€v)</option>
                <option value="pts">Points</option>
              </select>
            </div>

            <div className="grid grid-cols-2 gap-3 pt-1">
              <div>
                <label className="mb-1 block text-[11px] font-semibold text-slate-600 dark:text-slate-300">
                  Période d’engagement
                </label>
                <select
                  value={commitmentDays}
                  onChange={(e) => setCommitmentDays(Number(e.target.value))}
                  className="w-full rounded-xl border border-slate-200 bg-slate-50 px-3 py-2 text-xs font-semibold text-slate-900 dark:border-white/10 dark:bg-white/[0.04] dark:text-white"
                >
                  <option value={3}>3 jours (Découverte)</option>
                  <option value={7}>7 jours (1 semaine)</option>
                  <option value={14}>14 jours (2 semaines)</option>
                  <option value={30}>30 jours (1 mois complet)</option>
                  <option value={60}>60 jours (2 mois)</option>
                </select>
              </div>
              <div>
                <label className="mb-1 block text-[11px] font-semibold text-slate-600 dark:text-slate-300">
                  Code PIN de secours *
                </label>
                <input
                  type="password"
                  inputMode="numeric"
                  value={emergencyPin}
                  onChange={(e) => setEmergencyPin(e.target.value.replace(/\s+/g, '').slice(0, 12))}
                  placeholder="Ex. 4829"
                  className="w-full rounded-xl border border-slate-200 bg-slate-50 px-3 py-2 text-sm font-mono font-semibold text-slate-900 dark:border-white/10 dark:bg-white/[0.04] dark:text-white"
                />
              </div>
            </div>
            <p className="text-[11px] text-slate-500 dark:text-slate-400">
              Le PIN de secours protège les réglages de l’app et garantit que tu peux toujours reprendre la main en cas d’urgence.
            </p>
          </div>

          <div className="sc-card p-4 space-y-2.5">
            <div className="flex items-center justify-between gap-2">
              <div className="flex items-center gap-2">
                <Lock className="h-4 w-4 text-rose-600 dark:text-rose-400" />
                <span className="text-xs font-bold text-slate-900 dark:text-white">
                  Contrôle Extrême armé automatiquement
                </span>
              </div>
              <span className="rounded-full bg-rose-100 px-2 py-0.5 text-[10px] font-bold text-rose-700 dark:bg-rose-500/20 dark:text-rose-300">
                100 % IA
              </span>
            </div>
            <p className="text-[11px] leading-relaxed text-slate-500 dark:text-slate-400">
              Toutes les applis non essentielles ({selectedPackages.length} détectées), les 4 catégories (Réseaux, Vidéo, Jeux, Shopping), les 5 filtres DNS et tous les boucliers comportementaux sont activés à leur niveau extrême par défaut. Aucun bouton de désactivation hors code PIN.
            </p>
            <div className="flex flex-wrap gap-1.5 text-[10px] font-semibold text-slate-700 dark:text-slate-300">
              <span className="rounded-full bg-slate-100 px-2.5 py-1 dark:bg-white/[0.06]">🌙 Nuit 22h30–07h</span>
              <span className="rounded-full bg-slate-100 px-2.5 py-1 dark:bg-white/[0.06]">⏳ Sas 25s</span>
              <span className="rounded-full bg-slate-100 px-2.5 py-1 dark:bg-white/[0.06]">💧 4 min / 2h</span>
              <span className="rounded-full bg-slate-100 px-2.5 py-1 dark:bg-white/[0.06]">📜 10 swipes max</span>
              <span className="rounded-full bg-slate-100 px-2.5 py-1 dark:bg-white/[0.06]">🔇 Volume 15 %</span>
              <span className="rounded-full bg-slate-100 px-2.5 py-1 dark:bg-white/[0.06]">📱 6 déverr./h</span>
              <span className="rounded-full bg-slate-100 px-2.5 py-1 dark:bg-white/[0.06]">🚶 35m → 200 pas</span>
              <span className="rounded-full bg-slate-100 px-2.5 py-1 dark:bg-white/[0.06]">🛡️ Quarantaine auto</span>
            </div>
            <p className="text-[10px] text-slate-400">
              Appels d’urgence, Paramètres Android, Play Store, Banques, SMS/WhatsApp et gestionnaires de mots de passe restent toujours protégés.
            </p>
          </div>

          <PhotoBankPickerCard
            folderPath={photoBankPath}
            autoEnabled={true}
            minSec={20}
            maxSec={120}
            folderOnly
            hasStorageAccess={Boolean(perms?.storageManage || perms?.gallery)}
            onRequestStorageAccess={() => void runPermAction(() => SentinelNative.requestStorageManagePermission())}
            onChange={(next) => setPhotoBankPath(next.folderPath)}
          />
        </div>
      )}

      {/* STEP 3: FREE API KEYS + ULTRA-PERFORMANT OFFLINE MODE */}
      {step === 3 && (
        <div className="space-y-4 flex-1">
          <div className="sc-card p-4 space-y-3">
            <div className="flex items-center gap-2">
              <KeyRound className="h-4 w-4 text-blue-600" />
              <span className="text-xs font-semibold text-slate-900 dark:text-white">
                Clé API gratuite Google Gemini (Recommandée)
              </span>
            </div>
            <p className="text-[11px] leading-relaxed text-slate-500 dark:text-slate-400">
              Obtiens une clé gratuite sur <span className="font-semibold text-slate-700 dark:text-slate-200">aistudio.google.com/apikey</span>. Stockée chiffrée localement dans le coffre matériel Android. Bascule auto sur Gemini Flash-Lite puis Groq / Hors-ligne si le quota est atteint.
            </p>
            <div className="flex gap-2">
              <input
                type="password"
                value={geminiApiKey}
                onChange={(e) => setGeminiApiKey(e.target.value)}
                placeholder="AIzaSy..."
                className="min-w-0 flex-1 rounded-xl border border-slate-200 bg-slate-50 px-3 py-2 text-xs font-mono text-slate-900 dark:border-white/10 dark:bg-white/[0.04] dark:text-white"
              />
              <button
                type="button"
                disabled={testingProvider !== null}
                onClick={() => void handleTestKey('gemini')}
                className="shrink-0 rounded-xl bg-slate-900 px-3.5 py-2 text-xs font-semibold text-white sc-solid-white disabled:opacity-50 dark:bg-blue-600"
              >
                {testingProvider === 'gemini' ? '...' : 'Tester'}
              </button>
            </div>
          </div>

          <div className="sc-card p-4 space-y-3">
            <div className="flex items-center gap-2">
              <Sparkles className="h-4 w-4 text-indigo-500" />
              <span className="text-xs font-semibold text-slate-900 dark:text-white">
                Clé Groq de secours (Optionnelle · gratuite)
              </span>
            </div>
            <p className="text-[11px] text-slate-500 dark:text-slate-400">
              Clé gratuite sur <span className="font-semibold text-slate-700 dark:text-slate-200">console.groq.com</span> (Llama 3.3 70B). Prend automatiquement le relais si Gemini atteint son quota journalier.
            </p>
            <div className="flex gap-2">
              <input
                type="password"
                value={groqApiKey}
                onChange={(e) => setGroqApiKey(e.target.value)}
                placeholder="gsk_..."
                className="min-w-0 flex-1 rounded-xl border border-slate-200 bg-slate-50 px-3 py-2 text-xs font-mono text-slate-900 dark:border-white/10 dark:bg-white/[0.04] dark:text-white"
              />
              <button
                type="button"
                disabled={testingProvider !== null}
                onClick={() => void handleTestKey('groq')}
                className="shrink-0 rounded-xl border border-slate-200 bg-white px-3.5 py-2 text-xs font-semibold text-slate-700 dark:border-white/15 dark:bg-white/[0.06] dark:text-white"
              >
                {testingProvider === 'groq' ? '...' : 'Tester'}
              </button>
            </div>
          </div>

          {testResult && (
            <div
              className={`rounded-xl border px-3.5 py-2.5 text-xs font-medium ${
                testResult.ok
                  ? 'border-emerald-200 bg-emerald-50 text-emerald-700 dark:border-emerald-500/30 dark:bg-emerald-500/15 dark:text-emerald-300'
                  : 'border-rose-200 bg-rose-50 text-rose-700 dark:border-rose-500/30 dark:bg-rose-500/15 dark:text-rose-200'
              }`}
            >
              {testResult.text}
            </div>
          )}

          <div className="rounded-2xl border border-emerald-200/80 bg-emerald-50/70 p-3.5 dark:border-emerald-500/20 dark:bg-emerald-500/10">
            <div className="flex items-start gap-2.5">
              <Cpu className="mt-0.5 h-4 w-4 shrink-0 text-emerald-600 dark:text-emerald-400" />
              <div className="text-[11px] leading-relaxed text-emerald-900 dark:text-emerald-200">
                <p className="font-semibold">Moteur hors-ligne autonome intégré</p>
                <p className="mt-0.5 opacity-85">
                  Même sans clé API, sans internet ou si ton quota gratuit tombe à zéro, {coachName || 'elle'} continue de répondre naturellement, négocier les pass, ajuster ses tarifs, lancer des défis et gérer ses sautes d’humeur sans coupure.
                </p>
              </div>
            </div>
          </div>
        </div>
      )}

      {/* STEP 4: ANDROID PERMISSIONS */}
      {step === 4 && (
        <div className="space-y-3 flex-1">
          <p className="text-xs text-slate-500 dark:text-slate-400">
            Active les autorisations ci-dessous pour que {coachName || 'ta coach'} puisse verrouiller tes applis et réagir en temps réel.
          </p>

          {[
            {
              ok: Boolean(perms?.overlay),
              title: 'Superposition d’écran (Overlays & Appels)',
              desc: 'Indispensable pour le gel d’écran, les photos/vidéos imposées, les appels et le Petit Diable.',
              icon: Layers,
              action: () => runPermAction(() => SentinelNative.requestOverlayPermission()),
            },
            {
              ok: Boolean(perms?.accessibilityService),
              title: 'Service d’accessibilité',
              desc: 'Surveillance 3s en direct, verrouillage 0 ms des applis et Prise en main Live.',
              icon: ShieldCheck,
              action: () => runPermAction(() => SentinelNative.requestAccessibilityPermission()),
            },
            {
              ok: Boolean(perms?.usageAccess),
              title: 'Accès au temps d’écran',
              desc: 'Suit tes minutes réelles par appli et applique les quotas.',
              icon: Lock,
              action: () => runPermAction(() => SentinelNative.requestUsageAccessPermission()),
            },
            {
              ok: Boolean(perms?.notifications),
              title: 'Notifications SMS',
              desc: 'Reçois ses messages et réponds directement depuis la barre.',
              icon: Bell,
              action: () => runPermAction(() => SentinelNative.requestAllPermissions()),
            },
            {
              ok: batteryDone,
              title: isXiaomi ? 'Batterie en arrière-plan (Xiaomi)' : 'Batterie non restreinte',
              desc: 'Empêche Android de couper le suivi en arrière-plan.',
              icon: BatteryCharging,
              action: () => runPermAction(() => SentinelNative.openManufacturerBatterySettings()),
            },
            {
              ok: Boolean(perms?.vpnConsent),
              title: 'Filtre Web DNS (Optionnel)',
              desc: 'Bloque les sites distractions même dans le navigateur.',
              icon: Globe,
              action: () => runPermAction(() => SentinelNative.requestVpnPermission()),
            },
            {
              ok: Boolean(perms?.storageManage),
              title: 'Accès dossiers & dossiers cachés (Banque photos)',
              desc: 'Indispensable pour lire les sous-dossiers et dossiers masqués (.nom).',
              icon: Camera,
              action: () => runPermAction(() => SentinelNative.requestStorageManagePermission()),
            },
            {
              ok: Boolean(localPortal?.deviceAdminActive),
              title: 'Protection Administrateur (Optionnel)',
              desc: 'Renforce la protection anti-désinstallation et l’extinction d’écran.',
              icon: ShieldCheck,
              action: () => runPermAction(() => SentinelNative.requestDeviceAdmin()),
            },
          ].map((item) => {
            const Icon = item.icon;
            return (
              <div
                key={item.title}
                className="sc-card flex items-center justify-between gap-3 p-3.5"
              >
                <div className="flex min-w-0 items-center gap-3">
                  <div
                    className={`flex h-9 w-9 shrink-0 items-center justify-center rounded-xl ${
                      item.ok
                        ? 'bg-emerald-50 text-emerald-600 dark:bg-emerald-500/15 dark:text-emerald-400'
                        : 'bg-slate-100 text-slate-600 dark:bg-white/[0.06] dark:text-slate-300'
                    }`}
                  >
                    {item.ok ? <CheckCircle2 className="h-5 w-5" /> : <Icon className="h-4 w-4" />}
                  </div>
                  <div className="min-w-0">
                    <p className="truncate text-xs font-semibold text-slate-900 dark:text-white">
                      {item.title}
                    </p>
                    <p className="text-[11px] leading-snug text-slate-500 dark:text-slate-400">
                      {item.desc}
                    </p>
                  </div>
                </div>
                {item.ok ? (
                  <span className="shrink-0 rounded-full bg-emerald-50 px-2.5 py-1 text-[11px] font-semibold text-emerald-700 dark:bg-emerald-500/15 dark:text-emerald-300">
                    Actif
                  </span>
                ) : (
                  <button
                    type="button"
                    onClick={item.action}
                    className="shrink-0 rounded-xl bg-slate-900 px-3 py-1.5 text-xs font-semibold text-white sc-solid-white dark:bg-blue-600"
                  >
                    Activer
                  </button>
                )}
              </div>
            );
          })}
        </div>
      )}

      {/* Navigation Footer */}
      <div className="mt-6 space-y-3">
        <div className="flex items-center gap-2.5">
          {step > 1 && (
            <button
              type="button"
              onClick={() => {
                setError(null);
                setStep((s) => (s - 1) as 1 | 2 | 3 | 4);
              }}
              className="inline-flex items-center justify-center gap-1.5 rounded-xl border border-slate-200 bg-white px-4 py-3 text-xs font-semibold text-slate-700 dark:border-white/10 dark:bg-white/[0.04] dark:text-slate-200"
            >
              <ArrowLeft className="h-4 w-4" />
              Retour
            </button>
          )}

          {step < 4 ? (
            <button
              type="button"
              onClick={() => {
                setError(null);
                if (step === 2 && emergencyPin.trim().length < 4) {
                  setError('Choisis un code PIN de secours (au moins 4 chiffres) avant de continuer.');
                  return;
                }
                setStep((s) => (s + 1) as 1 | 2 | 3 | 4);
              }}
              className="inline-flex flex-1 items-center justify-center gap-1.5 rounded-xl bg-slate-900 px-5 py-3 text-xs font-semibold text-white sc-solid-white dark:bg-blue-600"
            >
              <span>Continuer</span>
              <ArrowRight className="h-4 w-4" />
            </button>
          ) : (
            <button
              type="button"
              disabled={busy}
              onClick={() => void handleActivate()}
              className="inline-flex flex-1 items-center justify-center gap-2 rounded-xl bg-slate-900 px-5 py-3 text-xs font-bold text-white sc-solid-white disabled:opacity-50 dark:bg-emerald-600"
            >
              <span>{busy ? 'Activation...' : `Activer ${coachName.trim() || 'Claire'}`}</span>
            </button>
          )}
        </div>

        {step === 1 && (
          <button
            type="button"
            onClick={onOpenLegacyWebMode}
            className="w-full py-1 text-center text-[11px] font-medium text-slate-400 hover:text-slate-600 dark:text-slate-500"
          >
            Ou connecter cet appareil à la Console Web parentale
          </button>
        )}
      </div>
    </div>
  );
};
