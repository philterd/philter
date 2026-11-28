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

import ai.philterd.philter.data.entities.PolicyEntity;
import ai.philterd.philter.data.services.ApiKeyDataService;
import ai.philterd.philter.data.services.ContextDataService;
import ai.philterd.philter.data.services.Listings;
import ai.philterd.philter.data.services.PendingDocumentDataService;
import ai.philterd.philter.data.services.PolicyDataService;
import ai.philterd.philter.data.services.PolicyVersionDataService;
import ai.philterd.philter.data.services.UserService;
import ai.philterd.philter.model.ApiKeyScope;
import ai.philterd.philter.model.ServiceResponse;
import ai.philterd.philter.testutil.EmailMessages;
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

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Date;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A policy Phileas refuses to load is refused with 400 and Phileas's reason when it is saved, replaced, copied, or
 * rolled back to, and when a stored one is used for redaction, rather than being saved and failing every redaction
 * with 500. These reach storage only through the API, so they run against every storage implementation.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.main.allow-bean-definition-overriding=true"})
class PolicyLoadRefusalApiIT {

    /** Nested, not imported, so its beans override the application's. See ApiFilterChainIT. */
    @TestConfiguration
    static class Config extends InMemoryTestConfiguration {
    }

    private static final String VALID = "{\"identifiers\":{\"ssn\":{\"ssnFilterStrategies\":[{\"strategy\":\"REDACT\"}]}}}";

    /** Each policy Phileas refuses, with the start of Phileas's reason. */
    private static final Map<String, String[]> REFUSED = Map.ofEntries(
            Map.entry("sensitivity", new String[]{"{\"identifiers\":{\"city\":{\"fuzzy\":true,\"sensitivity\":\"meduim\"}}}",
                    "The sensitivity 'meduim' of the city filter is not valid."}),
            Map.entry("state-abbreviation", new String[]{"{\"identifiers\":{\"stateAbbreviation\":{}}}",
                    "The stateAbbreviation filter has been removed"}),
            Map.entry("malformed", new String[]{"{\"identifiers\":{\"ssn\":{\"ssnFilterStrategies\":[{\"condition\":\"token == SECRET9\",\"strategy\":\"REDACT\"}]}}}",
                    "Strategy 1 of the ssn filter has a condition that is not valid"}),
            Map.entry("unsupported", new String[]{"{\"identifiers\":{\"ssn\":{\"ssnFilterStrategies\":[{\"condition\":"
                    + "\"token == \\\"SECRET9\\\" and context startswith \\\"x\\\"\",\"strategy\":\"REDACT\"}]}}}",
                    "Strategy 1 of the ssn filter has a condition that is not supported: context supports == and !=, not startswith."}),
            Map.entry("regex", new String[]{"{\"identifiers\":{\"identifiers\":[{\"pattern\":\"([a-z\",\"identifierFilterStrategies\":[{\"strategy\":\"REDACT\"}]}]}}",
                    "The identifier 'custom-identifier' pattern is not a valid regular expression"}),
            // A policy cannot direct Philter's requests or credentials to a service the deployment does not allow.
            Map.entry("pheye-endpoint", new String[]{"{\"identifiers\":{\"pheyes\":[{\"phEyeConfiguration\":{\"endpoint\":\"http://127.0.0.1:9\"}}]}}",
                    "The PhEye endpoint is not one this deployment allows."}),
            Map.entry("pheye-token", new String[]{"{\"identifiers\":{\"pheyes\":[{\"phEyeConfiguration\":{\"bearerToken\":\"SECRET9\"}}]}}",
                    "A policy cannot set a PhEye bearerToken."}),
            Map.entry("generator", new String[]{"{\"generators\":{\"names\":{\"type\":\"OLLAMA\",\"endpoint\":\"http://127.0.0.1:9\",\"model\":\"m\"}},"
                    + "\"identifiers\":{\"ssn\":{}}}",
                    "The endpoint of generator 'names' is not one this deployment allows."}),
            // With POLICY_FILES_DIRECTORIES unset, as here, a policy may name no file.
            Map.entry("dictionary-file", new String[]{"{\"identifiers\":{\"dictionaries\":[{\"files\":[\"/etc/hosts\"]}]}}",
                    "named by identifiers.dictionaries[0].files cannot be read"}),
            Map.entry("mapping-file", new String[]{"{\"identifiers\":{\"ssn\":{\"ssnFilterStrategies\":[{\"strategy\":\"MAP_REPLACE\","
                    + "\"mappingFiles\":[\"/etc/hosts\"]}]}}}",
                    "named by identifiers.ssn.ssnFilterStrategies[0].mappingFiles cannot be read"}),
            // With POLICY_ALLOWED_ENV_KEYS unset, as here, a policy may name no environment variable. The message names
            // the variable but never its value.
            Map.entry("crypto-env", new String[]{"{\"crypto\":{\"key\":\"env:PATH\",\"iv\":\"env:PATH\"},"
                    + "\"identifiers\":{\"ssn\":{\"ssnFilterStrategies\":[{\"strategy\":\"CRYPTO_REPLACE\"}]}}}",
                    "The crypto key names the environment variable PATH, which a policy may not use here."}),
            Map.entry("fpe-env", new String[]{"{\"fpe\":{\"key\":\"env:HOME\",\"tweak\":\"env:HOME\"},"
                    + "\"identifiers\":{\"ssn\":{\"ssnFilterStrategies\":[{\"strategy\":\"FPE_ENCRYPT_REPLACE\"}]}}}",
                    "The fpe key names the environment variable HOME, which a policy may not use here."}));

    /** A strategy whose condition value must never be repeated in a response. */
    private static final String CONDITIONED_SSN = "\"ssn\":{\"ssnFilterStrategies\":[{\"condition\":\"token == \\\"SECRET9\\\"\","
            + "\"strategy\":\"REDACT\"}]}";

    /**
     * A policy Phileas cannot read, with a value refused in each config block it reads strictly, and Phileas's
     * reason. An earlier Philter, on a Phileas without these blocks, saved such a policy unchecked.
     */
    private static final Map<String, String[]> UNREADABLE = Map.of(
            "word", new String[]{"{\"identifiers\":{" + CONDITIONED_SSN + "},\"config\":{\"word\":{\"comments\":\"keep\"}}}",
                    "The word comments \"keep\" is not valid."},
            "excel", new String[]{"{\"identifiers\":{" + CONDITIONED_SSN + "},\"config\":{\"excel\":{\"colour\":\"red\"}}}",
                    "The excel has an unknown key 'colour'."},
            "email", new String[]{"{\"identifiers\":{" + CONDITIONED_SSN + "},\"config\":{\"email\":{\"attachments\":\"bogus\"}}}",
                    "The email attachments 'bogus' is not valid."},
            "csv", new String[]{"{\"identifiers\":{" + CONDITIONED_SSN + "},\"config\":{\"csv\":{\"colour\":\"red\"}}}",
                    "The csv has an unknown key 'colour'."},
            "review", new String[]{"{\"identifiers\":{" + CONDITIONED_SSN + "},"
                    + "\"config\":{\"review\":{\"leftoverCheck\":{\"mode\":\"bogus\",\"using\":\"broad\"}}}}",
                    "The review leftoverCheck mode 'bogus' is not valid."});

    @Autowired private Environment environment;
    @Autowired private UserService userService;
    @Autowired private ApiKeyDataService apiKeyDataService;
    @Autowired private PolicyDataService policyDataService;
    @Autowired private PolicyVersionDataService policyVersionDataService;
    @Autowired private ContextDataService contextDataService;
    @Autowired private PendingDocumentDataService pendingDocumentDataService;

    private final Gson gson = new Gson();

    private HttpClient httpClient;
    private String baseUrl;
    private String userId;
    private String key;

    @BeforeEach
    void setUp() {
        httpClient = HttpClient.newHttpClient();
        baseUrl = "http://localhost:" + environment.getRequiredProperty("local.server.port", Integer.class);
        final String username = "load-refusal-" + UUID.randomUUID();
        final ServiceResponse created = userService.createUser("req", username, null, "user",
                policyDataService, contextDataService, "test");
        assertTrue(created.isSuccessful(), "the test user must be created");
        userId = userService.findByUsername(username).getId();
        key = apiKeyDataService.createApiKey("req", userId, "test", ApiKeyScope.all()).getMessage();
    }

    @AfterEach
    void tearDown() {
        httpClient.close();
    }

    private HttpResponse<String> send(final String method, final String path, final String contentType, final String body) throws Exception {
        final HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path)).header("Authorization", "Bearer " + key);
        if (body == null) {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        } else {
            builder.header("Content-Type", contentType).method(method, HttpRequest.BodyPublishers.ofString(body));
        }
        return httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    /** Submits a one-page PDF for asynchronous redaction. */
    private HttpResponse<String> sendPdf(final String path) throws Exception {
        try (final org.apache.pdfbox.pdmodel.PDDocument document = new org.apache.pdfbox.pdmodel.PDDocument();
             final java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
            document.addPage(new org.apache.pdfbox.pdmodel.PDPage());
            document.save(out);
            return httpClient.send(HttpRequest.newBuilder(URI.create(baseUrl + path)).header("Authorization", "Bearer " + key)
                    .header("Content-Type", "application/pdf").POST(HttpRequest.BodyPublishers.ofByteArray(out.toByteArray())).build(),
                    HttpResponse.BodyHandlers.ofString());
        }
    }

    private HttpResponse<String> sendBytes(final String path, final String contentType, final byte[] body) throws Exception {
        return httpClient.send(HttpRequest.newBuilder(URI.create(baseUrl + path)).header("Authorization", "Bearer " + key)
                .header("Content-Type", contentType).POST(HttpRequest.BodyPublishers.ofByteArray(body)).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private long queuedDocuments() {
        return pendingDocumentDataService.list(userId, null, null, new Listings.Sort("_id", true), 0, 10).total();
    }

    private String message(final HttpResponse<String> response) {
        return gson.fromJson(response.body(), JsonObject.class).get("message").getAsString();
    }

    private void assertRefused(final HttpResponse<String> response, final String reason) {
        assertEquals(400, response.statusCode(), response.body());
        assertTrue(message(response).contains(reason), response.body());
        assertFalse(response.body().contains("SECRET9"), "a condition's value is never repeated: " + response.body());
    }

    /** Stores a policy as a release of Philter before this check would have, bypassing validation. */
    private void storeUnchecked(final String name, final String policyJson, final int revision) {
        final PolicyEntity entity = new PolicyEntity();
        entity.setName(name);
        entity.setUserId(userId);
        entity.setPolicy(policyJson);
        entity.setRevision(revision);
        entity.setCreatedTimestamp(new Date());
        entity.setLastUpdatedTimestamp(new Date());
        policyDataService.save(entity);
        policyVersionDataService.snapshot(entity);
    }

    @Test
    @DisplayName("Saving a policy Phileas refuses returns 400 with Phileas's reason, and nothing is stored")
    void savingARefusedPolicyIsRefused() throws Exception {
        for (final Map.Entry<String, String[]> refused : REFUSED.entrySet()) {
            assertRefused(send("POST", "/api/policies?name=" + refused.getKey(), "application/json", refused.getValue()[0]),
                    refused.getValue()[1]);
            assertEquals(404, send("GET", "/api/policies/" + refused.getKey(), null, null).statusCode(), refused.getKey());
        }
    }

    @Test
    @DisplayName("Replacing a policy with one Phileas refuses returns 400 and keeps the original")
    void replacingWithARefusedPolicyIsRefused() throws Exception {
        assertEquals(201, send("POST", "/api/policies?name=kept", "application/json", VALID).statusCode());
        for (final String[] refused : REFUSED.values()) {
            assertRefused(send("PUT", "/api/policies/kept", "application/json", refused[0]), refused[1]);
        }
        assertEquals(gson.fromJson(VALID, JsonObject.class),
                gson.fromJson(send("GET", "/api/policies/kept", null, null).body(), JsonObject.class));
    }

    @Test
    @DisplayName("A stored policy Phileas refuses fails redaction, asynchronous submission, and copying with 400, not 500")
    void aStoredRefusedPolicyIsRefusedWhenUsed() throws Exception {
        for (final Map.Entry<String, String[]> refused : REFUSED.entrySet()) {
            final String name = "stored-" + refused.getKey();
            storeUnchecked(name, refused.getValue()[0], 1);
            assertRefused(send("POST", "/api/filter?p=" + name, "text/plain", "SSN 123-45-6789"), refused.getValue()[1]);
            assertRefused(sendPdf("/api/filter?p=" + name), refused.getValue()[1]);
            assertRefused(send("POST", "/api/policies/" + name + "/copy?name=copy-" + refused.getKey(), null, null), refused.getValue()[1]);
        }
    }

    @Test
    @DisplayName("Rolling back to a revision Phileas refuses returns 400 and keeps the current policy")
    void rollingBackToARefusedRevisionIsRefused() throws Exception {
        assertEquals(201, send("POST", "/api/policies?name=rolled", "application/json", VALID).statusCode());
        final String[] refused = REFUSED.get("unsupported");
        final PolicyEntity old = policyDataService.findOne("rolled", userId);
        old.setPolicy(refused[0]);
        old.setRevision(old.getRevision() + 50);
        policyVersionDataService.snapshot(old);

        final HttpResponse<String> response = send("POST", "/api/policies/rolled/rollback?revision=" + old.getRevision(), null, null);
        assertRefused(response, refused[1]);
        assertTrue(message(response).startsWith("Revision " + old.getRevision() + " cannot be restored: "), response.body());
        assertEquals(gson.fromJson(VALID, JsonObject.class),
                gson.fromJson(send("GET", "/api/policies/rolled", null, null).body(), JsonObject.class));
    }

    @Test
    @DisplayName("Re-identifying with a stored policy that names an environment variable not allowed returns 400 without reading it")
    void reidentifyingWithADisallowedEnvironmentVariableIsRefused() throws Exception {
        for (final String strategy : new String[]{"crypto", "fpe"}) {
            final String name = "reidentify-" + strategy;
            storeUnchecked(name, REFUSED.get(strategy + "-env")[0], 1);
            final JsonObject request = new JsonObject();
            final com.google.gson.JsonArray values = new com.google.gson.JsonArray();
            values.add("0123456789");
            request.add("values", values);
            request.addProperty("strategy", "crypto".equals(strategy) ? "CRYPTO_REPLACE" : "FPE_ENCRYPT_REPLACE");
            request.addProperty("policyName", name);
            request.addProperty("reason", "test");
            final HttpResponse<String> response = send("POST", "/api/reidentify", "application/json", request.toString());
            assertRefused(response, REFUSED.get(strategy + "-env")[1]);
            for (final String variable : new String[]{"PATH", "HOME"}) {
                final String value = System.getenv(variable);
                if (value != null && !value.isBlank()) {
                    assertFalse(response.body().contains(value), "the variable's value is never returned: " + response.body());
                }
            }
        }
    }

    @Test
    @DisplayName("Re-identifying a text with a stored policy that names an environment variable not allowed returns 400 without reading it")
    void reidentifyingATextWithADisallowedEnvironmentVariableIsRefused() throws Exception {
        storeUnchecked("reidentify-text", REFUSED.get("crypto-env")[0], 1);
        final JsonObject request = new JsonObject();
        request.addProperty("text", "Hello {{AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA}}");
        request.addProperty("policyName", "reidentify-text");
        request.addProperty("reason", "test");
        final HttpResponse<String> response = send("POST", "/api/reidentify/text", "application/json", request.toString());
        assertRefused(response, REFUSED.get("crypto-env")[1]);
        final String path = System.getenv("PATH");
        if (path != null && !path.isBlank()) {
            assertFalse(response.body().contains(path), "the variable's value is never returned: " + response.body());
        }
    }

    @Test
    @DisplayName("A stored policy Phileas cannot read is refused with 400 and its reason in every format, sync and queued, and nothing is queued")
    void aStoredUnreadablePolicyIsRefusedWhenFiltering() throws Exception {
        final Map<String, byte[]> documents = Map.of(
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document", OfficeDocuments.docx("SSN 123-45-6789"),
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", OfficeDocuments.xlsx("SSN 123-45-6789"),
                "application/rtf", RtfDocuments.rtf("SSN 123-45-6789"),
                "message/rfc822", EmailMessages.eml("Hello", "SSN 123-45-6789"));
        for (final Map.Entry<String, String[]> unreadable : UNREADABLE.entrySet()) {
            final String name = "unreadable-" + unreadable.getKey();
            final String reason = unreadable.getValue()[1];
            storeUnchecked(name, unreadable.getValue()[0], 1);
            for (final String async : new String[]{"false", "true"}) {
                final String query = "/api/filter?p=" + name + "&async=" + async;
                assertRefused(send("POST", query, "text/plain", "SSN 123-45-6789"), reason);
                assertRefused(sendPdf(query), reason);
                for (final Map.Entry<String, byte[]> document : documents.entrySet()) {
                    assertRefused(sendBytes(query, document.getKey(), document.getValue()), reason);
                }
            }
            assertRefused(send("POST", "/api/explain?p=" + name, "text/plain", "SSN 123-45-6789"), reason);
            assertRefused(send("POST", "/api/policies/" + name + "/copy?name=copy-" + name, null, null), reason);
        }
        assertEquals(0, queuedDocuments(), "no document is queued under a policy that cannot be read");
    }

    @Test
    @DisplayName("A stored policy Phileas cannot read is refused with 400 and its reason when named as a PDF page policy")
    void aStoredUnreadablePagePolicyIsRefused() throws Exception {
        assertEquals(201, send("POST", "/api/policies?name=pages-main", "application/json", VALID).statusCode());
        for (final Map.Entry<String, String[]> unreadable : UNREADABLE.entrySet()) {
            final String name = "unreadable-page-" + unreadable.getKey();
            storeUnchecked(name, unreadable.getValue()[0], 1);
            for (final String async : new String[]{"false", "true"}) {
                final HttpResponse<String> response = sendPdf("/api/filter?p=pages-main&async=" + async + "&page_policy="
                        + java.net.URLEncoder.encode("1:" + name, java.nio.charset.StandardCharsets.UTF_8));
                assertRefused(response, unreadable.getValue()[1]);
                assertTrue(message(response).startsWith("The policy '" + name + "': "), response.body());
            }
        }
        assertEquals(0, queuedDocuments(), "no document is queued under a page policy that cannot be read");
    }

    @Test
    @DisplayName("Re-identifying with a stored policy Phileas cannot read is refused with 400 and its reason")
    void reidentifyingWithAStoredUnreadablePolicyIsRefused() throws Exception {
        for (final Map.Entry<String, String[]> unreadable : UNREADABLE.entrySet()) {
            final String name = "unreadable-reidentify-" + unreadable.getKey();
            final String reason = unreadable.getValue()[1];
            storeUnchecked(name, unreadable.getValue()[0], 1);
            for (final String strategy : new String[]{"CRYPTO_REPLACE", "FPE_ENCRYPT_REPLACE"}) {
                final JsonObject request = new JsonObject();
                final com.google.gson.JsonArray values = new com.google.gson.JsonArray();
                values.add("0123456789");
                request.add("values", values);
                request.addProperty("strategy", strategy);
                request.addProperty("policyName", name);
                request.addProperty("reason", "test");
                assertRefused(send("POST", "/api/reidentify", "application/json", request.toString()), reason);
            }
            final JsonObject text = new JsonObject();
            text.addProperty("text", "Hello {{AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA}}");
            text.addProperty("policyName", name);
            text.addProperty("reason", "test");
            assertRefused(send("POST", "/api/reidentify/text", "application/json", text.toString()), reason);
        }
    }

    @Test
    @DisplayName("Creating or replacing a policy Phileas cannot read returns 400 with Phileas's reason, with and without details")
    void savingAnUnreadablePolicyGivesPhileasReason() throws Exception {
        assertEquals(201, send("POST", "/api/policies?name=replaced", "application/json", VALID).statusCode());
        for (final Map.Entry<String, String[]> unreadable : UNREADABLE.entrySet()) {
            final String policy = unreadable.getValue()[0];
            final String reason = unreadable.getValue()[1];
            final String details = "{\"policy\":" + policy + ",\"description\":\"d\"}";
            assertRefused(send("POST", "/api/policies?name=new-" + unreadable.getKey(), "application/json", policy), reason);
            assertRefused(send("POST", "/api/policies?name=new-" + unreadable.getKey() + "&details=true", "application/json",
                    details), reason);
            assertEquals(404, send("GET", "/api/policies/new-" + unreadable.getKey(), null, null).statusCode());
            assertRefused(send("PUT", "/api/policies/replaced", "application/json", policy), reason);
            assertRefused(send("PUT", "/api/policies/replaced?details=true", "application/json", details), reason);
        }
        assertEquals(gson.fromJson(VALID, JsonObject.class),
                gson.fromJson(send("GET", "/api/policies/replaced", null, null).body(), JsonObject.class));
    }

    @Test
    @DisplayName("Malformed JSON and a value of the wrong type are refused with 400 and a message that does not echo the body")
    void malformedPoliciesGetAGenericMessage() throws Exception {
        final Map<String, String> generic = Map.of(
                "{\"identifiers\":{\"ssn\":{\"ssnFilterStrategies\":[{\"condition\":\"token == SECRET9\"", "Policy contains syntax errors.",
                "{\"identifiers\":{\"ssn\":{\"windowSize\":\"SECRET9\"}}}",
                "The policy cannot be read: it is not valid JSON, or a value has the wrong type.");
        for (final Map.Entry<String, String> policy : generic.entrySet()) {
            final HttpResponse<String> response = send("POST", "/api/policies?name=malformed", "application/json", policy.getKey());
            assertRefused(response, policy.getValue());
            assertEquals(policy.getValue(), message(response));
        }
    }

    @Test
    @DisplayName("Rolling back to a revision Phileas cannot read returns 400 with Phileas's reason and keeps the current policy")
    void rollingBackToAnUnreadableRevisionIsRefused() throws Exception {
        assertEquals(201, send("POST", "/api/policies?name=rolled-unreadable", "application/json", VALID).statusCode());
        final String[] unreadable = UNREADABLE.get("word");
        final PolicyEntity old = policyDataService.findOne("rolled-unreadable", userId);
        old.setPolicy(unreadable[0]);
        old.setRevision(old.getRevision() + 50);
        policyVersionDataService.snapshot(old);

        final HttpResponse<String> response = send("POST", "/api/policies/rolled-unreadable/rollback?revision="
                + old.getRevision(), null, null);
        assertRefused(response, unreadable[1]);
        assertTrue(message(response).startsWith("Revision " + old.getRevision() + " cannot be restored: "), response.body());
        assertEquals(gson.fromJson(VALID, JsonObject.class),
                gson.fromJson(send("GET", "/api/policies/rolled-unreadable", null, null).body(), JsonObject.class));
    }

}
