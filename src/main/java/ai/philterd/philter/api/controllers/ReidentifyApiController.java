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
package ai.philterd.philter.api.controllers;

import ai.philterd.philter.audit.AuditDetails;
import ai.philterd.philter.api.exceptions.NotFoundException;
import ai.philterd.phileas.policy.Crypto;
import ai.philterd.phileas.policy.FPE;
import ai.philterd.phileas.policy.InvalidPolicyEnvironmentException;
import ai.philterd.phileas.policy.Policy;
import ai.philterd.phileas.utils.Encryption;
import ai.philterd.philter.api.exceptions.UnauthorizedException;
import ai.philterd.philter.api.requests.ReidentifyRequest;
import ai.philterd.philter.api.requests.ReidentifyTextRequest;
import ai.philterd.philter.api.responses.GenericResponse;
import ai.philterd.philter.api.responses.ReidentifyResponse;
import ai.philterd.philter.api.responses.ReidentifyTextResponse;
import ai.philterd.philter.api.security.RequiresScope;
import ai.philterd.philter.model.ApiKeyScope;
import ai.philterd.philter.audit.AuditEventPublisher;
import ai.philterd.philter.data.entities.ApiKeyEntity;
import ai.philterd.philter.data.entities.PolicyEntity;
import ai.philterd.philter.data.entities.UserEntity;
import ai.philterd.philter.data.services.ApiKeyDataService;
import ai.philterd.philter.data.services.PolicyDataService;
import ai.philterd.philter.data.services.UserService;
import ai.philterd.philter.model.AuditLogEvent;
import ai.philterd.philter.services.cache.ApiKeyCache;
import ai.philterd.philter.services.encryption.EncryptionService;
import ai.philterd.philter.services.policies.PolicyResolver;
import com.google.gson.Gson;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Tag(name = "Re-identification", description = "Governed, audited reversal of cryptographically-redacted values.")
@Controller
public class ReidentifyApiController extends AbstractApiController {

    private static final Logger LOGGER = LoggerFactory.getLogger(ReidentifyApiController.class);

    private static final String STRATEGY_CRYPTO = "CRYPTO_REPLACE";
    private static final String STRATEGY_FPE = "FPE_ENCRYPT_REPLACE";

    // A CRYPTO_REPLACE replacement as Phileas writes it: Base64 ciphertext in double braces.
    private static final Pattern CRYPTO_TOKEN = Pattern.compile("\\{\\{([A-Za-z0-9+/]+={0,2})}}");

    private final UserService userService;
    private final PolicyDataService policyDataService;
    private final AuditEventPublisher auditEventPublisher;
    private final Gson gson;

    public ReidentifyApiController(final UserService userService,
                                   final PolicyDataService policyDataService,
                                   final ApiKeyDataService apiKeyDataService,
                                   final AuditEventPublisher auditEventPublisher,
                                   final ApiKeyCache apiKeyCache,
                                   final Gson gson) {
        super(apiKeyDataService, apiKeyCache);
        this.userService = userService;
        this.policyDataService = policyDataService;
        this.auditEventPublisher = auditEventPublisher;
        this.gson = gson;
    }

    @Operation(
            summary = "Re-identify redacted values.",
            description = "Reverses one or more values that were redacted via the CRYPTO_REPLACE or "
                    + "FPE_ENCRYPT_REPLACE strategy. The caller must supply a stated reason, which is "
                    + "recorded in the audit log alongside the actor, timestamp, and count of reversals. "
                    + "A user may re-identify their own values; an admin may re-identify any user's values "
                    + "by supplying that user's username via the owner parameter. "
                    + "CRYPTO_REPLACE requires policyName so the key can be resolved from the stored policy. "
                    + "FPE_ENCRYPT_REPLACE uses the user's per-account FPE key; if the policy specified a "
                    + "custom FPE configuration, also pass policyName so its key and tweak are used instead."
    )
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Request processed; inspect each result for per-value errors."),
            @ApiResponse(responseCode = "400", description = "Missing or invalid request fields."),
            @ApiResponse(responseCode = "401", description = "Missing or invalid API key."),
            @ApiResponse(responseCode = "404", description = "Named policy not found, or owner not found.")
    })
    @RequiresScope(ApiKeyScope.REIDENTIFY)
    @RequestMapping(value = "/api/reidentify", method = RequestMethod.POST, consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> reidentify(
            final @RequestHeader(HttpHeaders.AUTHORIZATION) String authorizationHeader,
            final @RequestBody ReidentifyRequest request,
            final @RequestParam(value = "owner", required = false) String owner,
            final @RequestAttribute("requestId") String requestId,
            final HttpServletRequest httpServletRequest) {

        final ApiKeyEntity apiKeyEntity = getApiKeyEntity(authorizationHeader);
        if (apiKeyEntity == null) {
            throw new UnauthorizedException("Unauthorized.");
        }

        if (request == null || request.getValues() == null || request.getValues().isEmpty()) {
            return badRequest("'values' must not be empty.");
        }
        if (request.getReason() == null || request.getReason().isBlank()) {
            return badRequest("'reason' is required.");
        }
        if (request.getStrategy() == null || request.getStrategy().isBlank()) {
            return badRequest("'strategy' is required (CRYPTO_REPLACE or FPE_ENCRYPT_REPLACE).");
        }

        final String strategy = request.getStrategy().toUpperCase();
        if (!STRATEGY_CRYPTO.equals(strategy) && !STRATEGY_FPE.equals(strategy)) {
            return badRequest("'strategy' must be CRYPTO_REPLACE or FPE_ENCRYPT_REPLACE.");
        }
        if (STRATEGY_CRYPTO.equals(strategy) && (request.getPolicyName() == null || request.getPolicyName().isBlank())) {
            return badRequest("'policyName' is required when strategy is CRYPTO_REPLACE.");
        }

        final String targetUserId = resolveTargetUserId(userService, apiKeyEntity.getUserId(), owner);
        if (targetUserId == null) {
            throw new NotFoundException();
        }

        auditAdminCrossUserAccess(auditEventPublisher, requestId, apiKeyEntity.getUserId(), targetUserId,
                "re-identify " + request.getValues().size() + " value(s) via " + strategy);

        final List<ReidentifyResponse.ReidentifyResult> results;
        try {
            results = STRATEGY_CRYPTO.equals(strategy)
                    ? reidentifyCrypto(request, targetUserId)
                    : reidentifyFpe(request, targetUserId);
        } catch (PolicyNotFoundException e) {
            return new ResponseEntity<>(gson.toJson(new GenericResponse(e.getMessage())), HttpStatus.NOT_FOUND);
        } catch (MissingCryptoKeyException e) {
            return badRequest(e.getMessage());
        } catch (InvalidPolicyEnvironmentException e) {
            // The policy names an environment variable outside POLICY_ALLOWED_ENV_KEYS; it was not read.
            return badRequest(e.getMessage());
        }

        final long successCount = results.stream().filter(r -> r.getError() == null).count();
        // Record the encrypted input values (ciphertexts) as the "what" — they are not sensitive
        // since they are already the distributed replacement tokens.
        final String valuesDetail = AuditDetails.quoteAll(request.getValues());
        auditEventPublisher.auditEvent(
                requestId,
                AuditLogEvent.REDACTION_REVERSED,
                apiKeyEntity.getUserId(),
                null,
                getClientIpAddress(httpServletRequest),
                "strategy: " + strategy
                        + ", requested: " + request.getValues().size()
                        + ", succeeded: " + successCount
                        + ", reason: " + AuditDetails.quote(request.getReason())
                        + ", values: " + valuesDetail
                        + (owner != null && !owner.isBlank() ? ", owner: " + targetUserId : "")
        );

        return new ResponseEntity<>(gson.toJson(new ReidentifyResponse(results)), HttpStatus.OK);
    }

    @Operation(
            summary = "Re-identify the CRYPTO_REPLACE values in a text.",
            description = "Finds every CRYPTO_REPLACE token ({{...}}) in the text, decrypts it with the crypto key of "
                    + "the named policy, and returns the text with each token that decrypted replaced by its "
                    + "original value. A token that does not decrypt, because it was altered or encrypted under "
                    + "another key, is left as it is and counted as failed. FPE_ENCRYPT_REPLACE and other "
                    + "strategies are not restored. The caller must supply a stated reason, which is recorded in "
                    + "the audit log with the tokens and the counts. An admin may act for another user by "
                    + "supplying that user's username via the owner parameter."
    )
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Request processed; failed counts tokens left unchanged."),
            @ApiResponse(responseCode = "400", description = "Missing or invalid request fields, or the policy has no crypto key."),
            @ApiResponse(responseCode = "401", description = "Missing or invalid API key."),
            @ApiResponse(responseCode = "404", description = "Named policy not found, or owner not found.")
    })
    @RequiresScope(ApiKeyScope.REIDENTIFY)
    @RequestMapping(value = "/api/reidentify/text", method = RequestMethod.POST, consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> reidentifyText(
            final @RequestHeader(HttpHeaders.AUTHORIZATION) String authorizationHeader,
            final @RequestBody ReidentifyTextRequest request,
            final @RequestParam(value = "owner", required = false) String owner,
            final @RequestAttribute("requestId") String requestId,
            final HttpServletRequest httpServletRequest) {

        final ApiKeyEntity apiKeyEntity = getApiKeyEntity(authorizationHeader);
        if (apiKeyEntity == null) {
            throw new UnauthorizedException("Unauthorized.");
        }

        if (request == null || request.getText() == null) {
            return badRequest("'text' is required.");
        }
        if (request.getReason() == null || request.getReason().isBlank()) {
            return badRequest("'reason' is required.");
        }
        if (request.getPolicyName() == null || request.getPolicyName().isBlank()) {
            return badRequest("'policyName' is required.");
        }

        final String targetUserId = resolveTargetUserId(userService, apiKeyEntity.getUserId(), owner);
        if (targetUserId == null) {
            throw new NotFoundException();
        }

        auditAdminCrossUserAccess(auditEventPublisher, requestId, apiKeyEntity.getUserId(), targetUserId,
                "re-identify the CRYPTO_REPLACE values in a text");

        final Crypto crypto;
        try {
            crypto = resolveCrypto(request.getPolicyName(), targetUserId);
        } catch (PolicyNotFoundException e) {
            return new ResponseEntity<>(gson.toJson(new GenericResponse(e.getMessage())), HttpStatus.NOT_FOUND);
        } catch (MissingCryptoKeyException | InvalidPolicyEnvironmentException e) {
            return badRequest(e.getMessage());
        }

        final List<String> tokens = new ArrayList<>();
        final Map<String, String> decrypted = new HashMap<>();
        final StringBuilder restoredText = new StringBuilder(request.getText().length());
        final Matcher matcher = CRYPTO_TOKEN.matcher(request.getText());
        int restored = 0;
        while (matcher.find()) {
            final String token = matcher.group(1);
            tokens.add(token);
            // A token that does not decrypt maps to null and keeps its place in the text.
            final String original = decrypted.computeIfAbsent(token, t -> {
                try {
                    return Encryption.decrypt(t, crypto);
                } catch (Exception e) {
                    return null;
                }
            });
            if (original != null) {
                restored++;
            }
            matcher.appendReplacement(restoredText, Matcher.quoteReplacement(original != null ? original : matcher.group()));
        }
        matcher.appendTail(restoredText);

        final int failed = tokens.size() - restored;
        if (failed > 0) {
            LOGGER.warn("{} of {} CRYPTO_REPLACE token(s) in a text could not be decrypted.", failed, tokens.size());
        }

        auditEventPublisher.auditEvent(
                requestId,
                AuditLogEvent.REDACTION_REVERSED,
                apiKeyEntity.getUserId(),
                null,
                getClientIpAddress(httpServletRequest),
                "strategy: " + STRATEGY_CRYPTO
                        + ", input: text"
                        + ", requested: " + tokens.size()
                        + ", succeeded: " + restored
                        + ", reason: " + AuditDetails.quote(request.getReason())
                        + ", values: " + AuditDetails.quoteAll(tokens)
                        + (owner != null && !owner.isBlank() ? ", owner: " + targetUserId : "")
        );

        return new ResponseEntity<>(gson.toJson(new ReidentifyTextResponse(restoredText.toString(), tokens.size(),
                restored, failed)), HttpStatus.OK);
    }

    /**
     * The named policy's {@code crypto} settings, refusing an environment variable outside
     * {@code POLICY_ALLOWED_ENV_KEYS} before anything is decrypted.
     */
    private Crypto resolveCrypto(final String policyName, final String userId) {

        final PolicyEntity policyEntity = policyDataService.findOneOrManaged(policyName, userId);
        if (policyEntity == null) {
            throw new PolicyNotFoundException("Policy '" + policyName + "' not found.");
        }

        final Policy policy = PolicyResolver.read(gson, policyEntity.getPolicy());
        if (policy.getCrypto() == null || policy.getCrypto().getKey() == null) {
            throw new MissingCryptoKeyException("Policy '" + policyName + "' has no crypto key configured.");
        }

        final Crypto crypto = policy.getCrypto();
        // getKey() above refuses an environment variable outside POLICY_ALLOWED_ENV_KEYS; so does the IV.
        crypto.getIv();
        return crypto;

    }

    private List<ReidentifyResponse.ReidentifyResult> reidentifyCrypto(
            final ReidentifyRequest request, final String userId) {

        final Crypto crypto = resolveCrypto(request.getPolicyName(), userId);
        final List<ReidentifyResponse.ReidentifyResult> results = new ArrayList<>(request.getValues().size());

        for (final String encryptedValue : request.getValues()) {
            try {
                final String decrypted = Encryption.decrypt(encryptedValue, crypto);
                results.add(new ReidentifyResponse.ReidentifyResult(encryptedValue, decrypted));
            } catch (Exception e) {
                LOGGER.warn("CRYPTO_REPLACE decryption failed for a value: {}", e.getMessage());
                results.add(new ReidentifyResponse.ReidentifyResult(encryptedValue, null, "Decryption failed."));
            }
        }

        return results;
    }

    private List<ReidentifyResponse.ReidentifyResult> reidentifyFpe(
            final ReidentifyRequest request, final String userId) {

        final UserEntity userEntity = userService.findOneById(userId);
        if (userEntity == null) {
            throw new IllegalStateException("User not found.");
        }

        // Preserve the complete policy FPE configuration, as PolicyResolver does for redaction.
        // Account defaults apply only when the policy supplies no FPE object.
        FPE fpe = null;
        if (request.getPolicyName() != null && !request.getPolicyName().isBlank()) {
            final PolicyEntity policyEntity = policyDataService.findOneOrManaged(request.getPolicyName(), userId);
            if (policyEntity == null) {
                throw new PolicyNotFoundException("Policy '" + request.getPolicyName() + "' not found.");
            }
            final Policy policy = PolicyResolver.read(gson, policyEntity.getPolicy());
            fpe = policy.getFpe();
            if (fpe != null) {
                // Refuses an environment variable outside POLICY_ALLOWED_ENV_KEYS before anything is decrypted.
                fpe.getKey();
                fpe.getTweak();
            }
        }

        if (fpe == null) {
            final String fpeKey = userService.ensureFpeKey(userEntity);
            fpe = new FPE(fpeKey, EncryptionService.deriveFpeTweak(fpeKey));
        }

        final List<ReidentifyResponse.ReidentifyResult> results = new ArrayList<>(request.getValues().size());

        for (final String encryptedValue : request.getValues()) {
            try {
                final String decrypted = Encryption.formatPreservingDecrypt(fpe, encryptedValue);
                results.add(new ReidentifyResponse.ReidentifyResult(encryptedValue, decrypted));
            } catch (Exception e) {
                LOGGER.warn("FPE_ENCRYPT_REPLACE decryption failed for a value: {}", e.getMessage());
                results.add(new ReidentifyResponse.ReidentifyResult(encryptedValue, null, "Decryption failed."));
            }
        }

        return results;
    }

    private ResponseEntity<String> badRequest(final String message) {
        return new ResponseEntity<>(gson.toJson(new GenericResponse(message)), HttpStatus.BAD_REQUEST);
    }

    private static class PolicyNotFoundException extends RuntimeException {
        PolicyNotFoundException(final String message) {
            super(message);
        }
    }

    private static class MissingCryptoKeyException extends RuntimeException {
        MissingCryptoKeyException(final String message) {
            super(message);
        }
    }

}
