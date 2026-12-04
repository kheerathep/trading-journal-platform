import { useEffect, useMemo, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { useMutation, useQuery } from '@tanstack/react-query';
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { FileText, Send, ShieldAlert } from 'lucide-react';
import { useAccount } from '../context/AccountContext';
import { usePreferences } from '../context/PreferencesContext';
import { apiClient } from '../lib/apiClient';
import {
  formatDecimalString,
  formatMoney,
  formatPercent,
  formatUtcTimestamp,
  getDecimalSign,
  pnlColorClass,
  subtractDecimalStrings,
  toUtcDayEndIso,
  toUtcDayStartIso,
} from '../lib/formatters';
import { EquityCurveChart } from '../components/EquityCurveChart';
import { RiskGuardrailsStrip } from '../components/RiskGuardrailsStrip';
import { Button } from '../components/ui/Button';
import {
  DashboardOverviewSkeleton,
  TableSkeleton,
} from '../components/ui/Skeleton';
import {
  EmptyState,
  ErrorBanner,
  StatusBadge,
} from '../components/ui/States';
import type { DigestResponse } from '../types/ai';
import { ApiRequestError } from '../types/api';

interface AskAnalystFormValues {
  question: string;
}

export function DashboardPage() {
  const navigate = useNavigate();
  const { t, intlLocale } = usePreferences();
  const {
    selectedAccount,
    selectedAccountId,
    isLoading: accountsLoading,
    isError: accountsError,
    error: accountsErrorObj,
    refetch: refetchAccounts,
  } = useAccount();

  const [fromDate, setFromDate] = useState('');
  const [toDate, setToDate] = useState('');
  const [digestResult, setDigestResult] = useState<DigestResponse | null>(null);
  const [digestError, setDigestError] = useState<string | null>(null);

  const askAnalystSchema = useMemo(
    () =>
      z.object({
        question: z
          .string()
          .trim()
          .min(1, t('dashboard.askRequired'))
          .max(1000, t('dashboard.askMax')),
      }),
    [t],
  );

  const {
    register,
    handleSubmit,
    reset: resetAskForm,
    formState: { errors: askErrors, isSubmitting: isAskingForm },
  } = useForm<AskAnalystFormValues>({
    resolver: zodResolver(askAnalystSchema),
    defaultValues: { question: '' },
  });

  useEffect(() => {
    setDigestResult(null);
    setDigestError(null);
    resetAskForm({ question: '' });
  }, [selectedAccountId, resetAskForm]);

  const fromIso = toUtcDayStartIso(fromDate);
  const toIso = toUtcDayEndIso(toDate);

  const summaryQuery = useQuery({
    queryKey: ['analytics-summary', selectedAccountId, fromIso, toIso],
    queryFn: () =>
      apiClient.analytics.getSummary(selectedAccountId!, {
        from: fromIso,
        to: toIso,
      }),
    enabled: Boolean(selectedAccountId),
    refetchInterval: 30_000,
  });

  const equityQuery = useQuery({
    queryKey: ['analytics-equity', selectedAccountId, fromIso, toIso],
    queryFn: () =>
      apiClient.analytics.getEquityCurve(selectedAccountId!, {
        from: fromIso,
        to: toIso,
      }),
    enabled: Boolean(selectedAccountId),
    refetchInterval: 30_000,
  });

  const recentTradesQuery = useQuery({
    queryKey: ['trades-recent', selectedAccountId],
    queryFn: () =>
      apiClient.trades.list({
        accountId: selectedAccountId!,
        page: 0,
        size: 8,
      }),
    enabled: Boolean(selectedAccountId),
    refetchInterval: 30_000,
  });

  const openAlertsQuery = useQuery({
    queryKey: ['risk-alerts', selectedAccountId, 'OPEN'],
    queryFn: () =>
      apiClient.risk.listAlerts({
        accountId: selectedAccountId!,
        status: 'OPEN',
      }),
    enabled: Boolean(selectedAccountId),
    refetchInterval: 30_000,
  });

  const riskStatusQuery = useQuery({
    queryKey: ['risk-status', selectedAccountId],
    queryFn: () => apiClient.risk.getAccountStatus(selectedAccountId!),
    enabled: Boolean(selectedAccountId),
    refetchInterval: 30_000,
  });

  const digestMutation = useMutation({
    mutationFn: (accountId: string) => apiClient.ai.generateDigest(accountId),
    onSuccess: (data, accountId) => {
      if (accountId !== selectedAccountId) return;
      setDigestError(null);
      setDigestResult(data);
    },
    onError: (err, accountId) => {
      if (accountId !== selectedAccountId) return;
      setDigestError(
        err instanceof ApiRequestError ? err.message : t('dashboard.digestError'),
      );
    },
  });

  const askMutation = useMutation({
    mutationFn: (payload: { accountId: string; question: string }) =>
      apiClient.ai.askAnalyst(payload.accountId, { question: payload.question }),
    onSuccess: (data, variables) => {
      if (variables.accountId !== selectedAccountId) return;
      setDigestError(null);
      setDigestResult(data);
      resetAskForm({ question: '' });
    },
    onError: (err, variables) => {
      if (variables.accountId !== selectedAccountId) return;
      setDigestError(
        err instanceof ApiRequestError ? err.message : t('dashboard.askError'),
      );
    },
  });

  if (accountsLoading) {
    return <DashboardOverviewSkeleton />;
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
        description={t('dashboard.emptyDesc')}
        action={
          <Link
            to="/connections"
            className="inline-flex h-9 items-center rounded-[6px] bg-harbor px-4 text-sm font-semibold text-on-solid shadow-xs transition-all hover:bg-harbor-bright active:scale-[0.985]"
          >
            {t('common.openConnections')}
          </Link>
        }
      />
    );
  }

  const currency = selectedAccount.currency || 'USD';
  const timeZone = selectedAccount.timezone || 'UTC';
  const summary = summaryQuery.data;
  const curve = equityQuery.data;
  const recentTrades = recentTradesQuery.data?.content ?? [];
  const openAlerts = openAlertsQuery.data ?? [];

  const isOverviewLoading = summaryQuery.isLoading || equityQuery.isLoading;
  const visibleDigest =
    digestResult && digestResult.tradingAccountId === selectedAccountId
      ? digestResult
      : null;

  const initialInCashFlow = Boolean(
    curve &&
      getDecimalSign(curve.startingBalance) === 'zero' &&
      getDecimalSign(selectedAccount.initialBalance) === 'positive',
  );
  const showLiveMt5 =
    selectedAccount.sourceType === 'MT5_SYNC' &&
    selectedAccount.currentBalance !== null;
  const floatingPnl = showLiveMt5
    ? subtractDecimalStrings(
        selectedAccount.currentEquity,
        selectedAccount.currentBalance,
      )
    : null;
  const hasNonZeroFloating =
    floatingPnl !== null && getDecimalSign(floatingPnl) !== 'zero';

  const onAskSubmit = async (values: AskAnalystFormValues) => {
    await askMutation.mutateAsync({
      accountId: selectedAccountId,
      question: values.question,
    });
  };

  return (
    <div className="space-y-6">
      {/* Header + Date filter */}
      <div className="flex flex-col gap-4 sm:flex-row sm:items-end sm:justify-between">
        <div>
          <h1 className="text-2xl font-semibold tracking-tight text-cream">
            {t('dashboard.title')}
          </h1>
          <p className="mt-1 text-sm text-mist">
            {selectedAccount.accountName}
            {selectedAccount.brokerName ? ` — ${selectedAccount.brokerName}` : ''}
          </p>
        </div>

        <div className="flex flex-wrap items-end gap-2.5">
          <div>
            <label htmlFor="dash-from" className="block text-xs text-slate-muted">
              {t('dashboard.fromUtc')}
            </label>
            <input
              id="dash-from"
              type="date"
              lang="en-GB"
              value={fromDate}
              onChange={(e) => setFromDate(e.target.value)}
              className="num mt-1 h-9 rounded-[6px] border border-hairline-strong bg-deck px-2.5 text-xs text-cream"
            />
          </div>
          <div>
            <label htmlFor="dash-to" className="block text-xs text-slate-muted">
              {t('dashboard.toUtc')}
            </label>
            <input
              id="dash-to"
              type="date"
              lang="en-GB"
              value={toDate}
              onChange={(e) => setToDate(e.target.value)}
              className="num mt-1 h-9 rounded-[6px] border border-hairline-strong bg-deck px-2.5 text-xs text-cream"
            />
          </div>
          {fromDate || toDate ? (
            <Button
              variant="ghost"
              size="md"
              onClick={() => {
                setFromDate('');
                setToDate('');
              }}
            >
              {t('dashboard.clearDates')}
            </Button>
          ) : null}
        </div>
      </div>

      {/* Unified Equity & KPI Ledger Centerpiece */}
      {isOverviewLoading ? (
        <DashboardOverviewSkeleton />
      ) : summaryQuery.isError || equityQuery.isError ? (
        <ErrorBanner
          error={summaryQuery.error ?? equityQuery.error}
          title={t('dashboard.errorAnalytics')}
          onRetry={() => {
            void summaryQuery.refetch();
            void equityQuery.refetch();
          }}
        />
      ) : summary && curve ? (
        <section className="surface-card overflow-hidden">
          {/* Primary Equity Band */}
          <div className="flex flex-col gap-5 px-6 py-5 xl:flex-row xl:items-end xl:justify-between">
            <div>
              <p className="text-sm text-mist">
                {t('dashboard.closedLedgerEquity')}{' '}
                <span className="text-xs text-slate-muted">
                  {t('dashboard.closedLedgerHint')}
                </span>
              </p>
              <div className="mt-1 flex flex-wrap items-baseline gap-3">
                <span className="num text-3xl font-semibold tracking-tight text-cream sm:text-4xl">
                  {formatMoney(summary.currentEquity, currency)}
                </span>
                <span
                  className={`num text-base font-medium ${pnlColorClass(summary.netPnl)}`}
                >
                  {formatMoney(summary.netPnl, currency, { signed: true })}{' '}
                  {t('dashboard.realizedSuffix')}
                </span>
              </div>
            </div>

            <div className="flex flex-wrap items-stretch gap-3 text-xs">
              {/* Visually separated Live MT5 Telemetry cluster */}
              {showLiveMt5 ? (
                <div className="flex flex-wrap items-start gap-x-5 gap-y-2 rounded-[8px] border border-harbor/35 bg-harbor/10 px-3.5 py-2.5">
                  <div className="flex items-center gap-1.5 self-center pr-1">
                    <span className="h-2 w-2 rounded-full bg-profit" aria-hidden="true" />
                    <span className="text-[11px] font-semibold text-seafoam">
                      {t('dashboard.liveTelemetryLabel')}
                    </span>
                  </div>
                  <div>
                    <span className="block text-slate-muted">
                      {t('dashboard.mt5LiveBalance')}
                    </span>
                    <span className="num mt-0.5 block text-sm font-semibold text-cream">
                      {formatMoney(selectedAccount.currentBalance, currency)}
                    </span>
                  </div>
                  <div>
                    <span className="block text-slate-muted">
                      {t('dashboard.mt5LiveEquity')}
                    </span>
                    <span className="num mt-0.5 block text-sm font-semibold text-cream">
                      {formatMoney(selectedAccount.currentEquity, currency)}
                    </span>
                    {hasNonZeroFloating ? (
                      <span
                        className={`num mt-0.5 block text-[11px] font-medium ${pnlColorClass(floatingPnl)}`}
                      >
                        {formatMoney(floatingPnl, currency, { signed: true })}{' '}
                        {t('dashboard.floatingSuffix')}
                      </span>
                    ) : null}
                  </div>
                </div>
              ) : null}

              {/* Closed-Ledger Accounting cluster */}
              <div className="flex flex-wrap items-start gap-x-5 gap-y-2 rounded-[8px] border border-hairline bg-abyss/45 px-3.5 py-2.5">
                <div>
                  <span className="block text-slate-muted">
                    {t('dashboard.preLedgerBaseline')}
                  </span>
                  <span className="num mt-0.5 block text-sm font-medium text-cream">
                    {formatMoney(curve.startingBalance, currency)}
                  </span>
                  {initialInCashFlow ? (
                    <span className="mt-0.5 block text-[11px] text-slate-muted">
                      {t('dashboard.initialInCashFlow', {
                        amount: formatMoney(selectedAccount.initialBalance, currency),
                      })}
                    </span>
                  ) : null}
                </div>
                <div>
                  <span className="block text-slate-muted">
                    {t('dashboard.netCashFlow')}
                  </span>
                  <span className="num mt-0.5 block text-sm font-medium text-cashflow">
                    {formatMoney(summary.totalNetCashFlow, currency, { signed: true })}
                  </span>
                </div>
                <div>
                  <span className="block text-slate-muted">
                    {t('dashboard.tradeCount')}
                  </span>
                  <span className="num mt-0.5 block text-sm font-medium text-cream">
                    {t('dashboard.closedOpenCount', {
                      closed: summary.totalClosedTrades,
                      open: summary.openTrades,
                    })}
                  </span>
                </div>
                {summary.incompleteTrades > 0 ? (
                  <div className="self-center">
                    <StatusBadge
                      label={t('dashboard.incompleteExcluded', {
                        count: summary.incompleteTrades,
                      })}
                      tone="amber"
                    />
                  </div>
                ) : null}
              </div>
            </div>
          </div>

          {/* Hairline-divided KPI strip */}
          <div className="grid grid-cols-2 divide-y divide-hairline border-y border-hairline bg-abyss/35 sm:grid-cols-3 lg:grid-cols-5 lg:divide-x lg:divide-y-0">
            <div className="px-5 py-3.5">
              <p className="text-xs text-slate-muted">{t('dashboard.winRate')}</p>
              <p className="num mt-1 text-lg font-semibold text-cream">
                {formatPercent(summary.winRatePct, 1)}
              </p>
              <p className="num mt-0.5 text-xs text-slate-muted">
                {summary.winningTrades}W / {summary.losingTrades}L
                {summary.breakevenTrades > 0 ? ` / ${summary.breakevenTrades}BE` : ''}
              </p>
            </div>

            <div className="px-5 py-3.5">
              <p className="text-xs text-slate-muted">{t('dashboard.profitFactor')}</p>
              <p className="num mt-1 text-lg font-semibold text-cream">
                {summary.profitFactor !== null
                  ? formatDecimalString(summary.profitFactor, 2)
                  : '—'}
              </p>
              <p className="num mt-0.5 text-xs text-slate-muted">
                +{formatMoney(summary.grossProfit, currency)} / -
                {formatMoney(summary.grossLossAbs, currency)}
              </p>
            </div>

            <div className="px-5 py-3.5">
              <p className="text-xs text-slate-muted">{t('dashboard.expectancy')}</p>
              <p
                className={`num mt-1 text-lg font-semibold ${pnlColorClass(summary.expectancy)}`}
              >
                {formatMoney(summary.expectancy, currency, { signed: true })}
              </p>
              <p className="mt-0.5 text-xs text-slate-muted">
                {t('dashboard.perClosedTrade')}
              </p>
            </div>

            <div className="px-5 py-3.5">
              <p className="text-xs text-slate-muted">{t('dashboard.maxDrawdown')}</p>
              <p className="num mt-1 text-lg font-semibold text-amber-warn">
                {formatPercent(summary.maxDrawdownPct, 2)}
              </p>
              <p className="mt-0.5 text-xs text-slate-muted">
                {t('dashboard.cashFlowAdjusted')}
              </p>
            </div>

            <div className="col-span-2 px-5 py-3.5 sm:col-span-1">
              <p className="text-xs text-slate-muted">{t('dashboard.avgWinLoss')}</p>
              <p className="num mt-1 text-sm font-semibold text-profit">
                {formatMoney(summary.avgWin, currency, { signed: true })}
              </p>
              <p className="num mt-0.5 text-sm font-medium text-loss">
                -{formatMoney(summary.avgLossAbs, currency)}
              </p>
            </div>
          </div>

          {/* Signature Single Chart: Equity Curve */}
          <div className="px-6 py-5">
            <h2 className="mb-3 text-sm font-semibold text-cream">
              {t('dashboard.equityCurve')}
            </h2>
            <EquityCurveChart curve={curve} currency={currency} timeZone={timeZone} />
          </div>
        </section>
      ) : null}

      {/* Live Risk Guardrails Progress (when account has risk rules configured) */}
      {riskStatusQuery.data && riskStatusQuery.data.rules.length > 0 ? (
        <RiskGuardrailsStrip status={riskStatusQuery.data} showHeaderLink />
      ) : null}

      {/* Secondary Asymmetric Split: Recent Trades + Digest / Risk */}
      <div className="grid items-start gap-6 xl:grid-cols-[1.65fr_1fr]">
        {/* Recent Trades */}
        <section className="surface-card h-fit overflow-hidden">
          <div className="flex items-center justify-between border-b border-hairline px-5 py-4">
            <h2 className="text-base font-semibold text-cream">
              {t('dashboard.recentTrades')}
            </h2>
            <Link
              to="/trades"
              className="text-xs font-medium text-seafoam underline-offset-4 hover:underline"
            >
              {t('dashboard.viewFullLedger')}
            </Link>
          </div>

          {recentTradesQuery.isLoading ? (
            <div className="p-4">
              <TableSkeleton
                rows={5}
                columns={6}
                label={t('dashboard.loadingRecentTrades')}
              />
            </div>
          ) : recentTradesQuery.isError ? (
            <div className="p-5">
              <ErrorBanner
                error={recentTradesQuery.error}
                title={t('dashboard.errorRecentTrades')}
                onRetry={() => void recentTradesQuery.refetch()}
              />
            </div>
          ) : recentTrades.length === 0 ? (
            <div className="px-6 py-10 text-center">
              <p className="text-sm font-medium text-cream">
                {t('dashboard.noTradesTitle')}
              </p>
              <p className="mt-1 text-xs text-mist">{t('dashboard.noTradesDesc')}</p>
            </div>
          ) : (
            <div className="overflow-x-auto">
              <table className="w-full border-collapse text-left text-sm">
                <thead>
                  <tr className="border-b border-hairline bg-deck/65 text-xs font-medium text-slate-muted">
                    <th className="px-5 py-2.5">{t('dashboard.colSymbol')}</th>
                    <th className="px-3 py-2.5">{t('dashboard.colSide')}</th>
                    <th className="px-3 py-2.5">{t('dashboard.colStatus')}</th>
                    <th className="px-3 py-2.5">
                      {t('dashboard.colClosed', { tz: timeZone })}
                    </th>
                    <th className="px-3 py-2.5 text-right">{t('dashboard.colVolume')}</th>
                    <th className="px-5 py-2.5 text-right">{t('dashboard.colNetPnl')}</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-hairline">
                  {recentTrades.map((trade) => (
                    <tr
                      key={trade.id}
                      onClick={() => {
                        if (window.getSelection()?.toString()) return;
                        navigate(`/trades/${trade.id}`);
                      }}
                      className="cursor-pointer transition-colors hover:bg-deck/60 has-[a:focus-visible]:bg-deck/75"
                    >
                      <td className="px-5 py-3">
                        <Link
                          to={`/trades/${trade.id}`}
                          onClick={(e) => e.stopPropagation()}
                          className="font-semibold text-cream underline-offset-4 hover:text-seafoam hover:underline"
                        >
                          {trade.symbol}
                        </Link>
                        {trade.strategyTag ? (
                          <span className="ml-2 text-xs text-slate-muted">
                            {trade.strategyTag}
                          </span>
                        ) : null}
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
                        {formatUtcTimestamp(
                          trade.closedAtUtc ?? trade.openedAtUtc,
                          timeZone,
                          intlLocale,
                        )}
                      </td>
                      <td className="num px-3 py-3 text-right text-xs text-mist">
                        {formatDecimalString(trade.openedVolume, 2)}
                      </td>
                      <td
                        className={`num px-5 py-3 text-right font-semibold ${pnlColorClass(trade.realizedNetPnl)}`}
                      >
                        {formatMoney(trade.realizedNetPnl, currency, { signed: true })}
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
        </section>

        {/* Account Digest & Risk Status */}
        <section className="flex flex-col gap-5">
          <div className="surface-card p-5">
            <div className="flex items-start justify-between gap-3">
              <div>
                <h2 className="text-base font-semibold text-cream">
                  {t('dashboard.digestTitle')}
                </h2>
                <p className="mt-0.5 text-xs text-mist">
                  {t('dashboard.digestSubtitle')}
                </p>
              </div>
              <Button
                variant="primary"
                size="sm"
                onClick={() => digestMutation.mutate(selectedAccountId)}
                disabled={digestMutation.isPending}
              >
                <FileText className="h-3.5 w-3.5" />
                {digestMutation.isPending
                  ? t('dashboard.generatingDigest')
                  : t('dashboard.generateDigest')}
              </Button>
            </div>

            {digestError ? (
              <p className="mt-3 rounded-[6px] border border-loss/40 bg-loss/10 px-3 py-2 text-xs text-loss">
                {digestError}
              </p>
            ) : null}

            {visibleDigest ? (
              <div className="mt-4 rounded-[8px] border border-hairline bg-abyss/70 p-3.5">
                <div className="mb-2 flex items-center justify-between">
                  <span className="text-xs font-medium text-seafoam">
                    {t('dashboard.latestBriefing')}
                  </span>
                  <StatusBadge label={visibleDigest.mode} tone="teal" />
                </div>
                <pre className="max-h-60 max-w-[70ch] overflow-y-auto whitespace-pre-wrap font-sans text-xs leading-relaxed text-cream">
                  {visibleDigest.content}
                </pre>
              </div>
            ) : (
              <p className="mt-4 rounded-[8px] border border-dashed border-hairline bg-abyss/40 px-3.5 py-4 text-xs text-slate-muted">
                {t('dashboard.digestPlaceholder')}
              </p>
            )}

            <form
              onSubmit={handleSubmit(onAskSubmit)}
              className="mt-4 space-y-1.5"
              noValidate
            >
              <div className="flex gap-2">
                <label htmlFor="analyst-question" className="sr-only">
                  {t('dashboard.askLabel')}
                </label>
                <input
                  id="analyst-question"
                  type="text"
                  maxLength={1000}
                  {...register('question')}
                  placeholder={t('dashboard.askPlaceholder')}
                  className="h-9 min-w-0 flex-1 rounded-[6px] border border-hairline-strong bg-deck px-3 text-xs text-cream placeholder:text-slate-muted focus:border-seafoam"
                />
                <Button
                  type="submit"
                  variant="secondary"
                  size="md"
                  disabled={isAskingForm || askMutation.isPending}
                >
                  <Send className="h-3.5 w-3.5" />
                  {askMutation.isPending
                    ? t('dashboard.askingBtn')
                    : t('dashboard.askBtn')}
                </Button>
              </div>
              {askErrors.question ? (
                <p className="text-xs text-loss">{askErrors.question.message}</p>
              ) : null}
            </form>
          </div>

          {/* Open Risk Alerts Snapshot */}
          <div className="surface-card p-5">
            <div className="flex items-center justify-between">
              <div className="flex items-center gap-2">
                <ShieldAlert className="h-4 w-4 text-seafoam" />
                <h2 className="text-sm font-semibold text-cream">
                  {t('dashboard.activeRiskStatus')}
                </h2>
              </div>
              <Link
                to="/risk"
                className="text-xs font-medium text-seafoam underline-offset-4 hover:underline"
              >
                {t('dashboard.openRiskMonitor')}
              </Link>
            </div>

            {openAlertsQuery.isError ? (
              <p className="mt-3 text-xs text-loss">{t('dashboard.errorAlerts')}</p>
            ) : openAlerts.length === 0 ? (
              <p className="mt-3 text-xs leading-relaxed text-mist">
                {t('dashboard.noAlerts')}
              </p>
            ) : (
              <ul className="mt-3 space-y-2.5">
                {openAlerts.slice(0, 3).map((alert) => (
                  <li
                    key={alert.id}
                    className={`rounded-[6px] border-l-2 bg-abyss/60 px-3 py-2.5 text-xs ${
                      alert.severity === 'CRITICAL'
                        ? 'border-l-loss'
                        : 'border-l-amber-warn'
                    }`}
                  >
                    <div className="flex items-center justify-between gap-2">
                      <span className="font-medium text-cream">{alert.title}</span>
                      <StatusBadge
                        label={
                          alert.severity === 'CRITICAL'
                            ? t('common.critical')
                            : t('common.warning')
                        }
                        tone={alert.severity === 'CRITICAL' ? 'loss' : 'amber'}
                      />
                    </div>
                    <p className="mt-1 text-mist">{alert.details}</p>
                  </li>
                ))}
              </ul>
            )}
          </div>
        </section>
      </div>
    </div>
  );
}
