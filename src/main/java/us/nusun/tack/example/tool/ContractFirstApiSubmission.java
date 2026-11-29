package us.nusun.tack.example.tool;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.invocation.InvocationContext;
import dev.langchain4j.service.tool.ToolProviderRequest;
import jakarta.enterprise.context.ApplicationScoped;
import org.apache.camel.ExchangeProperty;
import us.nusun.tack.framework.persona.PersonaCatalog;
import us.nusun.tack.framework.run.AgentRun;
import us.nusun.tack.framework.run.Mission;
import us.nusun.tack.framework.sandbox.OpenShellGrpcClient;
import us.nusun.tack.framework.tool.ToolProfileRegistry;
import us.nusun.tack.framework.tool.mcp.McpClientFactory;

import java.util.Map;

@ApplicationScoped
public class ContractFirstApiSubmission {
    private final ContractFirstScope scope;
    private final GoldenPathArguments goldenPaths;
    private final OpenShellGrpcClient openShell;
    private final McpClientFactory clients;
    private final PersonaCatalog personas;
    private final ToolProfileRegistry profiles;
    private final ObjectMapper mapper;

    public ContractFirstApiSubmission(ContractFirstScope scope, GoldenPathArguments goldenPaths,
                                      OpenShellGrpcClient openShell, McpClientFactory clients, PersonaCatalog personas,
                                      ToolProfileRegistry profiles, ObjectMapper mapper) {
        this.scope = scope;
        this.goldenPaths = goldenPaths;
        this.openShell = openShell;
        this.clients = clients;
        this.personas = personas;
        this.profiles = profiles;
        this.mapper = mapper;
    }

    public String submit(@ExchangeProperty("mission") Mission mission,
                         @ExchangeProperty("agentRun") AgentRun run) throws Exception {
        if (!GoldenPathArguments.API.equals(goldenPaths.nextTemplate(mission)) || run == null
                || run.sandboxName() == null || run.sandboxName().isBlank()) {
            return "";
        }
        var file = openShell.exec(run.sandboxName(), """
                set -eu
                test -f /sandbox/openapi.json
                test -s /sandbox/openapi.json
                test ! -L /sandbox/openapi.json
                test "$(wc -c </sandbox/openapi.json)" -le 64000
                base64 -w0 /sandbox/openapi.json
                """, "/sandbox");
        if (file.exitCode() != 0) {
            return "Awaiting the Architect's linted /sandbox/openapi.json";
        }

        String system = scope.system(mission);
        String arguments = mapper.writeValueAsString(Map.of(
                "templateRef", GoldenPathArguments.API,
                "values", Map.of("systemRef", "system:default/" + system, "apiId", system + "-api",
                        "description", "OpenAPI contract for " + system,
                        "specificationFile", "data:application/json;base64," + file.stdout().strip())));

        var profile = profiles.getRequired(DeveloperHubToolProfile.GOLDEN_PATHS);
        var providers = clients.toolProvidersFor(personas.getRequired(run.personaId()), profile, mission);
        if (providers.isEmpty()) {
            return "Developer Hub connection unavailable";
        }
        var request = new ToolProviderRequest(run.id(), UserMessage.from("Submit the validated mission contract"));
        var executor = providers.getFirst().provideTools(request)
                .toolExecutorByName(DeveloperHubToolProfile.EXECUTE_TEMPLATE);
        if (executor == null) {
            return "Developer Hub execute-template tool unavailable";
        }
        var tool = ToolExecutionRequest.builder().name(DeveloperHubToolProfile.EXECUTE_TEMPLATE)
                .arguments(arguments).build();
        return executor.executeWithContext(tool, InvocationContext.builder().chatMemoryId(run.id()).build()).resultText();
    }
}
