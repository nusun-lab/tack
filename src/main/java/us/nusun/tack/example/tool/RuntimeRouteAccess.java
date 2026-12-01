package us.nusun.tack.example.tool;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import jakarta.enterprise.context.ApplicationScoped;
import org.apache.camel.ExchangeProperty;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import us.nusun.tack.framework.persona.PersonaCatalog;
import us.nusun.tack.framework.run.AgentRun;
import us.nusun.tack.framework.run.Mission;
import us.nusun.tack.framework.sandbox.OpenShellGrpcClient;
import us.nusun.tack.framework.sandbox.grpc.policy.NetworkAccessPreset;
import us.nusun.tack.framework.sandbox.grpc.policy.NetworkBinary;
import us.nusun.tack.framework.sandbox.grpc.policy.NetworkEndpoint;
import us.nusun.tack.framework.sandbox.grpc.policy.NetworkEnforcementMode;
import us.nusun.tack.framework.sandbox.grpc.policy.NetworkPolicyRule;
import us.nusun.tack.framework.tool.ToolProfileRegistry;
import us.nusun.tack.framework.tool.mcp.McpClientFactory;

import java.util.Map;
import java.util.TreeSet;

@ApplicationScoped
public class RuntimeRouteAccess {
    private final ContractFirstScope scope;
    private final McpClientFactory clients;
    private final PersonaCatalog personas;
    private final ToolProfileRegistry profiles;
    private final OpenShellGrpcClient openShell;
    private final ObjectMapper mapper;
    private final String routerDomain;

    public RuntimeRouteAccess(ContractFirstScope scope, McpClientFactory clients, PersonaCatalog personas,
                              ToolProfileRegistry profiles, OpenShellGrpcClient openShell, ObjectMapper mapper,
                              @ConfigProperty(name = "agent.cf-idp.router-domain") String routerDomain) {
        this.scope = scope;
        this.clients = clients;
        this.personas = personas;
        this.profiles = profiles;
        this.openShell = openShell;
        this.mapper = mapper;
        this.routerDomain = routerDomain;
    }

    public String refresh(@ExchangeProperty("mission") Mission mission, @ExchangeProperty("agentRun") AgentRun run) {
        if (!scope.hasMissionScope(mission) || run == null || run.sandboxName() == null || routerDomain.isBlank()) {
            return "";
        }
        String system = scope.system(mission);
        String namespace = system + "-dev";
        try {
            JsonNode items = readRoutes(mission, run, "resources_list",
                    Map.of("apiVersion", "route.openshift.io/v1", "kind", "Route", "namespace", namespace, "limit", 32))
                    .path("items");
            if (!items.isArray()) {
                return "Unable to verify admitted development Routes. Recheck runtime state before deployed tests.";
            }
            var hosts = new TreeSet<String>();
            for (JsonNode item : items) {
                String name = item.path("Name").asText();
                if (!name.matches("[a-z0-9][a-z0-9.-]{0,252}") || !namespace.equals(item.path("Namespace").asText())) {
                    continue;
                }
                JsonNode route = readRoutes(mission, run, "resources_get", Map.of("apiVersion", "route.openshift.io/v1",
                        "kind", "Route", "namespace", namespace, "name", name));
                String host = route.path("spec").path("host").asText();
                if (approvedRoute(route, system, namespace, host)) {
                    hosts.add(host);
                }
            }

            var rule = NetworkPolicyRule.newBuilder().setName("tack-development-service")
                    .addBinaries(NetworkBinary.newBuilder().setPath("/usr/bin/curl"));
            for (String host : hosts) {
                rule.addEndpoints(NetworkEndpoint.newBuilder().setHost(host).addPorts(443).setProtocol("rest")
                        .setEnforcement(NetworkEnforcementMode.NETWORK_ENFORCEMENT_MODE_ENFORCE)
                        .setAccess(NetworkAccessPreset.NETWORK_ACCESS_PRESET_FULL));
            }
            openShell.replaceSandboxNetworkRule(run.sandboxName(), rule.build());
            return hosts.isEmpty() ? "No admitted mission development Routes." : "https://" + String.join(", https://", hosts);
        } catch (RuntimeException | JsonProcessingException unavailable) {
            return "Unable to load the scoped OpenShell Route policy. Recheck runtime before deployed tests.";
        }
    }

    private JsonNode readRoutes(Mission mission, AgentRun run, String operation, Map<String, ?> arguments)
            throws JsonProcessingException {
        var request = ToolExecutionRequest.builder().name(operation)
                .arguments(mapper.writeValueAsString(arguments)).build();
        var result = clients.executeTool(personas.getRequired(run.personaId()),
                profiles.getRequired(OpenShiftObservationToolProfile.ID), mission,
                OpenShiftObservationToolProfile.SERVER, run.id(), request);
        return Boolean.TRUE.equals(result.isError()) ? mapper.missingNode() : mapper.valueToTree(result.result());
    }

    private boolean approvedRoute(JsonNode route, String system, String namespace, String host) {
        JsonNode metadata = route.path("metadata");
        JsonNode spec = route.path("spec");
        if (!namespace.equals(metadata.path("namespace").asText())
                || !system.equals(metadata.path("labels").path("contract-first-idp.github.io/system").asText())
                || !host.endsWith("." + routerDomain) || !host.matches("[a-z0-9.-]{1,253}")
                || !"Service".equals(spec.path("to").path("kind").asText())
                || !"edge".equals(spec.path("tls").path("termination").asText())
                || !"None".equals(spec.path("wildcardPolicy").asText())) {
            return false;
        }
        for (JsonNode ingress : route.path("status").path("ingress")) {
            if (host.equals(ingress.path("host").asText())) {
                for (JsonNode condition : ingress.path("conditions")) {
                    if ("Admitted".equals(condition.path("type").asText()) && "True".equals(condition.path("status").asText())) {
                        return true;
                    }
                }
            }
        }
        return false;
    }
}
