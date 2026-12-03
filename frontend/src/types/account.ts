export type AccountType = 'PERSONAL' | 'DEMO' | 'PROP' | 'OTHER';
export type SourceType = 'MT5_SYNC' | 'MANUAL';
export type AccountMode = 'HEDGING' | 'NETTING';
export type AccountStatus = 'ACTIVE' | 'ARCHIVED';

export interface TradingAccount {
  id: string;
  accountName: string;
  brokerName: string | null;
  mt5Server: string | null;
  mt5LoginMasked: string | null;
  accountType: AccountType;
  sourceType: SourceType;
  accountMode: AccountMode | null;
  currency: string;
  timezone: string;
  initialBalance: string;
  currentBalance: string | null;
  currentEquity: string | null;
  accountStatus: AccountStatus;
  createdAt: string;
  updatedAt: string;
}

export interface CreateTradingAccountRequest {
  accountName: string;
  brokerName?: string;
  mt5Server?: string;
  mt5Login?: string;
  accountType?: AccountType;
  sourceType?: SourceType;
  currency?: string;
  timezone?: string;
  /** Decimal string (e.g. "10000.0000"); never send a JSON number */
  initialBalance?: string;
}

export interface UpdateTradingAccountRequest {
  accountName?: string;
  brokerName?: string;
  mt5Server?: string;
  mt5Login?: string;
  accountType?: AccountType;
  currency?: string;
  timezone?: string;
  /** Decimal string (e.g. "0.0000"); never send a JSON number */
  initialBalance?: string;
  accountStatus?: AccountStatus;
}
