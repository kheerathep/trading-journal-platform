import type { ReactNode } from 'react';
import { AlertCircle, RefreshCw } from 'lucide-react';
import { usePreferences } from '../../context/PreferencesContext';
import { ApiRequestError } from '../../types/api';

export function LoadingState({ message }: { message?: string }) {
  const { t } = usePreferences();
  return (
    <div
      role="status"
      aria-live="polite"
      className="flex min-h-[220px] flex-col items-center justify-center gap-3 rounded-[10px] border border-hairline bg-hull px-6 py-10 text-center"
    >
      <div className="h-6 w-6 animate-spin rounded-full border-2 border-hairline-strong border-t-seafoam" />
      <p className="text-sm text-mist">{message ?? t('common.loading')}</p>
    </div>
  );
}

export function ErrorBanner({
  error,
  title,
  onRetry,
}: {
  error: unknown;
  title?: string;
  onRetry?: () => void;
}) {
  const { t } = usePreferences();
  const message =
    error instanceof ApiRequestError
      ? error.message
      : error instanceof Error
        ? error.message
        : t('common.errorUnexpected');

  return (
    <div
      role="alert"
      className="flex flex-col gap-3 rounded-[10px] border border-loss/40 bg-loss/10 px-5 py-4 sm:flex-row sm:items-center sm:justify-between"
    >
      <div className="flex items-start gap-3">
        <AlertCircle className="mt-0.5 h-5 w-5 shrink-0 text-loss" />
        <div>
          <p className="text-sm font-semibold text-cream">
            {title ?? t('common.errorDefaultTitle')}
          </p>
          <p className="mt-0.5 text-sm text-mist">{message}</p>
        </div>
      </div>
      {onRetry ? (
        <button
          type="button"
          onClick={onRetry}
          className="inline-flex shrink-0 items-center gap-1.5 rounded-[6px] border border-hairline-strong bg-deck px-3 py-1.5 text-xs font-medium text-cream transition-colors hover:bg-deck-hover"
        >
          <RefreshCw className="h-3.5 w-3.5" />
          {t('common.retry')}
        </button>
      ) : null}
    </div>
  );
}

export function EmptyState({
  title,
  description,
  action,
}: {
  title: string;
  description: string;
  action?: ReactNode;
}) {
  return (
    <div className="flex min-h-[220px] flex-col items-center justify-center rounded-[10px] border border-dashed border-hairline-strong bg-hull/60 px-6 py-12 text-center">
      <h3 className="text-base font-semibold text-cream">{title}</h3>
      <p className="mt-1.5 max-w-md text-sm leading-relaxed text-mist">{description}</p>
      {action ? <div className="mt-5">{action}</div> : null}
    </div>
  );
}

type BadgeTone = 'neutral' | 'teal' | 'profit' | 'loss' | 'amber' | 'sky';

const BADGE_CLASSES: Record<BadgeTone, string> = {
  neutral: 'border-hairline-strong bg-deck text-mist',
  teal: 'border-harbor/50 bg-harbor/15 text-seafoam',
  profit: 'border-profit/40 bg-profit/12 text-profit',
  loss: 'border-loss/45 bg-loss/15 text-loss',
  amber: 'border-amber-warn/45 bg-amber-warn/15 text-amber-warn',
  sky: 'border-cashflow/40 bg-cashflow/12 text-cashflow',
};

export function StatusBadge({
  label,
  tone = 'neutral',
}: {
  label: string;
  tone?: BadgeTone;
}) {
  return (
    <span
      className={`inline-flex items-center rounded-[4px] border px-2 py-0.5 text-xs font-medium leading-tight ${BADGE_CLASSES[tone]}`}
    >
      {label}
    </span>
  );
}
