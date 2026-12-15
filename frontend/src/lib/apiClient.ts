import type {
  AccountAnalyticsSummary,
  EquityChartDatum,
  EquityCurveResponse,
  MonthlyCalendarPnlResponse,
} from '../types/analytics';
import type { ApiErrorResponse } from '../types/api';
import { ApiRequestError } from '../types/api';
import type {
  CreateTradingAccountRequest,
  TradingAccount,
  UpdateTradingAccountRequest,
} from '../types/account';
import type { AskAnalystRequest, DigestResponse } from '../types/ai';
import type {
  AuthResponse,
  DisableTwoFactorRequest,
  EnableTwoFactorRequest,
  ForgotPasswordRequest,
  ForgotPasswordResponse,
  GoogleAuthRequest,
  LoginRequest,
  RegisterRequest,
  ResetPasswordRequest,
  TwoFactorSetupResponse,
  UserProfile,
  VerifyTwoFactorLoginRequest,
} from '../types/auth';
import type {
  CreateMt5ConnectionRequest,
  Mt5Connection,
  Mt5ConnectionTokenResponse,
} from '../types/mt5';
import type {
  DailyMartRow,
  DataIntelligenceOverview,
  DataQualityReport,
  ExportFormat,
} from '../types/intelligence';
import type {
  AccountRiskStatusResponse,
  AlertStatus,
  CreateRiskRuleRequest,
  RiskAlert,
  RiskRule,
  UpdateRiskRuleRequest,
} from '../types/risk';
import type {
  PagedTradeResponse,
  RecomputeTradesResponse,
  TradeDetail,
  TradeListFilters,
  UpdateTradeJournalRequest,
} from '../types/trade';
import { formatMoney, formatPercent, formatShortChartLabel } from './formatters';

const API_BASE_URL = (
  import.meta.env.VITE_API_BASE_URL as string | undefined
)?.replace(/\/+$/, '') || 'http://localhost:8080';

const TOKEN_STORAGE_KEY = 'meridian_ledger_jwt_v1';

let unauthorizedHandler: (() => void) | null = null;

export function setUnauthorizedHandler(handler: (() => void) | null): void {
  unauthorizedHandler = handler;
}

export function getStoredAccessToken(): string | null {
  try {
    return window.localStorage.getItem(TOKEN_STORAGE_KEY);
  } catch {
    return null;
  }
}

export function setStoredAccessToken(token: string | null): void {
  try {
    if (token) {
      window.localStorage.setItem(TOKEN_STORAGE_KEY, token);
    } else {
      window.localStorage.removeItem(TOKEN_STORAGE_KEY);
    }
  } catch {
    // Ignore storage quota errors in restricted browser modes
  }
}

interface RequestOptions {
  method?: 'GET' | 'POST' | 'PATCH' | 'DELETE';
  body?: unknown;
  query?: Record<string, string | number | undefined | null>;
  skipAuth?: boolean;
}

function buildUrl(
  path: string,
  query?: Record<string, string | number | undefined | null>,
): string {
  const url = new URL(`${API_BASE_URL}${path}`);
  if (query) {
    for (const [key, value] of Object.entries(query)) {
      if (value !== undefined && value !== null && value !== '') {
        url.searchParams.set(key, String(value));
      }
    }
  }
  return url.toString();
}

async function request<T>(path: string, options: RequestOptions = {}): Promise<T> {
  const { method = 'GET', body, query, skipAuth = false } = options;

  const headers: Record<string, string> = {
    Accept: 'application/json',
  };
  if (body !== undefined) {
    headers['Content-Type'] = 'application/json';
  }
  if (!skipAuth) {
    const token = getStoredAccessToken();
    if (token) {
      headers.Authorization = `Bearer ${token}`;
    }
  }

  let response: Response;
  try {
    response = await fetch(buildUrl(path, query), {
      method,
      headers,
      body: body !== undefined ? JSON.stringify(body) : undefined,
    });
  } catch {
    throw new ApiRequestError(
      0,
      'NETWORK_ERROR',
      'Unable to reach the trading journal server. Check that the backend is running.',
    );
  }

  if (response.status === 204) {
    return undefined as T;
  }

  const contentType = response.headers.get('content-type') ?? '';
  const isJson = contentType.includes('application/json');
  const payload = isJson ? await response.json().catch(() => null) : null;

  if (!response.ok) {
    if (response.status === 401 && !skipAuth) {
      setStoredAccessToken(null);
      unauthorizedHandler?.();
    }

    const apiError = payload as Partial<ApiErrorResponse> | null;
    throw new ApiRequestError(
      response.status,
      apiError?.errorCode ?? `HTTP_${response.status}`,
      apiError?.message ?? `Request failed with status ${response.status}.`,
      apiError?.validationErrors ?? null,
    );
  }

  return payload as T;
}

/**
 * Chart adapter: the SOLE place in the frontend where money strings are
 * converted to JS numbers right before passing series data to Recharts.
 */
export function adaptEquityCurveForChart(
  curve: EquityCurveResponse,
  currency: string,
  timeZone?: string,
  options?: { locale?: string; startLabel?: string },
): EquityChartDatum[] {
  const points: EquityChartDatum[] = [];
  const locale = options?.locale ?? 'en-GB';
  const startLabel = options?.startLabel ?? 'Start';

  if (curve.points.length > 0) {
    const firstPoint = curve.points[0];
    const startingBalanceIsZero = /^[+-]?0+(?:\.0+)?$/.test(curve.startingBalance.trim());
    const startsWithDepositFunding =
      startingBalanceIsZero && firstPoint?.eventType === 'CASH_FLOW';

    if (firstPoint && !startsWithDepositFunding) {
      const startNumeric = Number(curve.startingBalance);
      if (Number.isFinite(startNumeric)) {
        points.push({
          index: 0,
          timestampUtc: firstPoint.timestampUtc,
          label: startLabel,
          eventType: 'START',
          referenceId: 'baseline',
          equityNumber: startNumeric,
          drawdownPctNumber: 0,
          equityFormatted: formatMoney(curve.startingBalance, currency),
          deltaFormatted: formatMoney('0', currency, { signed: true }),
          drawdownPctFormatted: formatPercent('0', 2),
        });
      }
    }
  }

  curve.points.forEach((pt, idx) => {
    const equityNumber = Number(pt.equity);
    const drawdownPctNumber = Number(pt.drawdownPct);
    points.push({
      index: idx + 1,
      timestampUtc: pt.timestampUtc,
      label: formatShortChartLabel(pt.timestampUtc, timeZone, locale),
      eventType: pt.eventType,
      referenceId: pt.referenceId,
      equityNumber: Number.isFinite(equityNumber) ? equityNumber : 0,
      drawdownPctNumber: Number.isFinite(drawdownPctNumber) ? drawdownPctNumber : 0,
      equityFormatted: formatMoney(pt.equity, currency),
      deltaFormatted: formatMoney(pt.deltaAmount, currency, { signed: true }),
      drawdownPctFormatted: formatPercent(pt.drawdownPct, 2),
    });
  });

  return points;
}

export const apiClient = {
  auth: {
    login: (payload: LoginRequest) =>
      request<AuthResponse>('/api/v1/auth/login', {
        method: 'POST',
        body: payload,
        skipAuth: true,
      }),
    verifyTwoFactorLogin: (payload: VerifyTwoFactorLoginRequest) =>
      request<AuthResponse>('/api/v1/auth/login/2fa', {
        method: 'POST',
        body: payload,
        skipAuth: true,
      }),
    googleAuth: (payload: GoogleAuthRequest) =>
      request<AuthResponse>('/api/v1/auth/google', {
        method: 'POST',
        body: payload,
        skipAuth: true,
      }),
    register: (payload: RegisterRequest) =>
      request<AuthResponse>('/api/v1/auth/register', {
        method: 'POST',
        body: payload,
        skipAuth: true,
      }),
    forgotPassword: (payload: ForgotPasswordRequest) =>
      request<ForgotPasswordResponse>('/api/v1/auth/forgot-password', {
        method: 'POST',
        body: payload,
        skipAuth: true,
      }),
    resetPassword: (payload: ResetPasswordRequest) =>
      request<{ message: string }>('/api/v1/auth/reset-password', {
        method: 'POST',
        body: payload,
        skipAuth: true,
      }),
    me: () => request<UserProfile>('/api/v1/auth/me'),
    setupTwoFactor: () =>
      request<TwoFactorSetupResponse>('/api/v1/auth/2fa/setup', {
        method: 'POST',
      }),
    enableTwoFactor: (payload: EnableTwoFactorRequest) =>
      request<UserProfile>('/api/v1/auth/2fa/enable', {
        method: 'POST',
        body: payload,
      }),
    disableTwoFactor: (payload: DisableTwoFactorRequest) =>
      request<UserProfile>('/api/v1/auth/2fa/disable', {
        method: 'POST',
        body: payload,
      }),
  },

  accounts: {
    list: () => request<TradingAccount[]>('/api/v1/accounts'),
    get: (accountId: string) =>
      request<TradingAccount>(`/api/v1/accounts/${encodeURIComponent(accountId)}`),
    create: (payload: CreateTradingAccountRequest) =>
      request<TradingAccount>('/api/v1/accounts', {
        method: 'POST',
        body: payload,
      }),
    update: (accountId: string, payload: UpdateTradingAccountRequest) =>
      request<TradingAccount>(`/api/v1/accounts/${encodeURIComponent(accountId)}`, {
        method: 'PATCH',
        body: payload,
      }),
    archive: (accountId: string) =>
      request<void>(`/api/v1/accounts/${encodeURIComponent(accountId)}`, {
        method: 'DELETE',
      }),
  },

  mt5: {
    listConnections: () => request<Mt5Connection[]>('/api/v1/mt5/connections'),
    getConnectionByAccount: (accountId: string) =>
      request<Mt5Connection>(
        `/api/v1/mt5/connections/account/${encodeURIComponent(accountId)}`,
      ),
    createConnection: (payload: CreateMt5ConnectionRequest) =>
      request<Mt5ConnectionTokenResponse>('/api/v1/mt5/connections', {
        method: 'POST',
        body: payload,
      }),
    rotateToken: (integrationId: string) =>
      request<Mt5ConnectionTokenResponse>(
        `/api/v1/mt5/connections/${encodeURIComponent(integrationId)}/rotate`,
        { method: 'POST' },
      ),
    revokeToken: (integrationId: string) =>
      request<Mt5Connection>(
        `/api/v1/mt5/connections/${encodeURIComponent(integrationId)}/revoke`,
        { method: 'POST' },
      ),
  },

  trades: {
    list: (filters: TradeListFilters) =>
      request<PagedTradeResponse>('/api/v1/trades', {
        query: {
          accountId: filters.accountId,
          symbol: filters.symbol,
          status: filters.status || undefined,
          direction: filters.direction || undefined,
          from: filters.from,
          to: filters.to,
          page: filters.page ?? 0,
          size: filters.size ?? 20,
        },
      }),
    getDetail: (tradeId: string) =>
      request<TradeDetail>(`/api/v1/trades/${encodeURIComponent(tradeId)}`),
    updateJournal: (tradeId: string, payload: UpdateTradeJournalRequest) =>
      request<TradeDetail>(
        `/api/v1/trades/${encodeURIComponent(tradeId)}/journal`,
        {
          method: 'PATCH',
          body: payload,
        },
      ),
    recompute: (accountId: string) =>
      request<RecomputeTradesResponse>(
        `/api/v1/accounts/${encodeURIComponent(accountId)}/trades/recompute`,
        { method: 'POST' },
      ),
  },

  analytics: {
    getSummary: (accountId: string, params?: { from?: string; to?: string }) =>
      request<AccountAnalyticsSummary>(
        `/api/v1/analytics/accounts/${encodeURIComponent(accountId)}/summary`,
        {
          query: {
            from: params?.from,
            to: params?.to,
          },
        },
      ),
    getEquityCurve: (accountId: string, params?: { from?: string; to?: string }) =>
      request<EquityCurveResponse>(
        `/api/v1/analytics/accounts/${encodeURIComponent(accountId)}/equity-curve`,
        {
          query: {
            from: params?.from,
            to: params?.to,
          },
        },
      ),
    getCalendar: (accountId: string, params?: { year?: number; month?: number }) =>
      request<MonthlyCalendarPnlResponse>(
        `/api/v1/analytics/accounts/${encodeURIComponent(accountId)}/calendar`,
        {
          query: {
            year: params?.year,
            month: params?.month,
          },
        },
      ),
  },

  risk: {
    listRules: (accountId: string) =>
      request<RiskRule[]>(
        `/api/v1/risk/accounts/${encodeURIComponent(accountId)}/rules`,
      ),
    getAccountStatus: (accountId: string) =>
      request<AccountRiskStatusResponse>(
        `/api/v1/risk/accounts/${encodeURIComponent(accountId)}/status`,
      ),
    createRule: (accountId: string, payload: CreateRiskRuleRequest) =>
      request<RiskRule>(
        `/api/v1/risk/accounts/${encodeURIComponent(accountId)}/rules`,
        {
          method: 'POST',
          body: payload,
        },
      ),
    updateRule: (ruleId: string, payload: UpdateRiskRuleRequest) =>
      request<RiskRule>(`/api/v1/risk/rules/${encodeURIComponent(ruleId)}`, {
        method: 'PATCH',
        body: payload,
      }),
    deleteRule: (ruleId: string) =>
      request<void>(`/api/v1/risk/rules/${encodeURIComponent(ruleId)}`, {
        method: 'DELETE',
      }),
    listAlerts: (params?: { accountId?: string; status?: AlertStatus | '' }) =>
      request<RiskAlert[]>('/api/v1/risk/alerts', {
        query: {
          accountId: params?.accountId,
          status: params?.status || undefined,
        },
      }),
    acknowledgeAlert: (alertId: string) =>
      request<RiskAlert>(
        `/api/v1/risk/alerts/${encodeURIComponent(alertId)}/acknowledge`,
        { method: 'POST' },
      ),
  },

  ai: {
    generateDigest: (accountId: string) =>
      request<DigestResponse>(
        `/api/v1/ai/accounts/${encodeURIComponent(accountId)}/digest`,
        { method: 'POST' },
      ),
    askAnalyst: (accountId: string, payload: AskAnalystRequest) =>
      request<DigestResponse>(
        `/api/v1/ai/accounts/${encodeURIComponent(accountId)}/ask`,
        {
          method: 'POST',
          body: payload,
        },
      ),
  },

  intelligence: {
    getOverview: (accountId: string, params?: { from?: string; to?: string }) =>
      request<DataIntelligenceOverview>(
        `/api/v1/intelligence/accounts/${encodeURIComponent(accountId)}/overview`,
        {
          query: {
            from: params?.from,
            to: params?.to,
          },
        },
      ),
    getDataQuality: (accountId: string) =>
      request<DataQualityReport>(
        `/api/v1/intelligence/accounts/${encodeURIComponent(accountId)}/data-quality`,
      ),
    getDailyMart: (accountId: string, params?: { from?: string; to?: string }) =>
      request<DailyMartRow[]>(
        `/api/v1/intelligence/accounts/${encodeURIComponent(accountId)}/daily-mart`,
        {
          query: {
            from: params?.from,
            to: params?.to,
          },
        },
      ),
    refreshMart: (accountId: string) =>
      request<DataQualityReport>(
        `/api/v1/intelligence/accounts/${encodeURIComponent(accountId)}/refresh`,
        { method: 'POST' },
      ),
    exportDataset: async (
      accountId: string,
      format: ExportFormat,
      params?: { from?: string; to?: string },
    ): Promise<{ blob: Blob; filename: string }> => {
      const headers: Record<string, string> = {
        Accept: format === 'csv' ? 'text/csv, application/json' : 'application/json',
      };
      const token = getStoredAccessToken();
      if (token) {
        headers.Authorization = `Bearer ${token}`;
      }

      let response: Response;
      try {
        response = await fetch(
          buildUrl(
            `/api/v1/intelligence/accounts/${encodeURIComponent(accountId)}/export`,
            {
              format,
              from: params?.from,
              to: params?.to,
            },
          ),
          {
            method: 'GET',
            headers,
          },
        );
      } catch {
        throw new ApiRequestError(
          0,
          'NETWORK_ERROR',
          'Unable to reach the trading journal server. Check that the backend is running.',
        );
      }

      if (!response.ok) {
        if (response.status === 401) {
          setStoredAccessToken(null);
          unauthorizedHandler?.();
        }

        const contentType = response.headers.get('content-type') ?? '';
        const isJson = contentType.includes('application/json');
        const payload = isJson ? await response.json().catch(() => null) : null;
        const apiError = payload as Partial<ApiErrorResponse> | null;
        throw new ApiRequestError(
          response.status,
          apiError?.errorCode ?? `HTTP_${response.status}`,
          apiError?.message ?? `Request failed with status ${response.status}.`,
          apiError?.validationErrors ?? null,
        );
      }

      const fallbackFilename = `meridian-gold-trades-${new Date().toISOString().slice(0, 10)}.${format}`;
      const contentDisposition = response.headers.get('content-disposition');
      let rfc5987Filename: string | null = null;
      if (contentDisposition) {
        const rfc5987Match = /filename\*=UTF-8''([^;\s]+)/i.exec(contentDisposition);
        if (rfc5987Match?.[1]) {
          try {
            const decoded = decodeURIComponent(rfc5987Match[1]);
            if (decoded.trim()) {
              rfc5987Filename = decoded;
            }
          } catch {
            rfc5987Filename = null;
          }
        }
      }
      const quotedMatch = contentDisposition
        ? /filename="([^"]+)"/i.exec(contentDisposition)
        : null;
      const unquotedMatch = contentDisposition
        ? /filename=([^;\s]+)/i.exec(contentDisposition)
        : null;
      const filename =
        rfc5987Filename ?? quotedMatch?.[1] ?? unquotedMatch?.[1] ?? fallbackFilename;
      const blob = await response.blob();
      return { blob, filename };
    },
  },
};
