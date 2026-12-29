package us.nusun.tack.example.tool;

import jakarta.enterprise.context.ApplicationScoped;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import us.nusun.tack.framework.sandbox.SandboxNetworkAccess;
import us.nusun.tack.framework.sandbox.grpc.policy.L7Allow;
import us.nusun.tack.framework.sandbox.grpc.policy.L7Rule;
import us.nusun.tack.framework.sandbox.grpc.policy.NetworkAccessPreset;
import us.nusun.tack.framework.sandbox.grpc.policy.NetworkBinary;
import us.nusun.tack.framework.sandbox.grpc.policy.NetworkEndpoint;
import us.nusun.tack.framework.sandbox.grpc.policy.NetworkEnforcementMode;
import us.nusun.tack.framework.sandbox.grpc.policy.NetworkPolicyRule;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;

@ApplicationScoped
public class SoftwareTeamSandboxAccess implements SandboxNetworkAccess {
    private final String applications;
    private final String ruleset;
    private final String registry;
    private final String registryAddress;
    private final String javaExecutable;
    private final String nodeExecutable;

    public SoftwareTeamSandboxAccess(
            @ConfigProperty(name = "agent.software-team.application-hosts") String applications,
            @ConfigProperty(name = "agent.software-team.spectral-rules-url") String ruleset,
            @ConfigProperty(name = "agent.software-team.internal-registry") String registry,
            @ConfigProperty(name = "agent.software-team.registry-address") String registryAddress,
            @ConfigProperty(name = "agent.software-team.java-executable") String javaExecutable,
            @ConfigProperty(name = "agent.software-team.node-executable") String nodeExecutable) {
        this.applications = applications;
        this.ruleset = ruleset;
        this.registry = registry;
        this.registryAddress = registryAddress;
        this.javaExecutable = javaExecutable;
        this.nodeExecutable = nodeExecutable;
    }

    @Override
    public List<NetworkPolicyRule> rules() {
        var rules = new ArrayList<NetworkPolicyRule>();
        if (!applications.isBlank()) {
            rules.add(rule("lab_applications", "/usr/bin/curl", rest(applications, 443)
                    .setAccess(NetworkAccessPreset.NETWORK_ACCESS_PRESET_FULL)));
            // Playwright API requests originate in Node, including those made by a browser context.
            if (!nodeExecutable.isBlank()) {
                rules.add(rule("node_applications", nodeExecutable, rest(applications, 443)
                        .setAccess(NetworkAccessPreset.NETWORK_ACCESS_PRESET_FULL)));
            }
            // The sandbox's headless browser uses the same HTTPS application scope.
            rules.add(rule("browser_applications", "/tmp/chromium", rest(applications, 443)
                    .setAccess(NetworkAccessPreset.NETWORK_ACCESS_PRESET_FULL)));
        }
        if (!registry.isBlank()) {
            URI service = URI.create(registry);
            if (!"http".equals(service.getScheme()) || service.getHost() == null || service.getPort() < 1
                    || registryAddress.isBlank() || javaExecutable.isBlank()) {
                throw new IllegalStateException("Configure the approved Registry Service, address and Java executable");
            }
            String content = service.getPath() + "/groups/*/artifacts/*/versions/*/content";
            rules.add(rule("published_contracts", javaExecutable, rest(service.getHost(), service.getPort())
                    .addAllowedIps(registryAddress).setPath(content)
                    .addRules(L7Rule.newBuilder().setAllow(L7Allow.newBuilder().setMethod("GET").setPath(content)))));
        }
        if (!ruleset.isBlank()) {
            URI url = URI.create(ruleset);
            if ("https".equals(url.getScheme()) && url.getHost() != null) {
                rules.add(rule("contract_validation", "/usr/bin/curl", rest(url.getHost(), 443)
                        .setPath(url.getRawPath()).setAccess(NetworkAccessPreset.NETWORK_ACCESS_PRESET_READ_ONLY)));
            }
        }
        return List.copyOf(rules);
    }

    private static NetworkEndpoint.Builder rest(String host, int port) {
        return NetworkEndpoint.newBuilder().setHost(host).addPorts(port).setProtocol("rest")
                .setEnforcement(NetworkEnforcementMode.NETWORK_ENFORCEMENT_MODE_ENFORCE);
    }

    private static NetworkPolicyRule rule(String name, String binary, NetworkEndpoint.Builder endpoint) {
        return NetworkPolicyRule.newBuilder().setName(name)
                .addBinaries(NetworkBinary.newBuilder().setPath(binary)).addEndpoints(endpoint).build();
    }
}
