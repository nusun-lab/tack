package us.nusun.tack.framework.sandbox;

import io.grpc.Context;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.Server;
import io.grpc.ServerBuilder;
import io.grpc.Status;
import io.grpc.stub.ServerCallStreamObserver;
import io.grpc.stub.StreamObserver;
import io.smallrye.common.vertx.VertxContext;
import io.vertx.core.Vertx;
import org.apache.camel.Exchange;
import org.apache.camel.impl.DefaultCamelContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import us.nusun.tack.framework.persona.PersonaCatalog;
import us.nusun.tack.framework.routine.RoutineCatalog;
import us.nusun.tack.framework.run.AgentRunRequest;
import us.nusun.tack.framework.run.Mission;
import us.nusun.tack.framework.run.MissionRequest;
import us.nusun.tack.framework.persona.Persona;
import us.nusun.tack.framework.sandbox.grpc.api.AttachSandboxProviderRequest;
import us.nusun.tack.framework.sandbox.grpc.api.AttachSandboxProviderResponse;
import us.nusun.tack.framework.sandbox.grpc.api.CreateProviderRequest;
import us.nusun.tack.framework.sandbox.grpc.api.CreateSandboxRequest;
import us.nusun.tack.framework.sandbox.grpc.api.ExecSandboxEvent;
import us.nusun.tack.framework.sandbox.grpc.api.ExecSandboxExit;
import us.nusun.tack.framework.sandbox.grpc.api.ExecSandboxRequest;
import us.nusun.tack.framework.sandbox.grpc.api.GetProviderProfileRequest;
import us.nusun.tack.framework.sandbox.grpc.api.GetProviderRequest;
import us.nusun.tack.framework.sandbox.grpc.api.GetSandboxPolicyStatusRequest;
import us.nusun.tack.framework.sandbox.grpc.api.GetSandboxPolicyStatusResponse;
import us.nusun.tack.framework.sandbox.grpc.api.GetSandboxRequest;
import us.nusun.tack.framework.sandbox.grpc.policy.NetworkEndpoint;
import us.nusun.tack.framework.sandbox.grpc.data.ObjectMeta;
import us.nusun.tack.framework.sandbox.grpc.api.OpenShellGrpc;
import us.nusun.tack.framework.sandbox.grpc.api.PolicyStatus;
import us.nusun.tack.framework.sandbox.grpc.data.Provider;
import us.nusun.tack.framework.sandbox.grpc.api.ProviderProfile;
import us.nusun.tack.framework.sandbox.grpc.api.ProviderProfileResponse;
import us.nusun.tack.framework.sandbox.grpc.api.ProviderResponse;
import us.nusun.tack.framework.sandbox.grpc.api.Sandbox;
import us.nusun.tack.framework.sandbox.grpc.api.SandboxCondition;
import us.nusun.tack.framework.sandbox.grpc.api.SandboxPhase;
import us.nusun.tack.framework.sandbox.grpc.api.SandboxPolicyRevision;
import us.nusun.tack.framework.sandbox.grpc.api.SandboxResponse;
import us.nusun.tack.framework.sandbox.grpc.api.SandboxStatus;
import us.nusun.tack.framework.sandbox.grpc.api.SandboxStreamEvent;
import us.nusun.tack.framework.sandbox.grpc.api.UpdateConfigRequest;
import us.nusun.tack.framework.sandbox.grpc.api.UpdateConfigResponse;
import us.nusun.tack.framework.sandbox.grpc.api.UpdateProviderRequest;
import us.nusun.tack.framework.sandbox.grpc.api.WatchSandboxRequest;
import us.nusun.tack.framework.run.AgentRunStore;
import us.nusun.tack.framework.tests.support.AgentRunRouteTestSupport;
import us.nusun.tack.framework.tests.support.FrameworkFixtures;
import us.nusun.tack.framework.tests.support.StubKafkaComponent;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static us.nusun.tack.framework.tests.support.AgentRunRouteTestSupport.SCHEDULED_TOPIC;

class SandboxAdmissionTest {
    @Test
    void dispatchesLargeUtf8HeredocOnceWithPipefailAndNoStdinLeakage() throws Exception {
        Gateway gateway = new Gateway();
        gateway.sandbox = Sandbox.newBuilder().setMetadata(ObjectMeta.newBuilder().setId("s-1").setName("sandbox"))
                .setStatus(SandboxStatus.newBuilder().setPhase(SandboxPhase.SANDBOX_PHASE_READY)).build();
        try (var fixture = new Fixture(gateway, 10)) {
            var script = "cat >/dev/null\ncount=$(wc -c <<'EOF'\n" + "雪".repeat(12000)
                    + "\nEOF\n)\ntest \"$count\" -eq 36001 || exit 1\n(exit 7) | tail -n 1";
            assertEquals(7, fixture.openshell.exec("sandbox", script, "/sandbox").exitCode());
            assertEquals(1, gateway.commands.get());
        }
    }

    @Test
    void retriesWorkspaceLookupBeforeDispatchButNeverRetriesAnAmbiguousExecution() throws Exception {
        Gateway gateway = new Gateway();
        gateway.sandbox = Sandbox.newBuilder().setMetadata(ObjectMeta.newBuilder().setId("s-1").setName("sandbox"))
                .setStatus(SandboxStatus.newBuilder().setPhase(SandboxPhase.SANDBOX_PHASE_READY)).build();
        try (var fixture = new Fixture(gateway, 10)) {
            gateway.lookupLocks.set(1);
            var result = fixture.openshell.exec("sandbox", "(exit 7) | tail -n 1", "/sandbox");
            assertEquals(7, result.exitCode());
            assertEquals(2, gateway.lookups.get());
            assertEquals(1, gateway.commands.get());
            assertEquals(0, fixture.openshell.exec("sandbox", "true | tail -n 1", "/sandbox").exitCode());

            gateway.lookupLocks.set(3);
            var failure = assertThrows(IllegalStateException.class,
                    () -> fixture.openshell.exec("sandbox", "true", "/sandbox"));
            assertTrue(failure.getMessage().contains("database is locked"));
            assertEquals(6, gateway.lookups.get());
            assertEquals(2, gateway.commands.get());

            gateway.failDispatchedExecution = true;
            assertThrows(IllegalStateException.class, () -> fixture.openshell.exec("sandbox", "true", "/sandbox"));
            assertEquals(3, gateway.commands.get());
        }
    }

    @ParameterizedTest
    @EnumSource(value = Status.Code.class, names = {"UNAVAILABLE", "DEADLINE_EXCEEDED"})
    void transientGatewayOutageRetriesTheReadBeforeAdmittingTheChildRun(Status.Code failureCode) throws Exception {
        Gateway gateway = new Gateway();
        gateway.lookupFailureCode = failureCode;
        try (var fixture = new Fixture(gateway, 10)) {
            gateway.unavailableLookups.set(12);
            var failed = fixture.admit(false).getException();
            var unavailable = assertInstanceOf(SandboxAdmissionDeferredException.class, failed);
            assertTrue(unavailable.getMessage().contains(failureCode.name())
                    || unavailable.getMessage().contains("DEADLINE_EXCEEDED"));
            assertTrue(fixture.kafka.sentTopics().isEmpty());
            assertTrue(fixture.store.runs().isEmpty());
            assertEquals(0, gateway.creates.get());

            int previousLookups = gateway.lookups.get();
            gateway.unavailableLookups.set(1);
            assertNull(fixture.admit(false).getException());
            assertEquals(previousLookups + 2, gateway.lookupsAtCreation.get());
            assertEquals(1, gateway.creates.get());
            assertEquals(List.of(SCHEDULED_TOPIC), fixture.kafka.sentTopics());
        }
    }

    @Test
    void resumesPolicyObservationWithoutWritingAnotherRevisionOrSchedulingTwice() throws Exception {
        Gateway gateway = new Gateway();
        gateway.policyReadTimeouts.set(1);
        try (var fixture = new Fixture(gateway, 10)) {
            var failure = assertInstanceOf(SandboxAdmissionDeferredException.class, fixture.admit(false).getException());
            assertTrue(failure.getMessage().contains("DEADLINE_EXCEEDED"));
            assertEquals(1, gateway.policyWrites.get());
            assertEquals(1, gateway.creates.get());
            assertTrue(fixture.store.runs().isEmpty());
            assertTrue(fixture.kafka.sentTopics().isEmpty());

            assertNull(fixture.admit(false).getException());
            assertEquals(1, gateway.policyWrites.get());
            assertEquals(1, gateway.creates.get());
            assertEquals(List.of(SCHEDULED_TOPIC), fixture.kafka.sentTopics());
        }
    }

    @Test
    void readinessCancelsOnlyTheWatchOnADuplicatedVertxWorker() throws Exception {
        Gateway gateway = new Gateway();
        gateway.keepReadyWatchOpen = true;
        try (var fixture = new Fixture(gateway, 10)) {
            Vertx vertx = Vertx.vertx();
            try {
                var worker = VertxContext.getOrCreateDuplicatedContext(vertx);
                worker.executeBlocking(() -> {
                    assertTrue(io.vertx.core.Context.isOnWorkerThread());
                    assertTrue(VertxContext.isOnDuplicatedContext());
                    assertSame(Context.ROOT, Context.current());
                    Sandbox sandbox = fixture.openshell.createSandbox("tack-watch-test", List.of(), Map.of());
                    assertSame(Context.ROOT, Context.current());
                    Sandbox ready = fixture.openshell.awaitProvisionedReady(sandbox);
                    assertEquals(SandboxPhase.SANDBOX_PHASE_READY, ready.getStatus().getPhase());
                    Context afterWatch = Context.current();

                    fixture.openshell.authorizeDeveloperPackages(ready.getMetadata().getName());

                    assertSame(Context.ROOT, afterWatch);
                    assertFalse(afterWatch.isCancelled());
                    assertSame(afterWatch, Context.current());
                    return null;
                }).toCompletionStage().toCompletableFuture().get(15, TimeUnit.SECONDS);
                assertTrue(gateway.watchCancelled.await(2, TimeUnit.SECONDS));
                assertTrue(gateway.rules.contains("tack-developer-packages"));
            } finally {
                vertx.close().toCompletionStage().toCompletableFuture().get(5, TimeUnit.SECONDS);
            }
        }
    }

    @Test
    void preparingASandboxDoesNotBlockAdmissionForAnotherMission() throws Exception {
        Gateway gateway = new Gateway();
        gateway.gatePreparation = true;
        try (var fixture = new Fixture(gateway, 10);
             var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var pending = executor.submit(() -> fixture.admit(true));
            gateway.readiness.awaitEntry();
            var duplicate = executor.submit(() -> fixture.admit(true));
            try {
                var other = executor.submit(() -> fixture.camel.createProducerTemplate().request("direct:start-mission", exchange -> {
                    exchange.getIn().setHeader("requestId", "other");
                    exchange.getIn().setBody(new MissionRequest("Observe", List.of(
                            new AgentRunRequest("observer", FrameworkFixtures.ROUTINE_A, Map.of()))));
                }));
                assertNull(other.get(2, TimeUnit.SECONDS).getException());
                assertEquals(1, fixture.store.activeRunCount("other"));
                assertTrue(fixture.store.runsByMission(fixture.mission.id()).isEmpty());
                assertFalse(pending.isDone());
                assertFalse(duplicate.isDone());
            } finally {
                gateway.readiness.release();
                gateway.packages.release();
                gateway.git.release();
                gateway.maven.release();
            }
            assertNull(pending.get(5, TimeUnit.SECONDS).getException());
            assertInstanceOf(IllegalArgumentException.class, duplicate.get(5, TimeUnit.SECONDS).getException());
            assertEquals(1, fixture.store.activeRunCount(fixture.mission.id()));
            assertEquals(2, fixture.kafka.sentTopics().size());
        }
    }

    @Test
    void initialAndLaterAdmissionsWaitForReadinessPolicyAndGitAcrossTransientStatusLocks() throws Exception {
        for (boolean initial : List.of(true, false)) {
            Gateway gateway = new Gateway();
            gateway.gatePreparation = true;
            gateway.policyStatusLocks.set(1);
            try (var fixture = new Fixture(gateway, 10);
                 var executor = Executors.newVirtualThreadPerTaskExecutor()) {
                var request = executor.submit(() -> fixture.admit(initial));
                try {
                    gateway.readiness.awaitEntry();
                    assertTrue(fixture.kafka.sentTopics().isEmpty());
                    assertFalse(request.isDone());
                    gateway.readiness.release();

                    gateway.packages.awaitEntry();
                    assertTrue(fixture.kafka.sentTopics().isEmpty());
                    assertFalse(request.isDone());
                    gateway.packages.release();

                    gateway.git.awaitEntry();
                    assertTrue(fixture.kafka.sentTopics().isEmpty());
                    assertFalse(request.isDone());
                    gateway.git.release();

                    gateway.maven.awaitEntry();
                    assertTrue(fixture.kafka.sentTopics().isEmpty());
                    assertFalse(request.isDone());
                } finally {
                    gateway.readiness.release();
                    gateway.packages.release();
                    gateway.git.release();
                    gateway.maven.release();
                }
                assertNull(request.get(5, TimeUnit.SECONDS).getException());
                assertEquals(List.of(SCHEDULED_TOPIC), fixture.kafka.sentTopics());
            }
        }
    }

    @Test
    void confirmedStorageFailureDefersAdmissionBeforeProviderPublication() throws Exception {
        for (boolean existing : List.of(false, true)) {
            Gateway gateway = new Gateway();
            if (existing) {
                gateway.provider = Provider.getDefaultInstance();
            }
            try (var fixture = new Fixture(gateway, 10)) {
                gateway.providerFailure = Status.UNAVAILABLE.withDescription(
                        "credential storage failed before provider publication");
                assertInstanceOf(SandboxAdmissionDeferredException.class, fixture.admit(false).getException());
                assertTrue(fixture.store.runs().isEmpty());
                assertTrue(fixture.kafka.sentTopics().isEmpty());
                assertEquals(0, gateway.creates.get());

                gateway.providerFailure = null;
                assertNull(fixture.admit(false).getException());
                assertEquals(List.of(SCHEDULED_TOPIC), fixture.kafka.sentTopics());
            }
        }
    }

    @Test
    void unknownProviderWriteOutcomeIsNeverTreatedAsSafeDeferral() throws Exception {
        Gateway gateway = new Gateway();
        gateway.provider = Provider.getDefaultInstance();
        gateway.providerFailure = Status.UNAVAILABLE.withDescription("connection closed");
        try (var fixture = new Fixture(gateway, 10)) {
            var failure = assertInstanceOf(IllegalStateException.class, fixture.admit(false).getException());
            assertFalse(failure instanceof SandboxAdmissionDeferredException);
            assertTrue(fixture.kafka.sentTopics().isEmpty());
        }
    }

    @Test
    void githubUsesItsOwnCredentialAndIgnoresTheTaskRepositoryHost() throws Exception {
        Gateway gateway = new Gateway();
        gateway.gitHost = "github.com";
        try (var fixture = new Fixture(gateway, 4, "github")) {
            assertNull(fixture.admit(true).getException());
            assertEquals("tack-github", gateway.provider.getType());
            assertEquals(Set.of("GITHUB_TOKEN"), gateway.provider.getCredentialsMap().keySet());
            assertTrue(gateway.rules.contains("tack-github"));
            assertTrue(gateway.gitCommand.contains("credential.https://github.com.helper"));
            assertTrue(gateway.gitCommand.contains("$GITHUB_TOKEN"));
            assertFalse(gateway.gitCommand.contains("git.example"));
            assertFalse(gateway.gitCommand.contains("test-token"));
        }
    }

    @Test
    void readinessTimeoutAcrossReconnectRetainsSandboxForRetry() throws Exception {
        Gateway gateway = new Gateway();
        gateway.holdReadiness = true;
        gateway.disconnectFirstWatch = true;
        try (var fixture = new Fixture(gateway, 1)) {
            assertFailure(fixture, true, "stage=readiness", "timeoutSeconds=1", "ImagePull");
            assertEquals(2, gateway.watches.get());
            assertTrue(gateway.secondWatchBudget.get() < gateway.firstWatchBudget.get());
            assertEquals(1, gateway.creates.get());
            assertEquals(Set.of("unrelated"), gateway.rules);

            gateway.holdReadiness = false;
            assertNull(fixture.admit(true).getException());
            assertEquals(List.of(SCHEDULED_TOPIC), fixture.kafka.sentTopics());
            assertEquals(1, gateway.creates.get());
            assertEquals(3, gateway.watches.get(), "Retry must watch the existing provisioning sandbox");
            assertEquals(Set.of("unrelated", "tack-developer-packages", "tack-gitea"), gateway.rules);
            assertEquals(1, gateway.gitExecutions.get());

            assertNull(fixture.admit(false).getException());
            assertEquals(1, gateway.creates.get());
            assertEquals(3, gateway.watches.get(), "An already-ready recovery must not start a watch");
            assertEquals(1, gateway.providerCreations.get());
            assertEquals(0, gateway.attachments.get(), "The provider was attached at creation");
            assertEquals(2, gateway.gitExecutions.get());
            assertEquals(Set.of("unrelated", "tack-developer-packages", "tack-gitea"), gateway.rules);
        }
    }

    @Test
    void terminalPhaseAndPolicyOrGitFailuresPreventScheduling() throws Exception {
        Gateway gateway = new Gateway();
        try (var fixture = new Fixture(gateway, 2)) {
            gateway.terminal = true;
            assertFailure(fixture, true, "stage=readiness", "SANDBOX_PHASE_ERROR");
            assertEquals(0, gateway.watches.get());

            gateway.markReady();
            gateway.failPolicy = true;
            assertFailure(fixture, true, "stage=network policy", "test policy rejection");
            assertEquals(0, gateway.gitExecutions.get());

            gateway.failPolicy = false;
            gateway.gitExitCode = 124;
            assertFailure(fixture, false, "stage=Git identity and credentials", "exit=124");
        }
    }

    private static void assertFailure(Fixture fixture, boolean initial, String... details) {
        Exception error = fixture.admit(initial).getException();
        assertNotNull(error);
        for (String detail : details) {
            assertTrue(error.getMessage().contains(detail), error.getMessage());
        }
        assertTrue(fixture.kafka.sentTopics().isEmpty());
        assertTrue(fixture.store.runs().isEmpty());
    }

    private static final class Fixture implements AutoCloseable {
        private final Server server;
        private final ManagedChannel channel;
        private final AgentRunStore store = new AgentRunStore();
        private final StubKafkaComponent kafka = new StubKafkaComponent();
        private final OpenShellGrpcClient openshell;
        private final DefaultCamelContext camel;
        private final AgentRunRequest run =
                new AgentRunRequest("developer", FrameworkFixtures.ROUTINE_A, Map.of("repositoryUrl", "https://git.example/project"));
        private final Mission mission = new Mission("sandbox-test", "Build", List.of(), "active", Instant.now());

        private Fixture(Gateway gateway, long provisionSeconds) throws Exception {
            this(gateway, provisionSeconds, "gitea");
        }

        private Fixture(Gateway gateway, long provisionSeconds, String platform) throws Exception {
            server = ServerBuilder.forPort(0).addService(gateway).build().start();
            channel = ManagedChannelBuilder.forAddress("127.0.0.1", server.getPort()).usePlaintext().build();
            openshell = new OpenShellGrpcClient(true, 4, provisionSeconds, 4, "test-image");
            FrameworkFixtures.set(openshell, "stub", OpenShellGrpc.newBlockingStub(channel));

            var developer = Persona.builder("developer").name("Developer").identity(platform, "test-token", "dev").build();
            var observer = Persona.builder("observer").name("Observer").withoutSandbox().build();
            var personas = new PersonaCatalog(List.of(developer, observer));
            var routines = new RoutineCatalog(List.of(AgentRunRouteTestSupport.routine(
                    FrameworkFixtures.ROUTINE_A, "direct:fixture-routine")));
            var projections = FrameworkFixtures.projectionManager(FrameworkFixtures.projectionStore());
            FrameworkFixtures.set(projections, "personas", personas);
            FrameworkFixtures.set(projections, "routines", routines);
            camel = AgentRunRouteTestSupport.context(projections, routines, store, kafka, "sandbox-test", personas,
                    new PersonaSandboxManager(openshell, null, null, ""));
            camel.start();
        }

        private Exchange admit(boolean initial) {
            return camel.createProducerTemplate().request(initial ? "direct:start-mission" : "direct:start-agent-run", exchange -> {
                if (initial) {
                    exchange.getIn().setHeader("requestId", mission.id());
                    exchange.getIn().setBody(new MissionRequest(mission.goal(), List.of(run)));
                } else {
                    exchange.setProperty("mission", mission);
                    exchange.getIn().setBody(run);
                }
            });
        }

        @Override
        public void close() throws IOException {
            try {
                camel.close();
            } finally {
                channel.shutdownNow();
                server.shutdownNow();
            }
        }
    }

    private static final class Gate {
        private final CountDownLatch entered = new CountDownLatch(1);
        private final CountDownLatch released = new CountDownLatch(1);

        void block() {
            entered.countDown();
            await(released);
        }

        void awaitEntry() {
            await(entered);
        }

        void release() {
            released.countDown();
        }

        private void await(CountDownLatch latch) {
            try {
                assertTrue(latch.await(5, TimeUnit.SECONDS));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
            }
        }
    }

    private static final class Gateway extends OpenShellGrpc.OpenShellImplBase {
        private final Gate readiness = new Gate();
        private final Gate packages = new Gate();
        private final Gate git = new Gate();
        private final Gate maven = new Gate();
        private final AtomicInteger creates = new AtomicInteger();
        private final AtomicInteger watches = new AtomicInteger();
        private final AtomicInteger lookups = new AtomicInteger();
        private final AtomicInteger lookupsAtCreation = new AtomicInteger();
        private final AtomicInteger lookupLocks = new AtomicInteger();
        private final AtomicInteger unavailableLookups = new AtomicInteger();
        private volatile Status.Code lookupFailureCode = Status.Code.UNAVAILABLE;
        private final AtomicInteger policyStatusLocks = new AtomicInteger();
        private final AtomicInteger policyReadTimeouts = new AtomicInteger();
        private final AtomicInteger policyWrites = new AtomicInteger();
        private final AtomicInteger commands = new AtomicInteger();
        private final AtomicInteger gitExecutions = new AtomicInteger();
        private final AtomicInteger providerCreations = new AtomicInteger();
        private final AtomicInteger attachments = new AtomicInteger();
        private final AtomicLong firstWatchBudget = new AtomicLong();
        private final AtomicLong secondWatchBudget = new AtomicLong();
        private final CountDownLatch watchCancelled = new CountDownLatch(1);
        private final Set<String> rules = ConcurrentHashMap.newKeySet();
        private volatile Sandbox sandbox;
        private String gitHost = "git.example";
        private volatile String gitCommand;
        private volatile Provider provider;
        private volatile Status providerFailure;
        private volatile boolean gatePreparation;
        private volatile boolean holdReadiness;
        private boolean keepReadyWatchOpen;
        private volatile boolean disconnectFirstWatch;
        private volatile boolean terminal;
        private volatile boolean failPolicy;
        private volatile int gitExitCode;
        private volatile boolean failDispatchedExecution;

        private Gateway() {
            rules.add("unrelated");
        }

        @Override
        public void getSandbox(GetSandboxRequest request, StreamObserver<SandboxResponse> response) {
            lookups.incrementAndGet();
            if (unavailableLookups.getAndUpdate(count -> Math.max(0, count - 1)) > 0) {
                response.onError(lookupFailureCode.toStatus().withDescription("gateway readiness").asRuntimeException());
                return;
            }
            if (lookupLocks.getAndUpdate(count -> Math.max(0, count - 1)) > 0) {
                response.onError(Status.INTERNAL.withDescription("workspace lookup failed: (code: 5) database is locked")
                        .asRuntimeException());
                return;
            }
            Sandbox current = sandbox;
            if (current == null) {
                response.onError(Status.NOT_FOUND.asRuntimeException());
            } else {
                send(response, SandboxResponse.newBuilder().setSandbox(current).build());
            }
        }

        @Override
        public void createSandbox(CreateSandboxRequest request, StreamObserver<SandboxResponse> response) {
            creates.incrementAndGet();
            lookupsAtCreation.set(lookups.get());
            sandbox = Sandbox.newBuilder()
                    .setMetadata(ObjectMeta.newBuilder().setId("gateway-id").setName(request.getName()))
                    .setSpec(request.getSpec())
                    .setStatus(SandboxStatus.newBuilder()
                            .setPhase(terminal ? SandboxPhase.SANDBOX_PHASE_ERROR : SandboxPhase.SANDBOX_PHASE_PROVISIONING)
                            .addConditions(SandboxCondition.newBuilder().setType("Ready").setReason("ImagePull")))
                    .build();
            send(response, SandboxResponse.newBuilder().setSandbox(sandbox).build());
        }

        @Override
        public void watchSandbox(WatchSandboxRequest request, StreamObserver<SandboxStreamEvent> response) {
            assertEquals("default", request.getWorkspaceScope().getWorkspace());
            assertEquals(sandbox.getMetadata().getName(), request.getSandbox());
            if (keepReadyWatchOpen) {
                ((ServerCallStreamObserver<SandboxStreamEvent>) response).setOnCancelHandler(watchCancelled::countDown);
            }
            long remaining = Context.current().getDeadline().timeRemaining(TimeUnit.MILLISECONDS);
            if (watches.incrementAndGet() == 1) {
                firstWatchBudget.set(remaining);
                if (disconnectFirstWatch) {
                    response.onError(Status.UNAVAILABLE.asRuntimeException());
                    return;
                }
            } else {
                secondWatchBudget.set(remaining);
            }
            response.onNext(SandboxStreamEvent.newBuilder().setSandbox(sandbox).build());
            if (holdReadiness) {
                return;
            }
            if (gatePreparation) {
                readiness.block();
            }
            markReady();
            response.onNext(SandboxStreamEvent.newBuilder().setSandbox(sandbox).build());
            if (!keepReadyWatchOpen) {
                response.onCompleted();
            }
        }

        private void markReady() {
            sandbox = sandbox.toBuilder()
                    .setStatus(SandboxStatus.newBuilder().setPhase(SandboxPhase.SANDBOX_PHASE_READY))
                    .build();
        }

        @Override
        public void getProviderProfile(GetProviderProfileRequest request, StreamObserver<ProviderProfileResponse> response) {
            send(response, ProviderProfileResponse.newBuilder().setProfile(ProviderProfile.newBuilder()
                    .addEndpoints(NetworkEndpoint.newBuilder().setHost(gitHost).setPort(443))).build());
        }

        @Override
        public void getProvider(GetProviderRequest request, StreamObserver<ProviderResponse> response) {
            if (provider == null) {
                response.onError(Status.NOT_FOUND.asRuntimeException());
            } else {
                send(response, ProviderResponse.newBuilder().setProvider(provider).build());
            }
        }

        @Override
        public void createProvider(CreateProviderRequest request, StreamObserver<ProviderResponse> response) {
            providerCreations.incrementAndGet();
            if (providerFailure != null) {
                response.onError(providerFailure.asRuntimeException());
                return;
            }
            provider = request.getProvider();
            send(response, ProviderResponse.newBuilder().setProvider(provider).build());
        }

        @Override
        public void updateProvider(UpdateProviderRequest request, StreamObserver<ProviderResponse> response) {
            if (providerFailure != null) {
                response.onError(providerFailure.asRuntimeException());
                return;
            }
            provider = request.getProvider();
            send(response, ProviderResponse.newBuilder().setProvider(provider).build());
        }

        @Override
        public void attachSandboxProvider(AttachSandboxProviderRequest request, StreamObserver<AttachSandboxProviderResponse> response) {
            attachments.incrementAndGet();
            response.onError(Status.FAILED_PRECONDITION.withDescription("duplicate attachment").asRuntimeException());
        }

        @Override
        public void updateConfig(UpdateConfigRequest request, StreamObserver<UpdateConfigResponse> response) {
            policyWrites.incrementAndGet();
            request.getMergeOperationsList().forEach(operation -> rules.add(operation.getAddRule().getRuleName()));
            send(response, UpdateConfigResponse.newBuilder().setVersion(rules.size()).build());
        }

        @Override
        public void getSandboxPolicyStatus(GetSandboxPolicyStatusRequest request, StreamObserver<GetSandboxPolicyStatusResponse> response) {
            if (policyReadTimeouts.getAndUpdate(count -> Math.max(0, count - 1)) > 0) {
                response.onError(Status.DEADLINE_EXCEEDED.withDescription("policy read deadline").asRuntimeException());
                return;
            }
            if (policyStatusLocks.getAndUpdate(count -> Math.max(0, count - 1)) > 0) {
                response.onError(Status.INTERNAL.withDescription("workspace lookup failed: (code: 5) database is locked")
                        .asRuntimeException());
                return;
            }
            if (gatePreparation) {
                packages.block();
            }
            var revision = SandboxPolicyRevision.newBuilder().setStatus(PolicyStatus.POLICY_STATUS_LOADED);
            if (failPolicy) {
                revision.setStatus(PolicyStatus.POLICY_STATUS_FAILED).setLoadError("test policy rejection");
            }
            send(response, GetSandboxPolicyStatusResponse.newBuilder().setRevision(revision).build());
        }

        @Override
        public void execSandbox(ExecSandboxRequest request, StreamObserver<ExecSandboxEvent> response) {
            assertEquals("default", request.getWorkspaceScope().getWorkspace());
            if ("sandbox".equals(request.getSandbox())) {
                commands.incrementAndGet();
                if (failDispatchedExecution) {
                    response.onError(Status.INTERNAL.withDescription("workspace lookup failed: (code: 5) database is locked")
                            .asRuntimeException());
                    return;
                }
                try {
                    assertTrue(request.getCommandList().stream().allMatch(arg ->
                            arg.getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= 32768));
                    Process process = new ProcessBuilder(request.getCommandList()).start();
                    try (var input = process.getOutputStream()) {
                        request.getStdin().writeTo(input);
                    }
                    int exitCode = process.waitFor();
                    send(response, ExecSandboxEvent.newBuilder().setExit(ExecSandboxExit.newBuilder().setExitCode(exitCode)).build());
                } catch (IOException | InterruptedException failure) {
                    response.onError(failure);
                }
                return;
            }
            if (!request.getCommand(2).contains("git config --global")) {
                assertEquals(List.of("/bin/sh", "-lc"), request.getCommandList().subList(0, 2));
                assertEquals("/sandbox/.m2", request.getEnvironmentOrThrow("MAVEN_USER_HOME"));
                assertEquals("-Dmaven.repo.local=/sandbox/.m2/repository", request.getEnvironmentOrThrow("MAVEN_OPTS"));
                assertTrue(request.getCommand(2).contains("javac -version"));
                if (gatePreparation) {
                    maven.block();
                }
                send(response, ExecSandboxEvent.newBuilder().setExit(ExecSandboxExit.getDefaultInstance()).build());
                return;
            }
            gitCommand = request.getCommand(2);
            gitExecutions.incrementAndGet();
            if (gatePreparation) {
                git.block();
            }
            send(response, ExecSandboxEvent.newBuilder().setExit(ExecSandboxExit.newBuilder().setExitCode(gitExitCode)).build());
        }

        private static <T> void send(StreamObserver<T> response, T value) {
            response.onNext(value);
            response.onCompleted();
        }
    }
}
