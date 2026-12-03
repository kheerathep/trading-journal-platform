package com.tradingjournal.platform.trade;

import com.tradingjournal.platform.account.TradingAccount;
import com.tradingjournal.platform.account.TradingAccountRepository;
import com.tradingjournal.platform.common.exception.BusinessException;
import com.tradingjournal.platform.mt5.Mt5Deal;
import com.tradingjournal.platform.mt5.Mt5DealRepository;
import com.tradingjournal.platform.trade.dto.RecomputeTradesResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.*;

@Slf4j
@Service
@RequiredArgsConstructor
public class TradeNormalizationService {

    private static final BigDecimal ZERO_MONEY = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
    private static final BigDecimal ZERO_VOL = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);

    private final TradingAccountRepository tradingAccountRepository;
    private final Mt5DealRepository mt5DealRepository;
    private final TradeRepository tradeRepository;
    private final TradeDealAllocationRepository allocationRepository;
    private final ApplicationEventPublisher eventPublisher;

    /**
     * Participates in the AFTER_COMMIT listener's REQUIRES_NEW transaction (single DB connection).
     */
    @Transactional
    public void normalizePositions(String tradingAccountId, Set<BigInteger> affectedPositionIds) {
        normalizePositionsLocked(tradingAccountId, affectedPositionIds);
    }

    /**
     * Manual full recompute endpoint (JWT, scoped by userId -> 404 on foreign account).
     */
    @Transactional
    public RecomputeTradesResponse recomputeAllForAccount(String tradingAccountId, String userId) {
        tradingAccountRepository.findByIdAndUserId(tradingAccountId, userId)
            .orElseThrow(() -> BusinessException.notFound("Trading account not found"));

        TradingAccount lockedAccount = tradingAccountRepository.findByIdForUpdate(tradingAccountId)
            .orElseThrow(() -> BusinessException.notFound("Trading account not found"));

        List<BigInteger> allPositionIds = mt5DealRepository.findDistinctTradingPositionIdsByAccountId(lockedAccount.getId());
        for (BigInteger positionId : allPositionIds) {
            recomputeSinglePosition(lockedAccount, positionId);
        }

        eventPublisher.publishEvent(new TradesNormalizedEvent(lockedAccount.getId(), allPositionIds.size()));

        long totalTrades = tradeRepository.countByTradingAccountId(lockedAccount.getId());
        return new RecomputeTradesResponse(lockedAccount.getId(), allPositionIds.size(), Math.toIntExact(totalTrades));
    }

    private void normalizePositionsLocked(String tradingAccountId, Set<BigInteger> affectedPositionIds) {
        TradingAccount account = tradingAccountRepository.findByIdForUpdate(tradingAccountId)
            .orElse(null);
        if (account == null) {
            log.warn("Skipping normalization: trading account {} not found", tradingAccountId);
            return;
        }

        int processed = 0;
        if (affectedPositionIds != null && !affectedPositionIds.isEmpty()) {
            List<BigInteger> sortedPositions = new ArrayList<>(affectedPositionIds);
            sortedPositions.sort(BigInteger::compareTo);
            for (BigInteger positionId : sortedPositions) {
                if (positionId != null) {
                    recomputeSinglePosition(account, positionId);
                    processed++;
                }
            }
        }

        eventPublisher.publishEvent(new TradesNormalizedEvent(account.getId(), processed));
    }

    private void recomputeSinglePosition(TradingAccount account, BigInteger positionId) {
        List<Mt5Deal> deals = mt5DealRepository
            .findAllByTradingAccountIdAndTradingDealTrueAndExternalPositionIdOrderByDealTimeMscAscExternalDealTicketAsc(
                account.getId(), positionId
            );

        if (deals.isEmpty()) {
            return;
        }

        List<ComputedLeg> computedLegs;
        TradingAccount.AccountMode mode = account.getAccountMode();
        if (mode == null) {
            log.warn("Account {} has null account_mode; marking position {} INCOMPLETE", account.getId(), positionId);
            computedLegs = List.of(computeUnknownModeIncompleteLeg(deals));
        } else if (mode == TradingAccount.AccountMode.HEDGING) {
            computedLegs = List.of(computeHedgingLeg(deals));
        } else {
            computedLegs = computeNettingLegs(account.getId(), positionId, deals);
        }

        for (ComputedLeg leg : computedLegs) {
            upsertLegAndAllocations(account, positionId, leg);
        }
    }

    private ComputedLeg computeUnknownModeIncompleteLeg(List<Mt5Deal> deals) {
        List<AllocationSpec> allocs = new ArrayList<>();
        for (Mt5Deal d : deals) {
            TradeDealAllocation.Role role = d.getEntryType() == Mt5Deal.EntryType.IN
                ? TradeDealAllocation.Role.ENTRY
                : TradeDealAllocation.Role.EXIT;
            allocs.add(AllocationSpec.full(d, role));
        }
        return summarizeLeg(1, deals.get(0).getSymbol(), inferDirection(deals, allocs), allocs, true);
    }

    private ComputedLeg computeHedgingLeg(List<Mt5Deal> deals) {
        List<AllocationSpec> allocs = new ArrayList<>();
        boolean hasEntry = false;
        boolean hasUnexpectedInOut = false;

        for (Mt5Deal deal : deals) {
            switch (deal.getEntryType()) {
                case IN -> {
                    hasEntry = true;
                    allocs.add(AllocationSpec.full(deal, TradeDealAllocation.Role.ENTRY));
                }
                case OUT, OUT_BY -> allocs.add(AllocationSpec.full(deal, TradeDealAllocation.Role.EXIT));
                case INOUT -> {
                    hasUnexpectedInOut = true;
                    allocs.add(AllocationSpec.full(deal, TradeDealAllocation.Role.EXIT));
                }
                default -> hasUnexpectedInOut = true;
            }
        }

        Trade.Direction direction = inferDirection(deals, allocs);
        return summarizeLeg(1, deals.get(0).getSymbol(), direction, allocs, !hasEntry || hasUnexpectedInOut);
    }

    private List<ComputedLeg> computeNettingLegs(String accountId, BigInteger positionId, List<Mt5Deal> deals) {
        List<ComputedLeg> legs = new ArrayList<>();
        List<AllocationSpec> currentAllocs = new ArrayList<>();
        int legNo = 1;
        Trade.Direction currentDirection = null;
        BigDecimal openQty = ZERO_VOL;
        boolean currentIncomplete = false;
        String symbol = deals.get(0).getSymbol();

        for (Mt5Deal deal : deals) {
            Mt5Deal.EntryType entryType = deal.getEntryType();
            if (entryType == Mt5Deal.EntryType.IN) {
                if (currentDirection == null) {
                    currentDirection = deal.getDealType() == Mt5Deal.DealType.BUY
                        ? Trade.Direction.LONG
                        : Trade.Direction.SHORT;
                }
                currentAllocs.add(AllocationSpec.full(deal, TradeDealAllocation.Role.ENTRY));
                openQty = openQty.add(deal.getVolume()).setScale(4, RoundingMode.HALF_UP);
            } else if (entryType == Mt5Deal.EntryType.OUT || entryType == Mt5Deal.EntryType.OUT_BY) {
                if (currentDirection == null) {
                    currentDirection = oppositeDirection(deal.getDealType());
                    currentIncomplete = true;
                }
                currentAllocs.add(AllocationSpec.full(deal, TradeDealAllocation.Role.EXIT));
                openQty = openQty.subtract(deal.getVolume()).setScale(4, RoundingMode.HALF_UP);
                if (openQty.compareTo(BigDecimal.ZERO) < 0) {
                    currentIncomplete = true;
                } else if (openQty.compareTo(BigDecimal.ZERO) == 0 && !currentIncomplete) {
                    legs.add(summarizeLeg(legNo, symbol, currentDirection, currentAllocs, false));
                    legNo++;
                    currentAllocs = new ArrayList<>();
                    currentDirection = null;
                    openQty = ZERO_VOL;
                }
            } else if (entryType == Mt5Deal.EntryType.INOUT) {
                if (currentDirection == null
                    || openQty.compareTo(BigDecimal.ZERO) <= 0
                    || deal.getVolume().compareTo(openQty) <= 0) {
                    log.warn(
                        "Cannot split NETTING INOUT deal {} on account {} position {}; marking INCOMPLETE",
                        deal.getExternalDealTicket(), accountId, positionId
                    );
                    if (currentDirection == null) {
                        currentDirection = oppositeDirection(deal.getDealType());
                    }
                    currentAllocs.add(AllocationSpec.full(deal, TradeDealAllocation.Role.EXIT));
                    currentIncomplete = true;
                    continue;
                }

                BigDecimal closeVol = openQty;
                BigDecimal openVol = deal.getVolume().subtract(closeVol).setScale(4, RoundingMode.HALF_UP);
                BigDecimal closeRatio = closeVol.divide(deal.getVolume(), 12, RoundingMode.HALF_UP);

                BigDecimal closeCommission = deal.getCommission().multiply(closeRatio).setScale(4, RoundingMode.HALF_UP);
                BigDecimal openCommission = deal.getCommission().subtract(closeCommission).setScale(4, RoundingMode.HALF_UP);

                BigDecimal closeFee = deal.getFee().multiply(closeRatio).setScale(4, RoundingMode.HALF_UP);
                BigDecimal openFee = deal.getFee().subtract(closeFee).setScale(4, RoundingMode.HALF_UP);

                // Profit and swap belong strictly to the closing leg; commission and fee split proportionally.
                currentAllocs.add(new AllocationSpec(
                    deal,
                    TradeDealAllocation.Role.EXIT,
                    closeVol,
                    deal.getProfit().setScale(4, RoundingMode.HALF_UP),
                    closeCommission,
                    deal.getSwap().setScale(4, RoundingMode.HALF_UP),
                    closeFee
                ));

                legs.add(summarizeLeg(legNo, symbol, currentDirection, currentAllocs, currentIncomplete));

                // Open the reversed leg with remaining volume
                legNo++;
                Trade.Direction reversedDirection = deal.getDealType() == Mt5Deal.DealType.BUY
                    ? Trade.Direction.LONG
                    : Trade.Direction.SHORT;
                currentAllocs = new ArrayList<>();
                currentAllocs.add(new AllocationSpec(
                    deal,
                    TradeDealAllocation.Role.ENTRY,
                    openVol,
                    ZERO_MONEY,
                    openCommission,
                    ZERO_MONEY,
                    openFee
                ));
                currentDirection = reversedDirection;
                openQty = openVol;
                currentIncomplete = false;
            } else {
                currentAllocs.add(AllocationSpec.full(deal, TradeDealAllocation.Role.EXIT));
                currentIncomplete = true;
            }
        }

        if (!currentAllocs.isEmpty()) {
            Trade.Direction finalDir = currentDirection != null ? currentDirection : inferDirection(deals, currentAllocs);
            legs.add(summarizeLeg(legNo, symbol, finalDir, currentAllocs, currentIncomplete));
        }

        return legs;
    }

    private ComputedLeg summarizeLeg(
        int legNo,
        String symbol,
        Trade.Direction direction,
        List<AllocationSpec> allocs,
        boolean forceIncomplete
    ) {
        BigDecimal openedVol = ZERO_VOL;
        BigDecimal closedVol = ZERO_VOL;
        BigDecimal entryNotional = BigDecimal.ZERO;
        BigDecimal exitNotional = BigDecimal.ZERO;

        BigDecimal grossPnl = ZERO_MONEY;
        BigDecimal commission = ZERO_MONEY;
        BigDecimal swap = ZERO_MONEY;
        BigDecimal fee = ZERO_MONEY;

        Instant openedAt = null;
        Instant closedAt = null;

        for (AllocationSpec alloc : allocs) {
            Mt5Deal d = alloc.deal();
            if (alloc.role() == TradeDealAllocation.Role.ENTRY) {
                openedVol = openedVol.add(alloc.volume()).setScale(4, RoundingMode.HALF_UP);
                entryNotional = entryNotional.add(d.getPrice().multiply(alloc.volume()));
                if (openedAt == null || d.getDealTimeUtc().isBefore(openedAt)) {
                    openedAt = d.getDealTimeUtc();
                }
            } else {
                closedVol = closedVol.add(alloc.volume()).setScale(4, RoundingMode.HALF_UP);
                exitNotional = exitNotional.add(d.getPrice().multiply(alloc.volume()));
                if (closedAt == null || d.getDealTimeUtc().isAfter(closedAt)) {
                    closedAt = d.getDealTimeUtc();
                }
            }
            grossPnl = grossPnl.add(alloc.profit()).setScale(4, RoundingMode.HALF_UP);
            commission = commission.add(alloc.commission()).setScale(4, RoundingMode.HALF_UP);
            swap = swap.add(alloc.swap()).setScale(4, RoundingMode.HALF_UP);
            fee = fee.add(alloc.fee()).setScale(4, RoundingMode.HALF_UP);
        }

        BigDecimal netPnl = grossPnl.add(commission).add(swap).add(fee).setScale(4, RoundingMode.HALF_UP);
        BigDecimal avgEntry = openedVol.compareTo(BigDecimal.ZERO) > 0
            ? entryNotional.divide(openedVol, 8, RoundingMode.HALF_UP)
            : null;
        BigDecimal avgExit = closedVol.compareTo(BigDecimal.ZERO) > 0
            ? exitNotional.divide(closedVol, 8, RoundingMode.HALF_UP)
            : null;

        BigDecimal remainingVol = openedVol.subtract(closedVol).setScale(4, RoundingMode.HALF_UP);
        Trade.Status status;
        Instant effectiveClosedAt = null;

        if (forceIncomplete || openedVol.compareTo(BigDecimal.ZERO) <= 0 || remainingVol.compareTo(BigDecimal.ZERO) < 0) {
            status = Trade.Status.INCOMPLETE;
            if (remainingVol.compareTo(BigDecimal.ZERO) < 0) {
                remainingVol = ZERO_VOL;
            }
            effectiveClosedAt = closedAt;
        } else if (remainingVol.compareTo(BigDecimal.ZERO) == 0) {
            status = Trade.Status.CLOSED;
            effectiveClosedAt = closedAt;
        } else if (closedVol.compareTo(BigDecimal.ZERO) > 0) {
            status = Trade.Status.PARTIALLY_CLOSED;
        } else {
            status = Trade.Status.OPEN;
        }

        return new ComputedLeg(
            legNo,
            symbol,
            direction,
            status,
            openedAt,
            effectiveClosedAt,
            avgEntry,
            avgExit,
            openedVol,
            closedVol,
            remainingVol,
            grossPnl,
            commission,
            swap,
            fee,
            netPnl,
            List.copyOf(allocs)
        );
    }

    private void upsertLegAndAllocations(TradingAccount account, BigInteger positionId, ComputedLeg leg) {
        Optional<Trade> existingOpt = tradeRepository.findByTradingAccountIdAndMt5PositionIdAndLegNo(
            account.getId(), positionId, leg.legNo()
        );

        Trade trade;
        if (existingOpt.isPresent()) {
            trade = existingOpt.get();
            if (!hasComputedDiff(trade, leg)) {
                syncAllocationsIfChanged(trade, leg.allocations());
                return;
            }
            applyComputedColumns(trade, leg);
            trade = tradeRepository.saveAndFlush(trade);
        } else {
            trade = Trade.builder()
                .tradingAccount(account)
                .mt5PositionId(positionId)
                .legNo(leg.legNo())
                .sourceType(Trade.SourceType.MT5_SYNC)
                .build();
            applyComputedColumns(trade, leg);
            trade = tradeRepository.saveAndFlush(trade);
        }

        syncAllocationsIfChanged(trade, leg.allocations());
    }

    private void applyComputedColumns(Trade trade, ComputedLeg leg) {
        trade.setSymbol(leg.symbol());
        trade.setDirection(leg.direction());
        trade.setStatus(leg.status());
        trade.setOpenedAtUtc(leg.openedAtUtc());
        trade.setClosedAtUtc(leg.closedAtUtc());
        trade.setAvgEntryPrice(leg.avgEntryPrice());
        trade.setAvgExitPrice(leg.avgExitPrice());
        trade.setOpenedVolume(leg.openedVolume());
        trade.setClosedVolume(leg.closedVolume());
        trade.setRemainingVolume(leg.remainingVolume());
        trade.setRealizedGrossPnl(leg.realizedGrossPnl());
        trade.setCommissionTotal(leg.commissionTotal());
        trade.setSwapTotal(leg.swapTotal());
        trade.setFeeTotal(leg.feeTotal());
        trade.setRealizedNetPnl(leg.realizedNetPnl());

        // Recompute optional R-multiple only if user provided initialRiskAmount > 0 and trade is CLOSED
        if (trade.getInitialRiskAmount() != null
            && trade.getInitialRiskAmount().compareTo(BigDecimal.ZERO) > 0
            && leg.status() == Trade.Status.CLOSED) {
            trade.setRMultiple(leg.realizedNetPnl().divide(trade.getInitialRiskAmount(), 4, RoundingMode.HALF_UP));
        }
        // Journal columns (strategyTag, emotionTag, mistakeTags, journalNotes, rating, initialRiskAmount) are NEVER overwritten.
    }

    private boolean hasComputedDiff(Trade existing, ComputedLeg leg) {
        return !Objects.equals(existing.getSymbol(), leg.symbol())
            || existing.getDirection() != leg.direction()
            || existing.getStatus() != leg.status()
            || !Objects.equals(existing.getOpenedAtUtc(), leg.openedAtUtc())
            || !Objects.equals(existing.getClosedAtUtc(), leg.closedAtUtc())
            || !eqDecimal(existing.getAvgEntryPrice(), leg.avgEntryPrice())
            || !eqDecimal(existing.getAvgExitPrice(), leg.avgExitPrice())
            || !eqDecimal(existing.getOpenedVolume(), leg.openedVolume())
            || !eqDecimal(existing.getClosedVolume(), leg.closedVolume())
            || !eqDecimal(existing.getRemainingVolume(), leg.remainingVolume())
            || !eqDecimal(existing.getRealizedGrossPnl(), leg.realizedGrossPnl())
            || !eqDecimal(existing.getCommissionTotal(), leg.commissionTotal())
            || !eqDecimal(existing.getSwapTotal(), leg.swapTotal())
            || !eqDecimal(existing.getFeeTotal(), leg.feeTotal())
            || !eqDecimal(existing.getRealizedNetPnl(), leg.realizedNetPnl());
    }

    private void syncAllocationsIfChanged(Trade trade, List<AllocationSpec> desired) {
        List<TradeDealAllocation> existing = allocationRepository.findAllByTradeIdWithDealOrderByDealTimeAsc(trade.getId());
        if (allocationsEqual(existing, desired)) {
            return;
        }
        if (!existing.isEmpty()) {
            allocationRepository.deleteAllByTradeId(trade.getId());
            allocationRepository.flush();
        }
        List<TradeDealAllocation> toSave = desired.stream()
            .map(spec -> TradeDealAllocation.builder()
                .trade(trade)
                .deal(spec.deal())
                .role(spec.role())
                .volume(spec.volume())
                .profit(spec.profit())
                .commission(spec.commission())
                .swap(spec.swap())
                .fee(spec.fee())
                .build())
            .toList();
        allocationRepository.saveAll(toSave);
        allocationRepository.flush();
    }

    private boolean allocationsEqual(List<TradeDealAllocation> existing, List<AllocationSpec> desired) {
        if (existing.size() != desired.size()) {
            return false;
        }
        Map<String, TradeDealAllocation> existingByKey = new HashMap<>();
        for (TradeDealAllocation alloc : existing) {
            existingByKey.put(alloc.getDeal().getId() + "|" + alloc.getRole().name(), alloc);
        }
        for (AllocationSpec spec : desired) {
            TradeDealAllocation match = existingByKey.get(spec.deal().getId() + "|" + spec.role().name());
            if (match == null
                || !eqDecimal(match.getVolume(), spec.volume())
                || !eqDecimal(match.getProfit(), spec.profit())
                || !eqDecimal(match.getCommission(), spec.commission())
                || !eqDecimal(match.getSwap(), spec.swap())
                || !eqDecimal(match.getFee(), spec.fee())) {
                return false;
            }
        }
        return true;
    }

    private boolean eqDecimal(BigDecimal a, BigDecimal b) {
        if (a == null && b == null) {
            return true;
        }
        if (a == null || b == null) {
            return false;
        }
        return a.compareTo(b) == 0;
    }

    private Trade.Direction inferDirection(List<Mt5Deal> deals, List<AllocationSpec> allocs) {
        for (AllocationSpec alloc : allocs) {
            if (alloc.role() == TradeDealAllocation.Role.ENTRY) {
                return alloc.deal().getDealType() == Mt5Deal.DealType.BUY
                    ? Trade.Direction.LONG
                    : Trade.Direction.SHORT;
            }
        }
        return oppositeDirection(deals.get(0).getDealType());
    }

    private Trade.Direction oppositeDirection(Mt5Deal.DealType exitDealType) {
        return exitDealType == Mt5Deal.DealType.SELL ? Trade.Direction.LONG : Trade.Direction.SHORT;
    }

    private record AllocationSpec(
        Mt5Deal deal,
        TradeDealAllocation.Role role,
        BigDecimal volume,
        BigDecimal profit,
        BigDecimal commission,
        BigDecimal swap,
        BigDecimal fee
    ) {
        static AllocationSpec full(Mt5Deal d, TradeDealAllocation.Role role) {
            return new AllocationSpec(
                d,
                role,
                d.getVolume().setScale(4, RoundingMode.HALF_UP),
                d.getProfit().setScale(4, RoundingMode.HALF_UP),
                d.getCommission().setScale(4, RoundingMode.HALF_UP),
                d.getSwap().setScale(4, RoundingMode.HALF_UP),
                d.getFee().setScale(4, RoundingMode.HALF_UP)
            );
        }
    }

    private record ComputedLeg(
        int legNo,
        String symbol,
        Trade.Direction direction,
        Trade.Status status,
        Instant openedAtUtc,
        Instant closedAtUtc,
        BigDecimal avgEntryPrice,
        BigDecimal avgExitPrice,
        BigDecimal openedVolume,
        BigDecimal closedVolume,
        BigDecimal remainingVolume,
        BigDecimal realizedGrossPnl,
        BigDecimal commissionTotal,
        BigDecimal swapTotal,
        BigDecimal feeTotal,
        BigDecimal realizedNetPnl,
        List<AllocationSpec> allocations
    ) {
    }
}
