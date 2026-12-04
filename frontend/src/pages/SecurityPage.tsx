import { useEffect, useState } from 'react';
import { useMutation } from '@tanstack/react-query';
import QRCode from 'qrcode';
import {
  AlertCircle,
  Check,
  CheckCircle2,
  Copy,
  ShieldCheck,
  ShieldOff,
  Smartphone,
} from 'lucide-react';
import { useAuth } from '../context/AuthContext';
import { usePreferences } from '../context/PreferencesContext';
import { useToast } from '../context/ToastContext';
import { apiClient } from '../lib/apiClient';
import { Button } from '../components/ui/Button';
import { StatusBadge } from '../components/ui/States';
import { ApiRequestError } from '../types/api';
import type { AuthProviderType, TwoFactorSetupResponse } from '../types/auth';

function formatBase32Key(secret: string): string {
  return secret.replace(/(.{4})/g, '$1 ').trim();
}

export function SecurityPage() {
  const { user, updateUserProfile } = useAuth();
  const { t } = usePreferences();
  const { showToast } = useToast();
  const [setupData, setSetupData] = useState<TwoFactorSetupResponse | null>(null);
  const [qrDataUrl, setQrDataUrl] = useState<string | null>(null);
  const [verifyCode, setVerifyCode] = useState('');
  const [disableCode, setDisableCode] = useState('');
  const [showDisableForm, setShowDisableForm] = useState(false);
  const [copiedKey, setCopiedKey] = useState(false);
  const [errorMessage, setErrorMessage] = useState<string | null>(null);
  const [successMessage, setSuccessMessage] = useState<string | null>(null);

  const formatProviderLabel = (provider: AuthProviderType | undefined): string => {
    switch (provider) {
      case 'GOOGLE':
        return t('security.providerGoogle');
      case 'HYBRID':
        return t('security.providerHybrid');
      default:
        return t('security.providerLocal');
    }
  };

  useEffect(() => {
    if (!setupData?.otpAuthUri) {
      setQrDataUrl(null);
      return;
    }
    let cancelled = false;
    QRCode.toDataURL(setupData.otpAuthUri, {
      width: 220,
      margin: 2,
      color: {
        dark: '#0f1722',
        light: '#ffffff',
      },
    })
      .then((url) => {
        if (!cancelled) setQrDataUrl(url);
      })
      .catch(() => {
        if (!cancelled) setQrDataUrl(null);
      });

    return () => {
      cancelled = true;
    };
  }, [setupData?.otpAuthUri]);

  const setupMutation = useMutation({
    gcTime: 0,
    mutationFn: apiClient.auth.setupTwoFactor,
    onSuccess: (data) => {
      setErrorMessage(null);
      setSuccessMessage(null);
      setVerifyCode('');
      setSetupData(data);
    },
    onError: (err) => {
      setErrorMessage(
        err instanceof ApiRequestError ? err.message : t('security.setupError'),
      );
    },
  });

  const enableMutation = useMutation({
    gcTime: 0,
    mutationFn: apiClient.auth.enableTwoFactor,
    onSuccess: (updatedProfile) => {
      updateUserProfile(updatedProfile);
      setSetupData(null);
      setQrDataUrl(null);
      setVerifyCode('');
      setErrorMessage(null);
      setSuccessMessage(t('security.enabledToast'));
      showToast(t('security.enabledToast'), 'success');
    },
    onError: (err) => {
      setErrorMessage(
        err instanceof ApiRequestError ? err.message : t('security.enableError'),
      );
    },
  });

  const disableMutation = useMutation({
    gcTime: 0,
    mutationFn: apiClient.auth.disableTwoFactor,
    onSuccess: (updatedProfile) => {
      updateUserProfile(updatedProfile);
      setShowDisableForm(false);
      setDisableCode('');
      setErrorMessage(null);
      setSuccessMessage(t('security.disabledToast'));
      showToast(t('security.disabledToast'), 'info');
    },
    onError: (err) => {
      setErrorMessage(
        err instanceof ApiRequestError ? err.message : t('security.disableError'),
      );
    },
  });

  const handleCopyManualKey = async () => {
    if (!setupData) return;
    try {
      await navigator.clipboard.writeText(setupData.manualEntryKey);
      setCopiedKey(true);
      showToast(t('common.keyCopied'), 'success');
      window.setTimeout(() => setCopiedKey(false), 2000);
    } catch {
      showToast(t('common.copyFailed'), 'error');
    }
  };

  const handleEnableSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    if (!setupData) return;
    const cleaned = verifyCode.replace(/\s+/g, '');
    if (!/^\d{6}$/.test(cleaned)) {
      setErrorMessage(t('security.enterCodeEnable'));
      return;
    }
    setErrorMessage(null);
    enableMutation.mutate({ setupToken: setupData.setupToken, code: cleaned });
  };

  const handleDisableSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    const cleaned = disableCode.replace(/\s+/g, '');
    if (!/^\d{6}$/.test(cleaned)) {
      setErrorMessage(t('security.enterCodeDisable'));
      return;
    }
    setErrorMessage(null);
    disableMutation.mutate({ code: cleaned });
  };

  return (
    <div className="space-y-6">
      <div>
        <h1 className="text-2xl font-semibold tracking-tight text-cream">
          {t('security.title')}
        </h1>
        <p className="mt-1 text-sm text-mist">{t('security.subtitle')}</p>
      </div>

      {successMessage ? (
        <div
          role="status"
          className="flex items-start gap-2.5 rounded-[8px] border border-profit/45 bg-profit/12 px-4 py-3 text-sm text-cream"
        >
          <CheckCircle2 className="mt-0.5 h-4 w-4 shrink-0 text-profit" />
          <span>{successMessage}</span>
        </div>
      ) : null}

      {errorMessage ? (
        <div
          role="alert"
          className="flex items-start gap-2.5 rounded-[8px] border border-loss/45 bg-loss/12 px-4 py-3 text-sm text-cream"
        >
          <AlertCircle className="mt-0.5 h-4 w-4 shrink-0 text-loss" />
          <span>{errorMessage}</span>
        </div>
      ) : null}

      {/* Account Sign-In Profile Summary */}
      <section className="surface-card overflow-hidden">
        <div className="border-b border-hairline px-5 py-4">
          <h2 className="text-base font-semibold text-cream">
            {t('security.identityHeading')}
          </h2>
        </div>
        <dl className="grid gap-4 px-5 py-4 text-sm sm:grid-cols-3">
          <div>
            <dt className="text-xs text-slate-muted">{t('security.accountEmail')}</dt>
            <dd className="mt-1 font-medium text-cream">{user?.email}</dd>
          </div>
          <div>
            <dt className="text-xs text-slate-muted">{t('security.signInProvider')}</dt>
            <dd className="mt-1 font-medium text-cream">
              {formatProviderLabel(user?.authProvider)}
            </dd>
          </div>
          <div>
            <dt className="text-xs text-slate-muted">{t('security.twoFactorLabel')}</dt>
            <dd className="mt-1">
              <StatusBadge
                label={
                  user?.totpEnabled
                    ? t('security.badgeEnabled')
                    : t('security.badgeDisabled')
                }
                tone={user?.totpEnabled ? 'profit' : 'neutral'}
              />
            </dd>
          </div>
        </dl>
      </section>

      {/* TOTP Authenticator Card */}
      <section className="surface-card overflow-hidden">
        <div className="flex flex-col gap-3 border-b border-hairline px-5 py-4 sm:flex-row sm:items-center sm:justify-between">
          <div className="flex items-start gap-3">
            <div className="mt-0.5 inline-flex h-9 w-9 shrink-0 items-center justify-center rounded-[8px] border border-harbor/50 bg-harbor/15 text-seafoam">
              <Smartphone className="h-4 w-4" />
            </div>
            <div>
              <h2 className="text-base font-semibold text-cream">
                {t('security.totpHeading')}
              </h2>
              <p className="mt-0.5 text-xs text-mist">{t('security.totpDesc')}</p>
            </div>
          </div>

          {!user?.totpEnabled && !setupData ? (
            <button
              type="button"
              onClick={() => setupMutation.mutate()}
              disabled={setupMutation.isPending}
              className="inline-flex h-9 shrink-0 items-center gap-1.5 rounded-[6px] bg-harbor px-4 text-xs font-semibold text-on-solid transition-colors hover:bg-harbor-bright disabled:opacity-60"
            >
              <ShieldCheck className="h-4 w-4" />
              {setupMutation.isPending
                ? t('security.generatingQr')
                : t('security.setupBtn')}
            </button>
          ) : null}

          {user?.totpEnabled && !showDisableForm ? (
            <button
              type="button"
              onClick={() => {
                setErrorMessage(null);
                setSuccessMessage(null);
                setShowDisableForm(true);
              }}
              className="inline-flex h-9 shrink-0 items-center gap-1.5 rounded-[6px] border border-loss/40 bg-loss/10 px-3.5 text-xs font-medium text-loss transition-colors hover:bg-loss/20"
            >
              <ShieldOff className="h-3.5 w-3.5" />
              {t('security.disableBtn')}
            </button>
          ) : null}
        </div>

        {/* Setup Wizard */}
        {setupData ? (
          <div className="grid gap-6 p-5 md:grid-cols-[240px_1fr]">
            <div className="flex flex-col items-center justify-center rounded-[10px] border border-hairline bg-abyss/60 p-4">
              {qrDataUrl ? (
                <img
                  src={qrDataUrl}
                  alt={t('security.qrAlt')}
                  className="h-[200px] w-[200px] rounded-[6px] border border-hairline"
                />
              ) : (
                <div className="flex h-[200px] w-[200px] items-center justify-center text-xs text-mist">
                  {t('security.renderingQr')}
                </div>
              )}
              <p className="mt-2.5 text-center text-[11px] text-slate-muted">
                {t('security.scanHint')}
              </p>
            </div>

            <div className="space-y-4">
              <div>
                <p className="text-xs font-medium text-cream">{t('security.step1')}</p>
                <div className="mt-2 flex items-center gap-2">
                  <code className="num flex-1 rounded-[6px] border border-hairline-strong bg-deck px-3 py-2 text-xs text-seafoam">
                    {formatBase32Key(setupData.manualEntryKey)}
                  </code>
                  <button
                    type="button"
                    onClick={handleCopyManualKey}
                    className="inline-flex h-9 items-center gap-1.5 rounded-[6px] border border-hairline-strong bg-deck px-3 text-xs font-medium text-cream hover:bg-deck-hover"
                  >
                    {copiedKey ? (
                      <>
                        <Check className="h-3.5 w-3.5 text-profit" />
                        {t('common.copied')}
                      </>
                    ) : (
                      <>
                        <Copy className="h-3.5 w-3.5" />
                        {t('security.copyKey')}
                      </>
                    )}
                  </button>
                </div>
              </div>

              <form onSubmit={handleEnableSubmit} className="space-y-3" noValidate>
                <div>
                  <label
                    htmlFor="totp-verify-code"
                    className="block text-xs font-medium text-cream"
                  >
                    {t('security.step2')}
                  </label>
                  <input
                    id="totp-verify-code"
                    type="text"
                    inputMode="numeric"
                    autoComplete="one-time-code"
                    maxLength={6}
                    value={verifyCode}
                    onChange={(e) =>
                      setVerifyCode(e.target.value.replace(/\D/g, '').slice(0, 6))
                    }
                    placeholder="000000"
                    className="num mt-1.5 h-10 w-44 rounded-[6px] border border-hairline-strong bg-deck px-3 text-center text-base tracking-[0.3em] text-cream placeholder:text-slate-muted focus:border-seafoam"
                  />
                </div>

                <div className="flex flex-wrap items-center gap-2 pt-1">
                  <button
                    type="submit"
                    disabled={enableMutation.isPending}
                    className="inline-flex h-9 items-center rounded-[6px] bg-harbor px-4 text-xs font-semibold text-on-solid transition-colors hover:bg-harbor-bright disabled:opacity-60"
                  >
                    {enableMutation.isPending
                      ? t('auth.mfa.verifying')
                      : t('security.confirmEnable')}
                  </button>
                  <button
                    type="button"
                    onClick={() => {
                      setSetupData(null);
                      setQrDataUrl(null);
                      setVerifyCode('');
                      setErrorMessage(null);
                    }}
                    className="inline-flex h-9 items-center rounded-[6px] border border-hairline-strong bg-deck px-3.5 text-xs font-medium text-mist hover:text-cream"
                  >
                    {t('common.cancel')}
                  </button>
                </div>
              </form>
            </div>
          </div>
        ) : showDisableForm ? (
          <form onSubmit={handleDisableSubmit} className="space-y-4 p-5" noValidate>
            <p className="text-sm text-mist">{t('security.disablePrompt')}</p>
            <div>
              <label htmlFor="totp-disable-code" className="block text-xs font-medium text-cream">
                {t('security.currentCodeLabel')}
              </label>
              <input
                id="totp-disable-code"
                type="text"
                inputMode="numeric"
                autoComplete="one-time-code"
                maxLength={6}
                value={disableCode}
                onChange={(e) =>
                  setDisableCode(e.target.value.replace(/\D/g, '').slice(0, 6))
                }
                placeholder="000000"
                className="num mt-1.5 h-10 w-44 rounded-[6px] border border-hairline-strong bg-deck px-3 text-center text-base tracking-[0.3em] text-cream placeholder:text-slate-muted focus:border-seafoam"
              />
            </div>
            <div className="flex items-center gap-2">
              <Button
                type="submit"
                variant="danger"
                size="md"
                disabled={disableMutation.isPending}
              >
                {disableMutation.isPending
                  ? t('security.disabling')
                  : t('security.confirmDisable')}
              </Button>
              <button
                type="button"
                onClick={() => {
                  setShowDisableForm(false);
                  setDisableCode('');
                  setErrorMessage(null);
                }}
                className="inline-flex h-9 items-center rounded-[6px] border border-hairline-strong bg-deck px-3.5 text-xs font-medium text-mist hover:text-cream"
              >
                {t('common.cancel')}
              </button>
            </div>
          </form>
        ) : (
          <div className="px-5 py-4 text-xs leading-relaxed text-mist">
            {user?.totpEnabled
              ? t('security.enabledSummary')
              : t('security.disabledSummary')}
          </div>
        )}
      </section>
    </div>
  );
}
