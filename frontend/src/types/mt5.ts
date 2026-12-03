import type { AccountMode } from './account';

export type ConnectionStatus = 'PENDING' | 'CONNECTED' | 'DISCONNECTED' | 'ERROR' | 'REVOKED';

export interface Mt5Connection {
  id: string;
  tradingAccountId: string;
  accountName: string;
  mt5Server: string | null;
  mt5LoginMasked: string | null;
  accountMode: AccountMode | null;
  tokenPrefix: string;
  connectionStatus: ConnectionStatus;
  initialImportDays: number;
  lastSyncedDealTimeMsc: string | null;
  lastSyncedDealTicket: string | null;
  lastHeartbeatAtUtc: string | null;
  lastSuccessfulSyncAtUtc: string | null;
  lastServerUtcOffsetSec: number | null;
  eaVersion: string | null;
  lastErrorCode: string | null;
  lastErrorMessage: string | null;
  tokenRevokedAtUtc: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface Mt5ConnectionTokenResponse {
  integrationToken: string;
  connection: Mt5Connection;
}

export interface CreateMt5ConnectionRequest {
  tradingAccountId: string;
  initialImportDays?: number;
}
