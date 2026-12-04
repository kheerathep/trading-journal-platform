import { useMemo, useState } from 'react';
import { Link, Navigate, useNavigate, useSearchParams } from 'react-router-dom';
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { AlertCircle, ArrowLeft, Eye, EyeOff, KeyRound } from 'lucide-react';
import { useAuth } from '../context/AuthContext';
import { usePreferences } from '../context/PreferencesContext';
import { apiClient } from '../lib/apiClient';
import { PasswordStrengthGuide } from '../components/PasswordStrengthGuide';
import { PreferencesToggle } from '../components/PreferencesToggle';
import { STRONG_PASSWORD_REGEX } from '../lib/passwordPolicy';
import { ApiRequestError } from '../types/api';

interface ResetFormValues {
  token: string;
  newPassword: string;
  confirmPassword: string;
}

export function ResetPasswordPage() {
  const { isAuthenticated } = useAuth();
  const { t } = usePreferences();
  const [searchParams] = useSearchParams();
  const navigate = useNavigate();
  const [serverError, setServerError] = useState<string | null>(null);
  const [showPassword, setShowPassword] = useState(false);

  const tokenFromUrl = searchParams.get('token') ?? '';

  const resetSchema = useMemo(
    () =>
      z
        .object({
          token: z.string().trim().min(1, t('validation.resetTokenRequired')),
          newPassword: z
            .string()
            .min(8, t('validation.passwordMin'))
            .max(128, t('validation.passwordMax'))
            .regex(STRONG_PASSWORD_REGEX, t('validation.passwordStrong')),
          confirmPassword: z
            .string()
            .min(1, t('validation.confirmNewPasswordRequired')),
        })
        .refine((data) => data.newPassword === data.confirmPassword, {
          message: t('validation.passwordsMismatch'),
          path: ['confirmPassword'],
        }),
    [t],
  );

  const {
    register,
    handleSubmit,
    watch,
    formState: { errors, isSubmitting },
  } = useForm<ResetFormValues>({
    resolver: zodResolver(resetSchema),
    defaultValues: {
      token: tokenFromUrl,
      newPassword: '',
      confirmPassword: '',
    },
  });

  const watchedPassword = watch('newPassword') ?? '';

  if (isAuthenticated) {
    return <Navigate to="/" replace />;
  }

  const onSubmit = async (values: ResetFormValues) => {
    setServerError(null);
    try {
      await apiClient.auth.resetPassword({
        token: values.token,
        newPassword: values.newPassword,
      });
      navigate('/login', { replace: true, state: { resetSuccess: true } });
    } catch (err) {
      if (err instanceof ApiRequestError) {
        setServerError(err.message);
      } else {
        setServerError(t('auth.reset.errorFallback'));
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
          <KeyRound className="h-5 w-5" />
        </div>

        <h1 className="mt-4 text-2xl font-semibold tracking-tight text-cream">
          {t('auth.reset.title')}
        </h1>
        <p className="mt-1.5 text-sm text-mist">{t('auth.reset.subtitle')}</p>

        {serverError ? (
          <div
            role="alert"
            className="mt-5 flex items-start gap-2.5 rounded-[8px] border border-loss/45 bg-loss/12 px-3.5 py-3 text-sm text-cream"
          >
            <AlertCircle className="mt-0.5 h-4 w-4 shrink-0 text-loss" />
            <span>{serverError}</span>
          </div>
        ) : null}

        <form onSubmit={handleSubmit(onSubmit)} className="mt-6 space-y-4" noValidate>
          {!tokenFromUrl ? (
            <div>
              <label htmlFor="reset-token" className="block text-sm font-medium text-cream">
                {t('auth.reset.tokenLabel')}
              </label>
              <input
                id="reset-token"
                type="text"
                {...register('token')}
                className="num mt-1.5 block h-10 w-full rounded-[6px] border border-hairline-strong bg-deck px-3 text-sm text-cream placeholder:text-slate-muted focus:border-seafoam"
                placeholder={t('auth.reset.tokenPlaceholder')}
              />
              {errors.token ? (
                <p className="mt-1 text-xs text-loss">{errors.token.message}</p>
              ) : null}
            </div>
          ) : (
            <input type="hidden" {...register('token')} />
          )}

          <div>
            <label htmlFor="reset-new-password" className="block text-sm font-medium text-cream">
              {t('auth.reset.newPasswordLabel')}
            </label>
            <div className="relative mt-1.5">
              <input
                id="reset-new-password"
                type={showPassword ? 'text' : 'password'}
                autoComplete="new-password"
                {...register('newPassword')}
                className="block h-10 w-full rounded-[6px] border border-hairline-strong bg-deck pr-10 pl-3 text-sm text-cream placeholder:text-slate-muted focus:border-seafoam"
                placeholder={t('auth.reset.newPasswordPlaceholder')}
              />
              <button
                type="button"
                onClick={() => setShowPassword((prev) => !prev)}
                aria-label={
                  showPassword ? t('common.hidePassword') : t('common.showPassword')
                }
                className="absolute inset-y-0 right-0 flex items-center px-3 text-mist hover:text-cream"
              >
                {showPassword ? <EyeOff className="h-4 w-4" /> : <Eye className="h-4 w-4" />}
              </button>
            </div>
            {errors.newPassword ? (
              <p className="mt-1 text-xs text-loss">{errors.newPassword.message}</p>
            ) : null}

            <PasswordStrengthGuide password={watchedPassword} />
          </div>

          <div>
            <label
              htmlFor="reset-confirm-password"
              className="block text-sm font-medium text-cream"
            >
              {t('auth.reset.confirmLabel')}
            </label>
            <input
              id="reset-confirm-password"
              type={showPassword ? 'text' : 'password'}
              autoComplete="new-password"
              {...register('confirmPassword')}
              className="mt-1.5 block h-10 w-full rounded-[6px] border border-hairline-strong bg-deck px-3 text-sm text-cream placeholder:text-slate-muted focus:border-seafoam"
              placeholder={t('auth.reset.confirmPlaceholder')}
            />
            {errors.confirmPassword ? (
              <p className="mt-1 text-xs text-loss">{errors.confirmPassword.message}</p>
            ) : null}
          </div>

          <button
            type="submit"
            disabled={isSubmitting}
            className="mt-2 inline-flex h-10 w-full items-center justify-center rounded-[6px] bg-harbor px-4 text-sm font-semibold text-on-solid transition-all duration-150 hover:bg-harbor-bright active:scale-[0.985] disabled:cursor-not-allowed disabled:opacity-60"
          >
            {isSubmitting ? t('auth.reset.submitting') : t('auth.reset.submit')}
          </button>
        </form>
      </div>
    </div>
  );
}
