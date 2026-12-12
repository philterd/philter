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

import ai.philterd.philter.api.exceptions.RestApiExceptions;
import ai.philterd.philter.audit.AuditEventPublisher;
import ai.philterd.philter.data.entities.ApiKeyEntity;
import ai.philterd.philter.data.entities.PendingDocumentEntity;
import ai.philterd.philter.data.entities.UserEntity;
import ai.philterd.philter.data.mongodb.MongoIds;
import ai.philterd.philter.data.services.ApiKeyDataService;
import ai.philterd.philter.data.services.PendingDocumentDataService;
import ai.philterd.philter.data.services.UserService;
import ai.philterd.philter.model.AuditLogEvent;
import ai.philterd.philter.services.cache.ApiKeyCache;
import com.google.gson.Gson;
import ai.philterd.philter.config.AdminAccessConfig;
import ai.philterd.philter.services.encryption.EncryptionService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Collections;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Verifies that the documents endpoints scope every query to the owning user id, not the API key's
 * own id. The test deliberately gives the API key entity a distinct {@code _id} and {@code user_id}
 * so a regression to {@code getId()} would fail.
 */
@ExtendWith(MockitoExtension.class)
class DocumentsApiControllerTest {

    private static final String API_KEY = "sk_abcdefghijklmnopqrstuvwxyz012345";
    private static final String API_KEY_HASH = EncryptionService.hashSha256(API_KEY);
    private static final String AUTH_HEADER = "Bearer " + API_KEY;

    @Mock
    private ApiKeyDataService apiKeyDataService;

    @Mock
    private ApiKeyCache apiKeyCache;

    @Mock
    private PendingDocumentDataService pendingDocumentDataService;

    @Mock
    private AuditEventPublisher auditEventPublisher;

    @Mock
    private UserService userService;

    private String userId;
    private String apiKeyId;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        userId = MongoIds.newId();
        apiKeyId = MongoIds.newId();

        final ApiKeyEntity apiKeyEntity = new ApiKeyEntity();
        apiKeyEntity.setUserId(userId);
        apiKeyEntity.setId(apiKeyId);

        // Keyed by the hash, as production keys it, and load-bearing: a stub keyed any other way
        // authenticates nobody and every test in the class fails on a 401.
        lenient().when(apiKeyCache.containsApiKey(API_KEY_HASH)).thenReturn(true);
        lenient().when(apiKeyCache.get(API_KEY_HASH)).thenReturn(apiKeyEntity);

        final DocumentsApiController controller = new DocumentsApiController(
                apiKeyDataService, apiKeyCache, pendingDocumentDataService, userService, auditEventPublisher, new Gson());

        // Admin cross-user access is opt-in (off by default); enable it for the admin tests here.

        AdminAccessConfig.setOverrideForTesting(true);


        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new RestApiExceptions())
                .build();
    }


        @AfterEach

        void clearAdminAccessOverride() {

            AdminAccessConfig.setOverrideForTesting(null);

        }

    @Test
    void listDocumentsQueriesByOwningUserId() throws Exception {
        when(pendingDocumentDataService.list(eq(userId), org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.any(), eq(0), eq(25)))
                .thenReturn(new ai.philterd.philter.data.services.Listings.Page<>(Collections.emptyList(), 0));

        mockMvc.perform(get("/api/documents").header("Authorization", AUTH_HEADER))
                .andExpect(status().isOk());

        verify(pendingDocumentDataService).list(eq(userId), org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.isNull(), eq(new ai.philterd.philter.data.services.Listings.Sort("submitted_at", true)), eq(0), eq(25));
    }

    @Test
    void listDocumentsPassesTheSearchThrough() throws Exception {
        when(pendingDocumentDataService.list(eq(userId), org.mockito.ArgumentMatchers.isNull(), eq("claim-42"),
                org.mockito.ArgumentMatchers.any(), eq(0), eq(25)))
                .thenReturn(new ai.philterd.philter.data.services.Listings.Page<>(Collections.emptyList(), 0));

        mockMvc.perform(get("/api/documents").header("Authorization", AUTH_HEADER).param("q", "claim-42"))
                .andExpect(status().isOk());

        verify(pendingDocumentDataService).list(eq(userId), org.mockito.ArgumentMatchers.isNull(), eq("claim-42"),
                org.mockito.ArgumentMatchers.any(), eq(0), eq(25));
    }

    @Test
    void listDocumentsFiltersByStatusAndReportsTheTotal() throws Exception {
        final PendingDocumentEntity failed = new PendingDocumentEntity();
        failed.setDocumentId("doc-failed");
        failed.setFileName("claim.pdf");
        failed.setStatus(PendingDocumentEntity.STATUS_FAILED);
        when(pendingDocumentDataService.list(eq(userId), eq("FAILED"), org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.any(), eq(0), eq(25)))
                .thenReturn(new ai.philterd.philter.data.services.Listings.Page<>(List.of(failed), 4));

        final String body = mockMvc.perform(get("/api/documents").header("Authorization", AUTH_HEADER)
                        .param("status", "failed").param("sort", "fileName"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        org.junit.jupiter.api.Assertions.assertTrue(body.contains("\"total\":4"), body);
        org.junit.jupiter.api.Assertions.assertTrue(body.startsWith("{\"documents\":[{\"type\":\"redaction\",\"fileName\":\"claim.pdf\""), body);
        verify(pendingDocumentDataService).list(eq(userId), eq("FAILED"), org.mockito.ArgumentMatchers.isNull(), eq(new ai.philterd.philter.data.services.Listings.Sort("file_name", false)), eq(0), eq(25));

        mockMvc.perform(get("/api/documents").header("Authorization", AUTH_HEADER).param("status", "lost"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/documents").header("Authorization", AUTH_HEADER).param("sort", "size"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void getStatusQueriesByOwningUserId() throws Exception {
        final String documentId = "doc-1";
        final PendingDocumentEntity entity = new PendingDocumentEntity();
        entity.setDocumentId(documentId);
        entity.setStatus(PendingDocumentEntity.STATUS_PENDING);
        when(pendingDocumentDataService.findOneByDocumentIdAndUserId(documentId, userId)).thenReturn(entity);

        final String body = mockMvc.perform(get("/api/documents/" + documentId + "/status").header("Authorization", AUTH_HEADER))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        org.junit.jupiter.api.Assertions.assertTrue(body.contains("\"type\":\"redaction\""), body);
        verify(pendingDocumentDataService).findOneByDocumentIdAndUserId(documentId, userId);
    }

    @Test
    void downloadQueriesByOwningUserId() throws Exception {
        final String documentId = "doc-2";
        final PendingDocumentEntity entity = new PendingDocumentEntity();
        entity.setDocumentId(documentId);
        entity.setStatus(PendingDocumentEntity.STATUS_COMPLETE);
        entity.setOutputMimeType("application/pdf");
        entity.setOutput("redacted".getBytes());
        when(pendingDocumentDataService.findOneByDocumentIdAndUserId(documentId, userId)).thenReturn(entity);

        mockMvc.perform(get("/api/documents/" + documentId).header("Authorization", AUTH_HEADER))
                .andExpect(status().isOk());

        verify(pendingDocumentDataService).findOneByDocumentIdAndUserId(documentId, userId);
        // The download is audited against the owning user, not the API key id.
        verify(auditEventPublisher).auditEvent(eq(documentId), eq(AuditLogEvent.REDACTED_FILE_DOWNLOAD),
                eq(userId), eq(null), eq(null), contains(documentId));
    }

    @Test
    void aDocumentNotCheckedSaysSoOnItsStatusAndDownload() throws Exception {
        final String documentId = "doc-not-checked";
        final PendingDocumentEntity entity = new PendingDocumentEntity();
        entity.setDocumentId(documentId);
        entity.setStatus(PendingDocumentEntity.STATUS_COMPLETE);
        entity.setOutputMimeType("application/pdf");
        entity.setOutput("redacted".getBytes());
        entity.setLeftovers(ai.philterd.philter.services.filtering.ResultHeaders.NOT_CHECKED);
        when(pendingDocumentDataService.findOneByDocumentIdAndUserId(documentId, userId)).thenReturn(entity);

        for (final String path : List.of("/api/documents/" + documentId + "/status", "/api/documents/" + documentId)) {
            mockMvc.perform(get(path).header("Authorization", AUTH_HEADER))
                    .andExpect(status().isOk())
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
                            .string("X-Philter-Leftovers", "not-checked"))
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
                            .doesNotExist("X-Philter-Review"));
        }
    }

    @Test
    void aDocumentWithWarningsReportsThemOnItsStatusAndDownload() throws Exception {
        final String documentId = "doc-warnings";
        final PendingDocumentEntity entity = new PendingDocumentEntity();
        entity.setDocumentId(documentId);
        entity.setStatus(PendingDocumentEntity.STATUS_COMPLETE);
        entity.setOutputMimeType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        entity.setOutput("redacted".getBytes());
        entity.setLeftovers("1");
        entity.setWarnings("2");
        when(pendingDocumentDataService.findOneByDocumentIdAndUserId(documentId, userId)).thenReturn(entity);

        for (final String path : List.of("/api/documents/" + documentId + "/status", "/api/documents/" + documentId)) {
            mockMvc.perform(get(path).header("Authorization", AUTH_HEADER))
                    .andExpect(status().isOk())
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
                            .string("X-Philter-Warnings", "2"))
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
                            .string("X-Philter-Review", "leftovers, warnings"));
        }
    }

    @Test
    void deleteQueriesByOwningUserId() throws Exception {
        final String documentId = "doc-3";
        when(pendingDocumentDataService.deleteByDocumentIdAndUserId(documentId, userId)).thenReturn(1L);

        mockMvc.perform(delete("/api/documents/" + documentId).header("Authorization", AUTH_HEADER))
                .andExpect(status().isNoContent());

        verify(pendingDocumentDataService).deleteByDocumentIdAndUserId(documentId, userId);
        verify(auditEventPublisher).auditEvent(eq(documentId), eq(AuditLogEvent.REDACTED_FILE_DELETED),
                eq(userId), eq(null), eq(null), contains(documentId));
    }

    // ----- Admin cross-user access via the owner parameter -----

    @Test
    void adminCanListAnotherUsersDocumentsViaOwner() throws Exception {
        final String otherUser = MongoIds.newId();
        final UserEntity admin = new UserEntity();
        admin.setId(userId);
        admin.setRole("admin");
        when(userService.findOneById(userId)).thenReturn(admin);
        final UserEntity owner = new UserEntity();
        owner.setId(otherUser);
        owner.setEmail("other@example.com");
        when(userService.findAnyByUsername("other@example.com")).thenReturn(owner);
        when(pendingDocumentDataService.list(eq(otherUser), org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.any(), eq(0), eq(25)))
                .thenReturn(new ai.philterd.philter.data.services.Listings.Page<>(Collections.emptyList(), 0));

        mockMvc.perform(get("/api/documents").header("Authorization", AUTH_HEADER)
                        .param("owner", "other@example.com"))
                .andExpect(status().isOk());

        verify(pendingDocumentDataService).list(eq(otherUser), org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.isNull(), eq(new ai.philterd.philter.data.services.Listings.Sort("submitted_at", true)), eq(0), eq(25));
    }

    @Test
    void nonAdminNamingAnotherOwnerGets404() throws Exception {
        final String otherUser = MongoIds.newId();
        final UserEntity owner = new UserEntity();
        owner.setId(otherUser);
        owner.setEmail("other@example.com");
        when(userService.findAnyByUsername("other@example.com")).thenReturn(owner);
        final UserEntity caller = new UserEntity();
        caller.setId(userId);
        caller.setRole("user");
        when(userService.findOneById(userId)).thenReturn(caller);

        mockMvc.perform(get("/api/documents").header("Authorization", AUTH_HEADER)
                        .param("owner", "other@example.com"))
                .andExpect(status().isNotFound());
    }

    // ----- Cross-user isolation: a plain request (no owner) can never reach another user's document -----
    //
    // The caller (userId) asks for a document that belongs to a different user. Because the lookup is
    // scoped to the caller's id, it finds nothing and the endpoint returns 404 — the document's
    // existence is never revealed and the owning user's id is never queried. A regression that scoped
    // by the API key's _id, or dropped the user_id from the query, would turn these into 200s.

    @Test
    void getStatusOfAnotherUsersDocumentReturns404() throws Exception {
        final String documentId = "doc-owned-by-other";
        // The caller's scoped lookup finds nothing (the document belongs to someone else).
        when(pendingDocumentDataService.findOneByDocumentIdAndUserId(documentId, userId)).thenReturn(null);

        mockMvc.perform(get("/api/documents/" + documentId + "/status").header("Authorization", AUTH_HEADER))
                .andExpect(status().isNotFound());

        verify(pendingDocumentDataService).findOneByDocumentIdAndUserId(documentId, userId);
    }

    @Test
    void downloadingAnotherUsersDocumentReturns404() throws Exception {
        final String documentId = "doc-owned-by-other";
        when(pendingDocumentDataService.findOneByDocumentIdAndUserId(documentId, userId)).thenReturn(null);

        mockMvc.perform(get("/api/documents/" + documentId).header("Authorization", AUTH_HEADER))
                .andExpect(status().isNotFound());

        // The query is scoped to the caller only; the owning user's bytes are never audited or returned.
        verify(pendingDocumentDataService).findOneByDocumentIdAndUserId(documentId, userId);
        verify(auditEventPublisher, never()).auditEvent(any(), eq(AuditLogEvent.REDACTED_FILE_DOWNLOAD),
                any(), any(), any(), any());
    }

    @Test
    void deletingAnotherUsersDocumentReturns404() throws Exception {
        final String documentId = "doc-owned-by-other";
        // A caller-scoped delete matches nothing.
        when(pendingDocumentDataService.deleteByDocumentIdAndUserId(documentId, userId)).thenReturn(0L);

        mockMvc.perform(delete("/api/documents/" + documentId).header("Authorization", AUTH_HEADER))
                .andExpect(status().isNotFound());

        verify(pendingDocumentDataService).deleteByDocumentIdAndUserId(documentId, userId);
        verify(auditEventPublisher, never()).auditEvent(any(), eq(AuditLogEvent.REDACTED_FILE_DELETED),
                any(), any(), any(), any());
    }

    @Test
    void failedStatusExposesErrorAndCapturedConfigurationHash() throws Exception {
        var job = new PendingDocumentEntity(); job.setDocumentId("failed");
        job.setStatus(PendingDocumentEntity.STATUS_FAILED); job.setErrorMessage("Unable to parse PDF.");
        job.setEffectiveHash("config-hash");
        when(pendingDocumentDataService.findOneByDocumentIdAndUserId("failed", userId)).thenReturn(job);
        mockMvc.perform(get("/api/documents/failed/status").header("Authorization", AUTH_HEADER))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.error").value("Unable to parse PDF."))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.effectiveConfigurationHash").value("config-hash"));
    }

}
