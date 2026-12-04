package us.nusun.tack.example.tool;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import us.nusun.tack.framework.tool.ToolProfileProvider;
import us.nusun.tack.framework.tool.ToolProfile;

import java.util.List;

@ApplicationScoped
public class QualitySourceControlWriteToolProfile implements ToolProfileProvider {
    public static final String ID = "quality-source-control-write";

    private final GiteaMcpServer gitea;
    private final OpenShiftObservationToolProfile observations;

    @Inject
    public QualitySourceControlWriteToolProfile(
            GiteaMcpServer gitea, OpenShiftObservationToolProfile observations) {
        this.gitea = gitea;
        this.observations = observations;
    }

    @Override
    public List<ToolProfile> toolProfiles() {
        return List.of(observations.addTo(ToolProfile.builder(ID))
                .mcpServer(gitea.definition())
                .allowTool("sandbox", "sandbox_exec")
                .allowTools(GiteaMcpServer.ID,
                        "pull_request_write", "fork_repo",
                        "get_me", "search_repos", "get_repository_tree", "get_dir_contents", "get_file_contents",
                        "list_branches", "list_commits", "get_commit",
                        "list_pull_requests", "pull_request_read")
                .promptGuidance(RepositoryWritingGuidance.REPOSITORY_GUIDANCE + """
                        Keep QA source changes in the component repository for a generated CF-IDP System.
                        If Gitea denies a contribution branch push, use fork_repo with the upstream user and repo
                        to create a native fork in your own account, or reuse your existing fork. Push the same
                        branch to that fork, then open a PR in the upstream repository with head `<login>:<branch>`.
                        Report any denied fork or PR alongside the actual behavioral result for the Test record.
                        """)
                .build());
    }
}
