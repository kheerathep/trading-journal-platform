import {
  useCallback,
  useEffect,
  useMemo,
  useRef,
  useState,
  type KeyboardEvent,
} from 'react';
import { Link } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  Activity,
  ArrowRight,
  ArrowUpRight,
  ChevronDown,
  ChevronUp,
  Database,
  Download,
  FileJson,
  Flame,
  GitBranch,
  Layers,
  RefreshCw,
  Scale,
} from 'lucide-react';
import { useAccount } from '../context/AccountContext';
import { usePreferences } from '../context/PreferencesContext';
import { useToast } from '../context/ToastContext';
import { apiClient } from '../lib/apiClient';
import {
  getTodayDateKeyInTimezone,
  localDateStartToUtcIso,
  shiftDateKey,
} from '../lib/calendarGrid';
import {
  formatDecimalString,
  formatHoldingDuration,
  formatMoney,
  formatPercent,
  formatUtcTimestamp,
  getDecimalSign,
  percentStringToSegments,
  pnlColorClass,
} from '../lib/formatters';
import type { TranslationKey } from '../lib/i18n';
import { DimensionAttributionChart } from '../components/DimensionAttributionChart';
import { IntelligenceHeatmap } from '../components/IntelligenceHeatmap';
import { Button } from '../components/ui/Button';
import { SkeletonBlock } from '../components/ui/Skeleton';
import {
  EmptyState,
  ErrorBanner,
  StatusBadge,
} from '../components/ui/States';
import { ApiRequestError } from '../types/api';
import type {
  DimensionSlice,
  DimensionTabKey,
  ExportFormat,
  FlaggedTradeSample,
} from '../types/intelligence';

type DateRangePreset = '30d' | '90d' | 'ytd' | 'all';

const SESSION_LABEL_KEYS: Record<string, TranslationKey> = {
  ASIA: 'intelligence.session.ASIA',
  LONDON: 'intelligence.session.LONDON',
  LONDON_NY_OVERLAP: 'intelligence.session.LONDON_NY_OVERLAP',
  NEW_YORK: 'intelligence.session.NEW_YORK',
  OFF_HOURS: 'intelligence.session.OFF_HOURS',
};

const HOLDING_LABEL_KEYS: Record<string, TranslationKey> = {
  SCALP_LT_15M: 'intelligence.holding.SCALP_LT_15M',
  INTRADAY_15M_2H: 'intelligence.holding.INTRADAY_15M_2H',
  SESSION_2H_24H: 'intelligence.holding.SESSION_2H_24H',
  SWING_GT_24H: 'intelligence.holding.SWING_GT_24H',
  UNKNOWN: 'intelligence.holding.UNKNOWN',
};

function computeFromIso(
  range: DateRangePreset,
  timeZone: string,
): string | undefined {
  if (range === 'all') {
    return undefined;
  }
  const todayKey = getTodayDateKeyInTimezone(timeZone);
  if (range === 'ytd') {
    const year = todayKey.slice(0, 4);
    return localDateStartToUtcIso(`${year}-01-01`, timeZone);
  }
  const days = range === '30d' ? 30 : 90;
  return localDateStartToUtcIso(shiftDateKey(todayKey, -days), timeZone);
}

function scoreTextClass(scoreRaw: string): string {
  const pct = percentStringToSegments(scoreRaw, 100);
  if (pct >= 85) return 'text-profit';
  if (pct >= 60) return 'text-amber-warn';
  return 'text-loss';
}

function scoreBarFillClass(pct: number): string {
  if (pct >= 85) return 'bg-profit';
  if (pct >= 60) return 'bg-amber-warn';
  return 'bg-loss-solid';
}

function reconciliationDiffClass(diffRaw: string, passed: boolean): string {
  if (getDecimalSign(diffRaw) === 'zero') return 'text-profit';
  return passed ? 'text-cream' : 'text-loss';
}

function QualityObservatorySkeleton({ label }: { label: string }) {
  return (
    <section
      role="status"
      aria-live="polite"
      aria-label={label}
      className="surface-card overflow-hidden"
    >
      <div className="flex flex-col gap-4 border-b border-hairline px-6 py-5 sm:flex-row sm:items-center sm:justify-between">
        <div className="space-y-2">
          <SkeletonBlock className="h-5 w-60" />
          <SkeletonBlock className="h-3.5 w-80 max-w-full" />
        </div>
        <SkeletonBlock className="h-10 w-28" />
      </div>
      <div className="grid gap-4 px-6 py-5 lg:grid-cols-3">
        {Array.from({ length: 3 }, (_, idx) => (
          <div
            key={idx}
            className="space-y-3 rounded-[8px] border border-hairline bg-abyss/45 p-4"
          >
            <SkeletonBlock className="h-4 w-32" />
            <SkeletonBlock className="h-6 w-28" />
            <SkeletonBlock className="h-3.5 w-full" />
            <SkeletonBlock className="h-3.5 w-3/4" />
          </div>
        ))}
      </div>
      <div className="grid gap-4 border-t border-hairline bg-abyss/35 px-6 py-4 sm:grid-cols-2 lg:grid-cols-4">
        {Array.from({ length: 4 }, (_, idx) => (
          <div key={idx} className="space-y-2">
            <SkeletonBlock className="h-3.5 w-28" />
            <SkeletonBlock className="h-2 w-full rounded-full" />
          </div>
        ))}
      </div>
    </section>
  );
}

function IntelligenceOverviewSkeleton({ label }: { label: string }) {
  return (
    <div
      role="status"
      aria-live="polite"
      aria-label={label}
      className="space-y-6"
    >
      {/* Quant KPI Strip Skeleton */}
      <section className="surface-card overflow-hidden">
        <div className="border-b border-hairline px-6 py-4">
          <SkeletonBlock className="h-5 w-52" />
          <SkeletonBlock className="mt-2 h-3.5 w-64" />
        </div>
        <div className="grid grid-cols-2 gap-px bg-hairline lg:grid-cols-4">
          {Array.from({ length: 8 }, (_, idx) => (
            <div key={idx} className="space-y-2 bg-hull px-5 py-4">
              <SkeletonBlock className="h-3 w-24" />
              <SkeletonBlock className="h-7 w-20" />
              <SkeletonBlock className="h-3 w-28" />
            </div>
          ))}
        </div>
      </section>

      {/* BI Slicer Skeleton */}
      <section className="surface-card space-y-4 p-6">
        <div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
          <SkeletonBlock className="h-5 w-48" />
          <SkeletonBlock className="h-8 w-72 max-w-full" />
        </div>
        <SkeletonBlock className="h-64 w-full rounded-[8px]" />
      </section>

      {/* Heatmap & Anomalies Skeleton */}
      <section className="surface-card space-y-4 p-6">
        <SkeletonBlock className="h-5 w-52" />
        <SkeletonBlock className="h-52 w-full rounded-[8px]" />
      </section>
    </div>
  );
}

export function DataIntelligencePage() {
  const queryClient = useQueryClient();
  const { t, intlLocale } = usePreferences();
  const { showToast } = useToast();
  const {
    selectedAccount,
    selectedAccountId,
    isLoading: accountsLoading,
    isError: accountsError,
    error: accountsErrorObj,
    refetch: refetchAccounts,
  } = useAccount();

  const [range, setRange] = useState<DateRangePreset>('90d');
  const [activeTab, setActiveTab] = useState<DimensionTabKey>('session');
  const [snapshotsOpen, setSnapshotsOpen] = useState(false);
  const [exportingFormat, setExportingFormat] = useState<ExportFormat | null>(null);
  const tabRefs = useRef<Partial<Record<DimensionTabKey, HTMLButtonElement | null>>>(
    {},
  );

  useEffect(() => {
    setSnapshotsOpen(false);
  }, [selectedAccountId]);

  const accountTimeZone = selectedAccount?.timezone || 'UTC';
  const fromIso = useMemo(
    () => computeFromIso(range, accountTimeZone),
    [range, accountTimeZone],
  );

  const overviewQuery = useQuery({
    queryKey: ['intelligence-overview', selectedAccountId, fromIso],
    queryFn: () =>
      apiClient.intelligence.getOverview(selectedAccountId!, { from: fromIso }),
    enabled: Boolean(selectedAccountId),
    refetchOnMount: 'always',
    refetchInterval: 30_000,
  });

  const qualityQuery = useQuery({
    queryKey: ['intelligence-quality', selectedAccountId],
    queryFn: () => apiClient.intelligence.getDataQuality(selectedAccountId!),
    enabled: Boolean(selectedAccountId),
    refetchOnMount: 'always',
    refetchInterval: 30_000,
  });

  const refreshMutation = useMutation({
    mutationFn: (accountId: string) => apiClient.intelligence.refreshMart(accountId),
    onSuccess: (data, accountId) => {
      queryClient.setQueryData(['intelligence-quality', accountId], data);
      void queryClient.invalidateQueries({
        queryKey: ['intelligence-overview', accountId],
      });
      if (accountId === selectedAccountId) {
        showToast(t('intelligence.martRefreshedToast'));
      }
    },
    onError: (err, accountId) => {
      if (accountId !== selectedAccountId) return;
      showToast(
        err instanceof ApiRequestError
          ? err.message
          : t('intelligence.martRefreshError'),
        'error',
      );
    },
  });

  const formatSliceKey = useCallback(
    (rawKey: string): string => {
      if (rawKey === 'UNTAGGED') {
        return t('intelligence.untaggedLabel');
      }
      if (activeTab === 'session') {
        const mapped = SESSION_LABEL_KEYS[rawKey];
        if (mapped) return t(mapped);
      }
      if (activeTab === 'holdingBucket') {
        const mapped = HOLDING_LABEL_KEYS[rawKey];
        if (mapped) return t(mapped);
      }
      return rawKey;
    },
    [activeTab, t],
  );

  if (accountsLoading) {
    return (
      <div className="space-y-6">
        <div className="flex flex-col gap-3 sm:flex-row sm:items-end sm:justify-between">
          <div className="space-y-2">
            <SkeletonBlock className="h-7 w-56" />
            <SkeletonBlock className="h-4 w-72" />
          </div>
          <SkeletonBlock className="h-9 w-80 max-w-full" />
        </div>
        <QualityObservatorySkeleton label={t('common.loadingAccounts')} />
      </div>
    );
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
        description={t('intelligence.emptyAccountDesc')}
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

  const overview = overviewQuery.data;
  const quality = qualityQuery.data;
  const currency = overview?.currency || selectedAccount.currency || 'USD';
  const qualityCurrency = quality?.currency || currency;
  const timeZone = overview?.timezone || accountTimeZone;

  const handleExport = async (format: ExportFormat) => {
    if (exportingFormat !== null) return;
    setExportingFormat(format);
    try {
      const { blob, filename } = await apiClient.intelligence.exportDataset(
        selectedAccountId,
        format,
        { from: fromIso },
      );
      const objectUrl = window.URL.createObjectURL(blob);
      const anchor = document.createElement('a');
      anchor.href = objectUrl;
      anchor.download = filename;
      try {
        document.body.appendChild(anchor);
        anchor.click();
      } finally {
        if (anchor.parentNode) {
          anchor.parentNode.removeChild(anchor);
        }
        window.setTimeout(() => {
          window.URL.revokeObjectURL(objectUrl);
        }, 1000);
      }
      showToast(t('intelligence.exportSuccessToast', { filename }));
    } catch (err) {
      showToast(
        err instanceof ApiRequestError ? err.message : t('intelligence.exportError'),
        'error',
      );
    } finally {
      setExportingFormat(null);
    }
  };

  const rangeOptions: ReadonlyArray<{ value: DateRangePreset; label: string }> = [
    { value: '30d', label: t('intelligence.range30d') },
    { value: '90d', label: t('intelligence.range90d') },
    { value: 'ytd', label: t('intelligence.rangeYtd') },
    { value: 'all', label: t('intelligence.rangeAll') },
  ];

  const dimensionTabs: ReadonlyArray<{ key: DimensionTabKey; label: string }> = [
    { key: 'session', label: t('intelligence.tabSession') },
    { key: 'symbol', label: t('intelligence.tabSymbol') },
    { key: 'strategy', label: t('intelligence.tabStrategy') },
    { key: 'emotion', label: t('intelligence.tabEmotion') },
    { key: 'holdingBucket', label: t('intelligence.tabHolding') },
  ];

  const activeSlices: DimensionSlice[] = overview
    ? activeTab === 'session'
      ? overview.bySession
      : activeTab === 'symbol'
        ? overview.bySymbol
        : activeTab === 'strategy'
          ? overview.byStrategy
          : activeTab === 'emotion'
            ? overview.byEmotion
            : overview.byHoldingBucket
    : [];

  const getAnomalyBadge = (
    anomalyType: FlaggedTradeSample['anomalyType'],
  ): { label: string; tone: 'loss' | 'amber' | 'sky' | 'neutral' } => {
    switch (anomalyType) {
      case 'REVENGE_TRADE':
        return { label: t('intelligence.badgeRevenge'), tone: 'loss' };
      case 'LOT_SPIKE':
        return { label: t('intelligence.badgeLotSpike'), tone: 'amber' };
      case 'OVERTRADING_DAY':
        return { label: t('intelligence.badgeOvertrading'), tone: 'sky' };
      default:
        return { label: anomalyType, tone: 'neutral' };
    }
  };

  const formatAnomalyReason = (sample: FlaggedTradeSample): string => {
    switch (sample.anomalyType) {
      case 'REVENGE_TRADE':
        return t('intelligence.reasonRevenge', {
          minutes: formatDecimalString(sample.metricValue, 2),
        });
      case 'LOT_SPIKE': {
        const zScore = formatDecimalString(sample.metricValue, 2);
        if (sample.openedVolume) {
          return t('intelligence.reasonLotSpike', {
            volume: formatDecimalString(sample.openedVolume, 2),
            zScore,
          });
        }
        return t('intelligence.reasonLotSpikeNoVolume', { zScore });
      }
      case 'OVERTRADING_DAY': {
        const count = formatDecimalString(sample.metricValue, 0);
        const refIso = sample.closedAtUtc ?? sample.openedAtUtc;
        const refDate = refIso ? new Date(refIso) : null;
        if (refDate && !Number.isNaN(refDate.getTime())) {
          return t('intelligence.reasonOvertrading', {
            date: getTodayDateKeyInTimezone(timeZone, refDate),
            count,
          });
        }
        return t('intelligence.reasonOvertradingNoDate', { count });
      }
      default:
        return sample.reason;
    }
  };

  const handleDimensionTabKeyDown = (
    event: KeyboardEvent<HTMLButtonElement>,
    currentIndex: number,
  ) => {
    let nextIndex: number | null = null;
    if (event.key === 'ArrowRight') {
      nextIndex = (currentIndex + 1) % dimensionTabs.length;
    } else if (event.key === 'ArrowLeft') {
      nextIndex =
        (currentIndex - 1 + dimensionTabs.length) % dimensionTabs.length;
    } else if (event.key === 'Home') {
      nextIndex = 0;
    } else if (event.key === 'End') {
      nextIndex = dimensionTabs.length - 1;
    }
    if (nextIndex === null) return;
    const nextTab = dimensionTabs[nextIndex];
    if (!nextTab) return;
    event.preventDefault();
    setActiveTab(nextTab.key);
    tabRefs.current[nextTab.key]?.focus();
  };

  return (
    <div className="space-y-6">
      {/* Section 1 — Header & Action Bar */}
      <div className="flex flex-col gap-4 xl:flex-row xl:items-end xl:justify-between">
        <div>
          <h1 className="text-2xl font-semibold tracking-tight text-cream">
            {t('intelligence.title')}
          </h1>
          <p className="mt-1 text-sm text-mist">
            {t('intelligence.subtitle', {
              account: selectedAccount.accountName,
              tz: timeZone,
            })}
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-2.5">
          {/* Date Range Segmented Control */}
          <div
            role="group"
            aria-label={t('intelligence.dateRangeAria')}
            className="inline-flex rounded-[6px] border border-hairline-strong bg-abyss p-0.5 text-xs"
          >
            {rangeOptions.map((option) => (
              <button
                key={option.value}
                type="button"
                aria-pressed={range === option.value}
                onClick={() => setRange(option.value)}
                className={`rounded-[4px] px-2.5 py-1.5 font-medium transition-colors ${
                  range === option.value
                    ? 'bg-deck text-cream'
                    : 'text-mist hover:text-cream'
                }`}
              >
                {option.label}
              </button>
            ))}
          </div>

          <Button
            variant="secondary"
            size="md"
            disabled={refreshMutation.isPending}
            onClick={() => refreshMutation.mutate(selectedAccountId)}
          >
            <RefreshCw
              className={`h-3.5 w-3.5 ${refreshMutation.isPending ? 'animate-spin' : ''}`}
            />
            {refreshMutation.isPending
              ? t('intelligence.rebuildingMart')
              : t('intelligence.rebuildMartBtn')}
          </Button>

          <Button
            variant="primary"
            size="md"
            disabled={exportingFormat !== null}
            onClick={() => void handleExport('csv')}
          >
            <Download className="h-3.5 w-3.5" />
            {exportingFormat === 'csv'
              ? t('intelligence.exporting')
              : t('intelligence.exportCsvBtn')}
          </Button>

          <Button
            variant="secondary"
            size="md"
            disabled={exportingFormat !== null}
            onClick={() => void handleExport('json')}
          >
            <FileJson className="h-3.5 w-3.5" />
            {exportingFormat === 'json'
              ? t('intelligence.exporting')
              : t('intelligence.exportJsonBtn')}
          </Button>
        </div>
      </div>

      {/* Section 2 — Medallion Warehouse & Data Quality Observatory */}
      {qualityQuery.isLoading ? (
        <QualityObservatorySkeleton label={t('intelligence.medallionHeading')} />
      ) : qualityQuery.isError ? (
        <ErrorBanner
          error={qualityQuery.error}
          title={t('intelligence.errorQuality')}
          onRetry={() => void qualityQuery.refetch()}
        />
      ) : quality ? (
        <section className="surface-card overflow-hidden">
          {/* Observatory Header */}
          <div className="flex flex-col gap-4 border-b border-hairline px-6 py-5 sm:flex-row sm:items-center sm:justify-between">
            <div className="min-w-0">
              <div className="flex flex-wrap items-center gap-2.5">
                <h2 className="text-base font-semibold text-cream">
                  {t('intelligence.medallionHeading')}
                </h2>
                <StatusBadge
                  label={
                    quality.reconciliationPassed
                      ? t('intelligence.reconciledBadge')
                      : t('intelligence.driftBadge')
                  }
                  tone={quality.reconciliationPassed ? 'profit' : 'loss'}
                />
              </div>
              <p className="mt-1 text-xs text-mist">
                {t('intelligence.medallionSubtitle')}
              </p>
            </div>

            <div className="shrink-0 sm:text-right">
              <p className="text-xs text-slate-muted">
                {t('intelligence.qualityScoreLabel')}
              </p>
              <p className="mt-0.5 flex items-baseline gap-1 sm:justify-end">
                <span
                  className={`num text-3xl font-semibold tracking-tight ${scoreTextClass(quality.overallQualityScore)}`}
                >
                  {formatDecimalString(quality.overallQualityScore, 1)}
                </span>
                <span className="num text-xs font-medium text-slate-muted">/ 100</span>
              </p>
            </div>
          </div>

          {/* 3-Stage Medallion Pipeline (Bronze -> Silver -> Gold) */}
          <div className="grid grid-cols-1 items-stretch gap-3 px-6 py-5 lg:grid-cols-[1fr_auto_1fr_auto_1fr]">
            {/* Bronze Stage */}
            <div className="flex min-w-0 flex-col justify-between rounded-[8px] border border-hairline bg-abyss/50 p-4">
              <div>
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <div className="flex items-center gap-2">
                    <span className="inline-flex h-7 w-7 items-center justify-center rounded-[6px] border border-amber-warn/35 bg-amber-warn/12 text-amber-warn">
                      <Layers className="h-3.5 w-3.5" />
                    </span>
                    <span className="text-sm font-semibold text-cream">
                      {t('intelligence.bronzeLayer')}
                    </span>
                  </div>
                  <span className="num max-w-full truncate rounded bg-deck px-2 py-0.5 text-[11px] text-slate-muted">
                    {t('intelligence.bronzeTable')}
                  </span>
                </div>
                <p className="num mt-3 text-base font-semibold text-cream">
                  {t('intelligence.bronzeRows', { count: quality.bronzeDealCount })}
                </p>
              </div>

              <dl className="mt-4 space-y-1.5 border-t border-hairline/70 pt-3 text-xs">
                <div className="flex items-center justify-between gap-2">
                  <dt className="text-slate-muted">{t('intelligence.bronzeNetPnl')}</dt>
                  <dd
                    className={`num font-medium ${pnlColorClass(quality.bronzeNetPnl)}`}
                  >
                    {formatMoney(quality.bronzeNetPnl, qualityCurrency, {
                      signed: true,
                    })}
                  </dd>
                </div>
                <div className="flex items-center justify-between gap-2">
                  <dt className="text-slate-muted">{t('intelligence.lastSync')}</dt>
                  <dd className="num text-mist">
                    {formatUtcTimestamp(quality.lastSyncAtUtc, timeZone, intlLocale)}
                  </dd>
                </div>
              </dl>
            </div>

            {/* Arrow Bronze -> Silver */}
            <div
              className="flex items-center justify-center py-0.5 text-slate-muted lg:px-0.5"
              aria-hidden="true"
            >
              <ArrowRight className="h-4 w-4 rotate-90 lg:rotate-0" />
            </div>

            {/* Silver Stage */}
            <div className="flex min-w-0 flex-col justify-between rounded-[8px] border border-hairline bg-abyss/50 p-4">
              <div>
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <div className="flex items-center gap-2">
                    <span className="inline-flex h-7 w-7 items-center justify-center rounded-[6px] border border-cashflow/35 bg-cashflow/12 text-cashflow">
                      <GitBranch className="h-3.5 w-3.5" />
                    </span>
                    <span className="text-sm font-semibold text-cream">
                      {t('intelligence.silverLayer')}
                    </span>
                  </div>
                  <span className="num max-w-full truncate rounded bg-deck px-2 py-0.5 text-[11px] text-slate-muted">
                    {t('intelligence.silverTable')}
                  </span>
                </div>
                <p className="num mt-3 text-base font-semibold text-cream">
                  {t('intelligence.silverRows', {
                    trades: quality.silverTradeCount,
                    allocs: quality.allocationRowCount,
                  })}
                </p>
              </div>

              <dl className="mt-4 space-y-1.5 border-t border-hairline/70 pt-3 text-xs">
                <div className="flex items-center justify-between gap-2">
                  <dt className="text-slate-muted">{t('intelligence.silverNetPnl')}</dt>
                  <dd
                    className={`num font-medium ${pnlColorClass(quality.silverNetPnl)}`}
                  >
                    {formatMoney(quality.silverNetPnl, qualityCurrency, {
                      signed: true,
                    })}
                  </dd>
                </div>
                <div className="flex items-center justify-between gap-2">
                  <dt className="text-slate-muted">
                    {t('intelligence.unallocatedDeals')}
                  </dt>
                  <dd
                    className={`num font-medium ${
                      quality.unallocatedTradingDeals > 0
                        ? 'text-amber-warn'
                        : 'text-cream'
                    }`}
                  >
                    {quality.unallocatedTradingDeals}
                  </dd>
                </div>
                <div className="flex items-center justify-between gap-2">
                  <dt className="text-slate-muted">
                    {t('intelligence.incompleteTrades')}
                  </dt>
                  <dd
                    className={`num font-medium ${
                      quality.incompleteTradeCount > 0
                        ? 'text-amber-warn'
                        : 'text-cream'
                    }`}
                  >
                    {quality.incompleteTradeCount}
                  </dd>
                </div>
              </dl>
            </div>

            {/* Arrow Silver -> Gold */}
            <div
              className="flex items-center justify-center py-0.5 text-slate-muted lg:px-0.5"
              aria-hidden="true"
            >
              <ArrowRight className="h-4 w-4 rotate-90 lg:rotate-0" />
            </div>

            {/* Gold Stage */}
            <div className="flex min-w-0 flex-col justify-between rounded-[8px] border border-harbor/35 bg-abyss/50 p-4">
              <div>
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <div className="flex items-center gap-2">
                    <span className="inline-flex h-7 w-7 items-center justify-center rounded-[6px] border border-harbor/45 bg-harbor/15 text-seafoam">
                      <Database className="h-3.5 w-3.5" />
                    </span>
                    <span className="text-sm font-semibold text-cream">
                      {t('intelligence.goldLayer')}
                    </span>
                  </div>
                  <span className="num max-w-full truncate rounded bg-deck px-2 py-0.5 text-[11px] text-slate-muted">
                    {t('intelligence.goldTable')}
                  </span>
                </div>
                <p className="num mt-3 text-base font-semibold text-cream">
                  {t('intelligence.goldRows', { days: quality.goldDailyRowCount })}
                </p>
              </div>

              <dl className="mt-4 space-y-1.5 border-t border-hairline/70 pt-3 text-xs">
                <div className="flex items-center justify-between gap-2">
                  <dt className="text-slate-muted">
                    {t('intelligence.reconciliationDiff')}
                  </dt>
                  <dd
                    className={`num font-semibold ${reconciliationDiffClass(
                      quality.reconciliationDiff,
                      quality.reconciliationPassed,
                    )}`}
                  >
                    {formatMoney(quality.reconciliationDiff, qualityCurrency, {
                      signed: true,
                    })}
                  </dd>
                </div>
                <div className="flex items-center justify-between gap-2">
                  <dt className="text-slate-muted">
                    {t('intelligence.lastMartRefresh')}
                  </dt>
                  <dd className="num text-mist">
                    {formatUtcTimestamp(
                      quality.lastMartRefreshAtUtc,
                      timeZone,
                      intlLocale,
                    )}
                  </dd>
                </div>
              </dl>
            </div>
          </div>

          {/* 4 Weighted Score Progress Bars */}
          <div className="grid gap-4 border-t border-hairline bg-abyss/35 px-6 py-4 sm:grid-cols-2 lg:grid-cols-4">
            {(
              [
                {
                  key: 'accuracy',
                  label: t('intelligence.scoreAccuracy'),
                  weight: '35%',
                  raw: quality.accuracyScore,
                },
                {
                  key: 'lineage',
                  label: t('intelligence.scoreLineage'),
                  weight: '25%',
                  raw: quality.lineageScore,
                },
                {
                  key: 'completeness',
                  label: t('intelligence.scoreCompleteness'),
                  weight: '20%',
                  raw: quality.completenessScore,
                },
                {
                  key: 'freshness',
                  label: t('intelligence.scoreFreshness'),
                  weight: '20%',
                  raw: quality.freshnessScore,
                },
              ] as const
            ).map((pillar) => {
              const pct = percentStringToSegments(pillar.raw, 100);
              return (
                <div key={pillar.key} className="space-y-1.5">
                  <div className="flex items-center justify-between gap-2 text-xs">
                    <span className="text-mist">
                      {pillar.label}
                      {!pillar.label.includes('%') ? (
                        <span className="num ml-1 text-[11px] text-slate-muted">
                          ({pillar.weight})
                        </span>
                      ) : null}
                    </span>
                    <span
                      className={`num font-semibold ${scoreTextClass(pillar.raw)}`}
                    >
                      {formatDecimalString(pillar.raw, 1)}
                    </span>
                  </div>
                  <div
                    role="progressbar"
                    aria-label={pillar.label}
                    aria-valuenow={pct}
                    aria-valuemin={0}
                    aria-valuemax={100}
                    className="h-2 w-full overflow-hidden rounded-full bg-deck"
                  >
                    <div
                      className={`h-full rounded-full transition-all duration-300 ${scoreBarFillClass(pct)}`}
                      style={{ width: `${pct}%` }}
                    />
                  </div>
                </div>
              );
            })}
          </div>

          {/* Collapsible Recent Audit Snapshots */}
          <div className="border-t border-hairline">
            <button
              type="button"
              aria-expanded={snapshotsOpen}
              onClick={() => setSnapshotsOpen((prev) => !prev)}
              className="flex w-full items-center justify-between px-6 py-3 text-xs font-medium text-seafoam transition-colors hover:bg-deck/45 hover:text-cream"
            >
              <span>
                {t('intelligence.recentSnapshotsToggle', {
                  count: quality.recentSnapshots.length,
                })}
              </span>
              {snapshotsOpen ? (
                <ChevronUp className="h-4 w-4" />
              ) : (
                <ChevronDown className="h-4 w-4" />
              )}
            </button>

            {snapshotsOpen ? (
              quality.recentSnapshots.length === 0 ? (
                <p className="border-t border-hairline px-6 py-6 text-center text-xs text-mist">
                  {t('intelligence.noSnapshotsYet')}
                </p>
              ) : (
                <div className="overflow-x-auto border-t border-hairline">
                  <table className="w-full border-collapse text-left text-xs">
                    <thead>
                      <tr className="border-b border-hairline bg-deck/65 font-medium text-slate-muted">
                        <th className="px-6 py-2.5">{t('intelligence.snapTime')}</th>
                        <th className="px-3 py-2.5 text-right">
                          {t('intelligence.snapCounts')}
                        </th>
                        <th className="px-3 py-2.5 text-right">
                          {t('intelligence.snapDiff')}
                        </th>
                        <th className="px-3 py-2.5 text-right">
                          {t('intelligence.snapCompleteness')}
                        </th>
                        <th className="px-6 py-2.5 text-right">
                          {t('intelligence.snapScore')}
                        </th>
                      </tr>
                    </thead>
                    <tbody className="divide-y divide-hairline">
                      {quality.recentSnapshots.map((snap) => (
                        <tr
                          key={snap.id}
                          className="transition-colors hover:bg-deck/40"
                        >
                          <td className="num whitespace-nowrap px-6 py-2.5 text-mist">
                            {formatUtcTimestamp(
                              snap.evaluatedAtUtc,
                              timeZone,
                              intlLocale,
                            )}
                          </td>
                          <td className="num whitespace-nowrap px-3 py-2.5 text-right text-cream">
                            {snap.bronzeDealCount} / {snap.silverTradeCount} /{' '}
                            {snap.goldDailyRowCount}
                          </td>
                          <td
                            className={`num whitespace-nowrap px-3 py-2.5 text-right font-medium ${reconciliationDiffClass(
                              snap.reconciliationDiff,
                              snap.reconciliationPassed,
                            )}`}
                          >
                            {formatMoney(snap.reconciliationDiff, qualityCurrency, {
                              signed: true,
                            })}
                          </td>
                          <td className="num whitespace-nowrap px-3 py-2.5 text-right text-mist">
                            {formatPercent(snap.journalCompletenessPct, 1)}
                          </td>
                          <td
                            className={`num whitespace-nowrap px-6 py-2.5 text-right font-semibold ${scoreTextClass(snap.overallQualityScore)}`}
                          >
                            {formatDecimalString(snap.overallQualityScore, 1)}
                          </td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              )
            ) : null}
          </div>
        </section>
      ) : null}

      {/* Sections 3, 4, 5 — Quantitative KPIs, BI Slicer, Heatmap & Behavioral Anomalies */}
      {overviewQuery.isLoading ? (
        <IntelligenceOverviewSkeleton label={t('intelligence.loadingOverview')} />
      ) : overviewQuery.isError ? (
        <ErrorBanner
          error={overviewQuery.error}
          title={t('intelligence.errorOverview')}
          onRetry={() => void overviewQuery.refetch()}
        />
      ) : overview ? (
        <>
          {/* Section 3 — Quantitative Risk-Adjusted KPI Strip */}
          <section className="surface-card overflow-hidden">
            <div className="flex flex-col gap-2 border-b border-hairline px-6 py-4 sm:flex-row sm:items-center sm:justify-between">
              <div>
                <h2 className="text-base font-semibold text-cream">
                  {t('intelligence.quantHeading')}
                </h2>
                <p className="mt-0.5 text-xs text-mist">
                  {t('intelligence.quantSubtitle', {
                    count: overview.quant.closedTradeCount,
                  })}
                </p>
              </div>
              <div className="flex flex-wrap items-center gap-4 text-xs">
                <span className="text-slate-muted">
                  {t('intelligence.colNetPnl')}:{' '}
                  <span
                    className={`num font-semibold ${pnlColorClass(overview.quant.netPnl)}`}
                  >
                    {formatMoney(overview.quant.netPnl, currency, { signed: true })}
                  </span>
                </span>
                <span className="text-slate-muted">
                  {t('intelligence.colWinRate')}:{' '}
                  <span className="num font-semibold text-cream">
                    {formatPercent(overview.quant.winRatePct, 1)}
                  </span>
                </span>
              </div>
            </div>

            <div className="grid grid-cols-2 gap-px bg-hairline lg:grid-cols-4">
              {/* 1. Sharpe Ratio */}
              <div className="bg-hull px-5 py-4">
                <p className="text-xs text-slate-muted">
                  {t('intelligence.metricSharpe')}
                </p>
                <p
                  className={`num mt-1.5 text-xl font-semibold tracking-tight ${
                    overview.quant.tradeSharpeRatio !== null
                      ? pnlColorClass(overview.quant.tradeSharpeRatio)
                      : 'text-slate-muted'
                  }`}
                >
                  {overview.quant.tradeSharpeRatio !== null
                    ? formatDecimalString(overview.quant.tradeSharpeRatio, 2)
                    : '—'}
                </p>
              </div>

              {/* 2. Sortino Ratio */}
              <div className="bg-hull px-5 py-4">
                <p className="text-xs text-slate-muted">
                  {t('intelligence.metricSortino')}
                </p>
                <p
                  className={`num mt-1.5 text-xl font-semibold tracking-tight ${
                    overview.quant.tradeSortinoRatio !== null
                      ? pnlColorClass(overview.quant.tradeSortinoRatio)
                      : 'text-slate-muted'
                  }`}
                >
                  {overview.quant.tradeSortinoRatio !== null
                    ? formatDecimalString(overview.quant.tradeSortinoRatio, 2)
                    : '—'}
                </p>
              </div>

              {/* 3. Payoff Ratio */}
              <div className="bg-hull px-5 py-4">
                <p className="text-xs text-slate-muted">
                  {t('intelligence.metricPayoff')}
                </p>
                <p
                  className={`num mt-1.5 text-xl font-semibold tracking-tight ${
                    overview.quant.payoffRatio !== null
                      ? 'text-cream'
                      : 'text-slate-muted'
                  }`}
                >
                  {overview.quant.payoffRatio !== null
                    ? formatDecimalString(overview.quant.payoffRatio, 2)
                    : '—'}
                </p>
              </div>

              {/* 4. Kelly % */}
              <div className="bg-hull px-5 py-4">
                <p className="text-xs text-slate-muted">
                  {t('intelligence.metricKelly')}
                </p>
                <p
                  className={`num mt-1.5 text-xl font-semibold tracking-tight ${
                    overview.quant.kellyFractionPct !== null
                      ? pnlColorClass(overview.quant.kellyFractionPct)
                      : 'text-slate-muted'
                  }`}
                >
                  {overview.quant.kellyFractionPct !== null
                    ? formatPercent(overview.quant.kellyFractionPct, 1)
                    : '—'}
                </p>
                <p className="num mt-1 text-xs text-slate-muted">
                  {t('intelligence.metricHalfKelly', {
                    value:
                      overview.quant.halfKellyFractionPct !== null
                        ? formatPercent(overview.quant.halfKellyFractionPct, 1)
                        : '—',
                  })}
                </p>
              </div>

              {/* 5. Recovery Factor */}
              <div className="bg-hull px-5 py-4">
                <p className="text-xs text-slate-muted">
                  {t('intelligence.metricRecovery')}
                </p>
                <p
                  className={`num mt-1.5 text-xl font-semibold tracking-tight ${
                    overview.quant.recoveryFactor !== null
                      ? pnlColorClass(overview.quant.recoveryFactor)
                      : 'text-slate-muted'
                  }`}
                >
                  {overview.quant.recoveryFactor !== null
                    ? formatDecimalString(overview.quant.recoveryFactor, 2)
                    : '—'}
                </p>
              </div>

              {/* 6. Cost Drag % */}
              <div className="bg-hull px-5 py-4">
                <p className="text-xs text-slate-muted">
                  {t('intelligence.metricCostDrag')}
                </p>
                <p
                  className={`num mt-1.5 text-xl font-semibold tracking-tight ${
                    overview.quant.costDragPct !== null
                      ? 'text-amber-warn'
                      : 'text-slate-muted'
                  }`}
                >
                  {overview.quant.costDragPct !== null
                    ? formatPercent(overview.quant.costDragPct, 1)
                    : '—'}
                </p>
                <p className="num mt-1 text-xs text-slate-muted">
                  {t('intelligence.costTotalHint', {
                    amount: formatMoney(overview.quant.totalCostAbs, currency),
                  })}
                </p>
              </div>

              {/* 7. Max Streaks */}
              <div className="bg-hull px-5 py-4">
                <p className="text-xs text-slate-muted">
                  {t('intelligence.metricStreaks')}
                </p>
                <p className="num mt-1.5 text-xl font-semibold tracking-tight">
                  <span
                    className={
                      overview.quant.maxWinStreak > 0
                        ? 'text-profit'
                        : 'text-slate-muted'
                    }
                  >
                    {overview.quant.maxWinStreak > 0
                      ? `+${overview.quant.maxWinStreak}`
                      : '0'}
                  </span>
                  <span className="text-slate-muted"> / </span>
                  <span
                    className={
                      overview.quant.maxLossStreak > 0
                        ? 'text-loss'
                        : 'text-slate-muted'
                    }
                  >
                    {overview.quant.maxLossStreak > 0
                      ? `-${overview.quant.maxLossStreak}`
                      : '0'}
                  </span>
                </p>
                <p className="mt-1 text-xs text-slate-muted">
                  {t('intelligence.streakDetail', {
                    win: overview.quant.maxWinStreak,
                    loss: overview.quant.maxLossStreak,
                  })}
                </p>
              </div>

              {/* 8. Avg Hold Time */}
              <div className="bg-hull px-5 py-4">
                <p className="text-xs text-slate-muted">
                  {t('intelligence.metricAvgHold')}
                </p>
                <p
                  className={`num mt-1.5 text-xl font-semibold tracking-tight ${
                    overview.quant.closedTradeCount > 0
                      ? 'text-cream'
                      : 'text-slate-muted'
                  }`}
                >
                  {overview.quant.closedTradeCount > 0
                    ? formatHoldingDuration(overview.quant.avgHoldingSeconds)
                    : '—'}
                </p>
              </div>
            </div>
          </section>

          {/* Section 4 — Multi-Dimensional BI Slicer */}
          <section className="surface-card overflow-hidden">
            <div className="flex flex-col gap-3 border-b border-hairline px-6 py-4 lg:flex-row lg:items-center lg:justify-between">
              <div>
                <h2 className="text-base font-semibold text-cream">
                  {t('intelligence.slicerHeading')}
                </h2>
                <p className="mt-0.5 text-xs text-mist">
                  {t('intelligence.slicerSubtitle')}
                </p>
              </div>

              <div
                role="tablist"
                aria-label={t('intelligence.slicerHeading')}
                className="inline-flex flex-wrap rounded-[6px] border border-hairline-strong bg-abyss p-0.5 text-xs"
              >
                {dimensionTabs.map((tab, idx) => (
                  <button
                    key={tab.key}
                    ref={(el) => {
                      tabRefs.current[tab.key] = el;
                    }}
                    id={`intelligence-tab-${tab.key}`}
                    type="button"
                    role="tab"
                    aria-selected={activeTab === tab.key}
                    aria-controls={`intelligence-tabpanel-${tab.key}`}
                    tabIndex={activeTab === tab.key ? 0 : -1}
                    onClick={() => setActiveTab(tab.key)}
                    onKeyDown={(e) => handleDimensionTabKeyDown(e, idx)}
                    className={`rounded-[4px] px-3 py-1.5 font-medium transition-colors ${
                      activeTab === tab.key
                        ? 'bg-deck text-cream'
                        : 'text-mist hover:text-cream'
                    }`}
                  >
                    {tab.label}
                  </button>
                ))}
              </div>
            </div>

            <div
              id={`intelligence-tabpanel-${activeTab}`}
              role="tabpanel"
              aria-labelledby={`intelligence-tab-${activeTab}`}
              tabIndex={0}
              className="focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-inset focus-visible:ring-seafoam/60"
            >
              <DimensionAttributionChart
                slices={activeSlices}
                currency={currency}
                formatSliceKey={formatSliceKey}
              />
            </div>
          </section>

          {/* Section 5 — Time-of-Day Heatmap + Behavioral Anomaly Diagnostics */}
          <IntelligenceHeatmap
            cells={overview.heatmap}
            currency={currency}
            timezone={timeZone}
          />

          <section className="surface-card overflow-hidden">
            <div className="border-b border-hairline px-6 py-4">
              <h2 className="text-base font-semibold text-cream">
                {t('intelligence.anomaliesHeading')}
              </h2>
              <p className="mt-0.5 text-xs text-mist">
                {t('intelligence.anomaliesSubtitle')}
              </p>
            </div>

            {/* 3 Behavioral Diagnostic Cards */}
            <div className="grid gap-4 p-6 md:grid-cols-3">
              {/* Revenge Trading */}
              <div
                className={`flex flex-col justify-between rounded-[8px] border border-hairline border-l-3 bg-abyss/45 p-4 ${
                  overview.anomalies.revengeTradeCount > 0
                    ? 'border-l-loss'
                    : 'border-l-hairline-strong'
                }`}
              >
                <div>
                  <div className="flex items-start justify-between gap-2">
                    <div className="flex items-center gap-2">
                      <Flame className="h-4 w-4 shrink-0 text-loss" />
                      <h3 className="text-sm font-semibold text-cream">
                        {t('intelligence.revengeTitle')}
                      </h3>
                    </div>
                    <span className="num rounded bg-deck px-2 py-0.5 text-xs font-semibold text-cream">
                      {overview.anomalies.revengeTradeCount}
                    </span>
                  </div>
                  <p className="mt-1.5 text-xs leading-relaxed text-mist">
                    {t('intelligence.revengeDesc')}
                  </p>
                </div>

                <div className="mt-4 border-t border-hairline/70 pt-3">
                  <p
                    className={`num text-xl font-semibold tracking-tight ${pnlColorClass(overview.anomalies.revengeNetPnl)}`}
                  >
                    {formatMoney(overview.anomalies.revengeNetPnl, currency, {
                      signed: true,
                    })}
                  </p>
                  <p className="num mt-1 text-xs text-slate-muted">
                    {t('intelligence.nonRevengeCompare', {
                      amount: formatMoney(
                        overview.anomalies.nonRevengeNetPnl,
                        currency,
                        { signed: true },
                      ),
                    })}
                  </p>
                </div>
              </div>

              {/* Lot-Size Spikes */}
              <div
                className={`flex flex-col justify-between rounded-[8px] border border-hairline border-l-3 bg-abyss/45 p-4 ${
                  overview.anomalies.lotSpikeCount > 0
                    ? 'border-l-amber-warn'
                    : 'border-l-hairline-strong'
                }`}
              >
                <div>
                  <div className="flex items-start justify-between gap-2">
                    <div className="flex items-center gap-2">
                      <Scale className="h-4 w-4 shrink-0 text-amber-warn" />
                      <h3 className="text-sm font-semibold text-cream">
                        {t('intelligence.lotSpikeTitle')}
                      </h3>
                    </div>
                    <span className="num rounded bg-deck px-2 py-0.5 text-xs font-semibold text-cream">
                      {overview.anomalies.lotSpikeCount}
                    </span>
                  </div>
                  <p className="mt-1.5 text-xs leading-relaxed text-mist">
                    {t('intelligence.lotSpikeDesc')}
                  </p>
                </div>

                <div className="mt-4 border-t border-hairline/70 pt-3">
                  <p
                    className={`num text-xl font-semibold tracking-tight ${pnlColorClass(overview.anomalies.lotSpikeNetPnl)}`}
                  >
                    {formatMoney(overview.anomalies.lotSpikeNetPnl, currency, {
                      signed: true,
                    })}
                  </p>
                </div>
              </div>

              {/* Overtrading Days */}
              <div
                className={`flex flex-col justify-between rounded-[8px] border border-hairline border-l-3 bg-abyss/45 p-4 ${
                  overview.anomalies.overtradingDayCount > 0
                    ? 'border-l-cashflow'
                    : 'border-l-hairline-strong'
                }`}
              >
                <div>
                  <div className="flex items-start justify-between gap-2">
                    <div className="flex items-center gap-2">
                      <Activity className="h-4 w-4 shrink-0 text-cashflow" />
                      <h3 className="text-sm font-semibold text-cream">
                        {t('intelligence.overtradingTitle')}
                      </h3>
                    </div>
                    <span className="num rounded bg-deck px-2 py-0.5 text-xs font-semibold text-cream">
                      {overview.anomalies.overtradingDayCount}
                    </span>
                  </div>
                  <p className="mt-1.5 text-xs leading-relaxed text-mist">
                    {t('intelligence.overtradingDesc', {
                      median: formatDecimalString(
                        overview.anomalies.medianDailyTrades,
                        1,
                      ),
                    })}
                  </p>
                </div>

                <div className="mt-4 border-t border-hairline/70 pt-3">
                  <p
                    className={`num text-xl font-semibold tracking-tight ${pnlColorClass(overview.anomalies.overtradingNetPnl)}`}
                  >
                    {formatMoney(overview.anomalies.overtradingNetPnl, currency, {
                      signed: true,
                    })}
                  </p>
                </div>
              </div>
            </div>

            {/* Flagged Trade Samples */}
            <div className="border-t border-hairline">
              <div className="flex items-center justify-between border-b border-hairline bg-deck/45 px-6 py-3">
                <h3 className="text-xs font-semibold tracking-wide text-cream">
                  {t('intelligence.flaggedTradesHeading')}
                </h3>
                <span className="num text-xs text-slate-muted">
                  {overview.anomalies.flaggedSamples.length}
                </span>
              </div>

              {overview.anomalies.flaggedSamples.length === 0 ? (
                <p className="px-6 py-8 text-center text-xs text-mist">
                  {t('intelligence.flaggedTradesEmpty')}
                </p>
              ) : (
                <ul className="divide-y divide-hairline">
                  {overview.anomalies.flaggedSamples.map((sample, idx) => {
                    const badge = getAnomalyBadge(sample.anomalyType);
                    return (
                      <li key={`${sample.tradeId}-${sample.anomalyType}-${idx}`}>
                        <Link
                          to={`/trades/${sample.tradeId}`}
                          className="group flex flex-col gap-2.5 px-6 py-3.5 transition-colors hover:bg-deck/60 sm:flex-row sm:items-center sm:justify-between"
                        >
                          <div className="min-w-0 space-y-1">
                            <div className="flex flex-wrap items-center gap-2">
                              <StatusBadge label={badge.label} tone={badge.tone} />
                              <span className="text-sm font-semibold text-cream group-hover:text-seafoam">
                                {sample.symbol}
                              </span>
                              {sample.direction ? (
                                <StatusBadge
                                  label={
                                    sample.direction === 'LONG'
                                      ? t('common.long')
                                      : sample.direction === 'SHORT'
                                        ? t('common.short')
                                        : sample.direction
                                  }
                                  tone={
                                    sample.direction === 'LONG' ? 'teal' : 'neutral'
                                  }
                                />
                              ) : null}
                              <span className="num text-xs text-slate-muted">
                                {formatUtcTimestamp(
                                  sample.closedAtUtc ?? sample.openedAtUtc,
                                  timeZone,
                                  intlLocale,
                                )}
                              </span>
                              {sample.openedVolume ? (
                                <span className="num text-xs text-slate-muted">
                                  {formatDecimalString(sample.openedVolume, 2)}
                                </span>
                              ) : null}
                            </div>
                            <p className="max-w-[75ch] text-xs leading-relaxed text-mist">
                              {formatAnomalyReason(sample)}
                            </p>
                          </div>

                          <div className="flex shrink-0 items-center justify-between gap-4 sm:justify-end">
                            <span
                              className={`num text-sm font-semibold ${pnlColorClass(sample.realizedNetPnl)}`}
                            >
                              {formatMoney(sample.realizedNetPnl, currency, {
                                signed: true,
                              })}
                            </span>
                            <span className="inline-flex items-center gap-1 text-xs font-medium text-seafoam group-hover:underline">
                              {t('intelligence.viewTradeLink')}
                              <ArrowUpRight className="h-3.5 w-3.5" />
                            </span>
                          </div>
                        </Link>
                      </li>
                    );
                  })}
                </ul>
              )}
            </div>
          </section>
        </>
      ) : null}
    </div>
  );
}
