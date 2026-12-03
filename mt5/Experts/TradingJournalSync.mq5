//+------------------------------------------------------------------+
//|                                           TradingJournalSync.mq5 |
//|                        Trading Journal Platform — Read-Only Sync |
//|   STRICTLY READ-ONLY: No OrderSend, no trading, no credentials.  |
//|   SECURITY: Never Print/Alert/Comment InpIntegrationToken.       |
//+------------------------------------------------------------------+
#property copyright "Trading Journal Platform"
#property version   "1.01"

//--- User Inputs
input string InpApiBaseUrl        = "http://127.0.0.1:8080"; // Backend base URL (must be whitelisted in MT5 WebRequest)
input string InpIntegrationToken  = "";                      // One-time X-Integration-Token from web UI (NEVER printed)
input int    InpSyncIntervalSec   = 30;                      // Polling interval in seconds (15..300)
input int    InpOverlapSec        = 300;                     // Overlap window in seconds to catch delayed deals
input int    InpBatchSize         = 100;                     // Max deals per HTTP batch (backend cap = 100)
input int    InpInitialImportDays = 90;                      // Fallback history lookback if server does not override
input string InpCheckpointFile    = "";                      // Optional custom filename in MQL5/Files/ (blank = auto per server+login)

//--- Constants
#define EA_VERSION         "1.0.1"
#define HTTP_TIMEOUT_MS    10000
#define MAX_BACKOFF_SEC    600

//--- Runtime State
struct DealRecord
{
   ulong  ticket;
   ulong  orderTicket;
   ulong  positionId;
   long   timeMsc;
   string symbol;
   string dealType;
   string entryType;
   double volume;
   double price;
   double profit;
   double commission;
   double swap;
   double fee;
   ulong  magic;
   string reason;
   string comment;
};

long     g_lastSyncedTimeMsc   = 0;
ulong    g_lastSyncedTicket    = 0;
int      g_consecutiveErrors   = 0;
datetime g_nextAllowedSyncUtc  = 0;
int      g_effectiveBatchSize  = 100;
int      g_effectiveInterval   = 30;
int      g_effectiveImportDays = 90;
string   g_checkpointPath      = "";
bool     g_firstTimerTick      = true;

//+------------------------------------------------------------------+
//| Expert initialization function                                   |
//+------------------------------------------------------------------+
int OnInit()
{
   if(StringLen(TrimString(InpApiBaseUrl)) == 0)
   {
      Print("[TJ-Sync] Configuration error: InpApiBaseUrl is required.");
      return(INIT_PARAMETERS_INCORRECT);
   }
   if(StringLen(TrimString(InpIntegrationToken)) == 0)
   {
      Print("[TJ-Sync] Configuration error: InpIntegrationToken is required.");
      return(INIT_PARAMETERS_INCORRECT);
   }

   g_effectiveInterval   = MathMax(15, MathMin(300, InpSyncIntervalSec));
   g_effectiveBatchSize  = MathMax(1, MathMin(100, InpBatchSize));
   g_effectiveImportDays = MathMax(1, InpInitialImportDays);
   g_checkpointPath      = ResolveCheckpointFilename();
   g_firstTimerTick      = true;

   LoadCheckpoint();

   // Schedule initial sync 1s after init so OnInit never blocks the terminal UI thread
   if(!EventSetTimer(1))
   {
      Print("[TJ-Sync] Failed to start OnTimer.");
      return(INIT_FAILED);
   }

   Print("[TJ-Sync] Initialized read-only sync EA v", EA_VERSION,
         " interval=", g_effectiveInterval, "s batchMax=", g_effectiveBatchSize,
         " checkpointFile=", g_checkpointPath,
         " checkpointTimeMsc=", g_lastSyncedTimeMsc, " checkpointTicket=", (string)g_lastSyncedTicket);

   return(INIT_SUCCEEDED);
}

//+------------------------------------------------------------------+
//| Expert deinitialization function                                 |
//+------------------------------------------------------------------+
void OnDeinit(const int reason)
{
   EventKillTimer();
   Print("[TJ-Sync] Stopped read-only sync EA (reason=", reason, ").");
}

//+------------------------------------------------------------------+
//| OnTimer polling handler (single-file MVP per Phase 3 spec)       |
//+------------------------------------------------------------------+
void OnTimer()
{
   if(g_firstTimerTick)
   {
      g_firstTimerTick = false;
      EventSetTimer(g_effectiveInterval);
   }

   if(IsStopped())
   {
      return;
   }

   if(g_nextAllowedSyncUtc > 0 && TimeGMT() < g_nextAllowedSyncUtc)
   {
      return;
   }

   RunSyncCycle();
}

//+------------------------------------------------------------------+
//| Execute heartbeat followed by incremental deal batch sync        |
//+------------------------------------------------------------------+
void RunSyncCycle()
{
   if(!SendHeartbeat())
   {
      ScheduleBackoff();
      return;
   }

   if(!SyncDealHistory())
   {
      ScheduleBackoff();
      return;
   }

   if(g_consecutiveErrors > 0)
   {
      Print("[TJ-Sync] Sync recovered after ", g_consecutiveErrors, " failed attempt(s).");
   }
   g_consecutiveErrors  = 0;
   g_nextAllowedSyncUtc = 0;
}

//+------------------------------------------------------------------+
//| POST /api/v1/mt5/sync/heartbeat                                  |
//+------------------------------------------------------------------+
bool SendHeartbeat()
{
   string serverName = AccountInfoString(ACCOUNT_SERVER);
   string loginStr   = IntegerToString(AccountInfoInteger(ACCOUNT_LOGIN));
   string balanceStr = DoubleToString(AccountInfoDouble(ACCOUNT_BALANCE), 4);
   string equityStr  = DoubleToString(AccountInfoDouble(ACCOUNT_EQUITY), 4);
   int    offsetSec  = ComputeServerUtcOffsetSec();
   string marginMode = MapAccountMarginMode();

   string body = "{"
      + "\"mt5Server\":\"" + JsonEscape(serverName) + "\","
      + "\"mt5Login\":\"" + JsonEscape(loginStr) + "\","
      + "\"balance\":\"" + balanceStr + "\","
      + "\"equity\":\"" + equityStr + "\","
      + "\"serverUtcOffsetSec\":" + IntegerToString(offsetSec) + ","
      + "\"accountMarginMode\":\"" + marginMode + "\","
      + "\"eaVersion\":\"" + EA_VERSION + "\""
      + "}";

   string responseBody = "";
   int httpStatus = PostJson("/api/v1/mt5/sync/heartbeat", body, responseBody);
   if(httpStatus == 200)
   {
      ApplyHeartbeatResponse(responseBody);
      return true;
   }

   LogHttpFailure("heartbeat", httpStatus);
   return false;
}

//+------------------------------------------------------------------+
//| Seed initialImportDays and missing cursor from heartbeat JSON    |
//+------------------------------------------------------------------+
void ApplyHeartbeatResponse(const string responseBody)
{
   if(StringLen(responseBody) == 0)
   {
      return;
   }

   string importDaysRaw = ExtractJsonToken(responseBody, "initialImportDays");
   if(StringLen(importDaysRaw) > 0)
   {
      int serverDays = (int)StringToInteger(importDaysRaw);
      if(serverDays > 0)
      {
         g_effectiveImportDays = serverDays;
      }
   }

   // If local checkpoint file was lost or blank, adopt the backend's monotonic cursor
   if(g_lastSyncedTimeMsc == 0 && g_lastSyncedTicket == 0)
   {
      string cursorTimeStr   = ExtractJsonToken(responseBody, "dealTimeMsc");
      string cursorTicketStr = ExtractJsonToken(responseBody, "dealTicket");
      if(StringLen(cursorTimeStr) > 0 && StringLen(cursorTicketStr) > 0)
      {
         long  serverTime   = StringToInteger(cursorTimeStr);
         ulong serverTicket = ParseUlong(cursorTicketStr);
         if(serverTime > 0 && serverTicket > 0)
         {
            g_lastSyncedTimeMsc = serverTime;
            g_lastSyncedTicket  = serverTicket;
            SaveCheckpoint();
            Print("[TJ-Sync] Restored checkpoint from server cursor: timeMsc=",
                  g_lastSyncedTimeMsc, " ticket=", (string)g_lastSyncedTicket);
         }
      }
   }
}

//+------------------------------------------------------------------+
//| Query MT5 history from checkpoint minus overlap and POST batches |
//+------------------------------------------------------------------+
bool SyncDealHistory()
{
   datetime toServerTime   = TimeCurrent() + 60;
   datetime fromServerTime = ComputeHistoryStartServerTime();

   if(!HistorySelect(fromServerTime, toServerTime))
   {
      Print("[TJ-Sync] HistorySelect failed, error=", GetLastError());
      return false;
   }

   int totalDeals = HistoryDealsTotal();
   if(totalDeals <= 0)
   {
      return true;
   }

   DealRecord records[];
   ArrayResize(records, 0, totalDeals);

   for(int i = 0; i < totalDeals; i++)
   {
      if(IsStopped())
      {
         return false;
      }

      ulong ticket = HistoryDealGetTicket(i);
      if(ticket == 0)
      {
         continue;
      }

      long dealTimeMsc = HistoryDealGetInteger(ticket, DEAL_TIME_MSC);

      // Skip deals strictly older than checkpoint - overlap window
      if(g_lastSyncedTimeMsc > 0)
      {
         long cutoffMsc = g_lastSyncedTimeMsc - ((long)InpOverlapSec * 1000);
         if(dealTimeMsc < cutoffMsc)
         {
            continue;
         }
      }

      int idx = ArraySize(records);
      ArrayResize(records, idx + 1);

      records[idx].ticket      = ticket;
      records[idx].orderTicket = (ulong)HistoryDealGetInteger(ticket, DEAL_ORDER);
      records[idx].positionId  = (ulong)HistoryDealGetInteger(ticket, DEAL_POSITION_ID);
      records[idx].timeMsc     = dealTimeMsc;
      records[idx].symbol      = HistoryDealGetString(ticket, DEAL_SYMBOL);
      records[idx].dealType    = MapDealType((ENUM_DEAL_TYPE)HistoryDealGetInteger(ticket, DEAL_TYPE));
      records[idx].entryType   = MapEntryType((ENUM_DEAL_ENTRY)HistoryDealGetInteger(ticket, DEAL_ENTRY));
      records[idx].volume      = HistoryDealGetDouble(ticket, DEAL_VOLUME);
      records[idx].price       = HistoryDealGetDouble(ticket, DEAL_PRICE);
      records[idx].profit      = HistoryDealGetDouble(ticket, DEAL_PROFIT);
      records[idx].commission  = HistoryDealGetDouble(ticket, DEAL_COMMISSION);
      records[idx].swap        = HistoryDealGetDouble(ticket, DEAL_SWAP);
      records[idx].fee         = HistoryDealGetDouble(ticket, DEAL_FEE);
      records[idx].magic       = (ulong)HistoryDealGetInteger(ticket, DEAL_MAGIC);
      records[idx].reason      = MapDealReason((ENUM_DEAL_REASON)HistoryDealGetInteger(ticket, DEAL_REASON));
      records[idx].comment     = HistoryDealGetString(ticket, DEAL_COMMENT);
   }

   int count = ArraySize(records);
   if(count == 0)
   {
      return true;
   }

   SortDealsChronologically(records, count);

   string serverName = AccountInfoString(ACCOUNT_SERVER);
   string loginStr   = IntegerToString(AccountInfoInteger(ACCOUNT_LOGIN));
   int    offsetSec  = ComputeServerUtcOffsetSec();
   string marginMode = MapAccountMarginMode();

   for(int start = 0; start < count && !IsStopped(); start += g_effectiveBatchSize)
   {
      int end = MathMin(start + g_effectiveBatchSize, count);
      string payload = BuildBatchPayload(serverName, loginStr, offsetSec, marginMode, records, start, end);

      string responseBody = "";
      int httpStatus = PostJson("/api/v1/mt5/sync/batches", payload, responseBody);
      if(httpStatus != 200)
      {
         LogHttpFailure("batches", httpStatus);
         return false;
      }

      // Advance checkpoint monotonically to max deal in this accepted batch
      DealRecord lastInBatch = records[end - 1];
      if(IsCursorNewer(lastInBatch.timeMsc, lastInBatch.ticket, g_lastSyncedTimeMsc, g_lastSyncedTicket))
      {
         g_lastSyncedTimeMsc = lastInBatch.timeMsc;
         g_lastSyncedTicket  = lastInBatch.ticket;
         SaveCheckpoint();
      }
   }

   return !IsStopped();
}

//+------------------------------------------------------------------+
//| Build JSON payload for POST /api/v1/mt5/sync/batches             |
//+------------------------------------------------------------------+
string BuildBatchPayload(
   const string serverName,
   const string loginStr,
   const int offsetSec,
   const string marginMode,
   const DealRecord &records[],
   const int startIdx,
   const int endIdx
)
{
   string json = "{"
      + "\"mt5Server\":\"" + JsonEscape(serverName) + "\","
      + "\"mt5Login\":\"" + JsonEscape(loginStr) + "\","
      + "\"serverUtcOffsetSec\":" + IntegerToString(offsetSec) + ","
      + "\"accountMarginMode\":\"" + marginMode + "\","
      + "\"eaVersion\":\"" + EA_VERSION + "\","
      + "\"deals\":[";

   for(int i = startIdx; i < endIdx; i++)
   {
      if(i > startIdx)
      {
         json += ",";
      }

      string orderField    = records[i].orderTicket > 0 ? "\"" + (string)records[i].orderTicket + "\"" : "null";
      string positionField = records[i].positionId > 0  ? "\"" + (string)records[i].positionId + "\""  : "null";
      string symbolField   = StringLen(records[i].symbol) > 0 ? "\"" + JsonEscape(records[i].symbol) + "\"" : "null";

      json += "{"
         + "\"externalDealTicket\":\"" + (string)records[i].ticket + "\","
         + "\"externalOrderTicket\":" + orderField + ","
         + "\"externalPositionId\":" + positionField + ","
         + "\"symbol\":" + symbolField + ","
         + "\"dealType\":\"" + records[i].dealType + "\","
         + "\"entryType\":\"" + records[i].entryType + "\","
         + "\"volume\":\"" + DoubleToString(records[i].volume, 4) + "\","
         + "\"price\":\"" + DoubleToString(records[i].price, 8) + "\","
         + "\"profit\":\"" + DoubleToString(records[i].profit, 4) + "\","
         + "\"commission\":\"" + DoubleToString(records[i].commission, 4) + "\","
         + "\"swap\":\"" + DoubleToString(records[i].swap, 4) + "\","
         + "\"fee\":\"" + DoubleToString(records[i].fee, 4) + "\","
         + "\"magicNumber\":\"" + (string)records[i].magic + "\","
         + "\"reason\":\"" + JsonEscape(records[i].reason) + "\","
         + "\"comment\":\"" + JsonEscape(records[i].comment) + "\","
         + "\"dealTimeMsc\":" + IntegerToString(records[i].timeMsc)
         + "}";
   }

   json += "]}";
   return json;
}

//+------------------------------------------------------------------+
//| Execute WebRequest POST without ever logging InpIntegrationToken |
//+------------------------------------------------------------------+
int PostJson(const string path, const string jsonBody, string &responseBody)
{
   string baseUrl = TrimTrailingSlash(TrimString(InpApiBaseUrl));
   string fullUrl = baseUrl + path;

   string headers = "Content-Type: application/json\r\n"
                  + "X-Integration-Token: " + TrimString(InpIntegrationToken) + "\r\n";

   uchar requestData[];
   int bodyLen = StringToCharArray(jsonBody, requestData, 0, WHOLE_ARRAY, CP_UTF8);
   if(bodyLen > 0 && requestData[bodyLen - 1] == 0)
   {
      ArrayResize(requestData, bodyLen - 1);
   }

   uchar responseData[];
   string responseHeaders = "";

   ResetLastError();
   int httpStatus = WebRequest("POST", fullUrl, headers, HTTP_TIMEOUT_MS, requestData, responseData, responseHeaders);

   if(httpStatus == -1)
   {
      int err = GetLastError();
      if(err == 4014)
      {
         Print("[TJ-Sync] WebRequest blocked (4014). Whitelist URL in MT5: Tools -> Options -> Expert Advisors -> Allow WebRequest for: ", baseUrl);
      }
      else
      {
         Print("[TJ-Sync] WebRequest transport error on ", path, " (err=", err, ").");
      }
      return -1;
   }

   responseBody = CharArrayToString(responseData, 0, WHOLE_ARRAY, CP_UTF8);
   return httpStatus;
}

//+------------------------------------------------------------------+
//| Account-Scoped Checkpoint Persistence in MQL5/Files/             |
//+------------------------------------------------------------------+
string ResolveCheckpointFilename()
{
   string custom = TrimString(InpCheckpointFile);
   if(StringLen(custom) > 0 && custom != "tj_sync_checkpoint.txt")
   {
      return custom;
   }
   string server = SanitizeFilename(AccountInfoString(ACCOUNT_SERVER));
   string login  = IntegerToString(AccountInfoInteger(ACCOUNT_LOGIN));
   return "tj_sync_checkpoint_" + server + "_" + login + ".txt";
}

void LoadCheckpoint()
{
   g_lastSyncedTimeMsc = 0;
   g_lastSyncedTicket  = 0;

   if(!FileIsExist(g_checkpointPath))
   {
      return;
   }

   int handle = FileOpen(g_checkpointPath, FILE_READ | FILE_TXT);
   if(handle == INVALID_HANDLE)
   {
      Print("[TJ-Sync] Unable to open checkpoint file for read (err=", GetLastError(), ").");
      return;
   }

   string line = FileReadString(handle);
   FileClose(handle);

   string expectedServer = AccountInfoString(ACCOUNT_SERVER);
   string expectedLogin  = IntegerToString(AccountInfoInteger(ACCOUNT_LOGIN));

   string parts[];
   int n = StringSplit(line, '|', parts);
   if(n == 4)
   {
      if(TrimString(parts[0]) != expectedServer || TrimString(parts[1]) != expectedLogin)
      {
         Print("[TJ-Sync] Checkpoint file belongs to a different MT5 account; ignoring.");
         return;
      }
      g_lastSyncedTimeMsc = StringToInteger(TrimString(parts[2]));
      g_lastSyncedTicket  = ParseUlong(parts[3]);
   }
}

void SaveCheckpoint()
{
   int handle = FileOpen(g_checkpointPath, FILE_WRITE | FILE_TXT);
   if(handle == INVALID_HANDLE)
   {
      Print("[TJ-Sync] Unable to save checkpoint file (err=", GetLastError(), ").");
      return;
   }

   string server = AccountInfoString(ACCOUNT_SERVER);
   string login  = IntegerToString(AccountInfoInteger(ACCOUNT_LOGIN));
   string record = server + "|" + login + "|" + IntegerToString(g_lastSyncedTimeMsc) + "|" + (string)g_lastSyncedTicket;
   FileWriteString(handle, record);
   FileClose(handle);
}

//+------------------------------------------------------------------+
//| Helpers                                                          |
//+------------------------------------------------------------------+
datetime ComputeHistoryStartServerTime()
{
   if(g_lastSyncedTimeMsc > 0)
   {
      long sec = (g_lastSyncedTimeMsc / 1000) - InpOverlapSec;
      return (datetime)MathMax((long)0, sec);
   }
   int importDays = MathMax(1, g_effectiveImportDays);
   return TimeCurrent() - (importDays * 86400);
}

int ComputeServerUtcOffsetSec()
{
   // Round to nearest 60 seconds to avoid 1-second tick jitter between TimeCurrent() and TimeGMT()
   long rawDiff = (long)TimeCurrent() - (long)TimeGMT();
   long rounded = ((rawDiff >= 0 ? rawDiff + 30 : rawDiff - 30) / 60) * 60;
   return (int)rounded;
}

string MapAccountMarginMode()
{
   ENUM_ACCOUNT_MARGIN_MODE mode = (ENUM_ACCOUNT_MARGIN_MODE)AccountInfoInteger(ACCOUNT_MARGIN_MODE);
   if(mode == ACCOUNT_MARGIN_MODE_RETAIL_HEDGING)
   {
      return "HEDGING";
   }
   return "NETTING";
}

string MapDealType(ENUM_DEAL_TYPE dt)
{
   switch(dt)
   {
      case DEAL_TYPE_BUY:        return "BUY";
      case DEAL_TYPE_SELL:       return "SELL";
      case DEAL_TYPE_BALANCE:    return "BALANCE";
      case DEAL_TYPE_CREDIT:     return "CREDIT";
      case DEAL_TYPE_CHARGE:     return "CHARGE";
      case DEAL_TYPE_CORRECTION: return "CORRECTION";
      case DEAL_TYPE_BONUS:      return "BONUS";
      case DEAL_TYPE_COMMISSION: return "COMMISSION";
      default:                   return "OTHER";
   }
}

string MapEntryType(ENUM_DEAL_ENTRY entry)
{
   switch(entry)
   {
      case DEAL_ENTRY_IN:     return "IN";
      case DEAL_ENTRY_OUT:    return "OUT";
      case DEAL_ENTRY_INOUT:  return "INOUT";
      case DEAL_ENTRY_OUT_BY: return "OUT_BY";
      default:                return "NONE";
   }
}

string MapDealReason(ENUM_DEAL_REASON reason)
{
   switch(reason)
   {
      case DEAL_REASON_CLIENT:   return "CLIENT";
      case DEAL_REASON_MOBILE:   return "MOBILE";
      case DEAL_REASON_WEB:      return "WEB";
      case DEAL_REASON_EXPERT:   return "EXPERT";
      case DEAL_REASON_SL:       return "SL";
      case DEAL_REASON_TP:       return "TP";
      case DEAL_REASON_SO:       return "SO";
      case DEAL_REASON_ROLLOVER: return "ROLLOVER";
      default:                   return "OTHER";
   }
}

void SortDealsChronologically(DealRecord &arr[], const int n)
{
   for(int i = 1; i < n; i++)
   {
      DealRecord key = arr[i];
      int j = i - 1;
      while(j >= 0 && IsCursorNewer(arr[j].timeMsc, arr[j].ticket, key.timeMsc, key.ticket))
      {
         arr[j + 1] = arr[j];
         j--;
      }
      arr[j + 1] = key;
   }
}

bool IsCursorNewer(const long candTime, const ulong candTicket, const long curTime, const ulong curTicket)
{
   if(candTime != curTime)
   {
      return candTime > curTime;
   }
   return candTicket > curTicket;
}

ulong ParseUlong(const string raw)
{
   string trimmed = TrimString(raw);
   int len = StringLen(trimmed);
   if(len == 0 || len > 20)
   {
      return 0;
   }
   ulong acc = 0;
   for(int i = 0; i < len; i++)
   {
      ushort ch = StringGetCharacter(trimmed, i);
      if(ch < '0' || ch > '9')
      {
         return 0;
      }
      acc = acc * 10 + (ulong)(ch - '0');
   }
   return acc;
}

string ExtractJsonToken(const string json, const string key)
{
   string needle = "\"" + key + "\"";
   int keyPos = StringFind(json, needle);
   if(keyPos < 0)
   {
      return "";
   }
   int colonPos = StringFind(json, ":", keyPos + StringLen(needle));
   if(colonPos < 0)
   {
      return "";
   }

   int pos = colonPos + 1;
   int len = StringLen(json);
   while(pos < len)
   {
      ushort ch = StringGetCharacter(json, pos);
      if(ch != ' ' && ch != '\t' && ch != '\r' && ch != '\n')
      {
         break;
      }
      pos++;
   }
   if(pos >= len)
   {
      return "";
   }

   if(StringGetCharacter(json, pos) == '\"')
   {
      int start = pos + 1;
      int end = StringFind(json, "\"", start);
      return end > start ? StringSubstr(json, start, end - start) : "";
   }

   int start = pos;
   while(pos < len)
   {
      ushort ch = StringGetCharacter(json, pos);
      if(ch == ',' || ch == '}' || ch == ']' || ch == ' ' || ch == '\r' || ch == '\n')
      {
         break;
      }
      pos++;
   }
   string token = StringSubstr(json, start, pos - start);
   return token == "null" ? "" : token;
}

void ScheduleBackoff()
{
   g_consecutiveErrors++;
   int shift = MathMin(g_consecutiveErrors - 1, 5);
   int delaySec = MathMin(MAX_BACKOFF_SEC, g_effectiveInterval * (1 << shift));
   g_nextAllowedSyncUtc = TimeGMT() + delaySec;
   Print("[TJ-Sync] Backing off for ", delaySec, "s (consecutiveErrors=", g_consecutiveErrors, ").");
}

void LogHttpFailure(const string endpoint, const int httpStatus)
{
   if(httpStatus == 401)
   {
      Print("[TJ-Sync] ", endpoint, " rejected (401 Unauthorized). Check or rotate your integration token in the web UI.");
   }
   else if(httpStatus == 403)
   {
      Print("[TJ-Sync] ", endpoint, " rejected (403 Forbidden). Verify MT5 server/login matches the bound journal account.");
   }
   else if(httpStatus > 0)
   {
      Print("[TJ-Sync] ", endpoint, " failed with HTTP status ", httpStatus, ".");
   }
}

string SanitizeFilename(const string raw)
{
   string out = "";
   int len = StringLen(raw);
   for(int i = 0; i < len; i++)
   {
      ushort ch = StringGetCharacter(raw, i);
      bool ok = (ch >= 'a' && ch <= 'z')
             || (ch >= 'A' && ch <= 'Z')
             || (ch >= '0' && ch <= '9')
             || ch == '-' || ch == '_';
      out += ok ? ShortToString(ch) : "_";
   }
   return StringLen(out) > 0 ? out : "unknown";
}

string JsonEscape(const string inputStr)
{
   string out = "";
   int len = StringLen(inputStr);
   for(int i = 0; i < len; i++)
   {
      ushort ch = StringGetCharacter(inputStr, i);
      if(ch == '\\')      out += "\\\\";
      else if(ch == '\"') out += "\\\"";
      else if(ch == '\n') out += "\\n";
      else if(ch == '\r') out += "\\r";
      else if(ch == '\t') out += "\\t";
      else if(ch >= 32)   out += ShortToString(ch);
   }
   return out;
}

string TrimString(string s)
{
   StringTrimLeft(s);
   StringTrimRight(s);
   return s;
}

string TrimTrailingSlash(string s)
{
   while(StringLen(s) > 0 && StringSubstr(s, StringLen(s) - 1, 1) == "/")
   {
      s = StringSubstr(s, 0, StringLen(s) - 1);
   }
   return s;
}
//+------------------------------------------------------------------+
