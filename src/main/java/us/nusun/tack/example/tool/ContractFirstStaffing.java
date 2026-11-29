package us.nusun.tack.example.tool;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import jakarta.enterprise.context.ApplicationScoped;
import org.apache.camel.Body;
import org.apache.camel.ExchangeProperty;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import us.nusun.tack.example.routine.ArchitectRoutine;
import us.nusun.tack.example.routine.ProductOwnerRoutine;
import us.nusun.tack.framework.persona.Persona;
import us.nusun.tack.framework.persona.PersonaCatalog;
import us.nusun.tack.framework.run.AgentRun;
import us.nusun.tack.framework.run.AgentRunAdmissionService;
import us.nusun.tack.framework.run.AgentRunRequest;
import us.nusun.tack.framework.run.AgentRunStore;
import us.nusun.tack.framework.run.Mission;
import us.nusun.tack.framework.tool.ToolProfile;
import us.nusun.tack.framework.tool.mcp.McpClientFactory;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@ApplicationScoped
public class ContractFirstStaffing {
    private static final Logger LOG = LoggerFactory.getLogger(ContractFirstStaffing.class);
    private static final List<AgentRunRequest> FOUNDATION_ROLES = List.of(
            new AgentRunRequest("software-team/ethan", ProductOwnerRoutine.ID, Map.of()),
            new AgentRunRequest("software-team/avery", ArchitectRoutine.ID, Map.of()));

    private final ContractFirstScope scope;
    private final AgentRunStore runs;
    private final PersonaCatalog personas;
    private final McpClientFactory clients;
    private final ObjectMapper mapper;
    private final String workspace;
    private final String team;
    private final ToolProfile projects;
    private final ToolProfile channels;

    public ContractFirstStaffing(ContractFirstScope scope, AgentRunStore runs, PersonaCatalog personas,
                                  McpClientFactory clients, ObjectMapper mapper,
                                  KaneoMcpServer kaneo, MattermostMcpServer mattermost,
                                  @ConfigProperty(name = "agent.cf-idp.kaneo-workspace") String workspace,
                                  @ConfigProperty(name = "agent.cf-idp.mattermost-team") String team) {
        this.scope = scope;
        this.runs = runs;
        this.personas = personas;
        this.clients = clients;
        this.mapper = mapper;
        this.workspace = workspace;
        this.team = team;
        this.projects = ToolProfile.builder("cf-idp-foundation-projects").mcpServer(kaneo.definition())
                .allowTool(KaneoMcpServer.ID, "search").build();
        this.channels = ToolProfile.builder("cf-idp-foundation-channels").mcpServer(mattermost.definition())
                .allowTool(MattermostMcpServer.ID, "get_channel_by_name").build();
    }

    public List<AgentRunRequest> eligible(
            @ExchangeProperty("mission") Mission mission,
            @ExchangeProperty("agentRun") AgentRun director,
            @ExchangeProperty(AgentRunAdmissionService.CAPACITY_MAXIMUM_PROPERTY) Integer capacity) {
        String anchor = scope.anchor(mission);
        if (anchor.isEmpty() || workspace.isBlank() || team.isBlank() || capacity == null) {
            return List.of();
        }
        var active = runs.runsByMission(mission.id()).stream()
                .filter(run -> AgentRunStore.isActiveStatus(run.status())).toList();
        var eligible = FOUNDATION_ROLES.stream()
                .filter(request -> active.stream().noneMatch(run -> run.personaId().equals(request.personaId())))
                .limit(Math.max(0, capacity - active.size())).toList();
        if (eligible.isEmpty()) {
            return eligible;
        }

        var persona = personas.getRequired(director.personaId());
        try {
            var board = read(persona, projects, mission, KaneoMcpServer.ID, director.id(), "search",
                    Map.of("q", anchor, "type", "projects", "workspaceId", workspace, "limit", 5));
            for (JsonNode project : board.path("results")) {
                if (anchor.equals(project.path("projectSlug").asText())
                        && workspace.equals(project.path("workspaceId").asText())) {
                    var channel = read(persona, channels, mission, MattermostMcpServer.ID, director.id(),
                            "get_channel_by_name",
                            Map.of("team_id", team, "channel_name", anchor));
                    if (team.equals(channel.path("team_id").asText())
                            && anchor.equals(channel.path("name").asText())
                            && "P".equals(channel.path("type").asText())) {
                        return eligible;
                    }
                }
            }
        } catch (RuntimeException | JsonProcessingException unavailable) {
            LOG.warn("Unable to verify mission foundations for {}", anchor);
        }
        return List.of();
    }

    public List<AgentRunRequest> missing(@Body List<AgentRunRequest> requests,
                                         @ExchangeProperty("mission") Mission mission) {
        if (scope.anchor(mission).isEmpty()) {
            return requests;
        }
        var covered = runs.runsByMission(mission.id()).stream()
                .filter(run -> AgentRunStore.isActiveStatus(run.status()))
                .map(AgentRun::personaId)
                .collect(Collectors.toSet());
        return requests.stream().filter(request -> covered.add(request.personaId())).toList();
    }

    private JsonNode read(Persona persona, ToolProfile profile, Mission mission, String server,
                          String invocationId, String name, Map<String, Object> arguments) throws JsonProcessingException {
        var request = ToolExecutionRequest.builder().name(name).arguments(mapper.writeValueAsString(arguments)).build();
        var response = clients.executeTool(persona, profile, mission, server, invocationId, request);
        return response.isError() ? mapper.createObjectNode() : mapper.readTree(response.resultText());
    }
}
