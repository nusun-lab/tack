package us.nusun.tack.example.routine;

import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.impl.DefaultCamelContext;
import org.apache.camel.model.Model;
import us.nusun.tack.framework.routine.TackComponent;
import us.nusun.tack.framework.routine.TackHeaders;
import us.nusun.tack.framework.routine.ThoughtStack;
import us.nusun.tack.framework.tests.support.FrameworkFixtures;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import us.nusun.tack.framework.persona.PersonaAccounts;
import us.nusun.tack.framework.run.AgentRun;
import us.nusun.tack.framework.run.AgentRunRequest;
import us.nusun.tack.framework.run.AgentRunStore;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DeliveryHandoffTest {
    @ParameterizedTest
    @CsvSource({"documentation,po-focus-documentation", "integration,architect-integration"})
    void standaloneGuideWorkHasItsOwnThoughtAndStopsAfterHandoff(String subroutine, String activity)
            throws Exception {
        try (var context = new DefaultCamelContext()) {
            var po = new ProductOwnerRoutine();
            var architect = new ArchitectRoutine(new AgentRunStore(), "domain", "docs", "rules");
            boolean author = subroutine.equals("documentation");
            var entry = (author ? po.routine() : architect.routine()).routeUri(subroutine);
            context.addRoutes(author ? po : architect);
            var model = context.getCamelContextExtension().getContextPlugin(Model.class);
            model.removeRouteDefinitions(model.getRouteDefinitions().stream()
                    .filter(route -> !entry.equals("direct:" + route.getId())).toList());
            try (var producer = context.createProducerTemplate()) {
                context.addComponent("tack", new TackComponent(FrameworkFixtures.primitiveExecutor(
                        FrameworkFixtures.projectionStore(), producer)));
                context.addRoutes(new RouteBuilder() {
                    public void configure() {
                        from("direct:" + activity).process(exchange -> {
                            var stack = exchange.getProperty(ThoughtStack.PROPERTY, ThoughtStack.class);
                            exchange.setProperty("depthAtWork", stack.frames().size());
                            exchange.setProperty("lastSuccessfulTools", List.of("gitea__pull_request_write"));
                        });
                    }
                });
                context.start();
                var result = producer.request(entry, exchange -> {
                    var seeded = FrameworkFixtures.exchangeWithRun(FrameworkFixtures.PERSONA_A, FrameworkFixtures.ROUTINE_A);
                    for (var key : List.of("mission", "agentRun", "routine")) {
                        exchange.setProperty(key, seeded.getProperty(key));
                    }
                });
                assertFalse(result.isFailed(), () -> String.valueOf(result.getException()));
                assertEquals(1, result.getProperty("depthAtWork"));
                assertTrue(result.getProperty(ThoughtStack.PROPERTY, ThoughtStack.class).frames().isEmpty());
            }
        }
    }

    @ParameterizedTest
    @CsvSource({"gitea__pull_request_write,true", "github__create_pull_request,true",
            "github__update_pull_request,true", "gitea__pull_request_read,false", "sandbox_exec,false"})
    void contractAuthorsCheckFeedbackAfterPublishingOrUpdatingTheirPr(String tool, boolean check) throws Exception {
        try (var context = new DefaultCamelContext()) {
            context.addRoutes(new ArchitectRoutine(new AgentRunStore(), "domain", "docs", "rules"));
            var model = context.getCamelContextExtension().getContextPlugin(Model.class);
            model.removeRouteDefinitions(model.getRouteDefinitions().stream()
                    .filter(route -> !route.getId().equals("architect-after-contract")).toList());
            context.addRoutes(new RouteBuilder() {
                public void configure() {
                    from("direct:architect-contract-feedback").setProperty("checked", constant(true));
                }
            });
            context.start();
            try (var producer = context.createProducerTemplate()) {
                var result = producer.request("direct:architect-after-contract", exchange ->
                        exchange.setProperty("lastSuccessfulTools", List.of(tool)));
                assertFalse(result.isFailed());
                assertEquals(check, result.getProperty("checked", false, Boolean.class));
            }
        }
    }

    @ParameterizedTest
    @CsvSource({"gitea__pull_request_write,,true", "github__merge_pull_request,,true",
            "gitea__pull_request_read,,false", "gitea__pull_request_write,SUCCEEDED,false",
            "github__merge_pull_request,NOOP,false", "gitea__pull_request_write,FAILED,false"})
    void integrationFastPathEndsAfterFirstComponentAttempt(String tool, String outcome, boolean check)
            throws Exception {
        try (var context = new DefaultCamelContext()) {
            context.addRoutes(new ArchitectRoutine(new AgentRunStore(), "domain", "docs", "rules"));
            var model = context.getCamelContextExtension().getContextPlugin(Model.class);
            model.removeRouteDefinitions(model.getRouteDefinitions().stream()
                    .filter(route -> !route.getId().equals("architect-after-integration")).toList());
            context.addRoutes(new RouteBuilder() {
                public void configure() {
                    from("direct:architect-focus-publication").setProperty("reconciled", constant(true));
                }
            });
            context.start();
            try (var producer = context.createProducerTemplate()) {
                var result = producer.request("direct:architect-after-integration", exchange -> {
                    exchange.setProperty("lastSuccessfulTools", List.of(tool));
                    if (outcome != null) {
                        exchange.setProperty("act.architect-provider.outcome", outcome);
                    }
                });
                assertFalse(result.isFailed());
                assertEquals(check, result.getProperty("reconciled", false, Boolean.class));
            }
        }
    }

    @ParameterizedTest
    @CsvSource({"execute,execute,1", "blocked,blocked,1", "rolling,execute,2", "rolling,rolling,2", "rolling,build-failed,2"})
    void refreshesOnlyAnActiveRolloutOnceBeforeDisposition(String initial, String result, int expected)
            throws Exception {
        try (var context = new DefaultCamelContext()) {
            context.addRoutes(new QualityEngineerRoutine());
            var model = context.getCamelContextExtension().getContextPlugin(Model.class);
            model.removeRouteDefinitions(model.getRouteDefinitions().stream()
                    .filter(route -> !route.getId().equals("qa-check-release")).toList());
            var events = new java.util.ArrayList<String>();
            context.addRoutes(new RouteBuilder() {
                public void configure() {
                    from("direct:qa-assess-release").process(exchange -> {
                        assertEquals("test-7", exchange.getProperty("selected"));
                        exchange.setProperty("decision.qa-release-ready.result", events.isEmpty() ? initial : result);
                        events.add("check");
                    });
                    from("direct:qa-wait-rollout").process(exchange -> events.add("wait"));
                    from("direct:qa-after-release").setBody(exchangeProperty("decision.qa-release-ready.result"));
                }
            });
            context.start();
            try (var producer = context.createProducerTemplate()) {
                var outcome = producer.request("direct:qa-check-release", exchange ->
                        exchange.setProperty("selected", "test-7"));
                assertFalse(outcome.isFailed());
                assertEquals(result, outcome.getMessage().getBody());
                assertEquals(expected == 1 ? List.of("check") : List.of("check", "wait", "check"), events);
            }
        }
    }

    @ParameterizedTest
    @CsvSource({"execute,behavior", "build-failed,feedback", "author,coverage"})
    void onlyReadyReleasesProceedToExecution(String state, String target) throws Exception {
        try (var context = new DefaultCamelContext()) {
            context.addRoutes(new QualityEngineerRoutine());
            var model = context.getCamelContextExtension().getContextPlugin(Model.class);
            model.removeRouteDefinitions(model.getRouteDefinitions().stream()
                    .filter(route -> !route.getId().equals("qa-after-release")).toList());
            context.addRoutes(new RouteBuilder() {
                public void configure() {
                    from("direct:qa-test-behavior").setBody(constant("behavior"));
                    from("direct:qa-author-coverage").setBody(constant("coverage"));
                    from("direct:qa-build-feedback").setBody(constant("feedback"));
                }
            });
            context.start();
            try (var producer = context.createProducerTemplate()) {
                var result = producer.request("direct:qa-after-release", exchange ->
                        exchange.setProperty("decision.qa-release-ready.result", state));
                assertFalse(result.isFailed());
                assertEquals(target, result.getMessage().getBody());
            }
        }
    }

    @Test
    void initialWaitChecksForUnplannedScopeBeforeSleeping() throws Exception {
        var account = new PersonaAccounts.Account() {
            public Optional<String> email() { return Optional.empty(); }
            public Map<String, PersonaAccounts.Identity> identity() { return Map.of(); }
        };
        try (var context = new DefaultCamelContext()) {
            context.addRoutes(new ProjectManagerRoutine(() -> Map.of("miles", account, "avery", account)));
            var model = context.getCamelContextExtension().getContextPlugin(Model.class);
            model.removeRouteDefinitions(model.getRouteDefinitions().stream()
                    .filter(route -> !route.getId().equals("pm-focus-wait")).toList());
            context.addRoutes(new RouteBuilder() {
                public void configure() {
                    from("direct:pm-focus-planning").setBody(constant("planning"));
                    from("direct:pm-focus-documentation").setBody(constant("docs"));
                    from("direct:pm-focus-refresh").setBody(constant("refresh"));
                }
            });
            context.start();
            try (var producer = context.createProducerTemplate()) {
                assertEquals("planning", producer.requestBody("direct:pm-focus-wait", "wait"));
                var planned = producer.request("direct:pm-focus-wait", exchange ->
                        exchange.setProperty("act.pm-planning.outcome", "SUCCEEDED"));
                assertFalse(planned.isFailed());
                assertEquals("docs", planned.getMessage().getBody());
            }
        }
    }

    @Test
    void closureDecisionNeedsEpicRelationsStatusAndCommentEvidence() throws Exception {
        try (var context = new DefaultCamelContext()) {
            context.addRoutes(new ProductOwnerRoutine());
            var model = context.getCamelContextExtension().getContextPlugin(Model.class);
            model.removeRouteDefinitions(model.getRouteDefinitions().stream()
                    .filter(route -> !route.getId().equals("po-check-closure")).toList());
            var filter = model.getRouteDefinition("po-check-closure").getOutputs().getFirst();
            var decide = (org.apache.camel.model.ToDefinition) filter.getOutputs().getLast();
            decide.setUri("direct:review");
            context.addRoutes(new RouteBuilder() {
                public void configure() {
                    from("direct:review").setProperty("reviewed", constant(true));
                }
            });
            context.start();
            try (var producer = context.createProducerTemplate()) {
                for (String comment : List.of("kaneo__create_task_comment", "kaneo__list_task_comments")) {
                    var required = List.of("kaneo__get_task", "kaneo__get_task_relations", comment);
                    for (int i = 0; i <= required.size(); i++) {
                        var tools = new java.util.ArrayList<>(required);
                        if (i < required.size()) {
                            tools.remove(i);
                        }
                        var result = producer.request("direct:po-check-closure", exchange ->
                                exchange.setProperty("lastSuccessfulTools", tools));
                        assertFalse(result.isFailed());
                        assertEquals(tools.equals(required), result.getProperty("reviewed", false, Boolean.class));
                    }
                }
            }
        }
    }

    @Test
    void submittedTemplateMovesToObservationButMetadataReadDoesNot() throws Exception {
        try (var context = new DefaultCamelContext()) {
            context.addRoutes(new ArchitectRoutine(new AgentRunStore(), "domain", "docs", "rules"));
            var model = context.getCamelContextExtension().getContextPlugin(Model.class);
            model.removeRouteDefinitions(model.getRouteDefinitions().stream()
                    .filter(route -> !route.getId().equals("architect-after-submission")).toList());
            context.addRoutes(new RouteBuilder() {
                public void configure() {
                    from("direct:architect-focus-task").setProperty("observed", constant(true));
                }
            });
            context.start();
            try (var producer = context.createProducerTemplate()) {
                for (String tool : List.of("fetch-template-metadata", "execute-template")) {
                    var result = producer.request("direct:architect-after-submission", exchange ->
                            exchange.setProperty("lastSuccessfulTools",
                                    List.of("developer_hub__scaffolder-mcp-extras." + tool)));
                    assertFalse(result.isFailed());
                    assertEquals(tool.equals("execute-template"), result.getProperty("observed", false, Boolean.class));
                }
            }
        }
    }

    @ParameterizedTest
    @CsvSource({"0,1", "1,2", "2,3", "10,3"})
    void onlyBudgetStopsResumeInTheSameTask(int stops, int expected) throws Exception {
        try (var context = new DefaultCamelContext()) {
            context.addRoutes(new ApplicationDeveloperRoutine(new AgentRunStore()));
            var model = context.getCamelContextExtension().getContextPlugin(Model.class);
            model.removeRouteDefinitions(model.getRouteDefinitions().stream()
                    .filter(route -> !route.getId().equals("dev-code")).toList());
            var prompts = new java.util.ArrayList<String>();
            context.addRoutes(new RouteBuilder() {
                public void configure() {
                    from("direct:dev-code-pass").process(exchange -> {
                        assertEquals("task-2", exchange.getProperty("selected"));
                        prompts.add(exchange.getMessage().getHeader(TackHeaders.PROMPT, String.class));
                        exchange.setProperty("act.dev-delivery-step.interrupted", true);
                        exchange.setProperty("act.dev-delivery-step.budgetExhausted", prompts.size() <= stops);
                    });
                }
            });
            context.start();
            try (var producer = context.createProducerTemplate()) {
                var result = producer.request("direct:dev-code", exchange -> {
                    exchange.setProperty("selected", "task-2");
                    exchange.getMessage().setHeader(TackHeaders.PROMPT, "initial");
                });
                assertFalse(result.isFailed());
                assertEquals(expected, prompts.size());
                assertEquals("initial", prompts.getFirst());
                assertFalse(prompts.stream().skip(1).anyMatch("initial"::equals));
                assertEquals(stops >= expected, result.getProperty("act.dev-delivery-step.budgetExhausted"));
            }
        }
    }

    @ParameterizedTest
    @CsvSource({"architect,architect", "dev,application-developer"})
    void earlyEngineeringExitReturnsToObservationWhileProductOwnerIsActive(String role, String routine) throws Exception {
        var runs = new AgentRunStore();
        var po = new AgentRun("po", "here", "director", new AgentRunRequest("po", ProductOwnerRoutine.ID, Map.of()));
        runs.putRun(po);
        runs.putRun(new AgentRun("other", "elsewhere", "director",
                new AgentRunRequest("po", ProductOwnerRoutine.ID, Map.of())));
        var engineer = new AgentRun(role, "here", "director", new AgentRunRequest(role, "software-team/" + routine, Map.of()));

        try (var context = new DefaultCamelContext()) {
            context.addRoutes(role.equals("dev") ? new ApplicationDeveloperRoutine(runs)
                    : new ArchitectRoutine(runs, "domain", "docs", "rules"));
            var model = context.getCamelContextExtension().getContextPlugin(Model.class);
            model.removeRouteDefinitions(model.getRouteDefinitions().stream()
                    .filter(route -> !route.getId().equals(role + "-focus-complete")).toList());
            context.addRoutes(new RouteBuilder() {
                public void configure() {
                    from("direct:" + role + "-focus-wait").setProperty("observing", constant(true));
                }
            });
            context.start();
            try (var producer = context.createProducerTemplate()) {
                String key = "decision." + routine + "-mission-complete.result";
                for (String status : new String[]{"accepted", "scheduled", "running", "complete"}) {
                    po.status(status);
                    var result = producer.request("direct:" + role + "-focus-complete", exchange -> {
                        exchange.setProperty("agentRun", engineer);
                        exchange.setProperty(key, "no");
                    });
                    assertFalse(result.isFailed());
                    boolean done = "complete".equals(status);
                    assertEquals(done ? "yes" : "no", result.getProperty(key));
                    assertEquals(!done, result.getProperty("observing", false, Boolean.class));
                }
            }
        }
    }

    @Test
    void successfulWorkWithoutAChangeReceiptStillAdvancesIdleTurns() throws Exception {
        try (var context = new DefaultCamelContext()) {
            context.addRoutes(new ProductOwnerRoutine());
            context.addRoutes(new ArchitectRoutine(new AgentRunStore(), "domain", "docs", "rules"));
            var model = context.getCamelContextExtension().getContextPlugin(Model.class);
            var keep = List.of("po-review-on-wait", "architect-review-on-wait");
            model.removeRouteDefinitions(model.getRouteDefinitions().stream().filter(r -> !keep.contains(r.getId())).toList());
            var calls = new java.util.ArrayList<String>();
            context.addRoutes(new RouteBuilder() {
                public void configure() {
                    for (String name : List.of("po-focus-refine-epic", "po-focus-experience",
                            "po-focus-documentation", "architect-focus-design")) {
                        from("direct:" + name).process(e -> calls.add(name));
                    }
                }
            });
            context.start();
            try (var producer = context.createProducerTemplate()) {
                var po = producer.request("direct:po-review-on-wait", e -> {
                    e.setProperty("act.po-scope-gap.outcome", "FAILED");
                    e.setProperty("act.po-scope-gap.durableProgress", false);
                });
                assertTrue(calls.isEmpty());
                po.setProperty("act.po-scope-gap.outcome", "SUCCEEDED");
                producer.send("direct:po-review-on-wait", po);
                assertEquals(List.of("po-focus-refine-epic"), calls);
                calls.clear();

                var arch = producer.request("direct:architect-review-on-wait",
                        e -> e.setProperty("act.architect-provider.outcome", "SUCCEEDED"));
                assertEquals(List.of("architect-focus-design"), calls);
                calls.clear();
                arch.setProperty("act.architect-design.outcome", "SUCCEEDED");
                arch.setProperty("act.architect-design.durableProgress", false);
                producer.send("direct:architect-review-on-wait", arch);
                assertTrue(calls.isEmpty());
                arch.setProperty("act.architect-design.interrupted", true);
                producer.send("direct:architect-review-on-wait", arch);
                assertEquals(List.of("architect-focus-design"), calls);
            }
        }
    }

    @Test
    void waitingRolesReachVerificationAndDocumentationWithoutAnotherFocusDecision() throws Exception {
        try (var context = new DefaultCamelContext()) {
            context.addRoutes(new ApplicationDeveloperRoutine(new AgentRunStore()));
            context.addRoutes(new QualityEngineerRoutine());
            context.addRoutes(new ProductOwnerRoutine());
            var model = context.getCamelContextExtension().getContextPlugin(Model.class);
            var keep = List.of("dev-check-handoffs", "qa-wait-review", "po-review-on-wait", "po-after-experience");
            model.removeRouteDefinitions(model.getRouteDefinitions().stream().filter(r -> !keep.contains(r.getId())).toList());
            var events = new java.util.ArrayList<String>();
            context.addRoutes(new RouteBuilder() {
                public void configure() {
                    for (String name : List.of("dev-reconcile-assignment", "qa-focus-refresh", "qa-focus-test-engineering", "qa-focus-test-planning",
                            "po-focus-refine-epic", "po-focus-experience", "po-focus-documentation")) {
                        from("direct:" + name).process(e -> events.add(name));
                    }
                }
            });
            context.start();
            try (var producer = context.createProducerTemplate()) {
                producer.sendBody("direct:dev-check-handoffs", "before package");
                producer.sendBody("direct:po-review-on-wait", "before epic");
                producer.sendBody("direct:qa-wait-review", "before foundation");
                producer.request("direct:dev-check-handoffs", e -> e.setProperty("act.dev-package.outcome", "SUCCEEDED"));
                producer.request("direct:qa-wait-review", e -> e.setProperty("act.qa-author-coverage.outcome", "PARTIAL"));
                assertEquals(List.of("qa-focus-refresh", "dev-reconcile-assignment", "qa-focus-test-engineering"), events);
                events.clear();
                var idle = producer.request("direct:qa-wait-review", e -> {
                    e.setProperty("act.qa-author-coverage.outcome", "SUCCEEDED");
                    e.setProperty("decision.qa-has-test-work.result", "no");
                });
                producer.send("direct:qa-wait-review", idle);
                assertEquals(List.of("qa-focus-test-planning", "qa-focus-test-engineering"), events);
                events.clear();
                var exchange = producer.request("direct:po-review-on-wait", e -> e.setProperty("act.po-epic-work.outcome", "SUCCEEDED"));
                for (int count = 0; count < 3; count++) {
                    producer.send("direct:po-review-on-wait", exchange);
                }
                assertEquals(List.of("po-focus-refine-epic", "po-focus-experience", "po-focus-documentation"), events);
                events.clear();
                producer.sendBody("direct:po-after-experience", "reviewed");
                assertEquals(List.of("po-focus-refine-epic", "po-focus-documentation"), events);
            }
        }
    }
}
