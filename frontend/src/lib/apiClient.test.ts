import { describe, expect, it } from 'vitest';
import { adaptEquityCurveForChart } from './apiClient';
import type { EquityCurveResponse } from '../types/analytics';

describe('adaptEquityCurveForChart', () => {
  it('omits synthetic $0 Start point when startingBalance is 0 and first event is CASH_FLOW', () => {
    const curve: EquityCurveResponse = {
      tradingAccountId: 'acc-1',
      startingBalance: '0.0000',
      currentEquity: '9670.0500',
      maxDrawdownPct: '4.3003',
      totalNetCashFlow: '9500.0000',
      points: [
        {
          timestampUtc: '2026-11-25T10:00:00Z',
          eventType: 'CASH_FLOW',
          referenceId: 'deal-1',
          deltaAmount: '10000.0000',
          equity: '10000.0000',
          drawdownAmount: '0.0000',
          drawdownPct: '0.0000',
        },
        {
          timestampUtc: '2026-11-25T12:00:00Z',
          eventType: 'TRADE',
          referenceId: 'trade-1',
          deltaAmount: '-329.9500',
          equity: '9670.0500',
          drawdownAmount: '329.9500',
          drawdownPct: '3.2995',
        },
      ],
    };

    const result = adaptEquityCurveForChart(curve, 'USD', 'UTC');
    expect(result).toHaveLength(2);
    expect(result[0]?.eventType).toBe('CASH_FLOW');
    expect(result[0]?.equityFormatted).toBe('$10,000.00');
    expect(result[1]?.equityNumber).toBe(9670.05);
    expect(result[1]?.drawdownPctFormatted).toBe('3.30%');
  });

  it('includes Start baseline point when startingBalance is positive', () => {
    const curve: EquityCurveResponse = {
      tradingAccountId: 'acc-2',
      startingBalance: '10000.0000',
      currentEquity: '10250.0000',
      maxDrawdownPct: '0.0000',
      totalNetCashFlow: '0.0000',
      points: [
        {
          timestampUtc: '2026-11-25T12:00:00Z',
          eventType: 'TRADE',
          referenceId: 'trade-1',
          deltaAmount: '250.0000',
          equity: '10250.0000',
          drawdownAmount: '0.0000',
          drawdownPct: '0.0000',
        },
      ],
    };

    const result = adaptEquityCurveForChart(curve, 'USD', 'UTC');
    expect(result).toHaveLength(2);
    expect(result[0]?.eventType).toBe('START');
    expect(result[0]?.equityNumber).toBe(10000);
    expect(result[1]?.deltaFormatted).toBe('+$250.00');
  });
});
