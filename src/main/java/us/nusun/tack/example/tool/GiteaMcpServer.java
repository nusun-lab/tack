package us.nusun.tack.example.tool;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import us.nusun.tack.framework.tool.McpServerDefinition;
import us.nusun.tack.framework.tool.ToolProfile;

@ApplicationScoped
public class GiteaMcpServer {
    public static final String ID = "gitea";

    private final McpServerDefinition definition;
    private final GiteaPullRequests pullRequests;

    @Inject
    public GiteaMcpServer(@ConfigProperty(name = "agent.tool.mcp.gitea.url", defaultValue = "") String url,
                          GiteaPullRequests pullRequests) {
        this.pullRequests = pullRequests;
        this.definition = McpServerDefinition.builder(ID)
                .url(url)
                .transportType("streamableHttp")
                .authHeaderName("Authorization")
                .authHeaderValueFormat("token %s")
                .build();
    }

    public ToolProfile.Builder allowPullRequestWrites(
            ToolProfile.Builder profile) {
        return profile.allowTool(ID, "pull_request_write")
                .rejectToolArguments(ID, "pull_request_write", pullRequests::rejection);
    }

    public McpServerDefinition definition() {
        return definition;
    }
}
