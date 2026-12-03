package com.tradingjournal.platform.mt5.dto;

import java.math.BigInteger;

public record SyncCursorDto(
    Long dealTimeMsc,
    BigInteger dealTicket
) {
}
