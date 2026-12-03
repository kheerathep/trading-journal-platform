import { useEffect, useRef, useState } from 'react';
import { Info } from 'lucide-react';
import { usePreferences } from '../context/PreferencesContext';

declare global {
  interface Window {
    google?: {
      accounts?: {
        id?: {
          initialize: (options: {
            client_id: string;
            callback: (response: { credential?: string }) => void;
          }) => void;
          renderButton: (
            parent: HTMLElement,
            options: {
              theme?: 'outline' | 'filled_blue' | 'filled_black';
              size?: 'large' | 'medium' | 'small';
              width?: number;
              text?: 'signin_with' | 'signup_with' | 'continue_with';
              shape?: 'rectangular' | 'pill';
              locale?: string;
            },
          ) => void;
        };
      };
    };
  }
}

const GOOGLE_CLIENT_ID = (
  import.meta.env.VITE_GOOGLE_CLIENT_ID as string | undefined
)?.trim();

interface GoogleSignInButtonProps {
  mode: 'signin' | 'signup';
  disabled?: boolean;
  onCredential: (idToken: string) => Promise<void>;
}

export function GoogleSignInButton({
  mode,
  disabled = false,
  onCredential,
}: GoogleSignInButtonProps) {
  const { theme, language, t } = usePreferences();
  const buttonContainerRef = useRef<HTMLDivElement | null>(null);
  const callbackRef = useRef(onCredential);
  callbackRef.current = onCredential;

  const [scriptFailed, setScriptFailed] = useState(false);
  const [showSetupHint, setShowSetupHint] = useState(false);

  useEffect(() => {
    if (!GOOGLE_CLIENT_ID || !buttonContainerRef.current) {
      return;
    }

    let cancelled = false;
    const renderGoogleButton = () => {
      if (cancelled || !buttonContainerRef.current || !window.google?.accounts?.id) {
        return;
      }
      buttonContainerRef.current.innerHTML = '';
      window.google.accounts.id.initialize({
        client_id: GOOGLE_CLIENT_ID,
        callback: (response) => {
          if (response.credential) {
            void callbackRef.current(response.credential);
          }
        },
      });
      const containerWidth =
        buttonContainerRef.current.parentElement?.clientWidth ?? 384;
      const responsiveWidth = Math.max(220, Math.min(384, Math.floor(containerWidth)));

      window.google.accounts.id.renderButton(buttonContainerRef.current, {
        theme: theme === 'dark' ? 'filled_black' : 'outline',
        size: 'large',
        width: responsiveWidth,
        text: mode === 'signup' ? 'signup_with' : 'continue_with',
        shape: 'rectangular',
        locale: language === 'th' ? 'th' : 'en',
      });
    };

    if (window.google?.accounts?.id) {
      renderGoogleButton();
      return;
    }

    const existingScript = document.querySelector<HTMLScriptElement>(
      'script[src="https://accounts.google.com/gsi/client"]',
    );
    if (existingScript) {
      existingScript.addEventListener('load', renderGoogleButton);
      return () => {
        cancelled = true;
        existingScript.removeEventListener('load', renderGoogleButton);
      };
    }

    const script = document.createElement('script');
    script.src = 'https://accounts.google.com/gsi/client';
    script.async = true;
    script.defer = true;
    script.onload = renderGoogleButton;
    script.onerror = () => {
      if (!cancelled) setScriptFailed(true);
    };
    document.head.appendChild(script);

    return () => {
      cancelled = true;
    };
  }, [mode, theme, language]);

  return (
    <div className="space-y-2.5">
      <div className="relative flex items-center py-1">
        <div className="flex-grow border-t border-hairline" />
        <span className="mx-3 shrink-0 text-xs text-slate-muted">{t('common.or')}</span>
        <div className="flex-grow border-t border-hairline" />
      </div>

      {GOOGLE_CLIENT_ID && !scriptFailed ? (
        <div
          className={`flex justify-center overflow-hidden rounded-[6px] ${
            disabled ? 'pointer-events-none opacity-60' : ''
          }`}
        >
          <div ref={buttonContainerRef} className="min-h-[40px]" />
        </div>
      ) : (
        <div className="space-y-2">
          <button
            type="button"
            disabled={disabled}
            onClick={() => setShowSetupHint((prev) => !prev)}
            className="inline-flex h-10 w-full items-center justify-center gap-2.5 rounded-[6px] border border-hairline-strong bg-deck px-4 text-sm font-medium text-cream transition-colors hover:bg-deck-hover disabled:opacity-60"
          >
            <svg width="18" height="18" viewBox="0 0 24 24" aria-hidden="true">
              <path
                fill="#4285F4"
                d="M23.49 12.27c0-.79-.07-1.54-.2-2.27H12v4.51h6.47a5.54 5.54 0 0 1-2.4 3.63v3h3.88c2.27-2.09 3.54-5.17 3.54-8.87Z"
              />
              <path
                fill="#34A853"
                d="M12 24c3.24 0 5.95-1.08 7.93-2.91l-3.88-3c-1.08.72-2.45 1.16-4.05 1.16-3.12 0-5.77-2.11-6.72-4.96H1.29v3.11A12 12 0 0 0 12 24Z"
              />
              <path
                fill="#FBBC05"
                d="M5.28 14.29A7.21 7.21 0 0 1 4.9 12c0-.79.14-1.56.38-2.29V6.6H1.29A12 12 0 0 0 0 12c0 1.94.46 3.77 1.29 5.4l3.99-3.11Z"
              />
              <path
                fill="#EA4335"
                d="M12 4.75c1.77 0 3.35.61 4.6 1.8l3.42-3.42C17.95 1.19 15.24 0 12 0A12 12 0 0 0 1.29 6.6l3.99 3.11c.95-2.85 3.6-4.96 6.72-4.96Z"
              />
            </svg>
            <span>
              {mode === 'signup' ? t('google.signUp') : t('google.continue')}
            </span>
          </button>

          {showSetupHint ? (
            <div className="flex items-start gap-2 rounded-[8px] border border-harbor/45 bg-harbor/12 px-3 py-2.5 text-xs leading-relaxed text-mist">
              <Info className="mt-0.5 h-3.5 w-3.5 shrink-0 text-seafoam" />
              <p>
                {scriptFailed ? t('google.scriptFailed') : t('google.setupHint')}
              </p>
            </div>
          ) : null}
        </div>
      )}
    </div>
  );
}
