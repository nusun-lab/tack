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
                        Advance the selected task in its existing component repository.
                        """ + contractPreflight)
                .build());
    }
}
