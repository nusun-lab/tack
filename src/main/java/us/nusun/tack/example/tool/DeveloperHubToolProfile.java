package us.nusun.tack.example.tool;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.enterprise.context.ApplicationScoped;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import us.nusun.tack.framework.tool.McpServerDefinition;
import us.nusun.tack.framework.tool.ToolProfile;
import us.nusun.tack.framework.tool.ToolProfileProvider;

import java.util.List;

@ApplicationScoped
public class DeveloperHubToolProfile implements ToolProfileProvider {
    public static final String ID = "developer-hub-discovery";
    public static final String SERVER = "developer-hub";
    public static final String GOLDEN_PATHS = "developer-hub-golden-paths";

    private static final String QUERY = "software-catalog-mcp-extras.query-catalog-entities";
    private static final String TECHDOCS = "techdocs-mcp-extras.retrieve-techdocs-content";
    private static final String TEMPLATE_METADATA = "scaffolder-mcp-extras.fetch-template-metadata";
    private static final String EXECUTE_TEMPLATE = "scaffolder-mcp-extras.execute-template";
    private final McpServerDefinition server;
    private final ScmMcpServer scm;
    private final OpenShiftObservationToolProfile observations;
    private final MattermostMcpServer mattermost;
    private final ObjectMapper mapper;

    public DeveloperHubToolProfile(@ConfigProperty(name = "agent.tool.mcp.developer-hub.url") String url,
                                   ScmMcpServer scm, OpenShiftObservationToolProfile observations,
                                   MattermostMcpServer mattermost, ObjectMapper mapper) {
        this.scm = scm;
        this.observations = observations;
        this.mattermost = mattermost;
        this.mapper = mapper;
        server = McpServerDefinition.builder(SERVER).url(url).build();
    }

    @Override
    public List<ToolProfile> toolProfiles() {
        return List.of(addReads(ToolProfile.builder(ID)).build(),
                observations.addTo(addReads(ToolProfile.builder(GOLDEN_PATHS)))
                        .mcpServer(scm.definition())
                        .allowTools(scm.id(), scm.mergeTools())
                        .mcpServer(mattermost.definition())
                        .allowTools(scm.id(), scm.provisioningReads())
                        .allowTools(MattermostMcpServer.ID, "list_teams", "get_channel_by_name", "post_message")
                        .allowTools(SERVER, TEMPLATE_METADATA, EXECUTE_TEMPLATE)
                        .allowTool("sandbox", "sandbox_exec")
                        .rejectToolArguments(SERVER, EXECUTE_TEMPLATE, this::credentialsRejection)
                        .build());
    }

    private String credentialsRejection(String arguments) {
        try {
            var request = mapper.readTree(arguments);
            if (request == null || !request.isObject()) {
                return "Supply a native scaffolder request object.";
            }
            return request.has("secrets")
                    ? "Use the platform's configured credentials. Caller-supplied scaffolder secrets are disabled."
                    : null;
        } catch (JsonProcessingException | IllegalArgumentException invalid) {
            return "Supply a native scaffolder request object.";
        }
    }

    ToolProfile.Builder addReads(ToolProfile.Builder profile) {
        return addCatalogRead(profile).allowTool(SERVER, TECHDOCS);
    }

    ToolProfile.Builder addCatalogRead(ToolProfile.Builder profile) {
        return profile.mcpServer(server).allowTool(SERVER, QUERY);
    }
}
