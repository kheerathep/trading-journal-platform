import { useMemo, useState } from 'react';
import { Link, Navigate } from 'react-router-dom';
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { AlertCircle, ArrowLeft, CheckCircle2, Mail } from 'lucide-react';
import { useAuth } from '../context/AuthContext';
import { usePreferences } from '../context/PreferencesContext';
import { PreferencesToggle } from '../components/PreferencesToggle';
import { apiClient } from '../lib/apiClient';
import { ApiRequestError } from '../types/api';
import type { ForgotPasswordResponse } from '../types/auth';

interface ForgotFormValues {
  email: string;
}

export function ForgotPasswordPage() {
  const { isAuthenticated } = useAuth();
  const { t } = usePreferences();
  const [serverError, setServerError] = useState<string | null>(null);
  const [result, setResult] = useState<ForgotPasswordResponse | null>(null);

  const forgotSchema = useMemo(
    () =>
      z.object({
        email: z.string().trim().pipe(z.email(t('validation.emailInvalid'))),
      }),
    [t],
  );

  const {
    register,
    handleSubmit,
    formState: { errors, isSubmitting },
  } = useForm<ForgotFormValues>({
    resolver: zodResolver(forgotSchema),
    defaultValues: { email: '' },
  });

  if (isAuthenticated) {
    return <Navigate to="/" replace />;
  }

  const onSubmit = async (values: ForgotFormValues) => {
    setServerError(null);
    try {
      const response = await apiClient.auth.forgotPassword(values);
      setResult(response);
    } catch (err) {
      if (err instanceof ApiRequestError) {
        setServerError(err.message);
      } else {
        setServerError(t('auth.forgot.errorFallback'));
      }
    }
  };

  return (
    <div className="relative flex min-h-screen items-center justify-center bg-abyss px-6 py-12">
      <div className="absolute top-6 right-6">
        <PreferencesToggle />
      </div>

      <div className="surface-card w-full max-w-md rounded-[12px] p-7">
        <Link
          to="/login"
          className="inline-flex items-center gap-1.5 text-xs font-medium text-seafoam underline-offset-4 hover:underline"
        >
          <ArrowLeft className="h-3.5 w-3.5" />
          {t('auth.forgot.back')}
        </Link>

        <div className="mt-5 inline-flex h-10 w-10 items-center justify-center rounded-[8px] border border-harbor/50 bg-harbor/15 text-seafoam">
          <Mail className="h-5 w-5" />
        </div>

        <h1 className="mt-4 text-2xl font-semibold tracking-tight text-cream">
          {t('auth.forgot.title')}
        </h1>
        <p className="mt-1.5 text-sm text-mist">{t('auth.forgot.subtitle')}</p>

        {serverError ? (
          <div
            role="alert"
            className="mt-5 flex items-start gap-2.5 rounded-[8px] border border-loss/45 bg-loss/12 px-3.5 py-3 text-sm text-cream"
          >
            <AlertCircle className="mt-0.5 h-4 w-4 shrink-0 text-loss" />
            <span>{serverError}</span>
          </div>
        ) : null}

        {result ? (
          <div className="mt-6 space-y-4">
            <div
              role="status"
              className="flex items-start gap-2.5 rounded-[8px] border border-profit/45 bg-profit/12 px-3.5 py-3 text-sm text-cream"
            >
              <CheckCircle2 className="mt-0.5 h-4 w-4 shrink-0 text-profit" />
              <span>{result.message}</span>
            </div>

            {result.devResetToken ? (
              <div className="rounded-[8px] border border-amber-warn/45 bg-amber-warn/10 p-4 text-xs text-cream">
                <p className="font-semibold text-amber-warn">
                  {t('auth.forgot.devModeTitle')}
                </p>
                <p className="mt-1 leading-relaxed text-mist">
                  {t('auth.forgot.devModeBody')}
                </p>
                <Link
                  to={`/reset-password?token=${encodeURIComponent(result.devResetToken)}`}
                  className="mt-3 inline-flex h-9 w-full items-center justify-center rounded-[6px] bg-harbor px-4 text-xs font-semibold text-on-solid transition-colors hover:bg-harbor-bright"
                >
                  {t('auth.forgot.openResetPage')}
                </Link>
              </div>
            ) : null}
          </div>
        ) : (
          <form onSubmit={handleSubmit(onSubmit)} className="mt-6 space-y-4" noValidate>
            <div>
              <label htmlFor="forgot-email" className="block text-sm font-medium text-cream">
                {t('auth.login.emailLabel')}
              </label>
              <input
                id="forgot-email"
                type="email"
                autoComplete="email"
                {...register('email')}
                className="mt-1.5 block h-10 w-full rounded-[6px] border border-hairline-strong bg-deck px-3 text-sm text-cream placeholder:text-slate-muted focus:border-seafoam"
                placeholder={t('auth.login.emailPlaceholder')}
              />
              {errors.email ? (
                <p className="mt-1 text-xs text-loss">{errors.email.message}</p>
              ) : null}
            </div>

            <button
              type="submit"
              disabled={isSubmitting}
              className="inline-flex h-10 w-full items-center justify-center rounded-[6px] bg-harbor px-4 text-sm font-semibold text-on-solid transition-all duration-150 hover:bg-harbor-bright active:scale-[0.985] disabled:cursor-not-allowed disabled:opacity-60"
            >
              {isSubmitting ? t('auth.forgot.submitting') : t('auth.forgot.submit')}
            </button>
          </form>
        )}
      </div>
    </div>
  );
}
