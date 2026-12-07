package com.lifeledger.analysis.statistics;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.AllArgsConstructor;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.UUID;
import java.util.regex.Pattern;

@AllArgsConstructor
final class RecordEvent {

    private static final Pattern AMOUNT = Pattern.compile("[0-9]{1,16}\\.[0-9]{2}");

    final String id;
    final long recordId;
    final long ledgerId;
    final long version;
    final Contribution contribution;
    final boolean deleted;

    static RecordEvent read(JsonNode event) {
        if (!"ledger.transaction.changed".equals(text(event, "eventType")) || integer(event, "eventVersion") != 1) {
            throw new IllegalArgumentException("Unknown transaction event format");
        }
        String id = UUID.fromString(text(event, "eventId")).toString();
        long recordId = positiveId(event, "aggregateId");
        long version = integer(event, "aggregateVersion");
        JsonNode snapshot = event.required("snapshot");
        if (positiveId(snapshot, "recordId") != recordId || !"CNY".equals(text(snapshot, "currency"))) {
            throw new IllegalArgumentException("Invalid transaction snapshot");
        }
        long ledgerId = positiveId(snapshot, "ledgerId");
        JsonNode deleted = snapshot.required("deleted");
        if (!deleted.isBoolean()) {
            throw new IllegalArgumentException("Invalid deleted marker");
        }
        Contribution contribution = deleted.booleanValue() ? Contribution.NONE : contribution(snapshot);
        return new RecordEvent(id, recordId, ledgerId, version, contribution, deleted.booleanValue());
    }

    private static Contribution contribution(JsonNode snapshot) {
        String month = month(snapshot, "statMonth");
        String value = text(snapshot, "amount");
        if (!AMOUNT.matcher(value).matches()) {
            throw new IllegalArgumentException("Invalid transaction amount");
        }
        BigDecimal amount = new BigDecimal(value);
        if (amount.signum() <= 0) {
            throw new IllegalArgumentException("Invalid transaction amount");
        }
        switch (text(snapshot, "type")) {
            case "INCOME":
                return new Contribution(month, null, amount, BigDecimal.ZERO);
            case "EXPENSE":
                return new Contribution(month, positiveId(snapshot, "categoryId"), BigDecimal.ZERO, amount);
            case "REFUND":
                return new Contribution(month(snapshot, "originalStatMonth"), positiveId(snapshot, "originalCategoryId"),
                        BigDecimal.ZERO, amount.negate());
            case "TRANSFER":
                return Contribution.NONE;
            default:
                throw new IllegalArgumentException("Unknown transaction type");
        }
    }

    private static String month(JsonNode snapshot, String field) {
        String value = text(snapshot, field);
        YearMonth.parse(value);
        return value;
    }

    private static long positiveId(JsonNode object, String field) {
        long value = Long.parseLong(text(object, field));
        if (value <= 0) {
            throw new IllegalArgumentException("Invalid transaction ID");
        }
        return value;
    }

    private static long integer(JsonNode object, String field) {
        JsonNode value = object.required(field);
        if (!value.isIntegralNumber() || !value.canConvertToLong() || value.longValue() <= 0) {
            throw new IllegalArgumentException("Invalid transaction version");
        }
        return value.longValue();
    }

    private static String text(JsonNode object, String field) {
        JsonNode node = object.required(field);
        if (!node.isTextual()) {
            throw new IllegalArgumentException("Invalid transaction field: " + field);
        }
        return node.textValue();
    }
}
