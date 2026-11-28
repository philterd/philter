/*
 *     Copyright 2026 Philterd, LLC @ https://www.philterd.ai
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *          http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package ai.philterd.philter.api;

import ai.philterd.philter.config.AdminAccessConfig;
import ai.philterd.philter.data.services.ApiKeyDataService;
import ai.philterd.philter.data.services.ContextDataService;
import ai.philterd.philter.data.services.PolicyDataService;
import ai.philterd.philter.data.services.UserService;
import ai.philterd.philter.model.ApiKeyScope;
import ai.philterd.philter.testutil.InMemoryTestConfiguration;
import ai.philterd.philter.testutil.OfficeDocuments;
import ai.philterd.philter.testutil.RtfDocuments;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.core.env.Environment;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** CSV documents through /api/filter, synchronously and queued, with and without column rules. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.main.allow-bean-definition-overriding=true"})
class CsvDocumentsApiIT {

    @TestConfiguration
    static class Config extends InMemoryTestConfiguration {
    }

    private static final String CSV = "text/csv";
    private static final String EMAIL = "jane.doe@example.com";

    private static final String IDENTIFIERS = "\"identifiers\":{\"emailAddress\":{},\"ssn\":{}}";
    private static final String NO_RULES = "{" + IDENTIFIERS + "}";

    private static final String PATIENTS = "Name,SSN,Account,Notes\n"
            + EMAIL + ",123-45,4417,\"Email " + EMAIL + ", SSN 123-45-6789\"\n";

    @Autowired private Environment environment;
    @Autowired private UserService userService;
    @Autowired private ApiKeyDataService apiKeyDataService;
    @Autowired private PolicyDataService policyDataService;
    @Autowired private ContextDataService contextDataService;

    private final Gson gson = new Gson();
    private HttpClient httpClient;
    private String baseUrl;
    private String apiKey;

    @BeforeEach
    void setUp() throws Exception {
        httpClient = HttpClient.newHttpClient();
        baseUrl = "http://localhost:" + environment.getRequiredProperty("local.server.port", Integer.class);
        AdminAccessConfig.setOverrideForTesting(true);
        final String username = "csv-" + UUID.randomUUID() + "@example.com";
        assertTrue(userService.createUser("req", username, "admin", policyDataService, contextDataService, "test").isSuccessful());
        apiKey = apiKeyDataService.createApiKey("req", userService.findByUsername(username).getId(), "test",
                ApiKeyScope.all()).getMessage();
        savePolicy("no-rules", NO_RULES);
    }

    @AfterEach
    void tearDown() {
        AdminAccessConfig.setOverrideForTesting(null);
        httpClient.close();
    }

    private HttpRequest.Builder authenticated(final String path) {
        return HttpRequest.newBuilder(URI.create(baseUrl + path)).header("Authorization", "Bearer " + apiKey);
    }

    private HttpResponse<byte[]> send(final HttpRequest request) throws Exception {
        return httpClient.send(request, HttpResponse.BodyHandlers.ofByteArray());
    }

    private static String text(final HttpResponse<byte[]> response) {
        return new String(response.body(), StandardCharsets.UTF_8);
    }

    private void savePolicy(final String name, final String json) throws Exception {
        final HttpResponse<byte[]> saved = send(authenticated("/api/policies?name=" + name)
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(json)).build());
        assertEquals(201, saved.statusCode(), text(saved));
    }

    private HttpResponse<byte[]> redact(final String query, final String contentType, final String accept,
                                        final byte[] body) throws Exception {
        return send(authenticated("/api/filter" + query).header("Content-Type", contentType).header("Accept", accept)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body)).build());
    }

    private HttpResponse<byte[]> redact(final String query, final String csv) throws Exception {
        return redact(query, CSV, CSV, csv.getBytes(StandardCharsets.UTF_8));
    }

    /** The redacted CSV, synchronously, asserting success. */
    private String redacted(final String policy, final String csv) throws Exception {
        final HttpResponse<byte[]> response = redact("?p=" + policy + "&async=false", csv);
        assertEquals(200, response.statusCode(), text(response));
        return text(response);
    }

    private String accepted(final HttpResponse<byte[]> response) {
        assertEquals(202, response.statusCode(), text(response));
        return gson.fromJson(text(response), JsonObject.class).get("documentId").getAsString();
    }

    private JsonObject awaitStatus(final String documentId) throws Exception {
        JsonObject status = null;
        for (int attempt = 0; attempt < 150; attempt++) {
            Thread.sleep(200);
            status = gson.fromJson(text(send(authenticated("/api/documents/" + documentId + "/status").GET().build())),
                    JsonObject.class);
            final String value = status.get("status").getAsString();
            if ("COMPLETE".equals(value) || "FAILED".equals(value)) {
                return status;
            }
        }
        return status;
    }

    private static String rules(final String unlistedColumns) {
        return "{" + IDENTIFIERS + ",\"tabular\":{\"sheets\":[{"
                + (unlistedColumns == null ? "" : "\"unlistedColumns\":\"" + unlistedColumns + "\",")
                + "\"columns\":[{\"header\":\"SSN\",\"action\":\"redact\",\"strategies\":[{\"strategy\":\"MASK\"}]},"
                + "{\"header\":\"Account\",\"action\":\"ignore\"},"
                + "{\"header\":\"Notes\",\"action\":\"filter\",\"filters\":[\"emailAddress\"]}]}]}}";
    }

    private static String row(final String csv, final int index) {
        return csv.split("\n", -1)[index];
    }

    private static byte[] onePagePdf() throws Exception {
        try (org.apache.pdfbox.pdmodel.PDDocument document = new org.apache.pdfbox.pdmodel.PDDocument();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            document.addPage(new org.apache.pdfbox.pdmodel.PDPage());
            document.save(out);
            return out.toByteArray();
        }
    }

    @Test
    @DisplayName("A CSV document is redacted field by field and returned as text/csv with every row and column")
    void aCsvDocumentIsRedactedFieldByField() throws Exception {
        // Values in adjacent columns, and an SSN split across two columns, which is not one value.
        final String csv = "First,Second,Third\n123-45-6789,234-56-7891," + EMAIL + "\n123-45,6789,\"Doe, Jane\"\n";
        final HttpResponse<byte[]> response = redact("?p=no-rules&async=false", csv);
        assertEquals(200, response.statusCode(), text(response));
        assertTrue(response.headers().firstValue("Content-Type").orElse("").startsWith(CSV),
                response.headers().firstValue("Content-Type").orElse(""));

        final String out = text(response);
        assertEquals("First,Second,Third", row(out, 0));
        assertEquals("{{{REDACTED-ssn}}},{{{REDACTED-ssn}}},{{{REDACTED-email-address}}}", row(out, 1));
        assertEquals("123-45,6789,\"Doe, Jane\"", row(out, 2), "a value split across fields is not joined");
        assertEquals(csv.split("\n", -1).length, out.split("\n", -1).length, "every row is kept");
    }

    @Test
    @DisplayName("A queued CSV document completes and downloads as text/csv")
    void aQueuedCsvDocumentCompletes() throws Exception {
        final String documentId = accepted(redact("?p=no-rules", "Name,SSN\nJane,123-45-6789\n"));
        assertEquals("COMPLETE", awaitStatus(documentId).get("status").getAsString());
        final HttpResponse<byte[]> result = send(authenticated("/api/documents/" + documentId).GET().build());
        assertEquals(200, result.statusCode(), text(result));
        assertTrue(result.headers().firstValue("Content-Type").orElse("").startsWith(CSV));
        assertEquals("Name,SSN\nJane,{{{REDACTED-ssn}}}\n", text(result));
    }

    @Test
    @DisplayName("The policy's config.csv delimiter, quote, and encoding read and write the document")
    void configCsvSetsTheFormat() throws Exception {
        savePolicy("latin1", "{" + IDENTIFIERS
                + ",\"config\":{\"csv\":{\"delimiter\":\";\",\"quote\":\"'\",\"encoding\":\"ISO-8859-1\"}}}");
        final Charset latin1 = StandardCharsets.ISO_8859_1;
        final byte[] body = ("Name;Contact\n'Doé; Jane';'Email " + EMAIL + "'\n").getBytes(latin1);

        final HttpResponse<byte[]> response = redact("?p=latin1&async=false", CSV, CSV, body);
        assertEquals(200, response.statusCode(), text(response));
        assertEquals("Name;Contact\n'Doé; Jane';'Email {{{REDACTED-email-address}}}'\n", new String(response.body(), latin1));

        // Under the default UTF-8, the same bytes are refused rather than redacted garbled.
        final HttpResponse<byte[]> utf8 = redact("?p=no-rules&async=false", CSV, CSV, body);
        assertEquals(400, utf8.statusCode(), text(utf8));
        assertTrue(text(utf8).contains("config.csv encoding"), text(utf8));
    }

    @Test
    @DisplayName("Each column action and each unlistedColumns value changes the output as specified")
    void eachActionAndUnlistedColumnsValue() throws Exception {
        savePolicy("unlisted-identifiers", rules(null));
        savePolicy("unlisted-ignore", rules("ignore"));
        savePolicy("unlisted-redact", rules("redact"));

        final String identifiers = row(redacted("unlisted-identifiers", PATIENTS), 1);
        // redact masks the partial SSN, ignore keeps the account, filter finds only the email, and the unlisted Name
        // column is scanned with every filter.
        assertEquals("{{{REDACTED-email-address}}},******,4417,\"Email {{{REDACTED-email-address}}}, SSN 123-45-6789\"",
                identifiers);

        final String ignore = row(redacted("unlisted-ignore", PATIENTS), 1);
        assertTrue(ignore.startsWith(EMAIL + ",******,4417,"), ignore);

        final String redact = row(redacted("unlisted-redact", PATIENTS), 1);
        assertTrue(redact.startsWith("{{{REDACTED-full-column}}},******,4417,"), redact);

        // Header rows are never redacted under column rules.
        assertEquals("Name,SSN,Account,Notes", row(redacted("unlisted-redact", PATIENTS), 0));
    }

    @Test
    @DisplayName("A tabular entry that names a worksheet does not apply to a CSV document")
    void aNamedSheetEntryDoesNotApply() throws Exception {
        savePolicy("named-sheet", rules(null).replace("\"sheets\":[{", "\"sheets\":[{\"worksheet\":\"Patients\","));
        assertTrue(row(redacted("named-sheet", PATIENTS), 1).contains(",123-45,"));
    }

    @Test
    @DisplayName("A CSV sent as text/plain is redacted as text, and column rules do not apply")
    void csvSentAsTextHasNoColumnRules() throws Exception {
        savePolicy("text-rules", rules(null));
        final HttpResponse<byte[]> response = redact("?p=text-rules", "text/plain", "text/plain",
                PATIENTS.getBytes(StandardCharsets.UTF_8));
        assertEquals(200, response.statusCode(), text(response));
        assertTrue(text(response).contains(",123-45,4417,"), text(response));
    }

    @Test
    @DisplayName("A PDF, Office, or RTF document sent as text/csv is refused with 415, queued or not")
    void otherFormatsAreRefused() throws Exception {
        for (final byte[] body : new byte[][]{onePagePdf(), OfficeDocuments.docx("text"), RtfDocuments.rtf("text")}) {
            for (final String query : new String[]{"?p=no-rules&async=false", "?p=no-rules"}) {
                final HttpResponse<byte[]> response = redact(query, CSV, CSV, body);
                assertEquals(415, response.statusCode(), text(response));
                assertTrue(text(response).contains("text/csv"), text(response));
            }
        }
    }

    @Test
    @DisplayName("A CSV over a limit is refused with 413 naming it, and a queued one fails with that message")
    void aCsvOverALimitIsRefused() throws Exception {
        // One more field than csv.max.fields.per.row's default of 10000.
        final String wide = "a" + ",a".repeat(10_000) + "\n";
        final HttpResponse<byte[]> response = redact("?p=no-rules&async=false", wide);
        assertEquals(413, response.statusCode(), text(response));
        assertTrue(text(response).contains("more than 10000 fields"), text(response));

        final JsonObject status = awaitStatus(accepted(redact("?p=no-rules", wide)));
        assertEquals("FAILED", status.get("status").getAsString());
        assertTrue(status.get("error").getAsString().contains("more than 10000 fields"), status.toString());
    }

    @Test
    @DisplayName("sign=true is refused with 400, and an Accept other than text/csv or */* with 406")
    void signAndAcceptAreChecked() throws Exception {
        final byte[] csv = "Name\nJane\n".getBytes(StandardCharsets.UTF_8);
        assertEquals(400, redact("?p=no-rules&async=false&sign=true", CSV, CSV, csv).statusCode());
        assertEquals(406, redact("?p=no-rules&async=false", CSV, "application/pdf", csv).statusCode());
        assertEquals(200, redact("?p=no-rules&async=false", CSV, "*/*", csv).statusCode());
    }

    @Test
    @DisplayName("Redactions in a CSV document are recorded in the ledger at their offset within the field")
    void redactionsAreLedgered() throws Exception {
        final String context = "csv-" + UUID.randomUUID().toString().substring(0, 8);
        final HttpResponse<byte[]> created = send(authenticated("/api/contexts").header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"name\":\"" + context + "\",\"ledger\":true}")).build());
        assertTrue(created.statusCode() == 200 || created.statusCode() == 201, text(created));

        final HttpResponse<byte[]> response = redact("?p=no-rules&c=" + context + "&async=false&filename=a.csv",
                "Name,Notes\nJane,\"SSN 123-45-6789\"\n");
        assertEquals(200, response.statusCode(), text(response));

        final String documentId = response.headers().firstValue("X-Document-Id").orElseThrow();
        final HttpResponse<byte[]> ledger = send(authenticated("/api/ledger/" + documentId).GET().build());
        assertEquals(200, ledger.statusCode(), text(ledger));
        final JsonObject chain = gson.fromJson(text(ledger), JsonObject.class);
        assertTrue(chain.get("hashChainValid").getAsBoolean(), text(ledger));
        assertTrue(text(ledger).contains("\"type\":\"ssn\""), text(ledger));
        // "SSN " precedes the value in its field; the quote is not counted.
        assertTrue(text(ledger).contains("\"type\":\"ssn\",\"replacement\":\"{{{REDACTED-ssn}}}\",\"startPosition\":4"), text(ledger));
    }

    @Test
    @DisplayName("Without column rules the first row is scanned like any other")
    void theFirstRowIsScannedWithoutColumnRules() throws Exception {
        assertEquals("{{{REDACTED-email-address}}},Name\nJane,Doe\n", redacted("no-rules", EMAIL + ",Name\nJane,Doe\n"));
    }

    @Test
    @DisplayName("The charset of the Content-Type is not used: config.csv encoding decides")
    void theContentTypeCharsetIsNotUsed() throws Exception {
        final byte[] latin1 = "Name\nDoé\n".getBytes(StandardCharsets.ISO_8859_1);
        final HttpResponse<byte[]> response = redact("?p=no-rules&async=false", CSV + "; charset=ISO-8859-1", CSV, latin1);
        assertEquals(400, response.statusCode(), text(response));
        assertTrue(text(response).contains("not valid UTF-8"), text(response));
    }

}
