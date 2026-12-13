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

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A policy's column rules (tabular) applied to Excel workbooks through /api/filter. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.main.allow-bean-definition-overriding=true"})
class ExcelColumnRulesApiIT {

    @TestConfiguration
    static class Config extends InMemoryTestConfiguration {
    }

    private static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    private static final String[][] PATIENTS = {
            {"Name", "SSN", "Account ID", "Notes"},
            {"Jane", "123-45-6789", "4417", "Email jane.doe@example.com, SSN 123-45-6789"},
            {"John", "123-45", "4418", "none"}};

    private static final String IDENTIFIERS = "\"identifiers\":{\"emailAddress\":{},\"ssn\":{}}";

    /** No column rules: every cell is scanned with every filter. */
    private static final String NO_RULES = "{" + IDENTIFIERS + "}";

    /** The SSN column is masked whatever it holds, Account ID is kept, and Notes is scanned only for email. */
    private static final String RULES = "{" + IDENTIFIERS + ",\"tabular\":{\"sheets\":[{\"worksheet\":\"Patients\","
            + "\"columns\":[{\"header\":\"SSN\",\"action\":\"redact\",\"strategies\":[{\"strategy\":\"MASK\"}]},"
            + "{\"header\":\"Account ID\",\"action\":\"ignore\"},"
            + "{\"header\":\"Notes\",\"action\":\"filter\",\"filters\":[\"emailAddress\"]}]}]}}";

    /** A redact rule for a header the workbook does not have, with the other columns kept: nothing is redacted. */
    private static final String UNMATCHED_RULE = "{" + IDENTIFIERS + ",\"tabular\":{\"sheets\":[{\"worksheet\":\"Patients\","
            + "\"unlistedColumns\":\"ignore\","
            + "\"columns\":[{\"header\":\"Social Security\",\"action\":\"redact\",\"strategies\":[{\"strategy\":\"MASK\"}]}]}]}}";

    /** As UNMATCHED_RULE, with every request selected for review. */
    private static final String UNMATCHED_RULE_SAMPLED = UNMATCHED_RULE.substring(0, UNMATCHED_RULE.length() - 1)
            + ",\"config\":{\"review\":{\"samplingRate\":1.0}}}";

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
    void setUp() {
        httpClient = HttpClient.newHttpClient();
        baseUrl = "http://localhost:" + environment.getRequiredProperty("local.server.port", Integer.class);
        AdminAccessConfig.setOverrideForTesting(true);
        final String username = "columns-" + UUID.randomUUID() + "@example.com";
        assertTrue(userService.createUser("req", username, "admin", policyDataService, contextDataService, "test").isSuccessful());
        apiKey = apiKeyDataService.createApiKey("req", userService.findByUsername(username).getId(), "test",
                ApiKeyScope.all()).getMessage();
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

    private HttpResponse<byte[]> savePolicy(final String name, final String json) throws Exception {
        return send(authenticated("/api/policies?name=" + name).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json)).build());
    }

    private HttpResponse<byte[]> redact(final String query, final byte[] workbook) throws Exception {
        return send(authenticated("/api/filter" + query).header("Content-Type", XLSX).header("Accept", XLSX)
                .POST(HttpRequest.BodyPublishers.ofByteArray(workbook)).build());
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

    private static byte[] workbook(final String sheetName, final String[][] rows) {
        return OfficeDocuments.xlsxTable(sheetName, rows);
    }

    private static List<List<String>> cells(final byte[] workbook) {
        return OfficeDocuments.cells(workbook);
    }

    @Test
    @DisplayName("Two policies with different column rules give different output from the same workbook")
    void differentColumnRulesGiveDifferentOutput() throws Exception {
        assertEquals(201, savePolicy("no-rules", NO_RULES).statusCode());
        assertEquals(201, savePolicy("rules", RULES).statusCode());
        final byte[] workbook = workbook("Patients", PATIENTS);

        final HttpResponse<byte[]> plain = redact("?p=no-rules&async=false", workbook);
        assertEquals(200, plain.statusCode(), text(plain));
        final List<List<String>> without = cells(plain.body());

        final HttpResponse<byte[]> ruled = redact("?p=rules&async=false", workbook);
        assertEquals(200, ruled.statusCode(), text(ruled));
        final List<List<String>> with = cells(ruled.body());

        // Without rules the partial SSN is not detected; the redact rule replaces it with the rest of the column.
        assertEquals("123-45", without.get(2).get(1));
        assertEquals("******", with.get(2).get(1));
        assertEquals("***********", with.get(1).get(1));
        // The header row and the ignored column are kept.
        assertEquals(List.of(PATIENTS[0]), List.of(with.get(0).toArray(new String[0])));
        assertEquals("4417", with.get(1).get(2));
        // Notes is scanned only for email, so its SSN is kept there and redacted without rules.
        assertTrue(with.get(1).get(3).contains("123-45-6789"), with.get(1).get(3));
        assertTrue(!with.get(1).get(3).contains("jane.doe@example.com"), with.get(1).get(3));
        assertTrue(!without.get(1).get(3).contains("123-45-6789"), without.get(1).get(3));
        assertNotEquals(without, with);
    }

    @Test
    @DisplayName("A worksheet with no sheet entry is redacted without column rules")
    void aSheetWithoutAnEntryHasNoRules() throws Exception {
        assertEquals(201, savePolicy("rules-other-sheet", RULES).statusCode());
        final HttpResponse<byte[]> response = redact("?p=rules-other-sheet&async=false", workbook("Other", PATIENTS));
        assertEquals(200, response.statusCode(), text(response));
        assertEquals("123-45", cells(response.body()).get(2).get(1));
    }

    @Test
    @DisplayName("A queued workbook is redacted with the column rules of the policy version pinned when it was accepted")
    void aQueuedWorkbookUsesThePinnedColumnRules() throws Exception {
        assertEquals(201, savePolicy("pinned-columns", RULES).statusCode());
        final byte[] workbook = workbook("Patients", PATIENTS);
        final HttpResponse<byte[]> accepted = redact("?p=pinned-columns", workbook);
        assertEquals(202, accepted.statusCode(), text(accepted));
        final String documentId = gson.fromJson(text(accepted), JsonObject.class).get("documentId").getAsString();

        // The worker polls every 5 seconds, so this lands before the job is claimed.
        final HttpResponse<byte[]> edited = send(authenticated("/api/policies/pinned-columns")
                .header("Content-Type", "application/json").PUT(HttpRequest.BodyPublishers.ofString(NO_RULES)).build());
        assertEquals(200, edited.statusCode(), text(edited));

        assertEquals("COMPLETE", awaitStatus(documentId).get("status").getAsString());
        final HttpResponse<byte[]> result = send(authenticated("/api/documents/" + documentId).GET().build());
        assertEquals("******", cells(result.body()).get(2).get(1), "the pinned version masks the SSN column");

        final HttpResponse<byte[]> now = redact("?p=pinned-columns&async=false", workbook);
        assertEquals("123-45", cells(now.body()).get(2).get(1), "the edited version has no column rules");
    }

    @Test
    @DisplayName("A policy with column rules is accepted, and one with an invalid rule is refused with 400 and Phileas's reason")
    void columnRulesAreValidatedWhenSaved() throws Exception {
        assertEquals(201, savePolicy("valid-rules", RULES).statusCode());
        final HttpResponse<byte[]> invalid = savePolicy("invalid-rules", "{" + IDENTIFIERS
                + ",\"tabular\":{\"sheets\":[{\"columns\":[{\"header\":\"SSN\",\"action\":\"bogus\"}]}]}}");
        assertEquals(400, invalid.statusCode(), text(invalid));
        assertTrue(text(invalid).contains("tabular column action must be one of redact, ignore, and filter"), text(invalid));
    }

    @Test
    @DisplayName("A column rule that matches no column is reported with X-Philter-Warnings and flags the workbook for review")
    void anUnmatchedRuleIsReportedAsAWarning() throws Exception {
        assertEquals(201, savePolicy("unmatched-rule", UNMATCHED_RULE).statusCode());
        final HttpResponse<byte[]> response = redact("?p=unmatched-rule&async=false", workbook("Patients", PATIENTS));
        assertEquals(200, response.statusCode(), text(response));

        // The rule did nothing, so the SSN column is returned unchanged.
        assertEquals("123-45-6789", cells(response.body()).get(1).get(1));
        assertEquals("1", response.headers().firstValue("X-Philter-Warnings").orElse(null));
        assertEquals("warnings", response.headers().firstValue("X-Philter-Review").orElse(null));
    }

    @Test
    @DisplayName("A workbook whose column rules all match a column has no X-Philter-Warnings and no warnings review reason")
    void matchedRulesHaveNoWarnings() throws Exception {
        assertEquals(201, savePolicy("matched-rules", RULES).statusCode());
        final HttpResponse<byte[]> response = redact("?p=matched-rules&async=false", workbook("Patients", PATIENTS));
        assertEquals(200, response.statusCode(), text(response));
        assertTrue(response.headers().firstValue("X-Philter-Warnings").isEmpty());
        assertTrue(response.headers().firstValue("X-Philter-Review").isEmpty());
    }

    @Test
    @DisplayName("X-Philter-Review lists warnings after sampled when both apply")
    void warningsAreListedWithSampled() throws Exception {
        assertEquals(201, savePolicy("unmatched-sampled", UNMATCHED_RULE_SAMPLED).statusCode());
        final HttpResponse<byte[]> response = redact("?p=unmatched-sampled&async=false", workbook("Patients", PATIENTS));
        assertEquals(200, response.statusCode(), text(response));
        assertEquals("sampled, warnings", response.headers().firstValue("X-Philter-Review").orElse(null));
    }

    @Test
    @DisplayName("A queued workbook's status and download report its warnings")
    void aQueuedWorkbookReportsItsWarnings() throws Exception {
        assertEquals(201, savePolicy("unmatched-queued", UNMATCHED_RULE).statusCode());
        final HttpResponse<byte[]> accepted = redact("?p=unmatched-queued", workbook("Patients", PATIENTS));
        assertEquals(202, accepted.statusCode(), text(accepted));
        assertTrue(accepted.headers().firstValue("X-Philter-Warnings").isEmpty(), "known only once the redaction ran");
        final String documentId = gson.fromJson(text(accepted), JsonObject.class).get("documentId").getAsString();
        assertEquals("COMPLETE", awaitStatus(documentId).get("status").getAsString());

        for (final String path : List.of("/api/documents/" + documentId + "/status", "/api/documents/" + documentId)) {
            final HttpResponse<byte[]> response = send(authenticated(path).GET().build());
            assertEquals(200, response.statusCode(), path);
            assertEquals("1", response.headers().firstValue("X-Philter-Warnings").orElse(null), path);
            assertEquals("warnings", response.headers().firstValue("X-Philter-Review").orElse(null), path);
        }
    }

    @Test
    @DisplayName("Text output has the warnings' count as warningCount, synchronously and in a queued document's download")
    void textOutputHasTheWarningCount() throws Exception {
        assertEquals(201, savePolicy("unmatched-text", UNMATCHED_RULE).statusCode());
        final HttpResponse<byte[]> response = redactToText("?p=unmatched-text&async=false", workbook("Patients", PATIENTS));
        assertEquals(200, response.statusCode(), text(response));
        assertEquals(1, gson.fromJson(text(response), JsonObject.class).get("warningCount").getAsInt(), text(response));
        assertEquals("1", response.headers().firstValue("X-Philter-Warnings").orElse(null));

        final HttpResponse<byte[]> accepted = redactToText("?p=unmatched-text", workbook("Patients", PATIENTS));
        assertEquals(202, accepted.statusCode(), text(accepted));
        final String documentId = gson.fromJson(text(accepted), JsonObject.class).get("documentId").getAsString();
        assertEquals("COMPLETE", awaitStatus(documentId).get("status").getAsString());
        final HttpResponse<byte[]> download = send(authenticated("/api/documents/" + documentId).GET().build());
        assertEquals(200, download.statusCode(), text(download));
        assertEquals(1, gson.fromJson(text(download), JsonObject.class).get("warningCount").getAsInt(), text(download));
    }

    @Test
    @DisplayName("Text output has no warningCount when every column rule matches a column")
    void textOutputWithoutWarningsHasNoWarningCount() throws Exception {
        assertEquals(201, savePolicy("matched-text", RULES).statusCode());
        final HttpResponse<byte[]> response = redactToText("?p=matched-text&async=false", workbook("Patients", PATIENTS));
        assertEquals(200, response.statusCode(), text(response));
        final JsonObject json = gson.fromJson(text(response), JsonObject.class);
        assertTrue(json.has("segments"), text(response));
        assertFalse(json.has("warningCount"), text(response));
    }

    private HttpResponse<byte[]> redactToText(final String query, final byte[] workbook) throws Exception {
        return send(authenticated("/api/filter" + query).header("Content-Type", XLSX).header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(workbook)).build());
    }

}
