import React, { useEffect, useState } from 'react';
import QRCode from 'qrcode';
import {
  Check,
  CheckCircle2,
  Copy,
  ExternalLink,
  KeyRound,
  Lock,
  ShieldCheck,
  ShieldOff,
  Smartphone,
} from 'lucide-react';
import {
  buildTotpOtpAuthUri,
  formatTotpSecret,
  generateRecoveryCodes,
  generateTotpSecretBase32,
} from '../crypto/totpEngine';
import type { ParentAccountSession } from '../services/parentAccountService';

interface ParentTotpSecurityCardProps {
  account: ParentAccountSession;
  onEnableTotp: (
    secret: string,
    verificationCode: string,
    recoveryCodes: string[]
  ) => Promise<void>;
  onDisableTotp: (verificationCode: string) => Promise<void>;
  onLockConsoleNow?: () => void;
}

export const ParentTotpSecurityCard: React.FC<ParentTotpSecurityCardProps> = ({
  account,
  onEnableTotp,
  onDisableTotp,
  onLockConsoleNow,
}) => {
  const isEnabled = Boolean(account.totpEnabled && account.totpSecret);

  const [setupOpen, setSetupOpen] = useState(false);
  const [draftSecret, setDraftSecret] = useState('');
  const [draftRecovery, setDraftRecovery] = useState<string[]>([]);
  const [qrUrl, setQrUrl] = useState<string | null>(null);
  const [verifyCode, setVerifyCode] = useState('');
  const [copiedSecret, setCopiedSecret] = useState(false);
  const [copiedRecovery, setCopiedRecovery] = useState(false);
  const [savedRecoveryCodes, setSavedRecoveryCodes] = useState<string[] | null>(null);

  const [disableOpen, setDisableOpen] = useState(false);
  const [disableCode, setDisableCode] = useState('');

  const [busy, setBusy] = useState(false);
  const [errorMsg, setErrorMsg] = useState<string | null>(null);
  const [successMsg, setSuccessMsg] = useState<string | null>(null);

  const otpAuthUri = draftSecret ? buildTotpOtpAuthUri(account.email, draftSecret, 'AdminHub') : '';

  useEffect(() => {
    let alive = true;
    if (!setupOpen || !otpAuthUri) {
      setQrUrl(null);
      return;
    }
    void QRCode.toDataURL(otpAuthUri, {
      width: 210,
      margin: 1,
      color: { dark: '#0f172a', light: '#ffffff' },
    })
      .then((url) => {
        if (alive) setQrUrl(url);
      })
      .catch(() => {});
    return () => {
      alive = false;
    };
  }, [setupOpen, otpAuthUri]);

  const startSetup = () => {
    setErrorMsg(null);
    setSuccessMsg(null);
    setSavedRecoveryCodes(null);
    setDraftSecret(generateTotpSecretBase32());
    setDraftRecovery(generateRecoveryCodes(8));
    setVerifyCode('');
    setSetupOpen(true);
  };

  const handleConfirmEnable = async (e: React.FormEvent) => {
    e.preventDefault();
    setErrorMsg(null);
    setBusy(true);
    try {
      await onEnableTotp(draftSecret, verifyCode, draftRecovery);
      setSavedRecoveryCodes(draftRecovery);
      setSetupOpen(false);
      setVerifyCode('');
      setSuccessMsg('Double authentification activée et synchronisée sur votre coffre chiffré.');
    } catch (err) {
      setErrorMsg(err instanceof Error ? err.message : 'Erreur d’activation 2FA.');
    } finally {
      setBusy(false);
    }
  };

  const handleConfirmDisable = async (e: React.FormEvent) => {
    e.preventDefault();
    setErrorMsg(null);
    setBusy(true);
    try {
      await onDisableTotp(disableCode);
      setDisableOpen(false);
      setDisableCode('');
      setSavedRecoveryCodes(null);
      setSuccessMsg('Double authentification désactivée.');
    } catch (err) {
      setErrorMsg(err instanceof Error ? err.message : 'Code incorrect.');
    } finally {
      setBusy(false);
    }
  };

  const copyText = (text: string, which: 'secret' | 'recovery') => {
    try {
      void navigator.clipboard?.writeText(text);
      if (which === 'secret') {
        setCopiedSecret(true);
        window.setTimeout(() => setCopiedSecret(false), 1800);
      } else {
        setCopiedRecovery(true);
        window.setTimeout(() => setCopiedRecovery(false), 1800);
      }
    } catch {
      // Ignore clipboard failures
    }
  };

  return (
    <div className="sc-card space-y-3 p-4">
      <div className="flex items-start justify-between gap-2.5">
        <div className="flex items-start gap-2.5">
          <div
            className={`flex h-9 w-9 shrink-0 items-center justify-center rounded-xl ${
              isEnabled
                ? 'bg-emerald-50 text-emerald-600 dark:bg-emerald-500/15 dark:text-emerald-400'
                : 'bg-blue-50 text-blue-600 dark:bg-blue-500/15 dark:text-blue-400'
            }`}
          >
            <ShieldCheck className="h-5 w-5" />
          </div>
          <div>
            <div className="flex flex-wrap items-center gap-1.5">
              <h3 className="text-sm font-semibold text-gray-900 dark:text-white">
                Double authentification Parent (2FA)
              </h3>
              {isEnabled ? (
                <span className="inline-flex items-center gap-1 rounded-full bg-emerald-100 px-2 py-0.5 text-[10px] font-bold text-emerald-700 dark:bg-emerald-500/20 dark:text-emerald-300">
                  <CheckCircle2 className="h-3 w-3" />
                  Actif
                </span>
              ) : (
                <span className="rounded-full bg-amber-100 px-2 py-0.5 text-[10px] font-bold text-amber-700 dark:bg-amber-500/20 dark:text-amber-300">
                  Recommandé
                </span>
              )}
            </div>
            <p className="mt-0.5 text-[11px] leading-relaxed text-gray-500 dark:text-gray-400">
              Compatible nativement avec <strong>Apple Mots de passe</strong> (iPhone / iPad / Mac) et{' '}
              <strong>Google Authenticator</strong> (codes 6 chiffres TOTP).
            </p>
          </div>
        </div>
      </div>

      {successMsg && (
        <div className="rounded-xl border border-emerald-200 bg-emerald-50 px-3 py-2 text-xs text-emerald-700 dark:border-emerald-500/30 dark:bg-emerald-500/10 dark:text-emerald-300">
          {successMsg}
        </div>
      )}

      {errorMsg && (
        <div className="rounded-xl border border-rose-200 bg-rose-50 px-3 py-2 text-xs text-rose-700 dark:border-rose-500/30 dark:bg-rose-500/10 dark:text-rose-200">
          {errorMsg}
        </div>
      )}

      {/* Newly generated one-time Recovery Codes display */}
      {savedRecoveryCodes && (
        <div className="space-y-2 rounded-xl border border-amber-200 bg-amber-50/70 p-3 dark:border-amber-500/30 dark:bg-amber-500/10">
          <div className="flex items-center justify-between gap-2">
            <span className="text-xs font-semibold text-amber-900 dark:text-amber-200">
              8 codes de secours (à conserver en lieu sûr)
            </span>
            <button
              type="button"
              onClick={() => copyText(savedRecoveryCodes.join('\n'), 'recovery')}
              className="inline-flex items-center gap-1 rounded-lg border border-amber-300 bg-white px-2.5 py-1 text-[11px] font-semibold text-amber-800 hover:bg-amber-50 dark:border-amber-400/30 dark:bg-slate-900 dark:text-amber-200"
            >
              {copiedRecovery ? <Check className="h-3 w-3" /> : <Copy className="h-3 w-3" />}
              <span>{copiedRecovery ? 'Copié' : 'Tout copier'}</span>
            </button>
          </div>
          <p className="text-[11px] text-amber-800/90 dark:text-amber-200/80">
            Chaque code est à usage unique si vous changez ou perdez votre téléphone. Ils ne seront
            plus réaffichés ensuite.
          </p>
          <div className="grid grid-cols-2 gap-1.5 pt-1 font-mono text-xs font-semibold text-gray-900 dark:text-white">
            {savedRecoveryCodes.map((c) => (
              <div
                key={c}
                className="rounded-lg border border-amber-200/80 bg-white px-2.5 py-1.5 text-center dark:border-white/10 dark:bg-slate-900/70"
              >
                {c}
              </div>
            ))}
          </div>
        </div>
      )}

      {/* Setup Wizard */}
      {!isEnabled && setupOpen && (
        <div className="space-y-3 rounded-xl border border-blue-200 bg-blue-50/40 p-3.5 dark:border-blue-500/30 dark:bg-blue-500/10">
          <div className="text-xs font-semibold text-gray-900 dark:text-white">
            1. Ajoutez AdminHub dans Apple Mots de passe ou Google Authenticator
          </div>

          {qrUrl && (
            <div className="mx-auto w-fit rounded-xl border border-gray-200 bg-white p-2.5 shadow-sm">
              <img src={qrUrl} alt="QR Code 2FA AdminHub" className="h-44 w-44" />
            </div>
          )}

          <div className="flex flex-wrap items-center justify-center gap-2">
            <a
              href={otpAuthUri}
              className="inline-flex items-center gap-1.5 rounded-xl bg-slate-900 px-3 py-2 text-xs font-semibold text-white sc-solid-white transition hover:bg-slate-800 dark:bg-blue-600 dark:hover:bg-blue-700"
            >
              <Smartphone className="h-3.5 w-3.5" />
              <span>Ouvrir dans Apple Mots de passe / Authenticator</span>
              <ExternalLink className="h-3 w-3 opacity-80" />
            </a>
            <button
              type="button"
              onClick={() => copyText(draftSecret, 'secret')}
              className="inline-flex items-center gap-1.5 rounded-xl border border-gray-200 bg-white px-3 py-2 text-xs font-semibold text-gray-700 hover:bg-gray-50 dark:border-white/10 dark:bg-white/[0.06] dark:text-gray-200"
            >
              {copiedSecret ? (
                <>
                  <Check className="h-3.5 w-3.5 text-emerald-600" />
                  <span>Clé copiée</span>
                </>
              ) : (
                <>
                  <Copy className="h-3.5 w-3.5" />
                  <span>Copier la clé</span>
                </>
              )}
            </button>
          </div>

          <div className="rounded-lg border border-gray-200/80 bg-white px-3 py-2 text-center font-mono text-[11px] font-semibold tracking-wider text-gray-800 dark:border-white/10 dark:bg-slate-900/70 dark:text-gray-100">
            {formatTotpSecret(draftSecret)}
          </div>

          <form onSubmit={(e) => void handleConfirmEnable(e)} className="space-y-2 pt-1">
            <label className="block text-xs font-semibold text-gray-900 dark:text-white">
              2. Confirmez avec le code à 6 chiffres affiché :
            </label>
            <div className="flex gap-2">
              <input
                type="text"
                inputMode="numeric"
                autoComplete="one-time-code"
                maxLength={6}
                value={verifyCode}
                onChange={(e) => setVerifyCode(e.target.value.replace(/\D/g, '').slice(0, 6))}
                placeholder="123456"
                className="sc-input min-w-0 flex-1 text-center font-mono text-sm font-bold tracking-[0.28em]"
              />
              <button
                type="submit"
                disabled={busy || verifyCode.length !== 6}
                className="shrink-0 rounded-xl bg-emerald-600 px-4 py-2.5 text-xs font-semibold text-white sc-solid-white transition hover:bg-emerald-700 disabled:opacity-40"
              >
                {busy ? 'Validation…' : 'Activer'}
              </button>
            </div>
            <button
              type="button"
              onClick={() => {
                setSetupOpen(false);
                setErrorMsg(null);
              }}
              className="text-[11px] font-medium text-gray-500 hover:text-gray-800 dark:text-gray-400 dark:hover:text-gray-200"
            >
              Annuler
            </button>
          </form>
        </div>
      )}

      {/* Action Buttons */}
      {!isEnabled && !setupOpen && (
        <button
          type="button"
          onClick={startSetup}
          className="inline-flex w-full items-center justify-center gap-2 rounded-xl bg-blue-600 py-2.5 text-xs font-semibold text-white sc-solid-white shadow-sm transition hover:bg-blue-700"
        >
          <KeyRound className="h-3.5 w-3.5" />
          <span>Configurer Apple Mots de passe / Google Authenticator</span>
        </button>
      )}

      {isEnabled && (
        <div className="space-y-2.5">
          <div className="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-emerald-200/70 bg-emerald-50/50 px-3 py-2 text-[11px] text-emerald-800 dark:border-emerald-500/20 dark:bg-emerald-500/10 dark:text-emerald-200">
            <span>
              Un code à 6 chiffres est exigé à chaque nouvelle connexion et au déverrouillage de la
              console.
            </span>
            {typeof account.totpRecoveryHashes?.length === 'number' && (
              <span className="font-semibold">
                {account.totpRecoveryHashes.length} code(s) de secours restant(s)
              </span>
            )}
          </div>

          <div className="flex flex-wrap gap-2">
            {onLockConsoleNow && (
              <button
                type="button"
                onClick={onLockConsoleNow}
                className="inline-flex flex-1 items-center justify-center gap-1.5 rounded-xl bg-slate-900 px-3 py-2 text-xs font-semibold text-white sc-solid-white transition hover:bg-slate-800 dark:bg-blue-600 dark:hover:bg-blue-700"
              >
                <Lock className="h-3.5 w-3.5" />
                <span>Verrouiller la console</span>
              </button>
            )}
            <button
              type="button"
              onClick={() => {
                setDisableOpen((v) => !v);
                setErrorMsg(null);
              }}
              className="inline-flex items-center justify-center gap-1.5 rounded-xl border border-rose-200 bg-rose-50 px-3 py-2 text-xs font-semibold text-rose-700 transition hover:bg-rose-100 dark:border-rose-500/30 dark:bg-rose-500/10 dark:text-rose-300"
            >
              <ShieldOff className="h-3.5 w-3.5" />
              <span>Désactiver 2FA</span>
            </button>
          </div>

          {disableOpen && (
            <form onSubmit={(e) => void handleConfirmDisable(e)} className="flex gap-2 pt-1">
              <input
                type="text"
                inputMode="text"
                autoComplete="one-time-code"
                value={disableCode}
                onChange={(e) => setDisableCode(e.target.value.trim().slice(0, 12))}
                placeholder="Code 6 chiffres ou secours"
                className="sc-input min-w-0 flex-1 text-center font-mono text-xs font-bold tracking-widest"
              />
              <button
                type="submit"
                disabled={busy || disableCode.length < 6}
                className="shrink-0 rounded-xl bg-rose-600 px-3.5 py-2 text-xs font-semibold text-white sc-solid-white disabled:opacity-40"
              >
                Confirmer
              </button>
            </form>
          )}
        </div>
      )}
    </div>
  );
};
