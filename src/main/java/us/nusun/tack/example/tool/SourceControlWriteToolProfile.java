package us.nusun.tack.example.tool;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import us.nusun.tack.framework.tool.ToolProfileProvider;
import us.nusun.tack.framework.tool.ToolProfile;

import java.util.List;

@ApplicationScoped
public class SourceControlWriteToolProfile implements ToolProfileProvider {
    public static final String ID = "source-control-write";
    public static final String LOCAL_ID = "component-checkout";

    private final ScmMcpServer scm;
    private final OpenShiftObservationToolProfile observations;
    private final KaneoMcpServer kaneo;

    @Inject
    public SourceControlWriteToolProfile(
            ScmMcpServer scm, KaneoMcpServer kaneo, OpenShiftObservationToolProfile observations) {
        this.scm = scm;
        this.observations = observations;
        this.kaneo = kaneo;
    }

    @Override
    public List<ToolProfile> toolProfiles() {
        return List.of(
                checkout(ID)
                        .allowTools(scm.id(), scm.contributionTools())
                        .promptGuidance(RepositoryWritingGuidance.REPOSITORY_GUIDANCE + RepositoryWritingGuidance.CLIENT_TARGET
                                + OpenShiftObservationToolProfile.RESOURCES)
                        .build(),
                checkout(LOCAL_ID)
                        .allowTools(scm.id(), scm.repositoryReads())
                        .promptGuidance(RepositoryWritingGuidance.CHECKOUT + RepositoryWritingGuidance.BUILD + EDITING
                                + OpenShiftObservationToolProfile.RESOURCES)
                        .build());
    }

    private ToolProfile.Builder checkout(String id) {
        return observations.addTo(ToolProfile.builder(id))
                .mcpServer(scm.definition())
                .mcpServer(kaneo.definition())
                .allowTool(KaneoMcpServer.ID, "get_task")
                .allowTool("sandbox", "sandbox_exec");
    }

    private static final String EDITING = """
            Keep edits and commits local. Leave pushes, forks and PRs to packaging.
            Advance the selected task in its existing Component checkout. Verify origin against the
            Component catalog annotation. Keep the verified path, branch, HEAD and last test result.
            For Camel JSON handlers keep rest().openApi() and direct:operationId. To control parsing
            and errors, use restConfiguration().bindingMode(RestBindingMode.off) before the binding.
            Read the raw request as InputStream with an ObjectMapper configured with
            DeserializationFeature.FAIL_ON_TRAILING_TOKENS. Validate before mutation. Catch parse
            failures and return the contract error. Set HTTP status, declared Content-Type and
            writeValueAsString output explicitly. Verify filters, malformed and trailing inputs over HTTP.
            Use platform-http for extra UI routes. In providers preserve contract dispatch.
            A new test against an unimplemented operation should fail. A mock response, even
            an empty 204, is expected before its direct: route exists. Write that handler
            and rerun the same test before diagnosing dependencies. Preserve the fallback
            for other operations and avoid duplicate provider paths with Rest DSL mappings.
            """;
}
