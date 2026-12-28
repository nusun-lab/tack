package us.nusun.tack.example.tool;

import jakarta.enterprise.context.ApplicationScoped;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import us.nusun.tack.framework.tool.McpServerDefinition;
import us.nusun.tack.framework.tool.ToolProfile;
import us.nusun.tack.framework.tool.ToolProfileProvider;

import java.util.List;
import java.util.Optional;

@ApplicationScoped
public class OpenShiftObservationToolProfile implements ToolProfileProvider {
    public static final String ID = "openshift-observation";
    public static final String SERVER = "openshift";
    private static final List<String> TOOLS = List.of(
            "resources_get", "resources_list", "pods_get", "pods_list_in_namespace");

    static final String RELEASE = """
            Use the verified development namespace on every OpenShift read. Use route.openshift.io/v1 Route
            (spec.host), apps/v1 Deployment, v1 Pod or Service and tekton.dev/v1 PipelineRun or TaskRun.
            Filter TaskRuns by tekton.dev/pipelineRun=<run>. Match clone COMMIT, build IMAGE_DIGEST and
            ready Pod imageID. A restart can leave the Deployment on latest. Use the live Route, never
            an inferred host. Read the API version from the Component Maven pin. The API repository
            and Registry supply the contract. A provider need not serve its OpenAPI file at runtime.
            Retain a denied namespace or operation and change the prerequisite before retrying.
            """;

    private final McpServerDefinition server;

    public OpenShiftObservationToolProfile(
            @ConfigProperty(name = "agent.tool.mcp.openshift.url") String url,
            @ConfigProperty(name = "agent.tool.mcp.openshift.protocol-version") Optional<String> protocolVersion) {
        this.server = McpServerDefinition.builder(SERVER).url(url)
                .protocolVersion(protocolVersion.orElse(null)).build();
    }

    @Override
    public List<ToolProfile> toolProfiles() {
        return List.of(addTo(ToolProfile.builder(ID)).build());
    }

    public ToolProfile.Builder addTo(ToolProfile.Builder profile) {
        return profile.mcpServer(server).allowTools(SERVER, TOOLS.toArray(String[]::new));
    }
}
