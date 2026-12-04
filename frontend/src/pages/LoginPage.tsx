import { useMemo, useState } from 'react';
import { Link, Navigate, useLocation, useNavigate } from 'react-router-dom';
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { AlertCircle, CheckCircle2, Eye, EyeOff, ShieldCheck } from 'lucide-react';
import { useAuth } from '../context/AuthContext';
import { usePreferences } from '../context/PreferencesContext';
import { GoogleSignInButton } from '../components/GoogleSignInButton';
import { PreferencesToggle } from '../components/PreferencesToggle';
import { ApiRequestError } from '../types/api';

interface LoginFormValues {
  email: string;
  password: string;
}

export function LoginPage() {
  const { isAuthenticated, login, verifyTwoFactorLogin, loginWithGoogle } = useAuth();
  const { t } = usePreferences();
  const navigate = useNavigate();
  const location = useLocation();
  const [serverError, setServerError] = useState<string | null>(null);
  const [showPassword, setShowPassword] = useState(false);
  const [googleSubmitting, setGoogleSubmitting] = useState(false);
  const [mfaChallengeToken, setMfaChallengeToken] = useState<string | null>(null);
  const [mfaCode, setMfaCode] = useState('');
  const [mfaSubmitting, setMfaSubmitting] = useState(false);

  const loginSchema = useMemo(
    () =>
      z.object({
        email: z.string().trim().pipe(z.email(t('validation.emailInvalid'))),
        password: z.string().min(1, t('validation.passwordRequired')),
      }),
    [t],
  );

  const locationState = location.state as {
    from?: string;
    resetSuccess?: boolean;
  } | null;

  const from =
    locationState?.from && locationState.from !== '/login'
      ? locationState.from
      : '/';

  const {
    register,
    handleSubmit,
    formState: { errors, isSubmitting },
  } = useForm<LoginFormValues>({
    resolver: zodResolver(loginSchema),
    defaultValues: {
      email: '',
      password: '',
    },
  });

  if (isAuthenticated) {
    return <Navigate to={from} replace />;
  }

  const onSubmit = async (values: LoginFormValues) => {
    setServerError(null);
    try {
      const result = await login(values);
      if (result.mfaRequired && result.mfaChallengeToken) {
        setMfaChallengeToken(result.mfaChallengeToken);
        setMfaCode('');
        return;
      }
      navigate(from, { replace: true });
    } catch (err) {
      if (err instanceof ApiRequestError) {
        setServerError(err.message);
      } else {
        setServerError(t('auth.login.errorFallback'));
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
      navigate(from, { replace: true });
    } catch (err) {
      if (err instanceof ApiRequestError) {
        setServerError(err.message);
      } else {
        setServerError(t('auth.login.googleErrorFallback'));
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
      navigate(from, { replace: true });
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
            {t('auth.login.heroTitle')}
          </h1>
          <p className="mt-4 max-w-lg text-sm leading-relaxed text-mist">
            {t('auth.login.heroBody')}
          </p>
        </div>

        <dl className="mt-12 grid gap-5 border-t border-hairline pt-8 sm:grid-cols-3">
          <div>
            <dt className="text-xs font-medium text-seafoam">
              {t('auth.login.feat1Title')}
            </dt>
            <dd className="mt-1 text-xs leading-relaxed text-mist">
              {t('auth.login.feat1Body')}
            </dd>
          </div>
          <div>
            <dt className="text-xs font-medium text-seafoam">
              {t('auth.login.feat2Title')}
            </dt>
            <dd className="mt-1 text-xs leading-relaxed text-mist">
              {t('auth.login.feat2Body')}
            </dd>
          </div>
          <div>
            <dt className="text-xs font-medium text-seafoam">
              {t('auth.login.feat3Title')}
            </dt>
            <dd className="mt-1 text-xs leading-relaxed text-mist">
              {t('auth.login.feat3Body')}
            </dd>
          </div>
        </dl>
      </section>

      <section className="relative flex items-center justify-center px-6 py-12 sm:px-10">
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
              <p className="mt-1.5 text-sm text-mist">{t('auth.mfa.subtitle')}</p>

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
                  <label htmlFor="login-mfa-code" className="block text-sm font-medium text-cream">
                    {t('auth.mfa.codeLabel')}
                  </label>
                  <input
                    id="login-mfa-code"
                    type="text"
                    inputMode="numeric"
                    autoComplete="one-time-code"
                    autoFocus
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
                  className="inline-flex h-10 w-full items-center justify-center rounded-[6px] bg-harbor px-4 text-sm font-semibold text-on-solid transition-all duration-150 hover:bg-harbor-bright active:scale-[0.985] disabled:cursor-not-allowed disabled:opacity-60"
                >
                  {mfaSubmitting ? t('auth.mfa.verifying') : t('auth.mfa.verifySignIn')}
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
                  {t('auth.mfa.differentAccount')}
                </button>
              </form>
            </>
          ) : (
            <>
              <h2 className="text-2xl font-semibold tracking-tight text-cream">
                {t('auth.login.title')}
              </h2>
              <p className="mt-1.5 text-sm text-mist">{t('auth.login.subtitle')}</p>

              {locationState?.resetSuccess ? (
                <div
                  role="status"
                  className="mt-5 flex items-start gap-2.5 rounded-[8px] border border-profit/45 bg-profit/12 px-3.5 py-3 text-sm text-cream"
                >
                  <CheckCircle2 className="mt-0.5 h-4 w-4 shrink-0 text-profit" />
                  <span>{t('auth.login.resetSuccess')}</span>
                </div>
              ) : null}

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
                  <label htmlFor="login-email" className="block text-sm font-medium text-cream">
                    {t('auth.login.emailLabel')}
                  </label>
                  <input
                    id="login-email"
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

                <div>
                  <div className="flex items-center justify-between">
                    <label
                      htmlFor="login-password"
                      className="block text-sm font-medium text-cream"
                    >
                      {t('auth.login.passwordLabel')}
                    </label>
                    <Link
                      to="/forgot-password"
                      className="text-xs font-medium text-seafoam underline-offset-4 hover:underline"
                    >
                      {t('auth.login.forgotLink')}
                    </Link>
                  </div>
                  <div className="relative mt-1.5">
                    <input
                      id="login-password"
                      type={showPassword ? 'text' : 'password'}
                      autoComplete="current-password"
                      {...register('password')}
                      className="block h-10 w-full rounded-[6px] border border-hairline-strong bg-deck pr-10 pl-3 text-sm text-cream placeholder:text-slate-muted focus:border-seafoam"
                      placeholder={t('auth.login.passwordPlaceholder')}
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
                </div>

                <button
                  type="submit"
                  disabled={isSubmitting || googleSubmitting}
                  className="mt-2 inline-flex h-10 w-full items-center justify-center rounded-[6px] bg-harbor px-4 text-sm font-semibold text-on-solid transition-all duration-150 hover:bg-harbor-bright active:scale-[0.985] disabled:cursor-not-allowed disabled:opacity-60"
                >
                  {isSubmitting ? t('auth.login.submitting') : t('auth.login.submit')}
                </button>
              </form>

              <div className="mt-4">
                <GoogleSignInButton
                  mode="signin"
                  disabled={isSubmitting || googleSubmitting}
                  onCredential={handleGoogleCredential}
                />
              </div>

              <p className="mt-6 text-sm text-mist">
                {t('auth.login.newHere')}{' '}
                <Link
                  to="/register"
                  className="font-medium text-seafoam underline-offset-4 hover:underline"
                >
                  {t('auth.login.createAccountLink')}
                </Link>
              </p>
            </>
          )}
        </div>
      </section>
    </div>
  );
}
