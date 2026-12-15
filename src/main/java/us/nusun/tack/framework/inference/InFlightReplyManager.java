package us.nusun.tack.framework.inference;

import jakarta.enterprise.context.ApplicationScoped;
import org.jboss.logging.Logger;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@ApplicationScoped
public class InFlightReplyManager {
    private static final Logger LOG = Logger.getLogger(InFlightReplyManager.class);
    private final Map<UUID, Pending> replies = new HashMap<>();

    void register(UUID jobId) {
        register(jobId, null);
    }

    synchronized void register(UUID jobId, String agentRunId) {
        if (replies.containsKey(jobId)) {
            throw new IllegalStateException("Duplicate in-flight jobId " + jobId);
        }
        if (agentRunId != null && replies.values().stream().anyMatch(reply -> agentRunId.equals(reply.agentRunId))) {
            throw new IllegalStateException("AgentRun already has an in-flight LLM job: " + agentRunId);
        }
        replies.put(jobId, new Pending(agentRunId));
    }

    synchronized boolean claim(UUID jobId) {
        Pending pending = replies.get(jobId);
        if (pending == null || pending.claimed || pending.result.isDone()) {
            return false;
        }
        pending.claimed = true;
        return true;
    }

    // A second delivery can fail its commit while the first delivery owns an active tool loop.
    // Settle only an unclaimed registration, under the same lock as claim and timeout withdrawal.
    synchronized boolean rejectUnclaimed(LlmJobEnvelope job, String reason) {
        Pending pending = replies.get(job.jobId());
        if (pending == null || pending.claimed || pending.result.isDone()) {
            return false;
        }
        var result = LlmJobResult.rejectedBeforeClaim(job, reason);
        return pending.result.complete(new Reply(result, ActionEvidence.EMPTY));
    }

    public record Outstanding(UUID jobId, String agentRunId, boolean claimed, long ageMs) {}

    public synchronized List<Outstanding> outstanding() {
        Instant now = Instant.now();
        return replies.entrySet().stream().filter(e -> !e.getValue().result.isDone())
                .map(e -> new Outstanding(e.getKey(), e.getValue().agentRunId, e.getValue().claimed,
                        Duration.between(e.getValue().registeredAt, now).toMillis()))
                .toList();
    }

    public LlmJobResult await(UUID jobId, long timeoutMs) throws Exception {
        return awaitReply(jobId, timeoutMs).result();
    }

    Reply awaitReply(UUID jobId, long timeoutMs) throws Exception {
        Pending pending = pending(jobId);
        if (pending == null) {
            throw new IllegalStateException("No in-flight reply registered for " + jobId);
        }
        try {
            return pending.result.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            if (withdrawIfUnclaimed(jobId, pending)) {
                throw new IllegalStateException("Timed out waiting for LLM reply for " + jobId + " after " + timeoutMs
                        + "ms. The unclaimed request was withdrawn.", e);
            }
            LOG.warnf("LLM wait threshold exceeded; waiting for active execution to finish: jobId=%s agentRunId=%s waitMs=%d",
                    jobId, pending.agentRunId, timeoutMs);
            return pending.result.get();
        } finally {
            release(jobId, pending);
        }
    }

    public void discard(UUID jobId) {
        Pending pending = pending(jobId);
        if (pending != null) {
            release(jobId, pending);
        }
    }

    synchronized int inFlightCount() {
        return replies.size();
    }

    public void complete(LlmJobResult result) {
        complete(result, ActionEvidence.EMPTY);
    }

    void complete(LlmJobResult result, ActionEvidence evidence) {
        Pending pending = pending(result.jobId());
        if (pending != null) {
            pending.result.complete(new Reply(result, evidence));
        }
    }

    private synchronized Pending pending(UUID jobId) {
        return replies.get(jobId);
    }

    private synchronized boolean withdrawIfUnclaimed(UUID jobId, Pending pending) {
        if (pending.claimed) {
            return false;
        }
        replies.remove(jobId, pending);
        return true;
    }

    private void release(UUID jobId, Pending pending) {
        if (withdrawIfUnclaimed(jobId, pending)) {
            return;
        }
        // An interruption or ambiguous publish failure cannot release a live tool pass.
        pending.result.join();
        synchronized (this) {
            replies.remove(jobId, pending);
        }
    }

    record Reply(LlmJobResult result, ActionEvidence evidence) {}

    private static final class Pending {
        private final Instant registeredAt = Instant.now();
        private final String agentRunId;
        private final CompletableFuture<Reply> result = new CompletableFuture<>();
        private boolean claimed;

        private Pending(String agentRunId) {
            this.agentRunId = agentRunId;
        }
    }
}
