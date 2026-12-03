export type RiskRuleType =
  | 'MAX_DAILY_LOSS_AMT'
  | 'MAX_DAILY_LOSS_PCT'
  | 'MAX_CONSECUTIVE_LOSSES'
  | 'MAX_DRAWDOWN_PCT'
  | 'MAX_POSITION_LOT';

export type AlertSeverity = 'WARNING' | 'CRITICAL';
export type AlertStatus = 'OPEN' | 'ACKNOWLEDGED';
export type DeliveryStatus = 'PENDING' | 'SENT' | 'FAILED' | 'SKIPPED';

export interface RiskRule {
  id: string;
  tradingAccountId: string;
  ruleType: RiskRuleType;
  thresholdValue: string;
  warningRatio: string | null;
  active: boolean;
  notifyChannels: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface CreateRiskRuleRequest {
  ruleType: RiskRuleType;
  /** Decimal string (e.g. "250.0000") */
  thresholdValue: string;
  /** Optional decimal string between "0.0100" and "0.9900" */
  warningRatio?: string;
  active?: boolean;
  notifyChannels?: string;
}

export interface UpdateRiskRuleRequest {
  thresholdValue?: string;
  warningRatio?: string;
  active?: boolean;
  notifyChannels?: string;
}

export interface RiskAlert {
  id: string;
  tradingAccountId: string;
  accountName: string;
  riskRuleId: string;
  ruleType: RiskRuleType;
  alertType: string;
  severity: AlertSeverity;
  periodKey: string;
  observedValue: string;
  thresholdValue: string;
  title: string;
  details: string;
  aiSummary: string | null;
  alertStatus: AlertStatus;
  deliveryStatus: DeliveryStatus;
  deliveryAttempts: number;
  lastDeliveryError: string | null;
  triggeredAtUtc: string;
  acknowledgedAtUtc: string | null;
}

export type RiskGuardrailStatus = 'SAFE' | 'WARNING' | 'BREACHED' | 'PAUSED';

export interface RiskRuleProgress {
  ruleId: string;
  ruleType: RiskRuleType;
  active: boolean;
  thresholdValue: string;
  warningRatio: string | null;
  usedValue: string;
  remainingValue: string;
  usedPct: string;
  status: RiskGuardrailStatus;
}

export interface AccountRiskStatusResponse {
  tradingAccountId: string;
  timezone: string;
  currency: string;
  localDate: string;
  startOfDayBalance: string;
  todayRealizedNetPnl: string;
  todayDailyLossAmt: string;
  todayDailyLossPct: string;
  todayClosedTrades: number;
  currentConsecutiveLosses: number;
  rules: RiskRuleProgress[];
}
