package com.lifeledger.ledger.http;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.regex.Pattern;

/** Shared HTTP field parsing for collections within a ledger. */
public final class LedgerRequestFields {

    private static final Pattern POSITIVE_ID = Pattern.compile("[1-9][0-9]{0,18}");
    private static final Pattern EDGE_WHITESPACE = Pattern.compile("(?U)^\\s+|\\s+$");

    private LedgerRequestFields() {
    }

    /** Reads a canonical positive resource ID or signals an invalid request. */
    public static long parsePositiveId(String value) {
        if (!POSITIVE_ID.matcher(value).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST");
        }
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException error) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", error);
        }
    }

    /** Trims a JSON string before Bean Validation. Missing and non-text values are invalid names. */
    public static String normalizeName(JsonNode name) {
        return name != null && name.isTextual() ? EDGE_WHITESPACE.matcher(name.textValue()).replaceAll("") : null;
    }
}
