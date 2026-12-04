import { useEffect, useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import {
  ChevronLeft,
  ChevronRight,
  ExternalLink,
  X,
} from 'lucide-react';
import { useAccount } from '../context/AccountContext';
import { usePreferences } from '../context/PreferencesContext';
import { apiClient } from '../lib/apiClient';
import {
  buildMondayFirstCalendarWeeks,
  getCurrentYearMonthInTimezone,
  getTodayDateKeyInTimezone,
} from '../lib/calendarGrid';
import {
  formatDecimalString,
  formatMoney,
  formatPercent,
  formatUtcTimestamp,
  getDecimalSign,
  pnlColorClass,
} from '../lib/formatters';
import type { TranslationKey } from '../lib/i18n';
import { Button } from '../components/ui/Button';
import { CalendarSkeleton, TableSkeleton } from '../components/ui/Skeleton';
import {
  EmptyState,
  ErrorBanner,
  StatusBadge,
} from '../components/ui/States';
import type { DailyCalendarPnl } from '../types/analytics';

const WEEKDAY_KEYS: readonly TranslationKey[] = [
  'calendar.weekday.mon',
  'calendar.weekday.tue',
  'calendar.weekday.wed',
  'calendar.weekday.thu',
  'calendar.weekday.fri',
  'calendar.weekday.sat',
  'calendar.weekday.sun',
];

function formatMonthHeading(year: number, month: number, locale: string): string {
  const utcDate = new Date(Date.UTC(year, month - 1, 15));
  return new Intl.DateTimeFormat(locale, {
    month: 'long',
    year: 'numeric',
    timeZone: 'UTC',
  }).format(utcDate);
}

function formatDayHeading(dateKey: string, locale: string): string {
  const [yStr, mStr, dStr] = dateKey.split('-');
  const y = Number.parseInt(yStr ?? '2026', 10);
  const m = Number.parseInt(mStr ?? '1', 10);
  const d = Number.parseInt(dStr ?? '1', 10);
  const utcDate = new Date(Date.UTC(y, m - 1, d, 12));
  return new Intl.DateTimeFormat(locale, {
    weekday: 'long',
    day: '2-digit',
    month: 'short',
    year: 'numeric',
    timeZone: 'UTC',
  }).format(utcDate);
}

export function CalendarPage() {
  const { t, intlLocale, language } = usePreferences();
  const {
    selectedAccount,
    selectedAccountId,
    isLoading: accountsLoading,
    isError: accountsError,
    error: accountsErrorObj,
    refetch: refetchAccounts,
  } = useAccount();

  const timeZone = selectedAccount?.timezone || 'UTC';
  const currency = selectedAccount?.currency || 'USD';
  const monthHeadingLocale =
    language === 'th' ? 'th-TH-u-ca-gregory' : 'en-US';

  const currentYm = useMemo(
    () => getCurrentYearMonthInTimezone(timeZone),
    [timeZone],
  );
  const todayDateKey = useMemo(
    () => getTodayDateKeyInTimezone(timeZone),
    [timeZone],
  );

  const [period, setPeriod] = useState<{ year: number; month: number }>(() =>
    getCurrentYearMonthInTimezone('UTC'),
  );
  const [selectedDateKey, setSelectedDateKey] = useState<string | null>(null);

  useEffect(() => {
    setPeriod(getCurrentYearMonthInTimezone(timeZone));
    setSelectedDateKey(null);
  }, [selectedAccountId, timeZone]);

  const calendarQuery = useQuery({
    queryKey: ['analytics-calendar', selectedAccountId, period.year, period.month],
    queryFn: () =>
      apiClient.analytics.getCalendar(selectedAccountId!, {
        year: period.year,
        month: period.month,
      }),
    enabled: Boolean(selectedAccountId),
    refetchInterval: 30_000,
  });

  const calendar = calendarQuery.data;

  const weeks = useMemo(
    () =>
      buildMondayFirstCalendarWeeks(
        period.year,
        period.month,
        calendar?.days ?? [],
        todayDateKey,
      ),
    [period.year, period.month, calendar?.days, todayDateKey],
  );

  const sortedActiveDays = useMemo(
    () =>
      [...(calendar?.days ?? [])].sort((a, b) => b.date.localeCompare(a.date)),
    [calendar?.days],
  );

  const selectedDayStats: DailyCalendarPnl | null = useMemo(() => {
    if (!selectedDateKey || !calendar) return null;
    return calendar.days.find((d) => d.date === selectedDateKey) ?? null;
  }, [selectedDateKey, calendar]);

  const dayTradesQuery = useQuery({
    queryKey: [
      'calendar-day-trades',
      selectedAccountId,
      selectedDayStats?.date,
      selectedDayStats?.dayStartUtc,
      selectedDayStats?.dayEndUtc,
    ],
    queryFn: () =>
      apiClient.trades.list({
        accountId: selectedAccountId!,
        status: 'CLOSED',
        from: selectedDayStats!.dayStartUtc,
        to: selectedDayStats!.dayEndUtc,
        page: 0,
        size: 100,
      }),
    enabled: Boolean(selectedAccountId && selectedDayStats),
  });

  const isCurrentMonth =
    period.year === currentYm.year && period.month === currentYm.month;

  const goToPreviousMonth = () => {
    setSelectedDateKey(null);
    setPeriod((prev) =>
      prev.month === 1
        ? { year: prev.year - 1, month: 12 }
        : { year: prev.year, month: prev.month - 1 },
    );
  };

  const goToNextMonth = () => {
    setSelectedDateKey(null);
    setPeriod((prev) =>
      prev.month === 12
        ? { year: prev.year + 1, month: 1 }
        : { year: prev.year, month: prev.month + 1 },
    );
  };

  const goToTodayMonth = () => {
    setSelectedDateKey(null);
    setPeriod(currentYm);
  };

  if (accountsLoading) {
    return <CalendarSkeleton />;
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
        description={t('calendar.emptyDesc')}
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

  const dayTrades = dayTradesQuery.data?.content ?? [];
  const monthHeading = formatMonthHeading(
    period.year,
    period.month,
    monthHeadingLocale,
  );

  return (
    <div className="space-y-6">
      {/* Header & Month Switcher (uniform h-9 controls) */}
      <div className="flex flex-col gap-4 sm:flex-row sm:items-end sm:justify-between">
        <div>
          <h1 className="text-2xl font-semibold tracking-tight text-cream">
            {t('calendar.title')}
          </h1>
          <p className="mt-1 text-sm text-mist">
            {t('calendar.subtitle', {
              account: selectedAccount.accountName,
              tz: timeZone,
            })}
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-2">
          <div className="inline-flex h-9 items-center rounded-[6px] border border-hairline-strong bg-hull px-1">
            <button
              type="button"
              onClick={goToPreviousMonth}
              aria-label={t('calendar.prevMonth')}
              className="inline-flex h-7 w-7 items-center justify-center rounded-[4px] text-mist transition-colors hover:bg-deck hover:text-cream"
            >
              <ChevronLeft className="h-4 w-4" />
            </button>
            <span className="min-w-[144px] px-3 text-center text-sm font-semibold text-cream">
              {monthHeading}
            </span>
            <button
              type="button"
              onClick={goToNextMonth}
              aria-label={t('calendar.nextMonth')}
              className="inline-flex h-7 w-7 items-center justify-center rounded-[4px] text-mist transition-colors hover:bg-deck hover:text-cream"
            >
              <ChevronRight className="h-4 w-4" />
            </button>
          </div>

          <Button
            variant="secondary"
            size="md"
            onClick={goToTodayMonth}
            disabled={isCurrentMonth}
          >
            {t('common.today')}
          </Button>
        </div>
      </div>

      {/* Monthly Summary Strip */}
      {calendarQuery.isLoading ? (
        <CalendarSkeleton />
      ) : calendarQuery.isError ? (
        <ErrorBanner
          error={calendarQuery.error}
          title={t('calendar.errorTitle')}
          onRetry={() => void calendarQuery.refetch()}
        />
      ) : calendar ? (
        <>
          <section className="surface-card grid grid-cols-2 divide-y divide-hairline overflow-hidden sm:grid-cols-4 sm:divide-x sm:divide-y-0">
            <div className="px-5 py-4">
              <p className="text-xs text-slate-muted">{t('calendar.monthlyNetPnl')}</p>
              <p
                className={`num mt-1 text-xl font-semibold ${pnlColorClass(calendar.monthlyNetPnl)}`}
              >
                {formatMoney(calendar.monthlyNetPnl, currency, { signed: true })}
              </p>
              <p className="num mt-0.5 text-xs text-slate-muted">
                {calendar.totalClosedTrades === 1
                  ? t('calendar.closedTradeSingular', {
                      count: calendar.totalClosedTrades,
                    })
                  : t('calendar.closedTradePlural', {
                      count: calendar.totalClosedTrades,
                    })}
              </p>
            </div>

            <div className="px-5 py-4">
              <p className="text-xs text-slate-muted">{t('calendar.tradingDays')}</p>
              <p className="num mt-1 text-xl font-semibold text-cream">
                {calendar.tradingDays}
              </p>
              <p className="num mt-0.5 text-xs text-slate-muted">
                <span className="text-profit">{calendar.winningDays}W</span> /{' '}
                <span className="text-loss">{calendar.losingDays}L</span>
                {calendar.breakevenDays > 0 ? ` / ${calendar.breakevenDays}BE` : ''}
              </p>
            </div>

            <div className="px-5 py-4">
              <p className="text-xs text-slate-muted">{t('calendar.bestDay')}</p>
              <p
                className={`num mt-1 text-xl font-semibold ${
                  calendar.bestDayPnl ? pnlColorClass(calendar.bestDayPnl) : 'text-mist'
                }`}
              >
                {calendar.bestDayPnl
                  ? formatMoney(calendar.bestDayPnl, currency, { signed: true })
                  : '—'}
              </p>
              <p className="mt-0.5 text-xs text-slate-muted">
                {t('calendar.highestDaily')}
              </p>
            </div>

            <div className="px-5 py-4">
              <p className="text-xs text-slate-muted">{t('calendar.worstDay')}</p>
              <p
                className={`num mt-1 text-xl font-semibold ${
                  calendar.worstDayPnl ? pnlColorClass(calendar.worstDayPnl) : 'text-mist'
                }`}
              >
                {calendar.worstDayPnl
                  ? formatMoney(calendar.worstDayPnl, currency, { signed: true })
                  : '—'}
              </p>
              <p className="mt-0.5 text-xs text-slate-muted">
                {t('calendar.lowestDaily')}
              </p>
            </div>
          </section>

          {/* Mobile Agenda List View (zero horizontal scrolling on phones) */}
          {sortedActiveDays.length > 0 ? (
            <section className="space-y-2.5 md:hidden">
              <div className="flex items-center justify-between px-0.5">
                <h2 className="text-sm font-semibold text-cream">
                  {t('calendar.mobileAgendaTitle', { month: monthHeading })}
                </h2>
                <span className="text-xs text-slate-muted">
                  {t('calendar.mobileTapHint')}
                </span>
              </div>
              <div className="space-y-2">
                {sortedActiveDays.map((day) => {
                  const sign = getDecimalSign(day.netPnl);
                  const isSelected = selectedDateKey === day.date;
                  const borderAccent =
                    sign === 'positive'
                      ? 'border-l-profit'
                      : sign === 'negative'
                        ? 'border-l-loss'
                        : 'border-l-slate-muted';

                  return (
                    <button
                      key={day.date}
                      type="button"
                      onClick={() =>
                        setSelectedDateKey((prev) =>
                          prev === day.date ? null : day.date,
                        )
                      }
                      aria-pressed={isSelected}
                      className={`surface-card flex w-full items-center justify-between gap-3 border-l-3 px-4 py-3.5 text-left transition-all ${borderAccent} ${
                        isSelected
                          ? 'ring-2 ring-seafoam/80'
                          : 'hover:bg-deck/45 active:scale-[0.995]'
                      }`}
                    >
                      <div className="min-w-0">
                        <p className="text-sm font-semibold text-cream">
                          {formatDayHeading(day.date, intlLocale)}
                        </p>
                        <p className="num mt-0.5 text-xs text-mist">
                          {day.tradeCount === 1
                            ? t('guardrails.tradeSingular', { count: day.tradeCount })
                            : t('guardrails.tradePlural', { count: day.tradeCount })}{' '}
                          · {day.winningTrades}W {day.losingTrades}L (
                          {formatPercent(day.winRatePct, 0)})
                        </p>
                      </div>
                      <span
                        className={`num shrink-0 text-base font-semibold ${pnlColorClass(day.netPnl)}`}
                      >
                        {formatMoney(day.netPnl, currency, { signed: true })}
                      </span>
                    </button>
                  );
                })}
              </div>
            </section>
          ) : null}

          {/* Desktop Monday–Sunday Calendar Grid + Weekly Total Column */}
          <section className="hidden overflow-x-auto pb-1 md:block">
            <div className="min-w-[820px] space-y-2.5">
              {/* Rounded Weekday Header Bar (Monday-first) */}
              <div className="surface-card grid grid-cols-[repeat(7,minmax(0,1fr))_118px] gap-2.5 px-2.5 py-3">
                {WEEKDAY_KEYS.map((key) => (
                  <div
                    key={key}
                    className="text-center text-sm font-semibold text-cream"
                  >
                    {t(key)}
                  </div>
                ))}
                <div className="border-l border-hairline pl-2 text-center text-sm font-semibold text-mist">
                  {t('calendar.weekHeader')}
                </div>
              </div>

              {/* Calendar Week Rows */}
              <div className="space-y-2.5">
                {weeks.map((week) => {
                  const weekSign = getDecimalSign(week.weeklyNetPnl);
                  return (
                    <div
                      key={week.weekIndex}
                      className="grid grid-cols-[repeat(7,minmax(0,1fr))_118px] gap-2.5"
                    >
                      {week.days.map((cell) => {
                        const stats = cell.stats;
                        const daySign = stats ? getDecimalSign(stats.netPnl) : 'zero';
                        const isSelected = selectedDateKey === cell.dateKey;

                        let cellSurface =
                          'border-hairline/55 bg-abyss/40 text-slate-muted/50';
                        if (cell.inCurrentMonth) {
                          if (!stats) {
                            cellSurface = 'border-hairline bg-hull/65 text-cream';
                          } else if (daySign === 'positive') {
                            cellSurface =
                              'border-profit/35 bg-profit/[0.11] text-cream hover:border-profit/65 hover:bg-profit/[0.16]';
                          } else if (daySign === 'negative') {
                            cellSurface =
                              'border-loss/35 bg-loss/[0.11] text-cream hover:border-loss/65 hover:bg-loss/[0.16]';
                          } else {
                            cellSurface =
                              'border-hairline-strong bg-deck/75 text-cream hover:border-seafoam/60';
                          }
                        }

                        const selectionRing = isSelected
                          ? 'ring-2 ring-seafoam/80 border-seafoam'
                          : cell.isToday && cell.inCurrentMonth
                            ? 'ring-1 ring-inset ring-harbor/75'
                            : '';

                        const content = (
                          <>
                            <div className="flex items-center justify-between gap-1">
                              <span
                                className={`num text-sm ${
                                  cell.inCurrentMonth
                                    ? 'font-semibold text-cream'
                                    : 'font-medium text-slate-muted/55'
                                }`}
                              >
                                {cell.dayNumberLabel}
                              </span>
                              {cell.isToday && cell.inCurrentMonth ? (
                                <span className="rounded bg-harbor/25 px-1.5 py-0.5 text-[11px] font-medium text-seafoam">
                                  {t('common.today')}
                                </span>
                              ) : null}
                            </div>

                            {stats ? (
                              <div className="mt-auto pt-3 text-left">
                                <p
                                  className={`num truncate text-base font-semibold tracking-tight ${pnlColorClass(stats.netPnl)}`}
                                >
                                  {formatMoney(stats.netPnl, currency, {
                                    signed: true,
                                  })}
                                </p>
                                <p className="num mt-1 text-xs text-mist">
                                  {stats.tradeCount === 1
                                    ? t('guardrails.tradeSingular', {
                                        count: stats.tradeCount,
                                      })
                                    : t('guardrails.tradePlural', {
                                        count: stats.tradeCount,
                                      })}
                                </p>
                                <p className="num mt-0.5 text-[11px] text-slate-muted">
                                  {stats.winningTrades}W {stats.losingTrades}L (
                                  {formatPercent(stats.winRatePct, 0)})
                                </p>
                              </div>
                            ) : null}
                          </>
                        );

                        if (stats) {
                          return (
                            <button
                              key={cell.dateKey}
                              type="button"
                              onClick={() =>
                                setSelectedDateKey((prev) =>
                                  prev === cell.dateKey ? null : cell.dateKey,
                                )
                              }
                              aria-pressed={isSelected}
                              className={`flex min-h-[116px] flex-col justify-between rounded-[8px] border p-3 text-left transition-all ${cellSurface} ${selectionRing}`}
                            >
                              {content}
                            </button>
                          );
                        }

                        return (
                          <div
                            key={cell.dateKey}
                            className={`flex min-h-[116px] flex-col justify-between rounded-[8px] border p-3 ${cellSurface} ${selectionRing}`}
                          >
                            {content}
                          </div>
                        );
                      })}

                      {/* Weekly Total Summary Cell */}
                      <div
                        className={`flex min-h-[116px] flex-col justify-between rounded-[8px] border p-3 ${
                          week.weeklyTradingDays === 0
                            ? 'border-hairline/60 bg-abyss/45'
                            : weekSign === 'positive'
                              ? 'border-profit/30 bg-profit/[0.07]'
                              : weekSign === 'negative'
                                ? 'border-loss/30 bg-loss/[0.07]'
                                : 'border-hairline bg-hull/80'
                        }`}
                      >
                        <span className="text-xs font-medium text-slate-muted">
                          {t('calendar.weekNum', { n: week.weekIndex })}
                        </span>
                        {week.weeklyTradingDays > 0 ? (
                          <div className="mt-auto pt-2">
                            <p
                              className={`num truncate text-sm font-semibold ${pnlColorClass(week.weeklyNetPnl)}`}
                            >
                              {formatMoney(week.weeklyNetPnl, currency, {
                                signed: true,
                              })}
                            </p>
                            <p className="num mt-1 text-xs text-mist">
                              {week.weeklyTrades === 1
                                ? t('guardrails.tradeSingular', {
                                    count: week.weeklyTrades,
                                  })
                                : t('guardrails.tradePlural', {
                                    count: week.weeklyTrades,
                                  })}
                            </p>
                            <p className="num mt-0.5 text-[11px] text-slate-muted">
                              {week.weeklyTradingDays === 1
                                ? t('calendar.daySingular', {
                                    count: week.weeklyTradingDays,
                                  })
                                : t('calendar.dayPlural', {
                                    count: week.weeklyTradingDays,
                                  })}
                            </p>
                          </div>
                        ) : (
                          <p className="num mt-auto text-xs text-slate-muted/60">—</p>
                        )}
                      </div>
                    </div>
                  );
                })}
              </div>
            </div>
          </section>

          {calendar.tradingDays === 0 ? (
            <div className="surface-card border-dashed border-hairline-strong px-5 py-8 text-center">
              <p className="text-sm font-medium text-cream">
                {t('calendar.emptyMonthTitle', { month: monthHeading })}
              </p>
              <p className="mt-1 text-xs text-mist">
                {t('calendar.emptyMonthDesc', { tz: timeZone })}
              </p>
            </div>
          ) : null}

          {/* Selected Day Trade Breakdown */}
          {selectedDayStats ? (
            <section className="surface-card overflow-hidden border-hairline-strong">
              <div className="flex flex-wrap items-center justify-between gap-3 border-b border-hairline px-5 py-4">
                <div>
                  <h2 className="text-base font-semibold text-cream">
                    {formatDayHeading(selectedDayStats.date, intlLocale)}
                  </h2>
                  <p className="num mt-0.5 text-xs text-mist">
                    <span className={pnlColorClass(selectedDayStats.netPnl)}>
                      {formatMoney(selectedDayStats.netPnl, currency, { signed: true })}
                    </span>{' '}
                    {t('calendar.daySummary', {
                      trades:
                        selectedDayStats.tradeCount === 1
                          ? t('calendar.closedTradeSingular', {
                              count: selectedDayStats.tradeCount,
                            })
                          : t('calendar.closedTradePlural', {
                              count: selectedDayStats.tradeCount,
                            }),
                      w: selectedDayStats.winningTrades,
                      l: selectedDayStats.losingTrades,
                      rate: formatPercent(selectedDayStats.winRatePct, 1),
                    })}
                  </p>
                </div>
                <button
                  type="button"
                  onClick={() => setSelectedDateKey(null)}
                  aria-label={t('calendar.closeBreakdown')}
                  className="inline-flex h-8 w-8 items-center justify-center rounded-[6px] border border-hairline bg-deck text-mist transition-colors hover:text-cream"
                >
                  <X className="h-4 w-4" />
                </button>
              </div>

              {dayTradesQuery.isLoading ? (
                <div className="p-4">
                  <TableSkeleton
                    rows={4}
                    columns={6}
                    label={t('calendar.loadingDayTrades')}
                  />
                </div>
              ) : dayTradesQuery.isError ? (
                <div className="p-5">
                  <ErrorBanner
                    error={dayTradesQuery.error}
                    title={t('calendar.errorDayTrades')}
                    onRetry={() => void dayTradesQuery.refetch()}
                  />
                </div>
              ) : dayTrades.length === 0 ? (
                <p className="px-5 py-6 text-sm text-mist">
                  {t('calendar.noDayTrades')}
                </p>
              ) : (
                <div className="overflow-x-auto">
                  <table className="w-full min-w-[680px] border-collapse text-left text-sm">
                    <thead>
                      <tr className="border-b border-hairline bg-deck/70 text-xs font-medium text-slate-muted">
                        <th className="px-5 py-2.5">{t('dashboard.colSymbol')}</th>
                        <th className="px-3 py-2.5">{t('dashboard.colSide')}</th>
                        <th className="px-3 py-2.5 text-right">{t('dashboard.colVolume')}</th>
                        <th className="px-3 py-2.5 text-right">{t('dashboard.colNetPnl')}</th>
                        <th className="px-3 py-2.5">
                          {t('dashboard.colClosed', { tz: timeZone })}
                        </th>
                        <th className="px-3 py-2.5">{t('calendar.colStrategy')}</th>
                        <th className="px-5 py-2.5 text-right">{t('calendar.colJournal')}</th>
                      </tr>
                    </thead>
                    <tbody className="divide-y divide-hairline">
                      {dayTrades.map((trade) => (
                        <tr
                          key={trade.id}
                          className="transition-colors hover:bg-deck/45"
                        >
                          <td className="px-5 py-3 font-medium text-cream">
                            {trade.symbol}
                          </td>
                          <td className="px-3 py-3">
                            <StatusBadge
                              label={
                                trade.direction === 'LONG'
                                  ? t('common.long')
                                  : t('common.short')
                              }
                              tone={trade.direction === 'LONG' ? 'profit' : 'loss'}
                            />
                          </td>
                          <td className="num px-3 py-3 text-right text-cream">
                            {formatDecimalString(trade.openedVolume, 2)}
                          </td>
                          <td
                            className={`num px-3 py-3 text-right font-semibold ${pnlColorClass(trade.realizedNetPnl)}`}
                          >
                            {formatMoney(trade.realizedNetPnl, currency, {
                              signed: true,
                            })}
                          </td>
                          <td className="num px-3 py-3 text-xs text-mist">
                            {formatUtcTimestamp(trade.closedAtUtc, timeZone, intlLocale)}
                          </td>
                          <td className="px-3 py-3 text-xs text-mist">
                            {trade.strategyTag || '—'}
                          </td>
                          <td className="px-5 py-3 text-right">
                            <Link
                              to={`/trades/${trade.id}`}
                              className="inline-flex items-center gap-1 text-xs font-medium text-seafoam hover:underline"
                            >
                              <span>{t('calendar.inspect')}</span>
                              <ExternalLink className="h-3 w-3" />
                            </Link>
                          </td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              )}
            </section>
          ) : null}
        </>
      ) : null}
    </div>
  );
}
