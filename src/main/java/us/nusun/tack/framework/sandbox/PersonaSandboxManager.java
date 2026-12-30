package us.nusun.tack.framework.sandbox;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;
import us.nusun.tack.framework.logging.LogTokens;
import us.nusun.tack.framework.persona.ExternalIdentity;
import us.nusun.tack.framework.run.Mission;
import us.nusun.tack.framework.persona.Persona;
import us.nusun.tack.framework.sandbox.grpc.policy.NetworkPolicyRule;
import us.nusun.tack.framework.sandbox.grpc.api.Sandbox;
import us.nusun.tack.framework.run.AgentRun;

import java.net.URI;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

@ApplicationScoped
public class PersonaSandboxManager {
    private static final Logger LOG = Logger.getLogger(PersonaSandboxManager.class);

    private final OpenShellGrpcClient openshell;
    private final OpenShellLifecycleClient lifecycle;
    private final LogTokens logTokens;
    private final String configuredGiteaUrl;
    private final Object gitProfileLock = new Object();
    private volatile String installedGitProfileEndpoint;
    @Inject Instance<SandboxNetworkAccess> networkAccess;

    @Inject
    PersonaSandboxManager(
            OpenShellGrpcClient openshell,
            OpenShellLifecycleClient lifecycle,
            LogTokens logTokens,
            @ConfigProperty(name = "agent.sandbox.gitea.url") Optional<String> configuredGiteaUrl) {
        this(openshell, lifecycle, logTokens, configuredGiteaUrl.orElse(""));
    }

    public PersonaSandboxManager(OpenShellGrpcClient openshell, OpenShellLifecycleClient lifecycle,
                                 LogTokens logTokens, String configuredGiteaUrl) {
        this.openshell = openshell;
        this.lifecycle = lifecycle;
        this.logTokens = logTokens;
        this.configuredGiteaUrl = configuredGiteaUrl == null ? "" : configuredGiteaUrl.strip();
    }

    public void ensureReady(Mission mission, Persona persona, AgentRun run) {
        if (!openshell.enabled()) {
            return;
        }
        if (mission == null || persona == null || run == null) {
            throw new IllegalArgumentException("Mission, persona, and AgentRun are required for sandbox admission");
        }
        if (persona.sandboxRequired()) {
            run.sandboxName(provision(mission, persona, run));
        }
    }

    public SandboxExecTool tool(String sandboxName, Persona persona) {
        if (!openshell.enabled() || !persona.sandboxRequired() || sandboxName == null || sandboxName.isBlank()) {
            return null;
        }
        return new SandboxExecTool(openshell, sandboxName, persona, logTokens);
    }

    public String sandboxNameFor(String missionId, String personaId) {
        if (blank(missionId) || blank(personaId)) {
            return null;
        }
        return sandboxName(missionId, personaId);
    }

    public List<String> destroyAll() {
        return lifecycle.deleteTackSandboxes();
    }

    private String provision(Mission mission, Persona persona, AgentRun run) {
        String sandboxName = sandboxName(mission.id(), persona.id());
        String context = "mission=" + mission.id() + " persona=" + persona.id() + " sandbox=" + sandboxName;
        long preparationStarted = System.nanoTime();
        long stageStarted = preparationStarted;
        String stage = "sandbox lookup";
        Duration timeout = openshell.controlTimeout();
        Sandbox sandbox = null;
        try {
            sandbox = openshell.getSandbox(sandboxName).orElse(null);
            ExternalIdentity github = persona.identityFor("github");
            ExternalIdentity git = github != null ? github : persona.identityFor("gitea");
            String gitUrl = github != null ? "https://github.com"
                    : firstNonBlank(configuredGiteaUrl, repositoryBaseUrl(repositoryUrl(run)));
            String providerName = null;
            OpenShellGrpcClient.Endpoint endpoint = null;
            if (git != null && !blank(git.token()) && !blank(git.handle()) && !blank(gitUrl)) {
                stage = "Git provider setup";
                stageStarted = System.nanoTime();
                endpoint = endpoint(gitUrl);
                String profile = "tack-" + git.platform();
                ensureGitProfile(profile, endpoint);
                providerName = openshell.ensureProvider(providerName(profile, persona), profile, git.token());
            }

            if (sandbox == null) {
                stage = "sandbox creation";
                stageStarted = System.nanoTime();
                sandbox = openshell.createSandbox(
                        sandboxName,
                        providerName == null ? List.of() : List.of(providerName),
                        Map.of(
                                "tack-owner", "tack",
                                "tack-mission", shortHash(mission.id()),
                                "tack-persona", labelValue(persona.id())));
            }

            stage = "readiness";
            stageStarted = System.nanoTime();
            timeout = openshell.provisionTimeout();
            sandbox = openshell.awaitProvisionedReady(sandbox);
            LOG.infof("OpenShell sandbox ready %s elapsedMs=%d timeoutSeconds=%d %s",
                    context, elapsedMillis(stageStarted), timeout.toSeconds(), OpenShellGrpcClient.describe(sandbox));

            stage = "network policy";
            stageStarted = System.nanoTime();
            timeout = openshell.controlTimeout();
            var rules = new ArrayList<NetworkPolicyRule>();
            if (networkAccess != null) {
                for (SandboxNetworkAccess policy : networkAccess) {
                    rules.addAll(policy.rules());
                }
            }
            openshell.authorizeSandboxEgress(sandbox, rules, endpoint);

            if (providerName != null) {
                if (!sandbox.getSpec().getProvidersList().contains(providerName)) {
                    stage = "Git provider attachment";
                    stageStarted = System.nanoTime();
                    openshell.attachProvider(sandboxName, providerName);
                }
                stage = "Git identity and credentials";
                stageStarted = System.nanoTime();
                timeout = openshell.execTimeout();
                configureGitIdentity(sandboxName, persona, git, URI.create(gitUrl));
            }
            stage = "Java 21 Maven environment";
            stageStarted = System.nanoTime();
            timeout = openshell.execTimeout();
            openshell.prepareMaven(sandboxName);

            LOG.infof("OpenShell sandbox prepared %s elapsedMs=%d", context, elapsedMillis(preparationStarted));
            return sandboxName;
        } catch (RuntimeException e) {
            String message = "OpenShell sandbox preparation failed " + context + " stage=" + stage
                    + " elapsedMs=" + elapsedMillis(stageStarted) + " timeoutSeconds=" + timeout.toSeconds()
                    + " totalElapsedMs=" + elapsedMillis(preparationStarted) + " "
                    + (stage.equals("readiness") ? "" : OpenShellGrpcClient.describe(sandbox) + " ")
                    + e.getMessage();
            LOG.warn(message);
            if (e instanceof SandboxAdmissionDeferredException) {
                throw new SandboxAdmissionDeferredException(message, e);
            }
            throw new IllegalStateException(message, e);
        }
    }

    private static long elapsedMillis(long started) {
        return Duration.ofNanos(System.nanoTime() - started).toMillis();
    }

    private void ensureGitProfile(String profile, OpenShellGrpcClient.Endpoint endpoint) {
        String endpointKey = profile + ":" + endpoint.host() + ":" + endpoint.port();
        if (endpointKey.equals(installedGitProfileEndpoint)) {
            return;
        }
        synchronized (gitProfileLock) {
            if (endpointKey.equals(installedGitProfileEndpoint)) {
                return;
            }
            openshell.ensureProviderProfile(profile, endpoint);
            installedGitProfileEndpoint = endpointKey;
        }
    }

    private void configureGitIdentity(String sandboxName, Persona persona, ExternalIdentity identity, URI remote) {
        String handle = identity.handle();
        String email = firstNonBlank(persona.email(), handle + "@tack.local");
        String variable = OpenShellGrpcClient.gitTokenVariable("tack-" + identity.platform());
        String helper = "!f() { if [ \"$1\" = get ]; then echo \"username=" + shellSafe(handle)
                + "\"; echo \"password=$" + variable + "\"; fi; }; f";
        String scheme = remote.getScheme().toLowerCase(Locale.ROOT);
        if (!"https".equals(scheme) && !"http".equals(scheme)) {
            throw new IllegalArgumentException("Git credentials require HTTP or HTTPS");
        }
        String origin = scheme + "://" + remote.getHost() + (remote.getPort() > 0 ? ":" + remote.getPort() : "");
        String command = "git config --global user.name '" + shellSafe(handle) + "'"
                + " && git config --global user.email '" + shellSafe(email) + "'"
                + " && git config --global --replace-all credential.helper ''"
                + " && git config --global --replace-all 'credential." + shellSafe(origin)
                + ".helper' '" + shellSafe(helper) + "'"
                + " && git config --global 'http." + shellSafe(origin) + ".followRedirects' false";
        OpenShellGrpcClient.SandboxExecResult result = openshell.exec(sandboxName, command, "/sandbox");
        if (result.exitCode() != 0) {
            throw new IllegalStateException("Unable to configure git identity in sandbox " + sandboxName + " exit=" + result.exitCode() + ": " + result.stderr());
        }
    }

    private static String providerName(String profile, Persona persona) {
        return profile + "-" + labelValue(persona.id()) + "-" + shortHash(persona.id());
    }

    private static String repositoryUrl(AgentRun run) {
        var input = run.input();
        Object value = input == null ? null : input.get("repositoryUrl");
        return value == null ? null : String.valueOf(value);
    }

    private static String repositoryBaseUrl(String repositoryUrl) {
        if (blank(repositoryUrl)) {
            return null;
        }
        try {
            URI uri = URI.create(repositoryUrl);
            if (uri.getHost() == null) {
                return null;
            }
            int port = uri.getPort();
            return uri.getScheme() + "://" + uri.getHost() + (port > 0 ? ":" + port : "");
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static OpenShellGrpcClient.Endpoint endpoint(String url) {
        URI uri = URI.create(url);
        if (uri.getHost() == null) {
            throw new IllegalArgumentException("Git URL must contain a host: " + url);
        }
        int port = uri.getPort() > 0 ? uri.getPort() : ("http".equalsIgnoreCase(uri.getScheme()) ? 80 : 443);
        return new OpenShellGrpcClient.Endpoint(uri.getHost(), port);
    }

    private static String sandboxName(String missionId, String personaId) {
        return "tack-" + shortHash(missionId + "\n" + personaId);
    }

    private static String labelValue(String value) {
        String normalized = value == null ? "persona" : value.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9.-]+", "-")
                .replaceAll("^-+|-+$", "");
        return normalized.isBlank() ? "persona" : normalized;
    }

    private static String shortHash(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(String.valueOf(value).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 6);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String shellSafe(String value) {
        return String.valueOf(value).replace("'", "'\"'\"'");
    }

    private static String firstNonBlank(String first, String second) {
        return !blank(first) ? first : (!blank(second) ? second : null);
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
