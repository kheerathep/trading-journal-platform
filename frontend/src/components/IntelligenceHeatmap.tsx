import { useCallback, useMemo, useRef, useState, type KeyboardEvent } from 'react';
import { usePreferences } from '../context/PreferencesContext';
import {
  formatMoney,
  formatPercent,
  getDecimalSign,
  pnlColorClass,
} from '../lib/formatters';
import type { TranslationKey } from '../lib/i18n';
import type { HeatmapCell } from '../types/intelligence';

interface IntelligenceHeatmapProps {
  cells: HeatmapCell[];
  currency: string;
  timezone: string;
}

const DAY_ROWS: ReadonlyArray<{ day: number; labelKey: TranslationKey }> = [
  { day: 1, labelKey: 'intelligence.day.1' },
  { day: 2, labelKey: 'intelligence.day.2' },
  { day: 3, labelKey: 'intelligence.day.3' },
  { day: 4, labelKey: 'intelligence.day.4' },
  { day: 5, labelKey: 'intelligence.day.5' },
  { day: 6, labelKey: 'intelligence.day.6' },
  { day: 7, labelKey: 'intelligence.day.7' },
];

const DAY_KEY_BY_NUMBER: Record<number, TranslationKey> = {
  1: 'intelligence.day.1',
  2: 'intelligence.day.2',
  3: 'intelligence.day.3',
  4: 'intelligence.day.4',
  5: 'intelligence.day.5',
  6: 'intelligence.day.6',
  7: 'intelligence.day.7',
};

const HOURS: ReadonlyArray<number> = Array.from({ length: 24 }, (_, idx) => idx);

function parseFiniteAbs(raw: string): number {
  const parsed = Number.parseFloat(raw);
  return Number.isFinite(parsed) ? Math.abs(parsed) : 0;
}

function formatHourRange(hour: number): string {
  const padded = String(hour).padStart(2, '0');
  return `${padded}:00–${padded}:59`;
}

function getCellToneClass(cell: HeatmapCell, maxAbsPnl: number): string {
  const sign = getDecimalSign(cell.netPnl);
  if (sign === 'zero') {
    return 'bg-deck/80 border-hairline-strong hover:border-seafoam/70';
  }

  const ratio = maxAbsPnl > 0 ? parseFiniteAbs(cell.netPnl) / maxAbsPnl : 0;

  if (sign === 'positive') {
    if (ratio >= 0.67) {
      return 'bg-profit/75 border-profit/80 hover:border-cream/80';
    }
    if (ratio >= 0.34) {
      return 'bg-profit/45 border-profit/55 hover:border-profit';
    }
    return 'bg-profit/20 border-profit/35 hover:border-profit/80';
  }

  if (ratio >= 0.67) {
    return 'bg-loss/75 border-loss/80 hover:border-cream/80';
  }
  if (ratio >= 0.34) {
    return 'bg-loss/45 border-loss/55 hover:border-loss';
  }
  return 'bg-loss/20 border-loss/35 hover:border-loss/80';
}

export function IntelligenceHeatmap({
  cells,
  currency,
  timezone,
}: IntelligenceHeatmapProps) {
  const { t } = usePreferences();
  const [activeKey, setActiveKey] = useState<string | null>(null);
  const buttonRefs = useRef<Map<string, HTMLButtonElement>>(new Map());

  const {
    cellMap,
    populatedCells,
    populatedByDay,
    indexByKey,
    firstPopulatedKey,
    maxAbsPnl,
  } = useMemo(() => {
    const map = new Map<string, HeatmapCell>();
    let maxAbs = 0;

    for (const cell of cells) {
      map.set(`${cell.dayOfWeek}-${cell.hourOfDay}`, cell);
      const absVal = parseFiniteAbs(cell.netPnl);
      if (absVal > maxAbs) {
        maxAbs = absVal;
      }
    }

    const ordered: HeatmapCell[] = [];
    const byDay = new Map<number, HeatmapCell[]>();
    const idxMap = new Map<string, number>();

    for (const { day } of DAY_ROWS) {
      const rowCells: HeatmapCell[] = [];
      for (const hour of HOURS) {
        const key = `${day}-${hour}`;
        const cell = map.get(key);
        if (cell) {
          idxMap.set(key, ordered.length);
          ordered.push(cell);
          rowCells.push(cell);
        }
      }
      if (rowCells.length > 0) {
        byDay.set(day, rowCells);
      }
    }

    const firstCell = ordered[0];
    return {
      cellMap: map,
      populatedCells: ordered,
      populatedByDay: byDay,
      indexByKey: idxMap,
      firstPopulatedKey: firstCell
        ? `${firstCell.dayOfWeek}-${firstCell.hourOfDay}`
        : null,
      maxAbsPnl: maxAbs,
    };
  }, [cells]);

  const rovingKey =
    activeKey && cellMap.has(activeKey) ? activeKey : firstPopulatedKey;

  const findNearestInRow = useCallback(
    (rowCells: HeatmapCell[], targetHour: number): HeatmapCell => {
      let best = rowCells[0]!;
      let bestDist = Math.abs(best.hourOfDay - targetHour);
      for (let i = 1; i < rowCells.length; i++) {
        const candidate = rowCells[i]!;
        const dist = Math.abs(candidate.hourOfDay - targetHour);
        if (dist < bestDist) {
          best = candidate;
          bestDist = dist;
        }
      }
      return best;
    },
    [],
  );

  const handleCellKeyDown = useCallback(
    (event: KeyboardEvent<HTMLButtonElement>, day: number, hour: number) => {
      if (populatedCells.length === 0) return;
      const currentKey = `${day}-${hour}`;
      const currentIdx = indexByKey.get(currentKey);
      if (currentIdx === undefined) return;

      let nextKey: string | null = null;

      if (event.key === 'ArrowRight') {
        const next = populatedCells[(currentIdx + 1) % populatedCells.length];
        if (next) nextKey = `${next.dayOfWeek}-${next.hourOfDay}`;
      } else if (event.key === 'ArrowLeft') {
        const prev =
          populatedCells[
            (currentIdx - 1 + populatedCells.length) % populatedCells.length
          ];
        if (prev) nextKey = `${prev.dayOfWeek}-${prev.hourOfDay}`;
      } else if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
        const step = event.key === 'ArrowDown' ? 1 : -1;
        for (let offset = 1; offset <= DAY_ROWS.length; offset++) {
          const candidateDay =
            (((day - 1 + step * offset) % DAY_ROWS.length) + DAY_ROWS.length) %
              DAY_ROWS.length +
            1;
          if (candidateDay === day) continue;
          const rowCells = populatedByDay.get(candidateDay);
          if (rowCells && rowCells.length > 0) {
            const nearest = findNearestInRow(rowCells, hour);
            nextKey = `${nearest.dayOfWeek}-${nearest.hourOfDay}`;
            break;
          }
        }
      } else if (event.key === 'Home') {
        const rowCells = populatedByDay.get(day);
        const firstInRow = rowCells?.[0];
        const firstOverall = populatedCells[0];
        const target =
          firstInRow && `${firstInRow.dayOfWeek}-${firstInRow.hourOfDay}` !== currentKey
            ? firstInRow
            : firstOverall;
        if (target) nextKey = `${target.dayOfWeek}-${target.hourOfDay}`;
      } else if (event.key === 'End') {
        const rowCells = populatedByDay.get(day);
        const lastInRow = rowCells?.[rowCells.length - 1];
        const lastOverall = populatedCells[populatedCells.length - 1];
        const target =
          lastInRow && `${lastInRow.dayOfWeek}-${lastInRow.hourOfDay}` !== currentKey
            ? lastInRow
            : lastOverall;
        if (target) nextKey = `${target.dayOfWeek}-${target.hourOfDay}`;
      }

      if (nextKey) {
        event.preventDefault();
        setActiveKey(nextKey);
        buttonRefs.current.get(nextKey)?.focus();
      }
    },
    [findNearestInRow, indexByKey, populatedByDay, populatedCells],
  );

  const activeCell = activeKey ? (cellMap.get(activeKey) ?? null) : null;
  const activeDayKey = activeCell
    ? DAY_KEY_BY_NUMBER[activeCell.dayOfWeek]
    : undefined;
  const activeDayLabel = activeCell
    ? activeDayKey
      ? t(activeDayKey)
      : String(activeCell.dayOfWeek)
    : '';
  const activeSign = activeCell ? getDecimalSign(activeCell.netPnl) : 'zero';

  return (
    <section className="surface-card overflow-hidden">
      <div className="flex flex-wrap items-start justify-between gap-4 border-b border-hairline px-5 py-4">
        <div>
          <h2 className="text-base font-semibold text-cream">
            {t('intelligence.heatmapHeading')}
          </h2>
          <p className="mt-0.5 text-xs text-mist">
            {t('intelligence.heatmapSubtitle', { tz: timezone })}
          </p>
        </div>

        <div
          className="flex items-center gap-2 text-xs text-slate-muted"
          aria-hidden="true"
        >
          <span>{t('intelligence.heatmapLossLegend')}</span>
          <div className="flex items-center gap-1">
            <span className="h-3.5 w-3.5 rounded-[3px] border border-loss/80 bg-loss/75" />
            <span className="h-3.5 w-3.5 rounded-[3px] border border-loss/55 bg-loss/45" />
            <span className="h-3.5 w-3.5 rounded-[3px] border border-loss/35 bg-loss/20" />
            <span className="h-3.5 w-3.5 rounded-[3px] border border-hairline/60 bg-abyss/45" />
            <span className="h-3.5 w-3.5 rounded-[3px] border border-profit/35 bg-profit/20" />
            <span className="h-3.5 w-3.5 rounded-[3px] border border-profit/55 bg-profit/45" />
            <span className="h-3.5 w-3.5 rounded-[3px] border border-profit/80 bg-profit/75" />
          </div>
          <span>{t('intelligence.heatmapProfitLegend')}</span>
        </div>
      </div>

      <div className="p-5">
        {cells.length === 0 ? (
          <div className="flex min-h-[200px] items-center justify-center rounded-[8px] border border-dashed border-hairline bg-abyss/40 px-4 py-8 text-center">
            <p className="max-w-md text-sm text-mist">
              {t('intelligence.heatmapEmpty')}
            </p>
          </div>
        ) : (
          <>
            <div className="overflow-x-auto pb-1">
              <div
                role="group"
                aria-label={t('intelligence.heatmapHeading')}
                className="min-w-[660px] space-y-1.5"
              >
                {/* 24-hour column headers */}
                <div className="grid grid-cols-[44px_repeat(24,minmax(22px,1fr))] items-center gap-1">
                  <span aria-hidden="true" />
                  {HOURS.map((hour) => (
                    <span
                      key={hour}
                      className={`num text-center text-[11px] leading-none ${
                        hour % 3 === 0
                          ? 'font-medium text-mist'
                          : 'text-slate-muted'
                      }`}
                    >
                      {String(hour).padStart(2, '0')}
                    </span>
                  ))}
                </div>

                {/* 7 weekday rows (Mon=1 .. Sun=7) */}
                {DAY_ROWS.map(({ day, labelKey }) => {
                  const dayLabel = t(labelKey);
                  return (
                    <div
                      key={day}
                      className="grid grid-cols-[44px_repeat(24,minmax(22px,1fr))] items-center gap-1"
                    >
                      <span className="truncate pr-1.5 text-right text-xs font-medium text-mist">
                        {dayLabel}
                      </span>

                      {HOURS.map((hour) => {
                        const cellKey = `${day}-${hour}`;
                        const cell = cellMap.get(cellKey);

                        if (!cell) {
                          return (
                            <div
                              key={cellKey}
                              aria-hidden="true"
                              className="h-7 w-full rounded-[4px] border border-hairline/60 bg-abyss/45"
                            />
                          );
                        }

                        const isActive = activeKey === cellKey;
                        const cellSign = getDecimalSign(cell.netPnl);
                        const hourRange = formatHourRange(hour);
                        const winRateFormatted = formatPercent(cell.winRatePct, 1);
                        const netPnlFormatted = formatMoney(cell.netPnl, currency, {
                          signed: true,
                        });
                        const detailLabel = t('intelligence.heatmapCellDetail', {
                          day: dayLabel,
                          hour: hourRange,
                          count: cell.tradeCount,
                          winRate: winRateFormatted,
                        });

                        return (
                          <button
                            key={cellKey}
                            ref={(el) => {
                              if (el) {
                                buttonRefs.current.set(cellKey, el);
                              } else {
                                buttonRefs.current.delete(cellKey);
                              }
                            }}
                            type="button"
                            tabIndex={cellKey === rovingKey ? 0 : -1}
                            aria-label={`${detailLabel} — ${netPnlFormatted}`}
                            onMouseEnter={() => setActiveKey(cellKey)}
                            onFocus={() => setActiveKey(cellKey)}
                            onClick={() => setActiveKey(cellKey)}
                            onKeyDown={(e) => handleCellKeyDown(e, day, hour)}
                            className={`relative flex h-7 w-full cursor-pointer items-center justify-center rounded-[4px] border transition-colors ${getCellToneClass(cell, maxAbsPnl)} ${
                              isActive
                                ? 'z-10 ring-2 ring-seafoam/90 ring-offset-1 ring-offset-hull'
                                : ''
                            }`}
                          >
                            {cellSign === 'zero' ? (
                              <span
                                className="h-1.5 w-1.5 rounded-full bg-slate-muted"
                                aria-hidden="true"
                              />
                            ) : null}
                          </button>
                        );
                      })}
                    </div>
                  );
                })}
              </div>
            </div>

            {/* Pinned inspection bar */}
            <div className="mt-4 flex min-h-[46px] flex-wrap items-center justify-between gap-3 rounded-[8px] border border-hairline bg-abyss/45 px-4 py-2.5">
              {activeCell ? (
                <>
                  <div className="flex items-center gap-2.5 text-xs text-cream">
                    <span
                      aria-hidden="true"
                      className={`h-2.5 w-2.5 shrink-0 rounded-full ${
                        activeSign === 'positive'
                          ? 'bg-profit'
                          : activeSign === 'negative'
                            ? 'bg-loss'
                            : 'bg-slate-muted'
                      }`}
                    />
                    <span className="font-medium">
                      {t('intelligence.heatmapCellDetail', {
                        day: activeDayLabel,
                        hour: formatHourRange(activeCell.hourOfDay),
                        count: activeCell.tradeCount,
                        winRate: formatPercent(activeCell.winRatePct, 1),
                      })}
                    </span>
                  </div>
                  <div className="flex items-center gap-2">
                    <span className="text-xs text-slate-muted">
                      {t('intelligence.colNetPnl')}
                    </span>
                    <span
                      className={`num text-sm font-semibold ${pnlColorClass(activeCell.netPnl)}`}
                    >
                      {formatMoney(activeCell.netPnl, currency, { signed: true })}
                    </span>
                  </div>
                </>
              ) : (
                <p className="text-xs text-slate-muted">
                  {t('intelligence.heatmapSelectHint')}
                </p>
              )}
            </div>
          </>
        )}
      </div>
    </section>
  );
}
