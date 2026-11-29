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

    private static final String QUERY = "software-catalog-mcp-extras.query-catalog-entities";
    private static final String TECHDOCS = "techdocs-mcp-extras.retrieve-techdocs-content";
    private final McpServerDefinition server;
    private final ContractFirstScope scope;

    public DeveloperHubToolProfile(@ConfigProperty(name = "agent.tool.mcp.developer-hub.url") String url,
                                   ContractFirstScope scope) {
        this.scope = scope;
        server = McpServerDefinition.builder(SERVER).url(url).build();
    }

    @Override
    public List<ToolProfile> toolProfiles() {
        return List.of(ToolProfile.builder(ID)
                .mcpServer(server)
                .allowTools(SERVER, QUERY, TECHDOCS)
                .guardToolArguments(SERVER, QUERY, scope::catalogQuery)
                .guardToolArguments(SERVER, TECHDOCS, scope::techDocs)
                .build());
    }
}
