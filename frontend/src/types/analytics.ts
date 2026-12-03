export interface AccountAnalyticsSummary {
  tradingAccountId: string;
  fromUtc: string | null;
  toUtc: string | null;
  totalClosedTrades: number;
  winningTrades: number;
  losingTrades: number;
  breakevenTrades: number;
  openTrades: number;
  incompleteTrades: number;
  winRatePct: string;
  profitFactor: string | null;
  expectancy: string;
  netPnl: string;
  grossProfit: string;
  grossLossAbs: string;
  avgWin: string;
  avgLossAbs: string;
  maxDrawdownPct: string;
  currentEquity: string;
  totalNetCashFlow: string;
}

export interface EquityPoint {
  timestampUtc: string;
  eventType: 'TRADE' | 'CASH_FLOW';
  referenceId: string;
  deltaAmount: string;
  equity: string;
  drawdownAmount: string;
  drawdownPct: string;
}

export interface EquityCurveResponse {
  tradingAccountId: string;
  startingBalance: string;
  currentEquity: string;
  maxDrawdownPct: string;
  totalNetCashFlow: string;
  points: EquityPoint[];
}

/**
 * Chart-only shape produced strictly inside apiClient's equity-curve chart adapter
 * right before passing data to Recharts. Raw money strings are preserved for tooltips.
 */
export interface EquityChartDatum {
  index: number;
  timestampUtc: string;
  label: string;
  eventType: 'START' | 'TRADE' | 'CASH_FLOW';
  referenceId: string;
  equityNumber: number;
  drawdownPctNumber: number;
  equityFormatted: string;
  deltaFormatted: string;
  drawdownPctFormatted: string;
}

export interface DailyCalendarPnl {
  date: string;
  dayStartUtc: string;
  dayEndUtc: string;
  netPnl: string;
  grossProfit: string;
  grossLossAbs: string;
  tradeCount: number;
  winningTrades: number;
  losingTrades: number;
  breakevenTrades: number;
  winRatePct: string;
}

export interface MonthlyCalendarPnlResponse {
  tradingAccountId: string;
  year: number;
  month: number;
  timezone: string;
  currency: string;
  monthlyNetPnl: string;
  totalClosedTrades: number;
  tradingDays: number;
  winningDays: number;
  losingDays: number;
  breakevenDays: number;
  bestDayPnl: string | null;
  worstDayPnl: string | null;
  days: DailyCalendarPnl[];
}
