package com.lifeledger.ledger;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@ActiveProfiles("api-docs")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class LedgerCreationIT {

    private static final String ISSUER = "https://issuer.example.test";
    private static final String AUDIENCE = "lifeledger-api";
    private static final RSAKey TRUSTED_KEY = generateKey();

    @Container
    private static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4.13")
            .withDatabaseName("ledger_db");

    @TempDir
    static Path keyDirectory;

    private final HttpClient http = HttpClient.newHttpClient();

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper json;

    @Autowired
    private JdbcTemplate jdbc;

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) throws IOException, JOSEException {
        byte[] encodedKey = TRUSTED_KEY.toRSAPublicKey().getEncoded();
        String pem = "-----BEGIN PUBLIC KEY-----\n"
                + Base64.getMimeEncoder(64, new byte[]{'\n'}).encodeToString(encodedKey)
                + "\n-----END PUBLIC KEY-----\n";
        Path publicKey = Files.writeString(keyDirectory.resolve("jwt-public.pem"), pem);
        registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);
        registry.add("spring.security.oauth2.resourceserver.jwt.public-key-location", () -> publicKey.toUri().toString());
        registry.add("lifeledger.jwt.issuer", () -> ISSUER);
    }

    @Test
    void createsLedgerWithOwnerFromVerifiedJwt() throws IOException, InterruptedException, JOSEException {
        HttpResponse<String> response = create("{\"name\":\"  日常账本  \"}", validToken());

        assertThat(response.statusCode()).isEqualTo(201);
        JsonNode ledger = json.readTree(response.body());
        assertThat(ledger.path("id").isTextual()).isTrue();
        long ledgerId = Long.parseLong(ledger.path("id").asText());
        assertThat(ledger.path("name").asText()).isEqualTo("日常账本");
        assertThat(ledger.path("currency").asText()).isEqualTo("CNY");
        assertThat(ledger.path("timeZone").asText()).isEqualTo("Asia/Shanghai");
        assertThat(jdbc.queryForMap("SELECT owner_id, name, currency, time_zone FROM ledger_book WHERE id = ?", ledgerId))
                .containsEntry("owner_id", 42L)
                .containsEntry("name", "日常账本")
                .containsEntry("currency", "CNY")
                .containsEntry("time_zone", "Asia/Shanghai");
    }

    @Test
    void documentsLedgerCreationAndItsBearerRequirement() throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(uri("/v3/api-docs")).GET().build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode document = json.readTree(response.body());
        JsonNode create = document.at("/paths/~1api~1v1~1ledgers/post");
        assertThat(create.path("responses").has("201")).isTrue();
        assertThat(create.path("security").get(0).has("bearerAuth")).isTrue();
        assertThat(document.at("/components/securitySchemes/bearerAuth/scheme").asText()).isEqualTo("bearer");
        assertThat(document.at("/components/schemas/CreateLedgerRequest/properties/name/type").asText())
                .as("request schema in %s", document.at("/components/schemas"))
                .isEqualTo("string");
    }

    @Test
    void listsOnlyAuthenticatedOwnersLedgers() throws IOException, InterruptedException, JOSEException {
        Instant expiresAt = Instant.now().plusSeconds(600);
        String owner = token(TRUSTED_KEY, ISSUER, AUDIENCE, "51", expiresAt);
        String other = token(TRUSTED_KEY, ISSUER, AUDIENCE, "52", expiresAt);
        JsonNode first = json.readTree(create("{\"name\":\"日常\"}", owner).body());
        JsonNode second = json.readTree(create("{\"name\":\"旅行\"}", owner).body());
        assertThat(create("{\"name\":\"另一个用户的账本\"}", other).statusCode()).isEqualTo(201);

        HttpRequest request = HttpRequest.newBuilder(uri("/api/v1/ledgers"))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + owner)
                .GET().build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(json.readTree(response.body())).containsExactly(second, first);
    }

    @Test
    void checksInternalLedgerAccessUsingTheVerifiedSubject() throws Exception {
        String owner = validToken();
        String other = token(TRUSTED_KEY, ISSUER, AUDIENCE, "52", Instant.now().plusSeconds(600));
        String ledger = createLedgerId(owner);
        String accessPath = "/internal/v1/ledgers/" + ledger + "/access";

        assertThat(ledgerCollection(accessPath, null, owner).statusCode()).isEqualTo(204);
        assertThat(ledgerCollection(accessPath, null, owner).headers()
                .firstValue("X-LifeLedger-Record-Order")).isEmpty();
        String projectionPath = accessPath + "?projection=true";
        var projectionAccess = ledgerCollection(projectionPath, null, owner);
        assertThat(projectionAccess.statusCode()).isEqualTo(204);
        assertThat(projectionAccess.headers().firstValue("X-LifeLedger-Record-Order")).contains("0");
        assertError(ledgerCollection(projectionPath, null, other), HttpStatus.NOT_FOUND,
                "NOT_FOUND");
        assertError(ledgerCollection(accessPath, null, other), HttpStatus.NOT_FOUND, "NOT_FOUND");
        assertError(ledgerCollection(accessPath, null, null), HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED");
        assertError(ledgerCollection("/internal/v1/ledgers/0/access", null, owner),
                HttpStatus.BAD_REQUEST, "INVALID_REQUEST");

        String account = recordReference(ledger, "accounts", "{\"name\":\"cash\"}", owner);
        String category = recordReference(ledger, "categories", "{\"name\":\"food\",\"type\":\"EXPENSE\"}", owner);
        String record = createRecordId("/api/v1/ledgers/" + ledger + "/records",
                recordBody(account, category, "70"), owner, "projection");
        long creationOrder = ledgerCollection(projectionPath, null, owner).headers()
                .firstValueAsLong("X-LifeLedger-Record-Order").orElseThrow();
        assertThat(creationOrder).isPositive();
        assertThat(recordRequest("DELETE", "/api/v1/records/" + record + "?version=1", null, owner, null).statusCode())
                .isEqualTo(204);
        long deletionOrder = ledgerCollection(projectionPath, null, owner).headers()
                .firstValueAsLong("X-LifeLedger-Record-Order").orElseThrow();
        assertThat(deletionOrder).isGreaterThan(creationOrder);
    }

    @Test
    void healthEndpointChecksDatabaseWithoutToken() throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(uri("/actuator/health")).GET().build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(json.readTree(response.body()).path("status").asText()).isEqualTo("UP");
    }

    @Test
    void rejectsMissingToken() throws IOException, InterruptedException {
        HttpResponse<String> response = create("{\"name\":\"旅行账本\"}", null);

        assertError(response, HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED");
        assertThat(response.headers().firstValue(HttpHeaders.WWW_AUTHENTICATE)).hasValue("Bearer");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidTokens")
    void rejectsUntrustedToken(String scenario, String token) throws IOException, InterruptedException {
        assertError(create("{\"name\":\"旅行账本\"}", token), HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED");
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"name\":\"  \"}", "{\"name\":42}", "{\"name\":\"旅行账本\",\"ownerId\":99}", "{",
            "{\"name\":\"01234567890123456789012345678901234567890123456789"
                    + "012345678901234567890123456789012345678901234567890\"}"})
    void rejectsInvalidPayloadWithoutInserting(String body) throws IOException, InterruptedException, JOSEException {
        Long before = jdbc.queryForObject("SELECT COUNT(*) FROM ledger_book", Long.class);

        assertError(create(body, validToken()), HttpStatus.BAD_REQUEST, "INVALID_REQUEST");

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ledger_book", Long.class)).isEqualTo(before);
    }

    @Test
    void rejectsUnsupportedMediaType() throws IOException, InterruptedException, JOSEException {
        HttpResponse<String> response = create("旅行账本", validToken(), MediaType.TEXT_PLAIN_VALUE);

        assertError(response, HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_MEDIA_TYPE");
    }

    @Test
    void reportsUnavailableDatabase() throws IOException, InterruptedException, JOSEException {
        String owner = validToken();
        String ledgerPath = "/api/v1/ledgers/" + createLedgerId(owner);
        String path = ledgerPath + "/accounts";
        String records = ledgerPath + "/records";
        var docker = MYSQL.getDockerClient();
        String containerId = MYSQL.getContainerId();
        String body = recordBody("1", "1", "10");
        docker.pauseContainerCmd(containerId).exec();
        try {
            assertError(ledgerCollection(path, null, owner), HttpStatus.SERVICE_UNAVAILABLE,
                    "DEPENDENCY_UNAVAILABLE");
            assertError(recordRequest("POST", records, body, owner, "offline"),
                    HttpStatus.SERVICE_UNAVAILABLE, "DEPENDENCY_UNAVAILABLE");
            assertError(create("{\"name\":\"旅行账本\"}", owner), HttpStatus.SERVICE_UNAVAILABLE,
                    "DEPENDENCY_UNAVAILABLE");
        } finally {
            docker.unpauseContainerCmd(containerId).exec();
        }
    }

    @Test
    void createsAndListsAccountsWithinAnOwnedLedger() throws Exception {
        String owner = validToken();
        String ledgerId = createLedgerId(owner);
        String anotherLedger = createLedgerId(owner);
        String path = "/api/v1/ledgers/" + ledgerId + "/accounts";

        HttpResponse<String> empty = ledgerCollection(path, null, owner);
        assertThat(empty.statusCode()).isEqualTo(200);
        assertThat(json.readTree(empty.body()).isEmpty()).isTrue();
        HttpResponse<String> first = ledgerCollection(path, "{\"name\":\"  微信  \"}", owner);
        HttpResponse<String> second = ledgerCollection(path, "{\"name\":\"现金\"}", owner);
        assertThat(first.statusCode()).isEqualTo(201);
        assertThat(second.statusCode()).isEqualTo(201);
        assertThat(ledgerCollection("/api/v1/ledgers/" + anotherLedger + "/accounts", "{\"name\":\"旅行卡\"}", owner)
                .statusCode()).isEqualTo(201);

        JsonNode created = json.readTree(first.body());
        assertThat(created.path("id").isTextual()).isTrue();
        assertThat(created.path("ledgerId").isTextual()).isTrue();
        assertThat(created.path("ledgerId").asText()).isEqualTo(ledgerId);
        assertThat(created.path("name").asText()).isEqualTo("微信");
        assertThat(jdbc.queryForMap("SELECT ledger_id, name FROM ledger_account WHERE id = ?", created.path("id").asLong()))
                .containsEntry("ledger_id", Long.parseLong(ledgerId)).containsEntry("name", "微信");
        HttpResponse<String> listed = ledgerCollection(path, null, owner);
        assertThat(listed.statusCode()).isEqualTo(200);
        assertThat(json.readTree(listed.body())).containsExactly(json.readTree(second.body()), created);
    }

    @Test
    void hidesAccountsForMissingOrForeignLedgers() throws Exception {
        String ledgerId = createLedgerId(validToken());
        String path = "/api/v1/ledgers/" + ledgerId + "/accounts";
        String stranger = token(TRUSTED_KEY, ISSUER, AUDIENCE, "84", Instant.now().plusSeconds(600));

        assertError(ledgerCollection(path, null, null), HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED");
        for (String inaccessible : new String[]{path, "/api/v1/ledgers/9223372036854775807/accounts"}) {
            assertError(ledgerCollection(inaccessible, null, stranger), HttpStatus.NOT_FOUND, "NOT_FOUND");
            assertError(ledgerCollection(inaccessible, "{\"name\":\"跨用户\"}", stranger), HttpStatus.NOT_FOUND, "NOT_FOUND");
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ledger_account WHERE ledger_id = ?", Long.class, ledgerId))
                .isZero();
    }

    @Test
    void rejectsInvalidAccountInputs() throws Exception {
        String owner = validToken();
        String path = "/api/v1/ledgers/" + createLedgerId(owner) + "/accounts";
        for (String body : new String[]{"{}", "{\"name\":\"  \"}", "{\"name\":\"\u00a0\"}", "{\"name\":42}",
                "{\"name\":\"现金\",\"ledgerId\":42}", "{\"name\":\"现金\"} invalid-json",
                "{\"name\":\"现金\"} {\"ownerId\":10}", "{\"name\":\"" + "a".repeat(101) + "\"}",
                "{\"name\":\"" + "💳".repeat(101) + "\"}"}) {
            assertError(ledgerCollection(path, body, owner), HttpStatus.BAD_REQUEST, "INVALID_REQUEST");
        }
        for (String id : new String[]{"0", "-1", "text", "9223372036854775808"}) {
            assertError(ledgerCollection("/api/v1/ledgers/" + id + "/accounts", null, owner),
                    HttpStatus.BAD_REQUEST, "INVALID_REQUEST");
        }
        assertThat(json.readTree(ledgerCollection(path, null, owner).body()).isEmpty()).isTrue();
    }

    @Test
    void acceptsAccountNameWithOneHundredUnicodeCodePoints() throws Exception {
        String owner = validToken();
        String path = "/api/v1/ledgers/" + createLedgerId(owner) + "/accounts";
        String name = "💳".repeat(100);

        HttpResponse<String> response = ledgerCollection(path, "{\"name\":\"\u00a0" + name + "\u3000\"}", owner);

        assertThat(response.statusCode()).isEqualTo(201);
        assertThat(json.readTree(response.body()).path("name").asText()).isEqualTo(name);
    }

    @Test
    void documentsAccountOperationsAndTheirBearerRequirement() throws Exception {
        HttpRequest request = HttpRequest.newBuilder(uri("/v3/api-docs")).GET().build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode document = json.readTree(response.body());
        JsonNode path = document.at("/paths/~1api~1v1~1ledgers~1{ledgerId}~1accounts");
        assertThat(path.path("post").path("responses").has("201")).isTrue();
        assertThat(path.path("post").path("security").get(0).has("bearerAuth")).isTrue();
        assertThat(path.path("get").path("security").get(0).has("bearerAuth")).isTrue();
        assertThat(document.at("/components/schemas/CreateAccountRequest/properties/name/type").asText())
                .isEqualTo("string");
    }

    @Test
    void createsAndListsIncomeAndExpenseCategoriesWithinAnOwnedLedger() throws Exception {
        String owner = validToken();
        String ledgerId = createLedgerId(owner);
        String path = "/api/v1/ledgers/" + ledgerId + "/categories";
        String anotherPath = "/api/v1/ledgers/" + createLedgerId(owner) + "/categories";

        HttpResponse<String> empty = ledgerCollection(anotherPath, null, owner);
        assertThat(empty.statusCode()).isEqualTo(200);
        assertThat(json.readTree(empty.body()).isEmpty()).isTrue();
        HttpResponse<String> income = ledgerCollection(path, "{\"name\":\"工资\",\"type\":\"INCOME\"}", owner);
        HttpResponse<String> expense = ledgerCollection(path, "{\"name\":\"\u3000餐饮\u00a0\",\"type\":\"EXPENSE\"}", owner);
        assertThat(income.statusCode()).isEqualTo(201);
        assertThat(expense.statusCode()).isEqualTo(201);
        JsonNode incomeCategory = json.readTree(income.body());
        JsonNode expenseCategory = json.readTree(expense.body());
        assertThat(incomeCategory.path("type").asText()).isEqualTo("INCOME");
        assertThat(expenseCategory.path("type").asText()).isEqualTo("EXPENSE");
        assertThat(expenseCategory.path("id").isTextual()).isTrue();
        assertThat(expenseCategory.path("ledgerId").isTextual()).isTrue();
        assertThat(expenseCategory.path("ledgerId").asText()).isEqualTo(ledgerId);
        assertThat(expenseCategory.path("name").asText()).isEqualTo("餐饮");
        assertThat(jdbc.queryForMap("SELECT ledger_id, name, type FROM ledger_category WHERE id = ?",
                expenseCategory.path("id").asLong()))
                .containsEntry("ledger_id", Long.parseLong(ledgerId))
                .containsEntry("name", "餐饮")
                .containsEntry("type", "EXPENSE");

        HttpResponse<String> listed = ledgerCollection(path, null, owner);
        assertThat(listed.statusCode()).isEqualTo(200);
        assertThat(json.readTree(listed.body())).containsExactly(expenseCategory, incomeCategory);
        HttpResponse<String> otherLedger = ledgerCollection(anotherPath, null, owner);
        assertThat(otherLedger.statusCode()).isEqualTo(200);
        assertThat(json.readTree(otherLedger.body()).isEmpty()).isTrue();
    }

    @Test
    void rejectsInvalidCategoryNamesTypesAndPaths() throws Exception {
        String owner = validToken();
        String path = "/api/v1/ledgers/" + createLedgerId(owner) + "/categories";
        String[] invalidBodies = {"{\"name\":\"工资\"}", "{\"type\":\"INCOME\"}",
                "{\"name\":\"工资\",\"type\":null}", "{\"name\":\"工资\",\"type\":0}",
                "{\"name\":\"工资\",\"type\":\"income\"}", "{\"name\":\"工资\",\"type\":\" INCOME \"}",
                "{\"name\":\"工资\",\"type\":\"TRANSFER\"}", "{\"name\":\"\u00a0\",\"type\":\"INCOME\"}",
                "{\"name\":123,\"type\":\"INCOME\"}", "{\"name\":\"" + "分类".repeat(51) + "\",\"type\":\"INCOME\"}",
                "{\"name\":\"工资\",\"type\":\"INCOME\",\"ledgerId\":1}"};
        for (String body : invalidBodies) {
            assertError(ledgerCollection(path, body, owner), HttpStatus.BAD_REQUEST, "INVALID_REQUEST");
        }
        for (String id : new String[]{"0", "01", "invalid", "9223372036854775808"}) {
            assertError(ledgerCollection("/api/v1/ledgers/" + id + "/categories", null, owner),
                    HttpStatus.BAD_REQUEST, "INVALID_REQUEST");
        }
        HttpResponse<String> listed = ledgerCollection(path, null, owner);
        assertThat(listed.statusCode()).isEqualTo(200);
        assertThat(json.readTree(listed.body()).isEmpty()).isTrue();
    }

    @Test
    void hidesCategoriesForMissingOrForeignLedgers() throws Exception {
        String ledgerId = createLedgerId(validToken());
        String path = "/api/v1/ledgers/" + ledgerId + "/categories";
        String stranger = token(TRUSTED_KEY, ISSUER, AUDIENCE, "84", Instant.now().plusSeconds(600));
        String body = "{\"name\":\"工资\",\"type\":\"INCOME\"}";

        assertError(ledgerCollection(path, null, null), HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED");
        assertError(ledgerCollection(path, body, null), HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED");
        for (String inaccessible : new String[]{path, "/api/v1/ledgers/9223372036854775807/categories"}) {
            assertError(ledgerCollection(inaccessible, body, stranger), HttpStatus.NOT_FOUND, "NOT_FOUND");
            assertError(ledgerCollection(inaccessible, null, stranger), HttpStatus.NOT_FOUND, "NOT_FOUND");
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ledger_category WHERE ledger_id = ?", Long.class, ledgerId))
                .isZero();
    }

    @Test
    void documentsCategoryOperationsAndTheirTypes() throws Exception {
        HttpRequest request = HttpRequest.newBuilder(uri("/v3/api-docs")).GET().build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode document = json.readTree(response.body());
        JsonNode path = document.at("/paths/~1api~1v1~1ledgers~1{ledgerId}~1categories");
        assertThat(path.path("post").path("responses").has("201")).isTrue();
        assertThat(path.path("post").path("security").get(0).has("bearerAuth")).isTrue();
        assertThat(path.path("get").path("security").get(0).has("bearerAuth")).isTrue();
        assertThat(document.at("/components/schemas/CreateCategoryRequest/properties/type/enum").toString())
                .isEqualTo("[\"INCOME\",\"EXPENSE\"]");
    }

    @Test
    void createsFiltersAndChangesRecordsWithIdempotencyAndVersions() throws Exception {
        String owner = validToken();
        String ledger = createLedgerId(owner);
        String account = recordReference(ledger, "accounts", "{\"name\":\"现金\"}", owner);
        String category = recordReference(ledger, "categories", "{\"name\":\"餐饮\",\"type\":\"EXPENSE\"}", owner);
        String collection = "/api/v1/ledgers/" + ledger + "/records";
        String body = recordBody(account, category, "10.50");

        HttpResponse<String> created = recordRequest("POST", collection, body, owner, "meal");
        assertThat(created.statusCode()).isEqualTo(201);
        JsonNode record = json.readTree(created.body());
        assertThat(record.path("id").isTextual()).isTrue();
        assertThat(record.path("amount").asText()).isEqualTo("10.50");
        assertThat(record.path("occurredAt").asText()).isEqualTo("2026-11-25T04:00:00Z");
        assertThat(record.path("version").asLong()).isEqualTo(1);
        assertThat(recordRequest("POST", collection, body.replace("10.50", "10.5"), owner, "meal").body())
                .isEqualTo(created.body());
        assertError(recordRequest("POST", collection, recordBody(account, category, "11"), owner, "meal"),
                HttpStatus.CONFLICT, "IDEMPOTENCY_CONFLICT");
        String filter = "?type=EXPENSE&accountId=" + account + "&categoryId=" + category
                + "&from=2026-11-25T04:00:00Z&to=2026-11-25T05:00:00Z";
        HttpResponse<String> listed = recordRequest("GET", collection + filter, null, owner, null);
        assertThat(listed.statusCode()).isEqualTo(200);
        assertThat(json.readTree(listed.body())).containsExactly(record);
        assertError(recordRequest("GET", collection + "?from=%2B999999999-12-31T23:59:59-01:00",
                null, owner, null), HttpStatus.BAD_REQUEST, "INVALID_REQUEST");
        assertThat(json.readTree(recordRequest("GET", collection + "?type=INCOME", null, owner, null).body()))
                .isEmpty();

        String member = "/api/v1/records/" + record.path("id").asText();
        String change = versioned(recordBody(account, category, "12.34")
                .replace("2026-11-25T12:00:00+08:00", "9999-12-31T16:00:00Z"), 1);
        HttpResponse<String> updated = recordRequest("PUT", member, change, owner, null);
        assertThat(updated.statusCode()).isEqualTo(200);
        assertThat(json.readTree(updated.body()).path("version").asLong()).isEqualTo(2);
        assertThat(json.readTree(updated.body()).path("amount").asText()).isEqualTo("12.34");
        assertError(recordRequest("PUT", member, change, owner, null), HttpStatus.CONFLICT, "VERSION_CONFLICT");
        assertError(recordRequest("DELETE", member + "?version=1", null, owner, null),
                HttpStatus.CONFLICT, "VERSION_CONFLICT");
        assertThat(recordRequest("DELETE", member + "?version=2", null, owner, null).statusCode()).isEqualTo(204);
        assertThat(recordRequest("POST", collection, body, owner, "meal").body()).isEqualTo(created.body());
        assertThat(json.readTree(recordRequest("GET", collection, null, owner, null).body())).isEmpty();

        var changes = recordChanges(record.path("id").asText());
        assertThat(changes).hasSize(3);
        assertThat(changes.get(0).path("eventType").asText()).isEqualTo("ledger.transaction.changed");
        assertThat(changes.get(0).path("eventVersion").asInt()).isEqualTo(1);
        assertThat(changes.get(0).path("eventId").asText()).isNotBlank()
                .isNotEqualTo(changes.get(1).path("eventId").asText());
        assertThat(changes.get(0).path("aggregateId")).isEqualTo(record.path("id"));
        assertThat(Instant.parse(changes.get(0).path("eventTime").asText())).isBeforeOrEqualTo(Instant.now());
        assertThat(changes.get(0).path("aggregateVersion").asLong()).isEqualTo(1);
        JsonNode snapshot = changes.get(0).path("snapshot");
        assertThat(snapshot.path("ledgerId").asText()).isEqualTo(ledger);
        assertThat(snapshot.path("accountId").asText()).isEqualTo(account);
        assertThat(snapshot.path("categoryId").asText()).isEqualTo(category);
        assertThat(snapshot.path("currency").asText()).isEqualTo("CNY");
        assertThat(snapshot.path("type").asText()).isEqualTo("EXPENSE");
        assertThat(snapshot.path("amount").asText()).isEqualTo("10.50");
        assertThat(snapshot.path("occurredAt").asText()).isEqualTo("2026-11-25T04:00:00Z");
        assertThat(snapshot.path("deleted").isBoolean()).isTrue();
        assertThat(snapshot.path("deleted").asBoolean()).isFalse();
        assertThat(changes.get(1).path("aggregateVersion").asLong()).isEqualTo(2);
        assertThat(changes.get(1).path("snapshot").path("amount").asText()).isEqualTo("12.34");
        assertThat(changes.get(1).path("snapshot").path("statMonth").asText()).isEqualTo("+10000-01");
        assertThat(changes.get(2).path("aggregateVersion").asLong()).isEqualTo(3);
        assertThat(changes.get(2).path("snapshot").path("deleted").asBoolean()).isTrue();
    }

    @Test
    void rollsBackRecordUpdateWhenOutboxWriteFails() throws Exception {
        String owner = validToken();
        String ledger = createLedgerId(owner);
        String account = recordReference(ledger, "accounts", "{\"name\":\"现金\"}", owner);
        String category = recordReference(ledger, "categories", "{\"name\":\"餐饮\",\"type\":\"EXPENSE\"}", owner);
        String collection = "/api/v1/ledgers/" + ledger + "/records";
        String record = createRecordId(collection, recordBody(account, category, "10"), owner, "outbox-rollback");

        // Simulate the database rejecting the next outbox insert after the record update.
        jdbc.update("INSERT INTO ledger_record_outbox (event_id, ledger_id, record_id, aggregate_version, payload) "
                + "VALUES (UUID(), ?, ?, 2, '{}')", Long.parseLong(ledger), Long.parseLong(record));
        assertThat(recordRequest("PUT", "/api/v1/records/" + record,
                versioned(recordBody(account, category, "20"), 1), owner, null).statusCode()).isEqualTo(500);
        JsonNode persisted = json.readTree(recordRequest("GET", collection, null, owner, null).body()).get(0);
        assertThat(persisted.path("version").asInt()).isEqualTo(1);
        assertThat(persisted.path("amount").asText()).isEqualTo("10.00");
    }

    @Test
    void rejectsInvalidRecordReferencesAndProtectsOtherOwners() throws Exception {
        String owner = validToken();
        String foreign = token(TRUSTED_KEY, ISSUER, AUDIENCE, "84", Instant.now().plusSeconds(600));
        String ledger = createLedgerId(owner);
        String otherLedger = createLedgerId(owner);
        String account = recordReference(ledger, "accounts", "{\"name\":\"现金\"}", owner);
        String wrongAccount = recordReference(otherLedger, "accounts", "{\"name\":\"旅行卡\"}", owner);
        String category = recordReference(ledger, "categories", "{\"name\":\"餐饮\",\"type\":\"EXPENSE\"}", owner);
        String income = recordReference(ledger, "categories", "{\"name\":\"工资\",\"type\":\"INCOME\"}", owner);
        String path = "/api/v1/ledgers/" + ledger + "/records";
        String body = recordBody(account, category, "0.01");

        assertError(recordRequest("POST", path, body, owner, null), HttpStatus.BAD_REQUEST, "INVALID_REQUEST");
        assertError(recordRequest("POST", path, body, null, "test"), HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED");
        assertError(recordRequest("GET", path, null, foreign, null), HttpStatus.NOT_FOUND, "NOT_FOUND");
        assertError(recordRequest("POST", path, body, foreign, "test"), HttpStatus.NOT_FOUND, "NOT_FOUND");
        for (String invalid : new String[]{recordBody(wrongAccount, category, "1"),
                recordBody(account, income, "1"), recordBody(account, category, "0.001"),
                recordBody(account, category, "0"), body.replace("\"0.01\"", "1"),
                body.replace("午餐", "\\uD800"),
                body.replace("2026-11-25T12:00:00+08:00", "2026-11-25T12:00:00")}) {
            assertError(recordRequest("POST", path, invalid, owner, "test"), HttpStatus.BAD_REQUEST, "INVALID_REQUEST");
        }
        HttpResponse<String> created = recordRequest("POST", path, body, owner, "test");
        assertThat(created.statusCode()).isEqualTo(201);
        String member = "/api/v1/records/" + json.readTree(created.body()).path("id").asText();
        assertError(recordRequest("PUT", member, "{\"version\":1," + body.substring(1), foreign, null),
                HttpStatus.NOT_FOUND, "NOT_FOUND");
        assertError(recordRequest("DELETE", member + "?version=1", null, foreign, null),
                HttpStatus.NOT_FOUND, "NOT_FOUND");
    }

    @Test
    void serializesConcurrentRepeatsAndConditionalEdits() throws Exception {
        String owner = validToken();
        String ledger = createLedgerId(owner);
        String account = recordReference(ledger, "accounts", "{\"name\":\"现金\"}", owner);
        String category = recordReference(ledger, "categories", "{\"name\":\"餐饮\",\"type\":\"EXPENSE\"}", owner);
        String path = "/api/v1/ledgers/" + ledger + "/records";
        String body = recordBody(account, category, "10")
                .replace("12:00:00+08:00", "12:00:00.123456+08:00");
        var first = http.sendAsync(recordHttpRequest("POST", path, body, owner, "concurrent"),
                HttpResponse.BodyHandlers.ofString());
        var second = http.sendAsync(recordHttpRequest("POST", path, body, owner, "concurrent"),
                HttpResponse.BodyHandlers.ofString());

        HttpResponse<String> created = first.get();
        assertThat(created.statusCode()).isEqualTo(201);
        assertThat(second.get().statusCode()).isEqualTo(201);
        assertThat(second.get().body()).isEqualTo(created.body());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ledger_record WHERE ledger_id = ?", Long.class, ledger))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT DATE_FORMAT(occurred_at, '%Y-%m-%d %H:%i:%s.%f') FROM ledger_record "
                + "WHERE ledger_id = ?", String.class, ledger)).isEqualTo("2026-11-25 04:00:00.123456");

        String member = "/api/v1/records/" + json.readTree(created.body()).path("id").asText();
        var firstEdit = http.sendAsync(recordHttpRequest("PUT", member,
                "{\"version\":1," + body.substring(1), owner, null), HttpResponse.BodyHandlers.ofString());
        var secondEdit = http.sendAsync(recordHttpRequest("PUT", member,
                "{\"version\":1," + recordBody(account, category, "11").substring(1), owner, null),
                HttpResponse.BodyHandlers.ofString());
        assertThat(java.util.List.of(firstEdit.get().statusCode(), secondEdit.get().statusCode()))
                .containsExactlyInAnyOrder(200, 409);
    }

    @Test
    void listsIncomeAndExpenseByTimeThenId() throws Exception {
        String owner = validToken();
        String ledger = createLedgerId(owner);
        String account = recordReference(ledger, "accounts", "{\"name\":\"现金\"}", owner);
        String incomeCategory = recordReference(ledger, "categories", "{\"name\":\"工资\",\"type\":\"INCOME\"}", owner);
        String expenseCategory = recordReference(ledger, "categories", "{\"name\":\"餐饮\",\"type\":\"EXPENSE\"}", owner);
        String path = "/api/v1/ledgers/" + ledger + "/records";
        String incomeBody = recordBody(account, incomeCategory, "100").replace("EXPENSE", "INCOME");
        String expenseBody = recordBody(account, expenseCategory, "10");
        HttpResponse<String> income = recordRequest("POST", path, incomeBody, owner, "income");
        HttpResponse<String> expense = recordRequest("POST", path, expenseBody, owner, "expense");
        HttpResponse<String> earlier = recordRequest("POST", path,
                expenseBody.replace("12:00:00", "11:00:00"), owner, "earlier");
        assertThat(java.util.List.of(income.statusCode(), expense.statusCode(), earlier.statusCode()))
                .containsOnly(201);

        HttpResponse<String> listed = recordRequest("GET", path, null, owner, null);
        assertThat(listed.statusCode()).isEqualTo(200);
        assertThat(json.readTree(listed.body())).containsExactly(json.readTree(expense.body()),
                json.readTree(income.body()), json.readTree(earlier.body()));
        assertThat(json.readTree(recordRequest("GET", path + "?type=INCOME", null, owner, null).body()))
                .containsExactly(json.readTree(income.body()));
    }

    @Test
    void createsListsAndEditsTransfersAcrossTwoAccounts() throws Exception {
        String owner = validToken();
        String ledger = createLedgerId(owner);
        String cash = recordReference(ledger, "accounts", "{\"name\":\"现金\"}", owner);
        String card = recordReference(ledger, "accounts", "{\"name\":\"银行卡\"}", owner);
        String collection = "/api/v1/ledgers/" + ledger + "/records";
        String body = transferBody(cash, card);
        HttpResponse<String> created = recordRequest("POST", collection, body, owner, "transfer");
        assertThat(created.statusCode()).isEqualTo(201);
        JsonNode record = json.readTree(created.body());
        assertThat(record.path("type").asText()).isEqualTo("TRANSFER");
        assertThat(record.path("accountId").asText()).isEqualTo(cash);
        assertThat(record.path("toAccountId").asText()).isEqualTo(card);
        assertThat(record.has("categoryId")).isFalse();
        assertThat(recordRequest("POST", collection, body, owner, "transfer").body()).isEqualTo(created.body());
        assertError(recordRequest("POST", collection, transferBody(card, cash), owner, "transfer"),
                HttpStatus.CONFLICT, "IDEMPOTENCY_CONFLICT");
        for (String account : new String[]{cash, card}) {
            HttpResponse<String> filtered = recordRequest("GET", collection + "?type=TRANSFER&accountId=" + account,
                    null, owner, null);
            assertThat(filtered.statusCode()).isEqualTo(200);
            assertThat(json.readTree(filtered.body())).containsExactly(record);
        }
        assertThat(jdbc.queryForMap("SELECT category_id, to_account_id FROM ledger_record WHERE id = ?",
                record.path("id").asLong())).containsEntry("category_id", null)
                .containsEntry("to_account_id", Long.parseLong(card));

        String member = "/api/v1/records/" + record.path("id").asText();
        String change = "{\"version\":1," + transferBody(card, cash).substring(1);
        HttpResponse<String> updated = recordRequest("PUT", member, change, owner, null);
        assertThat(updated.statusCode()).isEqualTo(200);
        assertThat(json.readTree(updated.body()).path("toAccountId").asText()).isEqualTo(cash);
        assertThat(json.readTree(updated.body()).path("version").asInt()).isEqualTo(2);
        assertError(recordRequest("PUT", member, change, owner, null), HttpStatus.CONFLICT, "VERSION_CONFLICT");
        assertThat(recordRequest("DELETE", member + "?version=2", null, owner, null).statusCode()).isEqualTo(204);
    }

    @Test
    void rejectsInvalidTransferReferencesAndShapes() throws Exception {
        String owner = validToken();
        String ledger = createLedgerId(owner);
        String cash = recordReference(ledger, "accounts", "{\"name\":\"现金\"}", owner);
        String card = recordReference(ledger, "accounts", "{\"name\":\"银行卡\"}", owner);
        String another = recordReference(createLedgerId(owner), "accounts", "{\"name\":\"旅行卡\"}", owner);
        String category = recordReference(ledger, "categories", "{\"name\":\"餐饮\",\"type\":\"EXPENSE\"}", owner);
        String path = "/api/v1/ledgers/" + ledger + "/records";
        String transfer = transferBody(cash, card);
        for (String body : new String[]{transferBody(cash, cash), transferBody(cash, another),
                transferBody(another, card), transfer.replace("\"toAccountId\":\"" + card + "\",", ""),
                "{\"categoryId\":\"" + category + "\"," + transfer.substring(1),
                "{\"toAccountId\":\"" + card + "\"," + recordBody(cash, category, "1").substring(1)}) {
            assertError(recordRequest("POST", path, body, owner, "invalid"), HttpStatus.BAD_REQUEST, "INVALID_REQUEST");
        }
        String foreign = token(TRUSTED_KEY, ISSUER, AUDIENCE, "84", Instant.now().plusSeconds(600));
        assertError(recordRequest("POST", path, transfer, foreign, "foreign"), HttpStatus.NOT_FOUND, "NOT_FOUND");
        assertThat(json.readTree(recordRequest("GET", path, null, owner, null).body())).isEmpty();
    }

    @Test
    void capsPartialRefundsAndProtectsOriginalExpenseAcrossMonths() throws Exception {
        String owner = validToken();
        String ledger = createLedgerId(owner);
        String account = recordReference(ledger, "accounts", "{\"name\":\"现金\"}", owner);
        String category = recordReference(ledger, "categories", "{\"name\":\"餐饮\",\"type\":\"EXPENSE\"}", owner);
        String path = "/api/v1/ledgers/" + ledger + "/records";
        String expense = recordBody(account, category, "100");
        String original = createRecordId(path, expense, owner, "expense");
        String originalPath = "/api/v1/records/" + original;
        String partial = refundBody(original, "40").replace("2026-12-01T12:00:00+08:00", "2026-11-30T16:00:00Z");
        HttpResponse<String> first = recordRequest("POST", path, partial, owner, "first-refund");
        assertThat(first.statusCode()).isEqualTo(201);
        JsonNode refund = json.readTree(first.body());
        assertThat(refund.path("originalRecordId").asText()).isEqualTo(original);
        assertThat(refund.path("accountId").asText()).isEqualTo(account);
        assertThat(refund.path("categoryId").asText()).isEqualTo(category);
        assertThat(refund.path("occurredAt").asText()).isEqualTo("2026-11-30T16:00:00Z");
        assertThat(recordRequest("POST", path, partial, owner, "first-refund").body()).isEqualTo(first.body());
        assertError(recordRequest("POST", path, refundBody(original, "60.01"), owner, "second-refund"),
                HttpStatus.CONFLICT, "REFUND_LIMIT_EXCEEDED");
        String second = createRecordId(path, refundBody(original, "60"), owner, "second-refund");
        assertThat(json.readTree(recordRequest("GET", path + "?type=REFUND&categoryId=" + category,
                null, owner, null).body())).hasSize(2);
        assertError(recordRequest("DELETE", originalPath + "?version=1", null, owner, null),
                HttpStatus.CONFLICT, "EXPENSE_HAS_REFUNDS");
        assertError(recordRequest("PUT", originalPath, versioned(recordBody(account, category, "101"), 1), owner, null),
                HttpStatus.CONFLICT, "EXPENSE_HAS_REFUNDS");
        assertThat(recordRequest("PUT", originalPath, versioned(expense.replace("午餐", "聚餐"), 1),
                owner, null).statusCode()).isEqualTo(200);

        String refundPath = "/api/v1/records/" + refund.path("id").asText();
        assertError(recordRequest("PUT", refundPath, versioned(refundBody(original, "41"), 1), owner, null),
                HttpStatus.CONFLICT, "REFUND_LIMIT_EXCEEDED");
        assertThat(recordRequest("PUT", refundPath, versioned(refundBody(original, "30"), 1),
                owner, null).statusCode()).isEqualTo(200);
        assertThat(recordRequest("DELETE", "/api/v1/records/" + second + "?version=1",
                null, owner, null).statusCode()).isEqualTo(204);
        assertThat(recordRequest("DELETE", refundPath + "?version=2", null, owner, null).statusCode()).isEqualTo(204);
        assertThat(recordRequest("DELETE", originalPath + "?version=2", null, owner, null).statusCode()).isEqualTo(204);

        var changes = recordChanges(refund.path("id").asText());
        assertThat(changes).hasSize(3);
        for (JsonNode event : changes) {
            JsonNode snapshot = event.path("snapshot");
            assertThat(snapshot.path("statMonth").asText()).isEqualTo("2026-12");
            assertThat(snapshot.path("originalStatMonth").asText()).isEqualTo("2026-11");
            assertThat(snapshot.path("originalCategoryId").asText()).isEqualTo(category);
            assertThat(snapshot.path("originalRecordId").asText()).isEqualTo(original);
        }
        assertThat(changes.get(2).path("snapshot").path("deleted").asBoolean()).isTrue();
    }

    @Test
    void serializesConcurrentRefundsAndRejectsForeignOriginals() throws Exception {
        String owner = validToken();
        String ledger = createLedgerId(owner);
        String account = recordReference(ledger, "accounts", "{\"name\":\"现金\"}", owner);
        String category = recordReference(ledger, "categories", "{\"name\":\"餐饮\",\"type\":\"EXPENSE\"}", owner);
        String path = "/api/v1/ledgers/" + ledger + "/records";
        String original = createRecordId(path, recordBody(account, category, "100"), owner, "expense");
        String body = refundBody(original, "60");
        String foreignPath = "/api/v1/ledgers/" + createLedgerId(owner) + "/records";
        assertError(recordRequest("POST", foreignPath, body, owner, "foreign"),
                HttpStatus.BAD_REQUEST, "INVALID_REQUEST");
        var first = http.sendAsync(recordHttpRequest("POST", path, body, owner, "refund-1"),
                HttpResponse.BodyHandlers.ofString());
        var second = http.sendAsync(recordHttpRequest("POST", path, body, owner, "refund-2"),
                HttpResponse.BodyHandlers.ofString());
        assertThat(java.util.List.of(first.get().statusCode(), second.get().statusCode()))
                .containsExactlyInAnyOrder(201, 409);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ledger_record WHERE original_record_id = ?",
                Long.class, original)).isEqualTo(1L);
    }

    private List<JsonNode> recordChanges(String record) throws IOException {
        var changes = new ArrayList<JsonNode>();
        for (String payload : jdbc.queryForList("SELECT payload FROM ledger_record_outbox WHERE record_id = ? "
                + "ORDER BY aggregate_version", String.class, Long.parseLong(record))) {
            changes.add(json.readTree(payload));
        }
        return changes;
    }

    private String createRecordId(String path, String body, String owner, String key) throws Exception {
        HttpResponse<String> response = recordRequest("POST", path, body, owner, key);
        assertThat(response.statusCode()).isEqualTo(201);
        return json.readTree(response.body()).path("id").asText();
    }

    private String refundBody(String original, String amount) {
        return String.format("{\"originalRecordId\":\"%s\",\"type\":\"REFUND\",\"amount\":\"%s\","
                + "\"occurredAt\":\"2026-12-01T12:00:00+08:00\"}", original, amount);
    }

    private String versioned(String body, int version) {
        return "{\"version\":" + version + "," + body.substring(1);
    }

    private String transferBody(String from, String to) {
        return String.format("{\"accountId\":\"%s\",\"toAccountId\":\"%s\",\"type\":\"TRANSFER\","
                + "\"amount\":\"100.00\",\"occurredAt\":\"2026-11-25T04:00:00Z\"}", from, to);
    }

    private String recordReference(String ledger, String collection, String body, String owner) throws Exception {
        HttpResponse<String> response = ledgerCollection("/api/v1/ledgers/" + ledger + "/" + collection, body, owner);
        assertThat(response.statusCode()).isEqualTo(201);
        return json.readTree(response.body()).path("id").asText();
    }

    private String recordBody(String account, String category, String amount) {
        return String.format("{\"accountId\":\"%s\",\"categoryId\":\"%s\",\"type\":\"EXPENSE\","
                        + "\"amount\":\"%s\",\"occurredAt\":\"2026-11-25T12:00:00+08:00\",\"note\":\"午餐\"}",
                account, category, amount);
    }

    private HttpResponse<String> recordRequest(String method, String path, String body, String owner, String key)
            throws IOException, InterruptedException {
        return http.send(recordHttpRequest(method, path, body, owner, key), HttpResponse.BodyHandlers.ofString());
    }

    private HttpRequest recordHttpRequest(String method, String path, String body, String owner, String key) {
        HttpRequest.Builder request = HttpRequest.newBuilder(uri(path)).timeout(Duration.ofSeconds(15));
        if (owner != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + owner);
        }
        if (key != null) {
            request.header("Idempotency-Key", key);
        }
        if (body != null) {
            request.header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE);
        }
        return request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body)).build();
    }

    private String createLedgerId(String owner) throws IOException, InterruptedException {
        HttpResponse<String> response = create("{\"name\":\"账户测试账本\"}", owner);
        assertThat(response.statusCode()).isEqualTo(201);
        return json.readTree(response.body()).path("id").asText();
    }

    private HttpResponse<String> ledgerCollection(String path, String body, String token)
            throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(uri(path)).timeout(Duration.ofSeconds(15));
        if (token != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        }
        if (body == null) {
            request.GET();
        } else {
            request.header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                    .POST(HttpRequest.BodyPublishers.ofString(body));
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> create(String body, String token) throws IOException, InterruptedException {
        return create(body, token, MediaType.APPLICATION_JSON_VALUE);
    }

    private HttpResponse<String> create(String body, String token, String contentType)
            throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(uri("/api/v1/ledgers"))
                .timeout(Duration.ofSeconds(15))
                .header(HttpHeaders.CONTENT_TYPE, contentType)
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (token != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private URI uri(String path) {
        return URI.create("http://127.0.0.1:" + port + path);
    }

    private void assertError(HttpResponse<String> response, HttpStatus status, String code) throws IOException {
        assertThat(response.statusCode()).isEqualTo(status.value());
        JsonNode error = json.readTree(response.body());
        assertThat(error.path("code").asText()).isEqualTo(code);
        assertThat(error.path("message").asText()).isNotBlank();
        String requestId = response.headers().firstValue("X-Request-Id").orElseThrow();
        assertThat(error.path("requestId").asText()).isEqualTo(requestId);
    }

    private static Stream<Arguments> invalidTokens() throws JOSEException {
        Instant validUntil = Instant.now().plusSeconds(600);
        return Stream.of(
                Arguments.of("wrong signature", token(generateKey(), ISSUER, AUDIENCE, "42", validUntil)),
                Arguments.of("wrong issuer", token(TRUSTED_KEY, "https://other.example.test", AUDIENCE, "42", validUntil)),
                Arguments.of("wrong audience", token(TRUSTED_KEY, ISSUER, "another-api", "42", validUntil)),
                Arguments.of("invalid owner", token(TRUSTED_KEY, ISSUER, AUDIENCE, "not-a-user-id", validUntil)),
                Arguments.of("expired", token(TRUSTED_KEY, ISSUER, AUDIENCE, "42", Instant.now().minusSeconds(120))),
                Arguments.of("no expiration", token(TRUSTED_KEY, ISSUER, AUDIENCE, "42", null)));
    }

    private static String validToken() throws JOSEException {
        return token(TRUSTED_KEY, ISSUER, AUDIENCE, "42", Instant.now().plusSeconds(600));
    }

    private static String token(RSAKey key, String issuer, String audience, String subject, Instant expiration)
            throws JOSEException {
        JWTClaimsSet.Builder claims = new JWTClaimsSet.Builder().issuer(issuer).audience(audience).subject(subject);
        if (expiration != null) {
            claims.expirationTime(Date.from(expiration));
        }
        SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), claims.build());
        jwt.sign(new RSASSASigner(key));
        return jwt.serialize();
    }

    private static RSAKey generateKey() {
        try {
            return new RSAKeyGenerator(2048).generate();
        } catch (JOSEException ex) {
            throw new IllegalStateException("Unable to generate integration test key", ex);
        }
    }
}
