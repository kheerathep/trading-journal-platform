import { useMemo, useState } from 'react';
import { Link, Navigate, useNavigate } from 'react-router-dom';
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { AlertCircle, Eye, EyeOff, ShieldCheck } from 'lucide-react';
import { useAuth } from '../context/AuthContext';
import { usePreferences } from '../context/PreferencesContext';
import { PasswordStrengthGuide } from '../components/PasswordStrengthGuide';
import { GoogleSignInButton } from '../components/GoogleSignInButton';
import { PreferencesToggle } from '../components/PreferencesToggle';
import { STRONG_PASSWORD_REGEX } from '../lib/passwordPolicy';
import { ApiRequestError } from '../types/api';

interface RegisterFormValues {
  fullName: string;
  email: string;
  password: string;
  confirmPassword: string;
}

export function RegisterPage() {
  const {
    isAuthenticated,
    register: registerUser,
    loginWithGoogle,
    verifyTwoFactorLogin,
  } = useAuth();
  const { t } = usePreferences();
  const navigate = useNavigate();
  const [serverError, setServerError] = useState<string | null>(null);
  const [showPassword, setShowPassword] = useState(false);
  const [googleSubmitting, setGoogleSubmitting] = useState(false);
  const [mfaChallengeToken, setMfaChallengeToken] = useState<string | null>(null);
  const [mfaCode, setMfaCode] = useState('');
  const [mfaSubmitting, setMfaSubmitting] = useState(false);

  const registerSchema = useMemo(
    () =>
      z
        .object({
          fullName: z
            .string()
            .trim()
            .min(1, t('validation.fullNameRequired'))
            .max(120, t('validation.fullNameMax')),
          email: z
            .string()
            .trim()
            .max(255, t('validation.emailMax'))
            .pipe(z.email(t('validation.emailInvalid'))),
          password: z
            .string()
            .min(8, t('validation.passwordMin'))
            .max(128, t('validation.passwordMax'))
            .regex(STRONG_PASSWORD_REGEX, t('validation.passwordStrong')),
          confirmPassword: z
            .string()
            .min(1, t('validation.confirmPasswordRequired')),
        })
        .refine((data) => data.password === data.confirmPassword, {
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
  } = useForm<RegisterFormValues>({
    resolver: zodResolver(registerSchema),
    defaultValues: {
      fullName: '',
      email: '',
      password: '',
      confirmPassword: '',
    },
  });

  const watchedPassword = watch('password') ?? '';

  if (isAuthenticated) {
    return <Navigate to="/" replace />;
  }

  const onSubmit = async (values: RegisterFormValues) => {
    setServerError(null);
    try {
      await registerUser({
        fullName: values.fullName,
        email: values.email,
        password: values.password,
      });
      navigate('/', { replace: true });
    } catch (err) {
      if (err instanceof ApiRequestError) {
        setServerError(err.message);
      } else {
        setServerError(t('auth.register.errorFallback'));
      }
    }
  };

  const handleGoogleCredential = async (idToken: string) => {
    setServerError(null);
    setGoogleSubmitting(true);
    try {
      const result = await loginWithGoogle(idToken);
      if (result.mfaRequired && result.mfaChallengeToken) {
        setMfaChallengeToken(result.mfaChallengeToken);
        setMfaCode('');
        return;
      }
      navigate('/', { replace: true });
    } catch (err) {
      if (err instanceof ApiRequestError) {
        setServerError(err.message);
      } else {
        setServerError(t('auth.register.googleErrorFallback'));
      }
    } finally {
      setGoogleSubmitting(false);
    }
  };

  const handleVerifyMfa = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!mfaChallengeToken) return;
    const cleaned = mfaCode.replace(/\s+/g, '');
    if (!/^\d{6}$/.test(cleaned)) {
      setServerError(t('auth.mfa.codeInvalid'));
      return;
    }
    setServerError(null);
    setMfaSubmitting(true);
    try {
      await verifyTwoFactorLogin({ mfaChallengeToken, code: cleaned });
      navigate('/', { replace: true });
    } catch (err) {
      if (err instanceof ApiRequestError) {
        setServerError(err.message);
      } else {
        setServerError(t('auth.mfa.errorFallback'));
      }
    } finally {
      setMfaSubmitting(false);
    }
  };

  return (
    <div className="grid min-h-screen bg-abyss lg:grid-cols-[1.08fr_1fr]">
      <section className="flex flex-col justify-between border-b border-hairline bg-hull px-8 py-10 lg:border-r lg:border-b-0 lg:px-14 lg:py-14">
        <div>
          <div className="flex items-center justify-between gap-3">
            <div className="flex items-center gap-3">
              <svg
                width="30"
                height="30"
                viewBox="0 0 26 26"
                fill="none"
                aria-hidden="true"
              >
                <rect
                  x="1"
                  y="1"
                  width="24"
                  height="24"
                  rx="5"
                  fill="var(--color-deck)"
                  stroke="var(--color-harbor)"
                  strokeWidth="1.5"
                />
                <path
                  d="M6.5 17.5L10.5 12.5L14 15L19.5 8.5"
                  stroke="var(--color-seafoam)"
                  strokeWidth="2"
                  strokeLinecap="round"
                  strokeLinejoin="round"
                />
                <circle cx="19.5" cy="8.5" r="2" fill="var(--color-profit)" />
              </svg>
              <span className="text-lg font-semibold tracking-tight text-cream">
                Meridian Ledger
              </span>
            </div>
            <div className="lg:hidden">
              <PreferencesToggle compact />
            </div>
          </div>

          <h1 className="mt-12 max-w-md text-3xl font-semibold leading-tight tracking-tight text-cream sm:text-4xl">
            {t('auth.register.heroTitle')}
          </h1>
          <p className="mt-4 max-w-lg text-sm leading-relaxed text-mist">
            {t('auth.register.heroBody')}
          </p>
        </div>

        <p className="mt-12 border-t border-hairline pt-6 text-xs text-slate-muted">
          {t('auth.register.heroFootnote')}
        </p>
      </section>

      <section className="relative flex items-center justify-center px-6 py-10 sm:px-10">
        <div className="absolute top-6 right-6 hidden lg:block">
          <PreferencesToggle />
        </div>

        <div className="w-full max-w-sm">
          {mfaChallengeToken ? (
            <>
              <div className="inline-flex h-10 w-10 items-center justify-center rounded-[8px] border border-harbor/50 bg-harbor/15 text-seafoam">
                <ShieldCheck className="h-5 w-5" />
              </div>
              <h2 className="mt-4 text-2xl font-semibold tracking-tight text-cream">
                {t('auth.mfa.title')}
              </h2>
              <p className="mt-1.5 text-sm text-mist">{t('auth.mfa.subtitleShort')}</p>

              {serverError ? (
                <div
                  role="alert"
                  className="mt-5 flex items-start gap-2.5 rounded-[8px] border border-loss/45 bg-loss/12 px-3.5 py-3 text-sm text-cream"
                >
                  <AlertCircle className="mt-0.5 h-4 w-4 shrink-0 text-loss" />
                  <span>{serverError}</span>
                </div>
              ) : null}

              <form onSubmit={handleVerifyMfa} className="mt-6 space-y-4" noValidate>
                <div>
                  <label htmlFor="reg-mfa-code" className="block text-sm font-medium text-cream">
                    {t('auth.mfa.codeLabel')}
                  </label>
                  <input
                    id="reg-mfa-code"
                    type="text"
                    inputMode="numeric"
                    autoComplete="one-time-code"
                    maxLength={6}
                    value={mfaCode}
                    onChange={(e) => setMfaCode(e.target.value.replace(/\D/g, '').slice(0, 6))}
                    placeholder="000000"
                    className="num mt-1.5 block h-11 w-full rounded-[6px] border border-hairline-strong bg-deck px-3 text-center text-lg tracking-[0.35em] text-cream placeholder:text-slate-muted focus:border-seafoam"
                  />
                </div>
                <button
                  type="submit"
                  disabled={mfaSubmitting}
                  className="inline-flex h-10 w-full items-center justify-center rounded-[6px] bg-harbor px-4 text-sm font-semibold text-on-solid transition-all duration-150 hover:bg-harbor-bright active:scale-[0.985] disabled:opacity-60"
                >
                  {mfaSubmitting ? t('auth.mfa.verifying') : t('auth.mfa.verifyContinue')}
                </button>
                <button
                  type="button"
                  onClick={() => {
                    setMfaChallengeToken(null);
                    setMfaCode('');
                    setServerError(null);
                  }}
                  className="inline-flex h-9 w-full items-center justify-center rounded-[6px] border border-hairline-strong bg-deck px-4 text-xs font-medium text-mist hover:text-cream"
                >
                  {t('auth.mfa.backToSignUp')}
                </button>
              </form>
            </>
          ) : (
            <>
              <h2 className="text-2xl font-semibold tracking-tight text-cream">
                {t('auth.register.title')}
              </h2>
              <p className="mt-1.5 text-sm text-mist">{t('auth.register.subtitle')}</p>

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
                <div>
                  <label htmlFor="register-name" className="block text-sm font-medium text-cream">
                    {t('auth.register.fullNameLabel')}
                  </label>
                  <input
                    id="register-name"
                    type="text"
                    autoComplete="name"
                    {...register('fullName')}
                    className="mt-1.5 block h-10 w-full rounded-[6px] border border-hairline-strong bg-deck px-3 text-sm text-cream placeholder:text-slate-muted focus:border-seafoam"
                    placeholder={t('auth.register.fullNamePlaceholder')}
                  />
                  {errors.fullName ? (
                    <p className="mt-1 text-xs text-loss">{errors.fullName.message}</p>
                  ) : null}
                </div>

                <div>
                  <label htmlFor="register-email" className="block text-sm font-medium text-cream">
                    {t('auth.login.emailLabel')}
                  </label>
                  <input
                    id="register-email"
                    type="email"
                    autoComplete="email"
                    {...register('email')}
                    className="mt-1.5 block h-10 w-full rounded-[6px] border border-hairline-strong bg-deck px-3 text-sm text-cream placeholder:text-slate-muted focus:border-seafoam"
                    placeholder={t('auth.register.emailPlaceholder')}
                  />
                  {errors.email ? (
                    <p className="mt-1 text-xs text-loss">{errors.email.message}</p>
                  ) : null}
                </div>

                <div>
                  <label
                    htmlFor="register-password"
                    className="block text-sm font-medium text-cream"
                  >
                    {t('auth.login.passwordLabel')}
                  </label>
                  <div className="relative mt-1.5">
                    <input
                      id="register-password"
                      type={showPassword ? 'text' : 'password'}
                      autoComplete="new-password"
                      {...register('password')}
                      className="block h-10 w-full rounded-[6px] border border-hairline-strong bg-deck pr-10 pl-3 text-sm text-cream placeholder:text-slate-muted focus:border-seafoam"
                      placeholder={t('auth.register.passwordPlaceholder')}
                    />
                    <button
                      type="button"
                      onClick={() => setShowPassword((prev) => !prev)}
                      aria-label={
                        showPassword ? t('common.hidePassword') : t('common.showPassword')
                      }
                      className="absolute inset-y-0 right-0 flex items-center px-3 text-mist hover:text-cream"
                    >
                      {showPassword ? (
                        <EyeOff className="h-4 w-4" />
                      ) : (
                        <Eye className="h-4 w-4" />
                      )}
                    </button>
                  </div>
                  {errors.password ? (
                    <p className="mt-1 text-xs text-loss">{errors.password.message}</p>
                  ) : null}

                  <PasswordStrengthGuide password={watchedPassword} />
                </div>

                <div>
                  <label
                    htmlFor="register-confirm-password"
                    className="block text-sm font-medium text-cream"
                  >
                    {t('auth.register.confirmPasswordLabel')}
                  </label>
                  <input
                    id="register-confirm-password"
                    type={showPassword ? 'text' : 'password'}
                    autoComplete="new-password"
                    {...register('confirmPassword')}
                    className="mt-1.5 block h-10 w-full rounded-[6px] border border-hairline-strong bg-deck px-3 text-sm text-cream placeholder:text-slate-muted focus:border-seafoam"
                    placeholder={t('auth.register.confirmPasswordPlaceholder')}
                  />
                  {errors.confirmPassword ? (
                    <p className="mt-1 text-xs text-loss">{errors.confirmPassword.message}</p>
                  ) : null}
                </div>

                <button
                  type="submit"
                  disabled={isSubmitting || googleSubmitting}
                  className="mt-2 inline-flex h-10 w-full items-center justify-center rounded-[6px] bg-harbor px-4 text-sm font-semibold text-on-solid transition-all duration-150 hover:bg-harbor-bright active:scale-[0.985] disabled:cursor-not-allowed disabled:opacity-60"
                >
                  {isSubmitting
                    ? t('auth.register.submitting')
                    : t('auth.register.submit')}
                </button>
              </form>

              <div className="mt-4">
                <GoogleSignInButton
                  mode="signup"
                  disabled={isSubmitting || googleSubmitting}
                  onCredential={handleGoogleCredential}
                />
              </div>

              <p className="mt-6 text-sm text-mist">
                {t('auth.register.haveAccount')}{' '}
                <Link
                  to="/login"
                  className="font-medium text-seafoam underline-offset-4 hover:underline"
                >
                  {t('auth.register.signInLink')}
                </Link>
              </p>
            </>
          )}
        </div>
      </section>
    </div>
  );
}
