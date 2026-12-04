import { useEffect, useMemo, useRef, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { AlertTriangle, ArrowLeft, CheckCircle2, RefreshCw } from 'lucide-react';
import { useAccount } from '../context/AccountContext';
import { usePreferences } from '../context/PreferencesContext';
import { useToast } from '../context/ToastContext';
import { apiClient } from '../lib/apiClient';
import {
  formatDecimalString,
  formatMoney,
  formatPriceString,
  formatUtcTimestamp,
  pnlColorClass,
} from '../lib/formatters';
import {
  EmptyState,
  ErrorBanner,
  LoadingState,
  StatusBadge,
} from '../components/ui/States';
import { ApiRequestError } from '../types/api';

interface JournalFormValues {
  strategyTag: string;
  mistakeTags: string;
  journalNotes: string;
}

export function TradeDetailPage() {
  const { tradeId } = useParams<{ tradeId: string }>();
  const queryClient = useQueryClient();
  const { accounts } = useAccount();
  const { t, intlLocale } = usePreferences();
  const { showToast } = useToast();

  const [saveMessage, setSaveMessage] = useState<string | null>(null);
  const [conflictError, setConflictError] = useState<string | null>(null);
  const [saveError, setSaveError] = useState<string | null>(null);
  const [isReloadingConflict, setIsReloadingConflict] = useState(false);

  const hydratedTradeIdRef = useRef<string | null>(null);

  const journalSchema = useMemo(
    () =>
      z.object({
        strategyTag: z.string().trim().max(100, t('tradeDetail.strategyMax')),
        mistakeTags: z.string().trim().max(500, t('tradeDetail.mistakesMax')),
        journalNotes: z.string().max(10000, t('tradeDetail.notesMax')),
      }),
    [t],
  );

  const tradeQuery = useQuery({
    queryKey: ['trade-detail', tradeId],
    queryFn: () => apiClient.trades.getDetail(tradeId!),
    enabled: Boolean(tradeId),
  });

  const trade = tradeQuery.data;

  const {
    register,
    handleSubmit,
    reset,
    formState: { errors, isDirty, isSubmitting },
  } = useForm<JournalFormValues>({
    resolver: zodResolver(journalSchema),
    defaultValues: {
      strategyTag: '',
      mistakeTags: '',
      journalNotes: '',
    },
  });

  useEffect(() => {
    if (!trade) return;
    if (hydratedTradeIdRef.current !== trade.id) {
      hydratedTradeIdRef.current = trade.id;
      setSaveMessage(null);
      setConflictError(null);
      setSaveError(null);
      reset({
        strategyTag: trade.strategyTag ?? '',
        mistakeTags: trade.mistakeTags ?? '',
        journalNotes: trade.journalNotes ?? '',
      });
    }
  }, [trade, reset]);

  const updateJournalMutation = useMutation({
    mutationFn: (payload: {
      tradeId: string;
      version: string;
      values: JournalFormValues;
    }) =>
      apiClient.trades.updateJournal(payload.tradeId, {
        version: payload.version,
        strategyTag: payload.values.strategyTag,
        mistakeTags: payload.values.mistakeTags,
        journalNotes: payload.values.journalNotes.trim()
          ? payload.values.journalNotes
          : '',
      }),
    onSuccess: (updated, variables) => {
      if (variables.tradeId !== tradeId) return;
      setConflictError(null);
      setSaveError(null);
      setSaveMessage(t('tradeDetail.savedNotice'));
      showToast(t('tradeDetail.savedNotice'), 'success');
      queryClient.setQueryData(['trade-detail', tradeId], updated);
      reset({
        strategyTag: updated.strategyTag ?? '',
        mistakeTags: updated.mistakeTags ?? '',
        journalNotes: updated.journalNotes ?? '',
      });
      void queryClient.invalidateQueries({ queryKey: ['trades'] });
      void queryClient.invalidateQueries({ queryKey: ['trades-recent'] });
    },
    onError: (err) => {
      setSaveMessage(null);
      if (err instanceof ApiRequestError && err.status === 409) {
        setConflictError(t('tradeDetail.conflictError'));
        setSaveError(null);
      } else {
        setConflictError(null);
        setSaveError(
          err instanceof ApiRequestError
            ? err.message
            : t('tradeDetail.saveErrorFallback'),
        );
      }
    },
  });

  const handleRefreshVersionKeepDraft = async () => {
    setIsReloadingConflict(true);
    try {
      const result = await tradeQuery.refetch();
      if (result.error) {
        setSaveError(
          result.error instanceof ApiRequestError
            ? result.error.message
            : t('tradeDetail.reloadVersionError'),
        );
        return;
      }
      if (result.data) {
        setConflictError(null);
        setSaveMessage(
          t('tradeDetail.refreshedVersionNotice', { version: result.data.version }),
        );
      }
    } finally {
      setIsReloadingConflict(false);
    }
  };

  const handleDiscardAndReload = async () => {
    setIsReloadingConflict(true);
    try {
      const result = await tradeQuery.refetch();
      if (result.error) {
        setSaveError(
          result.error instanceof ApiRequestError
            ? result.error.message
            : t('tradeDetail.reloadCopyError'),
        );
        return;
      }
      if (result.data) {
        setConflictError(null);
        setSaveMessage(t('tradeDetail.reloadedNotice'));
        reset({
          strategyTag: result.data.strategyTag ?? '',
          mistakeTags: result.data.mistakeTags ?? '',
          journalNotes: result.data.journalNotes ?? '',
        });
      }
    } finally {
      setIsReloadingConflict(false);
    }
  };

  if (tradeQuery.isLoading) {
    return <LoadingState message={t('tradeDetail.loading')} />;
  }

  if (tradeQuery.isError) {
    return (
      <div className="space-y-4">
        <Link
          to="/trades"
          className="inline-flex items-center gap-1.5 text-xs font-medium text-seafoam hover:underline"
        >
          <ArrowLeft className="h-3.5 w-3.5" />
          {t('tradeDetail.back')}
        </Link>
        <ErrorBanner
          error={tradeQuery.error}
          title={t('tradeDetail.errorTitle')}
          onRetry={() => void tradeQuery.refetch()}
        />
      </div>
    );
  }

  if (!trade) {
    return (
      <EmptyState
        title={t('tradeDetail.notFoundTitle')}
        description={t('tradeDetail.notFoundDesc')}
        action={
          <Link
            to="/trades"
            className="inline-flex h-9 items-center rounded-[6px] border border-hairline-strong bg-deck px-4 text-sm font-medium text-cream hover:bg-deck-hover"
          >
            {t('tradeDetail.returnHistory')}
          </Link>
        }
      />
    );
  }

  const owningAccount = accounts.find((a) => a.id === trade.tradingAccountId);
  const currency = owningAccount?.currency ?? 'USD';
  const timeZone = owningAccount?.timezone ?? 'UTC';

  const onSubmit = async (values: JournalFormValues) => {
    setSaveMessage(null);
    await updateJournalMutation.mutateAsync({
      tradeId: trade.id,
      version: trade.version,
      values,
    });
  };

  return (
    <div className="space-y-6">
      <div>
        <Link
          to="/trades"
          className="inline-flex items-center gap-1.5 text-xs font-medium text-seafoam underline-offset-4 hover:underline"
        >
          <ArrowLeft className="h-3.5 w-3.5" />
          {t('tradeDetail.back')}
        </Link>

        <div className="mt-3 flex flex-col gap-3 sm:flex-row sm:items-end sm:justify-between">
          <div>
            <div className="flex flex-wrap items-center gap-2.5">
              <h1 className="text-2xl font-semibold tracking-tight text-cream">
                {trade.symbol}
              </h1>
              <StatusBadge
                label={trade.direction === 'LONG' ? t('common.long') : t('common.short')}
                tone={trade.direction === 'LONG' ? 'teal' : 'neutral'}
              />
              <StatusBadge
                label={
                  trade.status === 'CLOSED'
                    ? t('common.closed')
                    : trade.status === 'OPEN'
                      ? t('common.open')
                      : trade.status === 'PARTIALLY_CLOSED'
                        ? t('common.partiallyClosed')
                        : t('common.incomplete')
                }
                tone={
                  trade.status === 'CLOSED'
                    ? 'neutral'
                    : trade.status === 'INCOMPLETE'
                      ? 'amber'
                      : 'sky'
                }
              />
            </div>
            <p className="mt-1 text-xs text-mist">
              {owningAccount?.accountName ?? t('tradeDetail.fallbackAccount')}
              {trade.mt5PositionId ? (
                <>
                  {` — ${t('tradeDetail.positionPrefix')} `}
                  <span className="num text-cream">#{trade.mt5PositionId}</span>
                  {trade.legNo > 1 ? ` ${t('trades.legLabel', { n: trade.legNo })}` : ''}
                </>
              ) : null}
            </p>
          </div>

          <div className="text-left sm:text-right">
            <span className="block text-xs text-slate-muted">
              {t('tradeDetail.realizedNetPnl')}
            </span>
            <span
              className={`num text-3xl font-semibold tracking-tight ${pnlColorClass(trade.realizedNetPnl)}`}
            >
              {formatMoney(trade.realizedNetPnl, currency, { signed: true })}
            </span>
          </div>
        </div>
      </div>

      {/* Asymmetric Split: Execution Truth + 3-Field Journal Form */}
      <div className="grid gap-6 xl:grid-cols-[1.55fr_1fr]">
        {/* Left: Position Ledger & Deal Allocations */}
        <div className="space-y-6">
          <section className="surface-card overflow-hidden">
            <div className="border-b border-hairline px-5 py-3.5">
              <h2 className="text-sm font-semibold text-cream">
                {t('tradeDetail.positionSummary')}
              </h2>
            </div>

            <dl className="grid grid-cols-2 divide-y divide-hairline sm:grid-cols-4 sm:divide-x sm:divide-y-0">
              <div className="px-5 py-3.5">
                <dt className="text-xs text-slate-muted">
                  {t('tradeDetail.avgEntryExit')}
                </dt>
                <dd className="num mt-1 text-sm font-medium text-cream">
                  {formatPriceString(trade.avgEntryPrice)}
                </dd>
                <dd className="num text-xs text-mist">
                  {formatPriceString(trade.avgExitPrice)}
                </dd>
              </div>
              <div className="px-5 py-3.5">
                <dt className="text-xs text-slate-muted">
                  {t('tradeDetail.volumeLots')}
                </dt>
                <dd className="num mt-1 text-sm font-medium text-cream">
                  {t('tradeDetail.openedLots', {
                    value: formatDecimalString(trade.openedVolume, 2),
                  })}
                </dd>
                <dd className="num text-xs text-mist">
                  {t('tradeDetail.closedOpenLots', {
                    closed: formatDecimalString(trade.closedVolume, 2),
                    open: formatDecimalString(trade.remainingVolume, 2),
                  })}
                </dd>
              </div>
              <div className="px-5 py-3.5">
                <dt className="text-xs text-slate-muted">
                  {t('tradeDetail.grossCosts')}
                </dt>
                <dd className="num mt-1 text-sm font-medium text-cream">
                  {formatMoney(trade.realizedGrossPnl, currency, { signed: true })}
                </dd>
                <dd className="num text-xs text-mist">
                  {t('tradeDetail.commSwap', {
                    comm: formatMoney(trade.commissionTotal, currency),
                    swap: formatMoney(trade.swapTotal, currency),
                  })}
                </dd>
              </div>
              <div className="px-5 py-3.5">
                <dt className="text-xs text-slate-muted">
                  {t('tradeDetail.window', { tz: timeZone })}
                </dt>
                <dd className="num mt-1 text-xs text-cream">
                  {formatUtcTimestamp(trade.openedAtUtc, timeZone, intlLocale)}
                </dd>
                <dd className="num mt-0.5 text-xs text-mist">
                  {formatUtcTimestamp(trade.closedAtUtc, timeZone, intlLocale)}
                </dd>
              </div>
            </dl>
          </section>

          <section className="surface-card overflow-hidden">
            <div className="flex items-center justify-between border-b border-hairline px-5 py-3.5">
              <h2 className="text-sm font-semibold text-cream">
                {t('tradeDetail.dealAllocations', { count: trade.deals.length })}
              </h2>
              <span className="text-xs text-slate-muted">
                {t('tradeDetail.rawLedger')}
              </span>
            </div>

            {trade.deals.length === 0 ? (
              <div className="px-5 py-8 text-center text-xs text-mist">
                {t('tradeDetail.noDeals')}
              </div>
            ) : (
              <div className="overflow-x-auto">
                <table className="w-full border-collapse text-left text-xs">
                  <thead>
                    <tr className="border-b border-hairline bg-deck/70 font-medium text-slate-muted">
                      <th className="px-4 py-2.5">{t('tradeDetail.colTicket')}</th>
                      <th className="px-3 py-2.5">{t('tradeDetail.colRoleEntry')}</th>
                      <th className="px-3 py-2.5">
                        {t('tradeDetail.colTime', { tz: timeZone })}
                      </th>
                      <th className="px-3 py-2.5 text-right">
                        {t('dashboard.colVolume')}
                      </th>
                      <th className="px-3 py-2.5 text-right">
                        {t('tradeDetail.colPrice')}
                      </th>
                      <th className="px-3 py-2.5 text-right">
                        {t('tradeDetail.colProfit')}
                      </th>
                      <th className="px-4 py-2.5 text-right">
                        {t('tradeDetail.colCommSwap')}
                      </th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-hairline">
                    {trade.deals.map((deal) => (
                      <tr key={deal.id} className="hover:bg-deck/40">
                        <td className="px-4 py-2.5">
                          <span className="num font-medium text-cream">
                            #{deal.externalDealTicket}
                          </span>
                          {deal.comment ? (
                            <span className="block max-w-[160px] truncate text-[11px] text-slate-muted">
                              {deal.comment}
                            </span>
                          ) : null}
                        </td>
                        <td className="whitespace-nowrap px-3 py-2.5">
                          <div className="flex items-center gap-1.5">
                            <StatusBadge
                              label={
                                deal.role === 'ENTRY'
                                  ? t('tradeDetail.roleEntry')
                                  : t('tradeDetail.roleExit')
                              }
                              tone={deal.role === 'ENTRY' ? 'teal' : 'neutral'}
                            />
                            <span className="num whitespace-nowrap text-[11px] text-slate-muted">
                              {deal.dealType} / {deal.entryType}
                            </span>
                          </div>
                        </td>
                        <td className="num whitespace-nowrap px-3 py-2.5 text-mist">
                          {formatUtcTimestamp(deal.dealTimeUtc, timeZone, intlLocale)}
                        </td>
                        <td className="num whitespace-nowrap px-3 py-2.5 text-right text-cream">
                          {formatDecimalString(deal.volume, 2)}
                        </td>
                        <td className="num whitespace-nowrap px-3 py-2.5 text-right text-mist">
                          {formatPriceString(deal.price)}
                        </td>
                        <td
                          className={`num whitespace-nowrap px-3 py-2.5 text-right font-medium ${pnlColorClass(deal.profit)}`}
                        >
                          {formatMoney(deal.profit, currency, { signed: true })}
                        </td>
                        <td className="num whitespace-nowrap px-4 py-2.5 text-right text-mist">
                          {formatMoney(deal.commission, currency)} /{' '}
                          {formatMoney(deal.swap, currency)}
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
          </section>
        </div>

        {/* Right: 3-Field Trade Journal Review Form */}
        <aside className="surface-card h-fit p-5 xl:sticky xl:top-20">
          <div className="flex items-center justify-between border-b border-hairline pb-3.5">
            <div>
              <h2 className="text-base font-semibold text-cream">
                {t('tradeDetail.journalTitle')}
              </h2>
              <p className="mt-0.5 text-xs text-mist">
                {t('tradeDetail.journalSubtitle')}
              </p>
            </div>
            <span className="num text-[11px] text-slate-muted">v{trade.version}</span>
          </div>

          {conflictError ? (
            <div
              role="alert"
              className="mt-4 space-y-3 rounded-[8px] border border-amber-warn/50 bg-amber-warn/12 p-3.5 text-xs text-cream"
            >
              <div className="flex items-start gap-2">
                <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0 text-amber-warn" />
                <p>{conflictError}</p>
              </div>
              <div className="flex flex-wrap gap-2">
                {isDirty ? (
                  <>
                    <button
                      type="button"
                      disabled={isReloadingConflict}
                      onClick={() => void handleRefreshVersionKeepDraft()}
                      className="inline-flex h-8 items-center gap-1.5 rounded-[6px] bg-harbor px-3 text-xs font-semibold text-on-solid hover:bg-harbor-bright disabled:opacity-60"
                    >
                      <RefreshCw
                        className={`h-3.5 w-3.5 ${isReloadingConflict ? 'animate-spin' : ''}`}
                      />
                      {t('tradeDetail.keepDraftBtn')}
                    </button>
                    <button
                      type="button"
                      disabled={isReloadingConflict}
                      onClick={() => void handleDiscardAndReload()}
                      className="inline-flex h-8 items-center gap-1.5 rounded-[6px] border border-loss/40 bg-loss/10 px-3 text-xs font-medium text-loss hover:bg-loss/20 disabled:opacity-60"
                    >
                      {t('tradeDetail.discardBtn')}
                    </button>
                  </>
                ) : (
                  <button
                    type="button"
                    disabled={isReloadingConflict}
                    onClick={() => void handleDiscardAndReload()}
                    className="inline-flex h-8 items-center gap-1.5 rounded-[6px] border border-hairline-strong bg-deck px-3 text-xs font-medium text-cream hover:bg-deck-hover disabled:opacity-60"
                  >
                    <RefreshCw
                      className={`h-3.5 w-3.5 ${isReloadingConflict ? 'animate-spin' : ''}`}
                    />
                    {t('tradeDetail.reloadLatestBtn')}
                  </button>
                )}
              </div>
            </div>
          ) : null}

          {saveError ? (
            <div className="mt-4">
              <ErrorBanner
                error={new Error(saveError)}
                title={t('tradeDetail.saveErrorTitle')}
              />
            </div>
          ) : null}

          {saveMessage ? (
            <div
              role="status"
              className="mt-4 flex items-center gap-2 rounded-[8px] border border-profit/40 bg-profit/12 px-3.5 py-2.5 text-xs text-profit"
            >
              <CheckCircle2 className="h-4 w-4 shrink-0" />
              <span>{saveMessage}</span>
            </div>
          ) : null}

          <form onSubmit={handleSubmit(onSubmit)} className="mt-4 space-y-4" noValidate>
            <div>
              <label
                htmlFor="journal-strategy"
                className="block text-xs font-medium text-cream"
              >
                {t('tradeDetail.strategyLabel')}
              </label>
              <input
                id="journal-strategy"
                type="text"
                {...register('strategyTag')}
                placeholder={t('tradeDetail.strategyPlaceholder')}
                className="mt-1.5 h-9 w-full rounded-[6px] border border-hairline-strong bg-deck px-3 text-sm text-cream placeholder:text-slate-muted focus:border-seafoam"
              />
              {errors.strategyTag ? (
                <p className="mt-1 text-xs text-loss">{errors.strategyTag.message}</p>
              ) : null}
            </div>

            <div>
              <label
                htmlFor="journal-mistakes"
                className="block text-xs font-medium text-cream"
              >
                {t('tradeDetail.mistakesLabel')}
              </label>
              <input
                id="journal-mistakes"
                type="text"
                {...register('mistakeTags')}
                placeholder={t('tradeDetail.mistakesPlaceholder')}
                className="mt-1.5 h-9 w-full rounded-[6px] border border-hairline-strong bg-deck px-3 text-sm text-cream placeholder:text-slate-muted focus:border-seafoam"
              />
              {errors.mistakeTags ? (
                <p className="mt-1 text-xs text-loss">{errors.mistakeTags.message}</p>
              ) : null}
            </div>

            <div>
              <label
                htmlFor="journal-notes"
                className="block text-xs font-medium text-cream"
              >
                {t('tradeDetail.notesLabel')}
              </label>
              <textarea
                id="journal-notes"
                rows={7}
                {...register('journalNotes')}
                placeholder={t('tradeDetail.notesPlaceholder')}
                className="mt-1.5 block w-full max-w-[75ch] rounded-[6px] border border-hairline-strong bg-deck px-3 py-2.5 text-sm leading-relaxed text-cream placeholder:text-slate-muted focus:border-seafoam"
              />
              {errors.journalNotes ? (
                <p className="mt-1 text-xs text-loss">{errors.journalNotes.message}</p>
              ) : null}
            </div>

            <div className="flex items-center justify-between pt-2">
              <span className="text-xs text-slate-muted">
                {isDirty ? t('tradeDetail.unsaved') : t('tradeDetail.synced')}
              </span>
              <button
                type="submit"
                disabled={isSubmitting || updateJournalMutation.isPending}
                className="inline-flex h-9 items-center rounded-[6px] bg-harbor px-4 text-xs font-semibold text-on-solid transition-colors hover:bg-harbor-bright disabled:cursor-not-allowed disabled:opacity-60"
              >
                {updateJournalMutation.isPending
                  ? t('common.saving')
                  : t('tradeDetail.saveBtn')}
              </button>
            </div>
          </form>
        </aside>
      </div>
    </div>
  );
}
