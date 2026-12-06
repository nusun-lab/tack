package us.nusun.tack.example.tool;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import us.nusun.tack.framework.tool.ToolProfileProvider;
import us.nusun.tack.framework.tool.ToolProfile;

import java.util.List;

@ApplicationScoped
public class SourceControlWriteToolProfile implements ToolProfileProvider {
    public static final String ID = "source-control-write";

    private final GiteaMcpServer gitea;
    private final OpenShiftObservationToolProfile observations;
    private final KaneoMcpServer kaneo;

    @Inject
    public SourceControlWriteToolProfile(
            GiteaMcpServer gitea, KaneoMcpServer kaneo, OpenShiftObservationToolProfile observations) {
        this.gitea = gitea;
        this.observations = observations;
        this.kaneo = kaneo;
    }

    @Override
    public List<ToolProfile> toolProfiles() {
        return List.of(observations.addTo(ToolProfile.builder(ID))
                .mcpServer(gitea.definition())
                .mcpServer(kaneo.definition())
                .allowTool(KaneoMcpServer.ID, "get_task")
                .allowTool("sandbox", "sandbox_exec")
                .allowTools(GiteaMcpServer.ID,
                        "pull_request_write",
                        "get_me", "search_repos", "repo_write", "get_repository_tree", "get_dir_contents", "get_file_contents",
                        "branch_read", "commit_read",
                        "list_pull_requests", "pull_request_read")
                .promptGuidance(RepositoryWritingGuidance.REPOSITORY_GUIDANCE + """
                        Advance the selected task in its existing component repository.
                        """)
                .build());
    }
}
