package us.nusun.tack.example.tool;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import us.nusun.tack.framework.tool.ToolProfileProvider;
import us.nusun.tack.framework.tool.ToolProfile;

import java.util.List;

@ApplicationScoped
public class QualitySourceControlWriteToolProfile implements ToolProfileProvider {
    public static final String ID = "quality-source-control-write";
    public static final String TEST_EXECUTION_ID = "quality-test-execution";

    private final ScmMcpServer scm;
    private final KaneoMcpServer kaneo;
    private final OpenShiftObservationToolProfile observations;

    @Inject
    public QualitySourceControlWriteToolProfile(
            ScmMcpServer scm, KaneoMcpServer kaneo, OpenShiftObservationToolProfile observations) {
        this.scm = scm;
        this.kaneo = kaneo;
        this.observations = observations;
    }

    @Override
    public List<ToolProfile> toolProfiles() {
        return List.of(
                sourceControl(ID).build(),
                sourceControl(TEST_EXECUTION_ID)
                        .mcpServer(kaneo.definition())
                        .allowTools(KaneoMcpServer.ID, "create_task_comment", "update_task_status")
                        .build());
    }

    private ToolProfile.Builder sourceControl(String id) {
        return observations.addTo(ToolProfile.builder(id))
                .mcpServer(scm.definition())
                .allowTool("sandbox", "sandbox_exec")
                .allowTools(scm.id(), scm.contributionTools())
                .promptGuidance(RepositoryWritingGuidance.REPOSITORY_GUIDANCE + """
                        Keep QA source changes in the component repository for a generated CF-IDP System.
                        If a contribution branch push is denied, reuse your existing fork or request a fork
                        of the verified upstream repository with the available fork tool. Push the same
                        branch to that fork, then open a PR in the upstream repository with head `<login>:<branch>`.
                        Report any denied fork or PR alongside the actual behavioral result for the Test record.
                        """);
    }
}
