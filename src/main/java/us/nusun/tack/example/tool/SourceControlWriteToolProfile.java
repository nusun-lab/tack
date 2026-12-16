package us.nusun.tack.example.tool;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import us.nusun.tack.framework.tool.ToolProfileProvider;
import us.nusun.tack.framework.tool.ToolProfile;

import java.util.List;

@ApplicationScoped
public class SourceControlWriteToolProfile implements ToolProfileProvider {
    public static final String ID = "source-control-write";

    private final ScmMcpServer scm;
    private final OpenShiftObservationToolProfile observations;
    private final KaneoMcpServer kaneo;
    private final String contractPreflight;

    @Inject
    public SourceControlWriteToolProfile(
            ScmMcpServer scm, KaneoMcpServer kaneo, OpenShiftObservationToolProfile observations,
            @ConfigProperty(name = "agent.software-team.spectral-rules-url") String spectralRulesUrl) {
        this.contractPreflight = RepositoryWritingGuidance.contractPreflight(spectralRulesUrl);
        this.scm = scm;
        this.observations = observations;
        this.kaneo = kaneo;
    }

    @Override
    public List<ToolProfile> toolProfiles() {
        return List.of(observations.addTo(ToolProfile.builder(ID))
                .mcpServer(scm.definition())
                .mcpServer(kaneo.definition())
                .allowTool(KaneoMcpServer.ID, "get_task")
                .allowTool("sandbox", "sandbox_exec")
                .allowTools(scm.id(), scm.contributionTools())
                .promptGuidance(RepositoryWritingGuidance.REPOSITORY_GUIDANCE + """
                        Advance the selected task in its existing Component checkout. Verify origin against the
                        Component catalog annotation. Keep the verified path, branch, HEAD and last test result.
                        Use small edits and executable HTTP tests. Skip dependency bytecode, JAR searches and
                        framework internals. Resolve uncertainty with a focused test against the running route.
                        For Camel JSON handlers keep rest().openApi() and direct:operationId. To control parsing
                        and errors, use restConfiguration().bindingMode(RestBindingMode.off) before the binding.
                        Read the raw request as InputStream with an ObjectMapper configured with
                        DeserializationFeature.FAIL_ON_TRAILING_TOKENS. Validate before mutation. Catch parse
                        failures and return the contract error. Set HTTP status, declared Content-Type and
                        writeValueAsString output explicitly. Verify filters, malformed and trailing inputs over HTTP.
                        For downstream calls use the JDK HttpClient and the generated host setting. Test with
                        a local fixture. Preserve actual Service access in production.
                        """ + contractPreflight)
                .build());
    }
}
