export type TradeSourceType = 'MT5_SYNC' | 'MANUAL';
export type TradeDirection = 'LONG' | 'SHORT';
export type TradeStatus = 'OPEN' | 'PARTIALLY_CLOSED' | 'CLOSED' | 'INCOMPLETE';

export type DealType =
  | 'BUY'
  | 'SELL'
  | 'BALANCE'
  | 'CREDIT'
  | 'CHARGE'
  | 'CORRECTION'
  | 'BONUS'
  | 'COMMISSION'
  | 'OTHER';

export type EntryType = 'IN' | 'OUT' | 'INOUT' | 'OUT_BY' | 'NONE';
export type AllocationRole = 'ENTRY' | 'EXIT';

export interface TradeSummary {
  id: string;
  tradingAccountId: string;
  mt5PositionId: string | null;
  legNo: number;
  version: string;
  sourceType: TradeSourceType;
  symbol: string;
  direction: TradeDirection;
  status: TradeStatus;
  openedAtUtc: string | null;
  closedAtUtc: string | null;
  avgEntryPrice: string | null;
  avgExitPrice: string | null;
  openedVolume: string;
  closedVolume: string;
  remainingVolume: string;
  realizedGrossPnl: string;
  commissionTotal: string;
  swapTotal: string;
  feeTotal: string;
  realizedNetPnl: string;
  initialRiskAmount: string | null;
  rMultiple: string | null;
  strategyTag: string | null;
  emotionTag: string | null;
  mistakeTags: string | null;
  rating: number | null;
}

export interface TradeDealAllocation {
  id: string;
  dealId: string;
  externalDealTicket: string;
  dealType: DealType;
  entryType: EntryType;
  role: AllocationRole;
  volume: string;
  price: string;
  profit: string;
  commission: string;
  swap: string;
  fee: string;
  dealTimeUtc: string;
  comment: string | null;
}

export interface TradeDetail extends TradeSummary {
  journalNotes: string | null;
  createdAt: string;
  updatedAt: string;
  deals: TradeDealAllocation[];
}

export interface PagedTradeResponse {
  content: TradeSummary[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export interface UpdateTradeJournalRequest {
  version: string;
  /** Non-null strings update/trim in backend; pass "" to clear a field. */
  strategyTag?: string;
  mistakeTags?: string;
  journalNotes?: string;
}

export interface RecomputeTradesResponse {
  tradingAccountId: string;
  positionsRecomputed: number;
  totalTrades: number;
}

export interface TradeListFilters {
  accountId?: string;
  symbol?: string;
  status?: TradeStatus | '';
  direction?: TradeDirection | '';
  from?: string;
  to?: string;
  page?: number;
  size?: number;
}
