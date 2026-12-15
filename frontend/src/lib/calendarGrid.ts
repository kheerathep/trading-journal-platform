import { addDecimalStrings } from './formatters';
import type { DailyCalendarPnl } from '../types/analytics';

export interface CalendarCell {
  dateKey: string;
  dayNumberLabel: string;
  inCurrentMonth: boolean;
  isToday: boolean;
  stats: DailyCalendarPnl | null;
}

export interface CalendarWeekRow {
  weekIndex: number;
  days: CalendarCell[];
  weeklyNetPnl: string;
  weeklyTrades: number;
  weeklyTradingDays: number;
}

function pad2(n: number): string {
  return String(n).padStart(2, '0');
}

function formatDateKey(year: number, month: number, day: number): string {
  return `${year}-${pad2(month)}-${pad2(day)}`;
}

export function getTodayDateKeyInTimezone(timeZone: string, now = new Date()): string {
  try {
    const parts = new Intl.DateTimeFormat('en-CA', {
      timeZone: timeZone || 'UTC',
      year: 'numeric',
      month: '2-digit',
      day: '2-digit',
    }).formatToParts(now);
    const y = parts.find((p) => p.type === 'year')?.value;
    const m = parts.find((p) => p.type === 'month')?.value;
    const d = parts.find((p) => p.type === 'day')?.value;
    if (y && m && d) {
      return `${y}-${m}-${d}`;
    }
  } catch {
    // Fallback to UTC if timezone is unexpected
  }
  return formatDateKey(now.getUTCFullYear(), now.getUTCMonth() + 1, now.getUTCDate());
}

export function getCurrentYearMonthInTimezone(
  timeZone: string,
  now = new Date(),
): { year: number; month: number } {
  const key = getTodayDateKeyInTimezone(timeZone, now);
  const [yStr, mStr] = key.split('-');
  return {
    year: Number.parseInt(yStr ?? String(now.getUTCFullYear()), 10),
    month: Number.parseInt(mStr ?? String(now.getUTCMonth() + 1), 10),
  };
}

/**
 * Shifts a civil date key (`YYYY-MM-DD`) by `deltaDays` calendar days using pure UTC date math.
 */
export function shiftDateKey(dateKey: string, deltaDays: number): string {
  const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(dateKey);
  if (!match) {
    return dateKey;
  }
  const year = Number.parseInt(match[1]!, 10);
  const month = Number.parseInt(match[2]!, 10);
  const day = Number.parseInt(match[3]!, 10);
  const shifted = new Date(Date.UTC(year, month - 1, day + deltaDays));
  return formatDateKey(
    shifted.getUTCFullYear(),
    shifted.getUTCMonth() + 1,
    shifted.getUTCDate(),
  );
}

function getZonedWallClockAsUtcMillis(utcMillis: number, timeZone: string): number {
  const parts = new Intl.DateTimeFormat('en-US', {
    timeZone,
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
    hourCycle: 'h23',
  }).formatToParts(new Date(utcMillis));

  const getPart = (type: Intl.DateTimeFormatPartTypes): number =>
    Number.parseInt(parts.find((p) => p.type === type)?.value ?? '0', 10);

  return Date.UTC(
    getPart('year'),
    getPart('month') - 1,
    getPart('day'),
    getPart('hour') % 24,
    getPart('minute'),
    getPart('second'),
    0,
  );
}

/**
 * Converts a local civil date (`YYYY-MM-DD`) at `00:00:00` in the given IANA `timeZone`
 * to its exact UTC ISO-8601 instant string, handling DST transitions cleanly.
 * Falls back to UTC midnight if `timeZone` is invalid.
 */
export function localDateStartToUtcIso(dateKey: string, timeZone: string): string {
  const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(dateKey);
  if (!match) {
    return new Date(0).toISOString();
  }
  const year = Number.parseInt(match[1]!, 10);
  const month = Number.parseInt(match[2]!, 10);
  const day = Number.parseInt(match[3]!, 10);
  const targetAsUtc = Date.UTC(year, month - 1, day, 0, 0, 0, 0);
  const tz = timeZone || 'UTC';

  try {
    const offset0 = getZonedWallClockAsUtcMillis(targetAsUtc, tz) - targetAsUtc;
    const t1 = targetAsUtc - offset0;
    const wall1 = getZonedWallClockAsUtcMillis(t1, tz);
    if (wall1 === targetAsUtc) {
      return new Date(t1).toISOString();
    }

    const offset1 = wall1 - t1;
    const t2 = targetAsUtc - offset1;
    const wall2 = getZonedWallClockAsUtcMillis(t2, tz);
    if (wall2 === targetAsUtc) {
      return new Date(t2).toISOString();
    }

    // Spring-forward DST gap at 00:00 local: `t1` lands on the first valid instant of `dateKey`
    // (e.g. 01:00 local), whereas `t2` steps back into the previous day.
    if (wall1 > targetAsUtc && wall2 < targetAsUtc) {
      return new Date(t1).toISOString();
    }
    return new Date(t2).toISOString();
  } catch {
    return new Date(targetAsUtc).toISOString();
  }
}

/**
 * Builds Monday-first calendar weeks for the requested (year, month)
 * and aggregates weekly net PnL using exact BigInt decimal addition.
 */
export function buildMondayFirstCalendarWeeks(
  year: number,
  month: number,
  dailyEntries: DailyCalendarPnl[],
  todayDateKey: string,
): CalendarWeekRow[] {
  const byDate = new Map<string, DailyCalendarPnl>();
  for (const entry of dailyEntries) {
    byDate.set(entry.date, entry);
  }

  // Day-of-week index with Monday = 0 ... Sunday = 6
  const firstUtc = new Date(Date.UTC(year, month - 1, 1));
  const mondayBasedStartOffset = (firstUtc.getUTCDay() + 6) % 7;
  const daysInMonth = new Date(Date.UTC(year, month, 0)).getUTCDate();

  const totalSlots =
    Math.ceil((mondayBasedStartOffset + daysInMonth) / 7) * 7;

  const cells: CalendarCell[] = [];
  for (let i = 0; i < totalSlots; i++) {
    const dayOffset = i - mondayBasedStartOffset;
    const cellDate = new Date(Date.UTC(year, month - 1, 1 + dayOffset));
    const cy = cellDate.getUTCFullYear();
    const cm = cellDate.getUTCMonth() + 1;
    const cd = cellDate.getUTCDate();
    const dateKey = formatDateKey(cy, cm, cd);
    const inCurrentMonth = cy === year && cm === month;

    cells.push({
      dateKey,
      dayNumberLabel: pad2(cd),
      inCurrentMonth,
      isToday: dateKey === todayDateKey,
      stats: inCurrentMonth ? (byDate.get(dateKey) ?? null) : null,
    });
  }

  const weeks: CalendarWeekRow[] = [];
  for (let w = 0; w < cells.length; w += 7) {
    const weekDays = cells.slice(w, w + 7);
    let weeklyNetPnl = '0.0000';
    let weeklyTrades = 0;
    let weeklyTradingDays = 0;

    for (const cell of weekDays) {
      if (cell.stats) {
        weeklyNetPnl =
          addDecimalStrings(weeklyNetPnl, cell.stats.netPnl, 4) ?? weeklyNetPnl;
        weeklyTrades += cell.stats.tradeCount;
        weeklyTradingDays += 1;
      }
    }

    weeks.push({
      weekIndex: w / 7 + 1,
      days: weekDays,
      weeklyNetPnl,
      weeklyTrades,
      weeklyTradingDays,
    });
  }

  return weeks;
}
