package us.nusun.tack.example.tool;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import us.nusun.tack.framework.tool.ToolProfileProvider;
import us.nusun.tack.framework.tool.ToolProfile;

import java.util.List;

@ApplicationScoped
public class ArchitectSourceControlWriteToolProfile implements ToolProfileProvider {
    public static final String ID = "architect-source-control-write";
    public static final String SANDBOX_SERVER = "sandbox";
    public static final String SANDBOX_EXEC = "sandbox_exec";

    private final ScmMcpServer scm;
    private final KaneoMcpServer kaneo;
    private final OpenShiftObservationToolProfile observations;

    @Inject
    public ArchitectSourceControlWriteToolProfile(
            ScmMcpServer scm, KaneoMcpServer kaneo, OpenShiftObservationToolProfile observations) {
        this.scm = scm;
        this.kaneo = kaneo;
        this.observations = observations;
    }

    @Override
    public List<ToolProfile> toolProfiles() {
        return List.of(observations.addTo(ToolProfile.builder(ID))
                .mcpServer(scm.definition())
                .mcpServer(kaneo.definition())
                .allowTool(KaneoMcpServer.ID, "get_task")
                .allowTool(SANDBOX_SERVER, SANDBOX_EXEC)
                .allowTools(scm.id(), scm.authoringTools())
                .promptGuidance(RepositoryWritingGuidance.REPOSITORY_GUIDANCE + RepositoryWritingGuidance.BUILD
                        + OpenShiftObservationToolProfile.BUILD_NAMESPACE
                        + OpenShiftObservationToolProfile.RESOURCES + """
                        Use the exact repository reference from the catalog or golden-path output. Make source
                        repairs through the existing repository's PR workflow. A missing scaffold or delivery
                        definition is platform provisioning work for the golden-path activity. Do not use shell
                        or SCM writes to create repositories or handwrite their initial delivery configuration.
                        """)
                .build());
    }
}
