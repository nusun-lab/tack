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

    static final String POD_CHECK = """
            Use the OpenShift tools with the verified namespace. Recover a missing or stale Pod
            name once with pods_list_in_namespace. Match the ready imageID to the build digest.
            If evidence is missing, report it. Never guess names or search the sandbox for credentials.
            """;

    static final String BUILD_NAMESPACE = """
            For a missing development namespace, read catalog-info.yaml on main in the
            Component or System repo. Follow its contract-first-idp.github.io/domain-org
            and domain-repo annotations to catalog-info.yaml on main in the Domain repo.
            Read spec.environments.build and look up that key in spec.environments.definitions.
            Append its namespaceSuffix verbatim to the System name (without kind or namespace).
            Pass the result as namespace on every resource read. Never list namespaces.
            A 403 with a missing or wrong namespace says nothing about access to this System.
            """;

    static final String RESOURCES = """
            Use route.openshift.io/v1 Route
            (spec.host), apps/v1 Deployment, v1 Pod or Service and tekton.dev/v1 PipelineRun or TaskRun.
            Always supply the verified namespace, including on list calls.
            """;

    static final String RELEASE = POD_CHECK + BUILD_NAMESPACE + RESOURCES + """
            Keep one receipt per Component. Select its PipelineRun by repository and merged revision.
            Filter TaskRuns by tekton.dev/pipelineRun=<run>. Match clone COMMIT to that revision and
            build IMAGE_DIGEST to that Component's ready Pod imageID. Another service's successful
            build proves nothing about this one. Report the consumed API's Registry artifact version
            from the service Maven pin, separately from the API project's own version or OpenAPI info.version.
            A mutable Deployment tag alone proves neither a mismatch nor a need to rebuild.
            Use the live Route, never an inferred host. The API repository and Registry
            supply the contract. A provider need not serve its OpenAPI file at runtime.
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
        return List.of(addTo(ToolProfile.builder(ID)).promptGuidance(POD_CHECK + RESOURCES).build());
    }

    public ToolProfile.Builder addTo(ToolProfile.Builder profile) {
        return addPodReads(addResourceReads(profile));
    }

    ToolProfile.Builder addPodReads(ToolProfile.Builder profile) {
        return profile.mcpServer(server).allowTools(SERVER, "pods_get", "pods_list_in_namespace");
    }

    ToolProfile.Builder addResourceGet(ToolProfile.Builder profile) {
        return profile.mcpServer(server).allowTool(SERVER, "resources_get");
    }

    ToolProfile.Builder addResourceReads(ToolProfile.Builder profile) {
        return addResourceGet(profile).allowTool(SERVER, "resources_list");
    }
}
