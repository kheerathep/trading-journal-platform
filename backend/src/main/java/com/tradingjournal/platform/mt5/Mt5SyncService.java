package com.tradingjournal.platform.mt5;

import com.tradingjournal.platform.account.TradingAccount;
import com.tradingjournal.platform.account.TradingAccountRepository;
import com.tradingjournal.platform.common.exception.BusinessException;
import com.tradingjournal.platform.common.util.TokenHashUtil;
import com.tradingjournal.platform.config.AppSecurityProperties;
import com.tradingjournal.platform.mt5.dto.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.*;

@Slf4j
@Service
@RequiredArgsConstructor
public class Mt5SyncService {

    private static final int MAX_BATCH_SIZE = 100;
    private static final int MAX_VALIDATION_ERRORS = 20;
    private static final BigInteger MAX_UNSIGNED_64 = new BigInteger("18446744073709551615");
    private static final BigDecimal MAX_MONEY_ABS = new BigDecimal("999999999999999.9999");
    private static final BigDecimal MAX_PRICE_ABS = new BigDecimal("99999999999.99999999");
    private static final BigDecimal MAX_VOLUME_ABS = new BigDecimal("99999999.9999");

    private final TradingAccountRepository tradingAccountRepository;
    private final Mt5IntegrationRepository mt5IntegrationRepository;
    private final Mt5DealRepository mt5DealRepository;
    private final TokenHashUtil tokenHashUtil;
    private final AppSecurityProperties securityProperties;
    private final ApplicationEventPublisher eventPublisher;

    @Transactional
    public SyncBatchResponse ingestBatch(EaTokenPrincipal principal, SyncBatchRequest request) {
        if (request.deals() == null || request.deals().size() > MAX_BATCH_SIZE) {
            throw BusinessException.badRequest(
                "BATCH_SIZE_EXCEEDED",
                "Batch must contain between 0 and " + MAX_BATCH_SIZE + " deals"
            );
        }

        TradingAccount account = lockAndVerifyAccount(principal, request.mt5Server(), request.mt5Login());
        Mt5Integration integration = mt5IntegrationRepository.findById(principal.integrationId())
            .orElseThrow(() -> new BusinessException(HttpStatus.UNAUTHORIZED, "EA_UNAUTHORIZED", "Integration not found"));

        applyAccountMarginModeIfPresent(account, request.accountMarginMode());

        int serverUtcOffsetSec = request.serverUtcOffsetSec();
        List<DealValidationError> validationErrors = new ArrayList<>();
        List<Mt5Deal> parsedCandidates = new ArrayList<>();
        Set<BigInteger> seenTicketsInBatch = new HashSet<>();

        int rejectedCount = 0;
        int intraBatchDuplicates = 0;

        Long maxDealTimeMsc = integration.getLastSyncedDealTimeMsc();
        BigInteger maxDealTicket = integration.getLastSyncedDealTicket();

        for (int i = 0; i < request.deals().size(); i++) {
            SyncDealItem item = request.deals().get(i);
            if (item == null) {
                rejectedCount++;
                addValidationError(validationErrors, i, null, "deal", "Deal entry must not be null");
                continue;
            }

            ParsedDealResult parsed = parseAndValidateDeal(i, item, account, integration, serverUtcOffsetSec);
            if (!parsed.valid()) {
                rejectedCount++;
                addValidationError(validationErrors, i, item.externalDealTicket(), parsed.errorField(), parsed.errorMessage());
                continue;
            }

            Mt5Deal deal = parsed.deal();
            if (isCursorNewer(deal.getDealTimeMsc(), deal.getExternalDealTicket(), maxDealTimeMsc, maxDealTicket)) {
                maxDealTimeMsc = deal.getDealTimeMsc();
                maxDealTicket = deal.getExternalDealTicket();
            }

            if (!seenTicketsInBatch.add(deal.getExternalDealTicket())) {
                intraBatchDuplicates++;
                continue;
            }

            parsedCandidates.add(deal);
        }

        // Pre-select existing tickets in one query (never catch-and-continue on DataIntegrityViolationException).
        Set<BigInteger> existingTickets = parsedCandidates.isEmpty()
            ? Collections.emptySet()
            : mt5DealRepository.findExistingTicketsByAccountIdAndTicketIn(
                account.getId(),
                seenTicketsInBatch
            );

        List<Mt5Deal> dealsToInsert = new ArrayList<>();
        Set<BigInteger> affectedPositionIds = new LinkedHashSet<>();
        int dbDuplicates = 0;

        for (Mt5Deal candidate : parsedCandidates) {
            if (existingTickets.contains(candidate.getExternalDealTicket())) {
                dbDuplicates++;
            } else {
                dealsToInsert.add(candidate);
                if (candidate.isTradingDeal() && candidate.getExternalPositionId() != null) {
                    affectedPositionIds.add(candidate.getExternalPositionId());
                }
            }
        }

        if (!dealsToInsert.isEmpty()) {
            mt5DealRepository.saveAll(dealsToInsert);
        }

        Instant now = Instant.now();
        integration.setLastSyncedDealTimeMsc(maxDealTimeMsc);
        integration.setLastSyncedDealTicket(maxDealTicket);
        integration.setLastSuccessfulSyncAtUtc(now);
        integration.setLastServerUtcOffsetSec(serverUtcOffsetSec);
        if (request.eaVersion() != null && !request.eaVersion().isBlank()) {
            integration.setEaVersion(request.eaVersion().trim());
        }
        integration.setConnectionStatus(Mt5Integration.ConnectionStatus.CONNECTED);
        if (rejectedCount > 0) {
            DealValidationError firstErr = validationErrors.get(0);
            String summary = String.format(
                "%d deal(s) rejected in batch; first error at index %d (%s): %s",
                rejectedCount,
                firstErr.index(),
                firstErr.field(),
                firstErr.message()
            );
            integration.setLastErrorCode("PARTIAL_BATCH_REJECTION");
            integration.setLastErrorMessage(truncate(summary, 500));
            log.warn("MT5 sync batch for account {} had {} rejected deal(s); first error field={}",
                account.getId(), rejectedCount, firstErr.field());
        } else {
            integration.setLastErrorCode(null);
            integration.setLastErrorMessage(null);
        }

        tradingAccountRepository.save(account);
        mt5IntegrationRepository.save(integration);

        if (!dealsToInsert.isEmpty()) {
            eventPublisher.publishEvent(new DealsIngestedEvent(
                account.getId(),
                integration.getId(),
                Set.copyOf(affectedPositionIds),
                dealsToInsert.size()
            ));
        }

        SyncCursorDto nextCursor = (maxDealTimeMsc != null && maxDealTicket != null)
            ? new SyncCursorDto(maxDealTimeMsc, maxDealTicket)
            : null;

        return new SyncBatchResponse(
            dealsToInsert.size(),
            intraBatchDuplicates + dbDuplicates,
            rejectedCount,
            List.copyOf(validationErrors),
            nextCursor
        );
    }

    @Transactional
    public HeartbeatResponse recordHeartbeat(EaTokenPrincipal principal, HeartbeatRequest request) {
        TradingAccount account = lockAndVerifyAccount(principal, request.mt5Server(), request.mt5Login());
        Mt5Integration integration = mt5IntegrationRepository.findById(principal.integrationId())
            .orElseThrow(() -> new BusinessException(HttpStatus.UNAUTHORIZED, "EA_UNAUTHORIZED", "Integration not found"));

        BigDecimal balance = parseRequiredMoney(request.balance(), "balance");
        BigDecimal equity = parseRequiredMoney(request.equity(), "equity");

        account.setCurrentBalance(balance);
        account.setCurrentEquity(equity);
        applyAccountMarginModeIfPresent(account, request.accountMarginMode());

        Instant now = Instant.now();
        integration.setLastHeartbeatAtUtc(now);
        integration.setLastServerUtcOffsetSec(request.serverUtcOffsetSec());
        if (request.eaVersion() != null && !request.eaVersion().isBlank()) {
            integration.setEaVersion(request.eaVersion().trim());
        }
        integration.setConnectionStatus(Mt5Integration.ConnectionStatus.CONNECTED);
        if (!"PARTIAL_BATCH_REJECTION".equals(integration.getLastErrorCode())) {
            integration.setLastErrorCode(null);
            integration.setLastErrorMessage(null);
        }

        tradingAccountRepository.save(account);
        mt5IntegrationRepository.save(integration);

        SyncCursorDto nextCursor = (integration.getLastSyncedDealTimeMsc() != null
            && integration.getLastSyncedDealTicket() != null)
            ? new SyncCursorDto(integration.getLastSyncedDealTimeMsc(), integration.getLastSyncedDealTicket())
            : null;

        return new HeartbeatResponse(
            "OK",
            now,
            account.getId(),
            account.getAccountMode(),
            integration.getInitialImportDays(),
            nextCursor
        );
    }

    private TradingAccount lockAndVerifyAccount(EaTokenPrincipal principal, String payloadServer, String payloadLogin) {
        TradingAccount account = tradingAccountRepository.findByIdForUpdate(principal.tradingAccountId())
            .orElseThrow(() -> new BusinessException(HttpStatus.UNAUTHORIZED, "EA_UNAUTHORIZED", "Account not found"));

        if (account.getAccountStatus() != TradingAccount.AccountStatus.ACTIVE) {
            throw new BusinessException(HttpStatus.UNAUTHORIZED, "ACCOUNT_NOT_ACTIVE", "Trading account is not active");
        }

        String expectedServer = account.getMt5Server();
        String expectedLoginHash = account.getMt5LoginHash();
        if (expectedServer == null || expectedLoginHash == null) {
            throw new BusinessException(
                HttpStatus.FORBIDDEN,
                "MT5_ACCOUNT_IDENTITY_MISMATCH",
                "Trading account is not configured with an MT5 identity"
            );
        }

        String trimmedServer = payloadServer.trim();
        String computedLoginHash = tokenHashUtil.hmacSha256Hex(
            payloadLogin.trim(),
            securityProperties.getMt5LoginPepper()
        );

        if (!expectedServer.equals(trimmedServer)
            || !tokenHashUtil.constantTimeEquals(expectedLoginHash, computedLoginHash)) {
            throw new BusinessException(
                HttpStatus.FORBIDDEN,
                "MT5_ACCOUNT_IDENTITY_MISMATCH",
                "Payload MT5 server/login does not match the bound trading account"
            );
        }

        return account;
    }

    private void applyAccountMarginModeIfPresent(TradingAccount account, String rawMode) {
        if (rawMode == null || rawMode.isBlank()) {
            return;
        }
        String normalized = rawMode.trim().toUpperCase(Locale.ROOT);
        TradingAccount.AccountMode mapped = switch (normalized) {
            case "HEDGING", "ACCOUNT_MARGIN_MODE_RETAIL_HEDGING" -> TradingAccount.AccountMode.HEDGING;
            case "NETTING", "ACCOUNT_MARGIN_MODE_RETAIL_NETTING", "ACCOUNT_MARGIN_MODE_EXCHANGE" ->
                TradingAccount.AccountMode.NETTING;
            default -> throw BusinessException.badRequest(
                "INVALID_ACCOUNT_MARGIN_MODE",
                "Unsupported accountMarginMode: " + rawMode
            );
        };
        TradingAccount.AccountMode existing = account.getAccountMode();
        if (existing != null && existing != mapped) {
            if (mt5DealRepository.existsByTradingAccountIdAndTradingDealTrue(account.getId())) {
                log.warn(
                    "Rejected account_mode change from {} to {} on account {} because trading deals already exist",
                    existing, mapped, account.getId()
                );
                throw BusinessException.conflict(
                    "ACCOUNT_MODE_CONFLICT",
                    "Cannot change account_mode from " + existing + " to " + mapped + " after trading deals exist"
                );
            }
            log.warn("Account {} changed account_mode from {} to {}", account.getId(), existing, mapped);
        }
        account.setAccountMode(mapped);
    }

    private ParsedDealResult parseAndValidateDeal(
        int index,
        SyncDealItem item,
        TradingAccount account,
        Mt5Integration integration,
        int serverUtcOffsetSec
    ) {
        BigInteger dealTicket = parseUnsigned64(item.externalDealTicket(), true);
        if (dealTicket == null) {
            return ParsedDealResult.error("externalDealTicket", "Required positive unsigned 64-bit integer string");
        }

        BigInteger orderTicket = null;
        if (item.externalOrderTicket() != null && !item.externalOrderTicket().isBlank()) {
            orderTicket = parseUnsigned64(item.externalOrderTicket(), false);
            if (orderTicket == null) {
                return ParsedDealResult.error("externalOrderTicket", "Invalid unsigned 64-bit integer string");
            }
            if (orderTicket.compareTo(BigInteger.ZERO) == 0) {
                orderTicket = null;
            }
        }

        BigInteger positionId = null;
        if (item.externalPositionId() != null && !item.externalPositionId().isBlank()) {
            positionId = parseUnsigned64(item.externalPositionId(), false);
            if (positionId == null) {
                return ParsedDealResult.error("externalPositionId", "Invalid unsigned 64-bit integer string");
            }
            if (positionId.compareTo(BigInteger.ZERO) == 0) {
                positionId = null;
            }
        }

        BigInteger magicNumber = null;
        if (item.magicNumber() != null && !item.magicNumber().isBlank()) {
            magicNumber = parseUnsigned64(item.magicNumber(), false);
            if (magicNumber == null) {
                return ParsedDealResult.error("magicNumber", "Invalid unsigned 64-bit integer string");
            }
        }

        Mt5Deal.DealType dealType = parseDealType(item.dealType());
        if (dealType == null) {
            return ParsedDealResult.error("dealType", "Invalid or missing dealType");
        }

        boolean isTradingDeal = dealType == Mt5Deal.DealType.BUY || dealType == Mt5Deal.DealType.SELL;

        if (isTradingDeal && positionId == null) {
            return ParsedDealResult.error(
                "externalPositionId",
                "Positive externalPositionId is required for trading deals"
            );
        }

        Mt5Deal.EntryType entryType = parseEntryType(item.entryType(), isTradingDeal);
        if (entryType == null) {
            return ParsedDealResult.error("entryType", "Invalid entryType for dealType " + dealType);
        }

        String symbol = trimToNull(item.symbol());
        if (isTradingDeal && symbol == null) {
            return ParsedDealResult.error("symbol", "Symbol is required for trading deals");
        }
        if (symbol != null && symbol.length() > 32) {
            return ParsedDealResult.error("symbol", "Symbol must not exceed 32 characters");
        }

        BigDecimal volume = parseDecimal(item.volume(), BigDecimal.ZERO, 4, MAX_VOLUME_ABS, true);
        if (volume == null) {
            return ParsedDealResult.error("volume", "Invalid non-negative volume decimal string");
        }
        if (isTradingDeal && volume.compareTo(BigDecimal.ZERO) <= 0) {
            return ParsedDealResult.error("volume", "Volume must be greater than zero for trading deals");
        }

        BigDecimal price = parseDecimal(item.price(), BigDecimal.ZERO, 8, MAX_PRICE_ABS, true);
        if (price == null) {
            return ParsedDealResult.error("price", "Invalid non-negative price decimal string");
        }
        if (isTradingDeal && price.compareTo(BigDecimal.ZERO) <= 0) {
            return ParsedDealResult.error("price", "Price must be greater than zero for trading deals");
        }

        BigDecimal profit = parseDecimal(item.profit(), BigDecimal.ZERO, 4, MAX_MONEY_ABS, false);
        if (profit == null) {
            return ParsedDealResult.error("profit", "Invalid profit decimal string");
        }

        BigDecimal commission = parseDecimal(item.commission(), BigDecimal.ZERO, 4, MAX_MONEY_ABS, false);
        if (commission == null) {
            return ParsedDealResult.error("commission", "Invalid commission decimal string");
        }

        BigDecimal swap = parseDecimal(item.swap(), BigDecimal.ZERO, 4, MAX_MONEY_ABS, false);
        if (swap == null) {
            return ParsedDealResult.error("swap", "Invalid swap decimal string");
        }

        BigDecimal fee = parseDecimal(item.fee(), BigDecimal.ZERO, 4, MAX_MONEY_ABS, false);
        if (fee == null) {
            return ParsedDealResult.error("fee", "Invalid fee decimal string");
        }

        if (item.dealTimeMsc() == null || item.dealTimeMsc() <= 0L) {
            return ParsedDealResult.error("dealTimeMsc", "dealTimeMsc must be a positive epoch millisecond timestamp");
        }

        long utcMillis;
        try {
            utcMillis = Math.subtractExact(item.dealTimeMsc(), serverUtcOffsetSec * 1000L);
        } catch (ArithmeticException ex) {
            return ParsedDealResult.error("dealTimeMsc", "dealTimeMsc overflow during UTC conversion");
        }
        Instant dealTimeUtc = Instant.ofEpochMilli(utcMillis);

        String reason = truncate(trimToNull(item.reason()), 32);
        String comment = truncate(trimToNull(item.comment()), 255);

        Mt5Deal deal = Mt5Deal.builder()
            .tradingAccount(account)
            .integration(integration)
            .externalDealTicket(dealTicket)
            .externalOrderTicket(orderTicket)
            .externalPositionId(positionId)
            .symbol(symbol)
            .dealType(dealType)
            .entryType(entryType)
            .tradingDeal(isTradingDeal)
            .volume(volume)
            .price(price)
            .profit(profit)
            .commission(commission)
            .swap(swap)
            .fee(fee)
            .magicNumber(magicNumber)
            .reason(reason)
            .comment(comment)
            .dealTimeMsc(item.dealTimeMsc())
            .serverUtcOffsetSec(serverUtcOffsetSec)
            .dealTimeUtc(dealTimeUtc)
            .build();

        return ParsedDealResult.ok(deal);
    }

    private BigDecimal parseRequiredMoney(String raw, String fieldName) {
        BigDecimal parsed = parseDecimal(raw, null, 4, MAX_MONEY_ABS, false);
        if (parsed == null) {
            throw BusinessException.badRequest("INVALID_DECIMAL", "Invalid monetary decimal string for " + fieldName);
        }
        return parsed;
    }

    private BigInteger parseUnsigned64(String raw, boolean requirePositive) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        if (!trimmed.matches("^[0-9]{1,20}$")) {
            return null;
        }
        try {
            BigInteger value = new BigInteger(trimmed);
            if (value.compareTo(BigInteger.ZERO) < 0 || value.compareTo(MAX_UNSIGNED_64) > 0) {
                return null;
            }
            if (requirePositive && value.compareTo(BigInteger.ZERO) == 0) {
                return null;
            }
            return value;
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private BigDecimal parseDecimal(
        String raw,
        BigDecimal defaultIfBlank,
        int scale,
        BigDecimal maxAbs,
        boolean requireNonNegative
    ) {
        if (raw == null || raw.isBlank()) {
            return defaultIfBlank;
        }
        String trimmed = raw.trim();
        if (!trimmed.matches("^[+-]?[0-9]+(\\.[0-9]+)?$")) {
            return null;
        }
        try {
            BigDecimal value = new BigDecimal(trimmed);
            if (requireNonNegative && value.compareTo(BigDecimal.ZERO) < 0) {
                return null;
            }
            if (value.abs().compareTo(maxAbs) > 0) {
                return null;
            }
            return value.setScale(scale, RoundingMode.HALF_UP);
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private Mt5Deal.DealType parseDealType(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        if (normalized.startsWith("DEAL_TYPE_")) {
            normalized = normalized.substring("DEAL_TYPE_".length());
        }
        try {
            return Mt5Deal.DealType.valueOf(normalized);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private Mt5Deal.EntryType parseEntryType(String raw, boolean isTradingDeal) {
        if (raw == null || raw.isBlank()) {
            return isTradingDeal ? null : Mt5Deal.EntryType.NONE;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        if (normalized.startsWith("DEAL_ENTRY_")) {
            normalized = normalized.substring("DEAL_ENTRY_".length());
        }
        try {
            Mt5Deal.EntryType parsed = Mt5Deal.EntryType.valueOf(normalized);
            if (isTradingDeal && parsed == Mt5Deal.EntryType.NONE) {
                return null;
            }
            return parsed;
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private boolean isCursorNewer(
        Long candidateTimeMsc,
        BigInteger candidateTicket,
        Long currentTimeMsc,
        BigInteger currentTicket
    ) {
        if (currentTimeMsc == null || currentTicket == null) {
            return true;
        }
        int timeCmp = Long.compare(candidateTimeMsc, currentTimeMsc);
        if (timeCmp != 0) {
            return timeCmp > 0;
        }
        return candidateTicket.compareTo(currentTicket) > 0;
    }

    private void addValidationError(
        List<DealValidationError> errors,
        int index,
        String ticket,
        String field,
        String message
    ) {
        if (errors.size() < MAX_VALIDATION_ERRORS) {
            errors.add(new DealValidationError(index, ticket, field, message));
        }
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private String truncate(String value, int maxLength) {
        if (value == null || value.length() <= maxLength) {
            return value;
        }
        return value.substring(0, maxLength);
    }

    private record ParsedDealResult(Mt5Deal deal, String errorField, String errorMessage) {
        boolean valid() {
            return deal != null;
        }

        static ParsedDealResult ok(Mt5Deal deal) {
            return new ParsedDealResult(deal, null, null);
        }

        static ParsedDealResult error(String field, String message) {
            return new ParsedDealResult(null, field, message);
        }
    }
}
