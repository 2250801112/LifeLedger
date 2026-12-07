package com.lifeledger.ledger.statement;

import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ImportSelectionTest {

    private final ObjectMapper json = new ObjectMapper();

    @Test
    void rejectsNonTextOrInvalidUnicodeCorrectionsBeforeTheyReachStorage() {
        for (String value : new String[]{"{\"text\":\"note\"}", "[\"note\"]", "9".repeat(310), "\"\\uD800\""}) {
            String body = "{\"rows\":[{\"lineNumber\":2,\"fields\":{\"note\":" + value + "}}]}";

            assertThatThrownBy(() -> json.readValue(body, ImportSelection.class))
                    .isInstanceOf(JsonMappingException.class)
                    .hasRootCauseInstanceOf(ResponseStatusException.class)
                    .hasRootCauseMessage("400 BAD_REQUEST \"INVALID_IMPORT_SELECTION\"");
        }
    }

    @Test
    void rejectsUnknownCorrectionFields() {
        String body = "{\"rows\":[{\"lineNumber\":2,\"fields\":{\"unexpected\":\"value\"}}]}";

        assertThatThrownBy(() -> json.readValue(body, ImportSelection.class))
                .isInstanceOf(JsonMappingException.class)
                .hasRootCauseInstanceOf(ResponseStatusException.class);
    }

    @Test
    void retainsScalarCorrectionsForRowValidation() throws Exception {
        var selection = json.readValue("{\"rows\":[{\"lineNumber\":2,\"fields\":{\"amount\":\"8.00\",\"note\":null}}]}",
                ImportSelection.class);

        assertThat(selection.getRows().get(0).getFields().get("amount").asText()).isEqualTo("8.00");
    }
}
