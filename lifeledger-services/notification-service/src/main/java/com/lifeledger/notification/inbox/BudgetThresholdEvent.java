package com.lifeledger.notification.inbox;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.Value;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.regex.Pattern;

@Value
class BudgetThresholdEvent {

    private static final Pattern LIMIT = Pattern.compile("[0-9]{1,16}(\\.[0-9]{1,2})?");
    private static final Pattern SPENT = Pattern.compile("[0-9]{1,36}(\\.[0-9]{1,2})?");
    private static final Pattern ID = Pattern.compile("[1-9][0-9]{0,18}");

    UUID triggerId;
    long ownerId;
    long ledgerId;
    long budgetId;
    String month;
    Long categoryId;
    int threshold;
    BigDecimal spent;
    BigDecimal limit;
    LocalDateTime eventTime;

    static BudgetThresholdEvent parse(JsonNode json) {
        if (json == null || !json.isObject() || number(json, "eventVersion") != 1) {
            throw new IllegalArgumentException("Invalid event version");
        }
        int threshold = number(json, "threshold");
        if (threshold != 80 && threshold != 100) {
            throw new IllegalArgumentException("Invalid threshold");
        }
        String trigger = text(json.required("triggerId"));
        UUID triggerId = UUID.fromString(trigger);
        if (!triggerId.toString().equals(trigger)) {
            throw new IllegalArgumentException("Invalid trigger ID");
        }
        String month = text(json.required("month"));
        YearMonth.parse(month);
        JsonNode category = json.required("categoryId");
        return new BudgetThresholdEvent(triggerId, id(json.required("ownerId")), id(json.required("ledgerId")),
                id(json.required("budgetId")), month, category.isNull() ? null : id(category), threshold,
                money(json.required("spent"), SPENT), money(json.required("limit"), LIMIT),
                LocalDateTime.ofInstant(Instant.parse(text(json.required("eventTime"))), ZoneOffset.UTC));
    }

    private static long id(JsonNode field) {
        String value = text(field);
        if (!ID.matcher(value).matches()) {
            throw new IllegalArgumentException("Invalid ID");
        }
        return Long.parseLong(value);
    }

    private static BigDecimal money(JsonNode field, Pattern pattern) {
        String value = text(field);
        if (!pattern.matcher(value).matches()) {
            throw new IllegalArgumentException("Invalid amount");
        }
        BigDecimal amount = new BigDecimal(value);
        if (amount.signum() <= 0) {
            throw new IllegalArgumentException("Invalid amount");
        }
        return amount;
    }

    private static int number(JsonNode event, String field) {
        JsonNode value = event.required(field);
        if (!value.isIntegralNumber() || !value.canConvertToInt()) {
            throw new IllegalArgumentException("Invalid " + field);
        }
        return value.intValue();
    }

    private static String text(JsonNode field) {
        if (!field.isTextual()) {
            throw new IllegalArgumentException("Invalid text field");
        }
        return field.textValue();
    }
}
