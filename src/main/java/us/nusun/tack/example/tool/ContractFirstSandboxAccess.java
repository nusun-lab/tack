package us.nusun.tack.example.tool;

import jakarta.enterprise.context.ApplicationScoped;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.apache.camel.ExchangeProperty;
import us.nusun.tack.framework.run.AgentRun;
import us.nusun.tack.framework.run.Mission;
import us.nusun.tack.framework.sandbox.OpenShellGrpcClient;
import us.nusun.tack.framework.sandbox.MissionSandboxAccess;
import us.nusun.tack.framework.sandbox.grpc.policy.NetworkAccessPreset;
import us.nusun.tack.framework.sandbox.grpc.policy.NetworkBinary;
import us.nusun.tack.framework.sandbox.grpc.policy.NetworkEndpoint;
import us.nusun.tack.framework.sandbox.grpc.policy.NetworkEnforcementMode;
import us.nusun.tack.framework.sandbox.grpc.policy.NetworkPolicyRule;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Base64;

@ApplicationScoped
public class ContractFirstSandboxAccess implements MissionSandboxAccess {
    private static final String MAVEN_WRAPPER = loadMavenWrapper();

    private final ContractFirstScope scope;
    private final OpenShellGrpcClient openShell;
    private final String registryHost;
    private final String routerDomain;
    private final String registryGroup;
    private final String spectralRulesUrl;
    private final String internalRegistry;
    private final String registryAddress;
    private final String javaExecutable;

    public ContractFirstSandboxAccess(ContractFirstScope scope, OpenShellGrpcClient openShell,
                                      @ConfigProperty(name = "agent.cf-idp.registry-host") String registryHost,
                                      @ConfigProperty(name = "agent.cf-idp.router-domain") String routerDomain,
                                      @ConfigProperty(name = "agent.cf-idp.registry-group") String registryGroup,
                                      @ConfigProperty(name = "agent.cf-idp.spectral-rules-url") String spectralRulesUrl,
                                      @ConfigProperty(name = "agent.cf-idp.internal-registry") String internalRegistry,
                                      @ConfigProperty(name = "agent.cf-idp.registry-address") String registryAddress,
                                      @ConfigProperty(name = "agent.cf-idp.java-executable") String javaExecutable) {
        this.scope = scope;
        this.openShell = openShell;
        this.registryHost = registryHost;
        this.routerDomain = routerDomain;
        this.registryGroup = registryGroup;
        this.spectralRulesUrl = spectralRulesUrl;
        this.internalRegistry = internalRegistry;
        this.registryAddress = registryAddress;
        this.javaExecutable = javaExecutable;
    }

    @Override
    public List<NetworkPolicyRule> rules(Mission mission) {
        if (!scope.hasMissionScope(mission) || registryHost.isBlank() || routerDomain.isBlank() || registryGroup.isBlank()) {
            return List.of();
        }
        String system = scope.system(mission);
        String contract = artifactPath(system) + "/**";
        List<NetworkPolicyRule> rules = new ArrayList<>();
        rules.add(rule("tack-contract-registry", registryHost, contract, NetworkAccessPreset.NETWORK_ACCESS_PRESET_READ_ONLY));
        if (!internalRegistry.isBlank()) {
            URI service = URI.create(internalRegistry);
            if (!"http".equals(service.getScheme()) || service.getHost() == null || service.getPort() < 1
                    || registryAddress.isBlank() || javaExecutable.isBlank()) {
                throw new IllegalStateException("Configure the approved Apicurio Service and Java executable");
            }
            rules.add(NetworkPolicyRule.newBuilder().setName("tack-native-contract-registry")
                    .addBinaries(NetworkBinary.newBuilder().setPath(javaExecutable))
                    .addEndpoints(NetworkEndpoint.newBuilder().setHost(service.getHost()).addPorts(service.getPort())
                            .addAllowedIps(registryAddress).setProtocol("rest")
                            .setEnforcement(NetworkEnforcementMode.NETWORK_ENFORCEMENT_MODE_ENFORCE)
                            .setPath(artifactPath(system) + "/versions/*/content")
                            .setAccess(NetworkAccessPreset.NETWORK_ACCESS_PRESET_READ_ONLY))
                    .build());
        }
        rules.add(rule("tack-development-service", applicationHost(system), "/**", NetworkAccessPreset.NETWORK_ACCESS_PRESET_FULL));
        if (!spectralRulesUrl.isBlank()) {
            URI ruleset = URI.create(spectralRulesUrl);
            if ("https".equals(ruleset.getScheme()) && ruleset.getHost() != null) {
                rules.add(rule("tack-contract-validation", ruleset.getHost(), ruleset.getRawPath(), NetworkAccessPreset.NETWORK_ACCESS_PRESET_READ_ONLY));
            }
        }
        return List.copyOf(rules);
    }

    public boolean prepareMaven(@ExchangeProperty("mission") Mission mission,
                                @ExchangeProperty("agentRun") AgentRun run) {
        if (!scope.hasMissionScope(mission)) {
            return true;
        }
        if (run == null || run.sandboxName() == null || !registryHost.matches("[A-Za-z0-9.-]+")
                || !registryGroup.matches("[A-Za-z0-9.-]+")) {
            throw new IllegalStateException("Scoped Maven requires a sandbox and configured registry");
        }
        String script = "#!/bin/sh\nregistry_host='" + registryHost + "'\nregistry_artifact='"
                + artifactPath(scope.system(mission)) + "'\n" + MAVEN_WRAPPER;
        String encoded = Base64.getEncoder().encodeToString(script.getBytes(StandardCharsets.UTF_8));
        var result = openShell.exec(run.sandboxName(), """
                set -eu
                temp=$(mktemp /sandbox/.cf-idp-mvn.XXXXXX)
                trap 'rm -f "$temp"' EXIT
                printf '%%s' '%s' | base64 -d > "$temp"
                chmod 700 "$temp"
                mv -f "$temp" /sandbox/cf-idp-mvn
                """.formatted(encoded), "/sandbox");
        if (result.exitCode() != 0) {
            throw new IllegalStateException("Could not install the scoped Maven command (exit " + result.exitCode() + ")");
        }
        return true;
    }

    private static String loadMavenWrapper() {
        try (var stream = ContractFirstSandboxAccess.class.getResourceAsStream("/cf-idp-maven.sh")) {
            if (stream == null) {
                throw new IllegalStateException("Missing CF-IDP Maven compatibility script");
            }
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    public String spectralRulesUrl() {
        return spectralRulesUrl;
    }

    public String registryVersions(String system) {
        return "https://" + registryHost + artifactPath(system) + "/versions";
    }

    private String artifactPath(String system) {
        return "/apis/registry/v3/groups/" + registryGroup + "." + system.replace("-", "")
                + "/artifacts/" + system + "-api";
    }

    public String applicationHost(String system) {
        return system + "-app-" + system + "-dev." + routerDomain;
    }

    private static NetworkPolicyRule rule(String name, String host, String path, NetworkAccessPreset access) {
        return NetworkPolicyRule.newBuilder().setName(name)
                .addBinaries(NetworkBinary.newBuilder().setPath("/usr/bin/curl"))
                .addEndpoints(NetworkEndpoint.newBuilder().setHost(host).setPath(path)
                        .setPort(443).addPorts(443).setProtocol("rest").setEnforcement(NetworkEnforcementMode.NETWORK_ENFORCEMENT_MODE_ENFORCE).setAccess(access))
                .build();
    }
}
