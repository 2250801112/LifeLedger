package com.lifeledger.ledger.statement;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lifeledger.ledger.record.LedgerRecordService;
import com.lifeledger.ledger.record.RecordRequest;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ImportParserTest {

    private static final String HEADER = "occurredAt,type,amount,accountId,categoryId,note\r\n";
    private final LedgerRecordService records = mock(LedgerRecordService.class);
    private final ImportParser parser = new ImportParser(new ObjectMapper(), records);

    @Test
    void parsesBomQuotedMultilineNotesAndRetainsPhysicalLineNumbers() {
        when(records.previewSignature(eq(1L), any(RecordRequest.class))).thenReturn("signature");
        String rows = "\uFEFF" + HEADER + "2026-11-25T12:00:00+08:00,EXPENSE,12.30,1,2,\"a,\"\"b\"\"\r\nc\"\r\n"
                + "2026-11-25T04:00:00Z,EXPENSE,12.3,1,2,same\r\n"
                + "2026-11-25T04:00:00Z,EXPENSE,not-a-number,1,2,bad\r\n"
                + "2026-11-25T04:00:00Z,EXPENSE\r\n";
        var result = parser.parse(1, rows.getBytes(StandardCharsets.UTF_8));
        assertThat(result).extracting(row -> row.line).containsExactly(2, 4, 5, 6);
        assertThat(result).extracting(row -> row.status)
                .containsExactly("READY", "POSSIBLE_DUPLICATE", "INVALID", "INVALID");
        assertThat(result.get(0).fields).contains("a,\\\"b\\\"\\r\\nc");
        assertThat(result.get(2).errorCode).isEqualTo("INVALID_RECORD");
        assertThat(result.get(3).errorCode).isEqualTo("COLUMN_COUNT_MISMATCH");
    }

    @Test
    void rejectsUnterminatedQuotesBadEncodingAndMoreThanTenThousandRows() {
        assertThatThrownBy(() -> parser.parse(1, (HEADER + "\"unterminated").getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(ImportParser.InvalidFile.class).hasMessage("MALFORMED_CSV");
        assertThatThrownBy(() -> parser.parse(1, new byte[]{(byte) 0xC3, 0x28}))
                .isInstanceOf(ImportParser.InvalidFile.class).hasMessage("INVALID_UTF8");
        assertThatThrownBy(() -> parser.parse(1, (HEADER + "bad\r\n".repeat(10_001)).getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(ImportParser.InvalidFile.class).hasMessage("ROW_LIMIT_EXCEEDED");
    }
}
