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

    private final GiteaMcpServer gitea;
    private final KaneoMcpServer kaneo;
    private final OpenShiftObservationToolProfile observations;

    @Inject
    public QualitySourceControlWriteToolProfile(
            GiteaMcpServer gitea, KaneoMcpServer kaneo, OpenShiftObservationToolProfile observations) {
        this.gitea = gitea;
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
                .mcpServer(gitea.definition())
                .allowTool("sandbox", "sandbox_exec")
                .allowTools(GiteaMcpServer.ID,
                        "pull_request_write", "repo_write",
                        "get_me", "search_repos", "get_repository_tree", "get_dir_contents", "get_file_contents",
                        "branch_read", "commit_read",
                        "list_pull_requests", "pull_request_read")
                .promptGuidance(RepositoryWritingGuidance.REPOSITORY_GUIDANCE + """
                        Keep QA source changes in the component repository for a generated CF-IDP System.
                        If Gitea denies a contribution branch push, use repo_write with method fork and the upstream
                        owner and repo, or reuse your existing fork. Push the same
                        branch to that fork, then open a PR in the upstream repository with head `<login>:<branch>`.
                        Report any denied fork or PR alongside the actual behavioral result for the Test record.
                        """);
    }
}
