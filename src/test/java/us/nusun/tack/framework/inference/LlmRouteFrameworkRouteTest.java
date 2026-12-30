package us.nusun.tack.framework.inference;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.service.Result;
import io.micrometer.prometheus.PrometheusConfig;
import io.micrometer.prometheus.PrometheusMeterRegistry;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.memory.chat.MessageWindowChatMemory;
import org.apache.camel.CamelContext;
import org.apache.camel.CamelExecutionException;
import org.apache.camel.Exchange;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.component.langchain4j.agent.api.Agent;
import org.apache.camel.component.langchain4j.agent.api.AgentFactory;
import org.apache.camel.component.kafka.KafkaConstants;
import org.apache.camel.component.kafka.consumer.KafkaManualCommit;
import org.apache.camel.impl.DefaultCamelContext;
import org.apache.camel.model.ToDynamicDefinition;
import org.apache.camel.model.TryDefinition;
import org.jboss.logmanager.LogContext;
import org.jboss.logmanager.Logger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import us.nusun.tack.framework.profiler.ExecutionProfiler;
import us.nusun.tack.framework.routine.TackComponent;
import us.nusun.tack.framework.routine.TackHeaders;
import us.nusun.tack.framework.sandbox.OpenShellGrpcClient;
import us.nusun.tack.framework.sandbox.PersonaSandboxManager;
import us.nusun.tack.framework.tests.support.TestTokenCountEstimator;
import us.nusun.tack.framework.tool.ToolProfile;
import us.nusun.tack.framework.tool.ToolProfileRegistry;
import us.nusun.tack.framework.tool.mcp.McpClientFactory;
import us.nusun.tack.framework.tests.support.FrameworkFixtures;
import us.nusun.tack.framework.logging.LogTokens;
import us.nusun.tack.framework.tests.support.StubKafkaComponent;
import us.nusun.tack.framework.tests.support.TestCamelContexts;
import us.nusun.tack.framework.tests.support.TestJson;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LlmRouteFrameworkRouteTest {
    @Test
    void contextExhaustionAfterARealToolCallReachesSynthesisAndTheProfiler() throws Exception {
        var calls = new AtomicInteger();
        var model = new ChatModel() {
            @Override public ChatResponse doChat(ChatRequest request) {
                var message = calls.incrementAndGet() == 1
                        ? new AiMessage(List.of(ToolExecutionRequest.builder().name("mission_roster")
                                .id("first").arguments("{}").build()))
                        : new AiMessage("""
                                {"content":"Roster inspected","summary":"Retained","outcome":"PARTIAL",
                                 "durableProgress":false,"confidence":0.8,"identifiers":[],"invalidateIdentifiers":[]}
                                """);
                return ChatResponse.builder().aiMessage(message).build();
            }
        };
        // The prompts fit, but the tool request alone exceeds the transcript budget.
        var factory = FrameworkFixtures.agentFactory("low-pass", model, new McpClientFactory(),
                new TestTokenCountEstimator(), 5, 4, null);
        var metrics = new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);
        var result = inspect(factory, metrics, "mission_roster: (none)");
        assertEquals(2, calls.get());
        assertEquals(List.of("mission_roster"), result.getProperty("lastSuccessfulTools"));
        assertEquals(true, result.getProperty("act.inspect.budgetExhausted"));
        for (String meter : List.of("tack.step.interruptions", "tack.step.exits")) {
            assertEquals(1, metrics.get(meter).tags("step", "inspect", "reason", "budget").counter().count());
        }
    }

    @ParameterizedTest
    @CsvSource({"0,true", "17,true", "17,false"})
    void sandboxExitSurvivesCompactionAndInterruptedSynthesis(int exit, boolean profiled) throws Exception {
        var executions = new AtomicInteger();
        var shell = new OpenShellGrpcClient(true, 1, 1, 1, "unused") {
            @Override public SandboxExecResult exec(String sandbox, String command, String workdir) {
                executions.incrementAndGet();
                return new SandboxExecResult(exit, "x".repeat(4000), "diagnostic-tail");
            }
        };
        var notice = new AtomicReference<ToolExecutionResultMessage>();
        var model = new ChatModel() {
            int round;
            @Override public ChatResponse doChat(ChatRequest request) {
                if (++round == 2) {
                    notice.set((ToolExecutionResultMessage) request.messages().getLast());
                }
                // The second proposal exceeds the tool-call limit. Synthesis must see the raw receipt.
                var message = round <= 2
                        ? new AiMessage(List.of(ToolExecutionRequest.builder().name("sandbox_exec")
                                .id("call-" + round).arguments("{\"command\":\"check\",\"workdir\":\"/sandbox\"}").build()))
                        : new AiMessage("""
                                {"content":"Command observed","summary":"Retained","outcome":"PARTIAL",
                                 "durableProgress":false,"confidence":0.8,"identifiers":[],"invalidateIdentifiers":[]}
                                """);
                return ChatResponse.builder().aiMessage(message).build();
            }
        };
        var factory = FrameworkFixtures.agentFactory("low-pass", model, new McpClientFactory(),
                new TestTokenCountEstimator(), 180, 1, null);
        FrameworkFixtures.set(factory, "sandboxes", new PersonaSandboxManager(shell, null, new LogTokens(false), ""));
        FrameworkFixtures.set(factory, "toolProfiles", new ToolProfileRegistry(List.of(
                ToolProfile.builder(FrameworkFixtures.PROFILE_GAMMA).allowTools("sandbox", "sandbox_exec").build())));
        var metrics = profiled ? new PrometheusMeterRegistry(PrometheusConfig.DEFAULT) : null;
        var result = inspect(factory, metrics, "diagnostic-tail");
        assertEquals(1, executions.get());
        if (profiled) {
            assertEquals(1, metrics.get("tack.tool.duration").tag("server", "sandbox").timer().count());
            assertEquals(exit == 0 ? 0 : 1, metrics.find("tack.tool.failures").tag("reason", "nonzero")
                    .counters().stream().mapToDouble(counter -> counter.count()).sum());
        }
        assertEquals("PARTIAL", result.getProperty("act.inspect.outcome"));
        assertEquals(exit == 0 ? List.of("sandbox_exec") : List.of(), result.getProperty("lastSuccessfulTools"));
        assertFalse(notice.get().isError(), "the tool invocation itself completed");
        assertTrue(notice.get().text().contains("Output omitted"));
        assertTrue(notice.get().text().contains("exitCode=" + exit), notice.get().text());
    }

    private static Exchange inspect(AgentFactory factory, PrometheusMeterRegistry metrics, String receipt) throws Exception {
        var kafka = new StubKafkaComponent((topic, exchange) -> {
            if (topic.equals("test.llm.requests.low")) {
                var job = exchange.getProperty("llmJob", LlmJobEnvelope.class);
                if (job.passType() == LlmPassType.SYNTHESIS) {
                    assertTrue(job.prompt().contains(receipt));
                }
                emitWorkerRequest(exchange.getContext().getComponent("kafka", StubKafkaComponent.class),
                        exchange.getMessage().getBody(String.class), () -> {});
            }
        });
        var profiler = metrics == null ? null : new ExecutionProfiler(metrics);
        try (var context = context(new InFlightReplyManager(), kafka, factory, profiler)) {
            var producer = context.createProducerTemplate();
            context.addService(producer);
            var executor = FrameworkFixtures.primitiveExecutor(FrameworkFixtures.projectionStore(), producer);
            FrameworkFixtures.set(executor, "profiler", profiler);
            context.addComponent("tack", new TackComponent(executor));
            context.addRoutes(new RouteBuilder() {
                @Override public void configure() {
                    from("direct:inspect")
                            .setHeader(TackHeaders.THOUGHT_PURPOSE, constant("Review"))
                            .to("tack:thought-enter?name=review&maxTokens=200")
                            .setHeader(TackHeaders.PROMPT, constant("Inspect"))
                            .to("tack:act?id=inspect&toolProfile=profile-gamma");
                }
            });
            context.start();
            var result = producer.request("direct:inspect", exchange -> {
                var seed = FrameworkFixtures.exchangeWithRun(FrameworkFixtures.PERSONA_A, FrameworkFixtures.ROUTINE_A);
                seed.getProperties().forEach(exchange::setProperty);
            });
            assertNull(result.getException());
            assertEquals("Retained", result.getProperty("act.inspect.summary"));
            assertEquals(true, result.getProperty("act.inspect.interrupted"));
            return result;
        }
    }

    @Test
    void invalidTimeoutPreventsPublicationAndRegistration() throws Exception {
        for (String key : List.of("llm.reply-timeout-ms", "llm.claim-timeout-ms")) {
            var replies = new InFlightReplyManager();
            var kafka = new StubKafkaComponent();
            try (var context = context(replies, kafka)) {
                context.start();
                var producer = context.createProducerTemplate();
                for (String value : List.of("invalid", "0", "-1")) {
                    var config = new Properties();
                    config.setProperty(key, value);
                    context.getPropertiesComponent().setOverrideProperties(config);
                    var job = new LlmJobEnvelope(null, "low-pass", LlmPassType.ACTION, null, null, 0,
                            "Check configuration", null, null, Map.of("agentRunId", "timeout-test"), null);
                    var failure = assertThrows(CamelExecutionException.class, () -> producer.requestBody("direct:llm", job));
                    assertTrue(kafka.sentTo("test.llm.requests.low").isEmpty(), key + "=" + value);
                    assertEquals(0, replies.inFlightCount());
                    assertTrue(failure.getCause().getMessage().contains(key));
                }
            }
        }
    }

    @Test
    void nestedLlmRouteReturnsResultWithoutDeadLetterForCallerFailure() throws Exception {
        InFlightReplyManager replies = new InFlightReplyManager();
        StubKafkaComponent kafka = new StubKafkaComponent((topic, exchange) -> {
            LlmJobEnvelope queued = exchange.getProperty("llmJob", LlmJobEnvelope.class);
            if (queued != null && "high-pass".equals(queued.laneId()) && queued.passType() == LlmPassType.ACTION) {
                replies.complete(LlmJobResult.succeeded(queued, "test-model", "{\"result\":\"ok\"}", "{\"result\":\"ok\"}", Instant.now()));
            }
        });

        try (DefaultCamelContext context = context(replies, kafka)) {
            context.addRoutes(new RouteBuilder() {
                @Override
                public void configure() {
                    from("direct:caller")
                            .to("direct:llm")
                            .throwException(new IllegalStateException("Caller failed after inference"));
                }
            });
            context.start();

            var request = new LlmJobEnvelope(null, "high-pass", LlmPassType.ACTION, null, null, 0, "Return a JSON result.",
                    null, "classpath:schemas/framework/text-result-schema.json",
                    Map.of("personaId", FrameworkFixtures.PERSONA_A, "agentRunId", "run:/high?partition=stable",
                            "toolProfile", FrameworkFixtures.PROFILE_GAMMA), null);
            Exchange result = context.createProducerTemplate().request("direct:caller",
                    exchange -> exchange.getMessage().setBody(request));
            assertEquals("Caller failed after inference", result.getException().getMessage());
            LlmJobResult body = result.getMessage().getBody(LlmJobResult.class);
            assertEquals(LlmJobStatus.SUCCEEDED, body.status());
            assertEquals("high-pass", body.laneId());
            assertEquals(LlmPassType.ACTION, body.passType());
            assertEquals("{\"result\":\"ok\"}", body.content());
            context.stop();
            assertEquals(List.of("test.llm.requests.high"), kafka.sentTopics());
            assertEquals("run:/high?partition=stable", kafka.sentTo("test.llm.requests.high").getFirst().getIn().getHeader(KafkaConstants.KEY));
            assertEquals(0, replies.inFlightCount());
        }
    }

    @Test
    void kafkaPublishEndpointsDoNotInterpolateDynamicKeysIntoUris() throws Exception {
        try (DefaultCamelContext context = context(new InFlightReplyManager(), new StubKafkaComponent())) {
            String requestUri = context.getRouteDefinition("llm").getOutputs().stream()
                    .filter(TryDefinition.class::isInstance)
                    .flatMap(step -> step.getOutputs().stream())
                    .filter(ToDynamicDefinition.class::isInstance)
                    .map(ToDynamicDefinition.class::cast)
                    .map(ToDynamicDefinition::getUri)
                    .findFirst()
                    .orElseThrow();
            String replyInput = context.getRouteDefinition("publish-llm-result-low-pass").getOutputs().toString();
            String deadLetterOutput = context.getRouteDefinition("publish-failed-llm-job-dlq").getOutputs().toString();

            assertEquals("kafka:${exchangeProperty.laneRequestTopic}?synchronous=true", requestUri);
            assertTrue(replyInput.contains("kafka:test.llm.replies.low"));
            assertTrue(deadLetterOutput.contains("kafka:{{llm.topic.dead-letter:llm.dead-letter}}"));
            assertTrue(!requestUri.contains("?key="));
            assertTrue(!replyInput.contains("?key="));
            assertTrue(!deadLetterOutput.contains("?key="));
        }
    }

    @Test
    void directLlmRoutePublishesDeadLetterAndClearsInFlightReplyWhenSchemaValidationFails() throws Exception {
        InFlightReplyManager replies = new InFlightReplyManager();
        StubKafkaComponent kafka = new StubKafkaComponent((topic, exchange) -> {
            LlmJobEnvelope queued = exchange.getProperty("llmJob", LlmJobEnvelope.class);
            if (queued != null && "low-pass".equals(queued.laneId()) && queued.passType() == LlmPassType.SYNTHESIS) {
                replies.complete(LlmJobResult.succeeded(queued, "test-model", "{\"wrong\":true}", "{\"wrong\":true}", Instant.now()));
            }
        });

        Logger camelErrorHandler = LogContext.getLogContext()
                .getLogger("org.apache.camel.processor.errorhandler.DefaultErrorHandler");
        java.util.logging.Level previousLevel = camelErrorHandler.getLevel();
        camelErrorHandler.setLevel(java.util.logging.Level.OFF);
        try (DefaultCamelContext context = context(replies, kafka)) {
            context.addRoutes(new RouteBuilder() {
                @Override
                public void configure() {
                    from("direct:caller").to("direct:llm");
                }
            });
            context.start();

            CamelExecutionException failure = assertThrows(
                    CamelExecutionException.class,
                    () -> context.createProducerTemplate().requestBody("direct:caller", structuredRequest("Return invalid JSON for the schema.")));

            assertTrue(failure.getMessage().contains("Exception occurred during execution"));
            assertEquals(0, replies.inFlightCount());
            await(() -> kafka.sentTopics().contains("llm.dead-letter"));
            Exchange deadLetterExchange = kafka.sentTo("llm.dead-letter").getFirst();
            String deadLetterJson = deadLetterExchange.getIn().getBody(String.class);
            assertTrue(deadLetterJson.contains("\"laneId\":\"low-pass\""));
            assertTrue(deadLetterJson.contains("\"passType\":\"SYNTHESIS\""));
            assertTrue(!deadLetterJson.contains("runtime" + "Id"));
            assertTrue(deadLetterJson.contains("\"failureMessage\""));
            assertTrue(deadLetterExchange.getIn().getHeader(KafkaConstants.KEY) instanceof UUID);
        } finally {
            camelErrorHandler.setLevel(previousLevel);
        }
    }

    @Test
    void directLlmRouteReportsMalformedStructuredOutputWithBoundedResponseContext() throws Exception {
        InFlightReplyManager replies = new InFlightReplyManager();
        StubKafkaComponent kafka = new StubKafkaComponent((topic, exchange) -> {
            LlmJobEnvelope queued = exchange.getProperty("llmJob", LlmJobEnvelope.class);
            if (queued != null && "low-pass".equals(queued.laneId()) && queued.passType() == LlmPassType.SYNTHESIS) {
                String truncated = "{\"result\":\"cut off";
                var result = LlmJobResult.succeeded(queued, "test-model", truncated, truncated, Instant.now(),
                        new LlmJobResult.ProviderDiagnostics("LENGTH", 2007, 8192, 10199, null));
                // The producer and consumer use a JSON result envelope.
                var mapper = new com.fasterxml.jackson.databind.ObjectMapper().findAndRegisterModules();
                try {
                    replies.complete(mapper.readValue(mapper.writeValueAsBytes(result), LlmJobResult.class));
                } catch (java.io.IOException failure) {
                    throw new java.io.UncheckedIOException(failure);
                }
            }
        });

        Logger camelErrorHandler = LogContext.getLogContext()
                .getLogger("org.apache.camel.processor.errorhandler.DefaultErrorHandler");
        java.util.logging.Level previousLevel = camelErrorHandler.getLevel();
        camelErrorHandler.setLevel(java.util.logging.Level.OFF);
        try (DefaultCamelContext context = context(replies, kafka)) {
            context.start();

            assertThrows(
                    CamelExecutionException.class,
                    () -> context.createProducerTemplate().requestBody("direct:llm", structuredRequest("Return truncated JSON.")));

            await(() -> kafka.sentTopics().contains("llm.dead-letter"));
            String deadLetterJson = kafka.sentTo("llm.dead-letter").getFirst().getIn().getBody(String.class);
            assertTrue(deadLetterJson.contains("reason=truncated-structured-output"));
            assertTrue(deadLetterJson.contains("lane=low-pass"));
            assertTrue(deadLetterJson.contains("passType=SYNTHESIS"));
            assertTrue(deadLetterJson.contains("responseChars=18"));
            assertTrue(deadLetterJson.contains("finishReason=LENGTH"));
            assertTrue(deadLetterJson.contains("inputTokens=2007"));
            assertTrue(deadLetterJson.contains("outputTokens=8192"));
            assertTrue(deadLetterJson.contains("totalTokens=10199"));
        } finally {
            camelErrorHandler.setLevel(previousLevel);
        }
    }

    @Test
    void unownedRequestIsCommittedWithoutExecuting() throws Exception {
        InFlightReplyManager replies = new InFlightReplyManager();
        StubKafkaComponent kafka = new StubKafkaComponent();

        try (DefaultCamelContext context = context(replies, kafka)) {
            context.start();
            LlmJobEnvelope queued = FrameworkFixtures.queuedJob(new us.nusun.tack.framework.inference.LlmJobEnvelope(
                    null, "low-pass", LlmPassType.ACTION, "test", "Persona A", 0, "prompt", "system", null, Map.of(), null));
            AtomicInteger committed = new AtomicInteger();
            emitWorkerRequest(kafka, TestJson.write(queued), committed::incrementAndGet);
            assertEquals(1, committed.get());
            assertTrue(kafka.sentTopics().isEmpty());
        }
    }

    @Test
    void llmWorkerPublishesSuccessfulAgentResultToReplyTopic() throws Exception {
        InFlightReplyManager replies = new InFlightReplyManager();
        StubKafkaComponent kafka = new StubKafkaComponent();

        try (DefaultCamelContext context = context(replies, kafka)) {
            context.start();
            LlmJobEnvelope queued = FrameworkFixtures.queuedJob(new LlmJobEnvelope(
                    UUID.randomUUID(),
                    "low-pass",
                    LlmPassType.SYNTHESIS,
                    "test",
                    "test",
                    0,
                    "Return JSON.",
                    "Return only JSON.",
                    null,
                    Map.of(),
                    null));
            String json = TestJson.write(queued);
            replies.register(queued.jobId());

            AtomicInteger committed = new AtomicInteger();
            emitWorkerRequest(kafka, json, committed::incrementAndGet);
            emitWorkerRequest(kafka, json, committed::incrementAndGet);

            await(() -> kafka.sentTopics().contains("test.llm.replies.low"));
            assertEquals(2, committed.get());
            assertEquals(1, kafka.sentTo("test.llm.replies.low").size());
            assertEquals(LlmJobStatus.SUCCEEDED, replies.await(queued.jobId(), 100).status());
            String replyJson = kafka.sentTo("test.llm.replies.low").getFirst().getIn().getBody(String.class);
            assertTrue(replyJson.contains("\"jobId\":\"" + queued.jobId() + "\""));
            assertTrue(replyJson.contains("\"status\":\"SUCCEEDED\""));
            assertTrue(replyJson.contains("\"content\":\"{\\\"result\\\":\\\"worker-ok\\\"}\""));
        }
    }

    @Test
    void workerReturnsSuccessfulRawEvidenceToTheWaitingCallerWithoutPublishingIt() throws Exception {
        var replies = new InFlightReplyManager();
        var kafka = new StubKafkaComponent();
        try (var context = context(replies, kafka, fakeAgentFactory())) {
            context.start();
            var queued = FrameworkFixtures.queuedJob(new LlmJobEnvelope(null, "low-pass", LlmPassType.ACTION,
                    "test", "test", 0, "Inspect", null, null, Map.of(), null));
            replies.register(queued.jobId());
            emitWorkerRequest(kafka, TestJson.write(queued), () -> {});

            var reply = replies.awaitReply(queued.jobId(), 100);
            assertTrue(reply.evidence().containsLocator("Exact-Id-2948"));
            assertFalse(reply.evidence().containsLocator("Guessed-Id-2948"));
            var wire = kafka.sentTo("test.llm.replies.low").getFirst().getIn().getBody(String.class);
            assertFalse(wire.contains("Exact-Id-2948"));
            assertFalse(wire.contains("Guessed-Id-2948"));
        }
    }

    @Test
    void workerRecoversAnEmptyActionReportWithSuccessfulToolEvidence() throws Exception {
        var replies = new InFlightReplyManager();
        var kafka = new StubKafkaComponent();
        try (var context = context(replies, kafka, fakeAgentFactory(null))) {
            context.start();
            var queued = FrameworkFixtures.queuedJob(new LlmJobEnvelope(null, "low-pass", LlmPassType.ACTION,
                    "test", "test", 0, "Inspect", null, null, Map.of(), null));
            replies.register(queued.jobId());
            emitWorkerRequest(kafka, TestJson.write(queued), () -> {});

            var reply = replies.awaitReply(queued.jobId(), 100);
            assertTrue(reply.result().actionInterrupted());
            assertTrue(reply.result().content().contains("reason=empty-final-content"));
            assertTrue(reply.evidence().containsLocator("Exact-Id-2948"));
            assertFalse(reply.evidence().containsLocator("Guessed-Id-2948"));
            assertTrue(kafka.sentTo("llm.dead-letter").isEmpty());
        }
    }

    @Test
    void failedOffsetCommitCannotClaimOrExecuteTheJob() throws Exception {
        InFlightReplyManager replies = new InFlightReplyManager();
        StubKafkaComponent kafka = new StubKafkaComponent();

        try (DefaultCamelContext context = context(replies, kafka)) {
            context.start();
            LlmJobEnvelope queued = FrameworkFixtures.queuedJob(structuredRequest("Return JSON."));
            replies.register(queued.jobId());
            String json = TestJson.write(queued);
            try {
                emitWorkerRequest(kafka, json, () -> { throw new IllegalStateException("Partition was revoked"); });
            } catch (Exception failure) {
                assertTrue(failure.getMessage().contains("Partition was revoked"));
            }
            assertTrue(kafka.sentTopics().isEmpty());

            emitWorkerRequest(kafka, json, () -> {});
            assertTrue(kafka.sentTopics().isEmpty());
            assertEquals(LlmJobResult.FailureKind.REJECTED_BEFORE_CLAIM,
                    replies.await(queued.jobId(), 100).failureKind());
            emitWorkerRequest(kafka, json, () -> {});
            assertTrue(kafka.sentTopics().isEmpty());
        }
    }

    @Test
    void replyTopicFailureDoesNotLoseTheTerminalResultOrReplayTheWorker() throws Exception {
        InFlightReplyManager replies = new InFlightReplyManager();
        StubKafkaComponent kafka = new StubKafkaComponent((topic, exchange) -> {
            if ("test.llm.replies.low".equals(topic)) {
                throw new IllegalStateException("Reply topic unavailable");
            }
        });

        try (DefaultCamelContext context = context(replies, kafka)) {
            context.start();
            LlmJobEnvelope queued = FrameworkFixtures.queuedJob(structuredRequest("Return JSON."));
            replies.register(queued.jobId());
            String json = TestJson.write(queued);
            try {
                emitWorkerRequest(kafka, json, () -> {});
            } catch (Exception failure) {
                assertTrue(failure.getMessage().contains("Reply topic unavailable"));
            }
            assertEquals(LlmJobStatus.SUCCEEDED, replies.await(queued.jobId(), 100).status());

            emitWorkerRequest(kafka, json, () -> {});
            assertEquals(1, kafka.sentTo("test.llm.replies.low").size());
        }
    }

    @Test
    void llmWorkerConvertsAgentValidationFailureToFailedReplyAndDeadLetter() throws Exception {
        InFlightReplyManager replies = new InFlightReplyManager();
        StubKafkaComponent kafka = new StubKafkaComponent();

        try (DefaultCamelContext context = context(replies, kafka, nullBodyAgentFactory())) {
            context.start();
            LlmJobEnvelope queued = FrameworkFixtures.queuedJob(new LlmJobEnvelope(
                    UUID.randomUUID(),
                    "low-pass",
                    LlmPassType.SYNTHESIS,
                    "test",
                    "test",
                    0,
                    "Return JSON.",
                    "Return only JSON.",
                    null,
                    Map.of("primitive", "test-synthesis"),
                    null));

            replies.register(queued.jobId());
            emitWorkerRequest(kafka, TestJson.write(queued), () -> {});

            await(() -> kafka.sentTopics().contains("test.llm.replies.low") && kafka.sentTopics().contains("llm.dead-letter"));
            var failure = replies.await(queued.jobId(), 100);
            assertEquals(LlmJobStatus.FAILED, failure.status());
            assertEquals(LlmJobResult.FailureKind.EMPTY_RESPONSE, failure.failureKind());
            String replyJson = kafka.sentTo("test.llm.replies.low").getFirst().getIn().getBody(String.class);
            assertTrue(replyJson.contains("\"jobId\":\"" + queued.jobId() + "\""));
            assertTrue(replyJson.contains("\"status\":\"FAILED\""));
            assertTrue(replyJson.contains("LLM response failure: reason=empty-final-content"));

            Exchange deadLetterExchange = kafka.sentTo("llm.dead-letter").getFirst();
            String deadLetterJson = deadLetterExchange.getIn().getBody(String.class);
            assertTrue(deadLetterJson.contains("\"jobId\":\"" + queued.jobId() + "\""));
            assertTrue(deadLetterJson.contains("\"laneId\":\"low-pass\""));
            assertTrue(deadLetterJson.contains("\"passType\":\"SYNTHESIS\""));
            assertTrue(deadLetterJson.contains("LLM response failure: reason=empty-final-content"));
            assertTrue(deadLetterExchange.getIn().getHeader(KafkaConstants.KEY) instanceof UUID);
        }
    }

    private static void emitWorkerRequest(StubKafkaComponent kafka, String json, KafkaManualCommit commit) throws Exception {
        kafka.emit("test.llm.requests.low", json, exchange -> exchange.getMessage().setHeader(KafkaConstants.MANUAL_COMMIT, commit));
    }

    private static LlmJobEnvelope structuredRequest(String prompt) {
        return new LlmJobEnvelope(null, "low-pass", LlmPassType.SYNTHESIS, null, null, 0, prompt,
                null, "classpath:schemas/framework/text-result-schema.json", Map.of(), null);
    }

    private static DefaultCamelContext context(InFlightReplyManager replies, StubKafkaComponent kafka) throws Exception {
        return context(replies, kafka, fakeAgentFactory());
    }

    private static DefaultCamelContext context(InFlightReplyManager replies, StubKafkaComponent kafka, AgentFactory agentFactory) throws Exception {
        return context(replies, kafka, agentFactory, null);
    }

    private static DefaultCamelContext context(InFlightReplyManager replies, StubKafkaComponent kafka, AgentFactory agentFactory,
                                               ExecutionProfiler profiler) throws Exception {
        DefaultCamelContext context = TestCamelContexts.quiet();
        context.setAutowiredEnabled(false);
        context.getShutdownStrategy().setTimeout(1);
        Properties properties = new Properties();
        properties.setProperty("llm.consumer.group", "framework-test");
        properties.setProperty("llm.model-default.openai.model", "test-model");
        properties.setProperty("llm.reply-timeout-ms", "100");
        properties.setProperty("llm.topic.dead-letter", "llm.dead-letter");
        context.getPropertiesComponent().setOverrideProperties(properties);
        context.addComponent("kafka", kafka);
        context.getRegistry().bind("dynamicAgentFactory", agentFactory);
        FrameworkFixtures.bindCatalogBeans(context);
        LlmRoute route = new LlmRoute();
        FrameworkFixtures.set(route, "lanes", FrameworkFixtures.inferenceLaneRegistry());
        FrameworkFixtures.set(route, "jobFactory", FrameworkFixtures.jobFactory());
        LlmDeadLetterFactory deadLetters = new LlmDeadLetterFactory();
        FrameworkFixtures.set(route, "deadLetterFactory", deadLetters);
        var support = FrameworkFixtures.llmRouteSupport(replies, deadLetters, new LogTokens(false));
        FrameworkFixtures.set(support, "profiler", profiler);
        FrameworkFixtures.set(route, "routeSupport", support);
        context.addRoutes(route);
        return context;
    }

    private static AgentFactory fakeAgentFactory() {
        return fakeAgentFactory("{\"result\":\"worker-ok\"}");
    }

    private static AgentFactory fakeAgentFactory(String content) {
        return new AgentFactory() {
            private CamelContext camelContext;

            @Override
            public Agent createAgent(Exchange exchange) {
                if (LlmExecutionContext.require(exchange).passType() == LlmPassType.ACTION) {
                    var memory = MessageWindowChatMemory.withMaxMessages(8);
                    memory.add(ToolExecutionResultMessage.builder().id("ok").toolName("inspect").isError(false)
                            .text("Exact-Id-2948").build());
                    memory.add(ToolExecutionResultMessage.builder().id("failed").toolName("inspect").isError(true)
                            .text("Guessed-Id-2948").build());
                    exchange.setProperty(ActionEvidence.RAW_MEMORY_PROPERTY, memory);
                }
                return (aiAgentBody, toolProvider) -> Result.<String>builder()
                        .content(content)
                        .build();
            }

            @Override
            public CamelContext getCamelContext() {
                return camelContext;
            }

            @Override
            public void setCamelContext(CamelContext camelContext) {
                this.camelContext = camelContext;
            }
        };
    }

    private static AgentFactory nullBodyAgentFactory() {
        return new AgentFactory() {
            private CamelContext camelContext;

            @Override
            public Agent createAgent(Exchange exchange) {
                return (aiAgentBody, toolProvider) -> Result.<String>builder()
                        .content(null)
                        .build();
            }

            @Override
            public CamelContext getCamelContext() {
                return camelContext;
            }

            @Override
            public void setCamelContext(CamelContext camelContext) {
                this.camelContext = camelContext;
            }
        };
    }

    private static void await(BooleanSupplier condition) throws Exception {
        long deadline = System.currentTimeMillis() + 1000;
        while (System.currentTimeMillis() < deadline) {
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(10);
        }
        assertTrue(condition.getAsBoolean());
    }
}
