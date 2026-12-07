package com.lifeledger.ledger.record;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import com.lifeledger.ledger.http.LedgerRequestFields;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.regex.Pattern;

/** Validated transaction fields shared by manual entry and CSV preview. */
@Getter
public final class RecordRequest {

    private static final Pattern AMOUNT = Pattern.compile("[0-9]{1,16}(\\.[0-9]{1,2})?");
    private static final LocalDateTime FIRST_DATE = LocalDateTime.of(1000, 1, 1, 0, 0);
    private static final LocalDateTime DATE_LIMIT = LocalDateTime.of(10000, 1, 1, 0, 0);

    private final Long accountId;
    private final Long originalRecordId;
    private final Long categoryId;
    private final Long toAccountId;
    private final LedgerRecordType type;
    private final BigDecimal amount;
    private final LocalDateTime occurredAt;
    private final String note;
    private final Integer version;

    @JsonCreator
    RecordRequest(@JsonProperty("accountId") @Schema(implementation = String.class, example = "1") JsonNode accountId,
                  @JsonProperty("categoryId") @Schema(implementation = String.class, example = "1") JsonNode categoryId,
                  @JsonProperty("toAccountId") @Schema(implementation = String.class, example = "2")
                  JsonNode toAccountId,
                  @JsonProperty("originalRecordId") @Schema(implementation = String.class, example = "3")
                  JsonNode originalRecordId,
                  @JsonProperty("type") @Schema(implementation = LedgerRecordType.class) JsonNode type,
                  @JsonProperty("amount") @Schema(implementation = String.class, example = "12.34") JsonNode amount,
                  @JsonProperty("occurredAt") @Schema(implementation = String.class, format = "date-time")
                  JsonNode occurredAt,
                  @JsonProperty("note") @Schema(implementation = String.class, maxLength = 200) JsonNode note,
                  @JsonProperty("version") @Schema(implementation = Integer.class, description = "仅修改时必填")
                  JsonNode version) {
        this.type = parseType(text(type));
        this.accountId = optionalId(accountId);
        this.categoryId = optionalId(categoryId);
        this.toAccountId = optionalId(toAccountId);
        this.originalRecordId = optionalId(originalRecordId);
        if (!validReferences()) {
            throw invalid();
        }
        String amountText = text(amount);
        if (!AMOUNT.matcher(amountText).matches()) {
            throw invalid();
        }
        this.amount = new BigDecimal(amountText).setScale(2);
        if (this.amount.signum() <= 0) {
            throw invalid();
        }
        this.occurredAt = parseTime(text(occurredAt));
        this.note = note == null || note.isNull() ? "" : text(note);
        if (this.note.codePointCount(0, this.note.length()) > 200
                || !StandardCharsets.UTF_8.newEncoder().canEncode(this.note)) {
            throw invalid();
        }
        if (version != null && (!version.isIntegralNumber() || !version.canConvertToInt()
                || version.intValue() <= 0)) {
            throw invalid();
        }
        this.version = version == null ? null : version.intValue();
    }

    private boolean validReferences() {
        switch (type) {
            case REFUND:
                return originalRecordId != null && accountId == null && categoryId == null && toAccountId == null;
            case TRANSFER:
                return accountId != null && toAccountId != null && !toAccountId.equals(accountId)
                        && categoryId == null && originalRecordId == null;
            default:
                return accountId != null && categoryId != null && toAccountId == null && originalRecordId == null;
        }
    }

    static LedgerRecordType parseType(String value) {
        try {
            return LedgerRecordType.valueOf(value);
        } catch (IllegalArgumentException error) {
            throw invalid();
        }
    }

    static LocalDateTime parseTime(String value) {
        try {
            LocalDateTime utc = OffsetDateTime.parse(value).withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime();
            if (utc.getNano() % 1_000 != 0 || utc.isBefore(FIRST_DATE) || !utc.isBefore(DATE_LIMIT)) {
                throw invalid();
            }
            return utc;
        } catch (DateTimeException error) {
            throw invalid();
        }
    }

    static ResponseStatusException invalid() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST");
    }

    private static Long optionalId(JsonNode value) {
        return value == null || value.isNull() ? null : LedgerRequestFields.parsePositiveId(text(value));
    }

    private static String text(JsonNode value) {
        if (value == null || !value.isTextual()) {
            throw invalid();
        }
        return value.textValue();
    }
}
