package com.lifeledger.ledger.record;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Getter;

import java.time.ZoneOffset;

@Getter
@JsonInclude(JsonInclude.Include.NON_NULL)
final class RecordResponse {

    private final String id;
    private final String ledgerId;
    private final String accountId;
    private final String categoryId;
    private final String toAccountId;
    private final String originalRecordId;
    private final LedgerRecordType type;
    private final String amount;
    private final String occurredAt;
    private final String note;
    private final int version;

    @JsonCreator
    RecordResponse(@JsonProperty("id") String id, @JsonProperty("ledgerId") String ledgerId,
                   @JsonProperty("accountId") String accountId, @JsonProperty("categoryId") String categoryId,
                   @JsonProperty("toAccountId") String toAccountId,
                   @JsonProperty("originalRecordId") String originalRecordId,
                   @JsonProperty("type") LedgerRecordType type, @JsonProperty("amount") String amount,
                   @JsonProperty("occurredAt") String occurredAt, @JsonProperty("note") String note,
                   @JsonProperty("version") int version) {
        this.id = id;
        this.ledgerId = ledgerId;
        this.accountId = accountId;
        this.categoryId = categoryId;
        this.toAccountId = toAccountId;
        this.originalRecordId = originalRecordId;
        this.type = type;
        this.amount = amount;
        this.occurredAt = occurredAt;
        this.note = note;
        this.version = version;
    }

    RecordResponse(LedgerRecord record) {
        this(record.getId().toString(), Long.toString(record.getLedgerId()), Long.toString(record.getAccountId()),
                idText(record.getCategoryId()), idText(record.getToAccountId()), idText(record.getOriginalRecordId()),
                record.getType(), record.getAmount().toPlainString(),
                record.getOccurredAt().toInstant(ZoneOffset.UTC).toString(), record.getNote(), record.getVersion());
    }

    private static String idText(Long id) {
        return id == null ? null : id.toString();
    }
}
