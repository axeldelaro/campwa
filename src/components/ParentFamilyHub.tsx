import React, { useEffect, useState } from 'react';
import QRCode from 'qrcode';
import {
  Battery,
  BatteryCharging,
  Check,
  ChevronRight,
  Copy,
  Edit2,
  Eye,
  EyeOff,
  KeyRound,
  Lock,
  LogOut,
  Plus,
  QrCode,
  RefreshCw,
  ShieldAlert,
  ShieldCheck,
  Smartphone,
  Trash2,
  UserPlus,
  X,
} from 'lucide-react';
import { normalizePairingCode } from '../crypto/cryptoEngine';
import type {
  ChildLiveStatus,
  ParentAccountSession,
  ParentChildRecord,
  PendingTotpLogin,
} from '../services/parentAccountService';
import type { AuthErrMsg, PortalOperationalState } from '../types/sentinel';
import { AdminHubLogoMark } from './HeaderBar';
import { ParentTotpSecurityCard } from './ParentTotpSecurityCard';

interface ParentFamilyHubProps {
  account: ParentAccountSession | null;
  liveStatuses: Record<string, ChildLiveStatus>;
  syncing: boolean;
  portalState: PortalOperationalState;
  connectingCode: string;
  authError: AuthErrMsg | null;
  pushSentFeedback: string | null;
  pairingActiveCode: string | null;
  pairingStatus: string | null;
  pendingTotpLogin: PendingTotpLogin | null;
  onLogin: (email: string, password: string) => Promise<void>;
  onCompleteTotpLogin: (code: string) => Promise<void>;
  onCancelTotpLogin: () => void;
  onRegister: (email: string, password: string, displayName: string) => Promise<void>;
  onLogout: () => void;
  onEnableTotp: (
    secret: string,
    verificationCode: string,
    recoveryCodes: string[]
  ) => Promise<void>;
  onDisableTotp: (verificationCode: string) => Promise<void>;
  onLockConsoleNow: () => void;
  onSyncLive: () => Promise<void>;
  onSelectChild: (code: string) => void;
  onRenameChild: (code: string, newName: string) => Promise<void>;
  onRemoveChild: (code: string) => Promise<void>;
  onStartAddChild: (childName: string, adminPin: string) => Promise<void>;
  onCancelAddChild: () => void;
  onDirectConnect: (code: string) => void;
  onSendWakePush: () => void;
  onCancelConnecting: () => void;
}

export const ParentFamilyHub: React.FC<ParentFamilyHubProps> = ({
  account,
  liveStatuses,
  syncing,
  portalState,
  connectingCode,
  authError,
  pushSentFeedback,
  pairingActiveCode,
  pairingStatus,
  pendingTotpLogin,
  onLogin,
  onCompleteTotpLogin,
  onCancelTotpLogin,
  onRegister,
  onLogout,
  onEnableTotp,
  onDisableTotp,
  onLockConsoleNow,
  onSyncLive,
  onSelectChild,
  onRenameChild,
  onRemoveChild,
  onStartAddChild,
  onCancelAddChild,
  onDirectConnect,
  onSendWakePush,
  onCancelConnecting,
}) => {
  const [authMode, setAuthMode] = useState<'login' | 'register'>('login');
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [showPwd, setShowPwd] = useState(false);
  const [authBusy, setAuthBusy] = useState(false);
  const [authFormError, setAuthFormError] = useState<string | null>(null);
  const [totpCodeInput, setTotpCodeInput] = useState('');
  const [totpRecoveryMode, setTotpRecoveryMode] = useState(false);
  const [show2faPanel, setShow2faPanel] = useState(false);

  const [addChildOpen, setAddChildOpen] = useState(false);
  const [newChildName, setNewChildName] = useState('');
  const [newChildPin, setNewChildPin] = useState('1234');
  const [copiedCode, setCopiedCode] = useState(false);
  const [pairQrDataUrl, setPairQrDataUrl] = useState<string | null>(null);
  const [showQr, setShowQr] = useState(false);

  const [editingCode, setEditingCode] = useState<string | null>(null);
  const [editingName, setEditingName] = useState('');
  const [confirmRemoveCode, setConfirmRemoveCode] = useState<string | null>(null);

  const [directCodeOpen, setDirectCodeOpen] = useState(false);
  const [directCode, setDirectCode] = useState('');
  const [connectingSlow, setConnectingSlow] = useState(false);

  useEffect(() => {
    if (portalState !== 'connecting') {
      setConnectingSlow(false);
      return;
    }
    const timer = window.setTimeout(() => setConnectingSlow(true), 7000);
    return () => window.clearTimeout(timer);
  }, [portalState, connectingCode]);

  useEffect(() => {
    let alive = true;
    if (!pairingActiveCode) {
      setPairQrDataUrl(null);
      setShowQr(false);
      return;
    }
    void QRCode.toDataURL(pairingActiveCode, {
      width: 180,
      margin: 1,
      color: { dark: '#0f172a', light: '#ffffff' },
    })
      .then((url) => {
        if (alive) setPairQrDataUrl(url);
      })
      .catch(() => {});
    return () => {
      alive = false;
    };
  }, [pairingActiveCode]);

  const handleAuthSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setAuthFormError(null);
    const cleanEmail = email.trim();
    if (cleanEmail.length < 3) {
      setAuthFormError('Saisissez un e-mail ou identifiant valide.');
      return;
    }
    const minPwdLen = authMode === 'register' ? 8 : 6;
    if (password.length < minPwdLen) {
      setAuthFormError(`Mot de passe : ${minPwdLen} caractères minimum.`);
      return;
    }

    setAuthBusy(true);
    try {
      if (authMode === 'register') {
        await onRegister(cleanEmail, password, cleanEmail.split('@')[0] || 'Parent');
      } else {
        await onLogin(cleanEmail, password);
      }
      setPassword('');
    } catch (err) {
      setAuthFormError(err instanceof Error ? err.message : 'Erreur de connexion.');
    } finally {
      setAuthBusy(false);
    }
  };

  const handleCreatePairing = async (e?: React.FormEvent) => {
    e?.preventDefault();
    const safePin = newChildPin.trim().length >= 4 ? newChildPin.trim() : '1234';
    await onStartAddChild(
      newChildName.trim() || `Appareil ${(account?.children.length ?? 0) + 1}`,
      safePin
    );
  };

  const handleSaveRename = async (e: React.FormEvent, code: string) => {
    e.preventDefault();
    if (editingName.trim()) {
      await onRenameChild(code, editingName.trim());
    }
    setEditingCode(null);
  };

  const handleCopyPairCode = () => {
    if (!pairingActiveCode) return;
    try {
      void navigator.clipboard?.writeText(pairingActiveCode);
      setCopiedCode(true);
      window.setTimeout(() => setCopiedCode(false), 1800);
    } catch {
      // ignore
    }
  };

  const renderConnectingBar = () =>
    portalState === 'connecting' ? (
      <div className="sc-card space-y-1.5 px-3.5 py-2.5 text-xs">
        <div className="flex items-center justify-between gap-2">
          <span className="inline-flex min-w-0 items-center gap-2 truncate text-gray-700 dark:text-gray-200">
            <RefreshCw className="h-3.5 w-3.5 shrink-0 animate-spin text-blue-600 dark:text-blue-400" />
            <span className="truncate">Connexion à {connectingCode}…</span>
          </span>
          <div className="flex shrink-0 items-center gap-3">
            <button
              type="button"
              onClick={onSendWakePush}
              className="font-semibold text-blue-600 hover:underline dark:text-blue-400"
            >
              Réveiller
            </button>
            <button
              type="button"
              onClick={onCancelConnecting}
              className="text-gray-400 hover:text-gray-700 dark:hover:text-gray-200"
            >
              Annuler
            </button>
          </div>
        </div>
        {connectingSlow && (
          <p className="text-[11px] leading-relaxed text-amber-700 dark:text-amber-300">
            L’appareil ne répond pas encore. Cliquez sur <strong>Réveiller</strong> ou vérifiez que
            le téléphone dispose d’Internet et de la dernière version d’AdminHub (v73+).
          </p>
        )}
      </div>
    ) : null;

  const handleTotpLoginSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setAuthFormError(null);
    const clean = totpCodeInput.trim();
    if (clean.length < 6) {
      setAuthFormError('Saisissez le code à 6 chiffres (ou un code de secours).');
      return;
    }
    setAuthBusy(true);
    try {
      await onCompleteTotpLogin(clean);
      setTotpCodeInput('');
      setTotpRecoveryMode(false);
    } catch (err) {
      setAuthFormError(err instanceof Error ? err.message : 'Code invalide.');
    } finally {
      setAuthBusy(false);
    }
  };

  /* ==================== VIEW 0: 2FA TOTP LOGIN CHALLENGE ==================== */
  if (!account && pendingTotpLogin) {
    return (
      <div className="mx-auto flex min-h-[calc(100vh-4rem)] max-w-sm flex-col justify-center px-4 py-8">
        <div className="sc-card space-y-5 p-6">
          <div className="text-center">
            <div className="mx-auto flex h-12 w-12 items-center justify-center rounded-2xl bg-emerald-600 text-white sc-solid-white shadow-sm">
              <ShieldCheck className="h-6 w-6" />
            </div>
            <h1 className="mt-3.5 text-lg font-bold tracking-tight text-gray-900 dark:text-white">
              Vérification 2FA
            </h1>
            <p className="mt-1 text-xs text-gray-500 dark:text-gray-400">
              Ouvrez <strong>Apple Mots de passe</strong> ou <strong>Google Authenticator</strong>{' '}
              pour <span className="font-semibold">{pendingTotpLogin.pendingSession.email}</span>
            </p>
          </div>

          <form onSubmit={(e) => void handleTotpLoginSubmit(e)} className="space-y-3">
            <input
              type="text"
              inputMode={totpRecoveryMode ? 'text' : 'numeric'}
              autoComplete="one-time-code"
              autoFocus
              maxLength={totpRecoveryMode ? 12 : 6}
              value={totpCodeInput}
              onChange={(e) => {
                const v = totpRecoveryMode
                  ? e.target.value.toUpperCase().slice(0, 12)
                  : e.target.value.replace(/\D/g, '').slice(0, 6);
                setTotpCodeInput(v);
              }}
              placeholder={totpRecoveryMode ? 'XXXX-XXXX' : '000000'}
              className="sc-input text-center font-mono text-lg font-bold tracking-[0.32em]"
            />

            {authFormError && (
              <div className="rounded-xl border border-rose-200 bg-rose-50 px-3 py-2 text-xs text-rose-700 dark:border-rose-500/30 dark:bg-rose-500/10 dark:text-rose-200">
                {authFormError}
              </div>
            )}

            <button
              type="submit"
              disabled={authBusy || totpCodeInput.trim().length < 6}
              className="flex w-full items-center justify-center gap-2 rounded-xl bg-emerald-600 py-3 text-xs font-semibold text-white sc-solid-white shadow-sm transition hover:bg-emerald-700 disabled:opacity-45"
            >
              {authBusy ? (
                <>
                  <RefreshCw className="h-3.5 w-3.5 animate-spin" />
                  <span>Vérification…</span>
                </>
              ) : (
                <span>Valider et ouvrir la console</span>
              )}
            </button>
          </form>

          <div className="flex items-center justify-between border-t border-gray-100 pt-3 text-xs dark:border-white/[0.06]">
            <button
              type="button"
              onClick={() => {
                setTotpRecoveryMode((v) => !v);
                setTotpCodeInput('');
                setAuthFormError(null);
              }}
              className="font-medium text-blue-600 hover:underline dark:text-blue-400"
            >
              {totpRecoveryMode ? 'Utiliser code 6 chiffres' : 'Code de secours'}
            </button>
            <button
              type="button"
              onClick={() => {
                setTotpCodeInput('');
                setAuthFormError(null);
                onCancelTotpLogin();
              }}
              className="text-gray-500 hover:text-gray-900 dark:text-gray-400 dark:hover:text-white"
            >
              Retour
            </button>
          </div>
        </div>
      </div>
    );
  }

  /* ==================== VIEW 1: SIMPLE 2-FIELD PARENT LOGIN ==================== */
  if (!account) {
    return (
      <div className="mx-auto flex min-h-[calc(100vh-4rem)] max-w-sm flex-col justify-center px-4 py-8">
        <div className="sc-card space-y-5 p-6">
          <div className="text-center">
            <div className="mx-auto flex h-12 w-12 items-center justify-center rounded-2xl bg-slate-900 text-white sc-solid-white shadow-sm dark:bg-slate-800">
              <AdminHubLogoMark className="h-7 w-7" />
            </div>
            <h1 className="mt-3.5 text-lg font-bold tracking-tight text-gray-900 dark:text-white">
              AdminHub Parent
            </h1>
            <p className="mt-1 text-xs text-gray-500 dark:text-gray-400">
              Connectez-vous pour gérer vos appareils en un clic
            </p>
          </div>

          <div className="sc-segment grid-cols-2">
            <button
              type="button"
              onClick={() => {
                setAuthMode('login');
                setAuthFormError(null);
              }}
              className={`rounded-lg py-2 text-xs font-semibold transition ${
                authMode === 'login'
                  ? 'bg-white text-gray-900 shadow-sm dark:bg-[#232a38] dark:text-white'
                  : 'text-gray-500 hover:text-gray-900 dark:text-gray-400 dark:hover:text-white'
              }`}
            >
              Connexion
            </button>
            <button
              type="button"
              onClick={() => {
                setAuthMode('register');
                setAuthFormError(null);
              }}
              className={`rounded-lg py-2 text-xs font-semibold transition ${
                authMode === 'register'
                  ? 'bg-white text-gray-900 shadow-sm dark:bg-[#232a38] dark:text-white'
                  : 'text-gray-500 hover:text-gray-900 dark:text-gray-400 dark:hover:text-white'
              }`}
            >
              Nouveau compte
            </button>
          </div>

          <form onSubmit={(e) => void handleAuthSubmit(e)} className="space-y-3">
            <input
              type="text"
              autoComplete="username"
              value={email}
              onChange={(e) => setEmail(e.target.value)}
              placeholder="E-mail ou identifiant"
              className="sc-input"
            />

            <div className="relative">
              <input
                type={showPwd ? 'text' : 'password'}
                autoComplete={authMode === 'register' ? 'new-password' : 'current-password'}
                value={password}
                onChange={(e) => setPassword(e.target.value)}
                placeholder={
                  authMode === 'register' ? 'Mot de passe (8+ caractères)' : 'Mot de passe'
                }
                className="sc-input pr-10"
              />
              <button
                type="button"
                onClick={() => setShowPwd((v) => !v)}
                className="absolute right-3 top-1/2 -translate-y-1/2 text-gray-400 hover:text-gray-700 dark:hover:text-gray-200"
                aria-label="Afficher ou masquer"
              >
                {showPwd ? <EyeOff className="h-4 w-4" /> : <Eye className="h-4 w-4" />}
              </button>
            </div>

            {authFormError && (
              <div className="rounded-xl border border-rose-200 bg-rose-50 px-3 py-2 text-xs text-rose-700 dark:border-rose-500/30 dark:bg-rose-500/10 dark:text-rose-200">
                {authFormError}
              </div>
            )}

            <button
              type="submit"
              disabled={authBusy}
              className="flex w-full items-center justify-center gap-2 rounded-xl bg-blue-600 py-3 text-xs font-semibold text-white sc-solid-white shadow-sm transition hover:bg-blue-700 disabled:opacity-45"
            >
              {authBusy ? (
                <>
                  <RefreshCw className="h-3.5 w-3.5 animate-spin" />
                  <span>{authMode === 'register' ? 'Création…' : 'Connexion…'}</span>
                </>
              ) : (
                <span>{authMode === 'register' ? 'Créer et ouvrir' : 'Se connecter'}</span>
              )}
            </button>
          </form>

          {renderConnectingBar()}

          {authError && (
            <div className="flex items-start gap-2 rounded-xl border border-rose-200 bg-rose-50 p-3 text-xs text-rose-700 dark:border-rose-500/30 dark:bg-rose-500/10 dark:text-rose-200">
              <ShieldAlert className="mt-0.5 h-4 w-4 shrink-0 text-rose-500" />
              <span>{authError.message}</span>
            </div>
          )}

          <div className="border-t border-gray-100 pt-3.5 text-center dark:border-white/[0.06]">
            <button
              type="button"
              onClick={() => setDirectCodeOpen((v) => !v)}
              className="text-xs font-medium text-gray-500 hover:text-gray-900 dark:text-gray-400 dark:hover:text-white"
            >
              {directCodeOpen ? 'Masquer l’accès direct' : 'Connexion rapide par code à 6 caractères'}
            </button>

            {directCodeOpen && (
              <form
                onSubmit={(e) => {
                  e.preventDefault();
                  const clean = normalizePairingCode(directCode);
                  if (clean.length === 6) onDirectConnect(clean);
                }}
                className="mt-3 flex gap-2"
              >
                <input
                  type="text"
                  maxLength={6}
                  value={directCode}
                  onChange={(e) => {
                    const clean = normalizePairingCode(e.target.value);
                    setDirectCode(clean);
                    if (clean.length === 6) onDirectConnect(clean);
                  }}
                  placeholder="ABC123"
                  className="min-w-0 flex-1 rounded-xl border border-gray-200 bg-gray-50 px-3 py-2 text-center font-mono text-xs font-bold uppercase tracking-[0.22em] text-gray-900 focus:border-blue-500 focus:bg-white focus:outline-none dark:border-white/10 dark:bg-white/[0.04] dark:text-white"
                />
                <button
                  type="submit"
                  disabled={directCode.length !== 6}
                  className="shrink-0 rounded-xl bg-slate-900 px-4 py-2 text-xs font-semibold text-white sc-solid-white disabled:opacity-35 dark:bg-blue-600"
                >
                  Ouvrir
                </button>
              </form>
            )}
          </div>
        </div>
      </div>
    );
  }

  /* ==================== VIEW 2: STREAMLINED FAMILY DASHBOARD ==================== */
  const accountInitials = (account.displayName || account.email || 'A')
    .trim()
    .slice(0, 2)
    .toUpperCase();

  return (
    <div className="mx-auto max-w-lg space-y-4 px-4 py-6">
      {/* Compact Account Bar */}
      <div className="sc-card flex items-center justify-between gap-3 px-4 py-3">
        <div className="flex min-w-0 items-center gap-3">
          <div className="flex h-10 w-10 shrink-0 items-center justify-center rounded-xl bg-slate-900 text-xs font-bold text-white sc-solid-white dark:bg-blue-600">
            {accountInitials}
          </div>
          <div className="min-w-0">
            <div className="truncate text-sm font-semibold text-gray-900 dark:text-white">
              {account.displayName}
            </div>
            <div className="truncate text-[11px] text-gray-500 dark:text-gray-400">
              {account.email}
            </div>
          </div>
        </div>

        <div className="flex shrink-0 items-center gap-1.5">
          <button
            type="button"
            onClick={() => setShow2faPanel((v) => !v)}
            className={`inline-flex h-9 items-center justify-center gap-1 rounded-xl border px-2.5 text-xs font-semibold transition ${
              account.totpEnabled
                ? 'border-emerald-200 bg-emerald-50 text-emerald-700 hover:bg-emerald-100 dark:border-emerald-500/30 dark:bg-emerald-500/15 dark:text-emerald-300'
                : 'border-gray-200 bg-white text-gray-600 hover:bg-gray-50 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-300'
            }`}
            title="Double authentification Apple / Google Authenticator"
          >
            <ShieldCheck className="h-4 w-4" />
            <span className="hidden sm:inline">{account.totpEnabled ? '2FA ON' : '2FA'}</span>
          </button>
          {account.totpEnabled && (
            <button
              type="button"
              onClick={onLockConsoleNow}
              className="inline-flex h-9 w-9 items-center justify-center rounded-xl border border-gray-200 bg-white text-gray-600 transition hover:bg-gray-50 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-300 dark:hover:bg-white/[0.08]"
              title="Verrouiller la console"
            >
              <Lock className="h-4 w-4" />
            </button>
          )}
          <button
            type="button"
            disabled={syncing}
            onClick={() => void onSyncLive()}
            className="inline-flex h-9 w-9 items-center justify-center rounded-xl border border-gray-200 bg-white text-gray-600 transition hover:bg-gray-50 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-300 dark:hover:bg-white/[0.08]"
            title="Actualiser"
          >
            <RefreshCw className={`h-4 w-4 ${syncing ? 'animate-spin text-blue-600 dark:text-blue-400' : ''}`} />
          </button>
          <button
            type="button"
            onClick={onLogout}
            className="inline-flex h-9 w-9 items-center justify-center rounded-xl border border-gray-200 bg-white text-gray-600 transition hover:border-rose-200 hover:bg-rose-50 hover:text-rose-600 dark:border-white/10 dark:bg-white/[0.04] dark:text-gray-300 dark:hover:border-rose-500/35 dark:hover:text-rose-300"
            title="Déconnexion"
          >
            <LogOut className="h-4 w-4" />
          </button>
        </div>
      </div>

      {show2faPanel && (
        <ParentTotpSecurityCard
          account={account}
          onEnableTotp={onEnableTotp}
          onDisableTotp={onDisableTotp}
          onLockConsoleNow={onLockConsoleNow}
        />
      )}

      {renderConnectingBar()}

      {pushSentFeedback && (
        <div className="flex items-center justify-center gap-1.5 rounded-xl border border-emerald-200 bg-emerald-50 px-3 py-2 text-xs font-medium text-emerald-700 dark:border-emerald-500/30 dark:bg-emerald-500/10 dark:text-emerald-300">
          <Check className="h-3.5 w-3.5" />
          <span>{pushSentFeedback}</span>
        </div>
      )}

      {authError && (
        <div className="flex items-start gap-2 rounded-xl border border-rose-200 bg-rose-50 p-3 text-xs text-rose-700 dark:border-rose-500/30 dark:bg-rose-500/10 dark:text-rose-200">
          <ShieldAlert className="mt-0.5 h-4 w-4 shrink-0 text-rose-500" />
          <span>{authError.message}</span>
        </div>
      )}

      {/* Managed Devices */}
      <div className="sc-card space-y-3.5 p-4">
        <div className="flex items-center justify-between gap-2">
          <div>
            <h2 className="text-sm font-semibold text-gray-900 dark:text-white">
              Appareils ({account.children.length})
            </h2>
            <p className="text-[11px] text-gray-500 dark:text-gray-400">
              Touchez un appareil pour ouvrir sa console
            </p>
          </div>
          {!pairingActiveCode && (
            <button
              type="button"
              onClick={() => {
                setAddChildOpen((v) => !v);
                if (!newChildPin.trim()) setNewChildPin('1234');
              }}
              className="inline-flex shrink-0 items-center gap-1.5 rounded-xl bg-blue-600 px-3.5 py-2 text-xs font-semibold text-white sc-solid-white shadow-sm transition hover:bg-blue-700"
            >
              <Plus className="h-3.5 w-3.5" />
              <span>Ajouter</span>
            </button>
          )}
        </div>

        {/* 1-Tap Instant Code Display */}
        {pairingActiveCode ? (
          <div className="space-y-3.5 rounded-xl border border-blue-200 bg-blue-50/50 p-4 text-center dark:border-blue-500/30 dark:bg-blue-500/10">
            <div className="flex items-center justify-center gap-1.5 text-xs font-semibold text-gray-900 dark:text-white">
              <KeyRound className="h-4 w-4 text-blue-600 dark:text-blue-400" />
              <span>
                Associer {newChildName.trim() || 'un appareil'}
              </span>
            </div>
            <p className="text-[11px] text-gray-600 dark:text-gray-300">
              Saisissez ce code dans l’application AdminHub sur le téléphone :
            </p>

            <div className="flex items-center justify-center gap-1.5">
              {pairingActiveCode
                .slice(0, 3)
                .split('')
                .map((ch, i) => (
                  <span
                    key={`a_${i}`}
                    className="flex h-12 w-10 items-center justify-center rounded-xl border border-blue-200 bg-white font-mono text-lg font-bold text-blue-700 shadow-sm dark:border-blue-400/30 dark:bg-[#131720] dark:text-blue-300"
                  >
                    {ch}
                  </span>
                ))}
              <span className="px-1 font-bold text-gray-400">·</span>
              {pairingActiveCode
                .slice(3, 6)
                .split('')
                .map((ch, i) => (
                  <span
                    key={`b_${i}`}
                    className="flex h-12 w-10 items-center justify-center rounded-xl border border-blue-200 bg-white font-mono text-lg font-bold text-blue-700 shadow-sm dark:border-blue-400/30 dark:bg-[#131720] dark:text-blue-300"
                  >
                    {ch}
                  </span>
                ))}
            </div>

            {showQr && pairQrDataUrl && (
              <div className="mx-auto w-fit rounded-xl border border-gray-200 bg-white p-2.5 shadow-sm">
                <img src={pairQrDataUrl} alt="Code d’association" className="h-36 w-36" />
              </div>
            )}

            <div className="flex flex-wrap items-center justify-center gap-2 pt-0.5">
              <button
                type="button"
                onClick={handleCopyPairCode}
                className="inline-flex items-center gap-1.5 rounded-lg border border-gray-200 bg-white px-3 py-1.5 text-xs font-medium text-gray-700 hover:bg-gray-50 dark:border-white/10 dark:bg-white/[0.06] dark:text-gray-200"
              >
                {copiedCode ? (
                  <>
                    <Check className="h-3.5 w-3.5 text-emerald-600" />
                    <span>Copié</span>
                  </>
                ) : (
                  <>
                    <Copy className="h-3.5 w-3.5" />
                    <span>Copier</span>
                  </>
                )}
              </button>
              {pairQrDataUrl && (
                <button
                  type="button"
                  onClick={() => setShowQr((v) => !v)}
                  className="inline-flex items-center gap-1.5 rounded-lg border border-gray-200 bg-white px-3 py-1.5 text-xs font-medium text-gray-700 hover:bg-gray-50 dark:border-white/10 dark:bg-white/[0.06] dark:text-gray-200"
                >
                  <QrCode className="h-3.5 w-3.5" />
                  <span>{showQr ? 'Masquer QR' : 'QR'}</span>
                </button>
              )}
              <button
                type="button"
                onClick={() => {
                  onCancelAddChild();
                  setAddChildOpen(false);
                }}
                className="rounded-lg px-3 py-1.5 text-xs font-medium text-gray-500 hover:text-gray-800 dark:text-gray-400 dark:hover:text-white"
              >
                Annuler
              </button>
            </div>

            <div className="flex items-center justify-center gap-1.5 text-[11px] text-gray-500 dark:text-gray-400">
              <RefreshCw className="h-3.5 w-3.5 animate-spin text-blue-600 dark:text-blue-400" />
              <span>{pairingStatus || 'En attente de l’appareil…'}</span>
            </div>
          </div>
        ) : addChildOpen ? (
          <form
            onSubmit={(e) => void handleCreatePairing(e)}
            className="space-y-3 rounded-xl border border-gray-200 bg-gray-50/80 p-3.5 dark:border-white/10 dark:bg-white/[0.03]"
          >
            <div className="flex items-center justify-between text-xs">
              <span className="inline-flex items-center gap-1.5 font-semibold text-gray-900 dark:text-white">
                <UserPlus className="h-3.5 w-3.5 text-blue-600 dark:text-blue-400" />
                Nouvel appareil
              </span>
              <button
                type="button"
                onClick={() => setAddChildOpen(false)}
                className="text-gray-400 hover:text-gray-700 dark:hover:text-white"
              >
                <X className="h-4 w-4" />
              </button>
            </div>

            <div className="grid grid-cols-1 gap-2 sm:grid-cols-2">
              <input
                type="text"
                maxLength={32}
                value={newChildName}
                onChange={(e) => setNewChildName(e.target.value)}
                placeholder="Nom (ex: Léo)"
                className="sc-input bg-white dark:bg-[#131720]"
              />
              <input
                type="text"
                inputMode="numeric"
                maxLength={12}
                value={newChildPin}
                onChange={(e) => setNewChildPin(e.target.value)}
                placeholder="PIN sécurité (ex: 1234)"
                className="sc-input bg-white font-mono dark:bg-[#131720]"
              />
            </div>

            <button
              type="submit"
              disabled={newChildPin.trim().length < 4}
              className="w-full rounded-xl bg-blue-600 py-2.5 text-xs font-semibold text-white sc-solid-white transition hover:bg-blue-700 disabled:opacity-40"
            >
              Générer le code maintenant
            </button>
          </form>
        ) : null}

        {/* Device List */}
        {account.children.length === 0 ? (
          <div className="space-y-3 rounded-xl border border-dashed border-gray-200 bg-gray-50/70 px-4 py-10 text-center dark:border-white/10 dark:bg-white/[0.02]">
            <Smartphone className="mx-auto h-7 w-7 text-gray-300 dark:text-gray-600" />
            <p className="text-xs font-medium text-gray-500 dark:text-gray-400">
              Aucun appareil connecté.
            </p>
            {!addChildOpen && !pairingActiveCode && (
              <button
                type="button"
                onClick={() => void handleCreatePairing()}
                className="inline-flex items-center gap-1.5 rounded-xl bg-blue-600 px-4 py-2 text-xs font-semibold text-white sc-solid-white shadow-sm transition hover:bg-blue-700"
              >
                <Plus className="h-3.5 w-3.5" />
                <span>Connecter un téléphone en 1 clic</span>
              </button>
            )}
          </div>
        ) : (
          <div className="space-y-2">
            {account.children.map((child: ParentChildRecord) => {
              const live = liveStatuses[child.pairingCode];
              const isEditing = editingCode === child.pairingCode;

              return (
                <div
                  key={child.pairingCode}
                  onClick={() => {
                    if (!isEditing) onSelectChild(child.pairingCode);
                  }}
                  className="cursor-pointer rounded-xl border border-gray-200 bg-white p-3.5 transition hover:border-blue-300 hover:bg-gray-50/70 dark:border-white/[0.08] dark:bg-white/[0.02] dark:hover:border-white/20 dark:hover:bg-white/[0.04]"
                >
                  {isEditing ? (
                    <form
                      onSubmit={(e) => void handleSaveRename(e, child.pairingCode)}
                      onClick={(e) => e.stopPropagation()}
                      className="flex items-center gap-2"
                    >
                      <input
                        type="text"
                        autoFocus
                        maxLength={32}
                        value={editingName}
                        onChange={(e) => setEditingName(e.target.value)}
                        className="min-w-0 flex-1 rounded-lg border border-gray-200 bg-gray-50 px-2.5 py-1.5 text-xs text-gray-900 focus:border-blue-500 focus:outline-none dark:border-white/15 dark:bg-[#131720] dark:text-white"
                      />
                      <button
                        type="submit"
                        className="rounded-lg bg-blue-600 px-3 py-1.5 text-xs font-semibold text-white sc-solid-white"
                      >
                        OK
                      </button>
                      <button
                        type="button"
                        onClick={() => setEditingCode(null)}
                        className="rounded-lg p-1.5 text-gray-400 hover:text-gray-700 dark:hover:text-white"
                      >
                        <X className="h-3.5 w-3.5" />
                      </button>
                    </form>
                  ) : (
                    <div className="flex items-center justify-between gap-2.5">
                      <div className="flex min-w-0 items-center gap-3">
                        <div
                          className={`relative flex h-10 w-10 shrink-0 items-center justify-center rounded-xl text-xs font-bold text-white sc-solid-white ${
                            live?.lostModeEnabled || (live?.screenPausedUntilMs ?? 0) > Date.now()
                              ? 'bg-rose-600'
                              : live?.online
                                ? 'bg-slate-900 dark:bg-blue-600'
                                : 'bg-slate-400 dark:bg-slate-700'
                          }`}
                        >
                          {(child.childName || child.deviceName || 'A').trim().slice(0, 2).toUpperCase()}
                          <span
                            className={`absolute -bottom-0.5 -right-0.5 h-2.5 w-2.5 rounded-full ring-2 ring-white dark:ring-[#131720] ${
                              live?.online ? 'bg-emerald-500' : 'bg-gray-400'
                            }`}
                          />
                        </div>
                        <div className="min-w-0">
                          <div className="flex items-center gap-1.5">
                            <span className="truncate text-sm font-semibold text-gray-900 dark:text-white">
                              {child.childName || child.deviceName}
                            </span>
                            <button
                              type="button"
                              onClick={(e) => {
                                e.stopPropagation();
                                setEditingCode(child.pairingCode);
                                setEditingName(child.childName || child.deviceName);
                              }}
                              className="rounded p-0.5 text-gray-400 hover:text-gray-700 dark:hover:text-gray-200"
                              title="Renommer"
                            >
                              <Edit2 className="h-3 w-3" />
                            </button>
                          </div>
                          <div className="sc-tabular mt-0.5 flex flex-wrap items-center gap-1.5 text-[11px] text-gray-500 dark:text-gray-400">
                            <span className="truncate">{child.deviceName}</span>
                            {live?.online && live.batteryLevel !== undefined ? (
                              <>
                                <span>·</span>
                                <span className="inline-flex items-center gap-0.5 font-mono font-semibold text-emerald-600 dark:text-emerald-400">
                                  {live.isCharging ? (
                                    <BatteryCharging className="h-3 w-3" />
                                  ) : (
                                    <Battery className="h-3 w-3" />
                                  )}
                                  {live.batteryLevel}%
                                </span>
                              </>
                            ) : (
                              child.lastConnectedAt &&
                              Date.now() - child.lastConnectedAt > 30 * 60_000 && (
                                <span className="rounded-md bg-amber-50 px-1.5 py-0.5 text-[10px] font-semibold text-amber-700 dark:bg-amber-500/15 dark:text-amber-300">
                                  Hors ligne
                                </span>
                              )
                            )}
                          </div>
                        </div>
                      </div>

                      <div className="flex shrink-0 items-center gap-1">
                        {confirmRemoveCode === child.pairingCode ? (
                          <div
                            className="flex items-center gap-1"
                            onClick={(e) => e.stopPropagation()}
                          >
                            <button
                              type="button"
                              onClick={() => {
                                setConfirmRemoveCode(null);
                                void onRemoveChild(child.pairingCode);
                              }}
                              className="rounded-lg bg-rose-600 px-2.5 py-1 text-[11px] font-semibold text-white sc-solid-white"
                            >
                              Retirer
                            </button>
                            <button
                              type="button"
                              onClick={() => setConfirmRemoveCode(null)}
                              className="rounded-lg border border-gray-200 px-2 py-1 text-[11px] text-gray-600 dark:border-white/10 dark:text-gray-300"
                            >
                              Non
                            </button>
                          </div>
                        ) : (
                          <>
                            <button
                              type="button"
                              onClick={(e) => {
                                e.stopPropagation();
                                setConfirmRemoveCode(child.pairingCode);
                              }}
                              className="rounded-lg p-1.5 text-gray-400 transition hover:bg-rose-50 hover:text-rose-600 dark:hover:bg-rose-500/15 dark:hover:text-rose-300"
                              title="Retirer de la liste"
                            >
                              <Trash2 className="h-3.5 w-3.5" />
                            </button>
                            <ChevronRight className="h-4 w-4 text-gray-400" />
                          </>
                        )}
                      </div>
                    </div>
                  )}

                  {live &&
                    (live.unpairRequestPending ||
                      (live.pendingRequestsCount ?? 0) > 0 ||
                      (live.screenPausedUntilMs ?? 0) > Date.now()) && (
                      <div className="mt-2.5 flex flex-wrap gap-1.5 border-t border-gray-100 pt-2 text-[10px] dark:border-white/[0.06]">
                        {live.unpairRequestPending && (
                          <span className="rounded-md bg-rose-50 px-2 py-0.5 font-semibold text-rose-700 dark:bg-rose-500/15 dark:text-rose-300">
                            Demande de retrait
                          </span>
                        )}
                        {(live.pendingRequestsCount ?? 0) > 0 && (
                          <span className="rounded-md bg-blue-50 px-2 py-0.5 font-semibold text-blue-700 dark:bg-blue-500/15 dark:text-blue-300">
                            +{live.pendingRequestsCount} demande(s) de temps
                          </span>
                        )}
                        {(live.screenPausedUntilMs ?? 0) > Date.now() && (
                          <span className="rounded-md bg-amber-50 px-2 py-0.5 font-semibold text-amber-700 dark:bg-amber-500/15 dark:text-amber-300">
                            Verrouillé
                          </span>
                        )}
                      </div>
                    )}
                </div>
              );
            })}
          </div>
        )}
      </div>

      {/* Discreet Direct Code Fallback */}
      <div className="text-center">
        <button
          type="button"
          onClick={() => setDirectCodeOpen((v) => !v)}
          className="text-xs font-medium text-gray-500 hover:text-gray-900 dark:text-gray-400 dark:hover:text-white"
        >
          {directCodeOpen ? 'Masquer le code direct' : 'Ouvrir un autre appareil par code'}
        </button>

        {directCodeOpen && (
          <form
            onSubmit={(e) => {
              e.preventDefault();
              const clean = normalizePairingCode(directCode);
              if (clean.length === 6) onDirectConnect(clean);
            }}
            className="sc-card mt-2.5 flex gap-2 p-3"
          >
            <input
              type="text"
              maxLength={6}
              value={directCode}
              onChange={(e) => {
                const clean = normalizePairingCode(e.target.value);
                setDirectCode(clean);
                if (clean.length === 6) onDirectConnect(clean);
              }}
              placeholder="ABC123"
              className="min-w-0 flex-1 rounded-xl border border-gray-200 bg-gray-50 px-3 py-2 text-center font-mono text-xs font-bold uppercase tracking-[0.22em] text-gray-900 focus:border-blue-500 focus:bg-white focus:outline-none dark:border-white/10 dark:bg-white/[0.04] dark:text-white"
            />
            <button
              type="submit"
              disabled={directCode.length !== 6}
              className="shrink-0 rounded-xl bg-blue-600 px-4 py-2 text-xs font-semibold text-white sc-solid-white disabled:opacity-35"
            >
              Ouvrir
            </button>
          </form>
        )}
      </div>
    </div>
  );
};
