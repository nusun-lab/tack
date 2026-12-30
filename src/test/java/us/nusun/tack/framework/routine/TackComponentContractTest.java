package us.nusun.tack.framework.routine;

import org.apache.camel.Exchange;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.impl.DefaultCamelContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import us.nusun.tack.framework.run.AgentRunProjection;
import us.nusun.tack.framework.inference.LlmJobEnvelope;
import us.nusun.tack.framework.inference.LlmJobResult;
import us.nusun.tack.framework.inference.LlmJobStatus;
import us.nusun.tack.framework.inference.LlmPassType;
import us.nusun.tack.framework.inference.ActionEvidence;
import us.nusun.tack.framework.inference.memory.ToolLoopGuardChatMemory.RepeatedToolExecutionException;
import us.nusun.tack.framework.inference.memory.ToolLoopGuardChatMemory.ToolCallBudgetExceededException;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import us.nusun.tack.framework.run.Mission;
import us.nusun.tack.framework.run.AgentRunProjectionManager;
import us.nusun.tack.framework.run.ProjectionStore;
import us.nusun.tack.framework.run.AgentRun;
import us.nusun.tack.framework.tests.support.FrameworkFixtures;
import us.nusun.tack.framework.tests.support.TestCamelContexts;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TackComponentContractTest {
    @Test
    void tackActReadsEndpointParametersConsumesPromptHeaderAndCompletesBeforeNextRouteStep() throws Exception {
        ProjectionStore store = FrameworkFixtures.projectionStore();
        ScriptedLlm llm = new ScriptedLlm(request -> {
            if (request.passType() == LlmPassType.ACTION) {
                return "verified evidence for " + request.metadata().get("primitiveId") + " using " + request.metadata().get("toolProfile");
            }
            return "{\"content\":\"leaf memory after " + request.metadata().get("primitiveId") + "\"}";
        });

        try (DefaultCamelContext context = context(store, llm)) {
            context.addRoutes(new RouteBuilder() {
                @Override
                public void configure() {
                    from("direct:tack-act-contract")
                            .setHeader(TackHeaders.THOUGHT_PURPOSE, constant("Current contract thought."))
                            .to("tack:thought-enter?name=contract&maxTokens=200")
                            .setHeader(TackHeaders.PROMPT, constant("Inspect contract state."))
                            .to("tack:act?id=contract-act&toolProfile=" + FrameworkFixtures.PROFILE_GAMMA)
                            .process(exchange -> exchange.setProperty("afterActContent", exchange.getProperty(ThoughtStack.PROPERTY, ThoughtStack.class).leaf().content()))
                            .setProperty("promptAfterAct", header(TackHeaders.PROMPT));
                }
            });
            context.start();

            Exchange result = send(context, "direct:tack-act-contract");

            assertInstanceOf(StepResult.class, result.getMessage().getBody());
            assertEquals("leaf memory after contract-act", result.getProperty("afterActContent"));
            assertNull(result.getProperty("promptAfterAct"));
            assertEquals(2, llm.requests.size());
            assertEquals(LlmPassType.ACTION, llm.requests.get(0).passType());
            assertEquals(FrameworkFixtures.PROFILE_GAMMA, llm.requests.get(0).metadata().get("toolProfile"));
            assertTrue(llm.requests.get(0).prompt().contains("Inspect contract state."));
            assertEquals(LlmPassType.SYNTHESIS, llm.requests.get(1).passType());
            assertFalse(llm.requests.get(0).prompt().contains("Tool calls used"));
            assertTrue(llm.requests.get(0).systemPrompt().contains("using {} for parameterless tools"));
            assertTrue(llm.requests.get(0).systemPrompt().contains("before issuing a call that depends on it"));
            assertTrue(llm.requests.get(1).systemPrompt().contains("Maintain the thought for the next step"));
            String synthesis = llm.requests.get(1).prompt();
            int existingThought = synthesis.indexOf("### Existing thought");
            assertTrue(existingThought >= 0 && existingThought < synthesis.indexOf("### New observations"));
            assertTrue(synthesis.contains("one short paragraph in `content`"));
            assertTrue(synthesis.contains("It replaces the previous prose. The framework retains verified references separately"));
            assertTrue(synthesis.contains("Current state and Open conditions"));
            assertTrue(synthesis.contains("800 characters (about 200 tokens)"));
            assertTrue(synthesis.contains("reference allowance is 400 characters"));
            assertTrue(synthesis.contains("even if old prose already mentions it"));
            assertTrue(synthesis.contains("Copy the complete canonical locator from the source tool result"));
            assertTrue(synthesis.contains("A message or comment is evidence of what its author said"));
            assertTrue(synthesis.contains("drop the unverified copy"));
            assertTrue(synthesis.contains("Evaluate only the latest act"));
            assertFalse(llm.requests.get(1).prompt().contains("\"durableProgress\":true"));
            assertFalse(llm.requests.get(1).prompt().contains("t_"));
        }
    }

    @Test
    void selectedDecisionIsConsumedByOnlyTheExplicitlyTargetedAct() throws Exception {
        ScriptedLlm llm = new ScriptedLlm(job -> switch (job.passType()) {
            case DECISION -> "{\"result\":\"inspect\",\"confidence\":0.8,\"reason\":\"Check exact case Item-28\"}";
            case ACTION -> "Changed: none";
            default -> "{\"content\":\"working thought\"}";
        });
        try (var context = context(FrameworkFixtures.projectionStore(), llm)) {
            context.addRoutes(new RouteBuilder() {
                @Override
                public void configure() {
                    from("direct:decision-handoff")
                            .setHeader(TackHeaders.THOUGHT_PURPOSE, constant("Track the selected case."))
                            .to("tack:thought-enter?name=parent&maxTokens=100")
                            .setHeader(TackHeaders.PROMPT, constant("Choose a case."))
                            .to("tack:decide?id=selection&choices=inspect,wait")
                            .setHeader(TackHeaders.DECISION, body())
                            .setHeader(TackHeaders.PROMPT, constant("Inspect the selected case."))
                            .to("tack:act?id=selected")
                            .setHeader(TackHeaders.PROMPT, constant("Check another service."))
                            .to("tack:act?id=unrelated");
                }
            });
            context.start();
            Exchange result = send(context, "direct:decision-handoff");
            assertNull(result.getException());
            var actions = llm.requests.stream().filter(job -> job.passType() == LlmPassType.ACTION).toList();
            assertTrue(actions.getFirst().prompt().contains("Check exact case Item-28"));
            assertFalse(actions.getLast().prompt().contains("Item-28"));
            assertNull(result.getMessage().getHeader(TackHeaders.DECISION));
        }
    }

    @Test
    void truncatedMemoryRecoveryNeverRunsTheCompletedPublicationAgain() throws Exception {
        for (boolean persistent : List.of(false, true)) {
            var attempts = new AtomicInteger();
            var published = new ArrayList<String>();
            var retained = new ThoughtFrame.Identifier(1, "existing release", "Release-24");
            var llm = new ScriptedLlm(job -> switch (job.passType()) {
                case ACTION -> {
                    published.add("Once-37");
                    yield "Verified: completed publication Once-37\nChanged: publish — new publication";
                }
                case DECISION -> """
                        {"result":"yes","confidence":0.9,"reason":"Publication evidence is available."}
                        """;
                case SYNTHESIS -> switch (attempts.getAndIncrement()) {
                    case 0 -> "{\"content\":\"" + "Current state: published item. ".repeat(800);
                    default -> persistent ? "{\"content\":\"still incomplete" : """
                            {"content":"publication working memory","summary":"Published Once-37","outcome":"SUCCEEDED",
                             "durableProgress":true,"confidence":0.9,
                             "identifiers":[{"label":"publication","value":"Once-37"}],"invalidateIdentifiers":[]}
                            """;
                };
                default -> throw new AssertionError("Unexpected pass " + job.passType());
            });
            llm.provider = job -> job.passType() == LlmPassType.SYNTHESIS && (attempts.get() == 1 || persistent)
                    ? new LlmJobResult.ProviderDiagnostics("LENGTH", 2007, 8192, 10199, null) : null;
            llm.evidence = new ActionEvidence(List.of(ToolExecutionResultMessage.builder().id("pub-1")
                    .toolName("publish").text("Created publication Once-37").isError(false).build()));
            ProjectionStore store = FrameworkFixtures.projectionStore();
            try (var context = context(store, llm)) {
                context.addRoutes(new RouteBuilder() {
                    @Override
                    public void configure() {
                        from("direct:recover-memory")
                                .setHeader(TackHeaders.PROMPT, constant("Publish once."))
                                .to("tack:act?id=publish")
                                .setHeader(TackHeaders.PROMPT, constant("Has publication completed?"))
                                .to("tack:decide?id=observe");
                    }
                });
                context.start();
                Exchange seeded = seededExchange(context);
                ThoughtStack stack = ThoughtStack.on(seeded);
                stack.push(new ThoughtFrame("p", "parent", "publish", 100, "previous valid thought",
                        Instant.now(), List.of(retained)));
                Exchange result = context.createProducerTemplate().send("direct:recover-memory", seeded);
                assertNull(result.getException());
                assertEquals(List.of("Once-37"), published);
                assertEquals(List.of(LlmPassType.ACTION, LlmPassType.SYNTHESIS, LlmPassType.SYNTHESIS, LlmPassType.DECISION),
                        llm.requests.stream().map(LlmJobEnvelope::passType).toList());
                assertTrue(llm.requests.get(2).prompt().contains("completed publication Once-37"));
                assertTrue(llm.requests.get(2).prompt().contains("prior response was malformed"));
                assertEquals(persistent ? "previous valid thought" : "publication working memory", stack.leaf().content());
                assertEquals(retained, stack.leaf().identifiers().getFirst());
                assertEquals(persistent ? "FAILED" : "SUCCEEDED", result.getProperty("act.publish.outcome"));
                assertEquals(!persistent, result.getProperty("act.publish.durableProgress"));
                var projection = store.get("run-1");
                assertTrue(types(projection.timeline()).contains("MEMORY_UPDATE_RETRY"));
                assertTrue(projection.timeline().stream().anyMatch(event ->
                        event.toString().contains("finishReason=LENGTH") && event.toString().contains("outputTokens=8192")));
                if (persistent) {
                    assertEquals(List.of(retained), stack.leaf().identifiers());
                    assertTrue(types(projection.timeline()).contains("MEMORY_UPDATE_DEFERRED"));
                    assertFalse(types(projection.timeline()).contains("THOUGHT_REWRITTEN"));
                    var decision = llm.requests.getLast().prompt();
                    assertTrue(decision.contains("Observations awaiting working-memory recovery"));
                    assertTrue(decision.contains("Act publish already ran"));
                    assertTrue(decision.contains("completed publication Once-37"));
                } else {
                    assertEquals("Once-37", stack.leaf().identifiers().getLast().value());
                }
            }
        }
    }

    @ParameterizedTest
    @CsvSource({"calls,STOP,true", "empty,LENGTH,true", "empty,STOP,false", "cycle,LENGTH,false",
            "repeat,STOP,false", "other,STOP,false"})
    void interruptedActionRetainsAnEarlierReceiptWithoutRepeatingTheAction(
            String cause, String finish, boolean budgetExhausted) throws Exception {
        String locator = "https://scm.example/supply/inventory/pulls/27";
        var performed = new AtomicInteger();
        var llm = new ScriptedLlm(job -> switch (job.passType()) {
            case ACTION -> {
                performed.incrementAndGet();
                yield switch (cause) {
                    case "calls" -> new ToolCallBudgetExceededException(50, 50, 1).getMessage();
                    case "empty" -> "LLM response failure: reason=empty-final-content jobId=" + job.jobId();
                    case "cycle", "repeat" -> new RepeatedToolExecutionException("publish",
                            cause.equals("repeat") ? 1 : 2).getMessage();
                    default -> "Other interruption";
                };
            }
            case SYNTHESIS -> {
                assertTrue(job.prompt().contains("publish: Created " + locator));
                assertTrue(job.prompt().contains("publish: Accepted another request Ref-28"));
                assertTrue(job.prompt().indexOf("publish: Created " + locator)
                        < job.prompt().indexOf("publish: Accepted another request Ref-28"));
                assertFalse(job.prompt().contains("erroneous receipt"));
                assertTrue(job.prompt().contains("list: {\"status\":\"ready\",\"name\":\"inventory-provider\""));
                assertTrue(job.prompt().contains("[excerpt]"));
                assertTrue(job.prompt().contains("long response tail"));
                yield """
                        {"content":"The operation created a pull request","summary":"Inspect items[0] and [[ref:1]]",
                         "outcome":"PARTIAL","durableProgress":false,"confidence":0.9,
                         "identifiers":[{"label":"generated pull request","value":"%s"}],"invalidateIdentifiers":[]}
                        """.formatted(locator);
            }
            default -> throw new AssertionError("Unexpected pass " + job.passType());
        });
        llm.interruptedAction = true;
        llm.provider = job -> job.passType() == LlmPassType.ACTION
                ? new LlmJobResult.ProviderDiagnostics(finish, 400, 100, 500, null) : null;
        var receipts = new ArrayList<>(List.of(
                ToolExecutionResultMessage.builder().id("created").toolName("publish")
                        .text("Created " + locator).isError(false).build(),
                ToolExecutionResultMessage.builder().id("later").toolName("publish")
                        .text("Accepted another request Ref-28").isError(false).build(),
                ToolExecutionResultMessage.builder().id("failed").toolName("publish")
                        .text("erroneous receipt").isError(true).build(),
                ToolExecutionResultMessage.builder().id("read").toolName("list")
                        .text("{\"status\":\"ready\",\"name\":\"inventory-provider\",\"details\":\""
                                + "repeated metadata ".repeat(85) + "long response tail\"}")
                        .isError(false).build()));
        for (int index = 0; index < 8; index++) {
            receipts.add(ToolExecutionResultMessage.builder().id("poll-" + index).toolName("publish")
                    .text("Later result " + index + ": " + "waiting for external confirmation ".repeat(6))
                    .isError(false).build());
        }
        llm.evidence = new ActionEvidence(receipts);
        try (var context = context(FrameworkFixtures.projectionStore(), llm)) {
            context.addRoutes(new RouteBuilder() {
                @Override
                public void configure() {
                    from("direct:interrupted-action")
                            .setHeader(TackHeaders.THOUGHT_PURPOSE, constant("Keep the generated resource."))
                            .to("tack:thought-enter?name=publication&maxTokens=250")
                            .setHeader(TackHeaders.PROMPT, constant("Publish once."))
                            .to("tack:act?id=publish");
                }
            });
            context.start();
            Exchange result = send(context, "direct:interrupted-action");
            assertNull(result.getException());
            assertEquals(1, performed.get());
            assertEquals("PARTIAL", result.getProperty("act.publish.outcome"));
            assertEquals(true, result.getProperty("act.publish.interrupted", Boolean.class));
            assertEquals(budgetExhausted, result.getProperty("act.publish.budgetExhausted", Boolean.class));
            assertFalse(result.getProperty("act.publish.durableProgress", Boolean.class));
            assertEquals(locator, ThoughtStack.on(result).leaf().identifiers().getFirst().value());
            assertEquals("Inspect items[0] and [[ref:?]]", result.getProperty("act.publish.summary"));
        }
    }

    @Test
    void progressRequiresAnActualSuccessfulToolAndAReportedChange() throws Exception {
        for (String scenario : List.of("read", "unchanged", "failed", "changed")) {
            String report = switch (scenario) {
                case "read" -> "Verified: observed the existing record";
                case "unchanged" -> "Verified: already current\nChanged: none";
                default -> "Changed: publish — new record";
            };
            var llm = new ScriptedLlm(job -> job.passType() == LlmPassType.ACTION ? report : """
                    {"content":"Remember this observation","summary":"An observation","outcome":"SUCCEEDED",
                     "durableProgress":true,"confidence":0.9}
                    """);
            llm.evidence = new ActionEvidence(List.of(ToolExecutionResultMessage.builder().id("call")
                    .toolName("read".equals(scenario) ? "inspect" : "publish")
                    .isError("failed".equals(scenario)).text("output").build()));
            try (var context = context(FrameworkFixtures.projectionStore(), llm)) {
                context.addRoutes(new RouteBuilder() {
                    @Override public void configure() {
                        from("direct:progress")
                                .setHeader(TackHeaders.THOUGHT_PURPOSE, constant("Remember observations."))
                                .to("tack:thought-enter?name=observations&maxTokens=100")
                                .setHeader(TackHeaders.PROMPT, constant("Check the record."))
                                .to("tack:act?id=check");
                    }
                });
                context.start();
                Exchange result = send(context, "direct:progress");
                var step = assertInstanceOf(StepResult.class, result.getMessage().getBody());
                assertEquals("changed".equals(scenario), step.durableProgress(), scenario);
                assertEquals("Remember this observation", step.thought());
            }
        }
    }

    @Test
    void actResultUsesTheThoughtThatFitsTheRetainedBudget() throws Exception {
        String generated = "Act now. " + "history ".repeat(24) + "Check [[ref:5]].";
        ScriptedLlm llm = new ScriptedLlm(request -> request.passType() == LlmPassType.ACTION
                ? "evidence" : "{\"content\":\"" + generated + "\"}");
        try (var context = context(new ProjectionStore(), llm)) {
            context.addRoutes(new RouteBuilder() {
                @Override
                public void configure() {
                    from("direct:bounded-thought")
                            .setHeader(TackHeaders.THOUGHT_PURPOSE, constant("Retain just the evidence."))
                            .to("tack:thought-enter?name=bounded&maxTokens=12")
                            .setHeader(TackHeaders.PROMPT, constant("Inspect."))
                            .to("tack:act?id=inspect");
                }
            });
            context.start();

            Exchange result = send(context, "direct:bounded-thought");
            StepResult completed = assertInstanceOf(StepResult.class, result.getMessage().getBody());
            String retained = result.getProperty(ThoughtStack.PROPERTY, ThoughtStack.class).leaf().content();

            assertTrue(retained.startsWith("Act now."));
            assertTrue(retained.contains(" … "));
            assertTrue(retained.endsWith("Check [[ref:?]]."));
            assertTrue(retained.length() <= 48);
            assertTrue(retained.length() < generated.length());
            assertEquals(retained, completed.thought());
            assertEquals(completed, result.getProperty("agentRun", AgentRun.class).latestStepResult());
        }
    }

    @Test
    void validationFailuresAreClearAndDynamicEndpointParametersWork() throws Exception {
        ScriptedLlm llm = new ScriptedLlm(request -> request.passType() == LlmPassType.ACTION
                ? "dynamic evidence"
                : "{\"content\":\"dynamic memory\"}");
        try (DefaultCamelContext context = context(FrameworkFixtures.projectionStore(), llm)) {
            context.addRoutes(new RouteBuilder() {
                @Override
                public void configure() {
                    errorHandler(defaultErrorHandler()
                            .maximumRedeliveries(0)
                            .logExhausted(false)
                            .logStackTrace(false));
                    from("direct:dynamic-act")
                            .setHeader(TackHeaders.THOUGHT_PURPOSE, constant("Dynamic thought."))
                            .to("tack:thought-enter?name=dynamic&maxTokens=100")
                            .setHeader("actId", constant("dynamic-act"))
                            .setHeader(TackHeaders.PROMPT, constant("Dynamic prompt."))
                            .toD("tack:act?id=${header.actId}&toolProfile=" + FrameworkFixtures.PROFILE_GAMMA);
                    from("direct:missing-id")
                            .setHeader(TackHeaders.PROMPT, constant("Prompt."))
                            .to("tack:act?toolProfile=" + FrameworkFixtures.PROFILE_GAMMA);
                    from("direct:missing-prompt")
                            .to("tack:act?id=missing-prompt&toolProfile=" + FrameworkFixtures.PROFILE_GAMMA);
                }
            });
            context.start();

            Exchange result = send(context, "direct:dynamic-act");
            assertEquals("dynamic memory", result.getProperty(ThoughtStack.PROPERTY, ThoughtStack.class).leaf().content());

            Exchange missingId = send(context, "direct:missing-id");
            assertTrue(missingId.isFailed());
            assertTrue(missingId.getException().getMessage().contains("Missing required id parameter for tack:act"));

            Exchange missingPrompt = send(context, "direct:missing-prompt");
            assertTrue(missingPrompt.isFailed());
            assertTrue(missingPrompt.getException().getMessage().contains("Missing required TackPrompt header for tack:act"));
        }
    }

    @Test
    void decideAndCreateEndpointsReturnTypedResultsFromPromptHeaders() throws Exception {
        ScriptedLlm llm = new ScriptedLlm(request -> {
            if (request.responseSchema() != null
                    && request.responseSchema().contains("\"enum\":[\"yes\",\"no\"]")) {
                return "{\"result\":\"yes\",\"confidence\":0.87,"
                        + "\"reason\":\"evidence is present\"}";
            }
            if (request.responseSchema() != null
                    && request.responseSchema().contains("\"enum\":[\"build\",\"wait\"]")) {
                return "{\"result\":\"build\",\"confidence\":0.91,"
                        + "\"reason\":\"work is ready\"}";
            }
            return "{\"value\":\"created\"}";
        });
        try (DefaultCamelContext context = context(FrameworkFixtures.projectionStore(), llm)) {
            context.addRoutes(new RouteBuilder() {
                @Override
                public void configure() {
                    from("direct:tack-decide-create")
                            .setHeader(TackHeaders.THOUGHT_PURPOSE, constant("Root."))
                            .to("tack:thought-enter?name=root&maxTokens=100")
                            .setHeader(TackHeaders.PROMPT, constant("Is it ready?"))
                            .to("tack:decide?id=ready")
                            .setHeader(TackHeaders.PROMPT, constant("What should happen next?"))
                            .to("tack:decide?id=focus&choices=build,wait")
                            .setHeader(TackHeaders.PROMPT, constant("Create a value."))
                            .to("tack:create?id=create-value&schemaId=value-schema&schema={\"type\":\"object\",\"required\":[\"value\"]}");
                }
            });
            context.start();

            Exchange result = send(context, "direct:tack-decide-create");

            assertEquals("yes", result.getProperty("decision.ready.result"));
            assertEquals("build", result.getProperty("decision.focus.result"));
            assertEquals("{\"value\":\"created\"}", result.getMessage().getBody(String.class));
            assertEquals(3, llm.requests.size());
            assertTrue(llm.requests.get(0).prompt().contains("Is it ready?"));
            assertTrue(llm.requests.get(0).prompt().contains("Allowed answers: yes, no"));
            assertTrue(llm.requests.get(1).prompt().contains("Allowed answers: build, wait"));
            assertTrue(llm.requests.get(2).prompt().contains("Create a value."));
        }
    }

    @Test
    void repeatedChildActAndExitRewritesEachChildAndConsolidatesEachTurn() throws Exception {
        ProjectionStore store = FrameworkFixtures.projectionStore();
        String locator = "Project ID: AbcQq234";
        ScriptedLlm llm = new ScriptedLlm(new Function<>() {
            int act = 0;
            int consolidation = 0;

            @Override
            public String apply(LlmJobEnvelope request) {
                if (request.passType() == LlmPassType.ACTION) {
                    return act == 0 ? locator : "Lookup failed with an unverified candidate ID.";
                }
                if ("act".equals(request.metadata().get("primitive"))) {
                    act++;
                    assertTrue(request.prompt().contains(locator));
                    return "{\"content\":\"child memory turn " + act + " " + locator + "\"}";
                }
                consolidation++;
                assertTrue(request.prompt().contains(locator));
                assertTrue(request.prompt().contains("Start with the existing parent thought"));
                assertTrue(request.prompt().contains("1200 characters (about 300 tokens)"));
                assertTrue(request.prompt().contains("one short paragraph in `content`"));
                assertTrue(request.prompt().contains("Current state and Open conditions"));
                assertTrue(request.prompt().contains("Keep relevant established facts unless new evidence warrants a correction"));
                assertTrue(request.prompt().contains("omit internal thought identifiers"));
                return "{\"content\":\"root memory after turn " + consolidation + " " + locator + "\"}";
            }
        });

        try (DefaultCamelContext context = context(store, llm)) {
            context.addRoutes(new RouteBuilder() {
                @Override
                public void configure() {
                    from("direct:loop")
                            .setHeader(TackHeaders.THOUGHT_PURPOSE, constant("Root durable memory."))
                            .to("tack:thought-enter?name=root&maxTokens=300")
                            .loop(2)
                                .setHeader(TackHeaders.THOUGHT_PURPOSE, simple("Child turn ${exchangeProperty.CamelLoopIndex}."))
                                .to("tack:thought-enter?name=turn&maxTokens=120")
                                .setHeader(TackHeaders.PROMPT, simple("Act turn ${exchangeProperty.CamelLoopIndex}."))
                                .to("tack:act?id=turn-act&toolProfile=" + FrameworkFixtures.PROFILE_GAMMA)
                                .to("tack:thought-exit?name=turn")
                            .end();
                }
            });
            context.start();

            Exchange result = send(context, "direct:loop");

            ThoughtStack stack = result.getProperty(ThoughtStack.PROPERTY, ThoughtStack.class);
            assertEquals(1, stack.frames().size());
            assertEquals("root", stack.leaf().name());
            assertEquals("root memory after turn 2 " + locator, stack.leaf().content());
            assertEquals(6, llm.requests.size());
            assertEquals(2, llm.requests.stream().filter(r -> r.passType() == LlmPassType.ACTION).count());
            assertEquals(2, llm.requests.stream().filter(r -> "act".equals(r.metadata().get("primitive")) && r.passType() == LlmPassType.SYNTHESIS).count());
            assertEquals(2, llm.requests.stream().filter(r -> "thought-exit".equals(r.metadata().get("primitive"))).count());
            assertTrue(llm.requests.stream().noneMatch(r -> r.prompt().contains("t_")));

            AgentRunProjection projection = store.get("run-1");
            assertEquals(1, projection.thoughtStack().size());
            assertFalse(projection.thoughtHistory().isEmpty());
            assertTrue(types(projection.thoughtHistory()).contains("THOUGHT_REWRITTEN"));
            assertTrue(types(projection.thoughtHistory()).contains("THOUGHT_CONSOLIDATION_STARTED"));
            assertTrue(types(projection.thoughtHistory()).contains("THOUGHT_CONSOLIDATED"));
            assertTrue(types(projection.thoughtHistory()).contains("THOUGHT_EXITED"));
            assertTrue(projection.thoughtHistory().stream().anyMatch(row -> String.valueOf(row.get("content")).contains("child memory turn 1")));
            assertTrue(projection.thoughtHistory().stream().anyMatch(row -> String.valueOf(row.get("resultingParentContent")).contains("root memory after turn 2")));
        }
    }

    @Test
    void failedConsolidationLeavesParentAndChildIntact() throws Exception {
        ProjectionStore store = FrameworkFixtures.projectionStore();
        ScriptedLlm llm = new ScriptedLlm(request -> "{\"content\":\"unused\"}");
        llm.failConsolidation = true;

        try (DefaultCamelContext context = context(store, llm)) {
            context.addRoutes(new RouteBuilder() {
                @Override
                public void configure() {
                    errorHandler(defaultErrorHandler()
                            .maximumRedeliveries(0)
                            .logExhausted(false)
                            .logStackTrace(false));
                    from("direct:failed-exit")
                            .to("tack:thought-exit?name=child");
                }
            });
            context.start();
            Exchange exchange = seededExchange(context);
            ThoughtStack stack = new ThoughtStack();
            stack.push(new ThoughtFrame("parent-id", "parent", "Parent purpose", 100, "parent before"));
            stack.push(new ThoughtFrame("child-id", "child", "Child purpose", 100, "child final"));
            exchange.setProperty(ThoughtStack.PROPERTY, stack);

            Exchange failure = context.createProducerTemplate().send("direct:failed-exit", exchange);

            assertTrue(failure.isFailed());
            assertTrue(failure.getException().getMessage().contains("thought consolidation pass failed"));
            assertEquals(2, stack.frames().size());
            assertEquals("parent before", stack.frames().get(0).content());
            assertEquals("child final", stack.frames().get(1).content());
            AgentRunProjection projection = store.get("run-1");
            assertEquals(2, projection.thoughtStack().size());
            assertTrue(types(projection.thoughtHistory()).contains("THOUGHT_CONSOLIDATION_STARTED"));
            assertFalse(types(projection.thoughtHistory()).contains("THOUGHT_CONSOLIDATED"));
        }
    }

    @Test
    void malformedConsolidationIsRetriedBeforeAtomicGraduation() throws Exception {
        var calls = new AtomicInteger();
        var llm = new ScriptedLlm(job -> calls.getAndIncrement() == 0
                ? "{\"content\":\"" + "Qp8".repeat(2800)
                : "{\"content\":\"graduated parent [[ref:3]]\"}");
        try (var context = context(FrameworkFixtures.projectionStore(), llm)) {
            context.addRoutes(new RouteBuilder() {
                @Override public void configure() {
                    from("direct:recover-exit").to("tack:thought-exit?name=child");
                }
            });
            context.start();
            Exchange seeded = seededExchange(context);
            var stack = ThoughtStack.on(seeded);
            var ancestor = new ThoughtFrame.Identifier(3, "ancestor", "Id-19");
            stack.push(new ThoughtFrame("r", "root", "root purpose", 100, "root", Instant.now(), List.of(ancestor)));
            var parentId = new ThoughtFrame.Identifier(1, "parent locator", "Id-20");
            var childId = new ThoughtFrame.Identifier(2, "child locator", "Id-21");
            stack.push(new ThoughtFrame("p", "parent", "parent purpose", 100, "parent", Instant.now(), List.of(parentId)));
            stack.push(new ThoughtFrame("c", "child", "child purpose", 100, "child", Instant.now(), List.of(childId)));
            var result = context.createProducerTemplate().send("direct:recover-exit", seeded);
            assertNull(result.getException());
            assertEquals(List.of(LlmPassType.CONSOLIDATION, LlmPassType.CONSOLIDATION),
                    llm.requests.stream().map(LlmJobEnvelope::passType).toList());
            assertTrue(llm.requests.getLast().prompt().contains("[[ref:3]] ancestor = Id-19"));
            assertTrue(llm.requests.getLast().prompt().contains("[[ref:1]] parent locator = Id-20"));
            assertTrue(llm.requests.getLast().prompt().contains("[[ref:2]] child locator = Id-21"));
            assertTrue(llm.requests.getLast().systemPrompt().contains("Exact parent and child reference values and lists belong outside"));
            assertTrue(llm.requests.getLast().prompt().contains("Return empty arrays"));
            assertTrue(llm.requests.getLast().prompt().contains("obsolete or superseded"));
            assertTrue(llm.requests.getLast().prompt().contains("unnecessary for the parent's remaining work"));
            assertEquals("graduated parent [[ref:3]]", stack.leaf().content());
            assertEquals(List.of(parentId, childId), stack.leaf().identifiers());
            assertEquals(2, stack.frames().size());
        }
    }

    @Test
    void exhaustedConsolidationLeavesParentIntactAndExposesChildEvidence() throws Exception {
        var llm = new ScriptedLlm(job -> job.passType() == LlmPassType.DECISION
                ? "{\"result\":\"yes\",\"confidence\":1,\"reason\":\"Child evidence retained\"}"
                : "{\"content\":\"truncated");
        var store = FrameworkFixtures.projectionStore();
        try (var context = context(store, llm)) {
            context.addRoutes(new RouteBuilder() {
                @Override public void configure() {
                    from("direct:defer-exit").to("tack:thought-exit?name=child")
                            .setHeader(TackHeaders.PROMPT, constant("Is the child evidence available?"))
                            .to("tack:decide?id=observe");
                }
            });
            context.start();
            var seeded = seededExchange(context);
            var stack = ThoughtStack.on(seeded);
            var parent = new ThoughtFrame("p", "parent", 100, "previous valid parent");
            var childId = new ThoughtFrame.Identifier(1, "completed transfer", "transfer-19");
            stack.push(parent);
            stack.push(new ThoughtFrame("c", "child", "verify transfer", 100, "Transfer completed",
                    Instant.now(), List.of(childId)));
            var result = context.createProducerTemplate().send("direct:defer-exit", seeded);
            assertNull(result.getException());
            assertEquals(List.of(parent), stack.frames());
            assertEquals(List.of(LlmPassType.CONSOLIDATION, LlmPassType.CONSOLIDATION, LlmPassType.DECISION),
                    llm.requests.stream().map(LlmJobEnvelope::passType).toList());
            assertTrue(llm.requests.getLast().prompt().contains("completed transfer = transfer-19"));
            assertTrue(llm.requests.getLast().prompt().contains("Transfer completed"));
            assertFalse(types(store.get("run-1").thoughtHistory()).contains("THOUGHT_CONSOLIDATED"));
        }
    }

    @Test
    void rootAndEmptyChildExitDoNotAttemptConsolidation() throws Exception {
        ProjectionStore store = FrameworkFixtures.projectionStore();
        ScriptedLlm llm = new ScriptedLlm(request -> {
            throw new AssertionError("No LLM call expected");
        });
        try (DefaultCamelContext context = context(store, llm)) {
            context.addRoutes(new RouteBuilder() {
                @Override
                public void configure() {
                    from("direct:root-exit")
                            .setHeader(TackHeaders.THOUGHT_PURPOSE, constant("Root."))
                            .to("tack:thought-enter?name=root&maxTokens=100")
                            .to("tack:thought-exit?name=root");
                    from("direct:empty-child-exit")
                            .setHeader(TackHeaders.THOUGHT_PURPOSE, constant("Root."))
                            .to("tack:thought-enter?name=root&maxTokens=100")
                            .setHeader(TackHeaders.THOUGHT_PURPOSE, constant("Child."))
                            .to("tack:thought-enter?name=child&maxTokens=100")
                            .to("tack:thought-exit?name=child");
                }
            });
            context.start();

            Exchange root = send(context, "direct:root-exit");
            assertTrue(root.getProperty(ThoughtStack.PROPERTY, ThoughtStack.class).frames().isEmpty());

            Exchange child = send(context, "direct:empty-child-exit");
            ThoughtStack stack = child.getProperty(ThoughtStack.PROPERTY, ThoughtStack.class);
            assertEquals(1, stack.frames().size());
            assertEquals("root", stack.leaf().name());
            assertEquals("", stack.leaf().content());
            assertTrue(llm.requests.isEmpty());
        }
    }


    @ParameterizedTest
    @CsvSource({"create,0,1,2,true", "create,0,2,2,false", "create,1,2,2,false",
            "decide,0,1,2,true", "act,0,1,1,false"})
    void emptyReplyCanOnlyRepeatTheToolFreeRequest(String primitive, int rejected, int failed, int calls, boolean recovered)
            throws Exception {
        var store = FrameworkFixtures.projectionStore();
        var effects = new AtomicInteger();
        var llm = new ScriptedLlm(job -> switch (job.passType()) {
            case CREATION -> "{\"value\":\"created\"}";
            case DECISION -> "{\"result\":\"yes\",\"confidence\":0.9,\"reason\":\"ready\"}";
            default -> throw new AssertionError("Unexpected pass " + job.passType());
        });
        llm.rejectFirst = rejected;
        llm.emptyThrough = failed;
        try (var context = context(store, llm)) {
            context.addRoutes(new RouteBuilder() {
                public void configure() {
                    String endpoint = switch (primitive) {
                        case "create" -> "tack:create?id=plan&schema={\"type\":\"object\",\"required\":[\"value\"]}";
                        case "decide" -> "tack:decide?id=ready";
                        default -> "tack:act?id=publish&toolProfile=" + FrameworkFixtures.PROFILE_GAMMA;
                    };
                    from("direct:empty")
                            .setHeader(TackHeaders.THOUGHT_PURPOSE, constant("Plan"))
                            .to("tack:thought-enter?name=root&maxTokens=100")
                            .setHeader(TackHeaders.PROMPT, constant("Next step"))
                            .to(endpoint)
                            .process(exchange -> effects.incrementAndGet());
                }
            });
            context.start();
            Exchange result = send(context, "direct:empty");
            assertEquals(recovered, !result.isFailed());
            assertEquals(recovered ? 1 : 0, effects.get());
            assertEquals(calls, llm.requests.size());
            assertEquals(calls, llm.requests.stream().map(LlmJobEnvelope::jobId).distinct().count());
            var events = types(store.get("run-1").timeline());
            assertEquals(rejected, events.stream().filter("LLM_SUBMISSION_RETRY"::equals).count());
            assertEquals(calls - 1 - rejected, events.stream().filter("LLM_EMPTY_RESPONSE_RETRY"::equals).count());
            if (calls == 2) {
                assertEquals(llm.requests.getFirst().responseSchema(), llm.requests.getLast().responseSchema());
                assertFalse(llm.requests.getLast().metadata().containsKey("toolProfile"));
            }
            if (recovered && primitive.equals("create")) {
                assertEquals("{\"value\":\"created\"}", result.getMessage().getBody(String.class));
            }
        }
    }

    @Test
    void onlyUnclaimedRejectionResubmitsOnceWithFreshJobIdentity() throws Exception {
        for (int failures : List.of(1, 2)) {
            var llm = new ScriptedLlm(job -> job.passType() == LlmPassType.ACTION
                    ? "Checked" : "{\"content\":\"Result recorded\"}");
            llm.rejectFirst = failures;
            try (var context = context(FrameworkFixtures.projectionStore(), llm)) {
                context.addRoutes(new RouteBuilder() {
                    public void configure() {
                        from("direct:retry")
                                .setHeader(TackHeaders.THOUGHT_PURPOSE, constant("Review"))
                                .to("tack:thought-enter?name=review&maxTokens=200")
                                .setHeader(TackHeaders.PROMPT, constant("Check work"))
                                .to("tack:act?id=check&toolProfile=" + FrameworkFixtures.PROFILE_GAMMA);
                    }
                });
                context.start();
                var result = send(context, "direct:retry");
                assertEquals(failures == 2, result.isFailed());
                var actions = llm.requests.stream().filter(x -> x.passType() == LlmPassType.ACTION).toList();
                assertEquals(2, actions.size());
                assertFalse(actions.getFirst().jobId().equals(actions.getLast().jobId()));
                assertEquals(actions.getFirst().prompt(), actions.getLast().prompt());
            }
        }
    }

    private static Exchange send(DefaultCamelContext context, String uri) {
        return context.createProducerTemplate().request(uri, TackComponentContractTest::seedRun);
    }

    private static Exchange seededExchange(DefaultCamelContext context) {
        Exchange exchange = context.getEndpoint("direct:llm").createExchange();
        seedRun(exchange);
        return exchange;
    }

    private static void seedRun(Exchange exchange) {
        Exchange seeded = FrameworkFixtures.exchangeWithRun(FrameworkFixtures.PERSONA_A, FrameworkFixtures.ROUTINE_A);
        exchange.setProperty("mission", seeded.getProperty("mission", Mission.class));
        exchange.setProperty("agentRun", seeded.getProperty("agentRun", AgentRun.class));
        exchange.setProperty("routine", seeded.getProperty("routine", RoutineDefinition.class));
    }

    private static DefaultCamelContext context(ProjectionStore store, ScriptedLlm llm) throws Exception {
        DefaultCamelContext context = TestCamelContexts.quiet();
        context.setAutowiredEnabled(false);
        context.getShutdownStrategy().setTimeout(1);
        var template = context.createProducerTemplate();
        context.addService(template);
        context.addComponent("tack", new TackComponent(FrameworkFixtures.primitiveExecutor(store, template)));
        AgentRunProjectionManager projections = FrameworkFixtures.projectionManager(store);
        context.addRoutes(new RouteBuilder() {
            @Override
            public void configure() {
                from("direct:llm").process(exchange -> {
                    FrameworkFixtures.jobFactory().prepare(exchange);
                    LlmJobEnvelope job = exchange.getMessage().getBody(LlmJobEnvelope.class);
                    llm.requests.add(job);
                    String agentRunId = String.valueOf(job.metadata().get("agentRunId"));
                    if (store.get(agentRunId) == null) {
                        projections.record(exchange, "AGENT_RUN_STARTED");
                    }
                    if (llm.requests.size() <= llm.rejectFirst) {
                        exchange.getMessage().setBody(LlmJobResult.rejectedBeforeClaim(job, "commit failed"));
                        return;
                    }
                    projections.recordLlmStarted(exchange);
                    if (llm.requests.size() <= llm.emptyThrough) {
                        var now = Instant.now();
                        exchange.getMessage().setBody(new LlmJobResult(job.jobId(), LlmJobStatus.FAILED,
                                job.laneId(), job.passType(), job.requester(), job.role(), "test-model", null, null,
                                job.requestedAt(), now, now, 1, "no final content",
                                new LlmJobResult.ProviderDiagnostics("STOP", 4917, 486, 5403, null),
                                LlmJobResult.FailureKind.EMPTY_RESPONSE));
                        return;
                    }
                    if (llm.failConsolidation && "thought-exit".equals(job.metadata().get("primitive"))) {
                        exchange.getMessage().setBody(LlmJobResult.failed(job, "test-model", "consolidation unavailable", "", Instant.now()));
                        return;
                    }
                    String content = llm.response.apply(job);
                    if (job.passType() == LlmPassType.ACTION && llm.evidence != null) {
                        exchange.setProperty(ActionEvidence.PROPERTY, llm.evidence);
                    }
                    String rawResponse = llm.interruptedAction && job.passType() == LlmPassType.ACTION ? null : content;
                    exchange.getMessage().setBody(LlmJobResult.succeeded(job, "test-model", content, rawResponse,
                            Instant.now(), llm.provider.apply(job)));
                });
            }
        });
        return context;
    }

    private static List<Object> types(List<Map<String, Object>> rows) {
        return rows.stream().map(row -> row.get("type")).toList();
    }

    private static final class ScriptedLlm {
        private final List<LlmJobEnvelope> requests = new ArrayList<>();
        private final Function<LlmJobEnvelope, String> response;
        private Function<LlmJobEnvelope, LlmJobResult.ProviderDiagnostics> provider = job -> null;
        private int rejectFirst;
        private int emptyThrough;
        private boolean failConsolidation;
        private boolean interruptedAction;
        private ActionEvidence evidence;

        private ScriptedLlm(Function<LlmJobEnvelope, String> response) {
            this.response = response;
        }
    }
}
