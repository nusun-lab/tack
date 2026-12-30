package us.nusun.tack.example.routine;

import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.impl.DefaultCamelContext;
import org.apache.camel.model.Model;
import org.apache.camel.model.ProcessorDefinitionHelper;
import org.apache.camel.model.ToDefinition;
import us.nusun.tack.framework.routine.DecisionResult;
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
    @CsvSource({"source,edit", "investigation,investigate", "none,skip"})
    void developerClassifiesOnceThenUsesTheMatchingCapability(String kind, String expected) throws Exception {
        try (var context = new DefaultCamelContext()) {
            context.addRoutes(new ApplicationDeveloperRoutine(new AgentRunStore()));
            var model = context.getCamelContextExtension().getContextPlugin(Model.class);
            var keep = List.of("dev-implementation-focus", "dev-work-selection", "dev-implementation-loop");
            model.removeRouteDefinitions(model.getRouteDefinitions().stream().filter(r -> !keep.contains(r.getId())).toList());
            for (var route : model.getRouteDefinitions()) {
                for (var to : ProcessorDefinitionHelper.filterTypeInOutputs(route.getOutputs(), ToDefinition.class)) {
                    String uri = to.getUri();
                    if (uri.contains("id=developer-work-kind&")) to.setUri("direct:classify");
                    else if (uri.contains("id=dev-topology-investigation&")) to.setUri("direct:investigate");
                    else if (uri.startsWith("tack:")) to.setUri("direct:other-step");
                }
            }
            var events = new java.util.ArrayList<String>();
            context.addRoutes(new RouteBuilder() {
                public void configure() {
                    from("direct:classify").process(e -> events.add("classify"))
                            .setProperty("decision.developer-work-kind.result", constant(kind));
                    from("direct:investigate").process(e -> events.add("investigate"));
                    from("direct:dev-code").process(e -> events.add("edit"));
                    for (String name : List.of("dev-after-edit", "dev-work-closeout-no-source", "other-step")) {
                        from("direct:" + name).process(e -> {});
                    }
                }
            });
            context.start();
            try (var producer = context.createProducerTemplate()) {
                var result = producer.request("direct:dev-implementation-focus", e ->
                        e.setProperty("decision.developer-work-kind.result", "source"));
                assertFalse(result.isFailed(), () -> String.valueOf(result.getException()));
                assertEquals(expected.equals("skip") ? List.of("classify") : List.of("classify", expected), events);
            }
        }
    }

    @ParameterizedTest
    @CsvSource({"implementation,SUCCEEDED,false,SUCCEEDED,false,true",
            "implementation,SUCCEEDED,true,SUCCEEDED,false,false",
            "implementation,PARTIAL,false,SUCCEEDED,false,false",
            "implementation,SUCCEEDED,false,BLOCKED,false,false",
            "implementation,SUCCEEDED,false,SUCCEEDED,true,false",
            "implementation,skipped,false,SUCCEEDED,false,false",
            "investigation,skipped,false,SUCCEEDED,false,false",
            "none,skipped,false,NOOP,false,false"})
    void architectReviewsOnlyTheCurrentPackagedAndReconciledAssignment(String kind, String packaged,
            boolean interrupted, String evidence, boolean evidenceInterrupted, boolean review) throws Exception {
        try (var context = new DefaultCamelContext()) {
            context.addRoutes(new ArchitectRoutine(new AgentRunStore(), "domain", "docs", "rules"));
            var model = context.getCamelContextExtension().getContextPlugin(Model.class);
            model.removeRouteDefinitions(model.getRouteDefinitions().stream()
                    .filter(r -> !r.getId().equals("architect-implementation")).toList());
            var route = model.getRouteDefinition("architect-implementation");
            for (var to : ProcessorDefinitionHelper.filterTypeInOutputs(route.getOutputs(), ToDefinition.class)) {
                String uri = to.getUri();
                if (uri.contains("id=architect-work-evidence&")) to.setUri("direct:evidence");
                else if (uri.startsWith("tack:")) to.setUri("direct:select");
            }
            context.addRoutes(new RouteBuilder() {
                public void configure() {
                    from("direct:select").setProperty("decision.architect-work-kind.result", constant(kind));
                    from("direct:architect-work-investigation").setBody(constant("findings"));
                    from("direct:architect-work-implementation").process(e -> {
                        if (!packaged.equals("skipped")) {
                            e.setProperty("act.architect-package.outcome", packaged);
                            e.setProperty("act.architect-package.interrupted", interrupted);
                        }
                    });
                    from("direct:evidence").setProperty("act.architect-work-evidence.outcome", constant(evidence))
                            .setProperty("act.architect-work-evidence.interrupted", constant(evidenceInterrupted));
                    from("direct:architect-review").setProperty("reviewed", constant(true));
                    from("direct:architect-awareness").setProperty("awareness", constant(true));
                }
            });
            context.start();
            try (var producer = context.createProducerTemplate()) {
                var result = producer.request("direct:architect-implementation",
                        e -> e.setProperty("act.architect-package.outcome", "SUCCEEDED"));
                assertFalse(result.isFailed(), () -> String.valueOf(result.getException()));
                assertEquals(review, result.getProperty("reviewed", false, Boolean.class));
                assertEquals(!kind.equals("none"), result.getProperty("awareness", false, Boolean.class));
            }
        }
    }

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
    @CsvSource({"0,SUCCEEDED,false,1,true", "0,PARTIAL,false,1,true", "1,PARTIAL,false,2,true", "2,PARTIAL,false,2,false",
            "0,BLOCKED,false,1,false", "0,NOOP,false,1,false", "0,SUCCEEDED,true,1,false"})
    void coverageResumesOnceAndHandsOnlyCompletedEditsToVerification(
            int exhaustedPasses, String outcome, boolean interrupted, int expected, boolean verify) throws Exception {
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
                        exchange.setProperty("act.qa-author-coverage.budgetExhausted", visits.size() <= exhaustedPasses);
                        exchange.setProperty("act.qa-author-coverage.interrupted", interrupted);
                        exchange.setProperty("act.qa-author-coverage.outcome", outcome);
                    });
                    from("direct:qa-verify-coverage").setProperty("verify", constant(true));
                }
            });
            context.start();
            try (var producer = context.createProducerTemplate()) {
                var result = producer.request("direct:qa-author-coverage", e -> e.setProperty("selected", "assessment"));
                assertFalse(result.isFailed());
                assertEquals(verify, Boolean.TRUE.equals(result.getProperty("verify")));
                assertEquals(java.util.Collections.nCopies(expected, "assessment"), visits);
            }
        }
    }

    @ParameterizedTest
    @CsvSource({"SUCCEEDED,true", "PARTIAL,false", "FAILED,false", "NOOP,false", "BLOCKED,false",
            "interrupted SUCCEEDED,true", "interrupted interrupted,false", "interrupted PARTIAL,false",
            "interrupted budget,false",
            "budget SUCCEEDED,true", "budget budget,false", "budget interrupted,false", "budget PARTIAL,false"})
    void systemTestPublicationRequiresCurrentCompletedVerification(
            String attempts, boolean expected) throws Exception {
        try (var context = new DefaultCamelContext()) {
            context.addRoutes(new QualityEngineerRoutine(new AgentRunStore()));
            var model = context.getCamelContextExtension().getContextPlugin(Model.class);
            model.removeRouteDefinitions(model.getRouteDefinitions().stream()
                    .filter(r -> !List.of("qa-verify-coverage", "qa-verification-pass").contains(r.getId())).toList());
            replaceStep(model, "qa-verification-pass", "direct:verify");
            var results = new java.util.ArrayDeque<>(List.of(attempts.split(" ")));
            context.addRoutes(new RouteBuilder() {
                public void configure() {
                    from("direct:verify").process(e -> {
                        String result = results.remove();
                        String step = "act.qa-verify-coverage.";
                        boolean budget = result.equals("budget");
                        boolean interrupted = result.equals("interrupted");
                        e.setProperty(step + "outcome", budget || interrupted ? "SUCCEEDED" : result);
                        e.setProperty(step + "interrupted", interrupted || budget);
                        e.setProperty(step + "budgetExhausted", budget);
                    });
                    from("direct:qa-submit-coverage").setProperty("published", constant(true));
                }
            });
            context.start();
            try (var producer = context.createProducerTemplate()) {
                var result = producer.request("direct:qa-verify-coverage",
                        e -> e.setProperty("act.qa-verify-coverage.outcome", "SUCCEEDED"));
                assertFalse(result.isFailed());
                assertTrue(results.isEmpty());
                assertEquals(expected, result.getProperty("published", false, Boolean.class));
            }
        }
    }

    @ParameterizedTest
    @CsvSource({"SUCCEEDED,true", "PARTIAL,false", "NOOP,false", "BLOCKED,false"})
    void explorationChecksTheReleaseOnlyAfterSecuringItsOwnAssessment(String outcome, boolean release)
            throws Exception {
        try (var context = new DefaultCamelContext()) {
            context.addRoutes(new QualityEngineerRoutine(new AgentRunStore()));
            var model = context.getCamelContextExtension().getContextPlugin(Model.class);
            model.removeRouteDefinitions(model.getRouteDefinitions().stream()
                    .filter(r -> !r.getId().equals("qa-focus-explore")).toList());
            replaceStep(model, "qa-focus-explore", "direct:early");
            context.addRoutes(new RouteBuilder() {
                public void configure() {
                    from("direct:early").setProperty("act.qa-exploration-select.outcome", constant(outcome));
                    from("direct:qa-check-release").setBody(constant("inspect"));
                }
            });
            context.start();
            try (var producer = context.createProducerTemplate()) {
                assertEquals(release ? "inspect" : "stop", producer.requestBody("direct:qa-focus-explore", "stop"));
            }
        }
    }

    @ParameterizedTest
    @CsvSource({"assessment,SUCCEEDED,true", "assessment,NOOP,false", "assessment,BLOCKED,false",
            "final,SUCCEEDED,false", "explore,NOOP,false", "none,SUCCEEDED,false", "retest,SUCCEEDED,false",
            "retest,NOOP,false", "retest,BLOCKED,false", "retest,PARTIAL,false"})
    void planningRechecksTheAssessmentBeforeStartingWork(String decision, String outcome, boolean author)
            throws Exception {
        try (var context = new DefaultCamelContext()) {
            context.addRoutes(new QualityEngineerRoutine(new AgentRunStore()));
            var model = context.getCamelContextExtension().getContextPlugin(Model.class);
            model.removeRouteDefinitions(model.getRouteDefinitions().stream()
                    .filter(route -> !List.of("qa-after-planning", "qa-focus-foundation", "qa-defect-retest")
                            .contains(route.getId())).toList());
            replaceStep(model, "qa-after-planning", "direct:plan");
            replaceStep(model, "qa-focus-foundation", "direct:assessment");
            replaceStep(model, "qa-defect-retest", "direct:fix-check");
            context.addRoutes(new RouteBuilder() {
                public void configure() {
                    from("direct:plan").setProperty("decision.qa-plan-next.result", constant(decision));
                    from("direct:qa-focus-defect-retest").to("direct:qa-defect-retest");
                    from("direct:fix-check").setProperty("fixCheck", constant(true))
                            .setProperty("act.qa-defect-retest-context.outcome", constant(outcome));
                    from("direct:qa-reproduce-defect").setProperty("retest", constant(true));
                    from("direct:qa-focus-test-engineering").setProperty("select", constant(true));
                    from("direct:qa-focus-explore").setProperty("explore", constant(true));
                    from("direct:assessment").setProperty("checked", constant(true))
                            .setProperty("act.qa-foundation-context.outcome", constant(outcome));
                    from("direct:qa-author-coverage").setProperty("author", constant(true));
                }
            });
            context.start();
            try (var producer = context.createProducerTemplate()) {
                var result = producer.request("direct:qa-after-planning", exchange -> {});
                assertFalse(result.isFailed());
                assertEquals(author, result.getProperty("author", false, Boolean.class));
                assertEquals(decision.equals("assessment"), result.getProperty("checked", false, Boolean.class));
                assertEquals(decision.equals("final"), result.getProperty("select", false, Boolean.class));
                assertEquals(decision.equals("explore"), result.getProperty("explore", false, Boolean.class));
                assertEquals(decision.equals("retest"), result.getProperty("fixCheck", false, Boolean.class));
                assertEquals(decision.equals("retest") && outcome.equals("SUCCEEDED"),
                        result.getProperty("retest", false, Boolean.class));
            }
        }
    }

    private static void replaceStep(Model model, String route, String stub) {
        model.getRouteDefinition(route).getOutputs().stream()
                .filter(org.apache.camel.model.ToDefinition.class::isInstance)
                .map(org.apache.camel.model.ToDefinition.class::cast)
                .filter(to -> to.getUri().startsWith("tack:"))
                .findFirst().orElseThrow().setUri(stub);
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
    @CsvSource({"SUCCEEDED,true", "BLOCKED,false", "FAILED,false", "NOOP,false"})
    void contractAuthorsCheckFeedbackAfterCompletingTheHandoff(String outcome, boolean check) throws Exception {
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
                        exchange.setProperty("act.architect-contract.outcome", outcome));
                assertFalse(result.isFailed());
                assertEquals(check, result.getProperty("checked", false, Boolean.class));
            }
        }
    }

    @Test
    void integratingDocumentationWhileAnApiAwaitsReviewDoesNotStartPublication() throws Exception {
        try (var context = new DefaultCamelContext()) {
            context.addRoutes(new ArchitectRoutine(new AgentRunStore(), "domain", "docs", "rules"));
            var model = context.getCamelContextExtension().getContextPlugin(Model.class);
            model.removeRouteDefinitions(model.getRouteDefinitions().stream()
                    .filter(route -> !route.getId().equals("architect-focus-integration")).toList());
            var steps = new java.util.ArrayList<String>();
            context.addRoutes(new RouteBuilder() {
                public void configure() {
                    from("direct:architect-review").process(e -> steps.add("review"));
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
                    .filter(route -> !List.of("qa-check-release", "qa-resolve-release").contains(route.getId())).toList());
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
    @CsvSource({"execute,SUCCEEDED,false,verdict", "execute,PARTIAL,false,verdict",
            "execute,PARTIAL,true,check", "execute,SUCCEEDED,true,check",
            "execute,BLOCKED,false,check", "execute,NOOP,false,check",
            "rolling,SUCCEEDED,false,rolling", "blocked,SUCCEEDED,false,blocked",
            "author,SUCCEEDED,false,author", "build-failed,SUCCEEDED,false,build-failed"})
    void retestsRequireAReadyReleaseAndAnUninterruptedCheck(
            String release, String outcome, boolean interrupted, String expected) throws Exception {
        try (var context = new DefaultCamelContext()) {
            context.addRoutes(new QualityEngineerRoutine(new AgentRunStore()));
            var model = context.getCamelContextExtension().getContextPlugin(Model.class);
            model.removeRouteDefinitions(model.getRouteDefinitions().stream()
                    .filter(r -> !List.of("qa-reproduce-defect", "qa-run-retest").contains(r.getId())).toList());
            replaceStep(model, "qa-run-retest", "direct:check");
            context.addRoutes(new RouteBuilder() {
                public void configure() {
                    from("direct:qa-resolve-release").setProperty("decision.qa-release-ready.result", constant(release));
                    from("direct:qa-after-release").setBody(exchangeProperty("decision.qa-release-ready.result"));
                    from("direct:check").setProperty("act.qa-defect-retest-execution.outcome", constant(outcome))
                            .setProperty("act.qa-defect-retest-execution.interrupted", constant(interrupted))
                            .setBody(constant("check"));
                    from("direct:qa-retest-result").setBody(constant("verdict"));
                }
            });
            context.start();
            try (var producer = context.createProducerTemplate()) {
                assertEquals(expected, producer.requestBody("direct:qa-reproduce-defect", "initial"));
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
    void secondaryWorkChecksForUnplannedScopeBeforeSleeping() throws Exception {
        var account = new PersonaAccounts.Account() {
            public Optional<String> email() { return Optional.empty(); }
            public Map<String, PersonaAccounts.Identity> identity() { return Map.of(); }
        };
        try (var context = new DefaultCamelContext()) {
            context.addRoutes(new ProjectManagerRoutine(() -> Map.of("miles", account, "avery", account), new AgentRunStore()));
            var model = context.getCamelContextExtension().getContextPlugin(Model.class);
            model.removeRouteDefinitions(model.getRouteDefinitions().stream()
                    .filter(route -> !route.getId().equals("pm-focus-secondary")).toList());
            context.addRoutes(new RouteBuilder() {
                public void configure() {
                    from("direct:pm-focus-planning").setBody(constant("planning"));
                    from("direct:pm-focus-documentation").setBody(constant("docs"));
                    from("direct:pm-focus-refresh").setBody(constant("refresh"));
                }
            });
            context.start();
            try (var producer = context.createProducerTemplate()) {
                assertEquals("planning", producer.requestBody("direct:pm-focus-secondary", "secondary"));
                var planned = producer.request("direct:pm-focus-secondary", exchange ->
                        exchange.setProperty("act.pm-planning.outcome", "SUCCEEDED"));
                assertFalse(planned.isFailed());
                assertEquals("docs", planned.getMessage().getBody());
            }
        }
    }

    @ParameterizedTest
    @CsvSource({"SUCCEEDED,true", "NOOP,true", "FAILED,false", "BLOCKED,false", "PARTIAL,false"})
    void onlyCompletedReviewsCanConsiderAcceptance(String outcome, boolean review) throws Exception {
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
                var result = producer.request("direct:po-check-closure", exchange ->
                        exchange.setProperty("act.po-epic-acceptance.outcome", outcome));
                assertFalse(result.isFailed());
                assertEquals(review, result.getProperty("reviewed", false, Boolean.class));
            }
        }
    }

    @ParameterizedTest
    @CsvSource({"observe,observe", "author,author", "hold,none"})
    void contractTargetDispositionSelectsOnlyItsOwnNextAction(String disposition, String expected) throws Exception {
        try (var context = new DefaultCamelContext()) {
            context.addRoutes(new ArchitectRoutine(new AgentRunStore(), "domain", "docs", "rules"));
            var model = context.getCamelContextExtension().getContextPlugin(Model.class);
            model.removeRouteDefinitions(model.getRouteDefinitions().stream()
                    .filter(route -> !route.getId().equals("architect-after-target")).toList());
            context.addRoutes(new RouteBuilder() {
                public void configure() {
                    from("direct:architect-observe-submission").setBody(constant("observe"));
                    from("direct:architect-author-contract").setBody(constant("author"));
                }
            });
            context.start();
            try (var producer = context.createProducerTemplate()) {
                var result = producer.request("direct:architect-after-target", exchange -> {
                    exchange.getMessage().setBody("none");
                    exchange.setProperty("decision.architect-target.result", disposition);
                });
                assertFalse(result.isFailed());
                assertEquals(expected, result.getMessage().getBody());
            }
        }
    }

    @ParameterizedTest
    @CsvSource({"yes,true", "no,false"})
    void onlyAcknowledgedTasksStartObservation(String answer, boolean expected) throws Exception {
        try (var context = new DefaultCamelContext()) {
            context.addRoutes(new ArchitectRoutine(new AgentRunStore(), "domain", "docs", "rules"));
            var model = context.getCamelContextExtension().getContextPlugin(Model.class);
            model.removeRouteDefinitions(model.getRouteDefinitions().stream()
                    .filter(route -> !route.getId().equals("architect-after-submission")).toList());
            replaceStep(model, "architect-after-submission", "direct:assess");
            context.addRoutes(new RouteBuilder() {
                public void configure() {
                    from("direct:assess").setProperty("decision.architect-task-submitted.result", constant(answer));
                    from("direct:architect-observe-submission").setProperty("observed", constant(true));
                }
            });
            context.start();
            try (var producer = context.createProducerTemplate()) {
                var result = producer.request("direct:architect-after-submission", exchange -> {});
                assertFalse(result.isFailed());
                assertEquals(expected, result.getProperty("observed", false, Boolean.class));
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
                    from("direct:" + role + (role.equals("director") ? "-focus-wait" : "-focus-secondary"))
                            .setProperty("observing", constant(true));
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
            var keep = List.of("architect-focus-secondary");
            model.removeRouteDefinitions(model.getRouteDefinitions().stream().filter(r -> !keep.contains(r.getId())).toList());
            var calls = new java.util.ArrayList<String>();
            context.addRoutes(new RouteBuilder() {
                public void configure() {
                    from("direct:architect-focus-design").process(e -> calls.add("architect-focus-design"))
                            .setProperty("act.architect-design.durableProgress", exchangeProperty("changed"));
                    from("direct:architect-consider-work").process(e -> calls.add("capacity"));
                }
            });
            context.start();
            try (var producer = context.createProducerTemplate()) {
                var arch = producer.request("direct:architect-focus-secondary",
                        e -> {
                            e.setProperty("act.architect-provider.outcome", "SUCCEEDED");
                            e.setProperty("changed", true);
                        });
                assertEquals(List.of("architect-focus-design"), calls);
                calls.clear();
                arch.setProperty("act.architect-design.outcome", "SUCCEEDED");
                arch.setProperty("act.architect-design.durableProgress", false);
                producer.send("direct:architect-focus-secondary", arch);
                assertEquals(List.of("capacity"), calls);
                calls.clear();
                arch.setProperty("act.architect-design.interrupted", true);
                producer.send("direct:architect-focus-secondary", arch);
                assertEquals(List.of("architect-focus-design"), calls);
                calls.clear();
                arch.setProperty("changed", false);
                producer.send("direct:architect-focus-secondary", arch);
                assertEquals(List.of("architect-focus-design", "capacity"), calls);
            }
        }
    }

    @Test
    void productCapacityReceivesTheCurrentProposalAndHandsOffItsOwnDecision() throws Exception {
        try (var context = new DefaultCamelContext()) {
            context.addRoutes(new ProductOwnerRoutine());
            var model = context.getCamelContextExtension().getContextPlugin(Model.class);
            model.removeRouteDefinitions(model.getRouteDefinitions().stream()
                    .filter(r -> !List.of("po-focus-secondary", "po-consider-work").contains(r.getId())).toList());
            replaceStep(model, "po-consider-work", "direct:consider");
            var selection = new DecisionResult("po-capacity", "documentation", 0.9, "Correct the guide");
            context.addRoutes(new RouteBuilder() {
                public void configure() {
                    from("direct:consider")
                            .setProperty("proposal", header(TackHeaders.PROMPT))
                            .setProperty("decision.po-capacity.result", constant(selection.result()))
                            .setBody(constant(selection));
                    from("direct:po-focus-documentation").setBody(header(TackHeaders.DECISION));
                }
            });
            context.start();
            try (var producer = context.createProducerTemplate()) {
                for (String reason : List.of("Verify the new sign-in path", "Check the missing return link")) {
                    var result = producer.request("direct:po-focus-secondary", e -> {
                        e.getMessage().setBody(new DecisionResult("po-focus", "secondary", 0.8, reason));
                        e.setProperty("act.po-discovery.outcome", "SUCCEEDED");
                        e.setProperty("act.po-walkthrough-target.outcome", "SUCCEEDED");
                        e.setProperty("act.po-documentation.outcome", "NOOP");
                    });
                    assertFalse(result.isFailed(), () -> String.valueOf(result.getException()));
                    assertTrue(result.getProperty("proposal", String.class).contains(reason));
                    assertEquals(selection, result.getMessage().getBody());
                }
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
            var keep = List.of("dev-check-handoffs", "qa-wait-review", "po-focus-secondary", "qa-focus-secondary");
            model.removeRouteDefinitions(model.getRouteDefinitions().stream().filter(r -> !keep.contains(r.getId())).toList());

            var events = new java.util.ArrayList<String>();
            context.addRoutes(new RouteBuilder() {
                public void configure() {
                    for (String name : List.of("engineering-reconcile-assignment", "qa-focus-refresh", "qa-focus-test-review",
                            "qa-focus-test-planning", "qa-focus-test-engineering", "qa-consider-work",
                            "po-focus-discovery", "po-focus-experience", "po-documentation-entry", "po-consider-work")) {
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
                        e -> e.setProperty("act.qa-submit-coverage.outcome", "SUCCEEDED"));
                producer.send("direct:qa-wait-review", qa);
                producer.sendBody("direct:po-focus-secondary", "initial");
                var po = producer.request("direct:po-focus-secondary", e -> e.setProperty("act.po-discovery.outcome", "NOOP"));
                po.setProperty("act.po-walkthrough-target.outcome", "BLOCKED");
                producer.send("direct:po-focus-secondary", po);
                po.setProperty("act.po-documentation.outcome", "NOOP");
                producer.send("direct:po-focus-secondary", po);
                var assessment = producer.request("direct:qa-focus-secondary",
                        e -> e.setProperty("decision.qa-plan-next.result", "assessment"));
                assessment.setProperty("act.qa-test-work-select.outcome", "NOOP");
                producer.send("direct:qa-focus-secondary", assessment);
                producer.sendBody("direct:qa-focus-secondary", "no assessment");
                assertEquals(List.of("qa-focus-refresh", "engineering-reconcile-assignment", "qa-focus-test-review",
                        "qa-focus-refresh", "po-focus-discovery", "po-focus-experience", "po-documentation-entry", "po-consider-work",
                        "qa-focus-test-engineering", "qa-consider-work", "qa-consider-work"), events);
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
    @CsvSource({"SUCCEEDED,false,SUCCEEDED,false,result", "SUCCEEDED,false,PARTIAL,false,result",
            "SUCCEEDED,false,PARTIAL,true,check", "SUCCEEDED,false,BLOCKED,false,check",
            "SUCCEEDED,false,FAILED,false,check", "SUCCEEDED,true,SUCCEEDED,false,release",
            "PARTIAL,false,SUCCEEDED,false,release", "NOOP,false,SUCCEEDED,false,release",
            "BLOCKED,false,SUCCEEDED,false,release"})
    void engineerChecksAReadyReleaseBeforeJudgingTheEvidence(
            String release, boolean releaseInterrupted, String check, boolean checkInterrupted, String expected)
            throws Exception {
        try (var context = new DefaultCamelContext()) {
            context.addRoutes(new EngineeringDeliveryRoutes());
            var model = context.getCamelContextExtension().getContextPlugin(Model.class);
            replaceStep(model, "engineering-reconcile-assignment", "direct:release");
            replaceStep(model, "engineering-live-check", "direct:check");
            replaceStep(model, "engineering-live-result", "direct:result");
            var releaseNote = "First assignment deployed in build 42";
            var observation = "Reloading retained the selected item";
            context.addRoutes(new RouteBuilder() {
                public void configure() {
                    from("direct:release").setBody(constant("release"))
                            .setProperty("act.engineering-story-reconcile.summary", constant(releaseNote))
                            .setProperty("act.engineering-story-reconcile.outcome", constant(release))
                            .setProperty("act.engineering-story-reconcile.interrupted", constant(releaseInterrupted));
                    from("direct:check").setBody(constant("check"))
                            .setProperty("probeInput", header(TackHeaders.PROMPT))
                            .setProperty("act.engineering-live-check.summary", constant(observation))
                            .setProperty("act.engineering-live-check.outcome", constant(check))
                            .setProperty("act.engineering-live-check.interrupted", constant(checkInterrupted));
                    from("direct:result").setBody(constant("result"))
                            .setProperty("resultInput", header(TackHeaders.PROMPT));
                }
            });
            context.start();
            try (var producer = context.createProducerTemplate()) {
                var exchange = producer.request("direct:engineering-reconcile-assignment", e -> {
                    e.setProperty("act.engineering-live-check.summary", "obsolete observation");
                    e.getMessage().setBody("start");
                });
                assertFalse(exchange.isFailed());
                assertEquals(expected, exchange.getMessage().getBody());
                if (!expected.equals("release")) {
                    assertTrue(exchange.getProperty("probeInput", String.class).contains(releaseNote));
                }
                if (expected.equals("result")) {
                    var input = exchange.getProperty("resultInput", String.class);
                    assertTrue(input.contains(releaseNote));
                    assertTrue(input.contains(observation));
                    assertFalse(input.contains("obsolete observation"));
                }
            }
        }
    }

    @ParameterizedTest
    @CsvSource({"NOOP,false", "SUCCEEDED,true", "BLOCKED,true"})
    void engineersSkipOnlyUnchangedReconciliationChat(String outcome, boolean handoff) throws Exception {
        try (var context = new DefaultCamelContext()) {
            context.addRoutes(new ApplicationDeveloperRoutine(new AgentRunStore()));
            context.addRoutes(new ArchitectRoutine(new AgentRunStore(), "domain", "docs", "rules"));
            var model = context.getCamelContextExtension().getContextPlugin(Model.class);
            model.removeRouteDefinitions(model.getRouteDefinitions().stream()
                    .filter(r -> !List.of("dev-focus-reconcile", "architect-focus-reconcile").contains(r.getId())).toList());
            context.addRoutes(new RouteBuilder() {
                public void configure() {
                    from("direct:engineering-reconcile-assignment")
                            .setProperty("act.engineering-story-reconcile.outcome", constant(outcome));
                    from("direct:architect-awareness").setBody(constant(true));
                    from("direct:dev-work-closeout-no-source").setBody(constant(true));
                }
            });
            context.start();
            try (var producer = context.createProducerTemplate()) {
                assertEquals(handoff, producer.requestBody("direct:dev-focus-reconcile", false));
                assertEquals(handoff, producer.requestBody("direct:architect-focus-reconcile", false));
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

    @ParameterizedTest
    @CsvSource({"SUCCEEDED,false,SUCCEEDED,false,true", "PARTIAL,false,SUCCEEDED,false,true",
            "BLOCKED,false,SUCCEEDED,false,false", "FAILED,false,SUCCEEDED,false,false",
            "PARTIAL,true,SUCCEEDED,false,false", "SUCCEEDED,false,FAILED,false,false",
            "SUCCEEDED,false,PARTIAL,false,false", "SUCCEEDED,false,SUCCEEDED,true,false"})
    void packagingRequiresAnUninterruptedSuccessfulVerification(String edit, boolean stopped,
            String validation, boolean interrupted, boolean publish) throws Exception {
        try (var context = new DefaultCamelContext()) {
            context.addRoutes(new ApplicationDeveloperRoutine(new AgentRunStore()));
            context.addRoutes(new ArchitectRoutine(new AgentRunStore(), "domain", "docs", "rules"));
            var model = context.getCamelContextExtension().getContextPlugin(Model.class);
            model.removeRouteDefinitions(model.getRouteDefinitions().stream()
                    .filter(r -> !r.getId().endsWith("-after-edit")).toList());
            var roles = List.of("dev", "architect");
            context.addRoutes(new RouteBuilder() {
                public void configure() {
                    for (String role : roles) {
                        from("direct:" + role + "-verify")
                                .setProperty("act." + role + "-validation-step.outcome", constant(validation))
                                .setProperty("act." + role + "-validation-step.interrupted", constant(interrupted));
                        from("direct:" + role + "-package").setProperty("published", constant(true));
                    }
                }
            });
            context.start();
            try (var producer = context.createProducerTemplate()) {
                for (String role : roles) {
                    var result = producer.request("direct:" + role + "-after-edit", e -> {
                        String act = role.equals("dev") ? "act.dev-delivery-step" : "act.architect-implementation-step";
                        e.setProperty(act + ".outcome", edit);
                        e.setProperty(act + ".interrupted", stopped);
                        e.setProperty("act." + role + "-validation-step.outcome", "SUCCEEDED");
                    });
                    assertFalse(result.isFailed(), () -> String.valueOf(result.getException()));
                    assertEquals(publish, result.getProperty("published", false, Boolean.class), role);
                }
            }
        }
    }

    @ParameterizedTest
    @CsvSource({"SUCCEEDED,false,true", "SUCCEEDED,true,false", "BLOCKED,false,false",
            "NOOP,false,false", "PARTIAL,false,false", "FAILED,false,false"})
    void productVisitRequiresAnAvailableTarget(String outcome, boolean interrupted, boolean visit)
            throws Exception {
        try (var context = new DefaultCamelContext()) {
            context.addRoutes(new ProductOwnerRoutine());
            var model = context.getCamelContextExtension().getContextPlugin(Model.class);
            model.removeRouteDefinitions(model.getRouteDefinitions().stream()
                    .filter(r -> !"po-focus-experience".equals(r.getId())).toList());
            replaceStep(model, "po-focus-experience", "direct:locate");
            context.addRoutes(new RouteBuilder() {
                public void configure() {
                    from("direct:locate").setProperty("act.po-walkthrough-target.outcome", constant(outcome))
                            .setProperty("act.po-walkthrough-target.interrupted", constant(interrupted));
                    from("direct:po-use-product").setBody(constant(true));
                }
            });
            context.start();
            try (var producer = context.createProducerTemplate()) {
                assertEquals(visit, producer.requestBody("direct:po-focus-experience", false));
            }
        }
    }

    @ParameterizedTest
    @CsvSource({"SUCCEEDED,true,guide,guide", "SUCCEEDED,false,ticket,triage", "SUCCEEDED,true,report,share",
            "PARTIAL,true,report,share", "BLOCKED,true,ticket,triage", "SUCCEEDED,true,none,stop",
            "PARTIAL,false,skip,stop", "BLOCKED,false,skip,stop", "NOOP,false,skip,stop"})
    void walkthroughHandoffsFollowTheRecordedOutcome(
            String outcome, boolean progress, String choice, String followup) throws Exception {
        try (var context = new DefaultCamelContext()) {
            context.addRoutes(new ProductOwnerRoutine());
            var model = context.getCamelContextExtension().getContextPlugin(Model.class);
            model.removeRouteDefinitions(model.getRouteDefinitions().stream()
                    .filter(r -> !List.of("po-use-product", "po-after-walkthrough").contains(r.getId())).toList());
            replaceStep(model, "po-use-product", "direct:use");
            replaceStep(model, "po-after-walkthrough", "direct:choose");
            var decision = new DecisionResult("po-visit-next", choice, 0.8, "Current walkthrough result");
            context.addRoutes(new RouteBuilder() {
                public void configure() {
                    from("direct:use").setProperty("act.po-experience.outcome", constant(outcome))
                            .setProperty("act.po-experience.durableProgress", constant(progress));
                    from("direct:choose").setProperty("decision.po-visit-next.result", constant(choice))
                            .setBody(constant(decision));
                    from("direct:po-focus-triage-ticket").setProperty("handoff", header(TackHeaders.DECISION))
                            .setProperty("followup", constant("triage"));
                    from("direct:po-documentation-entry").setProperty("followup", constant("guide"));
                    from("direct:po-product-awareness").setProperty("followup", constant("share"));
                }
            });
            context.start();
            try (var producer = context.createProducerTemplate()) {
                var result = producer.request("direct:po-use-product", e -> e.getMessage().setBody("stop"));
                assertFalse(result.isFailed());
                assertEquals(!choice.equals("skip"), result.getProperty("decision.po-visit-next.result") != null);
                assertEquals(choice.equals("ticket"), decision.equals(result.getProperty("handoff")));
                assertEquals(followup, result.getProperty("followup", "stop", String.class));
            }
        }
    }

    @ParameterizedTest
    @CsvSource({"SUCCEEDED,1,true", "PARTIAL,1,true", "BLOCKED,1,false", "NOOP,1,false",
            "interrupted,1,false", "budget SUCCEEDED,2,true", "budget PARTIAL,2,true",
            "budget BLOCKED,2,false", "budget budget,2,false", "budget interrupted,2,false"})
    void assessmentRecoversOnceAndReviewsOnlyUninterruptedResults(
            String attempts, int expectedCount, boolean review) throws Exception {
        try (var context = new DefaultCamelContext()) {
            context.addRoutes(new QualityEngineerRoutine(new AgentRunStore()));
            var model = context.getCamelContextExtension().getContextPlugin(Model.class);
            model.removeRouteDefinitions(model.getRouteDefinitions().stream()
                    .filter(r -> !List.of("qa-test-behavior", "qa-execution-pass").contains(r.getId())).toList());
            replaceStep(model, "qa-execution-pass", "direct:test");
            var results = new java.util.ArrayDeque<>(List.of(attempts.split(" ")));
            var prompts = new java.util.ArrayList<String>();
            context.addRoutes(new RouteBuilder() {
                public void configure() {
                    from("direct:test").process(e -> {
                        prompts.add(e.getMessage().getHeader(TackHeaders.PROMPT, String.class));
                        String result = results.remove();
                        boolean exhausted = result.equals("budget");
                        boolean interrupted = exhausted || result.equals("interrupted");
                        String step = "act.qa-test-engineering-step.";
                        e.setProperty(step + "budgetExhausted", exhausted);
                        e.setProperty(step + "interrupted", interrupted);
                        e.setProperty(step + "outcome", interrupted ? "PARTIAL" : result);
                    });
                    from("direct:qa-focus-test-review").setBody(constant(true));
                }
            });
            context.start();
            try (var producer = context.createProducerTemplate()) {
                assertEquals(review, producer.requestBody("direct:qa-test-behavior", false));
                assertEquals(expectedCount, prompts.size());
                assertEquals(expectedCount, prompts.stream().distinct().count());
            }
        }
    }
}
