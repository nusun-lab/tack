package us.nusun.tack.example.tool;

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
    private static final String TASKS = "scaffolder-mcp-extras.list-scaffolder-tasks";
    private static final String TASK_EVENTS = "scaffolder-mcp-extras.get-scaffolder-task-logs";
    private final McpServerDefinition server;
    private final GiteaMcpServer gitea;
    private final GoldenPathArguments goldenPaths;

    public DeveloperHubToolProfile(@ConfigProperty(name = "agent.tool.mcp.developer-hub.url") String url,
                                   GiteaMcpServer gitea, GoldenPathArguments goldenPaths) {
        this.gitea = gitea;
        this.goldenPaths = goldenPaths;
        server = McpServerDefinition.builder(SERVER).url(url).build();
    }

    @Override
    public List<ToolProfile> toolProfiles() {
        return List.of(addReads(ToolProfile.builder(ID)).build(),
                gitea.allowPullRequestWrites(addReads(ToolProfile.builder(GOLDEN_PATHS)))
                        .mcpServer(gitea.definition())
                        .allowTools(GiteaMcpServer.ID, "get_file_contents", "list_pull_requests", "pull_request_read")
                        .allowTools(SERVER, TEMPLATE_METADATA, EXECUTE_TEMPLATE, TASKS, TASK_EVENTS)
                        .allowTool("sandbox", "sandbox_exec")
                        .rejectToolArguments(SERVER, EXECUTE_TEMPLATE, goldenPaths::rejection)
                        .build());
    }

    ToolProfile.Builder addReads(ToolProfile.Builder profile) {
        return profile.mcpServer(server).allowTools(SERVER, QUERY, TECHDOCS);
    }
}
