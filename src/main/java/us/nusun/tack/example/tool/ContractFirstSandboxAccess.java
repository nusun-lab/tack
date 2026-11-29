package us.nusun.tack.example.tool;

import jakarta.enterprise.context.ApplicationScoped;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import us.nusun.tack.framework.run.Mission;
import us.nusun.tack.framework.sandbox.MissionSandboxAccess;
import us.nusun.tack.framework.sandbox.grpc.NetworkBinary;
import us.nusun.tack.framework.sandbox.grpc.NetworkEndpoint;
import us.nusun.tack.framework.sandbox.grpc.NetworkPolicyRule;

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

    public ContractFirstSandboxAccess(ContractFirstScope scope,
                                      @ConfigProperty(name = "agent.cf-idp.registry-host") String registryHost,
                                      @ConfigProperty(name = "agent.cf-idp.router-domain") String routerDomain,
                                      @ConfigProperty(name = "agent.cf-idp.registry-group") String registryGroup,
                                      @ConfigProperty(name = "agent.cf-idp.spectral-rules-url") String spectralRulesUrl) {
        this.scope = scope;
        this.registryHost = registryHost;
        this.routerDomain = routerDomain;
        this.registryGroup = registryGroup;
        this.spectralRulesUrl = spectralRulesUrl;
    }

    @Override
    public List<NetworkPolicyRule> rules(Mission mission) {
        if (!scope.hasMissionScope(mission) || registryHost.isBlank() || routerDomain.isBlank() || registryGroup.isBlank()) {
            return List.of();
        }
        String system = scope.system(mission);
        String contract = artifactPath(system) + "/**";
        List<NetworkPolicyRule> rules = new ArrayList<>();
        rules.add(rule("tack-contract-registry", registryHost, contract, "read-only").toBuilder()
                .addBinaries(NetworkBinary.newBuilder()
                        .setPath("/home/tooling/.sdkman/candidates/java/21.*/bin/java"))
                .build());
        rules.add(rule("tack-development-service", applicationHost(system), "/**", "full"));
        if (!spectralRulesUrl.isBlank()) {
            URI ruleset = URI.create(spectralRulesUrl);
            if ("https".equals(ruleset.getScheme()) && ruleset.getHost() != null) {
                rules.add(rule("tack-contract-validation", ruleset.getHost(), ruleset.getRawPath(), "read-only"));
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

    private static NetworkPolicyRule rule(String name, String host, String path, String access) {
        return NetworkPolicyRule.newBuilder().setName(name)
                .addBinaries(NetworkBinary.newBuilder().setPath("/usr/bin/curl"))
                .addEndpoints(NetworkEndpoint.newBuilder().setHost(host).setPath(path)
                        .setPort(443).addPorts(443).setProtocol("rest").setEnforcement("enforce").setAccess(access))
                .build();
    }
}
