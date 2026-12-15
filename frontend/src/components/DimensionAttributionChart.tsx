import { useEffect, useMemo, useState } from 'react';
import {
  Bar,
  BarChart,
  CartesianGrid,
  Cell,
  ReferenceLine,
  ResponsiveContainer,
  Tooltip,
  XAxis,
  YAxis,
} from 'recharts';
import { usePreferences } from '../context/PreferencesContext';
import {
  formatDecimalString,
  formatHoldingDuration,
  formatMoney,
  formatPercent,
  getDecimalSign,
  pnlColorClass,
  type DecimalSign,
} from '../lib/formatters';
import type { DimensionSlice } from '../types/intelligence';

interface DimensionAttributionChartProps {
  slices: DimensionSlice[];
  currency: string;
  formatSliceKey?: (key: string) => string;
}

interface AttributionChartDatum {
  rawKey: string;
  label: string;
  netPnlNumber: number;
  sign: DecimalSign;
  rawNetPnl: string;
  rawExpectancy: string;
  netPnlFormatted: string;
  expectancyFormatted: string;
  winRateFormatted: string;
  profitFactorFormatted: string;
  avgHoldFormatted: string;
  tradeCount: number;
  winningTrades: number;
  losingTrades: number;
  breakevenTrades: number;
}

interface AttributionTooltipProps {
  active?: boolean;
  payload?: Array<{ payload: AttributionChartDatum }>;
}

const MAX_CHART_SLICES = 10;

function parseFiniteNumber(raw: string): number {
  const parsed = Number.parseFloat(raw);
  return Number.isFinite(parsed) ? parsed : 0;
}

function truncateAxisLabel(label: string, maxLength = 22): string {
  if (label.length <= maxLength) return label;
  return `${label.slice(0, maxLength - 1)}…`;
}

function useIsCompactViewport(): boolean {
  const [isCompact, setIsCompact] = useState<boolean>(() => {
    if (
      typeof window === 'undefined' ||
      typeof window.matchMedia !== 'function'
    ) {
      return false;
    }
    return window.matchMedia('(max-width: 639px)').matches;
  });

  useEffect(() => {
    if (
      typeof window === 'undefined' ||
      typeof window.matchMedia !== 'function'
    ) {
      return;
    }
    const mediaQuery = window.matchMedia('(max-width: 639px)');
    const handleChange = (event: MediaQueryListEvent) => {
      setIsCompact(event.matches);
    };
    setIsCompact(mediaQuery.matches);
    mediaQuery.addEventListener('change', handleChange);
    return () => {
      mediaQuery.removeEventListener('change', handleChange);
    };
  }, []);

  return isCompact;
}

function formatAxisValue(val: number): string {
  if (!Number.isFinite(val)) return '0';
  if (Math.abs(val) < 10 && !Number.isInteger(val)) {
    return val.toLocaleString('en-US', { maximumFractionDigits: 2 });
  }
  return val.toLocaleString('en-US', { maximumFractionDigits: 0 });
}

function AttributionTooltip({ active, payload }: AttributionTooltipProps) {
  const { t } = usePreferences();

  if (!active || !payload || payload.length === 0) return null;
  const datum = payload[0]?.payload;
  if (!datum) return null;

  const recordBreakdown =
    datum.breakevenTrades > 0
      ? t('intelligence.recordWinLossBe', {
          win: datum.winningTrades,
          loss: datum.losingTrades,
          be: datum.breakevenTrades,
        })
      : t('intelligence.recordWinLoss', {
          win: datum.winningTrades,
          loss: datum.losingTrades,
        });

  return (
    <div className="rounded-[8px] border border-hairline-strong bg-hull/96 px-3.5 py-2.5 text-xs shadow-lg">
      <p className="font-semibold text-cream">{datum.label}</p>
      <div className="mt-2 space-y-1">
        <div className="flex items-center justify-between gap-5">
          <span className="text-mist">{t('intelligence.colNetPnl')}</span>
          <span
            className={`num font-semibold ${pnlColorClass(datum.rawNetPnl)}`}
          >
            {datum.netPnlFormatted}
          </span>
        </div>
        <div className="flex items-center justify-between gap-5">
          <span className="text-mist">{t('intelligence.colTrades')}</span>
          <span className="num text-cream">
            {datum.tradeCount}{' '}
            <span className="text-slate-muted">({recordBreakdown})</span>
          </span>
        </div>
        <div className="flex items-center justify-between gap-5">
          <span className="text-mist">{t('intelligence.colWinRate')}</span>
          <span className="num text-cream">{datum.winRateFormatted}</span>
        </div>
        <div className="flex items-center justify-between gap-5">
          <span className="text-mist">{t('intelligence.colProfitFactor')}</span>
          <span className="num text-cream">{datum.profitFactorFormatted}</span>
        </div>
        <div className="flex items-center justify-between gap-5">
          <span className="text-mist">{t('intelligence.colExpectancy')}</span>
          <span
            className={`num font-medium ${pnlColorClass(datum.rawExpectancy)}`}
          >
            {datum.expectancyFormatted}
          </span>
        </div>
        <div className="flex items-center justify-between gap-5">
          <span className="text-mist">{t('intelligence.colAvgHold')}</span>
          <span className="num text-mist">{datum.avgHoldFormatted}</span>
        </div>
      </div>
    </div>
  );
}

export function DimensionAttributionChart({
  slices,
  currency,
  formatSliceKey,
}: DimensionAttributionChartProps) {
  const { t } = usePreferences();
  const isCompact = useIsCompactViewport();
  const yAxisWidth = isCompact ? 104 : 148;
  const maxAxisLabelChars = isCompact ? 14 : 22;

  const { chartData, shortLabelByKey, xDomain } = useMemo(() => {
    const topSlices = slices.slice(0, MAX_CHART_SLICES);
    const labelMap = new Map<string, string>();
    let minVal = 0;
    let maxVal = 0;

    const adapted: AttributionChartDatum[] = topSlices.map((slice) => {
      const label = formatSliceKey ? formatSliceKey(slice.key) : slice.key;
      const shortLabel = truncateAxisLabel(label, maxAxisLabelChars);
      const netPnlNumber = parseFiniteNumber(slice.netPnl);

      labelMap.set(slice.key, shortLabel);
      if (netPnlNumber < minVal) minVal = netPnlNumber;
      if (netPnlNumber > maxVal) maxVal = netPnlNumber;

      return {
        rawKey: slice.key,
        label,
        netPnlNumber,
        sign: getDecimalSign(slice.netPnl),
        rawNetPnl: slice.netPnl,
        rawExpectancy: slice.expectancy,
        netPnlFormatted: formatMoney(slice.netPnl, currency, { signed: true }),
        expectancyFormatted: formatMoney(slice.expectancy, currency, {
          signed: true,
        }),
        winRateFormatted: formatPercent(slice.winRatePct, 1),
        profitFactorFormatted:
          slice.profitFactor !== null
            ? formatDecimalString(slice.profitFactor, 2)
            : '—',
        avgHoldFormatted: formatHoldingDuration(slice.avgHoldingSeconds),
        tradeCount: slice.tradeCount,
        winningTrades: slice.winningTrades,
        losingTrades: slice.losingTrades,
        breakevenTrades: slice.breakevenTrades,
      };
    });

    let domain: [number, number];
    if (minVal === 0 && maxVal === 0) {
      domain = [-1, 1];
    } else {
      const span = Math.max(maxVal - minVal, 1);
      const pad = span * 0.1;
      domain = [
        minVal < 0 ? Math.floor(minVal - pad) : 0,
        maxVal > 0 ? Math.ceil(maxVal + pad) : 0,
      ];
    }

    return { chartData: adapted, shortLabelByKey: labelMap, xDomain: domain };
  }, [slices, currency, formatSliceKey, maxAxisLabelChars]);

  if (slices.length === 0) {
    return (
      <div className="p-4 sm:p-6">
        <div className="flex min-h-[200px] items-center justify-center rounded-[8px] border border-dashed border-hairline bg-abyss/40 px-4 py-8 text-center">
          <p className="max-w-md text-sm text-mist">
            {t('intelligence.noSliceData')}
          </p>
        </div>
      </div>
    );
  }

  const chartHeight = Math.max(220, Math.min(380, chartData.length * 42 + 40));

  return (
    <div className="space-y-5 p-4 sm:p-6">
      {/* Top half: diverging horizontal net PnL bar chart (top 10 slices) */}
      <div
        aria-hidden="true"
        className="w-full"
        style={{ height: chartHeight }}
      >
        <ResponsiveContainer width="100%" height="100%">
          <BarChart
            data={chartData}
            layout="vertical"
            margin={
              isCompact
                ? { top: 8, right: 12, left: 4, bottom: 8 }
                : { top: 8, right: 20, left: 8, bottom: 8 }
            }
          >
            <CartesianGrid
              stroke="var(--color-hairline)"
              strokeDasharray="3 4"
              horizontal={false}
            />

            <XAxis
              type="number"
              domain={xDomain}
              tick={{
                fill: 'var(--color-slate-muted)',
                fontSize: 11,
                fontFamily: 'IBM Plex Mono',
              }}
              tickLine={false}
              axisLine={{ stroke: 'var(--color-hairline)' }}
              tickFormatter={formatAxisValue}
            />

            <YAxis
              type="category"
              dataKey="rawKey"
              width={yAxisWidth}
              tick={{ fill: 'var(--color-slate-muted)', fontSize: isCompact ? 11 : 12 }}
              tickLine={false}
              axisLine={{ stroke: 'var(--color-hairline)' }}
              tickFormatter={(value: string) =>
                shortLabelByKey.get(String(value)) ?? String(value)
              }
            />

            <Tooltip
              content={<AttributionTooltip />}
              cursor={{ fill: 'var(--color-deck)', fillOpacity: 0.45 }}
            />

            <ReferenceLine
              x={0}
              stroke="var(--color-hairline-strong)"
              strokeWidth={1.5}
            />

            <Bar
              dataKey="netPnlNumber"
              maxBarSize={24}
              radius={[3, 3, 3, 3]}
              isAnimationActive={false}
            >
              {chartData.map((entry) => (
                <Cell
                  key={entry.rawKey}
                  fill={
                    entry.sign === 'positive'
                      ? 'var(--color-profit)'
                      : entry.sign === 'negative'
                        ? 'var(--color-loss)'
                        : 'var(--color-slate-muted)'
                  }
                />
              ))}
            </Bar>
          </BarChart>
        </ResponsiveContainer>
      </div>

      {/* Bottom half: full tabular attribution breakdown across all slices */}
      <div className="overflow-x-auto rounded-[8px] border border-hairline">
        <table className="w-full border-collapse text-left text-sm">
          <thead>
            <tr className="border-b border-hairline bg-deck/65 text-xs font-medium text-slate-muted">
              <th className="px-4 py-2.5">{t('intelligence.colSegment')}</th>
              <th className="px-3 py-2.5 text-right">
                {t('intelligence.colTrades')}
              </th>
              <th className="px-3 py-2.5 text-right">
                {t('intelligence.colWinRate')}
              </th>
              <th className="px-3 py-2.5 text-right">
                {t('intelligence.colProfitFactor')}
              </th>
              <th className="px-3 py-2.5 text-right">
                {t('intelligence.colExpectancy')}
              </th>
              <th className="px-3 py-2.5 text-right">
                {t('intelligence.colAvgHold')}
              </th>
              <th className="px-4 py-2.5 text-right">
                {t('intelligence.colNetPnl')}
              </th>
            </tr>
          </thead>
          <tbody className="divide-y divide-hairline">
            {slices.map((slice) => {
              const displayLabel = formatSliceKey
                ? formatSliceKey(slice.key)
                : slice.key;
              const recordTitle =
                slice.breakevenTrades > 0
                  ? t('intelligence.recordWinLossBe', {
                      win: slice.winningTrades,
                      loss: slice.losingTrades,
                      be: slice.breakevenTrades,
                    })
                  : t('intelligence.recordWinLoss', {
                      win: slice.winningTrades,
                      loss: slice.losingTrades,
                    });
              return (
                <tr
                  key={slice.key}
                  className="transition-colors hover:bg-deck/55"
                >
                  <td className="px-4 py-2.5 font-medium text-cream">
                    {displayLabel}
                  </td>
                  <td
                    className="num px-3 py-2.5 text-right text-cream"
                    title={recordTitle}
                  >
                    {slice.tradeCount}
                  </td>
                  <td className="num px-3 py-2.5 text-right text-cream">
                    {formatPercent(slice.winRatePct, 1)}
                  </td>
                  <td className="num px-3 py-2.5 text-right text-cream">
                    {slice.profitFactor !== null
                      ? formatDecimalString(slice.profitFactor, 2)
                      : '—'}
                  </td>
                  <td
                    className={`num px-3 py-2.5 text-right font-medium ${pnlColorClass(slice.expectancy)}`}
                  >
                    {formatMoney(slice.expectancy, currency, { signed: true })}
                  </td>
                  <td className="num px-3 py-2.5 text-right text-mist">
                    {formatHoldingDuration(slice.avgHoldingSeconds)}
                  </td>
                  <td
                    className={`num px-4 py-2.5 text-right font-semibold ${pnlColorClass(slice.netPnl)}`}
                  >
                    {formatMoney(slice.netPnl, currency, { signed: true })}
                  </td>
                </tr>
              );
            })}
          </tbody>
        </table>
      </div>
    </div>
  );
}
