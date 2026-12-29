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
    @Test
    void onlyAnInterruptedContractUsesTheRecoveryLaneAndStillChecksForReview() throws Exception {
        try (var context = new DefaultCamelContext()) {
            context.addRoutes(new ArchitectRoutine(new AgentRunStore(), "domain", "docs", "rules"));
            var model = context.getCamelContextExtension().getContextPlugin(Model.class);
            model.removeRouteDefinitions(model.getRouteDefinitions().stream()
                    .filter(route -> !route.getId().equals("architect-author-contract")).toList());
            var choice = (org.apache.camel.model.ChoiceDefinition) model.getRouteDefinition("architect-author-contract")
                    .getOutputs().get(1);
            var resume = (org.apache.camel.model.ToDefinition) choice.getWhenClauses().getFirst().getOutputs().getLast();
            var initial = (org.apache.camel.model.ToDefinition) choice.getOtherwise().getOutputs().getFirst();
            assertTrue(resume.getUri().contains("lane=low-pass"));
            assertFalse(initial.getUri().contains("lane=low-pass"));
            resume.setUri("direct:resume");
            initial.setUri("direct:initial");
            var events = new java.util.ArrayList<String>();
            context.addRoutes(new RouteBuilder() {
                public void configure() {
                    from("direct:initial").process(e -> events.add("initial"));
                    from("direct:resume").process(e -> events.add("resume"));
                    from("direct:architect-after-contract").process(e -> events.add("review"));
                }
            });
            context.start();
            try (var producer = context.createProducerTemplate()) {
                for (boolean interrupted : List.of(false, true, false)) {
                    var result = producer.request("direct:architect-author-contract", e ->
                            e.setProperty("act.architect-contract.interrupted", interrupted));
                    assertFalse(result.isFailed());
                }
                assertEquals(List.of("initial", "review", "resume", "review", "initial", "review"), events);
            }
        }
    }

    @ParameterizedTest
    @CsvSource({"true,2", "false,1"})
    void coverageResumesOnceAfterExhaustingTheToolBudget(boolean exhausted, int expected) throws Exception {
        try (var context = new DefaultCamelContext()) {
            context.addRoutes(new QualityEngineerRoutine(new AgentRunStore()));
            var model = context.getCamelContextExtension().getContextPlugin(Model.class);
            model.removeRouteDefinitions(model.getRouteDefinitions().stream()
                    .filter(route -> !route.getId().equals("qa-author-coverage")).toList());
            var visits = new java.util.ArrayList<String>();
            context.addRoutes(new RouteBuilder() {
                public void configure() {
                    from("direct:qa-coverage-pass").process(exchange -> {
                        visits.add(exchange.getProperty("selected", String.class));
                        exchange.setProperty("act.qa-author-coverage.budgetExhausted", exhausted);
                    });
                }
            });
            context.start();
            try (var producer = context.createProducerTemplate()) {
                producer.send("direct:qa-author-coverage", e -> e.setProperty("selected", "assessment"));
                assertEquals(java.util.Collections.nCopies(expected, "assessment"), visits);
            }
        }
    }

    @ParameterizedTest
    @CsvSource({"kaneo__create_task,SUCCEEDED,true", "kaneo__create_task,NOOP,false",
            "kaneo__create_task,BLOCKED,false", "kaneo__create_task_comment,SUCCEEDED,false",
            "kaneo__update_task_status,SUCCEEDED,false"})
    void newTestStartsCoverageOnlyForAnActionableAssessment(String tool, String outcome, boolean author)
            throws Exception {
        try (var context = new DefaultCamelContext()) {
            context.addRoutes(new QualityEngineerRoutine(new AgentRunStore()));
            var model = context.getCamelContextExtension().getContextPlugin(Model.class);
            model.removeRouteDefinitions(model.getRouteDefinitions().stream()
                    .filter(route -> !List.of("qa-after-planning", "qa-focus-foundation")
                            .contains(route.getId())).toList());
            var foundation = model.getRouteDefinition("qa-focus-foundation");
            var assessment = (org.apache.camel.model.ToDefinition) foundation.getOutputs().get(1);
            assessment.setUri("direct:assessment");
            context.addRoutes(new RouteBuilder() {
                public void configure() {
                    from("direct:qa-focus-test-engineering").setProperty("select", constant(true));
                    from("direct:assessment").setProperty("act.qa-foundation-context.outcome", constant(outcome));
                    from("direct:qa-author-coverage").setProperty("author", constant(true));
                }
            });
            context.start();
            try (var producer = context.createProducerTemplate()) {
                var result = producer.request("direct:qa-after-planning", exchange -> {
                    exchange.setProperty("lastSuccessfulTools", List.of(tool));
                    exchange.setProperty("act.qa-test-planning.durableProgress", false);
                });
                assertFalse(result.isFailed());
                assertEquals(author, result.getProperty("author", false, Boolean.class));
                assertEquals(tool.equals("kaneo__update_task_status"), result.getProperty("select", false, Boolean.class));
            }
        }
    }

    @Test
    void architectChecksForHandoffsBeforeFirstWorkOrWaitDecision() throws Exception {
        try (var context = new DefaultCamelContext()) {
            context.addRoutes(new ArchitectRoutine(new AgentRunStore(), "domain", "docs", "rules"));
            var model = context.getCamelContextExtension().getContextPlugin(Model.class);
            model.removeRouteDefinitions(model.getRouteDefinitions().stream()
                    .filter(route -> !List.of("example-software-team-architect", "architect-after-orientation")
                            .contains(route.getId())).toList());
            var steps = new java.util.ArrayList<String>();
            try (var producer = context.createProducerTemplate()) {
                context.addComponent("tack", new TackComponent(FrameworkFixtures.primitiveExecutor(
                        FrameworkFixtures.projectionStore(), producer)));
                context.addRoutes(new RouteBuilder() {
                    public void configure() {
                        from("direct:architect-orientation")
                                .process(e -> steps.add("inspect"))
                                .setProperty("lastSuccessfulTools", constant(List.of("gitea__pull_request_read")))
                                .to("direct:architect-after-orientation");
                        from("direct:architect-focus-integration").process(e -> steps.add("review"));
                        from("direct:architect-operate")
                                .process(e -> steps.add("decide"))
                                .setProperty("decision.architect-mission-complete.result", constant("yes"));
                    }
                });
                context.start();
                var result = producer.request("direct:example-software-team-architect", exchange -> {
                    var seed = FrameworkFixtures.exchangeWithRun(FrameworkFixtures.PERSONA_A, FrameworkFixtures.ROUTINE_A);
                    for (var key : List.of("mission", "agentRun", "routine")) {
                        exchange.setProperty(key, seed.getProperty(key));
                    }
                });
                assertFalse(result.isFailed(), () -> String.valueOf(result.getException()));
                assertEquals(List.of("inspect", "review", "decide"), steps);
            }
        }
    }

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
    @CsvSource({"gitea__pull_request_write", "github__merge_pull_request"})
    void integratingDocumentationWhileAnApiAwaitsReviewDoesNotStartPublication(String tool)
            throws Exception {
        try (var context = new DefaultCamelContext()) {
            context.addRoutes(new ArchitectRoutine(new AgentRunStore(), "domain", "docs", "rules"));
            var model = context.getCamelContextExtension().getContextPlugin(Model.class);
            model.removeRouteDefinitions(model.getRouteDefinitions().stream()
                    .filter(route -> !route.getId().equals("architect-focus-integration")).toList());
            var steps = new java.util.ArrayList<String>();
            context.addRoutes(new RouteBuilder() {
                public void configure() {
                    from("direct:architect-review").process(e -> {
                        steps.add("review");
                        e.setProperty("lastSuccessfulTools", List.of(tool));
                    });
                    from("direct:architect-focus-publication").process(e -> steps.add("publication"));
                }
            });
            context.start();
            try (var producer = context.createProducerTemplate()) {
                var result = producer.request("direct:architect-focus-integration",
                        e -> e.setProperty("act.architect-contract.outcome", "SUCCEEDED"));
                assertFalse(result.isFailed());
                assertEquals(List.of("review"), steps);
            }
        }
    }

    @ParameterizedTest
    @CsvSource({"execute,execute,1", "blocked,blocked,1", "rolling,execute,2", "rolling,rolling,2", "rolling,build-failed,2"})
    void refreshesOnlyAnActiveRolloutOnceBeforeDisposition(String initial, String result, int expected)
            throws Exception {
        try (var context = new DefaultCamelContext()) {
            context.addRoutes(new QualityEngineerRoutine(new AgentRunStore()));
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
    @CsvSource({"revise,author", "release,inspect", "none,unchanged"})
    void requestedTestRevisionsUseTheExistingAuthoringPathBeforeCheckingDeployment(String step, String target)
            throws Exception {
        try (var context = new DefaultCamelContext()) {
            context.addRoutes(new QualityEngineerRoutine(new AgentRunStore()));
            var model = context.getCamelContextExtension().getContextPlugin(Model.class);
            model.removeRouteDefinitions(model.getRouteDefinitions().stream()
                    .filter(route -> !route.getId().equals("qa-after-selection")).toList());
            context.addRoutes(new RouteBuilder() {
                public void configure() {
                    from("direct:qa-author-coverage").setBody(constant("author"));
                    from("direct:qa-check-release").setBody(constant("inspect"));
                }
            });
            context.start();
            try (var producer = context.createProducerTemplate()) {
                var result = producer.request("direct:qa-after-selection", exchange -> {
                    exchange.getMessage().setBody("unchanged");
                    exchange.setProperty("decision.qa-next-test-step.result", step);
                });
                assertFalse(result.isFailed());
                assertEquals(target, result.getMessage().getBody());
            }
        }
    }

    @ParameterizedTest
    @CsvSource({"execute,behavior", "build-failed,feedback", "author,coverage"})
    void onlyReadyReleasesProceedToExecution(String state, String target) throws Exception {
        try (var context = new DefaultCamelContext()) {
            context.addRoutes(new QualityEngineerRoutine(new AgentRunStore()));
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
    void checksPrivateChannelAgainWhenDeferredTeammatesJoinThisMission() throws Exception {
        var runs = new AgentRunStore();
        var pm = new AgentRun("pm", "here", "director", new AgentRunRequest("pm", ProjectManagerRoutine.ID, Map.of()));
        runs.putRun(pm);
        var dev = new AgentRunRequest("dev", ApplicationDeveloperRoutine.ID, Map.of());
        var account = new PersonaAccounts.Account() {
            public Optional<String> email() { return Optional.empty(); }
            public Map<String, PersonaAccounts.Identity> identity() { return Map.of(); }
        };
        var checks = new java.util.ArrayList<Integer>();
        try (var context = new DefaultCamelContext()) {
            context.addRoutes(new ProjectManagerRoutine(() -> Map.of("miles", account, "avery", account), runs));
            var model = context.getCamelContextExtension().getContextPlugin(Model.class);
            model.removeRouteDefinitions(model.getRouteDefinitions().stream()
                    .filter(r -> !r.getId().equals("pm-check-arrivals")).toList());
            context.addRoutes(new RouteBuilder() {
                public void configure() {
                    from("direct:pm-focus-onboarding").process(e -> checks.add(runs.runsByMission("here").size()));
                }
            });
            context.start();
            try (var producer = context.createProducerTemplate()) {
                var exchange = producer.send("direct:pm-check-arrivals", e -> e.setProperty("agentRun", pm));
                assertTrue(checks.isEmpty());
                exchange.setProperty("act.pm-bootstrap.outcome", "SUCCEEDED");
                producer.send("direct:pm-check-arrivals", exchange);
                runs.putRun(new AgentRun("outside", "other", "director", dev));
                producer.send("direct:pm-check-arrivals", exchange);
                assertEquals(List.of(1), checks);
                runs.putRun(new AgentRun("new", "here", "director", dev));
                producer.send("direct:pm-check-arrivals", exchange);
                producer.send("direct:pm-check-arrivals", exchange);
                assertEquals(List.of(1, 2), checks);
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
            context.addRoutes(new ProjectManagerRoutine(() -> Map.of("miles", account, "avery", account), new AgentRunStore()));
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

    @ParameterizedTest
    @CsvSource({
            "SUCCEEDED,gitea__get_file_contents,author",
            "SUCCEEDED,github__get_file_contents,author",
            "PARTIAL,gitea__get_file_contents,none",
            "SUCCEEDED,gitea__list_pull_requests,none",
            "SUCCEEDED,submit,observe",
            "PARTIAL,submit,observe"
    })
    void contractAuthoringNeedsACompletedSourceReadAndSubmissionTakesPriority(
            String outcome, String tool, String expected) throws Exception {
        try (var context = new DefaultCamelContext()) {
            context.addRoutes(new ArchitectRoutine(new AgentRunStore(), "domain", "docs", "rules"));
            var model = context.getCamelContextExtension().getContextPlugin(Model.class);
            model.removeRouteDefinitions(model.getRouteDefinitions().stream()
                    .filter(route -> !route.getId().equals("architect-after-target")).toList());
            context.addRoutes(new RouteBuilder() {
                public void configure() {
                    from("direct:architect-after-submission").setBody(constant("observe"));
                    from("direct:architect-author-contract").setBody(constant("author"));
                }
            });
            context.start();
            try (var producer = context.createProducerTemplate()) {
                var result = producer.request("direct:architect-after-target", exchange -> {
                    exchange.getMessage().setBody("none");
                    exchange.setProperty("act.architect-api-target.outcome", outcome);
                    exchange.setProperty("lastSuccessfulTools", tool.equals("submit")
                            ? List.of("gitea__get_file_contents", "developer_hub__scaffolder-mcp-extras.execute-template")
                            : List.of(tool));
                });
                assertFalse(result.isFailed(), () -> String.valueOf(result.getException()));
                assertEquals(expected, result.getMessage().getBody());
            }
        }
    }

    @ParameterizedTest
    @CsvSource({"gitea__pull_request_read,true", "github__pull_request_read,true",
            "gitea__list_pull_requests,false", "kaneo__get_task,false"})
    void detailedPrInspectionHandsOffToIntegrationEvenWhenNoStoryIsAssigned(String tool, boolean review)
            throws Exception {
        try (var context = new DefaultCamelContext()) {
            context.addRoutes(new ArchitectRoutine(new AgentRunStore(), "domain", "docs", "rules"));
            var model = context.getCamelContextExtension().getContextPlugin(Model.class);
            model.removeRouteDefinitions(model.getRouteDefinitions().stream()
                    .filter(route -> !route.getId().equals("architect-after-orientation")).toList());
            context.addRoutes(new RouteBuilder() {
                public void configure() {
                    from("direct:architect-focus-integration").setProperty("review", constant(true));
                }
            });
            context.start();
            try (var producer = context.createProducerTemplate()) {
                var result = producer.request("direct:architect-after-orientation",
                        exchange -> exchange.setProperty("lastSuccessfulTools", List.of(tool)));
                assertFalse(result.isFailed(), () -> String.valueOf(result.getException()));
                assertEquals(review, result.getProperty("review", false, Boolean.class));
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
    @CsvSource({"0,1,false", "1,2,true", "1,2,false", "2,3,true", "10,3,true", "10,3,false"})
    void boundedContinuationAfterToolLimitOrInterruptedResponse(int stops, int expected, boolean budget) throws Exception {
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
                        exchange.setProperty("act.dev-delivery-step.interrupted", prompts.size() <= stops);
                        exchange.setProperty("act.dev-delivery-step.budgetExhausted", budget && prompts.size() <= stops);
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
                assertEquals(budget && stops >= expected, result.getProperty("act.dev-delivery-step.budgetExhausted"));
            }
        }
    }

    @ParameterizedTest
    @CsvSource({"architect,architect", "dev,application-developer", "director,director", "qa,qa", "pm,project-manager"})
    void teammatesStayAvailableAcrossProductReviews(String role, String routine) throws Exception {
        var runs = new AgentRunStore();
        var po = new AgentRun("po", "here", "director", new AgentRunRequest("po", ProductOwnerRoutine.ID, Map.of()));
        runs.putRun(po);
        runs.putRun(new AgentRun("other", "elsewhere", "director",
                new AgentRunRequest("po", ProductOwnerRoutine.ID, Map.of())));
        var engineer = new AgentRun(role, "here", "director", new AgentRunRequest(role, "software-team/" + routine, Map.of()));

        try (var context = new DefaultCamelContext()) {
            var account = new PersonaAccounts.Account() {
                public Optional<String> email() { return Optional.empty(); }
                public Map<String, PersonaAccounts.Identity> identity() { return Map.of(); }
            };
            context.addRoutes(switch (role) {
                case "dev" -> new ApplicationDeveloperRoutine(runs);
                case "director" -> new DirectorRoutine(runs);
                case "pm" -> new ProjectManagerRoutine(() -> Map.of("miles", account, "avery", account), runs);
                case "qa" -> new QualityEngineerRoutine(runs);
                default -> new ArchitectRoutine(runs, "domain", "docs", "rules");
            });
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
    void architectOnlyRevisitsMissingOrInterruptedDesign() throws Exception {
        try (var context = new DefaultCamelContext()) {
            context.addRoutes(new ProductOwnerRoutine());
            context.addRoutes(new ArchitectRoutine(new AgentRunStore(), "domain", "docs", "rules"));
            var model = context.getCamelContextExtension().getContextPlugin(Model.class);
            var keep = List.of("architect-focus-wait");
            model.removeRouteDefinitions(model.getRouteDefinitions().stream().filter(r -> !keep.contains(r.getId())).toList());
            var calls = new java.util.ArrayList<String>();
            context.addRoutes(new RouteBuilder() {
                public void configure() {
                    from("direct:architect-focus-design").process(e -> calls.add("architect-focus-design"))
                            .setProperty("act.architect-design.durableProgress", exchangeProperty("changed"));
                    from("direct:architect-idle").process(e -> calls.add("idle"));
                }
            });
            context.start();
            try (var producer = context.createProducerTemplate()) {
                var arch = producer.request("direct:architect-focus-wait",
                        e -> {
                            e.setProperty("act.architect-provider.outcome", "SUCCEEDED");
                            e.setProperty("changed", true);
                        });
                assertEquals(List.of("architect-focus-design"), calls);
                calls.clear();
                arch.setProperty("act.architect-design.outcome", "SUCCEEDED");
                arch.setProperty("act.architect-design.durableProgress", false);
                producer.send("direct:architect-focus-wait", arch);
                assertEquals(List.of("idle"), calls);
                calls.clear();
                arch.setProperty("act.architect-design.interrupted", true);
                producer.send("direct:architect-focus-wait", arch);
                assertEquals(List.of("architect-focus-design"), calls);
                calls.clear();
                arch.setProperty("changed", false);
                producer.send("direct:architect-focus-wait", arch);
                assertEquals(List.of("architect-focus-design", "idle"), calls);
            }
        }
    }

    @Test
    void idleTurnsConsumeNewHandoffsOnlyOnce() throws Exception {
        try (var context = new DefaultCamelContext()) {
            context.addRoutes(new ApplicationDeveloperRoutine(new AgentRunStore()));
            context.addRoutes(new QualityEngineerRoutine(new AgentRunStore()));
            context.addRoutes(new ProductOwnerRoutine());
            var model = context.getCamelContextExtension().getContextPlugin(Model.class);
            var keep = List.of("dev-check-handoffs", "qa-wait-review", "po-focus-wait");
            model.removeRouteDefinitions(model.getRouteDefinitions().stream().filter(r -> !keep.contains(r.getId())).toList());
            model.getRouteDefinition("po-focus-wait").getOutputs().removeFirst(); // skip the real two-minute delay
            var events = new java.util.ArrayList<String>();
            context.addRoutes(new RouteBuilder() {
                public void configure() {
                    for (String name : List.of("dev-reconcile-assignment", "qa-focus-refresh", "qa-focus-test-review",
                            "qa-focus-test-planning", "po-focus-refresh")) {
                        from("direct:" + name).process(e -> events.add(name));
                    }
                }
            });
            context.start();
            try (var producer = context.createProducerTemplate()) {
                producer.sendBody("direct:dev-check-handoffs", "before package");
                producer.sendBody("direct:qa-wait-review", "before foundation");
                var dev = producer.request("direct:dev-check-handoffs",
                        e -> e.setProperty("act.dev-package.outcome", "SUCCEEDED"));
                producer.send("direct:dev-check-handoffs", dev);
                var qa = producer.request("direct:qa-wait-review",
                        e -> e.setProperty("act.qa-author-coverage.outcome", "SUCCEEDED"));
                producer.send("direct:qa-wait-review", qa);
                producer.request("direct:po-focus-wait", e -> e.setProperty("act.po-epic-work.outcome", "SUCCEEDED"));
                assertEquals(List.of("qa-focus-refresh", "dev-reconcile-assignment", "qa-focus-test-review",
                        "qa-focus-refresh", "po-focus-refresh"), events);
            }
        }
    }

    @Test
    void productSetupObservesTheProjectBeforeOfferingEpicCreation() throws Exception {
        try (var context = new DefaultCamelContext()) {
            context.addRoutes(new ProductOwnerRoutine());
            var model = context.getCamelContextExtension().getContextPlugin(Model.class);
            model.removeRouteDefinitions(model.getRouteDefinitions().stream()
                    .filter(r -> !r.getId().equals("po-focus-project-setup")).toList());
            model.getRouteDefinition("po-focus-project-setup").getOutputs().removeFirst(); // skip startup delay
            context.addRoutes(new RouteBuilder() {
                public void configure() {
                    from("direct:po-focus-refresh").setBody(constant("observe"));
                    from("direct:po-focus-create-epic").setBody(constant("author"));
                }
            });
            context.start();
            try (var producer = context.createProducerTemplate()) {
                assertEquals("observe", producer.requestBody("direct:po-focus-project-setup", "resume"));
            }
        }
    }

    @ParameterizedTest
    @CsvSource({"NOOP,false", "SUCCEEDED,true", "BLOCKED,true"})
    void developerSkipsOnlyUnchangedReconciliationChat(String outcome, boolean handoff) throws Exception {
        try (var context = new DefaultCamelContext()) {
            context.addRoutes(new ApplicationDeveloperRoutine(new AgentRunStore()));
            var model = context.getCamelContextExtension().getContextPlugin(Model.class);
            model.removeRouteDefinitions(model.getRouteDefinitions().stream()
                    .filter(r -> !r.getId().equals("dev-focus-reconcile")).toList());
            context.addRoutes(new RouteBuilder() {
                public void configure() {
                    from("direct:dev-reconcile-assignment")
                            .setProperty("act.dev-story-reconcile.outcome", constant(outcome));
                    from("direct:dev-work-closeout-no-source").setBody(constant(true));
                }
            });
            context.start();
            try (var producer = context.createProducerTemplate()) {
                assertEquals(handoff, producer.requestBody("direct:dev-focus-reconcile", false));
            }
        }
    }

    @ParameterizedTest
    @CsvSource({"invest,po-next-increment,false", "rest,po-product-awareness,true", "resume,none,false"})
    void investmentDeterminesWhetherTheProductOwnerFinishes(String choice, String expected, boolean done) throws Exception {
        try (var context = new DefaultCamelContext()) {
            context.addRoutes(new ProductOwnerRoutine());
            var model = context.getCamelContextExtension().getContextPlugin(Model.class);
            model.removeRouteDefinitions(model.getRouteDefinitions().stream()
                    .filter(r -> !r.getId().equals("po-after-review")).toList());
            context.addRoutes(new RouteBuilder() {
                public void configure() {
                    from("direct:po-next-increment").setBody(constant("po-next-increment"));
                    from("direct:po-product-awareness").setBody(constant("po-product-awareness"));
                }
            });
            context.start();
            try (var producer = context.createProducerTemplate()) {
                var result = producer.request("direct:po-after-review", e -> {
                    e.setProperty("decision.po-investment.result", choice);
                    e.getMessage().setBody("none");
                });
                assertFalse(result.isFailed());
                assertEquals(expected, result.getMessage().getBody());
                assertEquals(done, "yes".equals(result.getProperty("productReviewComplete")));
            }
        }
    }
}
