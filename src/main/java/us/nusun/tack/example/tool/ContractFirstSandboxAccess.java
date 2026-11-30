package us.nusun.tack.example.tool;

import jakarta.enterprise.context.ApplicationScoped;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import us.nusun.tack.framework.run.Mission;
import us.nusun.tack.framework.sandbox.MissionSandboxAccess;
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
public class ContractFirstSandboxAccess implements MissionSandboxAccess {

    private final ContractFirstScope scope;
    private final String registryHost;
    private final String routerDomain;
    private final String registryGroup;
    private final String spectralRulesUrl;
    private final String internalRegistry;
    private final String registryAddress;
    private final String javaExecutable;

    public ContractFirstSandboxAccess(ContractFirstScope scope,
                                      @ConfigProperty(name = "agent.cf-idp.registry-host") String registryHost,
                                      @ConfigProperty(name = "agent.cf-idp.router-domain") String routerDomain,
                                      @ConfigProperty(name = "agent.cf-idp.registry-group") String registryGroup,
                                      @ConfigProperty(name = "agent.cf-idp.spectral-rules-url") String spectralRulesUrl,
                                      @ConfigProperty(name = "agent.cf-idp.internal-registry") String internalRegistry,
                                      @ConfigProperty(name = "agent.cf-idp.registry-address") String registryAddress,
                                      @ConfigProperty(name = "agent.cf-idp.java-executable") String javaExecutable) {
        this.scope = scope;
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
            String content = artifactPath(system) + "/versions/*/content";
            rules.add(NetworkPolicyRule.newBuilder().setName("tack-native-contract-registry")
                    .addBinaries(NetworkBinary.newBuilder().setPath(javaExecutable))
                    .addEndpoints(NetworkEndpoint.newBuilder().setHost(service.getHost()).addPorts(service.getPort())
                            .addAllowedIps(registryAddress).setProtocol("rest")
                            .setEnforcement(NetworkEnforcementMode.NETWORK_ENFORCEMENT_MODE_ENFORCE)
                            .setPath(content)
                            .addRules(L7Rule.newBuilder().setAllow(L7Allow.newBuilder().setMethod("GET").setPath(content))))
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
