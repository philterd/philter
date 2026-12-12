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
package ai.philterd.philter.data.contract;

import ai.philterd.philter.data.RecordIds;
import ai.philterd.philter.data.entities.PendingDocumentEntity;
import ai.philterd.philter.data.services.Listings;
import ai.philterd.philter.data.services.PendingDocumentDataService;
import ai.philterd.philter.data.services.PolicyVersionDataService;
import ai.philterd.philter.data.services.QueueCapacityException;
import ai.philterd.philter.testutil.CountingEncryptionService;
import ai.philterd.philter.testutil.TestEncryptionService;
import ai.philterd.philter.utils.EnvUtils;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mockStatic;

/** The guarantees of {@link PendingDocumentDataService}. */
public interface PendingDocumentDataServiceContract extends StorageContract {

    private String submit(final String owner, final byte[] input) {
        final PendingDocumentEntity job = new PendingDocumentEntity();
        job.setUserId(owner);
        job.setDocumentId(RecordIds.newId());
        job.setStatus(PendingDocumentEntity.STATUS_PENDING);
        job.setSubmittedAt(new Date());
        job.setInput(input);
        storage().pendingDocuments().save(job);
        return job.getDocumentId();
    }

    /** A time after every lease taken now has run out. */
    private Date afterTheLease() {
        return new Date(System.currentTimeMillis() + 2 * storage().pendingDocuments().getClaimLeaseMillis());
    }

    @Test
    default void pendingDocumentConcurrentWorkersClaimEachDocumentOnce() throws Exception {
        final String owner = RecordIds.newId();
        for (int i = 0; i < 3; i++) {
            submit(owner, new byte[]{1});
        }
        final List<PendingDocumentEntity> claims = StorageContract.concurrently(8,
                () -> storage().anotherInstance().pendingDocuments().claimNextPending("worker"));
        final List<String> claimed = claims.stream().filter(Objects::nonNull).map(PendingDocumentEntity::getId).toList();
        assertEquals(3, claimed.size());
        assertEquals(3, Set.copyOf(claimed).size());
    }

    @Test
    default void pendingDocumentAnExpiredLeaseCanBeClaimedAgainAndTheOldClaimIsFenced() {
        final String owner = RecordIds.newId();
        submit(owner, new byte[]{1});
        final PendingDocumentEntity first = storage().pendingDocuments().claimNextPending("first");
        assertNull(storage().pendingDocuments().claimNextPending("second"));
        assertEquals(1, storage().anotherInstance().pendingDocuments().reclaimStuckJobs(afterTheLease(), 3));
        final PendingDocumentEntity second = storage().anotherInstance().pendingDocuments().claimNextPending("second");
        assertNotNull(second);
        assertEquals(first.getId(), second.getId());
        // The worker whose lease was taken over can no longer write.
        assertFalse(storage().pendingDocuments().beginPublication(first.getId(), first.getClaimToken()));
        assertFalse(storage().pendingDocuments().markComplete(first.getId(), owner, first.getClaimToken(), new byte[]{0}));
        assertTrue(storage().pendingDocuments().beginPublication(second.getId(), second.getClaimToken()));
        assertTrue(storage().pendingDocuments().markComplete(second.getId(), owner, second.getClaimToken(), new byte[]{9}));
        assertArrayEquals(new byte[]{9},
                storage().pendingDocuments().findOneByDocumentIdAndUserId(first.getDocumentId(), owner).getOutput());
    }

    @Test
    default void pendingDocumentFinishedDocumentsAreNeverClaimed() {
        final String owner = RecordIds.newId();
        submit(owner, new byte[]{1});
        submit(owner, new byte[]{2});
        final PendingDocumentEntity completed = storage().pendingDocuments().claimNextPending("worker");
        assertTrue(storage().pendingDocuments().beginPublication(completed.getId(), completed.getClaimToken()));
        assertTrue(storage().pendingDocuments().markComplete(completed.getId(), owner, completed.getClaimToken(), new byte[]{9}));
        final PendingDocumentEntity failed = storage().pendingDocuments().claimNextPending("worker");
        assertTrue(storage().pendingDocuments().markFailed(failed.getId(), failed.getClaimToken(), "failed"));
        assertEquals(0, storage().pendingDocuments().reclaimStuckJobs(afterTheLease(), 3));
        assertNull(storage().pendingDocuments().claimNextPending("worker"));
    }

    @Test
    default void pendingDocumentInputsAndOutputsReadBackUnchanged() {
        final String owner = RecordIds.newId();
        final byte[] input = new byte[256];
        for (int i = 0; i < input.length; i++) {
            input[i] = (byte) i;
        }
        final String documentId = submit(owner, input);
        final PendingDocumentDataService other = storage().anotherInstance().pendingDocuments();
        assertArrayEquals(input, other.findOneByDocumentIdAndUserId(documentId, owner).getInput());
        final PendingDocumentEntity claim = other.claimNextPending("worker");
        assertArrayEquals(input, claim.getInput());
        assertTrue(other.beginPublication(claim.getId(), claim.getClaimToken()));
        assertTrue(other.markComplete(claim.getId(), owner, claim.getClaimToken(), input));
        assertArrayEquals(input, storage().pendingDocuments().findOneByDocumentIdAndUserId(documentId, owner).getOutput());
    }

    @Test
    default void pendingDocumentAResultReportIsKeptWithTheDocument() {
        final String owner = RecordIds.newId();
        final String reported = submit(owner, new byte[]{1});
        final PendingDocumentEntity claim = storage().pendingDocuments().claimNextPending("worker");
        assertTrue(storage().pendingDocuments().beginPublication(claim.getId(), claim.getClaimToken()));
        assertTrue(storage().pendingDocuments().markComplete(claim.getId(), owner, claim.getClaimToken(), new byte[]{9},
                new PendingDocumentDataService.ResultReport("2", null, "1")));
        final String plain = submit(owner, new byte[]{2});
        final PendingDocumentEntity next = storage().pendingDocuments().claimNextPending("worker");
        assertTrue(storage().pendingDocuments().beginPublication(next.getId(), next.getClaimToken()));
        assertTrue(storage().pendingDocuments().markComplete(next.getId(), owner, next.getClaimToken(), new byte[]{9}));

        // Read by another instance, as after a restart.
        final PendingDocumentDataService other = storage().anotherInstance().pendingDocuments();
        final PendingDocumentEntity read = other.findOneByDocumentIdAndUserId(reported, owner);
        assertEquals("2", read.getLeftovers());
        assertEquals("1", read.getWarnings());
        assertNull(other.findOneByDocumentIdAndUserId(plain, owner).getWarnings());
    }

    @Test
    default void pendingDocumentListingsCountAndPageWithoutRepeats() {
        final String owner = RecordIds.newId();
        for (int i = 0; i < 5; i++) {
            submit(owner, new byte[]{1});
        }
        submit(RecordIds.newId(), new byte[]{1});
        assertEquals(5, storage().pendingDocuments().list(owner, null, null, new Listings.Sort("submitted_at", false), 0, 1).total());
        final Set<String> seen = new HashSet<>();
        for (int offset = 0; offset < 5; offset += 2) {
            storage().pendingDocuments().list(owner, null, null, new Listings.Sort("submitted_at", false), offset, 2).items()
                    .forEach(job -> assertTrue(seen.add(job.getDocumentId())));
        }
        assertEquals(5, seen.size());
    }

    private PendingDocumentEntity job(final String owner, final int size) {
        final PendingDocumentEntity job = new PendingDocumentEntity();
        job.setUserId(owner);
        job.setDocumentId(RecordIds.newId());
        job.setStatus(PendingDocumentEntity.STATUS_PENDING);
        job.setSubmittedAt(new Date());
        job.setInput(new byte[size]);
        return job;
    }

    @Test
    default void pendingDocumentASupersededClaimCanNeverFinishTheDocument() {
        final AtomicLong time = new AtomicLong(System.currentTimeMillis());
        final PendingDocumentDataService first = storage().pendingDocumentsAt(time::get);
        final PendingDocumentDataService second = storage().anotherInstance().pendingDocumentsAt(time::get);
        final String owner = RecordIds.newId();
        first.save(job(owner, 1));
        final PendingDocumentEntity old = first.claimNextPending("same-worker");

        time.addAndGet(first.getClaimLeaseMillis());
        assertFalse(first.beginPublication(old.getId(), old.getClaimToken()), "the lease is over");
        assertFalse(first.renewClaim(old.getId(), old.getClaimToken()));
        assertFalse(first.markFailed(old.getId(), old.getClaimToken(), "expired"));
        assertEquals(1, second.reclaimStuckJobs(new Date(time.get()), 3));
        final PendingDocumentEntity current = second.claimNextPending("same-worker");
        assertNotEquals(old.getClaimToken(), current.getClaimToken(), "a new claim, even for the same worker id");

        assertFalse(first.beginPublication(old.getId(), old.getClaimToken()));
        assertFalse(first.markComplete(old.getId(), owner, old.getClaimToken(), new byte[]{0}));
        assertTrue(second.beginPublication(current.getId(), current.getClaimToken()));
        assertTrue(second.markComplete(current.getId(), owner, current.getClaimToken(), new byte[]{9}));
        assertFalse(first.markFailed(old.getId(), old.getClaimToken(), "late failure"));
        assertFalse(second.markFailed(current.getId(), current.getClaimToken(), "duplicate"));
        assertFalse(second.markComplete(current.getId(), owner, current.getClaimToken(), new byte[]{0}));
        assertArrayEquals(new byte[]{9}, first.findOneByDocumentIdAndUserId(old.getDocumentId(), owner).getOutput());
    }

    @Test
    default void pendingDocumentRenewingAClaimKeepsASlowDocumentOwned() {
        final AtomicLong time = new AtomicLong(System.currentTimeMillis());
        final PendingDocumentDataService worker = storage().pendingDocumentsAt(time::get);
        final PendingDocumentDataService other = storage().anotherInstance().pendingDocumentsAt(time::get);
        final String owner = RecordIds.newId();
        worker.save(job(owner, 1));
        final PendingDocumentEntity claim = worker.claimNextPending("worker");
        final long step = worker.getClaimLeaseMillis() / 2;
        for (int i = 0; i < 10; i++) {
            time.addAndGet(step);
            assertTrue(worker.renewClaim(claim.getId(), claim.getClaimToken()));
            assertEquals(0, other.reclaimStuckJobs(new Date(time.get()), 3), "a renewed claim is not stuck");
        }
        assertTrue(worker.beginPublication(claim.getId(), claim.getClaimToken()));
        assertTrue(worker.markComplete(claim.getId(), owner, claim.getClaimToken(), new byte[]{9}));
    }

    @Test
    default void pendingDocumentAPublishingDocumentIsNeverReclaimedOrFailedByAnotherWorker() {
        final AtomicLong time = new AtomicLong(System.currentTimeMillis());
        final PendingDocumentDataService worker = storage().pendingDocumentsAt(time::get);
        final PendingDocumentDataService other = storage().anotherInstance().pendingDocumentsAt(time::get);
        final String owner = RecordIds.newId();
        worker.save(job(owner, 1));
        final PendingDocumentEntity claim = worker.claimNextPending("worker");
        assertFalse(worker.markComplete(claim.getId(), owner, claim.getClaimToken(), new byte[]{9}), "publication comes first");
        assertTrue(worker.beginPublication(claim.getId(), claim.getClaimToken()));
        assertFalse(worker.beginPublication(claim.getId(), claim.getClaimToken()), "publication begins once");

        time.addAndGet(100 * worker.getClaimLeaseMillis());
        assertEquals(0, other.reclaimStuckJobs(new Date(time.get()), 0));
        assertNull(other.claimNextPending("other"));
        assertFalse(other.markFailed(claim.getId(), "another-token", "failure"));
        assertTrue(worker.markComplete(claim.getId(), owner, claim.getClaimToken(), new byte[]{9}));
    }

    @Test
    default void pendingDocumentAFailedDocumentCanNeverComplete() {
        final String owner = RecordIds.newId();
        submit(owner, new byte[]{1});
        final PendingDocumentEntity claim = storage().pendingDocuments().claimNextPending("worker");
        assertTrue(storage().pendingDocuments().beginPublication(claim.getId(), claim.getClaimToken()));
        assertTrue(storage().pendingDocuments().markFailed(claim.getId(), claim.getClaimToken(), "failed publication"));
        assertFalse(storage().pendingDocuments().markComplete(claim.getId(), owner, claim.getClaimToken(), new byte[]{9}));
        assertFalse(storage().pendingDocuments().markFailed(claim.getId(), claim.getClaimToken(), "duplicate"));
        assertEquals(PendingDocumentEntity.STATUS_FAILED, storage().anotherInstance().pendingDocuments()
                .findOneByDocumentIdAndUserId(claim.getDocumentId(), owner).getStatus());
    }

    @Test
    default void pendingDocumentReclaimingAndPublishingHaveExactlyOneWinner() throws Exception {
        final String owner = RecordIds.newId();
        for (int iteration = 0; iteration < 20; iteration++) {
            submit(owner, new byte[]{1});
            final PendingDocumentEntity claim = storage().pendingDocuments().claimNextPending("worker");
            final AtomicInteger next = new AtomicInteger();
            // The reclaimer's clock reaches the lease's end while the publisher still sees it live.
            final List<Long> outcome = StorageContract.concurrently(2, () -> next.getAndIncrement() == 0
                    ? (storage().pendingDocuments().beginPublication(claim.getId(), claim.getClaimToken()) ? 1L : 0L)
                    : storage().anotherInstance().pendingDocuments().reclaimStuckJobs(claim.getClaimExpiresAt(), 3));
            assertEquals(1, outcome.get(0) + outcome.get(1), "publication or reclaim, never both or neither");
            if (!storage().pendingDocuments().markFailed(claim.getId(), claim.getClaimToken(), "finished")) {
                final PendingDocumentEntity replacement = storage().pendingDocuments().claimNextPending("replacement");
                assertNotNull(replacement);
                assertTrue(storage().pendingDocuments().markFailed(replacement.getId(), replacement.getClaimToken(), "finished"));
            }
        }
    }

    @Test
    default void pendingDocumentADocumentAbandonedTooOftenFailsAndIsStillNotified() {
        final AtomicLong time = new AtomicLong(System.currentTimeMillis());
        final PendingDocumentDataService jobs = storage().pendingDocumentsAt(time::get);
        final String owner = RecordIds.newId();
        jobs.save(job(owner, 1));
        for (int reclaim = 0; reclaim < 2; reclaim++) {
            assertNotNull(jobs.claimNextPending("worker that dies"));
            time.addAndGet(2 * jobs.getClaimLeaseMillis());
            assertEquals(1, jobs.reclaimStuckJobs(new Date(time.get()), 2));
        }
        assertNotNull(jobs.claimNextPending("worker that dies"));
        time.addAndGet(2 * jobs.getClaimLeaseMillis());
        assertEquals(0, jobs.reclaimStuckJobs(new Date(time.get()), 2), "past the limit it is not returned to the queue");
        assertNull(jobs.claimNextPending("worker"));

        final List<PendingDocumentEntity> notifications = storage().anotherInstance().pendingDocuments().pendingNotifications(10);
        assertEquals(1, notifications.size(), "its owner is still told");
        assertEquals(PendingDocumentEntity.STATUS_FAILED, notifications.get(0).getStatus());
    }

    @Test
    default void pendingDocumentAFinishedDocumentIsKeptUntilItsOwnerHasBeenNotified() {
        final String owner = RecordIds.newId();
        final String documentId = submit(owner, new byte[]{1});
        final PendingDocumentEntity claim = storage().pendingDocuments().claimNextPending("worker");
        assertTrue(storage().pendingDocuments().beginPublication(claim.getId(), claim.getClaimToken()));
        assertTrue(storage().pendingDocuments().markComplete(claim.getId(), owner, claim.getClaimToken(), new byte[]{9}));

        assertEquals(List.of(claim.getId()), storage().pendingDocuments().pendingNotifications(10).stream()
                .map(PendingDocumentEntity::getId).toList());
        final QueueCapacityException refused = assertThrows(QueueCapacityException.class,
                () -> storage().pendingDocuments().deleteByDocumentIdAndUserId(documentId, owner));
        assertEquals(409, refused.getStatus(), "not deleted while its notification is pending");

        storage().pendingDocuments().recordNotificationAttempt(claim.getId());
        assertEquals(1, storage().pendingDocuments().pendingNotifications(10).size(), "an attempt is not an acknowledgement");
        storage().anotherInstance().pendingDocuments().acknowledgeNotification(claim.getId());
        storage().pendingDocuments().acknowledgeNotification(claim.getId());
        assertTrue(storage().pendingDocuments().pendingNotifications(10).isEmpty());
        assertEquals(1, storage().pendingDocuments().deleteByDocumentIdAndUserId(documentId, owner));
        assertNull(storage().pendingDocuments().findOneByDocumentIdAndUserId(documentId, owner));
    }

    @Test
    default void pendingDocumentAProcessingDocumentIsNotDeleted() {
        final String owner = RecordIds.newId();
        final String documentId = submit(owner, new byte[]{1});
        final PendingDocumentEntity claim = storage().pendingDocuments().claimNextPending("worker");

        final QueueCapacityException processing = assertThrows(QueueCapacityException.class,
                () -> storage().pendingDocuments().deleteByDocumentIdAndUserId(documentId, owner));
        assertEquals(409, processing.getStatus(), "not deleted while a worker holds it");
        assertTrue(storage().pendingDocuments().beginPublication(claim.getId(), claim.getClaimToken()),
                "the worker can still publish its result");

        final QueueCapacityException publishing = assertThrows(QueueCapacityException.class,
                () -> storage().anotherInstance().pendingDocuments().deleteByDocumentIdAndUserId(documentId, owner));
        assertEquals(409, publishing.getStatus(), "nor while it publishes, from any instance");
        assertTrue(storage().pendingDocuments().markComplete(claim.getId(), owner, claim.getClaimToken(), new byte[]{9}));

        storage().pendingDocuments().acknowledgeNotification(claim.getId());
        assertEquals(1, storage().pendingDocuments().deleteByDocumentIdAndUserId(documentId, owner),
                "deleted once it has finished");
        assertNull(storage().pendingDocuments().findOneByDocumentIdAndUserId(documentId, owner));
    }

    @Test
    default void pendingDocumentTheQueueLimitsAreEnforcedAndOwnersTakeTurns() {
        try (MockedStatic<EnvUtils> env = mockStatic(EnvUtils.class, CALLS_REAL_METHODS)) {
            env.when(() -> EnvUtils.getInt("ASYNC_QUEUE_MAX_USER_JOBS", 32)).thenReturn(2);
            env.when(() -> EnvUtils.getLong("ASYNC_QUEUE_MAX_USER_BYTES", 256L * 1024 * 1024)).thenReturn(20L);
            final PendingDocumentDataService jobs = storage().pendingDocumentsAt(System::currentTimeMillis);
            final String owner = RecordIds.newId();
            jobs.save(job(owner, 10));
            jobs.save(job(owner, 10));
            assertEquals(429, assertThrows(QueueCapacityException.class, () -> jobs.save(job(owner, 10))).getStatus());

            final String other = RecordIds.newId();
            jobs.save(job(other, 10));
            final PendingDocumentEntity first = jobs.claimNextPending("worker");
            assertEquals(owner, first.getUserId());
            assertEquals(other, jobs.claimNextPending("worker").getUserId(),
                    "another owner runs before the first owner's second document");

            assertTrue(jobs.markFailed(first.getId(), first.getClaimToken(), "test"));
            jobs.save(job(owner, 10));
            assertEquals(429, assertThrows(QueueCapacityException.class, () -> jobs.save(job(RecordIds.newId(), 21)))
                    .getStatus(), "too large for any owner's share");
            assertEquals(3, jobs.queueStats(null).jobs());
            assertEquals(30, jobs.queueStats(null).bytes());
        }
    }

    private PendingDocumentEntity keyed(final String owner, final String fairnessKey) {
        final PendingDocumentEntity job = job(owner, 1);
        job.setFairnessKey(fairnessKey);
        return job;
    }

    /** Claims every pending document, and returns each one's owner and key in the order they were claimed. */
    private List<String> claimAll(final PendingDocumentDataService jobs, final String... owners) {
        final List<String> claimed = new ArrayList<>();
        for (PendingDocumentEntity next = jobs.claimNextPending("worker"); next != null; next = jobs.claimNextPending("worker")) {
            claimed.add(List.of(owners).indexOf(next.getUserId()) + ":" + next.getFairnessKey());
        }
        return claimed;
    }

    @Test
    default void pendingDocumentFairnessKeysOfOneOwnerTakeTurns() {
        final PendingDocumentDataService jobs = storage().pendingDocuments();
        final String owner = RecordIds.newId();
        for (final String key : List.of("a", "a", "a", "b", "b")) {
            jobs.save(keyed(owner, key));
        }
        assertEquals(List.of("0:a", "0:b", "0:a", "0:b", "0:a"), claimAll(jobs, owner));
    }

    @Test
    default void pendingDocumentDocumentsWithoutAFairnessKeyAreClaimedInSubmissionOrder() {
        final PendingDocumentDataService jobs = storage().pendingDocuments();
        final String owner = RecordIds.newId();
        final List<String> submitted = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            final PendingDocumentEntity job = job(owner, 1);
            jobs.save(job);
            submitted.add(job.getDocumentId());
        }
        final List<String> claimed = new ArrayList<>();
        for (PendingDocumentEntity next = jobs.claimNextPending("worker"); next != null; next = jobs.claimNextPending("worker")) {
            assertNull(next.getFairnessKey());
            claimed.add(next.getDocumentId());
        }
        assertEquals(submitted, claimed);
    }

    @Test
    default void pendingDocumentFairnessKeysDoNotChangeHowOwnersShareTheQueue() {
        final PendingDocumentDataService jobs = storage().pendingDocuments();
        final String keyed = RecordIds.newId();
        final String plain = RecordIds.newId();
        jobs.save(keyed(keyed, "a"));
        jobs.save(keyed(keyed, "a"));
        jobs.save(keyed(keyed, "b"));
        jobs.save(job(plain, 1));
        jobs.save(job(plain, 1));
        // Without keys the owners would go 0, 1, 0, 1, 0. The keys reorder only the first owner's own documents.
        assertEquals(List.of("0:a", "1:null", "0:b", "1:null", "0:a"), claimAll(jobs, keyed, plain));
    }

    @Test
    default void pendingDocumentATextOutputRequestIsKeptWithTheDocument() {
        final PendingDocumentDataService jobs = storage().pendingDocuments();
        final String owner = RecordIds.newId();
        final PendingDocumentEntity asText = job(owner, 10);
        asText.setOutputMimeType("application/json");
        asText.setTextMetadata(true);
        jobs.save(asText);
        final PendingDocumentEntity asDocument = job(owner, 10);
        asDocument.setOutputMimeType("application/pdf");
        jobs.save(asDocument);

        final PendingDocumentEntity read = jobs.findOneByDocumentIdAndUserId(asText.getDocumentId(), owner);
        assertEquals("application/json", read.getOutputMimeType());
        assertTrue(read.isTextMetadata());
        assertFalse(jobs.findOneByDocumentIdAndUserId(asDocument.getDocumentId(), owner).isTextMetadata());
        assertTrue(jobs.claimNextPending("worker").isTextMetadata(), "the worker reads it from its claim");
    }

    @Test
    default void pendingDocumentAFairnessKeyIsKeptWithTheDocument() {
        final PendingDocumentDataService jobs = storage().pendingDocuments();
        final String owner = RecordIds.newId();
        final PendingDocumentEntity job = keyed(owner, "reviewer-42");
        jobs.save(job);
        assertEquals("reviewer-42", jobs.findOneByDocumentIdAndUserId(job.getDocumentId(), owner).getFairnessKey());
        assertEquals("reviewer-42", jobs.claimNextPending("worker").getFairnessKey());
    }

    @Test
    default void pendingDocumentConcurrentSubmissionsNeverExceedTheQueueLimits() throws Exception {
        try (MockedStatic<EnvUtils> env = mockStatic(EnvUtils.class, CALLS_REAL_METHODS)) {
            env.when(() -> EnvUtils.getInt("ASYNC_QUEUE_MAX_JOBS", 256)).thenReturn(2);
            env.when(() -> EnvUtils.getInt("ASYNC_QUEUE_MAX_USER_JOBS", 32)).thenReturn(1);
            final List<PendingDocumentDataService> instances = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                instances.add((i % 2 == 0 ? storage() : storage().anotherInstance()).pendingDocumentsAt(System::currentTimeMillis));
            }
            final String full = RecordIds.newId();
            instances.get(0).save(job(full, 1));
            final AtomicInteger next = new AtomicInteger();
            final List<Integer> statuses = StorageContract.concurrently(8, () -> {
                final int i = next.getAndIncrement();
                try {
                    instances.get(i).save(job(i == 0 ? full : RecordIds.newId(), 1));
                    return 200;
                } catch (final QueueCapacityException refused) {
                    return refused.getStatus();
                }
            });
            assertTrue(instances.get(0).queueStats(null).jobs() <= 2, "the global limit holds: " + statuses);
            assertEquals(1, instances.get(0).queueStats(full).jobs(), "the owner's limit holds");
            assertEquals(1, statuses.stream().filter(status -> status == 200).count(), statuses.toString());
        }
    }

    @Test
    default void pendingDocumentASubmissionEncryptsEachSecretOnce() {
        final CountingEncryptionService encryption = new CountingEncryptionService(new TestEncryptionService());
        final PendingDocumentEntity job = job(RecordIds.newId(), 1024);
        job.setEffectiveJson("{\"identifiers\":{}}");
        job.setEffectiveHash(PolicyVersionDataService.contentHash(job.getEffectiveJson()));
        storage().pendingDocumentsEncryptingWith(encryption).save(job);
        assertEquals(2, encryption.encryptions(), "the input and the resolved configuration, once each, kept with the job "
                + "and in its snapshot");
    }

    private static byte[] bytes(final String text) {
        return text.getBytes(java.nio.charset.StandardCharsets.UTF_8);
    }

    @Test
    default void pendingDocumentInputAndOutputAreEncryptedAtRest() {
        final String owner = RecordIds.newId();
        final byte[] input = bytes("Patient Jane Roe, SSN 123-45-6789, submitted for redaction.");
        final String documentId = submit(owner, input);
        assertFalse(storage().storageContainsBytes(input), "the submitted document is not stored readably");
        assertFalse(storage().storageContains("123-45-6789"));

        final PendingDocumentDataService jobs = storage().pendingDocuments();
        final PendingDocumentEntity claim = jobs.claimNextPending("worker");
        assertTrue(jobs.beginPublication(claim.getId(), claim.getClaimToken()));
        final byte[] output = bytes("Patient [REDACTED], SSN [REDACTED], redacted output 7f3a.");
        assertTrue(jobs.markComplete(claim.getId(), owner, claim.getClaimToken(), output));
        assertFalse(storage().storageContainsBytes(output), "the redacted document is not stored readably");
        assertArrayEquals(output, jobs.findOneByDocumentIdAndUserId(documentId, owner).getOutput());
    }

    @Test
    default void pendingDocumentDeletingADocumentRemovesWhatItHolds() {
        // Stored as is, so a copy left behind would be found in the raw storage.
        final PendingDocumentDataService jobs = storage().pendingDocumentsEncryptingWith(
                new ai.philterd.philter.testutil.PlaintextEncryptionService());
        final String owner = RecordIds.newId();

        final PendingDocumentEntity queued = job(owner, 0);
        final byte[] queuedInput = bytes("queued input 5c1e");
        queued.setInput(queuedInput);
        jobs.save(queued);
        assertTrue(storage().storageContainsBytes(queuedInput), "the check can see a stored copy");
        assertEquals(1, jobs.deleteByDocumentIdAndUserId(queued.getDocumentId(), owner));
        assertFalse(storage().storageContainsBytes(queuedInput), "a queued document's input is removed");
        assertFalse(storage().storageContains(queued.getDocumentId()), "and no record of it remains");

        final PendingDocumentEntity done = job(owner, 0);
        done.setInput(bytes("completed input 9d2b"));
        jobs.save(done);
        final PendingDocumentEntity claim = jobs.claimNextPending("worker");
        assertTrue(jobs.beginPublication(claim.getId(), claim.getClaimToken()));
        final byte[] output = bytes("completed output 4e8a");
        assertTrue(jobs.markComplete(claim.getId(), owner, claim.getClaimToken(), output));
        assertTrue(storage().storageContainsBytes(output));
        jobs.recordNotificationAttempt(claim.getId());
        jobs.acknowledgeNotification(claim.getId());
        assertEquals(1, jobs.deleteByDocumentIdAndUserId(done.getDocumentId(), owner));
        assertFalse(storage().storageContainsBytes(output), "a completed document's output is removed");
        assertFalse(storage().storageContains(done.getDocumentId()), "and no record of it remains");
    }

    @Test
    default void pendingDocumentAFailedDocumentKeepsNoInput() {
        final PendingDocumentDataService jobs = storage().pendingDocumentsEncryptingWith(
                new ai.philterd.philter.testutil.PlaintextEncryptionService());
        final String owner = RecordIds.newId();

        // Abandoned past the reclaim limit.
        final PendingDocumentEntity abandoned = job(owner, 0);
        final byte[] abandonedInput = bytes("abandoned input 2b7c");
        abandoned.setInput(abandonedInput);
        jobs.save(abandoned);
        assertTrue(storage().storageContainsBytes(abandonedInput), "the check can see a stored copy");
        assertNotNull(jobs.claimNextPending("worker that dies"));
        assertEquals(0, jobs.reclaimStuckJobs(afterTheLease(), 0), "past the limit it is not returned to the queue");
        assertEquals(PendingDocumentEntity.STATUS_FAILED,
                jobs.findOneByDocumentIdAndUserId(abandoned.getDocumentId(), owner).getStatus());
        assertFalse(storage().storageContainsBytes(abandonedInput), "a document abandoned too often keeps no input");

        // Failed by its worker.
        final PendingDocumentEntity failing = job(owner, 0);
        final byte[] failingInput = bytes("failing input 8a1d");
        failing.setInput(failingInput);
        jobs.save(failing);
        final PendingDocumentEntity claim = jobs.claimNextPending("worker");
        assertTrue(jobs.markFailed(claim.getId(), claim.getClaimToken(), "The redaction failed."));
        assertFalse(storage().storageContainsBytes(failingInput), "a failed document keeps no input");
    }

    @Test
    default void pendingDocumentListingsSearchDocumentIdsAndFileNames() {
        final String owner = RecordIds.newId();
        final PendingDocumentEntity claim = job(owner, 1);
        claim.setFileName("Claim-42 Intake.pdf");
        storage().pendingDocuments().save(claim);
        final PendingDocumentEntity invoice = job(owner, 1);
        invoice.setFileName("invoice-7.pdf");
        storage().pendingDocuments().save(invoice);
        // Another owner's document of the same name is never found.
        final PendingDocumentEntity theirs = job(RecordIds.newId(), 1);
        theirs.setFileName("claim-42 intake.pdf");
        storage().pendingDocuments().save(theirs);

        final Listings.Sort sort = new Listings.Sort("submitted_at", false);
        final Listings.Page<PendingDocumentEntity> byName = storage().pendingDocuments().list(owner, null, "claim-42 in", sort, 0, 10);
        assertEquals(1, byName.total(), "file names match by part, ignoring case");
        assertEquals(claim.getDocumentId(), byName.items().get(0).getDocumentId());

        final String part = invoice.getDocumentId().substring(4, 14).toUpperCase(java.util.Locale.ROOT);
        final Listings.Page<PendingDocumentEntity> byId = storage().pendingDocuments().list(owner, null, part, sort, 0, 10);
        assertEquals(1, byId.total(), "document IDs match by part, ignoring case");
        assertEquals(invoice.getDocumentId(), byId.items().get(0).getDocumentId());

        assertEquals(0, storage().pendingDocuments().list(owner, null, ".*", sort, 0, 10).total(), "matched as text, not a pattern");
        assertEquals(2, storage().pendingDocuments().list(owner, null, "  ", sort, 0, 10).total(), "a blank search is no search");
        assertEquals(1, storage().pendingDocuments().list(owner, PendingDocumentEntity.STATUS_PENDING, "invoice", sort, 0, 10).total(),
                "and it combines with the status filter");
        assertEquals(0, storage().pendingDocuments().list(owner, PendingDocumentEntity.STATUS_FAILED, "invoice", sort, 0, 10).total());
    }

}
