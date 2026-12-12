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

import ai.philterd.phileas.policy.PolicyEnvironment;
import ai.philterd.philter.audit.AuditLogService;
import ai.philterd.philter.config.AdminAccessConfig;
import ai.philterd.philter.data.services.ApiKeyDataService;
import ai.philterd.philter.data.services.ContextDataService;
import ai.philterd.philter.data.services.PolicyDataService;
import ai.philterd.philter.data.services.UserService;
import ai.philterd.philter.model.ApiKeyScope;
import ai.philterd.philter.model.ServiceResponse;
import ai.philterd.philter.testutil.InMemoryTestConfiguration;
import com.google.gson.Gson;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Configurator;
import org.apache.logging.log4j.core.config.Property;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.core.env.Environment;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A date filter's keyed shift through Philter's API (issue #239): the offset comes from an identifier in the text or
 * from the {@code X-Philter-Shift-Key} header, the header is refused where it would not be used or would be stored,
 * and its value is not recorded.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.main.allow-bean-definition-overriding=true"})
class KeyedDateShiftApiIT {

    /** Nested, not imported, so its beans override the application's. See ApiFilterChainIT. */
    @TestConfiguration
    static class Config extends InMemoryTestConfiguration {
    }

    private static final String KEY = "test-key";
    private static final int MIN_DAYS = 1;
    private static final int MAX_DAYS = 365;
    private static final String ORIGINAL = "03/15/2020";
    private static final DateTimeFormatter FORMAT = DateTimeFormatter.ofPattern("MM/dd/yyyy");

    private static final String KEYED_POLICY = "{\"identifiers\":{"
            + "\"ssn\":{\"ssnFilterStrategies\":[{\"strategy\":\"REDACT\"}]},"
            + "\"date\":{\"dateFilterStrategies\":[{\"strategy\":\"SHIFT\",\"shiftKey\":{\"filter\":\"ssn\","
            + "\"key\":\"" + KEY + "\",\"minDays\":" + MIN_DAYS + ",\"maxDays\":" + MAX_DAYS + "}}]}}}";

    private static final String UNKEYED_POLICY = "{\"identifiers\":{"
            + "\"ssn\":{\"ssnFilterStrategies\":[{\"strategy\":\"REDACT\"}]},"
            + "\"date\":{\"dateFilterStrategies\":[{\"strategy\":\"SHIFT\",\"shiftDays\":10}]}}}";

    @Autowired
    private Environment environment;

    @Autowired
    private UserService userService;

    @Autowired
    private ApiKeyDataService apiKeyDataService;

    @Autowired
    private PolicyDataService policyDataService;

    @Autowired
    private ContextDataService contextDataService;

    @Autowired
    private AuditLogService auditLogService;

    private final Gson gson = new Gson();
    private HttpClient httpClient;
    private String baseUrl;
    private String apiKey;
    private String userId;

    @BeforeEach
    void setUp() throws Exception {
        httpClient = HttpClient.newHttpClient();
        baseUrl = "http://localhost:" + environment.getRequiredProperty("local.server.port", Integer.class);
        AdminAccessConfig.setOverrideForTesting(true);
        final String username = "keyed-shift-" + UUID.randomUUID() + "@example.com";
        final ServiceResponse created = userService.createUser("req", username, "admin", policyDataService,
                contextDataService, "test");
        assertTrue(created.isSuccessful(), "the test user must be created");
        userId = userService.findByUsername(username).getId();
        apiKey = apiKeyDataService.createApiKey("req", userId, "test", ApiKeyScope.all()).getMessage();
        savePolicy("keyed", KEYED_POLICY);
        savePolicy("unkeyed", UNKEYED_POLICY);
    }

    @AfterEach
    void tearDown() {
        AdminAccessConfig.setOverrideForTesting(null);
        httpClient.close();
    }

    private HttpRequest.Builder authenticated(final String path) {
        return HttpRequest.newBuilder(URI.create(baseUrl + path)).header("Authorization", "Bearer " + apiKey);
    }

    private HttpResponse<String> send(final HttpRequest request) throws Exception {
        return httpClient.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private void savePolicy(final String name, final String json) throws Exception {
        final HttpResponse<String> saved = send(authenticated("/api/policies?name=" + name)
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(json)).build());
        assertTrue(saved.statusCode() == 200 || saved.statusCode() == 201, saved.body());
    }

    /** Filters text with the policy, sending {@code shiftKey} in the header when it is not null. */
    private HttpResponse<String> filter(final String policy, final String context, final String text,
                                        final String shiftKey) throws Exception {
        final HttpRequest.Builder builder = authenticated("/api/filter?p=" + policy + (context == null ? "" : "&c=" + context))
                .header("Content-Type", "text/plain").POST(HttpRequest.BodyPublishers.ofString(text));
        if (shiftKey != null) {
            builder.header("X-Philter-Shift-Key", shiftKey);
        }
        return send(builder.build());
    }

    private String redacted(final String policy, final String text, final String shiftKey) throws Exception {
        final HttpResponse<String> response = filter(policy, null, text, shiftKey);
        assertEquals(200, response.statusCode(), response.body());
        return response.body();
    }

    /** The days between {@link #ORIGINAL} and the one date in {@code redacted}. */
    private static long shift(final String redacted) {
        final Matcher matcher = Pattern.compile("\\d{2}/\\d{2}/\\d{4}").matcher(redacted);
        assertTrue(matcher.find(), "the date must be shifted, not redacted: " + redacted);
        return ChronoUnit.DAYS.between(LocalDate.parse(ORIGINAL, FORMAT), LocalDate.parse(matcher.group(), FORMAT));
    }

    /** The documented offset, computed outside Philter, as another instance or an ETL job with the key would. */
    private static long offset(final String normalized) throws Exception {
        final Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(KEY.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        final long n = ByteBuffer.wrap(mac.doFinal(normalized.getBytes(StandardCharsets.UTF_8)), 0, 8).getLong();
        final long window = MAX_DAYS - MIN_DAYS + 1;
        final long offset = MIN_DAYS + Long.remainderUnsigned(n, window);
        return (Long.divideUnsigned(n, window) & 1) == 1 ? -offset : offset;
    }

    @Test
    @DisplayName("Without the header, the identifier in the text sets the offset")
    void theIdentifierInTheTextSetsTheOffset() throws Exception {
        final String redacted = redacted("keyed", "SSN 123-45-6789 seen " + ORIGINAL + ".", null);

        assertFalse(redacted.contains("123-45-6789"), redacted);
        assertEquals(332, shift(redacted), "the documented offset for SSN 123456789 under test-key: " + redacted);
    }

    @Test
    @DisplayName("The header's value sets the offset when the text has no identifier, the same on every request")
    void theHeaderSetsTheOffset() throws Exception {
        final String text = "Seen " + ORIGINAL + ".";

        assertFalse(redacted("keyed", text, null).contains("/"), "with no identifier the date is redacted");
        assertEquals(332, shift(redacted("keyed", text, "123456789")));
        assertEquals(332, shift(redacted("keyed", text, " 123456789 ")), "surrounding whitespace is removed");
        assertEquals(offset("P-1001"), shift(redacted("keyed", text, "P-1001")));
        assertEquals(offset("P-1001"), shift(redacted("keyed", text, "P-1001")));
    }

    @Test
    @DisplayName("The header's value is used in place of an identifier in the text")
    void theHeaderReplacesTheIdentifierInTheText() throws Exception {
        assertNotEquals(332, offset("P-1001"));

        assertEquals(offset("P-1001"), shift(redacted("keyed", "SSN 123-45-6789 seen " + ORIGINAL + ".", "P-1001")));
    }

    @Test
    @DisplayName("The header is refused for a policy with no shiftKey, and a blank header is ignored")
    void theHeaderIsRefusedWithoutAShiftKey() throws Exception {
        final HttpResponse<String> refused = filter("unkeyed", null, "Seen " + ORIGINAL + ".", "P-2002");

        assertEquals(400, refused.statusCode(), refused.body());
        assertTrue(refused.body().contains("X-Philter-Shift-Key"), refused.body());
        assertFalse(refused.body().contains("P-2002"), "the value is not repeated: " + refused.body());

        assertEquals(10, shift(redacted("unkeyed", "Seen " + ORIGINAL + ".", " ")));
    }

    @Test
    @DisplayName("The header is refused on a queued document and used on a synchronous one")
    void theHeaderIsRefusedOnAQueuedDocument() throws Exception {
        final String csv = "id,seen\nx," + ORIGINAL + "\n";

        final HttpResponse<String> queued = send(authenticated("/api/filter?p=keyed")
                .header("Content-Type", "text/csv").header("X-Philter-Shift-Key", "123456789")
                .POST(HttpRequest.BodyPublishers.ofString(csv)).build());
        assertEquals(400, queued.statusCode(), queued.body());
        assertTrue(queued.body().contains("async=false"), queued.body());
        assertFalse(queued.body().contains("123456789"), "the value is not repeated: " + queued.body());

        final HttpResponse<String> synchronous = send(authenticated("/api/filter?p=keyed&async=false")
                .header("Content-Type", "text/csv").header("Accept", "text/csv").header("X-Philter-Shift-Key", "123456789")
                .POST(HttpRequest.BodyPublishers.ofString(csv)).build());
        assertEquals(200, synchronous.statusCode(), synchronous.body());
        assertEquals(332, shift(synchronous.body()), synchronous.body());
    }

    @Test
    @DisplayName("The header's value is not written to the audit log, the application log, the ledger, or the context")
    void theHeaderValueIsNotRecorded() throws Exception {
        final String value = "SUBJECT-" + UUID.randomUUID();
        final String context = "keyed-" + UUID.randomUUID().toString().substring(0, 8);
        final HttpResponse<String> created = send(authenticated("/api/contexts").header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"name\":\"" + context + "\",\"ledger\":true}")).build());
        assertTrue(created.statusCode() == 200 || created.statusCode() == 201, created.body());

        final List<String> logged = new CopyOnWriteArrayList<>();
        final AbstractAppender appender = new AbstractAppender("keyed-shift-capture", null, null, true, Property.EMPTY_ARRAY) {
            @Override
            public void append(final LogEvent event) {
                logged.add(event.getMessage().getFormattedMessage());
                if (event.getThrown() != null) {
                    logged.add(String.valueOf(event.getThrown()));
                }
            }
        };
        appender.start();
        final org.apache.logging.log4j.core.Logger root = (org.apache.logging.log4j.core.Logger) LogManager.getRootLogger();
        final Level level = LogManager.getLogger("ai.philterd").getLevel();
        Configurator.setLevel("ai.philterd", Level.DEBUG);
        root.addAppender(appender);
        final HttpResponse<String> response;
        final HttpResponse<String> refused;
        try {
            response = filter("keyed", context, "SSN 123-45-6789 seen " + ORIGINAL + ".", value);
            refused = filter("unkeyed", context, "Seen " + ORIGINAL + ".", value);
        } finally {
            root.removeAppender(appender);
            appender.stop();
            Configurator.setLevel("ai.philterd", level);
        }
        assertEquals(200, response.statusCode(), response.body());
        assertEquals(400, refused.statusCode(), refused.body());
        assertEquals(offset(value), shift(response.body()), response.body());
        assertFalse(response.headers().map().toString().contains(value), "the response does not echo the value");

        assertFalse(logged.isEmpty(), "the requests were logged");
        for (final String message : logged) {
            assertFalse(message.contains(value), "the application log holds the value: " + message);
        }

        final String documentId = response.headers().firstValue("X-Document-Id").orElseThrow();
        final HttpResponse<String> ledger = send(authenticated("/api/ledger/" + documentId).GET().build());
        assertEquals(200, ledger.statusCode(), ledger.body());
        assertTrue(ledger.body().contains(documentId), ledger.body());
        assertFalse(ledger.body().contains(value), "the ledger holds the value: " + ledger.body());

        final HttpResponse<String> entries = send(authenticated("/api/contexts/" + context + "/entries").GET().build());
        assertEquals(200, entries.statusCode(), entries.body());
        assertFalse(entries.body().contains(value), "the context holds the value: " + entries.body());

        final String audit = gson.toJson(auditLogService.find(null, null, null, null, 0, 10_000));
        assertTrue(audit.contains(documentId), "the redaction was audited");
        assertFalse(audit.contains(value), "the audit log holds the value");
    }

    @Test
    @DisplayName("A policy whose shiftKey names an unset environment variable is refused when it is saved")
    void aPolicyNamingAnUnsetKeyIsRefused() throws Exception {
        final String variable = "PHILTER_IT_UNSET_DATE_SHIFT_KEY";
        final String policy = KEYED_POLICY.replace("\"" + KEY + "\"", "\"env:" + variable + "\"");

        final HttpResponse<String> notAllowed = send(authenticated("/api/policies?name=unlisted-key")
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(policy)).build());
        assertEquals(400, notAllowed.statusCode(), notAllowed.body());
        assertTrue(notAllowed.body().contains("The date shift key names the environment variable " + variable
                + ", which a policy may not use here."), notAllowed.body());

        PolicyEnvironment.restrictTo(List.of(variable));
        try {
            final HttpResponse<String> unset = send(authenticated("/api/policies?name=unset-key")
                    .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(policy)).build());
            assertEquals(400, unset.statusCode(), unset.body());
            assertTrue(unset.body().contains("names the environment variable " + variable
                    + ", which is not set or is empty"), unset.body());
        } finally {
            // As PolicyEnvironmentConfig leaves it with POLICY_ALLOWED_ENV_KEYS unset, as in the tests.
            PolicyEnvironment.restrictTo(List.of());
        }
    }

}
