package us.nusun.tack.framework.inference;

import static us.nusun.tack.framework.FrameworkText.firstNonBlank;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.memory.ChatMemory;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.apache.camel.Body;
import org.apache.camel.Exchange;
import org.apache.camel.ExchangeProperty;
import org.apache.camel.ServiceStatus;
import org.apache.camel.component.kafka.KafkaConstants;
import org.apache.camel.component.kafka.consumer.KafkaManualCommit;
import org.apache.camel.component.langchain4j.agent.api.AiAgentBody;
import org.jboss.logging.Logger;
import us.nusun.tack.framework.profiler.ExecutionProfiler;
import us.nusun.tack.framework.logging.LogTokens;
import us.nusun.tack.framework.run.AgentRunProjectionManager;

import java.time.Duration;
import java.time.Instant;

@ApplicationScoped
public class LlmRouteSupport {
    private static final Logger LOG = Logger.getLogger(LlmRouteSupport.class);
    private static final String REGISTERED_TIMEOUT = "llmRegisteredWaitMs";

    public static final class LlmAvailabilityException extends RuntimeException {
        public LlmAvailabilityException(String message) { super(message); }
        public LlmAvailabilityException(String message, Throwable cause) { super(message, cause); }
    }

    public static class LlmResponseException extends RuntimeException {
        public LlmResponseException(String message) { super(message); }
        public LlmResponseException(String message, Throwable cause) { super(message, cause); }
    }

    public static final class MalformedStructuredOutputException extends LlmResponseException {
        public MalformedStructuredOutputException(String message, Throwable cause) { super(message, cause); }
    }

    static final class EmptyAgentResponseException extends LlmResponseException {
        EmptyAgentResponseException(String message) { super(message); }
    }

    @Inject ExecutionProfiler profiler;
    private final ObjectMapper objectMapper;
    private final InFlightReplyManager inFlightReplyManager;
    private final LlmDeadLetterFactory deadLetterFactory;
    private final LogTokens logTokens;
    private final AgentRunProjectionManager projections;

    public LlmRouteSupport(ObjectMapper objectMapper, InFlightReplyManager inFlightReplyManager,
                           LlmDeadLetterFactory deadLetterFactory, LogTokens logTokens,
                           AgentRunProjectionManager projections) {
        this.objectMapper = objectMapper;
        this.inFlightReplyManager = inFlightReplyManager;
        this.deadLetterFactory = deadLetterFactory;
        this.logTokens = logTokens;
        this.projections = projections;
    }

    public void registerReply(Exchange exchange) {
        var invocation = LlmExecutionContext.require(exchange);
        long waitMs = Math.min(timeout(exchange, "llm.reply-timeout-ms", 900_000),
                timeout(exchange, "llm.claim-timeout-ms", 180_000));
        inFlightReplyManager.register(invocation.jobId(), invocation.agentRunId());
        exchange.setProperty(REGISTERED_TIMEOUT, waitMs);
    }

    private static long timeout(Exchange exchange, String key, long fallback) {
        String value = exchange.getContext().resolvePropertyPlaceholders("{{" + key + ":" + fallback + "}}");
        try {
            long millis = Long.parseLong(value);
            if (millis > 0) return millis;
        } catch (NumberFormatException ignored) {
            // Report the setting, not its potentially sensitive contents.
        }
        throw new IllegalArgumentException(key + " must be a positive number of milliseconds");
    }

    public void discardReply(Exchange exchange) {
        if (exchange.removeProperty(REGISTERED_TIMEOUT) != null) {
            inFlightReplyManager.discard(LlmExecutionContext.require(exchange).jobId());
        }
    }

    public LlmJobResult awaitReply(Exchange exchange) throws Exception {
        var invocation = LlmExecutionContext.require(exchange);
        try {
            // Transfer cleanup to the waiter only after successful publication.
            var waitMs = (Long) exchange.removeProperty(REGISTERED_TIMEOUT);
            if (waitMs == null) throw new IllegalStateException("Reply was not registered");
            var reply = inFlightReplyManager.awaitReply(invocation.jobId(), waitMs);
            if (invocation.passType() == LlmPassType.ACTION) {
                exchange.setProperty(ActionEvidence.PROPERTY, reply.evidence());
            }
            return reply.result();
        } catch (Exception failure) {
            if (failure instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            throw new LlmAvailabilityException("LLM reply failure: " + deadLetterFactory.contextSummary(exchange)
                    + " reason=" + firstNonBlank(failure.getMessage(), failure.getClass().getSimpleName()), failure);
        }
    }

    public void commitWorkerRequest(Exchange exchange) {
        var commit = exchange.getMessage().getHeader(KafkaConstants.MANUAL_COMMIT, KafkaManualCommit.class);
        try {
            if (commit == null) {
                throw new IllegalStateException("Kafka worker requires a synchronous offset commit");
            }
            // Commit while this consumer still owns the partition, before entering the side-effecting tool loop.
            commit.commit();
        } catch (RuntimeException failure) {
            var job = exchange.getProperty("llmJob", LlmJobEnvelope.class);
            boolean settled = inFlightReplyManager.rejectUnclaimed(job, "Kafka offset commit failed before claim");
            LOG.warnf(failure, "LLM execution rejected: %s reason=offset commit failed settled=%s",
                    workerContext(exchange), settled);
            throw failure;
        }
    }

    public void rejectWorkerHandoff(Exchange exchange) {
        var job = exchange.getProperty("llmJob", LlmJobEnvelope.class);
        var failure = exchange.getProperty(Exchange.EXCEPTION_CAUGHT, Exception.class);
        boolean settled = inFlightReplyManager.rejectUnclaimed(job, "Worker handoff failed before claim");
        LOG.warnf(failure, "LLM worker handoff failed: jobId=%s settled=%s", job.jobId(), settled);
        exchange.setException(failure);
    }

    public boolean claimWorkerJob(Exchange exchange) {
        var job = exchange.getProperty("llmJob", LlmJobEnvelope.class);
        if (!inFlightReplyManager.claim(job.jobId())) {
            LOG.warnf("LLM execution rejected: %s reason=duplicate or no waiting owner", workerContext(exchange));
            return false;
        }
        Instant requestedAt = job.requestedAt();
        Long queueMs = requestedAt == null ? null : Math.max(0, Duration.between(requestedAt, Instant.now()).toMillis());
        if (profiler != null) profiler.claimed(exchange, job, queueMs);
        LOG.infof("LLM execution started: %s queueMs=%s", workerContext(exchange), queueMs);
        return true;
    }

    public void completeWorkerJob(Exchange exchange) {
        var body = exchange.getMessage().getBody();
        LlmJobResult result = body instanceof LlmJobResult completed ? completed : deadLetterFactory.failedLlmResult(exchange);
        exchange.getMessage().setBody(result);
        ChatMemory memory = exchange.getProperty(ActionEvidence.RAW_MEMORY_PROPERTY, ChatMemory.class);
        exchange.removeProperty(ActionEvidence.RAW_MEMORY_PROPERTY);
        inFlightReplyManager.complete(result, memory == null ? ActionEvidence.EMPTY : ActionEvidence.from(memory.messages()));
        if (result.status() == LlmJobStatus.FAILED) {
            LOG.warnf("LLM execution failed: %s reason=%s", workerContext(exchange), result.error());
        } else {
            LOG.infof("LLM execution completed: %s", workerContext(exchange));
        }
    }

    private String workerContext(Exchange exchange) {
        return deadLetterFactory.contextSummary(exchange)
                + " topic=" + header(exchange, KafkaConstants.TOPIC)
                + " partition=" + header(exchange, KafkaConstants.PARTITION)
                + " offset=" + header(exchange, KafkaConstants.OFFSET);
    }

    public AiAgentBody<?> agentBody(@ExchangeProperty("llmJob") LlmJobEnvelope job) {
        return new AiAgentBody<>(job.prompt(), firstNonBlank(job.systemPrompt(), """
                You are a precise worker in a shared LLM queue. Return only what the requester asked for.
                """.strip()), job.jobId());
    }

    public void logPrompt(LlmJobEnvelope job, Exchange exchange) {
        projections.recordLlmStarted(exchange);
        var invocation = LlmExecutionContext.require(exchange);
        logTokens.print(logTokens.wrapDim(invocation.logLabel(), invocation.logColor(),
                "SYSTEM " + firstNonBlank(job.systemPrompt(), "(default system prompt)") + "\nPROMPT " + job.prompt()));
    }

    public void logModelResponse(@Body LlmJobResult result, Exchange exchange) {
        var invocation = LlmExecutionContext.require(exchange);
        logTokens.print(logTokens.wrap(invocation.logLabel(), invocation.logColor(), "RESPONSE " + result.content()));
    }

    public void validateResponseSchema(@Body LlmJobResult result, @ExchangeProperty("llmJob") LlmJobEnvelope job,
            Exchange exchange) throws Exception {
        if (result == null || result.status() != LlmJobStatus.SUCCEEDED || result.content() == null || result.content().isBlank()
                || job == null || !job.hasResponseSchema()) {
            return;
        }
        String diagnostics = agentResponseContext(exchange, result.provider());
        if (result.provider() != null && "LENGTH".equals(result.provider().finishReason())) {
            throw new MalformedStructuredOutputException(
                    "LLM response failure: reason=truncated-structured-output " + diagnostics
                            + " responseChars=" + result.content().length(), null);
        }
        SchemaContract contract;
        try {
            contract = SchemaContract.resolve(exchange.getContext(), objectMapper, job.responseSchema());
        } catch (java.io.IOException | IllegalArgumentException failure) {
            throw new LlmResponseException("Unable to resolve response schema " + diagnostics, failure);
        }
        JsonNode response;
        try {
            response = SchemaContract.readJson(objectMapper, result.content());
        } catch (JsonProcessingException e) {
            throw new MalformedStructuredOutputException(
                    "LLM response failure: reason=malformed-structured-output "
                            + diagnostics + " responseChars=" + result.content().length(),
                    e);
        }
        try {
            contract.validate(response);
        } catch (IllegalArgumentException failure) {
            throw new MalformedStructuredOutputException(failure.getMessage() + " " + diagnostics, failure);
        }
    }

    public LlmJobResult succeededResult(
            @Body String rawResponse,
            @ExchangeProperty("llmJob") LlmJobEnvelope job,
            @ExchangeProperty("llmStartedAt") Instant startedAt,
            Exchange exchange) {
        var diagnostics = providerDiagnostics(exchange);
        if (rawResponse == null || rawResponse.isBlank()) {
            String failure = LlmJobResult.EMPTY_FINAL_CONTENT
                    + agentResponseContext(exchange, diagnostics);
            ChatMemory memory = exchange.getProperty(ActionEvidence.RAW_MEMORY_PROPERTY, ChatMemory.class);
            if (job.passType() != LlmPassType.ACTION || memory == null
                    || ActionEvidence.from(memory.messages()).results().isEmpty()) {
                throw new EmptyAgentResponseException(failure);
            }
            LOG.warnf("LLM action interrupted after successful tool calls: %s", failure);
            return LlmJobResult.succeeded(job, deadLetterFactory.modelId(exchange), failure, null, startedAt, diagnostics);
        }
        return LlmJobResult.succeeded(job, deadLetterFactory.modelId(exchange), rawResponse, rawResponse, startedAt,
                diagnostics);
    }

    public LlmJobResult interruptedActionResult(
            @Body String termination,
            @ExchangeProperty("llmJob") LlmJobEnvelope job,
            @ExchangeProperty("llmStartedAt") Instant startedAt,
            Exchange exchange) {
        return LlmJobResult.succeeded(job, deadLetterFactory.modelId(exchange), termination, null, startedAt,
                providerDiagnostics(exchange));
    }

    public void verifySelectedRoutesAvailable(Exchange exchange) {
        String routeSuffix = routeSuffix(LlmExecutionContext.require(exchange).laneId());
        verifyRouteStarted(exchange, "llm-worker-" + routeSuffix);
    }

    public static String routeSuffix(String laneId) {
        return laneId == null ? "" : laneId.replaceAll("[^A-Za-z0-9_-]", "-");
    }

    private void verifyRouteStarted(Exchange exchange, String routeId) {
        ServiceStatus status = exchange.getContext().getRouteController().getRouteStatus(routeId);
        if (status == null || !status.isStarted()) {
            throw new LlmAvailabilityException("LLM route '" + routeId + "' is not running. Refusing to queue request: "
                    + deadLetterFactory.contextSummary(exchange) + " reason=route status is " + status);
        }
    }

    static LlmJobResult.ProviderDiagnostics providerDiagnostics(Exchange exchange) {
        var message = exchange.getMessage();
        return new LlmJobResult.ProviderDiagnostics(
                message.getHeader("CamelLangChain4jAgentFinishReason", String.class),
                message.getHeader("CamelLangChain4jAgentInputTokenCount", Integer.class),
                message.getHeader("CamelLangChain4jAgentOutputTokenCount", Integer.class),
                message.getHeader("CamelLangChain4jAgentTotalTokenCount", Integer.class),
                exchange.getProperty(LlmCallDiagnostics.FINAL_SUMMARY, String.class));
    }

    private static String agentResponseContext(Exchange exchange, LlmJobResult.ProviderDiagnostics provider) {
        LlmExecutionContext invocation = LlmExecutionContext.on(exchange);
        return (invocation == null ? "" : "jobId=" + invocation.jobId()
                + " operation=" + invocation.primitive() + "/" + invocation.primitiveId()
                + " lane=" + invocation.laneId() + " passType=" + invocation.passType())
                + (provider == null ? "" : " " + provider.describe());
    }

    private static String header(Exchange exchange, String name) {
        Object value = exchange.getMessage().getHeader(name);
        return value == null ? "unknown" : String.valueOf(value);
    }
}
