package us.nusun.tack.framework.routine;

import static us.nusun.tack.framework.FrameworkText.firstNonBlank;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.apache.camel.Exchange;
import org.apache.camel.ProducerTemplate;
import org.apache.camel.support.ExchangeHelper;
import us.nusun.tack.framework.profiler.ExecutionProfiler;
import us.nusun.tack.framework.inference.ActionEvidence;
import us.nusun.tack.framework.inference.LlmRouteSupport.LlmAvailabilityException;
import us.nusun.tack.framework.inference.LlmRouteSupport.MalformedStructuredOutputException;
import us.nusun.tack.framework.persona.PersonaCatalog;
import us.nusun.tack.framework.tool.ToolProfileRegistry;
import us.nusun.tack.framework.inference.SchemaContract;
import us.nusun.tack.framework.inference.LlmExecutionContext;
import us.nusun.tack.framework.inference.LlmJobEnvelope;
import us.nusun.tack.framework.inference.LlmJobResult;
import us.nusun.tack.framework.inference.LlmJobStatus;
import us.nusun.tack.framework.inference.LlmPassType;
import us.nusun.tack.framework.tool.ToolProfile;
import us.nusun.tack.framework.run.AgentRunProjectionManager;
import us.nusun.tack.framework.run.AgentRun;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

@ApplicationScoped
public class PrimitiveExecutor {
    private static final String BUDGET_STOP = PrimitiveExecutor.class.getName() + ".budgetStop";
    private static final String THOUGHT_CONTENT_SCHEMA = "classpath:schemas/thought-content-result-schema.json";
    private static final String ACT_SYNTHESIS_SCHEMA = "classpath:schemas/act-synthesis-result-schema.json";

    @Inject ExecutionProfiler profiler;
    private final ObjectMapper objectMapper;
    private final ProducerTemplate llm;
    private final PersonaCatalog personas;
    private final ToolProfileRegistry toolProfiles;
    private final AgentRunProjectionManager projections;
    private final PrimitivePrompts prompts;

    public PrimitiveExecutor(ObjectMapper objectMapper, ProducerTemplate llm, PersonaCatalog personas,
                             ToolProfileRegistry toolProfiles,
                             AgentRunProjectionManager projections) {
        this.objectMapper = objectMapper;
        this.llm = llm;
        this.personas = personas;
        this.toolProfiles = toolProfiles;
        this.projections = projections;
        this.prompts = new PrimitivePrompts(objectMapper, personas);
    }

    void recordExecution(Exchange exchange, String operation, String id, long nanos, boolean completed) {
        if (profiler != null && exchange.getProperty("agentRun") instanceof AgentRun run) {
            boolean exhausted = "act".equals(operation) && Boolean.TRUE.equals(exchange.removeProperty(BUDGET_STOP));
            profiler.finished(run, operation, id, nanos, completed, exhausted);
        }
    }

    public record ActRequest(String id, String prompt, String toolProfile, String lane, DecisionResult decision) {
        public ActRequest(String id, String prompt, String toolProfile, String lane) {
            this(id, prompt, toolProfile, lane, null);
        }
    }

    public record DecideRequest(String id, String prompt, String choices, String lane) {
    }

    public record CreateRequest(
            String id,
            String prompt,
            String schemaId,
            String schema,
            String lane) {
    }

    public record ThoughtEnterRequest(String name, String purpose, int maxTokens) {
    }

    public record ThoughtExitRequest(String name, String lane) {
    }

    public static final class FrameworkPrimitiveException extends RuntimeException {
        public FrameworkPrimitiveException(String message) { super(message); }
        public FrameworkPrimitiveException(String message, Throwable cause) { super(message, cause); }
    }

    public void act(Exchange exchange, ActRequest request) throws Exception {
        ThoughtStack stack = ThoughtStack.on(exchange);
        ThoughtFrame leaf = requireLeaf(stack, "tack:act");
        AgentRun run = currentRun(exchange);
        String toolProfileId = firstNonBlank(request.toolProfile(), ToolProfileRegistry.NONE_ID);
        ToolProfile profile = toolProfiles.getRequired(toolProfileId);
        markCurrent(exchange, "act", request.id());

        LlmJobResult toolResult = callLlm(
                exchange,
                llmRequest(exchange, request.lane(), LlmPassType.ACTION, request.prompt(),
                        prompts.renderToolPassPrompt(exchange, request, profile), null, profile.id()),
                "tool/action pass");
        if (profiler != null && toolResult.actionInterrupted()) {
            boolean exhausted = toolResult.budgetExhausted();
            if (exhausted) exchange.setProperty(BUDGET_STOP, true);
            profiler.interrupted(run, exhausted);
        }
        Instant observedAt = Instant.now();
        ActionEvidence evidence = exchange.getProperty(ActionEvidence.PROPERTY, ActionEvidence.class);
        exchange.removeProperty(ActionEvidence.PROPERTY);
        if (evidence == null) {
            evidence = ActionEvidence.EMPTY;
        }
        projections.recordToolPassCompleted(exchange, request.id(), toolResult.content());

        boolean reportedChange = evidence.supportsReportedChange(toolResult.content());
        String observations = toolResult.content();
        if (toolResult.actionInterrupted()) {
            observations += "\n\nCompleted tool observations in execution order (bounded excerpts, latest last):\n"
                    + evidence.interruptedActionObservations();
        }
        String prompt = prompts.renderActSynthesisPrompt(exchange, request, leaf, observations, observedAt, reportedChange);
        StepResult result;
        String completionEvent = "ACT_COMPLETED";
        try {
            ActSynthesisResult synthesis = updateMemory(exchange,
                    text -> llmRequest(exchange, request.lane(), LlmPassType.SYNTHESIS, request.prompt(),
                            text, ACT_SYNTHESIS_SCHEMA, profile.id()),
                    prompt, "act thought synthesis pass", ActSynthesisResult.class, ActSynthesisResult::content);
            projections.record(exchange, "SYNTHESIS_PASS_COMPLETED");
            // A summary may cite only references both displayed to this pass and retained afterwards.
            String summary = ThoughtBudget.visibleSummary(synthesis.summary(), stack.frames());
            ThoughtFrame rewritten = stack.synthesize(leaf, synthesis, evidence, Instant.now());
            recordThoughtRewritten(exchange, rewritten, "act", request.id());
            result = new StepResult(request.id(), rewritten.content(),
                    ThoughtBudget.visibleSummary(summary, stack.frames()), synthesis.outcome(),
                    synthesis.durableProgress() && reportedChange
                            && ("SUCCEEDED".equals(synthesis.outcome()) || "PARTIAL".equals(synthesis.outcome())),
                    synthesis.confidence() == null ? 0 : synthesis.confidence());
            if (profiler != null) profiler.reported(run, result.outcome(), synthesis.confidence());
        } catch (MemoryUpdateDeferred failure) {
            stack.deferAct(leaf, request.id(), observations, evidence);
            recordMemoryDeferred(exchange, failure);
            completionEvent = "ACT_OBSERVATIONS_RETAINED";
            result = new StepResult(request.id(), leaf.content(),
                    "Act already executed. Working memory update failed; observations were retained for recovery.",
                    "FAILED", false, 0);
        }
        run.apply(result);
        exchange.setProperty("lastSuccessfulTools", evidence.results().stream()
                .map(item -> item.toolName()).filter(java.util.Objects::nonNull).distinct().toList());
        exchange.setProperty("act." + request.id() + ".interrupted", toolResult.actionInterrupted());
        exchange.setProperty("act." + request.id() + ".budgetExhausted", toolResult.budgetExhausted());
        exchange.setProperty("act." + request.id() + ".outcome", result.outcome());
        exchange.setProperty("act." + request.id() + ".durableProgress", result.durableProgress());
        exchange.setProperty("act." + request.id() + ".confidence", result.confidence());
        exchange.setProperty("act." + request.id() + ".summary", result.summary());
        exchange.getMessage().setBody(result);
        projections.recordPrimitiveCompleted(exchange, completionEvent, "act", request.id(), result.summary());
    }

    public void decide(Exchange exchange, DecideRequest request) throws Exception {
        List<String> choices = decisionChoices(request.choices());
        String schema = decisionSchema(choices);
        markCurrent(exchange, "decide", request.id());
        LlmJobResult llmResult = callLlm(
                exchange,
                llmRequest(exchange, request.lane(), LlmPassType.DECISION, request.prompt(),
                        prompts.renderDecisionPrompt(exchange, request, choices), schema, null),
                "decision synthesis pass");
        projections.record(exchange, "SYNTHESIS_PASS_COMPLETED");
        DecisionAnswer answer = parse(llmResult.content(), DecisionAnswer.class);
        DecisionResult result = new DecisionResult(request.id(), answer.result(),
                answer.confidence() == null ? 0 : answer.confidence(), answer.reason());
        if (result.result() == null || !choices.contains(result.result())) {
            throw new FrameworkPrimitiveException("Decision result " + result.result()
                    + " is not one of the allowed choices " + choices);
        }
        currentRun(exchange).apply(result);
        if (profiler != null) profiler.reported(currentRun(exchange), result.result(), answer.confidence());
        exchange.setProperty("decisions." + result.decisionId(), result);
        exchange.setProperty("decision." + result.decisionId() + ".result", result.result());
        exchange.getMessage().setBody(result);
        projections.recordPrimitiveCompleted(
                exchange,
                "DECISION_COMPLETED",
                "decide",
                request.id(),
                "result: " + result.result() + "\nreason: " + result.reason());
    }

    public void create(Exchange exchange, CreateRequest request) throws Exception {
        String schema = SchemaContract.resolve(exchange.getContext(), objectMapper, request.schema()).json();
        markCurrent(exchange, "create", request.id());
        LlmJobResult llmResult = callLlm(
                exchange,
                llmRequest(exchange, request.lane(), LlmPassType.CREATION, request.prompt(),
                        prompts.renderCreatePrompt(exchange, request, schema), schema, null),
                "create synthesis pass");
        projections.record(exchange, "SYNTHESIS_PASS_COMPLETED");
        JsonNode object = objectMapper.readTree(llmResult.content());
        CreateResult result = new CreateResult(request.id(), firstNonBlank(request.schemaId(), "caller-schema"), object);
        currentRun(exchange).apply(result);
        exchange.setProperty("creates." + result.createId(), result);
        exchange.getMessage().setBody(object.toString());
        projections.recordPrimitiveCompleted(exchange, "CREATE_COMPLETED", "create", request.id(), object.toString());
    }

    public void enterThought(Exchange exchange, ThoughtEnterRequest request) {
        markCurrent(exchange, "thought-enter", request.name());
        if (request.purpose() == null || request.purpose().isBlank()) {
            throw new IllegalArgumentException("thought purpose is required");
        }
        if (request.maxTokens() <= 0) {
            throw new IllegalArgumentException("thought maxTokens must be positive");
        }
        String id = "t_" + UUID.randomUUID().toString().substring(0, 8);
        ThoughtFrame frame = new ThoughtFrame(id, request.name(), request.purpose(), request.maxTokens(), "", Instant.now());
        ThoughtStack.on(exchange).push(frame);
        var details = thoughtEventDetails(frame);
        details.put("purpose", frame.context());
        details.put("maxTokens", frame.maxTokens());
        projections.record(exchange, "THOUGHT_ENTERED", details);
        exchange.getMessage().setBody(frame);
    }

    public void exitThought(Exchange exchange, ThoughtExitRequest request) throws Exception {
        markCurrent(exchange, "thought-exit", request.name());
        ThoughtStack stack = ThoughtStack.on(exchange);
        ThoughtFrame child = stack.leaf();
        if (child == null) {
            throw new IllegalStateException("Cannot exit thought " + request.name() + " because no thought is active");
        }
        if (!child.name().equals(request.name())) {
            throw new IllegalStateException("Cannot exit thought " + request.name() + " because the current leaf is " + child.name());
        }
        ThoughtFrame parent = stack.parentOfLeaf();
        if (parent == null) {
            ThoughtFrame popped = stack.pop();
            recordThoughtExited(exchange, popped, true, false);
            exchange.getMessage().setBody(popped);
            return;
        }
        if (child.content().isBlank() && child.identifiers().isEmpty() && !stack.hasDeferred(child)) {
            ThoughtFrame popped = stack.pop();
            recordThoughtExited(exchange, popped, false, true);
            exchange.getMessage().setBody(popped);
            return;
        }

        ThoughtContentAnswer consolidated;
        try {
            consolidated = updateMemory(exchange,
                    text -> llmRequest(exchange, request.lane(), LlmPassType.CONSOLIDATION, null,
                            text, THOUGHT_CONTENT_SCHEMA, null),
                    prompts.renderConsolidationPrompt(exchange, parent, child),
                    "thought consolidation pass", ThoughtContentAnswer.class, ThoughtContentAnswer::content);
        } catch (MemoryUpdateDeferred failure) {
            stack.deferConsolidation(parent, child);
            recordMemoryDeferred(exchange, failure);
            recordThoughtExited(exchange, child, false, false);
            exchange.getMessage().setBody(child);
            return;
        }
        ThoughtFrame rewrittenParent = stack.consolidate(parent, child, consolidated.content(),
                consolidated.invalidateParentIdentifiers(), consolidated.excludeChildIdentifiers(), Instant.now());
        recordThoughtRewritten(exchange, rewrittenParent, "thought-exit", request.name());
        projections.record(exchange, "THOUGHT_CONSOLIDATED", consolidationDetails(child, rewrittenParent, rewrittenParent.content()));
        recordThoughtExited(exchange, child, false, false);
        exchange.getMessage().setBody(child);
    }

    private LlmJobResult callLlm(Exchange exchange, LlmJobEnvelope request, String passDescription) {
        return callLlm(exchange, exchange, request, passDescription);
    }

    private LlmJobResult callLlm(Exchange exchange, Exchange invocation, LlmJobEnvelope request, String passDescription) {
        try {
            for (int attempt = 0; ; attempt++) {
                clearLlmExchangeState(invocation);
                invocation.getMessage().setBody(request);
                Exchange routed = llm.send("direct:llm", invocation);
                if (routed != exchange) {
                    exchange.setProperty(LlmExecutionContext.PROPERTY, LlmExecutionContext.on(routed));
                }
                if (routed.getException() != null) {
                    throw routed.getException();
                }
                var result = routed.getMessage().getBody(LlmJobResult.class);
                // The factory assigns a new UUID on each submission of an unnumbered request.
                if (attempt == 0 && request.jobId() == null && result != null && result.status() == LlmJobStatus.FAILED) {
                    if (result.failureKind() == LlmJobResult.FailureKind.REJECTED_BEFORE_CLAIM) {
                        projections.record(exchange, "LLM_SUBMISSION_RETRY", Map.of(
                                "rejectedJobId", result.jobId().toString(), "reason", result.error()));
                        continue;
                    }
                    // Create and decide run without tools. Never replay a claimed action here.
                    if (result.failureKind() == LlmJobResult.FailureKind.EMPTY_RESPONSE
                            && (request.passType() == LlmPassType.CREATION || request.passType() == LlmPassType.DECISION)
                            && !Thread.currentThread().isInterrupted()) {
                        projections.record(exchange, "LLM_EMPTY_RESPONSE_RETRY",
                                Map.of("failedJobId", result.jobId().toString()));
                        continue;
                    }
                }
                return requireSucceeded(result, passDescription);
            }
        } catch (Exception e) {
            exchange.setProperty("latestPrimitiveFailure", firstNonBlank(e.getMessage(), e.getClass().getSimpleName()));
            projections.record(exchange, "LLM_PASS_FAILED");
            if (e instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw new FrameworkPrimitiveException("LLM " + passDescription + " failed: " + e.getMessage(), e);
        }
    }

    private <T> T updateMemory(Exchange exchange, Function<String, LlmJobEnvelope> request, String prompt,
                               String pass, Class<T> type, Function<T, String> content) throws Exception {
        String retry;
        try {
            return memoryAttempt(exchange, request.apply(prompt), pass, type, content);
        } catch (MalformedStructuredOutputException | LlmAvailabilityException | TransientMemoryFailure failure) {
            if (!canRetryMemory(failure)) {
                throw failure;
            }
            projections.record(exchange, "MEMORY_UPDATE_RETRY", Map.of("reason", failure.getMessage()));
            retry = prompt + (failure instanceof MalformedStructuredOutputException
                    ? "\nThe prior response was malformed or incomplete."
                    : "\nThe prior memory request was unavailable.")
                    + " Return one JSON object with a short content paragraph.";
        }
        // The Act has already finished. Retry only the tool-free memory request.
        try {
            T updated = memoryAttempt(exchange, request.apply(retry), pass, type, content);
            exchange.removeProperty("latestPrimitiveFailure");
            return updated;
        } catch (MalformedStructuredOutputException | LlmAvailabilityException | TransientMemoryFailure failure) {
            if (!canRetryMemory(failure)) {
                throw failure;
            }
            throw new MemoryUpdateDeferred(failure);
        }
    }

    private static boolean canRetryMemory(RuntimeException failure) {
        if (Thread.currentThread().isInterrupted()) {
            return false;
        }
        if (failure instanceof MalformedStructuredOutputException || failure instanceof TransientMemoryFailure) {
            return true;
        }
        for (var cause = failure.getCause(); cause != null && cause.getCause() != cause; cause = cause.getCause()) {
            if (cause instanceof java.util.concurrent.TimeoutException) {
                return true;
            }
        }
        return false;
    }

    private static final class TransientMemoryFailure extends RuntimeException {
        private TransientMemoryFailure(String message) {
            super(message);
        }
    }

    private void recordMemoryDeferred(Exchange exchange, MemoryUpdateDeferred failure) {
        if (profiler != null) profiler.deferred(currentRun(exchange));
        projections.record(exchange, "MEMORY_UPDATE_DEFERRED", Map.of("reason", failure.getCause().getMessage()));
    }

    private static final class MemoryUpdateDeferred extends Exception {
        private MemoryUpdateDeferred(RuntimeException cause) {
            super(cause);
        }
    }

    private <T> T memoryAttempt(Exchange exchange, LlmJobEnvelope request, String pass, Class<T> type,
                                Function<T, String> content) throws Exception {
        // Keep a failed memory request's Camel error state out of the routine and its next attempt.
        Exchange invocation = ExchangeHelper.createCorrelatedCopy(exchange, false);
        var result = callLlm(exchange, invocation, request, pass);
        try {
            if (result.provider() != null && "LENGTH".equals(result.provider().finishReason())) {
                throw new MalformedStructuredOutputException("LLM " + pass + " was truncated: "
                        + result.provider().describe(), null);
            }
            T answer = objectMapper.readerFor(type)
                    .with(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .readValue(result.content());
            if (answer == null || content.apply(answer) == null || content.apply(answer).isBlank()) {
                throw new MalformedStructuredOutputException("LLM " + pass + " returned blank thought content", null);
            }
            return answer;
        } catch (JsonProcessingException e) {
            var invalid = new MalformedStructuredOutputException("LLM " + pass + " returned malformed structured output"
                    + (result.provider() == null ? "" : ": " + result.provider().describe()), e);
            exchange.setProperty("latestPrimitiveFailure", invalid.getMessage());
            projections.record(exchange, "LLM_PASS_FAILED");
            throw invalid;
        } catch (MalformedStructuredOutputException invalid) {
            exchange.setProperty("latestPrimitiveFailure", invalid.getMessage());
            projections.record(exchange, "LLM_PASS_FAILED");
            throw invalid;
        }
    }

    private void clearLlmExchangeState(Exchange exchange) {
        exchange.removeProperty("llmJob");
        exchange.removeProperty(LlmExecutionContext.PROPERTY);
    }

    private LlmJobResult requireSucceeded(LlmJobResult llm, String pass) {
        if (llm == null) {
            throw new FrameworkPrimitiveException("LLM " + pass + " did not return a result");
        }
        if (llm.status() != LlmJobStatus.SUCCEEDED) {
            if (llm.passType() == LlmPassType.SYNTHESIS || llm.passType() == LlmPassType.CONSOLIDATION) {
                if (llm.failureKind() == LlmJobResult.FailureKind.EMPTY_RESPONSE) {
                    throw new MalformedStructuredOutputException(llm.error(), null);
                }
                if (llm.failureKind() == LlmJobResult.FailureKind.TRANSIENT_PROVIDER) {
                    throw new TransientMemoryFailure(llm.error());
                }
            }
            throw new FrameworkPrimitiveException("LLM " + pass + " failed: " + firstNonBlank(llm.error(), "unknown error"));
        }
        if (llm.content() == null || llm.content().isBlank()) {
            throw new FrameworkPrimitiveException("LLM " + pass + " returned empty content");
        }
        return llm;
    }

    private LlmJobEnvelope llmRequest(Exchange exchange, String requestedLane, LlmPassType passType,
                                      String primitivePrompt, String prompt, String schema, String toolProfile) {
        AgentRun run = currentRun(exchange);
        String lane = firstNonBlank(requestedLane, currentRoutine(exchange).laneFor(passType),
                RoutineDefinition.FRAMEWORK_DEFAULT_LANE);
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("routineId", run.routineId());
        if (primitivePrompt != null) {
            metadata.put("primitivePrompt", primitivePrompt);
        }
        if (toolProfile != null) {
            metadata.put("toolProfile", toolProfile);
        }
        if (schema != null && !schema.isBlank()) {
            metadata.put(LlmExecutionContext.FORCE_SCHEMA, true);
        }
        if (passType == LlmPassType.CONSOLIDATION) {
            ThoughtStack stack = ThoughtStack.on(exchange);
            metadata.put("thoughtConsolidationDetails", consolidationDetails(stack.leaf(), stack.parentOfLeaf(), null));
        }
        return new LlmJobEnvelope(null, lane, passType, run.currentPrimitive() + ":" + run.currentId(),
                personas.getRequired(run.personaId()).name(), 0, prompt,
                prompts.primitiveSystemPrompt(exchange, passType), schema, metadata, null);
    }

    private void markCurrent(Exchange exchange, String primitive, String id) {
        AgentRun run = currentRun(exchange);
        run.currentPrimitive(primitive);
        run.currentId(id);
        exchange.removeProperty("latestPrimitiveFailure");
    }

    private void recordThoughtRewritten(Exchange exchange, ThoughtFrame frame, String primitive, String cause) {
        var details = thoughtEventDetails(frame);
        details.put("primitive", primitive);
        details.put("cause", cause);
        projections.record(exchange, "THOUGHT_REWRITTEN", details);
    }

    private void recordThoughtExited(Exchange exchange, ThoughtFrame frame, boolean root, boolean emptyChild) {
        var details = thoughtEventDetails(frame);
        details.put("root", root);
        details.put("emptyChild", emptyChild);
        projections.record(exchange, "THOUGHT_EXITED", details);
    }

    private static LinkedHashMap<String, Object> thoughtEventDetails(ThoughtFrame frame) {
        LinkedHashMap<String, Object> details = new LinkedHashMap<>();
        details.put("thoughtName", frame.name());
        details.put("thoughtId", frame.id());
        details.put("content", frame.content());
        details.put("timestamp", Instant.now().toString());
        return details;
    }

    private Map<String, Object> consolidationDetails(ThoughtFrame child, ThoughtFrame parent, String resultingParentContent) {
        LinkedHashMap<String, Object> details = new LinkedHashMap<>();
        details.put("sourceChild", thoughtIdentity(child));
        details.put("destinationParent", thoughtIdentity(parent));
        details.put("finalChildContent", child.content());
        if (resultingParentContent != null) {
            details.put("resultingParentContent", resultingParentContent);
        }
        details.put("timestamp", Instant.now().toString());
        return details;
    }

    private Map<String, Object> thoughtIdentity(ThoughtFrame frame) {
        LinkedHashMap<String, Object> identity = new LinkedHashMap<>();
        identity.put("id", frame.id());
        identity.put("name", frame.name());
        identity.put("purpose", frame.context());
        identity.put("maxTokens", frame.maxTokens());
        identity.put("updatedAt", frame.updatedAt());
        return identity;
    }

    private ThoughtFrame requireLeaf(ThoughtStack stack, String operation) {
        ThoughtFrame leaf = stack.leaf();
        if (leaf == null) {
            throw new IllegalStateException("Cannot run " + operation + " because no active thought is present");
        }
        return leaf;
    }

    private List<String> decisionChoices(String rawChoices) {
        if (rawChoices == null || rawChoices.isBlank()) {
            return List.of("yes", "no");
        }
        List<String> choices = java.util.Arrays.stream(rawChoices.split(","))
                .map(String::strip)
                .filter(choice -> !choice.isBlank())
                .distinct()
                .toList();
        if (choices.size() < 2) {
            throw new IllegalArgumentException("tack:decide requires at least two distinct choices");
        }
        return choices;
    }

    private String decisionSchema(List<String> choices) throws Exception {
        var root = objectMapper.createObjectNode();
        root.put("type", "object");
        var properties = root.putObject("properties");
        var result = properties.putObject("result");
        result.put("type", "string");
        var allowed = result.putArray("enum");
        choices.forEach(allowed::add);
        properties.putObject("confidence").put("type", "number");
        properties.putObject("reason").put("type", "string");
        root.putArray("required")
                .add("result")
                .add("confidence")
                .add("reason");
        root.put("additionalProperties", false);
        return objectMapper.writeValueAsString(root);
    }

    static AgentRun currentRun(Exchange exchange) {
        AgentRun run = exchange.getProperty("agentRun", AgentRun.class);
        if (run == null) throw new IllegalStateException("No AgentRun on exchange");
        return run;
    }

    static RoutineDefinition currentRoutine(Exchange exchange) {
        return exchange.getProperty("routine", RoutineDefinition.class);
    }

    private <T> T parse(String content, Class<T> type) throws Exception {
        if (content == null || content.isBlank()) throw new IllegalArgumentException("LLM returned empty content for " + type.getSimpleName());
        return objectMapper.readValue(content, type);
    }

    private record ThoughtContentAnswer(String content, List<Integer> invalidateParentIdentifiers,
                                        List<Integer> excludeChildIdentifiers) {}

    private record DecisionAnswer(String result, Double confidence, String reason) {}

}
