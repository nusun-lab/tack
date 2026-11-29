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
import us.nusun.tack.example.persona.EthanPersona;
import us.nusun.tack.example.persona.MilesPersona;
import us.nusun.tack.example.persona.QuinnPersona;
import us.nusun.tack.example.routine.ApplicationDeveloperRoutine;
import us.nusun.tack.example.routine.ArchitectRoutine;
import us.nusun.tack.example.routine.ProductOwnerRoutine;
import us.nusun.tack.example.routine.QualityEngineerRoutine;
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
import java.util.stream.StreamSupport;

@ApplicationScoped
public class ContractFirstStaffing {
    private static final Logger LOG = LoggerFactory.getLogger(ContractFirstStaffing.class);
    private static final List<AgentRunRequest> FOUNDATION_ROLES = List.of(
            new AgentRunRequest(EthanPersona.ID, ProductOwnerRoutine.ID, Map.of()),
            new AgentRunRequest("software-team/avery", ArchitectRoutine.ID, Map.of()));
    private static final List<AgentRunRequest> DELIVERY_ROLES = List.of(
            new AgentRunRequest(MilesPersona.ID, ApplicationDeveloperRoutine.ID, Map.of()),
            new AgentRunRequest(QuinnPersona.ID, QualityEngineerRoutine.ID, Map.of()));

    private final ContractFirstScope scope;
    private final AgentRunStore runs;
    private final PersonaCatalog personas;
    private final McpClientFactory clients;
    private final ObjectMapper mapper;
    private final String workspace;
    private final String team;
    private final ToolProfile projects;
    private final ToolProfile channels;
    private final ToolProfile source;

    public ContractFirstStaffing(ContractFirstScope scope, AgentRunStore runs, PersonaCatalog personas,
                                  McpClientFactory clients, ObjectMapper mapper,
                                  KaneoMcpServer kaneo, MattermostMcpServer mattermost, GiteaMcpServer gitea,
                                  @ConfigProperty(name = "agent.cf-idp.kaneo-workspace") String workspace,
                                  @ConfigProperty(name = "agent.cf-idp.mattermost-team") String team) {
        this.scope = scope;
        this.runs = runs;
        this.personas = personas;
        this.clients = clients;
        this.mapper = mapper;
        this.workspace = workspace;
        this.team = team;
        this.projects = ToolProfile.builder("cf-idp-staffing-projects").mcpServer(kaneo.definition())
                .allowTools(KaneoMcpServer.ID, "search", "whoami", "list_tasks").build();
        this.channels = ToolProfile.builder("cf-idp-foundation-channels").mcpServer(mattermost.definition())
                .allowTool(MattermostMcpServer.ID, "get_channel_by_name").build();
        this.source = ToolProfile.builder("cf-idp-staffing-source").mcpServer(gitea.definition())
                .allowTool(GiteaMcpServer.ID, "get_file_contents").build();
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
        var activePersonas = active.stream().map(AgentRun::personaId).collect(Collectors.toSet());
        long openings = Math.max(0, capacity - active.size());
        var foundations = FOUNDATION_ROLES.stream().filter(request -> !activePersonas.contains(request.personaId()))
                .limit(openings).toList();
        var delivery = DELIVERY_ROLES.stream().filter(request -> !activePersonas.contains(request.personaId()))
                .limit(openings).toList();
        var eligible = foundations.isEmpty() ? delivery : foundations;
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
                    if (foundations.isEmpty()) {
                        String projectId = project.path("projectId").asText(project.path("id").asText());
                        return deliveryReady(persona, mission, director.id(), projectId) ? delivery : List.of();
                    }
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
            LOG.warn("Unable to verify mission staffing prerequisites for {}", anchor);
        }
        return List.of();
    }

    private boolean deliveryReady(Persona director, Mission mission, String invocationId, String projectId)
            throws JsonProcessingException {
        String system = scope.system(mission);
        // Only the managed handoff can record a reviewed Component source revision in this file.
        var revision = read(director, source, mission, GiteaMcpServer.ID, invocationId, "get_file_contents",
                Map.of("owner", "agent", "repo", system + "-system", "ref", "main",
                        "path", "components/" + system + "-app/source-dev.yaml"));
        if (projectId.isBlank() || !"file".equals(revision.path("type").asText())
                || !revision.path("sha").asText().matches("[a-f0-9]{40}")) {
            return false;
        }

        String owner = read(personas.getRequired(EthanPersona.ID), projects, mission, KaneoMcpServer.ID,
                invocationId, "whoami", Map.of()).path("id").asText();
        if (owner.isBlank()) {
            return false;
        }
        for (String status : List.of("to-do", "in-progress")) {
            var work = read(director, projects, mission, KaneoMcpServer.ID, invocationId, "list_tasks",
                    Map.of("projectId", projectId, "assigneeId", owner, "status", status, "limit", 10));
            for (JsonNode column : work.path("data").path("columns")) {
                for (JsonNode task : column.path("tasks")) {
                    if (status.equals(task.path("status").asText()) && owner.equals(task.path("assigneeId").asText())
                            && StreamSupport.stream(task.path("labels").spliterator(), false)
                            .anyMatch(label -> "epic".equals(label.path("name").asText()))) {
                        return true;
                    }
                }
            }
        }
        return false;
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
