import { useMemo } from 'react';
import {
  Area,
  AreaChart,
  CartesianGrid,
  ReferenceLine,
  ResponsiveContainer,
  Tooltip,
  XAxis,
  YAxis,
} from 'recharts';
import { usePreferences } from '../context/PreferencesContext';
import { adaptEquityCurveForChart } from '../lib/apiClient';
import { formatUtcTimestamp } from '../lib/formatters';
import type { EquityChartDatum, EquityCurveResponse } from '../types/analytics';
import type { ThemeMode } from '../types/preferences';

const CHART_PALETTE: Record<
  ThemeMode,
  {
    grid: string;
    tick: string;
    refLine: string;
    areaStroke: string;
    gradientTop: string;
    gradientTopOpacity: number;
    gradientBottomOpacity: number;
    tradeDot: string;
    cashFlowDot: string;
    dotStroke: string;
    activeDotFill: string;
    activeDotStroke: string;
  }
> = {
  dark: {
    grid: '#25364a',
    tick: '#70859a',
    refLine: '#324760',
    areaStroke: '#39a5a5',
    gradientTop: '#2d8b8b',
    gradientTopOpacity: 0.38,
    gradientBottomOpacity: 0.03,
    tradeDot: '#a8dadc',
    cashFlowDot: '#7fb5d5',
    dotStroke: '#0f1722',
    activeDotFill: '#f1faee',
    activeDotStroke: '#2d8b8b',
  },
  light: {
    grid: '#d5e0ea',
    tick: '#62778c',
    refLine: '#b9cad8',
    areaStroke: '#1e7373',
    gradientTop: '#1e7373',
    gradientTopOpacity: 0.24,
    gradientBottomOpacity: 0.02,
    tradeDot: '#156066',
    cashFlowDot: '#226b96',
    dotStroke: '#ffffff',
    activeDotFill: '#ffffff',
    activeDotStroke: '#1e7373',
  },
};

interface EquityCurveChartProps {
  curve: EquityCurveResponse;
  currency: string;
  timeZone?: string;
}

interface CustomTooltipProps {
  active?: boolean;
  payload?: Array<{ payload: EquityChartDatum }>;
  timeZone?: string;
}

function EquityTooltip({ active, payload, timeZone }: CustomTooltipProps) {
  const { t, intlLocale } = usePreferences();

  if (!active || !payload || payload.length === 0) return null;
  const datum = payload[0]?.payload;
  if (!datum) return null;

  const eventLabel =
    datum.eventType === 'START'
      ? t('chart.startBaseline')
      : datum.eventType === 'CASH_FLOW'
        ? t('chart.cashFlow')
        : t('chart.closedTrade');

  return (
    <div className="rounded-[8px] border border-hairline-strong bg-hull/96 px-3.5 py-2.5 text-xs shadow-lg">
      <div className="flex items-center justify-between gap-4">
        <span className="font-medium text-seafoam">{eventLabel}</span>
        {datum.eventType !== 'START' ? (
          <span className="num text-slate-muted">
            {formatUtcTimestamp(datum.timestampUtc, timeZone, intlLocale)}
          </span>
        ) : null}
      </div>
      <div className="mt-2 space-y-1">
        <div className="flex items-center justify-between gap-5">
          <span className="text-mist">{t('chart.equity')}</span>
          <span className="num font-semibold text-cream">{datum.equityFormatted}</span>
        </div>
        {datum.eventType !== 'START' ? (
          <>
            <div className="flex items-center justify-between gap-5">
              <span className="text-mist">{t('chart.change')}</span>
              <span
                className={`num font-medium ${
                  datum.deltaFormatted.startsWith('-')
                    ? 'text-loss'
                    : datum.deltaFormatted.startsWith('+')
                      ? 'text-profit'
                      : 'text-mist'
                }`}
              >
                {datum.deltaFormatted}
              </span>
            </div>
            <div className="flex items-center justify-between gap-5">
              <span className="text-mist">{t('chart.drawdown')}</span>
              <span className="num text-amber-warn">{datum.drawdownPctFormatted}</span>
            </div>
          </>
        ) : null}
      </div>
    </div>
  );
}

interface CustomDotProps {
  cx?: number;
  cy?: number;
  payload?: EquityChartDatum;
  palette: (typeof CHART_PALETTE)[ThemeMode];
}

function EquityEventDot({ cx, cy, payload, palette }: CustomDotProps) {
  if (cx === undefined || cy === undefined || !payload) return null;
  if (payload.eventType === 'START') return null;

  const isCashFlow = payload.eventType === 'CASH_FLOW';
  return (
    <circle
      cx={cx}
      cy={cy}
      r={isCashFlow ? 4.5 : 3.2}
      fill={isCashFlow ? palette.cashFlowDot : palette.tradeDot}
      stroke={palette.dotStroke}
      strokeWidth={1.5}
    />
  );
}

export function EquityCurveChart({
  curve,
  currency,
  timeZone,
}: EquityCurveChartProps) {
  const { theme, intlLocale, t } = usePreferences();
  const palette = CHART_PALETTE[theme];

  const chartData = useMemo(
    () =>
      adaptEquityCurveForChart(curve, currency, timeZone, {
        locale: intlLocale,
        startLabel: t('chart.startBaseline'),
      }),
    [curve, currency, timeZone, intlLocale, t],
  );

  const baselineNumeric = chartData[0]?.equityNumber;

  if (chartData.length === 0) {
    return (
      <div className="flex h-[280px] flex-col items-center justify-center rounded-[8px] border border-dashed border-hairline bg-abyss/40 px-4 text-center">
        <p className="text-sm font-medium text-cream">{t('chart.emptyTitle')}</p>
        <p className="mt-1 max-w-sm text-xs text-mist">{t('chart.emptyDesc')}</p>
      </div>
    );
  }

  return (
    <div>
      <div className="mb-3 flex flex-wrap items-center justify-between gap-2 text-xs text-mist">
        <div className="flex items-center gap-4">
          <span className="inline-flex items-center gap-1.5">
            <span className="h-2 w-2 rounded-full bg-seafoam" />
            {t('chart.legendClosedTrade')}
          </span>
          <span className="inline-flex items-center gap-1.5">
            <span className="h-2.5 w-2.5 rounded-full bg-cashflow" />
            {t('chart.legendCashFlow')}
          </span>
        </div>
        <span className="num text-slate-muted">
          {curve.points.length === 1
            ? t('chart.eventSingular', { count: curve.points.length })
            : t('chart.eventPlural', { count: curve.points.length })}
        </span>
      </div>

      <div className="h-[310px] w-full">
        <ResponsiveContainer width="100%" height="100%">
          <AreaChart
            data={chartData}
            margin={{ top: 12, right: 16, left: 4, bottom: 4 }}
          >
            <defs>
              <linearGradient id="oceanEquityGradient" x1="0" y1="0" x2="0" y2="1">
                <stop
                  offset="0%"
                  stopColor={palette.gradientTop}
                  stopOpacity={palette.gradientTopOpacity}
                />
                <stop
                  offset="85%"
                  stopColor={palette.gradientTop}
                  stopOpacity={palette.gradientBottomOpacity}
                />
              </linearGradient>
            </defs>

            <CartesianGrid
              stroke={palette.grid}
              strokeDasharray="3 4"
              vertical={false}
            />

            <XAxis
              dataKey="label"
              tick={{ fill: palette.tick, fontSize: 11 }}
              tickLine={false}
              axisLine={{ stroke: palette.grid }}
              minTickGap={28}
            />

            <YAxis
              domain={[
                (dataMin: number) =>
                  Math.floor(dataMin - Math.max(Math.abs(dataMin) * 0.015, 50)),
                (dataMax: number) =>
                  Math.ceil(dataMax + Math.max(Math.abs(dataMax) * 0.015, 50)),
              ]}
              tick={{ fill: palette.tick, fontSize: 11, fontFamily: 'IBM Plex Mono' }}
              tickLine={false}
              axisLine={false}
              width={78}
              tickFormatter={(val: number) =>
                val.toLocaleString('en-US', { maximumFractionDigits: 0 })
              }
            />

            <Tooltip content={<EquityTooltip timeZone={timeZone} />} />

            {baselineNumeric !== undefined ? (
              <ReferenceLine
                y={baselineNumeric}
                stroke={palette.refLine}
                strokeDasharray="4 4"
              />
            ) : null}

            <Area
              type="monotone"
              dataKey="equityNumber"
              stroke={palette.areaStroke}
              strokeWidth={2.25}
              fill="url(#oceanEquityGradient)"
              dot={<EquityEventDot palette={palette} />}
              activeDot={{
                r: 5,
                fill: palette.activeDotFill,
                stroke: palette.activeDotStroke,
                strokeWidth: 2,
              }}
              isAnimationActive={false}
            />
          </AreaChart>
        </ResponsiveContainer>
      </div>
    </div>
  );
}
