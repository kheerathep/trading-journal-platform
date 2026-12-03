package com.tradingjournal.platform.mt5.dto;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.exc.MismatchedInputException;

import java.io.IOException;

/**
 * Requires JSON string values for money and unsigned 64-bit MT5 IDs,
 * rejecting raw JSON numbers/floats so IEEE-754 float precision cannot leak into the backend.
 */
public class StrictJsonStringDeserializer extends JsonDeserializer<String> {

    @Override
    public String deserialize(JsonParser parser, DeserializationContext ctxt) throws IOException {
        JsonToken token = parser.currentToken();
        if (token == JsonToken.VALUE_NULL) {
            return null;
        }
        if (token != JsonToken.VALUE_STRING) {
            throw MismatchedInputException.from(
                parser,
                String.class,
                "Expected JSON string for monetary or MT5 ticket field, got " + token
            );
        }
        return parser.getText();
    }
}
