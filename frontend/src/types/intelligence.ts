export type ExportFormat = 'csv' | 'json';

export type DimensionTabKey =
  | 'session'
  | 'symbol'
  | 'strategy'
  | 'emotion'
  | 'holdingBucket';

export interface QuantMetrics {
  closedTradeCount: number;
  netPnl: string;
  grossProfit: string;
  grossLossAbs: string;
  winRatePct: string;
  profitFactor: string | null;
  payoffRatio: string | null;
  expectancy: string;
  kellyFractionPct: string | null;
  halfKellyFractionPct: string | null;
  tradeSharpeRatio: string | null;
  tradeSortinoRatio: string | null;
  recoveryFactor: string | null;
  costDragPct: string | null;
  totalCostAbs: string;
  maxWinStreak: number;
  maxLossStreak: number;
  avgHoldingSeconds: string | number;
}

export interface DimensionSlice {
  key: string;
  tradeCount: number;
  winningTrades: number;
  losingTrades: number;
  breakevenTrades: number;
  winRatePct: string;
  netPnl: string;
  grossProfit: string;
  grossLossAbs: string;
  profitFactor: string | null;
  expectancy: string;
  totalVolume: string;
  avgHoldingSeconds: string | number;
}

export interface HeatmapCell {
  dayOfWeek: number;
  hourOfDay: number;
  tradeCount: number;
  winningTrades: number;
  netPnl: string;
  winRatePct: string;
}

export interface FlaggedTradeSample {
  tradeId: string;
  symbol: string;
  direction: string | null;
  openedAtUtc: string | null;
  closedAtUtc: string | null;
  openedVolume: string | null;
  realizedNetPnl: string;
  anomalyType: 'REVENGE_TRADE' | 'LOT_SPIKE' | 'OVERTRADING_DAY' | string;
  metricValue: string;
  reason: string;
}

export interface AnomalySummary {
  revengeTradeCount: number;
  revengeNetPnl: string;
  nonRevengeNetPnl: string;
  lotSpikeCount: number;
  lotSpikeNetPnl: string;
  overtradingDayCount: number;
  overtradingNetPnl: string;
  medianDailyTrades: string;
  flaggedSamples: FlaggedTradeSample[];
}

export interface DataIntelligenceOverview {
  accountId: string;
  accountName: string;
  currency: string;
  timezone: string;
  fromUtc: string | null;
  toUtc: string | null;
  quant: QuantMetrics;
  bySession: DimensionSlice[];
  bySymbol: DimensionSlice[];
  byStrategy: DimensionSlice[];
  byEmotion: DimensionSlice[];
  byHoldingBucket: DimensionSlice[];
  heatmap: HeatmapCell[];
  anomalies: AnomalySummary;
}

export interface DataQualitySnapshot {
  id: string;
  bronzeDealCount: number;
  silverTradeCount: number;
  goldDailyRowCount: number;
  unallocatedTradingDeals: number;
  incompleteTradeCount: number;
  bronzeNetPnl: string;
  silverNetPnl: string;
  reconciliationDiff: string;
  reconciliationPassed: boolean;
  journalCompletenessPct: string;
  ingestionLagSeconds: string | number | null;
  overallQualityScore: string;
  evaluatedAtUtc: string;
}

export interface DataQualityReport {
  accountId: string;
  accountName: string;
  currency: string;
  bronzeDealCount: number;
  silverTradeCount: number;
  goldDailyRowCount: number;
  allocationRowCount: number;
  unallocatedTradingDeals: number;
  incompleteTradeCount: number;
  bronzeNetPnl: string;
  silverNetPnl: string;
  reconciliationDiff: string;
  reconciliationPassed: boolean;
  journalCompletenessPct: string;
  ingestionLagSeconds: string | number | null;
  lastSyncAtUtc: string | null;
  lastMartRefreshAtUtc: string | null;
  accuracyScore: string;
  lineageScore: string;
  completenessScore: string;
  freshnessScore: string;
  overallQualityScore: string;
  recentSnapshots: DataQualitySnapshot[];
}

export interface DailyMartRow {
  tradeDateLocal: string;
  closedTradeCount: number;
  winningTrades: number;
  losingTrades: number;
  breakevenTrades: number;
  grossProfit: string;
  grossLossAbs: string;
  netPnl: string;
  commissionTotal: string;
  swapTotal: string;
  feeTotal: string;
  totalVolume: string;
  avgHoldingSeconds: string | number;
  avgRMultiple: string | null;
  taggedTradeCount: number;
  revengeTradeCount: number;
  lotSpikeTradeCount: number;
  refreshedAtUtc: string;
}
