package us.nusun.tack.framework.run;

import org.apache.camel.Exchange;
import org.apache.camel.ProducerTemplate;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.impl.DefaultCamelContext;
import org.apache.camel.support.DefaultExchange;
import org.junit.jupiter.api.Test;
import us.nusun.tack.framework.routine.RoutineCatalog;
import us.nusun.tack.framework.tests.support.FrameworkFixtures;
import us.nusun.tack.framework.tests.support.StubKafkaComponent;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static us.nusun.tack.framework.tests.support.AgentRunRouteTestSupport.SCHEDULED_TOPIC;
import static us.nusun.tack.framework.tests.support.AgentRunRouteTestSupport.context;
import static us.nusun.tack.framework.tests.support.AgentRunRouteTestSupport.events;
import static us.nusun.tack.framework.tests.support.AgentRunRouteTestSupport.routine;
import static us.nusun.tack.framework.tests.support.AgentRunRouteTestSupport.scheduledEvent;
import static us.nusun.tack.framework.tests.support.AgentRunRouteTestSupport.waitForEvent;

class AgentRunIsolationRouteTest {
    @Test
    void publicationRetriesSameIdAndWithdrawsOnlyTheFailedBatchMember() throws Exception {
        var projections = FrameworkFixtures.projectionStore();
        var manager = FrameworkFixtures.projectionManager(projections);
        var runs = new AgentRunStore();
        var attempts = new AtomicInteger();
        var kafka = new StubKafkaComponent((topic, exchange) -> {
            if (attempts.incrementAndGet() <= 3) throw new IllegalStateException("ack lost");
        });
        var routines = new RoutineCatalog(List.of(routine("test/child", "direct:test-child")));
        FrameworkFixtures.set(manager, "routines", routines);
        var mission = new Mission("test", "Build", List.of(), "active", Instant.now());
        var first = new AgentRunRequest(FrameworkFixtures.PERSONA_A, "test/child", Map.of());
        var second = new AgentRunRequest(FrameworkFixtures.PERSONA_B, "test/child", Map.of());
        try (var context = context(manager, routines, runs, kafka, "scheduling")) {
            context.start();
            var producer = context.createProducerTemplate();
            var results = requestStaff(context, producer, mission, List.of(first, second));
            assertEquals(List.of("failed", "accepted"), results.stream().map(AgentRunHandle::status).toList());
            assertEquals(4, attempts.get());
            var failed = scheduledEvent(kafka, 0);
            assertEquals(failed, scheduledEvent(kafka, 1));
            assertEquals(scheduledEvent(kafka, 2), scheduledEvent(kafka, 3));
            assertEquals(results.getLast().agentRunId(), scheduledEvent(kafka, 2).agentRunId());
            assertFalse(runs.startIfEligible(failed), "late delivery after withdrawal");
            assertEquals(1, runs.activeRunCount(mission.id()));
            assertEquals("failed", projections.get(failed.agentRunId()).status());
            assertEquals(List.of("AGENT_RUN_ACCEPTED", "AGENT_RUN_FAILED"), events(projections.get(failed.agentRunId())));
            var replacement = producer.request("direct:start-agent-runs", e -> {
                e.setProperty("mission", mission);
                e.setProperty(AgentRunAdmissionService.CAPACITY_MAXIMUM_PROPERTY, 2);
                e.setProperty(AgentRunAdmissionService.ONE_RUN_PER_PERSONA_PROPERTY, true);
                e.getMessage().setBody(List.of(first, second));
            });
            assertNull(replacement.getException());
            var handles = replacement.getMessage().getBody(List.class);
            assertEquals(1, handles.size());
            var newRun = (AgentRunHandle) handles.getFirst();
            assertEquals(first.personaId(), newRun.personaId());
            assertNotEquals(failed.agentRunId(), newRun.agentRunId());
            assertEquals(2, runs.activeRunCount(mission.id()));
        }
    }

    @Test
    void ambiguousPublishAfterStartDoesNotFailOrRestartTheRun() throws Exception {
        var projections = FrameworkFixtures.projectionStore();
        var manager = FrameworkFixtures.projectionManager(projections);
        var runs = new AgentRunStore();
        var starts = new AtomicInteger();
        var kafka = new StubKafkaComponent((topic, exchange) -> {
            var event = exchange.getProperty("scheduledRun", AgentRunScheduled.class);
            if (runs.startIfEligible(event)) {
                starts.incrementAndGet();
                exchange.setProperty("agentRun", runs.requireRun(event));
                manager.record(exchange, "AGENT_RUN_STARTED");
            }
            throw new IllegalStateException("late ack failure");
        });
        var routines = new RoutineCatalog(List.of(routine("test/child", "direct:test-child")));
        FrameworkFixtures.set(manager, "routines", routines);
        var mission = new Mission("test", "Build", List.of(), "active", Instant.now());
        var request = new AgentRunRequest(FrameworkFixtures.PERSONA_A, "test/child", Map.of());
        try (var context = context(manager, routines, runs, kafka, "scheduling")) {
            context.start();
            var producer = context.createProducerTemplate();
            var handle = requestStaff(context, producer, mission, List.of(request)).getFirst();
            assertEquals(1, starts.get());
            assertEquals(2, kafka.sentTopics().size());
            assertEquals("running", handle.status());
            assertEquals("running", runs.getRun(handle.agentRunId()).status());
            assertEquals("running", projections.get(handle.agentRunId()).status());
            assertFalse(runs.startIfEligible(scheduledEvent(kafka, 0)));
            assertTrue(requestStaff(context, producer, mission, List.of(request)).isEmpty());
        }
    }

    @Test
    void startAgentRunReturnsHandleImmediatelyAndChildCompletesLater() throws Exception {
        ProjectionStore store = FrameworkFixtures.projectionStore();
        AgentRunProjectionManager manager = FrameworkFixtures.projectionManager(store);
        AgentRunStore agentRuns = new AgentRunStore();
        StubKafkaComponent kafka = new StubKafkaComponent();
        RoutineCatalog routines = new RoutineCatalog(List.of(routine("test/parent", "direct:test-parent"), routine("test/child", "direct:slow-child")));
        FrameworkFixtures.set(manager, "routines", routines);
        CountDownLatch childStarted = new CountDownLatch(1);
        CountDownLatch childRelease = new CountDownLatch(1);

        try (DefaultCamelContext context = context(manager, routines, agentRuns, kafka, "agent-run-isolation-test")) {
            context.addRoutes(new RouteBuilder() {
                @Override
                public void configure() {
                    from("direct:slow-child")
                            .process(exchange -> childStarted.countDown())
                            .process(exchange -> childRelease.await(2, TimeUnit.SECONDS));
                }
            });
            context.start();
            ProducerTemplate template = context.createProducerTemplate();
            AgentRun parent = parentRun();
            var items = new java.util.ArrayList<>(java.util.Arrays.asList(7, null, "note"));
            var input = Map.of("repo", "parking", "nested", Map.of("items", items));
            Exchange exchange = preparedExchange(context, parent, Map.of(
                    "personaId", FrameworkFixtures.PERSONA_A, "routineId", "test/child", "input", input));

            long started = System.nanoTime();
            Exchange result = template.send("direct:start-agent-run", exchange);
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);

            AgentRunHandle handle = result.getIn().getBody(AgentRunHandle.class);
            assertTrue(elapsedMs < 300, "start-agent-run should not wait for child routine completion");
            assertNotNull(handle);
            assertEquals("accepted", handle.status());
            assertEquals("mission-1", handle.missionId());
            assertEquals(parent.id(), handle.parentAgentRunId());
            assertEquals(FrameworkFixtures.PERSONA_A, handle.personaId());
            assertEquals("test/child", handle.routineId());
            assertNotEquals(parent.id(), handle.agentRunId());
            assertParentStateRestored(result, parent);

            assertEquals(1, agentRuns.missions().size());
            assertEquals(1, agentRuns.runs().size());
            assertEquals(List.of(SCHEDULED_TOPIC), kafka.sentTopics());
            AgentRunScheduled scheduled = scheduledEvent(kafka, 0);
            assertEquals(handle.missionId(), scheduled.missionId());
            assertEquals(handle.agentRunId(), scheduled.agentRunId());
            assertFalse(childStarted.await(100, TimeUnit.MILLISECONDS), "child routine should not start before scheduled event consumption");
            assertEquals(List.of("AGENT_RUN_ACCEPTED"), events(store.get(handle.agentRunId())));
            items.set(0, 99);
            assertEquals(Map.of("repo", "parking", "nested", Map.of("items", java.util.Arrays.asList(7, null, "note"))),
                    store.get(handle.agentRunId()).input());

            template.sendBody("direct:handle-agent-run-scheduled", scheduled);
            assertTrue(childStarted.await(2, TimeUnit.SECONDS));
            AgentRunProjection startedProjection = store.get(handle.agentRunId());
            assertNotNull(startedProjection);
            assertEquals(List.of("AGENT_RUN_ACCEPTED", "AGENT_RUN_STARTED"), events(startedProjection));

            childRelease.countDown();
            assertTrue(waitForEvent(store, handle.agentRunId(), "AGENT_RUN_COMPLETED"));
            AgentRunProjection completed = store.get(handle.agentRunId());
            assertEquals(parent.id(), completed.parentAgentRunId());
            assertEquals(List.of("AGENT_RUN_ACCEPTED", "AGENT_RUN_STARTED", "AGENT_RUN_COMPLETED"), events(completed));
        }
    }

    @Test
    void parentRoutineDoesNotWaitForScheduledChildCompletion() throws Exception {
        ProjectionStore store = FrameworkFixtures.projectionStore();
        AgentRunProjectionManager manager = FrameworkFixtures.projectionManager(store);
        AgentRunStore agentRuns = new AgentRunStore();
        StubKafkaComponent kafka = new StubKafkaComponent();
        RoutineCatalog routines = new RoutineCatalog(List.of(routine("test/parent", "direct:parent-schedules-child"), routine("test/child", "direct:blocked-child")));
        FrameworkFixtures.set(manager, "routines", routines);
        CountDownLatch childStarted = new CountDownLatch(1);
        CountDownLatch childRelease = new CountDownLatch(1);

        try (DefaultCamelContext context = context(manager, routines, agentRuns, kafka, "agent-run-isolation-test")) {
            context.addRoutes(new RouteBuilder() {
                @Override
                public void configure() {
                    from("direct:parent-schedules-child")
                            .setBody(constant(new AgentRunRequest(FrameworkFixtures.PERSONA_A, "test/child", Map.of())))
                            .to("direct:start-agent-run")
                            .setProperty("parentContinuedAfterScheduling", constant(true));

                    from("direct:blocked-child")
                            .process(exchange -> childStarted.countDown())
                            .process(exchange -> childRelease.await(2, TimeUnit.SECONDS));
                }
            });
            context.start();
            ProducerTemplate template = context.createProducerTemplate();
            AgentRun parent = parentRun();
            Exchange exchange = preparedExchange(context, parent, null);

            long started = System.nanoTime();
            template.send("direct:parent-schedules-child", exchange);
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);

            assertTrue(elapsedMs < 300, "parent route should continue after scheduling child");
            assertEquals(true, exchange.getProperty("parentContinuedAfterScheduling"));
            assertParentStateRestored(exchange, parent);
            assertEquals(List.of(SCHEDULED_TOPIC), kafka.sentTopics());
            String childRunId = store.all().stream()
                    .filter(projection -> parent.id().equals(projection.parentAgentRunId()))
                    .findFirst()
                    .orElseThrow()
                    .agentRunId();
            template.sendBody("direct:handle-agent-run-scheduled", scheduledEvent(kafka, 0));
            assertTrue(childStarted.await(2, TimeUnit.SECONDS));
            childRelease.countDown();
            assertTrue(waitForEvent(store, childRunId, "AGENT_RUN_COMPLETED"));
        }
    }

    @Test
    void childFailureLaterUpdatesOnlyChildProjection() throws Exception {
        ProjectionStore store = FrameworkFixtures.projectionStore();
        AgentRunProjectionManager manager = FrameworkFixtures.projectionManager(store);
        AgentRunStore agentRuns = new AgentRunStore();
        StubKafkaComponent kafka = new StubKafkaComponent();
        RoutineCatalog routines = new RoutineCatalog(List.of(routine("test/parent", "direct:test-parent"), routine("test/failing-child", "direct:failing-child")));
        FrameworkFixtures.set(manager, "routines", routines);

        try (DefaultCamelContext context = context(manager, routines, agentRuns, kafka, "agent-run-isolation-test")) {
            context.addRoutes(new RouteBuilder() {
                @Override
                public void configure() {
                    errorHandler(noErrorHandler());
                    from("direct:failing-child").throwException(new IllegalStateException("child failed later"));
                }
            });
            context.start();
            AgentRun parent = parentRun();
            Exchange exchange = preparedExchange(context, parent, new AgentRunRequest(FrameworkFixtures.PERSONA_A, "test/failing-child", Map.of()));

            context.createProducerTemplate().send("direct:start-agent-run", exchange);
            AgentRunHandle handle = exchange.getIn().getBody(AgentRunHandle.class);

            assertParentStateRestored(exchange, parent);
            context.createProducerTemplate().sendBody("direct:handle-agent-run-scheduled", scheduledEvent(kafka, 0));
            assertTrue(waitForEvent(store, handle.agentRunId(), "AGENT_RUN_FAILED"));
            assertFalse(events(store.get(handle.agentRunId())).contains("AGENT_RUN_COMPLETED"));
            assertEquals("running", parent.status());
        }
    }


    @Test
    void startAgentRunsBatchCommitsAllChildrenBeforePublishingAnyScheduledEvent() throws Exception {
        ProjectionStore store = FrameworkFixtures.projectionStore();
        AgentRunProjectionManager manager = FrameworkFixtures.projectionManager(store);
        AgentRunStore agentRuns = new AgentRunStore();
        AtomicInteger publishesSeen = new AtomicInteger();
        StubKafkaComponent kafka = new StubKafkaComponent((topic, exchange) -> {
            if (SCHEDULED_TOPIC.equals(topic)) {
                publishesSeen.incrementAndGet();
                assertEquals(2, agentRuns.runs().size(), "all child runs should be committed before first schedule publish");
            }
        });
        RoutineCatalog routines = new RoutineCatalog(List.of(
                routine("test/parent", "direct:test-parent"),
                routine("test/child-a", "direct:test-child-a"),
                routine("test/child-b", "direct:test-child-b")));
        FrameworkFixtures.set(manager, "routines", routines);

        try (DefaultCamelContext context = context(manager, routines, agentRuns, kafka, "agent-run-isolation-test")) {
            context.addRoutes(new RouteBuilder() {
                @Override
                public void configure() {
                    from("direct:test-child-a").setBody(constant("ok-a"));
                    from("direct:test-child-b").setBody(constant("ok-b"));
                }
            });
            context.start();
            AgentRun parent = parentRun();
            Exchange exchange = preparedExchange(context, parent, List.of(
                    new AgentRunRequest(FrameworkFixtures.PERSONA_A, "test/child-a", Map.of()),
                    new AgentRunRequest(FrameworkFixtures.PERSONA_A, "test/child-b", Map.of())));

            context.createProducerTemplate().send("direct:start-agent-runs", exchange);

            @SuppressWarnings("unchecked")
            List<AgentRunHandle> handles = exchange.getIn().getBody(List.class);
            assertEquals(2, handles.size());
            assertEquals(2, agentRuns.runs().size());
            assertEquals(2, kafka.sentTo(SCHEDULED_TOPIC).size());
            assertEquals(2, publishesSeen.get());
            assertParentStateRestored(exchange, parent);
        }
    }

    @Test
    void startAgentRunsBatchAcceptsEmptyPlanningResultAsNoOp() throws Exception {
        ProjectionStore store = FrameworkFixtures.projectionStore();
        AgentRunProjectionManager manager = FrameworkFixtures.projectionManager(store);
        AgentRunStore agentRuns = new AgentRunStore();
        StubKafkaComponent kafka = new StubKafkaComponent();
        RoutineCatalog routines = new RoutineCatalog(List.of(routine("test/parent", "direct:test-parent")));
        FrameworkFixtures.set(manager, "routines", routines);

        try (DefaultCamelContext context = context(manager, routines, agentRuns, kafka, "agent-run-isolation-test")) {
            context.start();
            AgentRun parent = parentRun();
            Exchange exchange = preparedExchange(context, parent, List.of());

            Exchange result = context.createProducerTemplate().send("direct:start-agent-runs", exchange);

            assertNull(result.getException());
            @SuppressWarnings("unchecked")
            List<AgentRunHandle> handles = result.getIn().getBody(List.class);
            assertEquals(List.of(), handles);
            assertEquals(1, agentRuns.missions().size());
            assertEquals(0, agentRuns.runs().size());
            assertEquals(0, store.all().size());
            assertEquals(List.of(), kafka.sentTopics());
            assertParentStateRestored(exchange, parent);
        }
    }

    @Test
    void schedulingValidationFailureRestoresParentState() throws Exception {
        ProjectionStore store = FrameworkFixtures.projectionStore();
        AgentRunProjectionManager manager = FrameworkFixtures.projectionManager(store);
        AgentRunStore agentRuns = new AgentRunStore();
        StubKafkaComponent kafka = new StubKafkaComponent();
        RoutineCatalog routines = new RoutineCatalog(List.of(routine("test/parent", "direct:test-parent"), routine("test/child", "direct:test-child")));
        FrameworkFixtures.set(manager, "routines", routines);

        try (DefaultCamelContext context = context(manager, routines, agentRuns, kafka, "agent-run-isolation-test")) {
            context.addRoutes(new RouteBuilder() {
                @Override
                public void configure() {
                    from("direct:test-child").setBody(constant("should not run"));
                }
            });
            context.start();
            AgentRun parent = parentRun();
            Exchange exchange = preparedExchange(context, parent, new AgentRunRequest(FrameworkFixtures.PERSONA_A, "test/child", Map.of()));
            exchange.getIn().setBody(Map.of("personaId", "missing", "routineId", "test/child"));

            Exchange result = context.createProducerTemplate().send("direct:start-agent-run", exchange);
            assertNotNull(result.getException());
            assertParentStateRestored(exchange, parent);
            assertEquals(0, agentRuns.missions().size());
            assertEquals(0, agentRuns.runs().size());
            assertEquals(0, store.all().size());
            assertEquals(List.of(), kafka.sentTopics());

            Exchange missingRoutine = preparedExchange(context, parent, new AgentRunRequest(FrameworkFixtures.PERSONA_A, "test/child", Map.of()));
            missingRoutine.getIn().setBody(Map.of("personaId", FrameworkFixtures.PERSONA_A, "routineId", "missing"));
            Exchange missingRoutineResult = context.createProducerTemplate().send("direct:start-agent-run", missingRoutine);
            assertNotNull(missingRoutineResult.getException());
            assertParentStateRestored(missingRoutine, parent);
            assertEquals(0, agentRuns.missions().size());
            assertEquals(0, agentRuns.runs().size());
            assertEquals(0, store.all().size());
            assertEquals(List.of(), kafka.sentTopics());
        }
    }


    @Test
    void startAgentRunEnforcesOptionalCapacityAgainstAuthoritativeMissionState() throws Exception {
        ProjectionStore store = FrameworkFixtures.projectionStore();
        AgentRunProjectionManager manager = FrameworkFixtures.projectionManager(store);
        AgentRunStore agentRuns = new AgentRunStore();
        StubKafkaComponent kafka = new StubKafkaComponent();
        RoutineCatalog routines = new RoutineCatalog(List.of(routine("test/parent", "direct:test-parent"), routine("test/child", "direct:test-child")));
        FrameworkFixtures.set(manager, "routines", routines);
        AgentRun parent = parentRun();
        Mission mission = new Mission("mission-1", "Build", List.of(), "active", Instant.now());
        agentRuns.putMission(mission);
        agentRuns.putRun(parent);

        try (DefaultCamelContext context = context(manager, routines, agentRuns, kafka, "agent-run-isolation-test")) {
            context.addRoutes(new RouteBuilder() {
                @Override
                public void configure() {
                    from("direct:test-child").setBody(constant("ok"));
                }
            });
            context.start();

            Exchange first = preparedExchange(context, parent, new AgentRunRequest(FrameworkFixtures.PERSONA_A, "test/child", Map.of("focus", "first")));
            first.setProperty(AgentRunAdmissionService.CAPACITY_MAXIMUM_PROPERTY, 2);
            context.createProducerTemplate().send("direct:start-agent-run", first);
            AgentRunHandle firstHandle = first.getIn().getBody(AgentRunHandle.class);
            assertEquals(2, agentRuns.activeRunCount("mission-1"));

            Exchange over = preparedExchange(context, parent, new AgentRunRequest(FrameworkFixtures.PERSONA_A, "test/child", Map.of("focus", "second")));
            over.setProperty(AgentRunAdmissionService.CAPACITY_MAXIMUM_PROPERTY, 2);
            Exchange overResult = context.createProducerTemplate().send("direct:start-agent-run", over);
            assertTrue(overResult.isFailed());
            assertTrue(overResult.getException().getMessage().contains("active run capacity exceeded"));
            assertEquals(2, agentRuns.runs().size());

            agentRuns.getRun(firstHandle.agentRunId()).status(AgentRun.STATUS_COMPLETE);
            Exchange afterRelease = preparedExchange(context, parent, new AgentRunRequest(FrameworkFixtures.PERSONA_A, "test/child", Map.of("focus", "after release")));
            afterRelease.setProperty(AgentRunAdmissionService.CAPACITY_MAXIMUM_PROPERTY, 2);
            Exchange accepted = context.createProducerTemplate().send("direct:start-agent-run", afterRelease);
            assertFalse(accepted.isFailed());
            assertEquals(2, agentRuns.activeRunCount("mission-1"));
            assertEquals(3, agentRuns.runs().size());
        }
    }

    @Test
    void failedRoleDeclinesReactivationAndAllowsExactlyOneConcurrentReplacement() throws Exception {
        var manager = FrameworkFixtures.projectionManager(FrameworkFixtures.projectionStore());
        var store = new AgentRunStore();
        var kafka = new StubKafkaComponent();
        var routines = new RoutineCatalog(List.of(routine("test/child", "direct:test-child")));
        FrameworkFixtures.set(manager, "routines", routines);
        var mission = new Mission("test", "Build", List.of(), "active", Instant.now());
        var request = new AgentRunRequest(FrameworkFixtures.PERSONA_A, "test/child", Map.of());
        try (var context = context(manager, routines, store, kafka, "agent-run-isolation-test")) {
            context.start();
            var template = context.createProducerTemplate();
            var failed = requestStaff(context, template, mission, List.of(request)).getFirst().agentRunId();
            store.getRun(failed).status(AgentRun.STATUS_FAILED);
            var declined = template.request("direct:start-agent-run", exchange -> {
                exchange.setProperty("mission", mission);
                exchange.setProperty(AgentRunAdmissionService.ONE_RUN_PER_PERSONA_PROPERTY, true);
                exchange.getMessage().setBody(new AgentRunRequest(request.personaId(), request.routineId(),
                        null, Map.of(), failed));
            });
            assertNull(declined.getException());
            assertEquals("declined", declined.getMessage().getBody(AgentRunHandle.class).status());
            assertEquals(1, kafka.sentTopics().size());
            try (var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
                var start = new java.util.concurrent.CyclicBarrier(2);
                java.util.concurrent.Callable<Integer> replace = () -> {
                    start.await(5, java.util.concurrent.TimeUnit.SECONDS);
                    return requestStaff(context, template, mission, List.of(request)).size();
                };
                var first = pool.submit(replace);
                var second = pool.submit(replace);
                assertEquals(1, first.get() + second.get());
            }
            assertEquals(1, store.activeRunCount(mission.id()));
            assertEquals(2, kafka.sentTopics().size());
        }
    }

    @Test
    void optInStaffingKeepsCompletedRolesAndSeparatesConcurrentMissions() throws Exception {
        ProjectionStore store = FrameworkFixtures.projectionStore();
        AgentRunProjectionManager manager = FrameworkFixtures.projectionManager(store);
        AgentRunStore agentRuns = new AgentRunStore();
        StubKafkaComponent kafka = new StubKafkaComponent();
        RoutineCatalog routines = new RoutineCatalog(List.of(routine("test/child", "direct:test-child")));
        FrameworkFixtures.set(manager, "routines", routines);
        AgentRunRequest request = new AgentRunRequest(FrameworkFixtures.PERSONA_A, "test/child", Map.of());
        Mission first = new Mission("mission-1", "Build first", List.of(), "active", Instant.now());
        Mission second = new Mission("mission-2", "Build second", List.of(), "active", Instant.now());

        try (DefaultCamelContext context = context(manager, routines, agentRuns, kafka, "agent-run-isolation-test")) {
            context.start();
            ProducerTemplate template = context.createProducerTemplate();

            List<AgentRunHandle> firstRuns = requestStaff(context, template, first, List.of(request, request));
            assertEquals(1, firstRuns.size());
            assertEquals(List.of(), requestStaff(context, template, first, List.of(request)));

            List<AgentRunHandle> secondRuns = requestStaff(context, template, second, List.of(request));
            assertEquals(1, secondRuns.size());
            assertNotEquals(firstRuns.getFirst().agentRunId(), secondRuns.getFirst().agentRunId());
            assertEquals(first.id(), firstRuns.getFirst().missionId());
            assertEquals(second.id(), secondRuns.getFirst().missionId());

            agentRuns.getRun(firstRuns.getFirst().agentRunId()).status(AgentRun.STATUS_COMPLETE);
            assertEquals(List.of(), requestStaff(context, template, first, List.of(request)));
            assertEquals(AgentRun.STATUS_ACCEPTED, agentRuns.getRun(secondRuns.getFirst().agentRunId()).status());
            var completed = firstRuns.getFirst().agentRunId();
            var reactivate = new AgentRunRequest(FrameworkFixtures.PERSONA_A, "test/child", null, Map.of(), completed);
            assertEquals(List.of(), requestStaff(context, template, second, List.of(reactivate)));

            var replacement = requestStaff(context, template, first, List.of(reactivate, reactivate));
            assertEquals(1, replacement.size());
            assertEquals(List.of(), requestStaff(context, template, first, List.of(reactivate)));
            agentRuns.getRun(replacement.getFirst().agentRunId()).status(AgentRun.STATUS_COMPLETE);
            assertEquals(List.of(), requestStaff(context, template, first, List.of(reactivate)));
            assertEquals(List.of(SCHEDULED_TOPIC, SCHEDULED_TOPIC, SCHEDULED_TOPIC), kafka.sentTopics());
        }
    }

    @SuppressWarnings("unchecked")
    private static List<AgentRunHandle> requestStaff(DefaultCamelContext context, ProducerTemplate template,
                                                    Mission mission, List<AgentRunRequest> requests) {
        Exchange exchange = new DefaultExchange(context);
        exchange.setProperty("mission", mission);
        exchange.setProperty(AgentRunAdmissionService.ONE_RUN_PER_PERSONA_PROPERTY, true);
        exchange.getMessage().setBody(requests);
        var result = template.send("direct:start-agent-runs", exchange);
        assertNull(result.getException());
        return result.getMessage().getBody(List.class);
    }

    private static Exchange preparedExchange(DefaultCamelContext context, AgentRun parent, Object request) {
        Exchange exchange = new DefaultExchange(context);
        Mission mission = new Mission("mission-1", "Build", List.of(), "active", Instant.now());
        exchange.setProperty("mission", mission);
        exchange.setProperty("agentRun", parent);
        exchange.setProperty("projectionTimeline", new Object());
        if (request != null) {
            exchange.getIn().setBody(request);
        }
        return exchange;
    }

    private static AgentRun parentRun() {
        return new AgentRun("run-parent", "mission-1", null,
                new AgentRunRequest(FrameworkFixtures.PERSONA_A, "test/parent", Map.of()));
    }

    private static void assertParentStateRestored(Exchange exchange, AgentRun parent) {
        assertSame(parent, exchange.getProperty("agentRun"));
        assertEquals("mission-1", exchange.getProperty("mission", Mission.class).id());
    }

}
