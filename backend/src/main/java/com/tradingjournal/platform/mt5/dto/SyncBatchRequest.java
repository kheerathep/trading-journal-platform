package com.tradingjournal.platform.mt5.dto;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

public record SyncBatchRequest(
    @NotBlank(message = "MT5 server is required")
    @Size(max = 100)
    String mt5Server,

    @NotBlank(message = "MT5 login is required")
    @Size(max = 64)
    @JsonDeserialize(using = StrictJsonStringDeserializer.class)
    String mt5Login,

    @NotNull(message = "Server UTC offset in seconds is required")
    @Min(value = -43200, message = "Server UTC offset out of valid range")
    @Max(value = 50400, message = "Server UTC offset out of valid range")
    Integer serverUtcOffsetSec,

    @Size(max = 64)
    String accountMarginMode,

    @Size(max = 32)
    String eaVersion,

    @NotNull(message = "Deals list is required")
    @Size(max = 100, message = "Batch must not exceed 100 deals")
    List<SyncDealItem> deals
) {
}
