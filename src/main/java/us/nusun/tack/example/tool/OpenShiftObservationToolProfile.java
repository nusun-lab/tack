package us.nusun.tack.example.tool;

import jakarta.enterprise.context.ApplicationScoped;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import us.nusun.tack.framework.tool.McpServerDefinition;
import us.nusun.tack.framework.tool.ToolProfile;
import us.nusun.tack.framework.tool.ToolProfileProvider;

import java.util.List;

@ApplicationScoped
public class OpenShiftObservationToolProfile implements ToolProfileProvider {
    public static final String ID = "openshift-observation";
    public static final String SERVER = "openshift";
    private static final List<String> TOOLS = List.of(
            "resources_get", "resources_list", "pods_get", "pods_list_in_namespace");

    private final McpServerDefinition server;
    private final ContractFirstScope scope;

    public OpenShiftObservationToolProfile(
            @ConfigProperty(name = "agent.tool.mcp.openshift.url") String url, ContractFirstScope scope) {
        this.server = McpServerDefinition.builder(SERVER).url(url).build();
        this.scope = scope;
    }

    @Override
    public List<ToolProfile> toolProfiles() {
        return List.of(addTo(ToolProfile.builder(ID)).build());
    }

    public ToolProfile.Builder addTo(ToolProfile.Builder profile) {
        profile.mcpServer(server);
        for (String tool : TOOLS) {
            profile.allowTool(SERVER, tool).guardMissionToolArguments(SERVER, tool, scope::runtimeQuery);
        }
        return profile;
    }
}
