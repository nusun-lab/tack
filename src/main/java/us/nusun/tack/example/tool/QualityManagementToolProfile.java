package us.nusun.tack.example.tool;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import us.nusun.tack.framework.tool.ToolProfileProvider;
import us.nusun.tack.framework.tool.ToolProfile;

import java.util.List;

@ApplicationScoped
public class QualityManagementToolProfile implements ToolProfileProvider {
    public static final String ID = "quality-management";
    public static final String PLANNING = "quality-test-planning";
    public static final String CLAIM = "quality-test-claim";

    private final KaneoMcpServer kaneo;
    private final ScmMcpServer scm;
    private final DeveloperHubToolProfile developerHub;

    @Inject
    public QualityManagementToolProfile(
            KaneoMcpServer kaneo, ScmMcpServer scm, DeveloperHubToolProfile developerHub) {
        this.developerHub = developerHub;
        this.kaneo = kaneo;
        this.scm = scm;
    }

    @Override
    public List<ToolProfile> toolProfiles() {
        return List.of(
                tasks(PLANNING).build(),
                developerHub.addNamedCatalogRead(ToolProfile.builder(CLAIM))
                        .mcpServer(kaneo.definition())
                        .allowTools(KaneoMcpServer.ID, "whoami", "get_task", "get_task_by_ticket_id",
                                "get_task_relations", "list_task_comments", "list_tasks", "update_task_status")
                        .mcpServer(scm.definition())
                        .allowTools(scm.id(), "list_pull_requests", "pull_request_read")
                        .promptGuidance(KaneoWorkGuidance.TASKS + """
                                Resolve the exact source URL from the System catalog entity by name with
                                verbose=true if the owner/repo is unknown or rejected. Never guess paths.
                                List open PRs in the System base repository once. For a match read
                                the PR by number. An empty open list settles the review check.
                                Looking up local branches remotely cannot confirm unpublished work.
                                """)
                        .build(),
                tasks(ID).mcpServer(scm.definition())
                        .allowTools(scm.id(), scm.pullRequestReads())
                        .allowTool(scm.id(), "get_file_contents")
                        .build());
    }

    private ToolProfile.Builder tasks(String id) {
        return ToolProfile.builder(id)
                .mcpServer(kaneo.definition())
                .allowTools(KaneoMcpServer.ID,
                        "whoami",
                        "list_workspaces",
                        "list_projects",
                        "list_workspace_members",
                        "list_tasks",
                        "search",
                        "get_task",
                        "get_task_relations",
                        "list_task_comments",
                        "get_task_by_ticket_id",
                        "create_task",
                        "create_label",
                        "update_task",
                        "update_task_status",
                        "update_task_assignee",
                        "create_task_relation",
                        "create_task_comment")
                .promptGuidance(KaneoWorkGuidance.PROJECT + KaneoWorkGuidance.TASKS
                        + KaneoWorkGuidance.LIFECYCLE + KaneoWorkGuidance.CLASSIFICATION);
    }
}
