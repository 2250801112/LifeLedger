package com.lifeledger.ledger.statement;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Getter
final class ImportSelection {

    static final Set<String> COLUMNS = Set.of("occurredAt", "type", "amount", "accountId", "categoryId",
            "toAccountId", "originalRecordId", "note");

    private final List<Row> rows;

    @JsonCreator
    ImportSelection(@JsonProperty("rows") List<Row> rows) {
        if (rows == null || rows.isEmpty() || rows.size() > 10_000) {
            throw invalid();
        }
        var lineNumbers = new HashSet<Integer>();
        for (Row row : rows) {
            if (row == null || !lineNumbers.add(row.lineNumber)) {
                throw invalid();
            }
        }
        this.rows = List.copyOf(rows);
    }

    static ResponseStatusException invalid() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "INVALID_IMPORT_SELECTION");
    }

    @Getter
    static final class Row {
        private final int lineNumber;
        private final JsonNode fields;

        @JsonCreator
        Row(@JsonProperty("lineNumber") @Schema(implementation = Integer.class, example = "2") JsonNode lineNumber,
            @JsonProperty("fields") JsonNode fields) {
            if (lineNumber == null || !lineNumber.isIntegralNumber() || !lineNumber.canConvertToInt()
                    || lineNumber.intValue() < 2 || !hasCsvFields(fields)) {
                throw invalid();
            }
            this.lineNumber = lineNumber.intValue();
            this.fields = fields;
        }

        private static boolean hasCsvFields(JsonNode fields) {
            if (fields == null) {
                return true;
            }
            if (!fields.isObject()) {
                return false;
            }
            var entries = fields.fields();
            while (entries.hasNext()) {
                var entry = entries.next();
                JsonNode value = entry.getValue();
                if (!COLUMNS.contains(entry.getKey()) || !(value.isNull() || value.isTextual()
                        && StandardCharsets.UTF_8.newEncoder().canEncode(value.textValue()))) {
                    return false;
                }
            }
            return true;
        }
    }
}
