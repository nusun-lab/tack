package us.nusun.tack.example.tool;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import us.nusun.tack.framework.tool.ToolProfileProvider;
import us.nusun.tack.framework.tool.ToolProfile;

import java.util.List;

@ApplicationScoped
public class IntegrationToolProfile implements ToolProfileProvider {
    public static final String ID = "integration";

    private final KaneoMcpServer kaneo;
    private final GiteaMcpServer gitea;

    @Inject
    public IntegrationToolProfile(
            KaneoMcpServer kaneo,
            GiteaMcpServer gitea) {
        this.kaneo = kaneo;
        this.gitea = gitea;
    }

    @Override
    public List<ToolProfile> toolProfiles() {
        return List.of(ToolProfile.builder(ID)
                .mcpServer(kaneo.definition())
                .mcpServer(gitea.definition())
                .allowTools(KaneoMcpServer.ID,
                        "whoami",
                        "list_workspaces",
                        "list_projects",
                        "list_tasks",
                        "search",
                        "get_task",
                        "get_task_by_ticket_id",
                        "get_task_relations",
                        "list_task_comments")
                .allowTools(GiteaMcpServer.ID,
                        "pull_request_write",
                        "search_repos",
                        "list_pull_requests",
                        "pull_request_read",
                        "commit_read")
                .promptGuidance(KaneoWorkGuidance.PROJECT + KaneoWorkGuidance.TASKS + RepositoryWritingGuidance.DISCOVERY + """
                        - Use the exact repository and PR reference. Look up the linked Kaneo ticket if one exists.
                        - Before each merge, compare the current PR diff and validation against the linked task or
                          the golden-path configuration change that produced the PR. Hold a mismatched PR and surface the gap. A correctly scoped partial
                          PR can merge with relevant validation and explicit remaining criteria; omit completion claims.
                          Verify current head, base, mergeability and conflicts.
                          Attempt a merge once for the verified head and base. On a persistent rejection, record the
                          exact PR, head, base and reason. For an outdated branch, ask the author to integrate the latest
                          main into the same contribution branch and rerun checks. Wait for the changed head and validation.
                          A method change, a recreated PR, or an approval comment leaves ancestry unchanged.
                          Use pull_request_write only for normal merges. Stop when Gitea shows the PR closed or merged.
                        """)
                .build());
    }
}
