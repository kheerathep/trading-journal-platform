import {
  createContext,
  useCallback,
  useContext,
  useMemo,
  useRef,
  useState,
  type ReactNode,
} from 'react';
import { AlertCircle, CheckCircle2, Info, X } from 'lucide-react';
import { usePreferences } from './PreferencesContext';

export type ToastTone = 'success' | 'error' | 'info';

interface ToastItem {
  id: number;
  message: string;
  tone: ToastTone;
}

interface ToastContextValue {
  showToast: (message: string, tone?: ToastTone) => void;
}

const ToastContext = createContext<ToastContextValue | null>(null);

const TOAST_TTL_MS = 3800;

export function ToastProvider({ children }: { children: ReactNode }) {
  const { t } = usePreferences();
  const [toasts, setToasts] = useState<ToastItem[]>([]);
  const nextIdRef = useRef(1);

  const dismiss = useCallback((id: number) => {
    setToasts((prev) => prev.filter((item) => item.id !== id));
  }, []);

  const showToast = useCallback(
    (message: string, tone: ToastTone = 'success') => {
      const id = nextIdRef.current++;
      setToasts((prev) => [...prev.slice(-3), { id, message, tone }]);
      window.setTimeout(() => {
        dismiss(id);
      }, TOAST_TTL_MS);
    },
    [dismiss],
  );

  const value = useMemo<ToastContextValue>(() => ({ showToast }), [showToast]);

  return (
    <ToastContext.Provider value={value}>
      {children}

      {/* Floating non-layout-shifting toast region */}
      <div
        aria-live="polite"
        aria-atomic="false"
        className="pointer-events-none fixed right-4 bottom-4 z-50 flex w-[calc(100vw-2rem)] max-w-sm flex-col gap-2 sm:right-6 sm:bottom-6"
      >
        {toasts.map((item) => {
          const borderTone =
            item.tone === 'error'
              ? 'border-loss/50'
              : item.tone === 'info'
                ? 'border-harbor/55'
                : 'border-profit/45';

          return (
            <div
              key={item.id}
              role={item.tone === 'error' ? 'alert' : 'status'}
              className={`animate-toast-in pointer-events-auto flex items-start gap-2.5 rounded-[8px] border bg-hull/96 px-3.5 py-3 text-xs text-cream shadow-xl backdrop-blur-sm ${borderTone}`}
            >
              {item.tone === 'error' ? (
                <AlertCircle className="mt-0.5 h-4 w-4 shrink-0 text-loss" />
              ) : item.tone === 'info' ? (
                <Info className="mt-0.5 h-4 w-4 shrink-0 text-seafoam" />
              ) : (
                <CheckCircle2 className="mt-0.5 h-4 w-4 shrink-0 text-profit" />
              )}
              <span className="min-w-0 flex-1 leading-relaxed">{item.message}</span>
              <button
                type="button"
                onClick={() => dismiss(item.id)}
                aria-label={t('common.dismissNotification')}
                className="rounded p-0.5 text-slate-muted transition-colors hover:bg-deck hover:text-cream"
              >
                <X className="h-3.5 w-3.5" />
              </button>
            </div>
          );
        })}
      </div>
    </ToastContext.Provider>
  );
}

// eslint-disable-next-line react-refresh/only-export-components
export function useToast(): ToastContextValue {
  const ctx = useContext(ToastContext);
  if (!ctx) {
    throw new Error('useToast must be used inside ToastProvider');
  }
  return ctx;
}
