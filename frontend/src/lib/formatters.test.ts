import { describe, expect, it } from 'vitest';
import {
  addDecimalStrings,
  formatDecimalString,
  formatMoney,
  formatPercent,
  formatPriceString,
  formatRatioAsPercent,
  getDecimalSign,
  percentStringToSegments,
  subtractDecimalStrings,
  toUtcDayEndIso,
  toUtcDayStartIso,
} from './formatters';
import { buildMondayFirstCalendarWeeks } from './calendarGrid';
import {
  isValidPositiveDecimal,
  isValidPositiveInteger,
  isValidWarningRatio,
} from './validation';

describe('formatters (BigInt/string financial precision)', () => {
  it('handles negative zero and extreme BigInt amounts without float precision loss', () => {
    expect(getDecimalSign('-0.0000')).toBe('zero');
    expect(formatMoney('-0.0000', 'USD', { signed: true })).toBe('$0.00');
    // Beyond Number.MAX_SAFE_INTEGER (9007199254740991)
    expect(formatMoney('9007199254740999.1234', 'USD')).toBe(
      '$9,007,199,254,740,999.12',
    );
  });

  it('rounds decimals half-up using exact digit carries', () => {
    expect(formatDecimalString('9.9950', 2)).toBe('10.00');
    expect(formatDecimalString('-9.9950', 2)).toBe('-10.00');
    expect(formatDecimalString('313.5250', 2)).toBe('313.53');
    expect(formatDecimalString('4.3003', 2)).toBe('4.30');
    expect(formatPercent('66.6667', 1)).toBe('66.7%');
  });

  it('formats FX and commodity prices with clean minimum precision', () => {
    expect(formatPriceString('1.26500000')).toBe('1.2650');
    expect(formatPriceString('1.26950000')).toBe('1.2695');
    expect(formatPriceString('151.25000000')).toBe('151.25');
    expect(formatPriceString('2640.00000000')).toBe('2,640.00');
    expect(formatPriceString('1.12345600')).toBe('1.12345');
  });

  it('shifts ratio strings to percentage without float inaccuracy', () => {
    expect(formatRatioAsPercent('0.8000')).toBe('80%');
    expect(formatRatioAsPercent('0.8250')).toBe('82.5%');
    expect(formatRatioAsPercent('0.0100')).toBe('1%');
    expect(formatRatioAsPercent('0.9900')).toBe('99%');
  });

  it('builds UTC date boundary ISO timestamps cleanly', () => {
    expect(toUtcDayStartIso('2026-11-26')).toBe('2026-11-26T00:00:00Z');
    expect(toUtcDayEndIso('2026-11-26')).toBe('2026-11-26T23:59:59.999Z');
    expect(toUtcDayStartIso('')).toBeUndefined();
  });

  it('subtracts large decimal strings via exact BigInt arithmetic without float drift', () => {
    expect(subtractDecimalStrings('817.6000', '1000.0000')).toBe('-182.4000');
    expect(subtractDecimalStrings('1050.2500', '1000.0000')).toBe('50.2500');
    expect(subtractDecimalStrings('1000.0000', '1000.0000')).toBe('0.0000');
    expect(
      subtractDecimalStrings('9007199254740999.1234', '9007199254740990.0000'),
    ).toBe('9.1234');
    expect(subtractDecimalStrings(null, '1000.0000')).toBeNull();
  });

  it('adds decimal strings via exact BigInt arithmetic and aggregates weekly calendar PnL', () => {
    expect(addDecimalStrings('100.2500', '-40.7500')).toBe('59.5000');
    expect(addDecimalStrings('-12.5000', '-12.5000')).toBe('-25.0000');

    // November 2026 starts on Sunday (Nov 1), so Monday-first grid leads with Oct 26..31 (6 days)
    const weeks = buildMondayFirstCalendarWeeks(
      2026,
      11,
      [
        {
          date: '2026-11-01',
          dayStartUtc: '2026-10-31T17:00:00Z',
          dayEndUtc: '2026-11-01T16:59:59.999Z',
          netPnl: '125.5000',
          grossProfit: '125.5000',
          grossLossAbs: '0.0000',
          tradeCount: 2,
          winningTrades: 2,
          losingTrades: 0,
          breakevenTrades: 0,
          winRatePct: '100.0000',
        },
        {
          date: '2026-11-30',
          dayStartUtc: '2026-11-29T17:00:00Z',
          dayEndUtc: '2026-11-30T16:59:59.999Z',
          netPnl: '-20.2500',
          grossProfit: '10.0000',
          grossLossAbs: '30.2500',
          tradeCount: 3,
          winningTrades: 1,
          losingTrades: 2,
          breakevenTrades: 0,
          winRatePct: '33.3333',
        },
      ],
      '2026-11-30',
    );

    // Week 1 starts Monday 2026-10-26 (out of month) and ends Sunday 2026-11-01 (in month)
    expect(weeks[0]?.days[0]?.dateKey).toBe('2026-10-26');
    expect(weeks[0]?.days[0]?.inCurrentMonth).toBe(false);
    expect(weeks[0]?.days[6]?.dateKey).toBe('2026-11-01');
    expect(weeks[0]?.days[6]?.inCurrentMonth).toBe(true);
    expect(weeks[0]?.weeklyNetPnl).toBe('125.5000');
    expect(weeks[0]?.weeklyTrades).toBe(2);

    const lastWeek = weeks[weeks.length - 1];
    expect(lastWeek?.days[0]?.dateKey).toBe('2026-11-30');
    expect(lastWeek?.days[0]?.isToday).toBe(true);
    expect(lastWeek?.weeklyNetPnl).toBe('-20.2500');
    expect(lastWeek?.weeklyTrades).toBe(3);
  });

  it('converts percentage strings to discrete meter bar counts cleanly via BigInt', () => {
    expect(percentStringToSegments('0.0000', 28)).toBe(0);
    expect(percentStringToSegments('50.0000', 28)).toBe(14);
    expect(percentStringToSegments('100.0000', 28)).toBe(28);
    expect(percentStringToSegments('110.9700', 28)).toBe(28);
    expect(percentStringToSegments('-5.0000', 28)).toBe(0);
  });
});

describe('validation helpers', () => {
  it('validates positive decimals up to 4 fraction digits and integer cap', () => {
    expect(isValidPositiveDecimal('250.0000')).toBe(true);
    expect(isValidPositiveDecimal('0.0001')).toBe(true);
    expect(isValidPositiveDecimal('0.0000')).toBe(false);
    expect(isValidPositiveDecimal('100.0000', { maxScaled: 1_000_000n })).toBe(true);
    expect(isValidPositiveDecimal('100.0001', { maxScaled: 1_000_000n })).toBe(false);
    expect(isValidPositiveDecimal('1.23456')).toBe(false);
  });

  it('enforces backend warningRatio range [0.0100, 0.9900]', () => {
    expect(isValidWarningRatio('0.80')).toBe(true);
    expect(isValidWarningRatio('0.0100')).toBe(true);
    expect(isValidWarningRatio('0.9900')).toBe(true);
    expect(isValidWarningRatio('0.0')).toBe(false);
    expect(isValidWarningRatio('0.005')).toBe(false);
    expect(isValidWarningRatio('0.995')).toBe(false);
    expect(isValidWarningRatio('1.0')).toBe(false);
  });

  it('enforces whole integers strictly without parseInt partial acceptance', () => {
    expect(isValidPositiveInteger('3', 1, 1000)).toBe(true);
    expect(isValidPositiveInteger('90', 1, 3650)).toBe(true);
    expect(isValidPositiveInteger('2.5', 1, 1000)).toBe(false);
    expect(isValidPositiveInteger('90abc', 1, 3650)).toBe(false);
    expect(isValidPositiveInteger('0', 1, 3650)).toBe(false);
  });
});
