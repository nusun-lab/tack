package us.nusun.tack.framework.profiler;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.output.TokenUsage;
import io.micrometer.prometheus.PrometheusConfig;
import io.micrometer.prometheus.PrometheusMeterRegistry;
import org.apache.camel.Exchange;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.component.langchain4j.agent.api.AiAgentBody;
import org.junit.jupiter.api.Test;
import us.nusun.tack.framework.inference.LlmJobEnvelope;
import us.nusun.tack.framework.inference.LlmJobResult;
import us.nusun.tack.framework.inference.LlmPassType;
import us.nusun.tack.framework.inference.memory.ToolLoopGuardChatMemory;
import us.nusun.tack.framework.routine.TackComponent;
import us.nusun.tack.framework.routine.TackHeaders;
import us.nusun.tack.framework.run.AgentRun;
import us.nusun.tack.framework.tests.support.FrameworkFixtures;
import us.nusun.tack.framework.tests.support.TestCamelContexts;
import us.nusun.tack.framework.tests.support.TestTokenCountEstimator;
import us.nusun.tack.framework.tool.mcp.McpClientFactory;

import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

class ProfiledRoutineTest {
    @Test
    void toolFreeRetryAndInterruptedActHaveOneStepAndDifferentTechnicalAndReportedOutcomes() throws Exception {
        var metrics = new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);
        var profiler = new ExecutionProfiler(metrics);
        var timeline = new RunTimeline(metrics);
        var attempts = new AtomicInteger();
        try (var context = TestCamelContexts.quiet()) {
            var llm = context.createProducerTemplate();
            context.addService(llm);
            var executor = FrameworkFixtures.primitiveExecutor(FrameworkFixtures.projectionStore(), llm);
            FrameworkFixtures.set(executor, "profiler", profiler);
            context.addComponent("tack", new TackComponent(executor));
            context.addRoutes(new RouteBuilder() {
                public void configure() {
                    errorHandler(noErrorHandler());
                    from("direct:routine")
                            .setHeader(TackHeaders.THOUGHT_PURPOSE, constant("Private purpose"))
                            .to("tack:thought-enter?name=review&maxTokens=200")
                            .setHeader(TackHeaders.PROMPT, constant("Inspect"))
                            .to("tack:act?id=inspect&toolProfile=profile-gamma")
                            .setHeader(TackHeaders.PROMPT, constant("Choose"))
                            .to("tack:decide?id=focus&choices=wait,review")
                            .to("tack:thought-exit?name=wrong");
                    from("direct:llm").process(exchange -> {
                        FrameworkFixtures.jobFactory().prepare(exchange);
                        var job = exchange.getMessage().getBody(LlmJobEnvelope.class);
                        var worker = context.getEndpoint("direct:llm").createExchange();
                        FrameworkFixtures.restoreJob(worker, job);
                        profiler.claimed(worker, job, 3L);
                        boolean action = job.passType() == LlmPassType.ACTION;
                        if (job.passType() == LlmPassType.SYNTHESIS) {
                            assertEquals(1, metrics.get("tack.step.interruptions").tag("reason", "budget").counter().count());
                            assertNull(metrics.find("tack.step.exits").tag("step", "inspect").counter());
                        }
                        ChatModel model = new ChatModel() {
                            @Override public ChatResponse doChat(ChatRequest request) {
                                String reply = switch (job.passType()) {
                                    case DECISION -> "{\"result\":\"wait\",\"reason\":\"private reason\"}";
                                    case SYNTHESIS -> attempts.incrementAndGet() == 1 ? "{" :
                                            "{\"content\":\"evidence\",\"summary\":\"limited\",\"outcome\":\"FAILED\",\"confidence\":0.4}";
                                    default -> ToolLoopGuardChatMemory.ToolCallBudgetExceededException.PREFIX + " limit";
                                };
                                return ChatResponse.builder().aiMessage(new AiMessage(reply)).tokenUsage(new TokenUsage(13, 7)).build();
                            }
                        };
                        var factory = FrameworkFixtures.agentFactory(job.laneId(), model, new McpClientFactory(),
                                new TestTokenCountEstimator(), 12000, 4, null);
                        String text = factory.createAgent(worker).chat(new AiAgentBody<>(job.prompt(), job.systemPrompt(),
                                job.jobId().toString()), null).content();
                        exchange.getMessage().setBody(LlmJobResult.succeeded(job, "model", text, action ? null : text, Instant.now()));
                    });
                }
            });
            context.start();
            Exchange result = llm.request("direct:routine", e -> {
                var seed = FrameworkFixtures.exchangeWithRun(FrameworkFixtures.PERSONA_A, FrameworkFixtures.ROUTINE_A);
                for (String key : new String[]{"mission", "agentRun", "routine"}) e.setProperty(key, seed.getProperty(key));
                timeline.start(e.getProperty("agentRun", AgentRun.class));
            });
            timeline.finish(result.getProperty("agentRun", AgentRun.class));
            assertInstanceOf(IllegalStateException.class, result.getException());
            assertTrue(result.getException().getMessage().contains("wrong"));
            assertEquals(2, attempts.get());
            assertEquals(1, metrics.get("tack.step.duration").tag("step", "inspect").timer().count());
            assertEquals(1, metrics.get("tack.step.failures").tag("step", "wrong").counter().count());
            assertNull(metrics.find("tack.step.failures").tag("step", "inspect").counter());
            assertEquals(1, metrics.get("tack.step.interruptions").tag("reason", "budget").counter().count());
            assertEquals(1, metrics.get("tack.step.exits").tags("step", "inspect", "reason", "budget").counter().count());
            assertEquals(1, metrics.get("tack.step.exits").tags("step", "focus", "reason", "other").counter().count());
            assertEquals(1, metrics.get("tack.step.exits").tags("step", "wrong", "reason", "other").counter().count());
            assertEquals(1, metrics.get("tack.step.results").tag("result", "FAILED").counter().count());
            assertEquals(1, metrics.get("tack.step.results").tag("result", "wait").counter().count());
            assertNull(metrics.find("tack.step.confidence").tag("step", "focus").summary());
            assertEquals(39, metrics.get("tack.model.tokens").tags("step", "inspect", "direction", "input")
                    .counters().stream().mapToDouble(value -> value.count()).sum());
            var view = new ProfileView(metrics, timeline, new ProfileHistory(Optional.empty(), Optional.empty(),
                    Optional.empty(), new ObjectMapper())).view(null);
            var names = view.samples().stream().map(ProfileView.Sample::metric).collect(Collectors.toSet());
            assertTrue(names.containsAll(java.util.Set.of("tack_step_duration_seconds_count", "tack_step_duration_seconds_bucket",
                    "tack_step_exits_total", "tack_step_confidence_bucket", "tack_model_tokens_total", "tack_step_results_total",
                    "tack_persona_time_seconds_sum", "tack_step_failures_total")), names::toString);
            assertFalse(view.toString().contains("private reason"));
        }
    }
}
