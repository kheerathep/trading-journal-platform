import { useEffect, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { ChevronLeft, ChevronRight, RefreshCw } from 'lucide-react';
import { useAccount } from '../context/AccountContext';
import { usePreferences } from '../context/PreferencesContext';
import { apiClient } from '../lib/apiClient';
import {
  formatDecimalString,
  formatMoney,
  formatPriceString,
  formatUtcTimestamp,
  pnlColorClass,
  toUtcDayEndIso,
  toUtcDayStartIso,
} from '../lib/formatters';
import {
  EmptyState,
  ErrorBanner,
  LoadingState,
  StatusBadge,
} from '../components/ui/States';
import { ApiRequestError } from '../types/api';
import type { TradeDirection, TradeStatus } from '../types/trade';

const PAGE_SIZE = 20;

export function TradesPage() {
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const { t, intlLocale } = usePreferences();
  const {
    selectedAccount,
    selectedAccountId,
    isLoading: accountsLoading,
    isError: accountsError,
    error: accountsErrorObj,
    refetch: refetchAccounts,
  } = useAccount();

  const [symbolFilter, setSymbolFilter] = useState('');
  const [debouncedSymbol, setDebouncedSymbol] = useState('');
  const [statusFilter, setStatusFilter] = useState<TradeStatus | ''>('');
  const [directionFilter, setDirectionFilter] = useState<TradeDirection | ''>('');
  const [fromDate, setFromDate] = useState('');
  const [toDate, setToDate] = useState('');
  const [page, setPage] = useState(0);
  const [recomputeNotice, setRecomputeNotice] = useState<string | null>(null);
  const [recomputeError, setRecomputeError] = useState<string | null>(null);

  useEffect(() => {
    setPage(0);
    setRecomputeNotice(null);
    setRecomputeError(null);
  }, [selectedAccountId]);

  useEffect(() => {
    const timer = window.setTimeout(() => {
      setDebouncedSymbol(symbolFilter.trim().toUpperCase());
    }, 250);
    return () => window.clearTimeout(timer);
  }, [symbolFilter]);

  const fromIso = toUtcDayStartIso(fromDate);
  const toIso = toUtcDayEndIso(toDate);

  const tradesQuery = useQuery({
    queryKey: [
      'trades',
      selectedAccountId,
      debouncedSymbol,
      statusFilter,
      directionFilter,
      fromIso,
      toIso,
      page,
    ],
    queryFn: () =>
      apiClient.trades.list({
        accountId: selectedAccountId!,
        symbol: debouncedSymbol || undefined,
        status: statusFilter || undefined,
        direction: directionFilter || undefined,
        from: fromIso,
        to: toIso,
        page,
        size: PAGE_SIZE,
      }),
    enabled: Boolean(selectedAccountId),
    refetchInterval: 30_000,
  });

  const recomputeMutation = useMutation({
    mutationFn: (accountId: string) => apiClient.trades.recompute(accountId),
    onSuccess: (res, accountId) => {
      if (accountId === selectedAccountId) {
        setRecomputeError(null);
        setRecomputeNotice(
          t('trades.recomputeNotice', {
            positions: res.positionsRecomputed,
            trades: res.totalTrades,
          }),
        );
      }
      void queryClient.invalidateQueries({ queryKey: ['trades'] });
      void queryClient.invalidateQueries({ queryKey: ['trades-recent'] });
      void queryClient.invalidateQueries({ queryKey: ['analytics-summary'] });
      void queryClient.invalidateQueries({ queryKey: ['analytics-equity'] });
      void queryClient.invalidateQueries({ queryKey: ['risk-alerts'] });
    },
    onError: (err, accountId) => {
      if (accountId !== selectedAccountId) return;
      setRecomputeNotice(null);
      setRecomputeError(
        err instanceof ApiRequestError ? err.message : t('trades.recomputeError'),
      );
    },
  });

  if (accountsLoading) {
    return <LoadingState message={t('common.loadingAccounts')} />;
  }

  if (accountsError) {
    return (
      <ErrorBanner
        error={accountsErrorObj}
        title={t('common.couldNotLoadAccounts')}
        onRetry={refetchAccounts}
      />
    );
  }

  if (!selectedAccount || !selectedAccountId) {
    return (
      <EmptyState
        title={t('common.noAccountTitle')}
        description={t('trades.emptyAccountDesc')}
        action={
          <Link
            to="/connections"
            className="inline-flex h-9 items-center rounded-[6px] bg-harbor px-4 text-sm font-semibold text-on-solid transition-colors hover:bg-harbor-bright"
          >
            {t('common.openConnections')}
          </Link>
        }
      />
    );
  }

  const currency = selectedAccount.currency || 'USD';
  const timeZone = selectedAccount.timezone || 'UTC';
  const data = tradesQuery.data;
  const trades = data?.content ?? [];
  const hasFilters = Boolean(
    symbolFilter.trim() || statusFilter || directionFilter || fromDate || toDate,
  );

  const clearFilters = () => {
    setSymbolFilter('');
    setDebouncedSymbol('');
    setStatusFilter('');
    setDirectionFilter('');
    setFromDate('');
    setToDate('');
    setPage(0);
  };

  return (
    <div className="space-y-5">
      {/* Page Header */}
      <div className="flex flex-col gap-4 sm:flex-row sm:items-end sm:justify-between">
        <div>
          <h1 className="text-2xl font-semibold tracking-tight text-cream">
            {t('trades.title')}
          </h1>
          <p className="mt-1 text-sm text-mist">
            {t('trades.subtitle', { account: selectedAccount.accountName })}
          </p>
        </div>

        <button
          type="button"
          onClick={() => recomputeMutation.mutate(selectedAccountId)}
          disabled={recomputeMutation.isPending}
          className="inline-flex h-9 shrink-0 items-center gap-2 rounded-[6px] border border-hairline-strong bg-deck px-3.5 text-xs font-medium text-cream transition-colors hover:bg-deck-hover disabled:opacity-60"
        >
          <RefreshCw
            className={`h-3.5 w-3.5 ${recomputeMutation.isPending ? 'animate-spin' : ''}`}
          />
          {recomputeMutation.isPending
            ? t('trades.recomputing')
            : t('trades.recompute')}
        </button>
      </div>

      {recomputeNotice ? (
        <div
          role="status"
          className="rounded-[8px] border border-harbor/45 bg-harbor/15 px-4 py-2.5 text-xs text-seafoam"
        >
          {recomputeNotice}
        </div>
      ) : null}

      {recomputeError ? (
        <ErrorBanner
          error={new Error(recomputeError)}
          title={t('trades.recomputeFailed')}
        />
      ) : null}

      {/* Filter Bar */}
      <section className="rounded-[10px] border border-hairline bg-hull p-4">
        <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-6">
          <div>
            <label htmlFor="filter-symbol" className="block text-xs text-slate-muted">
              {t('trades.filterSymbol')}
            </label>
            <input
              id="filter-symbol"
              type="text"
              value={symbolFilter}
              onChange={(e) => {
                setSymbolFilter(e.target.value);
                setPage(0);
              }}
              placeholder={t('trades.filterSymbolPlaceholder')}
              className="mt-1 h-9 w-full rounded-[6px] border border-hairline-strong bg-deck px-3 text-xs text-cream placeholder:text-slate-muted"
            />
          </div>

          <div>
            <label htmlFor="filter-status" className="block text-xs text-slate-muted">
              {t('trades.filterStatus')}
            </label>
            <select
              id="filter-status"
              value={statusFilter}
              onChange={(e) => {
                setStatusFilter(e.target.value as TradeStatus | '');
                setPage(0);
              }}
              className="mt-1 h-9 w-full rounded-[6px] border border-hairline-strong bg-deck px-2.5 text-xs text-cream"
            >
              <option value="">{t('trades.allStatuses')}</option>
              <option value="CLOSED">{t('common.closed')}</option>
              <option value="OPEN">{t('common.open')}</option>
              <option value="PARTIALLY_CLOSED">{t('common.partiallyClosed')}</option>
              <option value="INCOMPLETE">{t('common.incomplete')}</option>
            </select>
          </div>

          <div>
            <label htmlFor="filter-direction" className="block text-xs text-slate-muted">
              {t('trades.filterDirection')}
            </label>
            <select
              id="filter-direction"
              value={directionFilter}
              onChange={(e) => {
                setDirectionFilter(e.target.value as TradeDirection | '');
                setPage(0);
              }}
              className="mt-1 h-9 w-full rounded-[6px] border border-hairline-strong bg-deck px-2.5 text-xs text-cream"
            >
              <option value="">{t('trades.allDirections')}</option>
              <option value="LONG">{t('common.long')}</option>
              <option value="SHORT">{t('common.short')}</option>
            </select>
          </div>

          <div>
            <label htmlFor="filter-from" className="block text-xs text-slate-muted">
              {t('dashboard.fromUtc')}
            </label>
            <input
              id="filter-from"
              type="date"
              lang="en-GB"
              value={fromDate}
              onChange={(e) => {
                setFromDate(e.target.value);
                setPage(0);
              }}
              className="num mt-1 h-9 w-full rounded-[6px] border border-hairline-strong bg-deck px-2.5 text-xs text-cream"
            />
          </div>

          <div>
            <label htmlFor="filter-to" className="block text-xs text-slate-muted">
              {t('dashboard.toUtc')}
            </label>
            <input
              id="filter-to"
              type="date"
              lang="en-GB"
              value={toDate}
              onChange={(e) => {
                setToDate(e.target.value);
                setPage(0);
              }}
              className="num mt-1 h-9 w-full rounded-[6px] border border-hairline-strong bg-deck px-2.5 text-xs text-cream"
            />
          </div>

          <div className="flex items-end">
            <button
              type="button"
              onClick={clearFilters}
              disabled={!hasFilters}
              className="h-9 w-full rounded-[6px] border border-hairline-strong bg-abyss/50 px-3 text-xs font-medium text-mist transition-colors hover:bg-deck hover:text-cream disabled:cursor-not-allowed disabled:opacity-45"
            >
              {t('trades.resetFilters')}
            </button>
          </div>
        </div>
      </section>

      {/* Ledger Table */}
      {tradesQuery.isLoading ? (
        <LoadingState message={t('trades.loading')} />
      ) : tradesQuery.isError ? (
        <ErrorBanner
          error={tradesQuery.error}
          title={t('trades.errorTitle')}
          onRetry={() => void tradesQuery.refetch()}
        />
      ) : trades.length === 0 ? (
        <EmptyState
          title={
            hasFilters ? t('trades.emptyFilteredTitle') : t('trades.emptyTitle')
          }
          description={
            hasFilters ? t('trades.emptyFilteredDesc') : t('trades.emptyDesc')
          }
          action={
            hasFilters ? (
              <button
                type="button"
                onClick={clearFilters}
                className="inline-flex h-9 items-center rounded-[6px] border border-hairline-strong bg-deck px-4 text-sm font-medium text-cream hover:bg-deck-hover"
              >
                {t('trades.resetFilters')}
              </button>
            ) : undefined
          }
        />
      ) : (
        <section className="overflow-hidden rounded-[10px] border border-hairline bg-hull">
          <div className="overflow-x-auto">
            <table className="w-full border-collapse text-left text-sm">
              <thead>
                <tr className="border-b border-hairline bg-deck/70 text-xs font-medium text-slate-muted">
                  <th className="px-5 py-3">{t('trades.colSymbolPos')}</th>
                  <th className="px-3 py-3">{t('dashboard.colSide')}</th>
                  <th className="px-3 py-3">{t('dashboard.colStatus')}</th>
                  <th className="px-3 py-3">
                    {t('trades.colOpened', { tz: timeZone })}
                  </th>
                  <th className="px-3 py-3">
                    {t('dashboard.colClosed', { tz: timeZone })}
                  </th>
                  <th className="px-3 py-3 text-right">{t('trades.colEntryExit')}</th>
                  <th className="px-3 py-3 text-right">{t('trades.colLots')}</th>
                  <th className="px-3 py-3 text-right">{t('trades.colGrossPnl')}</th>
                  <th className="px-5 py-3 text-right">{t('dashboard.colNetPnl')}</th>
                  <th className="px-4 py-3">{t('calendar.colStrategy')}</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-hairline">
                {trades.map((trade) => (
                  <tr
                    key={trade.id}
                    onClick={() => navigate(`/trades/${trade.id}`)}
                    className="cursor-pointer transition-colors hover:bg-deck/60 has-[a:focus-visible]:bg-deck/75"
                  >
                    <td className="px-5 py-3">
                      <Link
                        to={`/trades/${trade.id}`}
                        onClick={(e) => e.stopPropagation()}
                        className="block font-semibold text-cream underline-offset-4 hover:text-seafoam hover:underline"
                      >
                        {trade.symbol}
                      </Link>
                      <span className="num text-[11px] text-slate-muted">
                        {trade.mt5PositionId ? `#${trade.mt5PositionId}` : t('common.manual')}
                        {trade.legNo > 1 ? ` ${t('trades.legLabel', { n: trade.legNo })}` : ''}
                      </span>
                    </td>
                    <td className="px-3 py-3">
                      <StatusBadge
                        label={
                          trade.direction === 'LONG'
                            ? t('common.long')
                            : t('common.short')
                        }
                        tone={trade.direction === 'LONG' ? 'teal' : 'neutral'}
                      />
                    </td>
                    <td className="px-3 py-3">
                      <StatusBadge
                        label={
                          trade.status === 'CLOSED'
                            ? t('common.closed')
                            : trade.status === 'OPEN'
                              ? t('common.open')
                              : trade.status === 'PARTIALLY_CLOSED'
                                ? t('common.partial')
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
                    </td>
                    <td className="num whitespace-nowrap px-3 py-3 text-xs text-mist">
                      {formatUtcTimestamp(trade.openedAtUtc, timeZone, intlLocale)}
                    </td>
                    <td className="num whitespace-nowrap px-3 py-3 text-xs text-mist">
                      {formatUtcTimestamp(trade.closedAtUtc, timeZone, intlLocale)}
                    </td>
                    <td className="num px-3 py-3 text-right text-xs text-mist">
                      <span className="block text-cream">
                        {formatPriceString(trade.avgEntryPrice)}
                      </span>
                      <span className="block text-slate-muted">
                        {formatPriceString(trade.avgExitPrice)}
                      </span>
                    </td>
                    <td className="num px-3 py-3 text-right text-xs text-mist">
                      {formatDecimalString(trade.openedVolume, 2)}
                    </td>
                    <td className="num px-3 py-3 text-right text-xs text-mist">
                      {formatMoney(trade.realizedGrossPnl, currency, { signed: true })}
                    </td>
                    <td
                      className={`num px-5 py-3 text-right font-semibold ${pnlColorClass(trade.realizedNetPnl)}`}
                    >
                      {formatMoney(trade.realizedNetPnl, currency, { signed: true })}
                    </td>
                    <td className="px-4 py-3 text-xs text-mist">
                      {trade.strategyTag ? (
                        <StatusBadge label={trade.strategyTag} tone="neutral" />
                      ) : (
                        <span className="text-slate-muted">—</span>
                      )}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>

          {/* Pagination Footer */}
          {data ? (
            <div className="flex flex-col items-center justify-between gap-3 border-t border-hairline px-5 py-3 text-xs text-mist sm:flex-row">
              <span className="num">
                {t('trades.showingRange', {
                  start: data.page * data.size + 1,
                  end: Math.min((data.page + 1) * data.size, data.totalElements),
                  total: data.totalElements,
                })}
              </span>
              <div className="flex items-center gap-2">
                <button
                  type="button"
                  onClick={() => setPage((p) => Math.max(0, p - 1))}
                  disabled={data.page <= 0}
                  className="inline-flex h-8 items-center gap-1 rounded-[6px] border border-hairline-strong bg-deck px-2.5 text-xs font-medium text-cream transition-colors hover:bg-deck-hover disabled:cursor-not-allowed disabled:opacity-40"
                >
                  <ChevronLeft className="h-3.5 w-3.5" />
                  {t('common.previous')}
                </button>
                <span className="num px-2 text-slate-muted">
                  {t('trades.pageOf', {
                    current: data.page + 1,
                    total: Math.max(1, data.totalPages),
                  })}
                </span>
                <button
                  type="button"
                  onClick={() => setPage((p) => p + 1)}
                  disabled={data.page + 1 >= data.totalPages}
                  className="inline-flex h-8 items-center gap-1 rounded-[6px] border border-hairline-strong bg-deck px-2.5 text-xs font-medium text-cream transition-colors hover:bg-deck-hover disabled:cursor-not-allowed disabled:opacity-40"
                >
                  {t('common.next')}
                  <ChevronRight className="h-3.5 w-3.5" />
                </button>
              </div>
            </div>
          ) : null}
        </section>
      )}
    </div>
  );
}
