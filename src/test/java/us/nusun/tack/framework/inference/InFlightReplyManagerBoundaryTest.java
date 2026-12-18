package us.nusun.tack.framework.inference;

import org.junit.jupiter.api.Test;
import us.nusun.tack.framework.tests.support.FrameworkFixtures;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InFlightReplyManagerBoundaryTest {
    @Test
    void rejectedAttemptCannotBeReclaimedOrCompleteItsReplacement() throws Exception {
        var manager = new InFlightReplyManager();
        var old = queuedJob(UUID.randomUUID());
        var retry = queuedJob(UUID.randomUUID());
        manager.register(old.jobId(), "qa");
        assertFalse(manager.outstanding().getFirst().claimed());
        assertTrue(manager.rejectUnclaimed(old, "commit failed"));
        assertFalse(manager.claim(old.jobId()));
        assertTrue(manager.outstanding().isEmpty());
        assertEquals(LlmJobStatus.FAILED, manager.await(old.jobId(), 100).status());
        manager.register(retry.jobId(), "qa");
        manager.complete(LlmJobResult.succeeded(old, "model", "old", "old", Instant.now()));
        assertFalse(manager.claim(old.jobId()));
        assertTrue(manager.claim(retry.jobId()));
        assertTrue(manager.outstanding().getFirst().claimed());
        assertFalse(manager.rejectUnclaimed(retry, "duplicate lost partition"));
        assertFalse(manager.claim(retry.jobId()));
        manager.complete(LlmJobResult.succeeded(retry, "model", "new", "new", Instant.now()));
        assertEquals("new", manager.await(retry.jobId(), 100).content());
    }

    @Test
    void successfulReplyCompletesAwaitAndCleansUpRegistration() throws Exception {
        InFlightReplyManager manager = new InFlightReplyManager();
        LlmJobEnvelope job = queuedJob(UUID.randomUUID());
        LlmJobResult result = LlmJobResult.succeeded(job, "mock-model", "ok", "ok", Instant.now());

        manager.register(job.jobId());
        assertEquals(1, manager.inFlightCount());
        manager.complete(result);

        assertEquals(result, manager.await(job.jobId(), 100));
        assertEquals(0, manager.inFlightCount());
    }

    @Test
    void duplicateRegistrationForSameJobIdIsRejectedAndOriginalRegistrationRemains() {
        InFlightReplyManager manager = new InFlightReplyManager();
        UUID jobId = UUID.randomUUID();
        manager.register(jobId);

        IllegalStateException failure = assertThrows(IllegalStateException.class, () -> manager.register(jobId));

        assertTrue(failure.getMessage().contains("Duplicate in-flight jobId " + jobId));
        assertEquals(1, manager.inFlightCount());
    }

    @Test
    void completedReplyForUnknownJobIsIgnored() {
        InFlightReplyManager manager = new InFlightReplyManager();
        LlmJobEnvelope job = queuedJob(UUID.randomUUID());
        LlmJobResult result = LlmJobResult.failed(job, "mock-model", "late reply", null, Instant.now());

        manager.complete(result);
        assertEquals(0, manager.inFlightCount());
    }

    @Test
    void jobIdCanBeReusedAfterCleanup() throws Exception {
        InFlightReplyManager manager = new InFlightReplyManager();
        UUID jobId = UUID.randomUUID();
        LlmJobEnvelope first = queuedJob(jobId);
        manager.register(first.jobId());
        manager.complete(LlmJobResult.succeeded(first, "mock-model", "first", "first", Instant.now()));
        assertEquals("first", manager.await(jobId, 100).content());

        LlmJobEnvelope second = queuedJob(jobId);
        manager.register(second.jobId());
        manager.complete(LlmJobResult.succeeded(second, "mock-model", "second", "second", Instant.now()));

        assertEquals("second", manager.await(jobId, 100).content());
        assertEquals(0, manager.inFlightCount());
    }

    @Test
    void timeoutRemovesRegistrationAndLateReplyDoesNotRecreateIt() {
        InFlightReplyManager manager = new InFlightReplyManager();
        LlmJobEnvelope job = queuedJob(UUID.randomUUID());
        manager.register(job.jobId());

        IllegalStateException failure = assertThrows(IllegalStateException.class, () -> manager.await(job.jobId(), 1));
        manager.complete(new LlmJobResult(job.jobId(), LlmJobStatus.SUCCEEDED, job.laneId(), job.passType(), job.requester(), job.role(), "mock", "late", "late", job.requestedAt(), Instant.now(), Instant.now(), 0, null, null, null));

        assertTrue(failure.getMessage().contains("Timed out waiting for LLM reply"));
        assertFalse(manager.claim(job.jobId()));
        assertEquals(0, manager.inFlightCount());
    }

    @Test
    void timeoutAfterClaimKeepsTheRunOwnedUntilTheWorkerFinishes() throws Exception {
        InFlightReplyManager manager = new InFlightReplyManager();
        LlmJobEnvelope job = queuedJob(UUID.randomUUID());
        LlmJobResult result = LlmJobResult.succeeded(job, "mock", "ok", "ok", Instant.now());
        manager.register(job.jobId(), "run");
        assertTrue(manager.claim(job.jobId()));
        assertFalse(manager.claim(job.jobId()));

        try (var caller = Executors.newSingleThreadExecutor()) {
            var reply = caller.submit(() -> manager.await(job.jobId(), 1));
            try {
                assertThrows(TimeoutException.class, () -> reply.get(100, TimeUnit.MILLISECONDS));
                assertThrows(IllegalStateException.class, () -> manager.register(UUID.randomUUID(), "run"));
                UUID other = UUID.randomUUID();
                manager.register(other, "other-run");
                assertTrue(manager.claim(other));
                manager.complete(LlmJobResult.succeeded(queuedJob(other), "mock", "other", "other", Instant.now()));
                assertEquals("other", manager.await(other, 100).content());
            } finally {
                manager.complete(result);
            }
            assertEquals(result, reply.get(1, TimeUnit.SECONDS));
        }
        assertFalse(manager.claim(job.jobId()));
        assertEquals(0, manager.inFlightCount());
    }

    @Test
    void interruptedCallerCannotReleaseTheRunWhileItsWorkerIsActive() throws Exception {
        InFlightReplyManager manager = new InFlightReplyManager();
        LlmJobEnvelope job = queuedJob(UUID.randomUUID());
        manager.register(job.jobId(), "run");
        assertTrue(manager.claim(job.jobId()));
        CountDownLatch waiting = new CountDownLatch(1);

        try (var caller = Executors.newSingleThreadExecutor()) {
            var reply = caller.submit(() -> {
                Thread.currentThread().interrupt();
                waiting.countDown();
                return manager.await(job.jobId(), 100);
            });
            try {
                assertTrue(waiting.await(1, TimeUnit.SECONDS));
                assertThrows(TimeoutException.class, () -> reply.get(100, TimeUnit.MILLISECONDS));
                assertThrows(IllegalStateException.class, () -> manager.register(UUID.randomUUID(), "run"));
            } finally {
                manager.complete(LlmJobResult.succeeded(job, "mock", "ok", "ok", Instant.now()));
            }
            var failure = assertThrows(ExecutionException.class, () -> reply.get(1, TimeUnit.SECONDS));
            assertInstanceOf(InterruptedException.class, failure.getCause());
        }
        assertEquals(0, manager.inFlightCount());
    }

    private static LlmJobEnvelope queuedJob(UUID jobId) {
        return FrameworkFixtures.queuedJob(new LlmJobEnvelope(
                jobId,
                "low-pass",
                LlmPassType.ACTION,
                "developer",
                "developer",
                0,
                "prompt",
                "system",
                null,
                Map.of("laneId", "low-pass", "passType", "ACTION"),
                Instant.now()));
    }
}
