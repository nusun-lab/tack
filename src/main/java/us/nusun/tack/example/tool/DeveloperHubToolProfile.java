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
    public static final String CONTRACT_AUTHORING = "developer-hub-contract-authoring";

    private static final String QUERY = "software-catalog-mcp-extras.query-catalog-entities";
    private static final String TECHDOCS = "techdocs-mcp-extras.retrieve-techdocs-content";
    private static final String TEMPLATE_METADATA = "scaffolder-mcp-extras.fetch-template-metadata";
    static final String EXECUTE_TEMPLATE = "scaffolder-mcp-extras.execute-template";
    private final McpServerDefinition server;
    private final ContractFirstScope scope;
    private final GoldenPathArguments goldenPaths;

    public DeveloperHubToolProfile(@ConfigProperty(name = "agent.tool.mcp.developer-hub.url") String url,
                                   ContractFirstScope scope, GoldenPathArguments goldenPaths) {
        this.scope = scope;
        this.goldenPaths = goldenPaths;
        server = McpServerDefinition.builder(SERVER).url(url).build();
    }

    @Override
    public List<ToolProfile> toolProfiles() {
        return List.of(ToolProfile.builder(ID)
                .mcpServer(server)
                .allowTools(SERVER, QUERY, TECHDOCS)
                .guardMissionToolArguments(SERVER, QUERY, scope::catalogQuery)
                .guardMissionToolArguments(SERVER, TECHDOCS, scope::techDocs)
                .build(),
                ToolProfile.builder(CONTRACT_AUTHORING)
                        .mcpServer(server)
                        .allowTools(SERVER, QUERY, TEMPLATE_METADATA)
                        .allowTool("sandbox", "sandbox_exec")
                        .guardMissionToolArguments(SERVER, QUERY, scope::catalogQuery)
                        .guardMissionToolArguments(SERVER, TEMPLATE_METADATA, scope::templateMetadata)
                        .build(),
                ToolProfile.builder(GOLDEN_PATHS)
                        .mcpServer(server)
                        .allowTools(SERVER, QUERY, TEMPLATE_METADATA, EXECUTE_TEMPLATE)
                        .allowTool("sandbox", "sandbox_exec")
                        .guardMissionToolArguments(SERVER, QUERY, scope::catalogQuery)
                        .guardMissionToolArguments(SERVER, TEMPLATE_METADATA, scope::templateMetadata)
                        .guardMissionToolArguments(SERVER, EXECUTE_TEMPLATE, goldenPaths::permits)
                        .build());
    }
}
