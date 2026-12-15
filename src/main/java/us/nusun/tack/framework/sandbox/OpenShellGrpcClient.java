package us.nusun.tack.framework.sandbox;

import io.grpc.Deadline;
import io.grpc.Status;
import io.grpc.StatusException;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.ClientCalls;
import io.quarkus.grpc.GrpcClient;
import jakarta.enterprise.context.ApplicationScoped;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import us.nusun.tack.framework.sandbox.grpc.api.AddNetworkRule;
import us.nusun.tack.framework.sandbox.grpc.api.AttachSandboxProviderRequest;
import us.nusun.tack.framework.sandbox.grpc.api.CreateProviderRequest;
import us.nusun.tack.framework.sandbox.grpc.api.CreateSandboxRequest;
import us.nusun.tack.framework.sandbox.grpc.api.ExecSandboxEvent;
import us.nusun.tack.framework.sandbox.grpc.api.ExecSandboxRequest;
import us.nusun.tack.framework.sandbox.grpc.policy.FilesystemPolicy;
import us.nusun.tack.framework.sandbox.grpc.api.GetProviderProfileRequest;
import us.nusun.tack.framework.sandbox.grpc.api.GetProviderRequest;
import us.nusun.tack.framework.sandbox.grpc.api.GetSandboxPolicyStatusRequest;
import us.nusun.tack.framework.sandbox.grpc.api.GetSandboxRequest;
import us.nusun.tack.framework.sandbox.grpc.api.ImportProviderProfilesRequest;
import us.nusun.tack.framework.sandbox.grpc.policy.LandlockPolicy;
import us.nusun.tack.framework.sandbox.grpc.policy.NetworkBinary;
import us.nusun.tack.framework.sandbox.grpc.policy.NetworkEndpoint;
import us.nusun.tack.framework.sandbox.grpc.policy.NetworkPolicyRule;
import us.nusun.tack.framework.sandbox.grpc.data.ObjectMeta;
import us.nusun.tack.framework.sandbox.grpc.data.WorkspaceSelector;
import us.nusun.tack.framework.sandbox.grpc.policy.NetworkAccessPreset;
import us.nusun.tack.framework.sandbox.grpc.policy.NetworkEnforcementMode;
import us.nusun.tack.framework.sandbox.grpc.api.OpenShellGrpc;
import us.nusun.tack.framework.sandbox.grpc.api.PolicyMergeOperation;
import us.nusun.tack.framework.sandbox.grpc.api.PolicyStatus;
import us.nusun.tack.framework.sandbox.grpc.data.Provider;
import us.nusun.tack.framework.sandbox.grpc.api.ProviderProfile;
import us.nusun.tack.framework.sandbox.grpc.api.ProviderProfileCategory;
import us.nusun.tack.framework.sandbox.grpc.api.ProviderProfileCredential;
import us.nusun.tack.framework.sandbox.grpc.api.ProviderProfileDiscovery;
import us.nusun.tack.framework.sandbox.grpc.api.ProviderProfileImportItem;
import us.nusun.tack.framework.sandbox.grpc.api.Sandbox;
import us.nusun.tack.framework.sandbox.grpc.api.SandboxPhase;
import us.nusun.tack.framework.sandbox.grpc.policy.SandboxPolicy;
import us.nusun.tack.framework.sandbox.grpc.api.SandboxSpec;
import us.nusun.tack.framework.sandbox.grpc.api.SandboxStreamEvent;
import us.nusun.tack.framework.sandbox.grpc.api.SandboxTemplate;
import us.nusun.tack.framework.sandbox.grpc.api.UpdateConfigRequest;
import us.nusun.tack.framework.sandbox.grpc.api.UpdateProviderRequest;
import us.nusun.tack.framework.sandbox.grpc.api.WatchSandboxRequest;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

@ApplicationScoped
public class OpenShellGrpcClient {
    private static final String WORKSPACE = "default";
    static final WorkspaceSelector WORKSPACE_SCOPE = WorkspaceSelector.newBuilder().setWorkspace(WORKSPACE).build();
    private static final List<String> DEVELOPER_PACKAGE_HOSTS = List.of(
            "repo.maven.apache.org",
            "maven.repository.redhat.com",
            "registry.npmjs.org",
            "pypi.org",
            "files.pythonhosted.org");
    private static final List<String> SANDBOX_READ_ONLY_PATHS = List.of(
            "/bin",
            "/usr",
            "/lib",
            "/proc",
            "/dev/urandom",
            "/etc",
            "/var/log",
            "/home/tooling");
    private static final List<String> SANDBOX_READ_WRITE_PATHS = List.of(
            "/tmp",
            "/dev/null");
    private static final Map<String, String> SANDBOX_ENVIRONMENT = Map.of(
            "MAVEN_USER_HOME", "/sandbox/.m2",
            "MAVEN_OPTS", "-Dmaven.repo.local=/sandbox/.m2/repository",
            "GRADLE_USER_HOME", "/sandbox/.gradle",
            "npm_config_cache", "/sandbox/.npm",
            "GIT_CONFIG_GLOBAL", "/sandbox/.gitconfig");

    // Login profiles can put the UDI's default JDK back on PATH.
    private static final String EXEC_ENVIRONMENT = """
            if (set -o pipefail) 2>/dev/null; then set -o pipefail; fi
            if [ -n "${JAVA_HOME_21:-}" ] && [ -x "$JAVA_HOME_21/bin/javac" ]; then
                JAVA_HOME=$JAVA_HOME_21
            else
                for jdk in /home/tooling/.sdkman/candidates/java/21.*; do
                    if [ -x "$jdk/bin/javac" ]; then
                        JAVA_HOME=$jdk
                        break
                    fi
                done
            fi
            if [ -z "${MAVEN_HOME:-}" ] && [ -x /home/tooling/.sdkman/candidates/maven/current/bin/mvn ]; then
                MAVEN_HOME=/home/tooling/.sdkman/candidates/maven/current
            fi
            if [ -n "${MAVEN_HOME:-}" ]; then PATH="$MAVEN_HOME/bin:$PATH"; fi
            if [ -z "${JAVA_HOME:-}" ] && command -v javac >/dev/null; then
                javac_path=$(readlink -f "$(command -v javac)")
                JAVA_HOME=${javac_path%/bin/javac}
            fi
            if [ -n "${JAVA_HOME:-}" ]; then PATH="$JAVA_HOME/bin:$PATH"; fi
            export JAVA_HOME PATH

            # OpenShell supplies its proxy and CA as shell variables; Maven uses JVM properties.
            case "${HTTPS_PROXY:-}" in
                http://*:*)
                    tack_proxy=${HTTPS_PROXY#http://}
                    tack_proxy_host=${tack_proxy%:*}
                    tack_proxy_port=${tack_proxy##*:}
                    MAVEN_OPTS="$MAVEN_OPTS -Daether.connector.http.useSystemProperties=true"
                    MAVEN_OPTS="$MAVEN_OPTS -Dhttps.proxyHost=$tack_proxy_host -Dhttps.proxyPort=$tack_proxy_port"
                    MAVEN_OPTS="$MAVEN_OPTS -Dhttp.proxyHost=$tack_proxy_host -Dhttp.proxyPort=$tack_proxy_port"
                    ;;
            esac
            if [ -r /sandbox/.m2/tack-cacerts ]; then
                MAVEN_OPTS="$MAVEN_OPTS -Djavax.net.ssl.trustStore=/sandbox/.m2/tack-cacerts"
            fi
            export MAVEN_OPTS
            """;

    private static final String PREPARE_MAVEN = """
            case "$(env -u JAVA_TOOL_OPTIONS javac -version 2>&1)" in
                "javac 21"|"javac 21."*) ;;
                *) echo "Java 21 javac is required in the sandbox" >&2; exit 1 ;;
            esac
            command -v mvn >/dev/null || { echo "Maven is required in the sandbox" >&2; exit 1; }
            ca=${NODE_EXTRA_CA_CERTS:-/etc/openshell-tls/openshell-ca.pem}
            if [ -r "$ca" ]; then
                truststore=/sandbox/.m2/tack-cacerts
                jdk_store="$JAVA_HOME/lib/security/cacerts"
                if [ ! -r "$truststore" ] || [ "$ca" -nt "$truststore" ] || [ "$jdk_store" -nt "$truststore" ]; then
                    mkdir -p /sandbox/.m2 || exit 1
                    temp_store=$(mktemp /sandbox/.m2/tack-cacerts.XXXXXX) || exit 1
                    trap 'rm -f "$temp_store"' 0
                    cp "$jdk_store" "$temp_store" &&
                        "$JAVA_HOME/bin/keytool" -importcert -noprompt -alias tack-openshell -file "$ca" \
                            -keystore "$temp_store" -storepass changeit &&
                        mv -f "$temp_store" "$truststore" || exit 1
                fi
            fi
            """;

    @GrpcClient("openshell")
    OpenShellGrpc.OpenShellBlockingStub stub;

    private final boolean enabled;
    private final Duration controlTimeout;
    private final Duration provisionTimeout;
    private final int execTimeoutSeconds;
    private final String sandboxImage;
    private final Map<String, PendingPolicy> pendingAdmissionPolicies = new ConcurrentHashMap<>();

    @ConfigProperty(name = "agent.sandbox.openshell.maven-arguments")
    Optional<String> mavenArguments = Optional.empty();

    @ConfigProperty(name = "agent.sandbox.openshell.java-options")
    Optional<String> javaOptions = Optional.empty();

    public OpenShellGrpcClient(
            @ConfigProperty(name = "agent.sandbox.openshell.enabled", defaultValue = "false") boolean enabled,
            @ConfigProperty(name = "agent.sandbox.openshell.control-timeout-seconds", defaultValue = "180") long controlTimeoutSeconds,
            @ConfigProperty(name = "agent.sandbox.openshell.provision-timeout-seconds", defaultValue = "900") long provisionTimeoutSeconds,
            @ConfigProperty(name = "agent.sandbox.openshell.exec-timeout-seconds", defaultValue = "120") int execTimeoutSeconds,
            @ConfigProperty(name = "agent.sandbox.openshell.image") String sandboxImage) {
        this.enabled = enabled;
        this.controlTimeout = Duration.ofSeconds(controlTimeoutSeconds);
        this.provisionTimeout = Duration.ofSeconds(provisionTimeoutSeconds);
        this.execTimeoutSeconds = execTimeoutSeconds;
        if (sandboxImage == null || sandboxImage.isBlank()) {
            throw new IllegalArgumentException("OpenShell sandbox image must be configured");
        }
        this.sandboxImage = sandboxImage.strip();
    }

    public boolean enabled() {
        return enabled;
    }

    Duration controlTimeout() {
        return controlTimeout;
    }

    Duration provisionTimeout() {
        return provisionTimeout;
    }

    Duration execTimeout() {
        return Duration.ofSeconds(execTimeoutSeconds);
    }

    public Optional<Sandbox> getSandbox(String name) {
        Deadline deadline = Deadline.after(controlTimeout.toNanos(), TimeUnit.NANOSECONDS);
        var request = GetSandboxRequest.newBuilder().setName(name).setWorkspaceScope(WORKSPACE_SCOPE).build();
        for (int attempt = 1; ; attempt++) {
            try {
                var response = stub.withDeadline(deadline).getSandbox(request);
                return response.hasSandbox() ? Optional.of(response.getSandbox()) : Optional.empty();
            } catch (StatusRuntimeException e) {
                var status = e.getStatus();
                if (status.getCode() == Status.Code.NOT_FOUND) {
                    return Optional.empty();
                }
                boolean unavailable = status.getCode() == Status.Code.UNAVAILABLE
                        || status.getCode() == Status.Code.DEADLINE_EXCEEDED;
                int backoffMs = unavailable ? 500 << Math.min(attempt - 1, 4) : attempt * 100;
                if (unavailable && (attempt >= 6 || deadline.timeRemaining(TimeUnit.MILLISECONDS) <= backoffMs)) {
                    throw new SandboxAdmissionDeferredException("OpenShell failed to get sandbox " + name + ": " + status, e);
                }
                if (!unavailable && (attempt >= 3 || !isWorkspaceDatabaseLocked(status)
                        || deadline.timeRemaining(TimeUnit.MILLISECONDS) <= backoffMs)) {
                    throw failure("get sandbox " + name, e);
                }
                System.getLogger(OpenShellGrpcClient.class.getName()).log(System.Logger.Level.WARNING,
                        "OpenShell sandbox lookup temporarily failed sandbox={0} attempt={1} code={2}; retrying read",
                        name, attempt, status.getCode());
                try {
                    Thread.sleep(backoffMs);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("Interrupted while looking up OpenShell sandbox " + name, interrupted);
                }
            }
        }
    }

    public Sandbox createSandbox(String name, List<String> providers, Map<String, String> labels) {
        SandboxPolicy policy = SandboxPolicy.newBuilder()
                .setFilesystem(FilesystemPolicy.newBuilder()
                        .setIncludeWorkdir(true)
                        .addAllReadOnly(SANDBOX_READ_ONLY_PATHS)
                        .addAllReadWrite(SANDBOX_READ_WRITE_PATHS)
                        .build())
                .setLandlock(LandlockPolicy.newBuilder().setCompatibility("best_effort").build())
                .build();
        SandboxSpec spec = SandboxSpec.newBuilder()
                .putAllEnvironment(sandboxEnvironment())
                .setTemplate(SandboxTemplate.newBuilder().setImage(sandboxImage).build())
                .setPolicy(policy)
                .addAllProviders(providers == null ? List.of() : providers)
                .build();
        Sandbox created;
        try {
            created = controlStub().createSandbox(CreateSandboxRequest.newBuilder()
                    .setName(name)
                    .setWorkspaceScope(WORKSPACE_SCOPE)
                    .setSpec(spec)
                    .putAllLabels(labels == null ? Map.of() : labels)
                    .build()).getSandbox();
        } catch (StatusRuntimeException e) {
            if (e.getStatus().getCode() == Status.Code.ALREADY_EXISTS) {
                return getSandbox(name).orElseThrow(() -> failure("recover sandbox " + name, e));
            }
            throw failure("create sandbox " + name, e);
        }
        if (created == null || created.getMetadata().getId().isBlank()) {
            throw new IllegalStateException("OpenShell returned a sandbox without an id for " + name);
        }
        return created;
    }

    public Sandbox requireReady(String name) {
        Sandbox sandbox = getSandbox(name)
                .orElseThrow(() -> new IllegalStateException("OpenShell sandbox does not exist: " + name));
        if (sandbox.getStatus().getPhase() != SandboxPhase.SANDBOX_PHASE_READY) {
            throw new IllegalStateException("OpenShell sandbox is not ready: " + name
                    + " phase=" + sandbox.getStatus().getPhase());
        }
        return sandbox;
    }

    public void prepareMaven(String sandboxName) {
        SandboxExecResult result = exec(sandboxName, PREPARE_MAVEN, "/sandbox");
        if (result.exitCode() != 0) {
            throw new IllegalStateException("Unable to prepare Maven in sandbox " + sandboxName
                    + " exit=" + result.exitCode() + ": " + result.stderr());
        }
    }

    public SandboxExecResult exec(String sandboxName, String command, String workdir) {
        Sandbox sandbox = requireReady(sandboxName);
        String script = EXEC_ENVIRONMENT + command;
        var builder = ExecSandboxRequest.newBuilder();
        // OpenShell limits each argument to 32 KiB. Read a large script in full before
        // running it so programs reading stdin cannot consume later commands.
        if (script.getBytes(StandardCharsets.UTF_8).length > 32_768) {
            builder.addAllCommand(List.of("/bin/sh", "-lc", "script=$(cat) || exit 1; eval \"$script\""))
                    .setStdin(com.google.protobuf.ByteString.copyFromUtf8(script));
        } else {
            builder.addAllCommand(List.of("/bin/sh", "-lc", script));
        }
        ExecSandboxRequest request = builder
                .setSandbox(sandbox.getMetadata().getName())
                .setWorkspaceScope(WORKSPACE_SCOPE)
                .putAllEnvironment(sandboxEnvironment())
                .setWorkdir(workdir == null || workdir.isBlank() ? "/sandbox" : workdir)
                .setExecutionTimeout(com.google.protobuf.Duration.newBuilder().setSeconds(execTimeoutSeconds))
                .setTty(false)
                .build();
        ByteArrayOutputStream stdout = new ByteArrayOutputStream();
        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        Integer exitCode = null;
        try {
            Iterator<ExecSandboxEvent> events = stub.withDeadlineAfter(execTimeoutSeconds + 15L, TimeUnit.SECONDS)
                    .execSandbox(request);
            while (events.hasNext()) {
                ExecSandboxEvent event = events.next();
                switch (event.getPayloadCase()) {
                    case STDOUT -> write(stdout, event.getStdout().getData().toByteArray());
                    case STDERR -> write(stderr, event.getStderr().getData().toByteArray());
                    case EXIT -> exitCode = event.getExit().getExitCode();
                    case PAYLOAD_NOT_SET -> { }
                }
            }
        } catch (StatusRuntimeException e) {
            throw failure("exec in sandbox " + sandboxName, e);
        }
        if (exitCode == null) {
            throw new IllegalStateException("OpenShell exec ended without an exit status for " + sandboxName);
        }
        return new SandboxExecResult(
                exitCode,
                stdout.toString(StandardCharsets.UTF_8),
                stderr.toString(StandardCharsets.UTF_8));
    }

    static String gitTokenVariable(String profileId) {
        return switch (profileId) {
            case "tack-github" -> "GITHUB_TOKEN";
            case "tack-gitea" -> "GITEA_TOKEN";
            default -> throw new IllegalArgumentException("Unsupported Git provider profile");
        };
    }

    public void ensureProviderProfile(String profileId, Endpoint endpoint) {
        try {
            ProviderProfile existing = controlStub().getProviderProfile(GetProviderProfileRequest.newBuilder()
                    .setId(profileId)
                    .setWorkspaceScope(WORKSPACE_SCOPE)
                    .build()).getProfile();
            validateProfileEndpoint(profileId, existing, endpoint);
            return;
        } catch (StatusRuntimeException e) {
            if (e.getStatus().getCode() != Status.Code.NOT_FOUND) {
                throw failure("get provider profile " + profileId, e);
            }
        }

        ProviderProfile profile = ProviderProfile.newBuilder()
                .setId(profileId)
                .setDisplayName(profileId)
                .setDescription("Git source control identity supplied by a Tack persona")
                .setCategory(ProviderProfileCategory.PROVIDER_PROFILE_CATEGORY_SOURCE_CONTROL)
                .addCredentials(ProviderProfileCredential.newBuilder()
                        .setName("token")
                        .setDescription("Git access token")
                        .addEnvVars(gitTokenVariable(profileId))
                        .setRequired(true)
                        .setAuthStyle("basic")
                        .build())
                .addEndpoints(NetworkEndpoint.newBuilder()
                        .setHost(endpoint.host())
                        .setPort(endpoint.port())
                        .addPorts(endpoint.port())
                        .setPath("/**")
                        .setProtocol("rest")
                        .setEnforcement(NetworkEnforcementMode.NETWORK_ENFORCEMENT_MODE_ENFORCE)
                        .setAccess(NetworkAccessPreset.NETWORK_ACCESS_PRESET_FULL)
                        .build())
                .addBinaries(NetworkBinary.newBuilder().setPath("/usr/bin/git").build())
                .setDiscovery(ProviderProfileDiscovery.newBuilder().addCredentials("token").build())
                .build();
        try {
            var response = controlStub().importProviderProfiles(ImportProviderProfilesRequest.newBuilder()
                    .setWorkspaceScope(WORKSPACE_SCOPE)
                    .addProfiles(ProviderProfileImportItem.newBuilder()
                            .setProfile(profile)
                            .build())
                    .build());
            if (!response.getImported()) {
                String diagnostics = response.getDiagnosticsList().stream()
                        .map(d -> d.getField() + ": " + d.getMessage())
                        .reduce((a, b) -> a + "; " + b)
                        .orElse("unknown validation error");
                throw new IllegalStateException("OpenShell rejected provider profile " + profileId + ": " + diagnostics);
            }
        } catch (StatusRuntimeException e) {
            if (e.getStatus().getCode() == Status.Code.ALREADY_EXISTS) {
                ProviderProfile existing = controlStub().getProviderProfile(GetProviderProfileRequest.newBuilder()
                        .setId(profileId)
                        .setWorkspaceScope(WORKSPACE_SCOPE)
                        .build()).getProfile();
                validateProfileEndpoint(profileId, existing, endpoint);
                return;
            }
            throw failure("import provider profile " + profileId, e);
        }
    }

    private Map<String, String> sandboxEnvironment() {
        var environment = new java.util.HashMap<>(SANDBOX_ENVIRONMENT);
        mavenArguments.ifPresent(arguments -> environment.put("MAVEN_ARGS", arguments));
        javaOptions.ifPresent(options -> environment.put("JAVA_TOOL_OPTIONS", options));
        return environment;
    }

    public String ensureProvider(String name, String profileId, String token) {
        Optional<Provider> current = getProvider(name);
        Provider provider;
        if (current.isPresent()) {
            Provider existing = current.get();
            provider = existing.toBuilder()
                    .setType(profileId)
                    .setProfileWorkspace(WORKSPACE)
                    .putCredentials(gitTokenVariable(profileId), token)
                    .build();
            try {
                controlStub().updateProvider(UpdateProviderRequest.newBuilder()
                        .setProvider(provider.toBuilder().clearCredentialHandles())
                        .setWorkspaceScope(WORKSPACE_SCOPE)
                        .build());
            } catch (StatusRuntimeException e) {
                throw providerFailure("update provider " + name, e);
            }
        } else {
            provider = Provider.newBuilder()
                    .setMetadata(ObjectMeta.newBuilder().setName(name).setWorkspace(WORKSPACE).build())
                    .setType(profileId)
                    .setProfileWorkspace(WORKSPACE)
                    .putCredentials(gitTokenVariable(profileId), token)
                    .build();
            try {
                controlStub().createProvider(CreateProviderRequest.newBuilder()
                        .setProvider(provider.toBuilder().clearCredentialHandles())
                        .setWorkspaceScope(WORKSPACE_SCOPE)
                        .build());
            } catch (StatusRuntimeException e) {
                if (e.getStatus().getCode() != Status.Code.ALREADY_EXISTS) {
                    throw providerFailure("create provider " + name, e);
                }
            }
        }
        return name;
    }

    private static IllegalStateException providerFailure(String operation, StatusRuntimeException failure) {
        // Only this gateway response confirms that the mutation stopped before publication.
        Status status = failure.getStatus();
        if (status.getCode() == Status.Code.UNAVAILABLE
                && "credential storage failed before provider publication".equals(status.getDescription())) {
            return new SandboxAdmissionDeferredException("OpenShell deferred " + operation
                    + " before provider publication", failure);
        }
        return failure(operation, failure);
    }

    public void attachProvider(String sandboxName, String providerName) {
        try {
            controlStub().attachSandboxProvider(AttachSandboxProviderRequest.newBuilder()
                    .setSandbox(sandboxName)
                    .setProvider(providerName)
                    .setWorkspaceScope(WORKSPACE_SCOPE)
                    .build());
        } catch (StatusRuntimeException e) {
            throw failure("attach provider " + providerName + " to sandbox " + sandboxName, e);
        }
    }

    public void authorizeDeveloperPackages(String sandboxName) {
        awaitPolicyLoaded(sandboxName, updateNetworkRules(sandboxName, List.of(developerPackageRule()), "developer package"));
    }

    private static NetworkPolicyRule developerPackageRule() {
        NetworkPolicyRule.Builder rule = NetworkPolicyRule.newBuilder()
                .setName("tack-developer-packages")
                .addBinaries(NetworkBinary.newBuilder().setPath("/**").build());
        for (String host : DEVELOPER_PACKAGE_HOSTS) {
            rule.addEndpoints(NetworkEndpoint.newBuilder()
                    .setHost(host)
                    .setPort(443)
                    .addPorts(443)
                    .setProtocol("rest")
                    .setEnforcement(NetworkEnforcementMode.NETWORK_ENFORCEMENT_MODE_ENFORCE)
                    .setAccess(NetworkAccessPreset.NETWORK_ACCESS_PRESET_FULL)
                    .setAllowEncodedSlash("registry.npmjs.org".equals(host))
                    .build());
        }
        return rule.build();
    }

    public void authorizeGit(String sandboxName, Endpoint endpoint) {
        awaitPolicyLoaded(sandboxName, updateNetworkRules(sandboxName, List.of(gitRule(endpoint)), "git"));
    }

    private static NetworkPolicyRule gitRule(Endpoint endpoint) {
        return NetworkPolicyRule.newBuilder()
                .setName("github.com".equals(endpoint.host()) ? "tack-github" : "tack-gitea")
                .addEndpoints(NetworkEndpoint.newBuilder()
                        .setHost(endpoint.host())
                        .setPort(endpoint.port())
                        .addPorts(endpoint.port())
                        .setProtocol("rest")
                        .setEnforcement(NetworkEnforcementMode.NETWORK_ENFORCEMENT_MODE_ENFORCE)
                        .setAccess(NetworkAccessPreset.NETWORK_ACCESS_PRESET_FULL)
                        .build())
                .addBinaries(NetworkBinary.newBuilder().setPath("/usr/bin/git").build())
                .build();
    }

    void authorizeSandboxEgress(Sandbox sandbox, List<NetworkPolicyRule> missionRules, Endpoint git) {
        var rules = new ArrayList<NetworkPolicyRule>();
        rules.add(developerPackageRule());
        rules.addAll(missionRules);
        if (git != null) {
            rules.add(gitRule(git));
        }
        String name = sandbox.getMetadata().getName();
        String id = sandbox.getMetadata().getId();
        // A successful policy write returns a version. Resume observing it after a transport failure.
        var pending = pendingAdmissionPolicies.compute(id, (key, previous) ->
                previous != null && previous.rules().equals(rules) ? previous
                        : new PendingPolicy(List.copyOf(rules), updateNetworkRules(name, rules, "admission")));
        try {
            awaitPolicyLoaded(name, pending.version());
        } catch (SandboxAdmissionDeferredException deferred) {
            throw deferred;
        } catch (RuntimeException failure) {
            pendingAdmissionPolicies.remove(id, pending);
            throw failure;
        }
        pendingAdmissionPolicies.remove(id, pending);
    }

    private record PendingPolicy(List<NetworkPolicyRule> rules, int version) {}

    private int updateNetworkRules(String sandboxName, List<NetworkPolicyRule> rules, String egress) {
        var request = UpdateConfigRequest.newBuilder().setSandbox(sandboxName).setWorkspaceScope(WORKSPACE_SCOPE);
        for (var rule : rules) {
            request.addMergeOperations(PolicyMergeOperation.newBuilder()
                    .setAddRule(AddNetworkRule.newBuilder().setRuleName(rule.getName()).setRule(rule)));
        }
        try {
            return controlStub().updateConfig(request.build()).getVersion();
        } catch (StatusRuntimeException e) {
            throw failure("authorize " + egress + " egress for sandbox " + sandboxName, e);
        }
    }

    private Optional<Provider> getProvider(String name) {
        try {
            return Optional.ofNullable(controlStub().getProvider(GetProviderRequest.newBuilder()
                    .setName(name)
                    .setWorkspaceScope(WORKSPACE_SCOPE)
                    .build()).getProvider());
        } catch (StatusRuntimeException e) {
            if (e.getStatus().getCode() == Status.Code.NOT_FOUND) {
                return Optional.empty();
            }
            throw failure("get provider " + name, e);
        }
    }

    public Sandbox awaitProvisionedReady(Sandbox sandbox) {
        Deadline deadline = Deadline.after(provisionTimeout.toNanos(), TimeUnit.NANOSECONDS);
        Sandbox latest = sandbox;
        if (latest.getMetadata().getId().isBlank()) {
            throw new IllegalStateException("OpenShell sandbox has no id: " + describe(latest));
        }
        if (isReady(latest)) {
            return latest;
        }

        var request = WatchSandboxRequest.newBuilder()
                .setSandbox(sandbox.getMetadata().getName())
                .setWorkspaceScope(WORKSPACE_SCOPE)
                .setFollowStatus(true)
                .setStopOnTerminal(true)
                .build();
        try {
            while (!deadline.isExpired()) {
                try {
                    var watch = ClientCalls.blockingV2ServerStreamingCall(stub.getChannel(),
                            OpenShellGrpc.getWatchSandboxMethod(), stub.getCallOptions().withDeadline(deadline), request);
                    try {
                        SandboxStreamEvent event;
                        while ((event = watch.read()) != null) {
                            if (event.hasSandbox()) {
                                latest = event.getSandbox();
                                if (isReady(latest)) {
                                    return latest;
                                }
                            }
                        }
                    } finally {
                        watch.cancel("Finished watching sandbox readiness", null);
                    }
                } catch (StatusException | StatusRuntimeException e) {
                    Status.Code code = Status.fromThrowable(e).getCode();
                    if (code == Status.Code.DEADLINE_EXCEEDED) {
                        throw readinessTimeout(latest, e);
                    }
                    if (code != Status.Code.UNAVAILABLE) {
                        throw failure("watch sandbox " + describe(latest), e);
                    }
                }
                // A reconnect receives a fresh snapshot from the gateway.
                TimeUnit.NANOSECONDS.sleep(Math.min(
                        TimeUnit.MILLISECONDS.toNanos(100), deadline.timeRemaining(TimeUnit.NANOSECONDS)));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted waiting for " + describe(latest), e);
        }
        throw readinessTimeout(latest, null);
    }

    private static boolean isReady(Sandbox sandbox) {
        return switch (sandbox.getStatus().getPhase()) {
            case SANDBOX_PHASE_READY -> true;
            case SANDBOX_PHASE_PROVISIONING, SANDBOX_PHASE_STARTING,
                 SANDBOX_PHASE_UNSPECIFIED, SANDBOX_PHASE_UNKNOWN -> false;
            default -> throw new IllegalStateException("Sandbox cannot become ready: " + describe(sandbox));
        };
    }

    private static IllegalStateException readinessTimeout(Sandbox latest, Throwable cause) {
        return new IllegalStateException("Timed out waiting for OpenShell readiness: " + describe(latest), cause);
    }

    private void awaitPolicyLoaded(String sandboxName, int version) {
        Deadline deadline = Deadline.after(controlTimeout.toNanos(), TimeUnit.NANOSECONDS);
        var request = GetSandboxPolicyStatusRequest.newBuilder()
                .setSandbox(sandboxName)
                .setVersion(version)
                .setWorkspaceScope(WORKSPACE_SCOPE)
                .build();
        long pauseMillis = 100;
        while (!deadline.isExpired()) {
            try {
                var response = stub.withDeadline(deadline).getSandboxPolicyStatus(request);
                PolicyStatus status = response.getRevision().getStatus();
                if (status == PolicyStatus.POLICY_STATUS_FAILED) {
                    throw new IllegalStateException("OpenShell failed to load policy version " + version
                            + " for " + sandboxName + ": " + response.getRevision().getLoadError());
                }
                if (status == PolicyStatus.POLICY_STATUS_LOADED || response.getActiveVersion() >= version) {
                    return;
                }
                pauseMillis = 100;
            } catch (StatusRuntimeException e) {
                Status status = e.getStatus();
                if (status.getCode() == Status.Code.UNAVAILABLE || status.getCode() == Status.Code.DEADLINE_EXCEEDED) {
                    throw new SandboxAdmissionDeferredException("Unable to verify OpenShell policy version "
                            + version + " for " + sandboxName + ": " + status, e);
                }
                if (!isWorkspaceDatabaseLocked(status)) {
                    throw failure("check policy status for sandbox " + sandboxName, e);
                }
                if (pauseMillis == 100) {
                    System.getLogger(OpenShellGrpcClient.class.getName()).log(System.Logger.Level.WARNING,
                            "OpenShell policy status lookup locked sandbox={0}; retrying read", sandboxName);
                }
                pauseMillis = Math.min(1000, pauseMillis * 2);
            }
            try {
                TimeUnit.NANOSECONDS.sleep(Math.min(TimeUnit.MILLISECONDS.toNanos(pauseMillis),
                        deadline.timeRemaining(TimeUnit.NANOSECONDS)));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted waiting for OpenShell policy load", e);
            }
        }
        throw new SandboxAdmissionDeferredException("Timed out waiting for OpenShell policy version " + version
                + " to load for sandbox " + sandboxName, null);
    }

    private static boolean isWorkspaceDatabaseLocked(Status status) {
        return status.getCode() == Status.Code.INTERNAL && status.getDescription() != null
                && status.getDescription().contains("(code: 5) database is locked");
    }

    OpenShellGrpc.OpenShellBlockingStub controlStub() {
        return stub.withDeadlineAfter(controlTimeout.toSeconds(), TimeUnit.SECONDS);
    }

    private static void validateProfileEndpoint(String profileId, ProviderProfile profile, Endpoint expected) {
        boolean matches = profile != null && profile.getEndpointsList().stream()
                .anyMatch(endpoint -> endpoint.getHost().equalsIgnoreCase(expected.host())
                        && (endpoint.getPort() == expected.port() || endpoint.getPortsList().contains(expected.port())));
        if (!matches) {
            throw new IllegalStateException("OpenShell provider profile " + profileId
                    + " already exists but does not authorize " + expected.host() + ":" + expected.port());
        }
    }

    static String describe(Sandbox sandbox) {
        if (sandbox == null) {
            return "phase=unknown";
        }
        String conditions = sandbox.getStatus().getConditionsList().stream()
                .map(condition -> condition.getType() + "=" + condition.getStatus()
                        + " " + condition.getReason() + " " + condition.getMessage())
                .reduce((first, next) -> first + ", " + next)
                .orElse("none");
        return "phase=" + sandbox.getStatus().getPhase() + " conditions=" + conditions;
    }

    private static void write(ByteArrayOutputStream stream, byte[] value) {
        stream.writeBytes(value);
    }

    private static IllegalStateException failure(String operation, Exception e) {
        return new IllegalStateException("OpenShell failed to " + operation + ": " + Status.fromThrowable(e), e);
    }

    public record Endpoint(String host, int port) {
    }

    public record SandboxExecResult(int exitCode, String stdout, String stderr) {
    }
}
