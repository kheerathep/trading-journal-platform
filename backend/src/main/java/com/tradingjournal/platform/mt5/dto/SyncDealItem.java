package com.tradingjournal.platform.mt5.dto;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;

public record SyncDealItem(
    @JsonDeserialize(using = StrictJsonStringDeserializer.class)
    String externalDealTicket,

    @JsonDeserialize(using = StrictJsonStringDeserializer.class)
    String externalOrderTicket,

    @JsonDeserialize(using = StrictJsonStringDeserializer.class)
    String externalPositionId,

    String symbol,
    String dealType,
    String entryType,

    @JsonDeserialize(using = StrictJsonStringDeserializer.class)
    String volume,

    @JsonDeserialize(using = StrictJsonStringDeserializer.class)
    String price,

    @JsonDeserialize(using = StrictJsonStringDeserializer.class)
    String profit,

    @JsonDeserialize(using = StrictJsonStringDeserializer.class)
    String commission,

    @JsonDeserialize(using = StrictJsonStringDeserializer.class)
    String swap,

    @JsonDeserialize(using = StrictJsonStringDeserializer.class)
    String fee,

    @JsonDeserialize(using = StrictJsonStringDeserializer.class)
    String magicNumber,

    String reason,
    String comment,
    Long dealTimeMsc
) {
}
