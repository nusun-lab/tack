package us.nusun.tack.framework.profiler;

import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.output.TokenUsage;
import dev.langchain4j.service.tool.ToolProvider;
import dev.langchain4j.service.tool.ToolProviderResult;
import dev.langchain4j.service.tool.ToolService;
import io.micrometer.core.instrument.MockClock;
import io.micrometer.core.instrument.Tags;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.prometheus.PrometheusConfig;
import io.micrometer.prometheus.PrometheusMeterRegistry;
import io.prometheus.client.CollectorRegistry;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.component.langchain4j.agent.api.AiAgentBody;
import org.junit.jupiter.api.Test;
import us.nusun.tack.framework.inference.LlmJobEnvelope;
import us.nusun.tack.framework.inference.LlmPassType;
import us.nusun.tack.framework.inference.memory.ToolLoopGuardChatMemory;
import us.nusun.tack.framework.run.AgentRun;
import us.nusun.tack.framework.run.AgentRunRequest;
import us.nusun.tack.framework.sandbox.OpenShellGrpcClient.SandboxExecResult;
import us.nusun.tack.framework.tests.support.FrameworkFixtures;
import us.nusun.tack.framework.tests.support.TestCamelContexts;
import us.nusun.tack.framework.tests.support.TestTokenCountEstimator;
import us.nusun.tack.framework.tool.mcp.McpClientFactory;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class ProfilerTest {
    @Test
    void typedFailuresArePropagatedAndAnObserverFailureCannotRepeatATool() {
        var registry = new SimpleMeterRegistry();
        var metrics = new PassMetrics(registry, Tags.empty(), Tags.of("profile", "inspection"));
        var request = ToolExecutionRequest.builder().name("read").arguments("{}").build();
        var timeout = new IllegalStateException(new TimeoutException("private"));
        var tool = metrics.instrument("camel", "read", (req, memory) -> { throw timeout; });
        assertSame(timeout, assertThrows(IllegalStateException.class, () -> tool.execute(request, "memory")));
        assertEquals(1, registry.get("tack.tool.duration").timer().count());
        assertEquals(1, registry.get("tack.tool.failures").tag("reason", "timeout").counter().count());

        var broken = new SimpleMeterRegistry();
        broken.config().onMeterAdded(meter -> { throw new IllegalStateException("observer"); });
        var effects = new AtomicInteger();
        var probe = new PassMetrics(broken, Tags.empty(), Tags.empty()).instrument("framework", "read",
                (req, memory) -> Integer.toString(effects.incrementAndGet()));
        assertEquals("1", probe.execute(request, "memory"));
        assertEquals(1, effects.get());
    }

    static class Shell {
        @Tool("Exercise a nonzero exit")
        public SandboxExecResult sandbox_exec() {
            return new SandboxExecResult(1, "stdout", "stderr");
        }
    }

    @Test
    void annotatedToolKeepsItsResultAndACommandFailureCountsOnce() {
        var registry = new SimpleMeterRegistry();
        var pass = new PassMetrics(registry, Tags.empty(), Tags.of("profile", "shell-access"));
        var tool = pass.instrument("sandbox", ToolService.findTools(new Shell()).getFirst());
        var request = ToolExecutionRequest.builder().name(tool.name()).arguments("{}").build();
        var result = tool.toolExecutor().executeWithContext(request,
                dev.langchain4j.invocation.InvocationContext.builder().chatMemoryId("memory").build());
        assertEquals(1, ((SandboxExecResult) result.result()).exitCode());
        assertEquals(1, registry.get("tack.tool.duration").tag("server", "sandbox").timer().count());
        assertEquals(1, registry.get("tack.tool.failures").tag("reason", "nonzero").counter().count());
    }

    @Test
    void rosterUsesTheSameNativeExecutorInsideTheDynamicAgent() {
        var registry = new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);
        var profiler = new ExecutionProfiler(registry);
        var model = new ChatModel() {
            int round;
            @Override public ChatResponse doChat(ChatRequest request) {
                var response = ++round == 1 ? new AiMessage(List.of(ToolExecutionRequest.builder()
                        .name("mission_roster").id("first").arguments("{}").build())) : new AiMessage("done");
                return ChatResponse.builder().aiMessage(response).build();
            }
        };
        var factory = FrameworkFixtures.agentFactory("low-pass", model, new McpClientFactory(),
                new TestTokenCountEstimator(), 12000, 2, null);
        var job = FrameworkFixtures.queuedJob(new LlmJobEnvelope(null, "low-pass", LlmPassType.ACTION, "test", "test", 0,
                "roster", "instruction", null, Map.of("personaId", FrameworkFixtures.PERSONA_A, "routineId", "staff",
                "missionId", "private-mission", "primitive", "act", "primitiveId", "contact",
                "toolProfile", FrameworkFixtures.PROFILE_GAMMA), null));
        var worker = FrameworkFixtures.agentExchange("low-pass", LlmPassType.ACTION);
        FrameworkFixtures.restoreJob(worker, job);
        profiler.claimed(worker, job, null);
        var result = factory.createAgent(worker).chat(new AiAgentBody<>("roster", "test", "staff"), null);
        assertEquals("done", result.content());
        assertEquals(1, registry.get("tack.tool.duration").tags("server", "framework", "tool", "mission_roster").timer().count());
        assertNull(registry.find("tack.tool.failures").counter());
        assertEquals(2, registry.get("tack.model.unmetered").tag("direction", "input").counter().count());
    }

    @Test
    void asyncDelayExcludesNestedProcessorAndIncludesLivePhase() throws Exception {
        var clock = new MockClock();
        var registry = new PrometheusMeterRegistry(PrometheusConfig.DEFAULT, new CollectorRegistry(), clock);
        var timeline = new RunTimeline(registry);
        var run = new AgentRun("run", "mission", null, new AgentRunRequest("p", "r", Map.of()));
        try (var context = TestCamelContexts.quiet()) {
            context.addLifecycleStrategy(timeline);
            context.addRoutes(new RouteBuilder() {
                @Override public void configure() {
                    from("direct:timing").process(e -> clock.add(Duration.ofSeconds(3)))
                        .delay(180).asyncDelayed()
                            .process(e -> {
                                assertEquals("execution", timeline.periods().getLast().phase());
                                assertTrue(timeline.sleepMillisByRun().isEmpty());
                                clock.add(Duration.ofSeconds(7));
                            }).end();
                }
            });
            context.start();
            timeline.start(run);
            var producer = context.createProducerTemplate();
            var done = producer.asyncSend("direct:timing", e -> e.setProperty("agentRun", run));
            for (int i = 0; i < 100 && !done.isDone() && timeline.periods().size() < 2; i++) Thread.sleep(2);
            assertEquals("sleep", timeline.periods().getLast().phase());
            assertEquals(Map.of("run", 0L), timeline.sleepMillisByRun());
            clock.add(Duration.ofSeconds(2));
            assertEquals(Map.of("run", 2000L), timeline.sleepMillisByRun());
            assertNull(done.get(5, TimeUnit.SECONDS).getException());
            timeline.finish(run);
            assertEquals(2, registry.get("tack.persona.time").tag("phase", "sleep").timer().totalTime(TimeUnit.SECONDS));
            assertEquals(10, registry.get("tack.persona.time").tag("phase", "execution").timer().totalTime(TimeUnit.SECONDS));
            assertEquals(3, timeline.periods().size());
            assertTrue(timeline.sleepMillisByRun().isEmpty());
        }
    }

    @Test
    void existingRoutesWithStandaloneDelayResumeAndFailuresRemainVisible() throws Exception {
        var registry = new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);
        var timeline = new RunTimeline(registry);
        var run = new AgentRun("run", "mission", null, new AgentRunRequest("p", "r", Map.of()));
        try (var context = TestCamelContexts.quiet()) {
            context.addRoutes(new RouteBuilder() {
                @Override public void configure() {
                    errorHandler(noErrorHandler());
                    from("direct:standalone").choice()
                            .when(body().isEqualTo("pause")).delay(20).syncDelayed().endChoice()
                            .otherwise().setBody(constant("skip")).end()
                            .throwException(new IllegalStateException("after delay"));
                }
            });
            context.addLifecycleStrategy(timeline);
            context.start();
            timeline.start(run);
            var result = context.createProducerTemplate().request("direct:standalone", e -> {
                e.getMessage().setBody("pause");
                e.setProperty("agentRun", run);
            });
            timeline.finish(run);
            assertEquals("after delay", result.getException().getMessage());
            assertEquals(List.of("execution", "sleep", "execution"),
                    timeline.periods().stream().map(RunTimeline.Period::phase).toList());
            assertTrue(registry.get("tack.persona.time").tag("phase", "sleep").timer().totalTime(TimeUnit.MILLISECONDS) >= 10);
        }
    }

    @Test
    void parallelPassesIncludeIntermediateAndBudgetTerminatedResponsesExactlyOnce() throws Exception {
        var registry = new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);
        var profiler = new ExecutionProfiler(registry);
        var effects = new AtomicInteger();
        try (var workers = Executors.newFixedThreadPool(2)) {
            var a = workers.submit(() -> exercise(profiler, "high-pass", "first", false, effects));
            var b = workers.submit(() -> assertThrows(ToolLoopGuardChatMemory.ToolCallBudgetExceededException.class,
                    () -> exercise(profiler, "low-pass", "second", true, effects)));
            a.get(15, TimeUnit.SECONDS);
            b.get(15, TimeUnit.SECONDS);
        }
        assertEquals(2, effects.get());
        for (String routine : List.of("first", "second")) {
            String lane = routine.equals("first") ? "high-pass" : "low-pass";
            assertEquals(2, registry.get("tack.model.calls").tags("routine", routine, "lane", lane).counter().count());
            assertEquals(33, registry.get("tack.model.tokens").tags("routine", routine, "direction", "input").counter().count());
            assertEquals(9, registry.get("tack.model.tokens").tags("routine", routine, "direction", "output").counter().count());
            assertEquals(1, registry.get("tack.tool.duration").tags("routine", routine, "server", "camel",
                    "profile", FrameworkFixtures.PROFILE_GAMMA, "tool", "probe").timer().count());
            assertEquals(1, registry.get("tack.inference.queue").tags("routine", routine, "lane", lane).timer().count());
            assertEquals(routine.equals("first") ? 1 : 2, registry.get("tack.tool.proposals").tag("routine", routine).counter().count());
        }
        assertFalse(registry.scrape().contains("private-payload"));
    }

    private static void exercise(ExecutionProfiler profiler, String lane, String routine, boolean exhaust, AtomicInteger effects) {
        var model = new ChatModel() {
            int round;
            public ChatResponse doChat(ChatRequest request) {
                boolean first = ++round == 1;
                var answer = first || exhaust ? new AiMessage(List.of(ToolExecutionRequest.builder()
                        .name("probe").id("call" + round).arguments("{}").build())) : new AiMessage("finished");
                return ChatResponse.builder().aiMessage(answer)
                        .tokenUsage(first ? new TokenUsage(11, 4) : new TokenUsage(22, 5)).build();
            }
        };
        var factory = FrameworkFixtures.agentFactory(lane, model, new McpClientFactory(),
                new TestTokenCountEstimator(), 12000, 1, null);
        var job = FrameworkFixtures.queuedJob(new LlmJobEnvelope(null, lane, LlmPassType.ACTION, "test", "test", 0,
                "private-payload", "instruction", null, Map.of("personaId", FrameworkFixtures.PERSONA_A, "routineId", routine,
                "primitive", "act", "primitiveId", "inspect", "toolProfile", FrameworkFixtures.PROFILE_GAMMA), null));
        var exchange = FrameworkFixtures.agentExchange(lane, LlmPassType.ACTION);
        FrameworkFixtures.restoreJob(exchange, job);
        profiler.claimed(exchange, job, 25L);
        var tool = ToolSpecification.builder().name("probe").description("Read the fixture").build();
        ToolProvider provider = request -> ToolProviderResult.builder().add(tool, (req, memory) -> {
            effects.incrementAndGet();
            return "private-payload";
        }).build();
        factory.createAgent(exchange).chat(new AiAgentBody<>("inspect", "test", routine), provider);
    }
}
