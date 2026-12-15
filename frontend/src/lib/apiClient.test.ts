import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import {
  adaptEquityCurveForChart,
  apiClient,
  getStoredAccessToken,
  setStoredAccessToken,
  setUnauthorizedHandler,
} from './apiClient';
import { ApiRequestError } from '../types/api';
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

function createMemoryStorage(): Storage {
  const store = new Map<string, string>();
  return {
    get length() {
      return store.size;
    },
    clear: () => store.clear(),
    getItem: (key: string) => store.get(key) ?? null,
    key: (index: number) => Array.from(store.keys())[index] ?? null,
    removeItem: (key: string) => {
      store.delete(key);
    },
    setItem: (key: string, value: string) => {
      store.set(key, value);
    },
  };
}

describe('apiClient.intelligence', () => {
  let fetchMock: ReturnType<typeof vi.fn<typeof fetch>>;

  beforeEach(() => {
    vi.stubGlobal('window', { localStorage: createMemoryStorage() });
    fetchMock = vi.fn<typeof fetch>();
    vi.stubGlobal('fetch', fetchMock);
    setStoredAccessToken('jwt-test-token');
    setUnauthorizedHandler(null);
  });

  afterEach(() => {
    setUnauthorizedHandler(null);
    vi.useRealTimers();
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
  });

  it('calls GET /overview with optional from/to query params and bearer auth', async () => {
    const payload = { accountId: 'acc-1', quant: { closedTradeCount: 3 } };
    fetchMock.mockResolvedValueOnce(
      new Response(JSON.stringify(payload), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      }),
    );

    const res = await apiClient.intelligence.getOverview('acc/1', {
      from: '2026-10-01T00:00:00.000Z',
    });

    expect(res).toEqual(payload);
    expect(fetchMock).toHaveBeenCalledTimes(1);
    const [url, init] = fetchMock.mock.calls[0]!;
    expect(String(url)).toBe(
      'http://localhost:8080/api/v1/intelligence/accounts/acc%2F1/overview?from=2026-10-01T00%3A00%3A00.000Z',
    );
    expect(init?.method).toBe('GET');
    expect((init?.headers as Record<string, string>).Authorization).toBe(
      'Bearer jwt-test-token',
    );
  });

  it('calls GET /data-quality, GET /daily-mart, and POST /refresh on exact endpoints', async () => {
    fetchMock
      .mockResolvedValueOnce(
        new Response(JSON.stringify({ accountId: 'acc-2', reconciliationPassed: true }), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        }),
      )
      .mockResolvedValueOnce(
        new Response(JSON.stringify([{ tradeDateLocal: '2026-11-26' }]), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        }),
      )
      .mockResolvedValueOnce(
        new Response(JSON.stringify({ accountId: 'acc-2', goldDailyRowCount: 5 }), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        }),
      );

    await apiClient.intelligence.getDataQuality('acc-2');
    await apiClient.intelligence.getDailyMart('acc-2', {
      from: '2026-11-01',
      to: '2026-11-30',
    });
    await apiClient.intelligence.refreshMart('acc-2');

    expect(String(fetchMock.mock.calls[0]?.[0])).toBe(
      'http://localhost:8080/api/v1/intelligence/accounts/acc-2/data-quality',
    );
    expect(fetchMock.mock.calls[0]?.[1]?.method).toBe('GET');

    expect(String(fetchMock.mock.calls[1]?.[0])).toBe(
      'http://localhost:8080/api/v1/intelligence/accounts/acc-2/daily-mart?from=2026-11-01&to=2026-11-30',
    );
    expect(fetchMock.mock.calls[1]?.[1]?.method).toBe('GET');

    expect(String(fetchMock.mock.calls[2]?.[0])).toBe(
      'http://localhost:8080/api/v1/intelligence/accounts/acc-2/refresh',
    );
    expect(fetchMock.mock.calls[2]?.[1]?.method).toBe('POST');
  });

  it('exportDataset extracts quoted Content-Disposition filename and returns blob', async () => {
    fetchMock.mockResolvedValueOnce(
      new Response('trade_id,symbol\n1,XAUUSD\n', {
        status: 200,
        headers: {
          'Content-Type': 'text/csv;charset=UTF-8',
          'Content-Disposition':
            'attachment; filename="meridian-gold-trades-2026-12-14.csv"',
        },
      }),
    );

    const { blob, filename } = await apiClient.intelligence.exportDataset(
      'acc-3',
      'csv',
      { from: '2026-11-01T00:00:00Z' },
    );

    expect(filename).toBe('meridian-gold-trades-2026-12-14.csv');
    expect(await blob.text()).toBe('trade_id,symbol\n1,XAUUSD\n');
    const [url, init] = fetchMock.mock.calls[0]!;
    expect(String(url)).toBe(
      'http://localhost:8080/api/v1/intelligence/accounts/acc-3/export?format=csv&from=2026-11-01T00%3A00%3A00Z',
    );
    expect((init?.headers as Record<string, string>).Authorization).toBe(
      'Bearer jwt-test-token',
    );
  });

  it('exportDataset prefers RFC 5987 filename*=UTF-8 over filename= and decodes percent-encoding', async () => {
    fetchMock.mockResolvedValueOnce(
      new Response('trade_id,symbol\n1,XAUUSD\n', {
        status: 200,
        headers: {
          'Content-Type': 'text/csv;charset=UTF-8',
          'Content-Disposition':
            "attachment; filename=\"fallback.csv\"; filename*=UTF-8''meridian%20gold-trades-2026-12-15.csv",
        },
      }),
    );

    const { filename } = await apiClient.intelligence.exportDataset('acc-3', 'csv');
    expect(filename).toBe('meridian gold-trades-2026-12-15.csv');

    fetchMock.mockResolvedValueOnce(
      new Response('trade_id,symbol\n1,XAUUSD\n', {
        status: 200,
        headers: {
          'Content-Type': 'text/csv;charset=UTF-8',
          'Content-Disposition':
            "attachment; filename=\"safe-fallback.csv\"; filename*=UTF-8''%E0%A4%A",
        },
      }),
    );

    const malformedRes = await apiClient.intelligence.exportDataset('acc-3', 'csv');
    expect(malformedRes.filename).toBe('safe-fallback.csv');
  });

  it('exportDataset falls back to UTC-dated default filename when Content-Disposition is absent', async () => {
    vi.useFakeTimers();
    vi.setSystemTime(new Date('2026-12-15T14:30:00Z'));

    fetchMock.mockResolvedValueOnce(
      new Response('[{"tradeId":"1"}]', {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      }),
    );

    const { blob, filename } = await apiClient.intelligence.exportDataset(
      'acc-3',
      'json',
    );

    expect(filename).toBe('meridian-gold-trades-2026-12-15.json');
    expect(await blob.text()).toBe('[{"tradeId":"1"}]');
  });

  it('exportDataset clears token and invokes unauthorizedHandler on 401', async () => {
    const onUnauthorized = vi.fn();
    setUnauthorizedHandler(onUnauthorized);
    fetchMock.mockResolvedValueOnce(
      new Response(
        JSON.stringify({
          errorCode: 'UNAUTHORIZED',
          message: 'Session expired',
        }),
        {
          status: 401,
          headers: { 'Content-Type': 'application/json' },
        },
      ),
    );

    await expect(
      apiClient.intelligence.exportDataset('acc-3', 'csv'),
    ).rejects.toMatchObject({
      status: 401,
      errorCode: 'UNAUTHORIZED',
      message: 'Session expired',
    });

    expect(getStoredAccessToken()).toBeNull();
    expect(onUnauthorized).toHaveBeenCalledTimes(1);
  });

  it('exportDataset throws ApiRequestError on 400 JSON error and network error', async () => {
    fetchMock.mockResolvedValueOnce(
      new Response(
        JSON.stringify({
          errorCode: 'INVALID_EXPORT_FORMAT',
          message: 'format must be csv or json',
        }),
        {
          status: 400,
          headers: { 'Content-Type': 'application/json' },
        },
      ),
    );

    let caught: unknown;
    try {
      await apiClient.intelligence.exportDataset('acc-3', 'csv');
    } catch (err) {
      caught = err;
    }
    expect(caught).toBeInstanceOf(ApiRequestError);
    expect((caught as ApiRequestError).errorCode).toBe('INVALID_EXPORT_FORMAT');

    fetchMock.mockRejectedValueOnce(new TypeError('Failed to fetch'));
    await expect(
      apiClient.intelligence.exportDataset('acc-3', 'json'),
    ).rejects.toMatchObject({
      status: 0,
      errorCode: 'NETWORK_ERROR',
    });
  });
});
