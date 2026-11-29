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

import ai.philterd.philter.data.services.ApiKeyDataService;
import ai.philterd.philter.data.services.ContextDataService;
import ai.philterd.philter.data.services.PolicyDataService;
import ai.philterd.philter.data.services.UserService;
import ai.philterd.philter.model.ApiKeyScope;
import ai.philterd.philter.testutil.EmailMessages;
import ai.philterd.philter.testutil.InMemoryTestConfiguration;
import ai.philterd.philter.testutil.LogCapture;
import ai.philterd.philter.testutil.OfficeDocuments;
import ai.philterd.philter.testutil.RtfDocuments;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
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
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A document's redacted text, as JSON segments, in place of the redacted document (Accept: application/json). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.main.allow-bean-definition-overriding=true"})
class TextOutputApiIT {

    @TestConfiguration
    static class Config extends InMemoryTestConfiguration {
    }

    private static final String JSON = "application/json";
    private static final String PDF = "application/pdf";
    private static final String DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
    private static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private static final String RTF = "application/rtf";
    private static final String EML = "message/rfc822";
    private static final String MSG = "application/vnd.ms-outlook";
    private static final String CSV = "text/csv";

    // Invented values.
    private static final String SSN = "123-45-6789";
    private static final String EMAIL = "avery.quill@example.com";
    private static final String TEXT = "The patient's SSN is " + SSN + ".";
    private static final String MIXED = "Write to " + EMAIL + " about SSN " + SSN + ".";

    private static final String SSN_POLICY = "{\"identifiers\":{\"ssn\":{}}}";
    private static final String EMAIL_POLICY = "{\"identifiers\":{\"emailAddress\":{}}}";

    @Autowired private Environment environment;
    @Autowired private UserService userService;
    @Autowired private ApiKeyDataService apiKeyDataService;
    @Autowired private PolicyDataService policyDataService;
    @Autowired private ContextDataService contextDataService;

    private final Gson gson = new Gson();
    private HttpClient httpClient;
    private String baseUrl;
    private String apiKey;
    private String adminKey;

    @BeforeEach
    void setUp() throws Exception {
        httpClient = HttpClient.newHttpClient();
        baseUrl = "http://localhost:" + environment.getRequiredProperty("local.server.port", Integer.class);
        apiKey = keyFor("user");
        adminKey = keyFor("admin");
        savePolicy("ssn-only", SSN_POLICY);
        savePolicy("email-only", EMAIL_POLICY);
        // Redacts email only, so the SSN is left for the broad leftover check to find.
        savePolicy("email-checked", "{\"identifiers\":{\"emailAddress\":{}},"
                + "\"config\":{\"review\":{\"leftoverCheck\":{\"mode\":\"always\"}}}}");
        // Keeps the document properties, which the default clears, so the metadata segment has text.
        savePolicy("ssn-keep-properties", "{\"identifiers\":{\"ssn\":{}},\"config\":{\"word\":{\"removeDocumentProperties\":false}}}");
        savePolicy("ssn-sampled", "{\"identifiers\":{\"ssn\":{}},\"config\":{\"review\":{\"samplingRate\":1.0}}}");
    }

    @AfterEach
    void tearDown() {
        httpClient.close();
    }

    private String keyFor(final String role) {
        final String username = "text-output-" + UUID.randomUUID() + "@example.com";
        assertTrue(userService.createUser("req", username, role, policyDataService, contextDataService, "test").isSuccessful());
        return apiKeyDataService.createApiKey("req", userService.findByUsername(username).getId(), "test",
                ApiKeyScope.all()).getMessage();
    }

    private HttpRequest.Builder authenticated(final String key, final String path) {
        return HttpRequest.newBuilder(URI.create(baseUrl + path)).header("Authorization", "Bearer " + key);
    }

    private HttpResponse<String> send(final HttpRequest request) throws Exception {
        return httpClient.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private void savePolicy(final String name, final String json) throws Exception {
        final HttpResponse<String> saved = send(authenticated(apiKey, "/api/policies?name=" + name)
                .header("Content-Type", JSON).POST(HttpRequest.BodyPublishers.ofString(json)).build());
        assertEquals(201, saved.statusCode(), saved.body());
    }

    /** POSTs to /api/filter, with no Accept header when accept is null. */
    private HttpResponse<String> redact(final String query, final String contentType, final String accept,
                                        final byte[] body) throws Exception {
        final HttpRequest.Builder request = authenticated(apiKey, "/api/filter" + query).header("Content-Type", contentType);
        if (accept != null) {
            request.header("Accept", accept);
        }
        return send(request.POST(HttpRequest.BodyPublishers.ofByteArray(body)).build());
    }

    private static byte[] pdf(final String... pages) throws Exception {
        try (PDDocument document = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (final String text : pages) {
                final PDPage page = new PDPage();
                document.addPage(page);
                try (PDPageContentStream content = new PDPageContentStream(document, page)) {
                    content.beginText();
                    content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                    content.newLineAtOffset(72, 720);
                    content.showText(text);
                    content.endText();
                }
            }
            document.save(out);
            return out.toByteArray();
        }
    }

    /** One document of each type text output accepts, by Content-Type, each holding {@code text}. */
    private static Map<String, byte[]> documents(final String text) throws Exception {
        final Map<String, byte[]> documents = new LinkedHashMap<>();
        documents.put(PDF, pdf(text));
        documents.put(DOCX, OfficeDocuments.docx(text));
        // Excel text lists each data row under the header row.
        documents.put(XLSX, OfficeDocuments.xlsxTable("Sheet1", new String[][]{{"Notes"}, {text}}));
        documents.put(RTF, RtfDocuments.rtf(text));
        documents.put(EML, EmailMessages.eml("Hello", text));
        documents.put(MSG, EmailMessages.msg("Hello", text));
        documents.put(CSV, ("Notes\n\"" + text + "\"\n").getBytes(StandardCharsets.UTF_8));
        return documents;
    }

    private JsonArray segments(final HttpResponse<String> response) {
        assertEquals(200, response.statusCode(), response.body());
        assertTrue(response.headers().firstValue("Content-Type").orElse("").startsWith(JSON), response.headers().toString());
        final JsonArray segments = gson.fromJson(response.body(), JsonObject.class).getAsJsonArray("segments");
        assertNotNull(segments, response.body());
        assertFalse(segments.isEmpty(), response.body());
        return segments;
    }

    private static List<String> labels(final JsonArray segments) {
        final List<String> labels = new ArrayList<>();
        segments.forEach(segment -> labels.add(segment.getAsJsonObject().get("label").getAsString()));
        return labels;
    }

    /** The text of the segment with the label. */
    private static String text(final JsonArray segments, final String label) {
        for (final JsonElement segment : segments) {
            if (segment.getAsJsonObject().get("label").getAsString().equals(label)) {
                return segment.getAsJsonObject().get("text").getAsString();
            }
        }
        throw new AssertionError("No segment " + label + " in " + segments);
    }

    private String await(final String documentId) throws Exception {
        String status = null;
        for (int attempt = 0; attempt < 150 && !"COMPLETE".equals(status) && !"FAILED".equals(status); attempt++) {
            Thread.sleep(200);
            status = gson.fromJson(send(authenticated(apiKey, "/api/documents/" + documentId + "/status").GET().build()).body(),
                    JsonObject.class).get("status").getAsString();
        }
        return status;
    }

    private HttpResponse<String> queuedDownload(final HttpResponse<String> accepted) throws Exception {
        assertEquals(202, accepted.statusCode(), accepted.body());
        final String documentId = gson.fromJson(accepted.body(), JsonObject.class).get("documentId").getAsString();
        assertEquals("COMPLETE", await(documentId));
        return send(authenticated(apiKey, "/api/documents/" + documentId).GET().build());
    }

    @Test
    @DisplayName("Each document type, with Accept: application/json, returns its redacted text as segments with label, status, and text")
    void eachTypeReturnsSegments() throws Exception {
        for (final Map.Entry<String, byte[]> document : documents(TEXT).entrySet()) {
            final HttpResponse<String> response = redact("?p=ssn-only&async=false", document.getKey(), JSON, document.getValue());
            final JsonArray segments = segments(response);
            for (final JsonElement element : segments) {
                final JsonObject segment = element.getAsJsonObject();
                assertEquals(java.util.Set.of("label", "status", "text"), segment.keySet(), document.getKey() + ": " + segment);
                assertTrue(List.of("text", "noText", "notScanned").contains(segment.get("status").getAsString()), segment.toString());
            }
            assertTrue(response.body().contains("{{{REDACTED-ssn}}}"), document.getKey() + ": " + response.body());
            assertFalse(response.body().contains(SSN), document.getKey() + ": " + response.body());
            assertFalse(gson.fromJson(response.body(), JsonObject.class).has("spans"), response.body());
            assertEquals("ssn-only", response.headers().firstValue("X-Philter-Policy-Name").orElse(null), document.getKey());
            assertTrue(response.headers().firstValue("X-Philter-Policy-Version").isPresent(), document.getKey());
            assertTrue(response.headers().firstValue("X-Document-Id").isPresent(), document.getKey());
        }
    }

    @Test
    @DisplayName("Without Accept: application/json, including Accept: */* and no Accept, the response is the redacted document")
    void otherAcceptGetsTheDocument() throws Exception {
        for (final Map.Entry<String, byte[]> document : documents(TEXT).entrySet()) {
            for (final String accept : new String[]{"*/*", null}) {
                final HttpResponse<String> response = redact("?p=ssn-only&async=false", document.getKey(), accept,
                        document.getValue());
                assertEquals(200, response.statusCode(), document.getKey() + " " + accept + ": " + response.body());
                assertFalse(response.headers().firstValue("Content-Type").orElse("").startsWith(JSON),
                        document.getKey() + " " + accept);
            }
        }
    }

    @Test
    @DisplayName("metadata=true adds the metadata segment, which is absent by default, and is refused on a document request")
    void metadataSegment() throws Exception {
        final byte[] document = OfficeDocuments.docxWithEverySetting(SSN, "Avery Example");
        assertFalse(labels(segments(redact("?p=ssn-keep-properties&async=false", DOCX, JSON, document))).contains("metadata"));
        final JsonArray segments = segments(redact("?p=ssn-keep-properties&async=false&metadata=true", DOCX, JSON, document));
        assertTrue(labels(segments).contains("metadata"), segments.toString());
        assertTrue(text(segments, "metadata").contains("Quarterly notes"), segments.toString());

        final HttpResponse<String> asDocument = redact("?p=ssn-only&async=false&metadata=true", DOCX, DOCX, document);
        assertEquals(400, asDocument.statusCode(), asDocument.body());
        assertTrue(asDocument.body().contains("metadata applies only to text output"), asDocument.body());
    }

    @Test
    @DisplayName("The leftover check scans the returned text and reports each finding's segment, in the header and the JSON")
    void leftoverCheck() throws Exception {
        final HttpResponse<String> response = redact("?p=email-checked&async=false", DOCX, JSON, OfficeDocuments.docx(MIXED));
        final JsonArray segments = segments(response);
        assertEquals("1", response.headers().firstValue("X-Philter-Leftovers").orElse(null), response.headers().toString());
        final JsonObject check = gson.fromJson(response.body(), JsonObject.class).getAsJsonObject("leftoverCheck");
        assertNotNull(check, response.body());
        assertTrue(check.get("performed").getAsBoolean());
        final JsonObject finding = check.getAsJsonArray("findings").get(0).getAsJsonObject();
        assertEquals("SSN", finding.get("filterType").getAsString());
        final String segment = finding.get("segment").getAsString();
        assertTrue(labels(segments).contains(segment), segment + " in " + labels(segments));
        assertEquals(SSN, text(segments, segment).substring(finding.get("characterStart").getAsInt(),
                finding.get("characterEnd").getAsInt()));
        assertFalse(check.toString().contains(SSN), "a finding never holds its text: " + check);
    }

    @Test
    @DisplayName("Page policies, the context, review sampling, and the policy headers work with text output")
    void pagePoliciesContextAndReview() throws Exception {
        final String context = "text-" + UUID.randomUUID().toString().substring(0, 8);
        final HttpResponse<String> created = send(authenticated(apiKey, "/api/contexts").header("Content-Type", JSON)
                .POST(HttpRequest.BodyPublishers.ofString("{\"name\":\"" + context + "\",\"ledger\":true}")).build());
        assertTrue(created.statusCode() == 200 || created.statusCode() == 201, created.body());

        final String pagePolicy = "&page_policy=" + URLEncoder.encode("2:email-only", StandardCharsets.UTF_8);
        final HttpResponse<String> response = redact("?p=ssn-sampled&async=false&c=" + context + pagePolicy, PDF, JSON,
                pdf(MIXED, MIXED));
        final JsonArray segments = segments(response);
        assertEquals(List.of("page 1", "page 2"), labels(segments));
        // Page 1 under ssn-sampled, page 2 under email-only.
        assertTrue(text(segments, "page 1").contains("{{{REDACTED-ssn}}}") && text(segments, "page 1").contains(EMAIL),
                segments.toString());
        assertTrue(text(segments, "page 2").contains("{{{REDACTED-email-address}}}") && text(segments, "page 2").contains(SSN),
                segments.toString());
        assertTrue(response.headers().firstValue("X-Philter-Page-Policies").orElse("").contains("email-only"),
                response.headers().toString());
        assertEquals("sampled", response.headers().firstValue("X-Philter-Review").orElse(null));
        assertEquals("ssn-sampled", response.headers().firstValue("X-Philter-Policy-Name").orElse(null));

        final String documentId = response.headers().firstValue("X-Document-Id").orElseThrow();
        final HttpResponse<String> ledger = send(authenticated(apiKey, "/api/ledger/" + documentId).GET().build());
        assertEquals(200, ledger.statusCode(), ledger.body());
        assertTrue(ledger.body().contains("\"type\":\"ssn\"") && ledger.body().contains("\"type\":\"email-address\""),
                ledger.body());
    }

    @Test
    @DisplayName("A queued document requested as text downloads as the JSON, with metadata when it was requested")
    void queuedDocumentsDownloadAsJson() throws Exception {
        for (final Map.Entry<String, byte[]> document : documents(TEXT).entrySet()) {
            final HttpResponse<String> download = queuedDownload(redact("?p=ssn-only", document.getKey(), JSON,
                    document.getValue()));
            segments(download);
            assertTrue(download.body().contains("{{{REDACTED-ssn}}}"), document.getKey() + ": " + download.body());
            assertFalse(download.body().contains(SSN), document.getKey() + ": " + download.body());
        }
        final byte[] withProperties = OfficeDocuments.docxWithEverySetting(SSN, "Avery Example");
        assertTrue(labels(segments(queuedDownload(redact("?p=ssn-only&metadata=true", DOCX, JSON, withProperties))))
                .contains("metadata"));
        assertFalse(labels(segments(queuedDownload(redact("?p=ssn-only", DOCX, JSON, withProperties)))).contains("metadata"));
    }

    @Test
    @DisplayName("No unredacted value reaches the response, its headers, the log, or the audit record, sync or queued")
    void noUnredactedText() throws Exception {
        final List<HttpResponse<String>> responses = new ArrayList<>();
        try (LogCapture logs = new LogCapture()) {
            for (final Map.Entry<String, byte[]> document : documents(TEXT).entrySet()) {
                responses.add(redact("?p=ssn-only&async=false&metadata=true", document.getKey(), JSON, document.getValue()));
                responses.add(queuedDownload(redact("?p=ssn-only&metadata=true", document.getKey(), JSON, document.getValue())));
            }
            assertFalse(logs.contains(SSN), "a log line holds the unredacted value");
        }
        for (final HttpResponse<String> response : responses) {
            assertEquals(200, response.statusCode(), response.body());
            assertFalse(response.body().contains(SSN), response.body());
            response.headers().map().forEach((name, values) ->
                    values.forEach(value -> assertFalse(value.contains(SSN), name + ": " + value)));
        }
        final HttpResponse<String> audit = send(authenticated(adminKey, "/api/audit?limit=1000").GET().build());
        assertEquals(200, audit.statusCode(), audit.body());
        assertFalse(audit.body().contains(SSN), "an audit record holds the unredacted value");
    }

    @Test
    @DisplayName("sign=true is refused with 400, page_policy on a type other than PDF with 400, and text/plain with Accept: application/json with 406")
    void refusals() throws Exception {
        assertEquals(400, redact("?p=ssn-only&async=false&sign=true", DOCX, JSON, OfficeDocuments.docx(TEXT)).statusCode());
        assertEquals(400, redact("?p=ssn-only&async=false&page_policy=1:ssn-only", DOCX, JSON, OfficeDocuments.docx(TEXT))
                .statusCode());
        assertEquals(406, redact("?p=ssn-only", "text/plain", JSON, TEXT.getBytes(StandardCharsets.UTF_8)).statusCode());
    }

}
