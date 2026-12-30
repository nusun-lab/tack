package us.nusun.tack.framework.inference;

import us.nusun.tack.framework.inference.memory.ToolLoopGuardChatMemory;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

public record LlmJobResult(
        UUID jobId,
        LlmJobStatus status,
        String laneId,
        LlmPassType passType,
        String requester,
        String role,
        String model,
        String content,
        String rawResponse,
        Instant requestedAt,
        Instant startedAt,
        Instant completedAt,
        long latencyMs,
        String error,
        ProviderDiagnostics provider,
        FailureKind failureKind
) {
    /** The action can proceed to synthesis using completed tool results without a final report. */
    public boolean actionInterrupted() {
        return status == LlmJobStatus.SUCCEEDED && passType == LlmPassType.ACTION && rawResponse == null;
    }

    static final String EMPTY_FINAL_CONTENT = "LLM response failure: reason=empty-final-content ";

    /** Distinguishes a pass limit from repeated tool cycles and other interruptions. */
    public boolean budgetExhausted() {
        if (!actionInterrupted() || content == null) {
            return false;
        }
        return content.startsWith(ToolLoopGuardChatMemory.ToolCallBudgetExceededException.PREFIX)
                || content.startsWith(ToolTranscriptCompaction.CONTEXT_BUDGET_PREFIX)
                || (content.startsWith(EMPTY_FINAL_CONTENT) && provider != null
                        && "LENGTH".equals(provider.finishReason()));
    }

    public enum FailureKind { EMPTY_RESPONSE, TRANSIENT_PROVIDER, REJECTED_BEFORE_CLAIM }

    public record ProviderDiagnostics(String finishReason, Integer inputTokens, Integer outputTokens,
                                      Integer totalTokens, String details) {
        public String describe() {
            return "finishReason=" + value(finishReason) + " inputTokens=" + value(inputTokens)
                    + " outputTokens=" + value(outputTokens) + " totalTokens=" + value(totalTokens)
                    + (details == null ? "" : " " + details);
        }

        private static String value(Object value) {
            return value == null ? "unknown" : value.toString();
        }
    }

    public static LlmJobResult succeeded(LlmJobEnvelope job, String model, String content, String rawResponse,
                                         Instant startedAt) {
        return succeeded(job, model, content, rawResponse, startedAt, null);
    }

    public static LlmJobResult succeeded(LlmJobEnvelope job, String model, String content, String rawResponse,
                                         Instant startedAt, ProviderDiagnostics provider) {
        return result(job, LlmJobStatus.SUCCEEDED, model, content, rawResponse, startedAt, null, provider, null);
    }

    public static LlmJobResult rejectedBeforeClaim(LlmJobEnvelope job, String reason) {
        return failed(job, null, reason, null, Instant.now(), null, FailureKind.REJECTED_BEFORE_CLAIM);
    }

    public static LlmJobResult failed(LlmJobEnvelope job, String model, String error, String rawResponse,
                                      Instant startedAt) {
        return failed(job, model, error, rawResponse, startedAt, null, null);
    }

    static LlmJobResult failed(LlmJobEnvelope job, String model, String error, String rawResponse,
                               Instant startedAt, ProviderDiagnostics provider, FailureKind failureKind) {
        return result(job, LlmJobStatus.FAILED, model, null, rawResponse, startedAt, error, provider, failureKind);
    }

    private static LlmJobResult result(LlmJobEnvelope job, LlmJobStatus status, String model, String content,
                                       String rawResponse, Instant startedAt, String error,
                                       ProviderDiagnostics provider, FailureKind failureKind) {
        Instant completedAt = Instant.now();
        return new LlmJobResult(job.jobId(), status, job.laneId(), job.passType(), job.requester(),
                job.role(), model, content, rawResponse, job.requestedAt(), startedAt, completedAt,
                Duration.between(startedAt, completedAt).toMillis(), error, provider, failureKind);
    }
}
