package com.lifeledger.ledger.statement;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.lifeledger.ledger.record.LedgerRecordService;
import com.lifeledger.ledger.record.RecordRequest;
import lombok.AllArgsConstructor;
import lombok.RequiredArgsConstructor;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Component
@Profile("imports")
@RequiredArgsConstructor
class ImportParser {

    private static final List<String> REQUIRED = List.of("occurredAt", "type", "amount");
    private final ObjectMapper json;
    private final LedgerRecordService records;

    List<Row> parse(long ledger, byte[] bytes) {
        String input = decode(bytes);
        try (CSVParser parser = CSVParser.parse(input, CSVFormat.RFC4180)) {
            var entries = parser.iterator();
            if (!entries.hasNext()) {
                throw new InvalidFile("INVALID_CSV_HEADER");
            }
            CSVRecord header = entries.next();
            List<String> names = Arrays.asList(header.values());
            if (!names.containsAll(REQUIRED) || !ImportSelection.COLUMNS.containsAll(names) || new HashSet<>(names).size() != names.size()) {
                throw new InvalidFile("INVALID_CSV_HEADER");
            }
            List<Row> rows = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            int offset = 0;
            int line = 1;
            while (entries.hasNext()) {
                if (rows.size() == 10_000) {
                    throw new InvalidFile("ROW_LIMIT_EXCEEDED");
                }
                CSVRecord entry = entries.next();
                while (offset < entry.getCharacterPosition()) {
                    char c = input.charAt(offset++);
                    if (c == '\n' || (c == '\r' && (offset == input.length() || input.charAt(offset) != '\n'))) {
                        line++;
                    }
                }
                rows.add(parseRow(ledger, line, names, entry, seen));
            }
            if (rows.isEmpty()) {
                throw new InvalidFile("CSV_NO_ROWS");
            }
            return rows;
        } catch (IOException | UncheckedIOException error) {
            throw new InvalidFile("MALFORMED_CSV");
        }
    }

    private Row parseRow(long ledger, int line, List<String> names, CSVRecord entry, Set<String> seen) {
        if (entry.size() != names.size()) {
            return new Row(line, "INVALID", "{}", "COLUMN_COUNT_MISMATCH");
        }
        ObjectNode fields = json.createObjectNode();
        for (int i = 0; i < names.size(); i++) {
            if (!entry.get(i).isEmpty() || REQUIRED.contains(names.get(i))) {
                fields.put(names.get(i), entry.get(i));
            }
        }
        try {
            RecordRequest record = json.treeToValue(fields, RecordRequest.class);
            String normalized = records.previewSignature(ledger, record);
            boolean repeated = !seen.add(normalized);
            return new Row(line, repeated || records.matchesExisting(ledger, record) ? "POSSIBLE_DUPLICATE" : "READY",
                    fields.toString(), null);
        } catch (JsonProcessingException | ResponseStatusException error) {
            return new Row(line, "INVALID", fields.toString(), "INVALID_RECORD");
        }
    }

    private static String decode(byte[] bytes) {
        try {
            String value = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
            return value.startsWith("\uFEFF") ? value.substring(1) : value;
        } catch (CharacterCodingException error) {
            throw new InvalidFile("INVALID_UTF8");
        }
    }

    @AllArgsConstructor
    static final class Row {
        final int line;
        final String status;
        final String fields;
        final String errorCode;
    }

    static final class InvalidFile extends RuntimeException {
        InvalidFile(String code) {
            super(code);
        }
    }
}
