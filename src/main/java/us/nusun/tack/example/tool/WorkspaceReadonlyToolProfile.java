package us.nusun.tack.example.tool;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import us.nusun.tack.framework.tool.ToolProfileProvider;
import us.nusun.tack.framework.tool.ToolProfile;

import java.util.List;

@ApplicationScoped
public class WorkspaceReadonlyToolProfile implements ToolProfileProvider {
    public static final String ID = "workspace-readonly";
    public static final String STATUS_ID = "team-status";
    public static final String FLOW_ID = "delivery-queue";
    public static final String BACKLOG_ID = "team-backlog";
    public static final String SYSTEM_ID = "system-lookup";
    public static final String VERDICT_ID = "contract-verdict";
    public static final String PLANNING_ID = "team-planning";
    public static final String OBSERVATION_ID = "workspace-observation";
    public static final String RELEASE_ID = "release-observation";
    public static final String UPDATES_ID = "engineering-updates";
    public static final String QUEUE_ID = "integration-queue";
    public static final String DEVELOPER_ID = "developer-orientation";
    public static final String CONTRACT_REVIEW_ID = "developer-contract-review";

    private final KaneoMcpServer kaneo;
    private final ScmMcpServer scm;
    private final MattermostMcpServer mattermost;
    private final OpenShiftObservationToolProfile observations;
    private final DeveloperHubToolProfile developerHub;

    @Inject
    public WorkspaceReadonlyToolProfile(
            KaneoMcpServer kaneo,
            ScmMcpServer scm,
            MattermostMcpServer mattermost,
            OpenShiftObservationToolProfile observations,
            DeveloperHubToolProfile developerHub) {
        this.kaneo = kaneo;
        this.scm = scm;
        this.mattermost = mattermost;
        this.observations = observations;
        this.developerHub = developerHub;
    }

    @Override
    public List<ToolProfile> toolProfiles() {
        return List.of(readonly(ID).build(), observations.addTo(readonly(OBSERVATION_ID)).build(),
                observations.addTo(developerHub.addNamedCatalogRead(ToolProfile.builder(RELEASE_ID)))
                        .mcpServer(scm.definition())
                        .allowTools(scm.id(), scm.deliveryReads())
                        .promptGuidance(DeveloperHubToolProfile.CATALOG_LOOKUP
                                + RepositoryWritingGuidance.DISCOVERY + OpenShiftObservationToolProfile.RELEASE)
                        .build(),
                developerOrientation(), developerReview(), engineeringUpdates(),
                ToolProfile.builder(STATUS_ID)
                        .mcpServer(kaneo.definition())
                        .allowTools(KaneoMcpServer.ID, "get_task", "get_task_relations", "list_task_comments")
                        .mcpServer(mattermost.definition())
                        .allowTools(MattermostMcpServer.ID, "get_channel_messages", "get_thread")
                        .build(),
                ToolProfile.builder(FLOW_ID)
                        .mcpServer(kaneo.definition()).allowTools(KaneoMcpServer.ID, "get_task", "list_tasks")
                        .mcpServer(mattermost.definition()).allowTool(MattermostMcpServer.ID, "get_channel_messages")
                        .promptGuidance(KaneoWorkGuidance.BOARD)
                        .build(),
                developerHub.addNamedCatalogRead(ToolProfile.builder(SYSTEM_ID)).build(),
                ToolProfile.builder(BACKLOG_ID)
                        .mcpServer(kaneo.definition())
                        .allowTools(KaneoMcpServer.ID, "list_workspaces", "search", "list_tasks",
                                "get_task", "get_task_relations")
                        .promptGuidance(KaneoWorkGuidance.PROJECT).build(),
                ToolProfile.builder(QUEUE_ID)
                        .mcpServer(scm.definition()).allowTool(scm.id(), "list_pull_requests")
                        .mcpServer(kaneo.definition()).allowTools(KaneoMcpServer.ID, "whoami", "list_tasks")
                        .promptGuidance("""
                                List open PRs only for verified owner/repo pairs from the catalog,
                                task outputs or existing PR URLs. A missing repository requires
                                discovery. Do not construct variants or interpret a 404 as no PRs.
                                """)
                        .build(),
                ToolProfile.builder(VERDICT_ID)
                        .mcpServer(kaneo.definition()).allowTool(KaneoMcpServer.ID, "list_task_comments").build(),
                teamStatus(PLANNING_ID).mcpServer(scm.definition())
                        .allowTools(scm.id(), "list_pull_requests", "pull_request_read").build());
    }

    private ToolProfile.Builder teamStatus(String id) {
        return ToolProfile.builder(id)
                .mcpServer(kaneo.definition())
                .mcpServer(mattermost.definition())
                .allowTools(KaneoMcpServer.ID, "list_workspaces", "search", "get_project", "list_tasks",
                        "get_task", "get_task_relations", "list_task_comments")
                .allowTools(MattermostMcpServer.ID, "list_teams", "list_my_channels", "get_channel_messages", "get_thread")
                .promptGuidance(KaneoWorkGuidance.PROJECT + KaneoWorkGuidance.TASKS + TeamChatToolProfile.DISCOVERY);
    }

    // Recover a missing source URL by name without reopening project discovery.
    private ToolProfile engineeringUpdates() {
        return developerHub.addNamedCatalogRead(ToolProfile.builder(UPDATES_ID))
                .mcpServer(kaneo.definition())
                .allowTools(KaneoMcpServer.ID, "whoami", "list_tasks", "get_task", "list_task_comments")
                .mcpServer(scm.definition())
                .allowTool(scm.id(), "list_pull_requests")
                .mcpServer(mattermost.definition())
                .allowTools(MattermostMcpServer.ID, "get_channel_messages", "get_thread")
                .promptGuidance("""
                        Use list_tasks with projectId and your assigneeId. Copy the exact owner and
                        repo from a working PR or source URL. If missing or rejected, look up only
                        that catalog entity by kind and name with verbose=true. Retain the full
                        source URL and copy even repeated suffixes verbatim. Never guess aliases.
                        For a pending question read the latest five posts in the known channel once.
                        A prior chat report cannot establish PR status, release readiness or staffing.
                        """)
                .build();
    }

    private ToolProfile developerOrientation() {
        return teamStatus(DEVELOPER_ID)
                .allowTool(KaneoMcpServer.ID, "whoami")
                .mcpServer(scm.definition())
                .allowTool(scm.id(), "list_pull_requests")
                .build();
    }

    private ToolProfile developerReview() {
        return ToolProfile.builder(CONTRACT_REVIEW_ID)
                .mcpServer(kaneo.definition())
                .mcpServer(scm.definition())
                .allowTools(KaneoMcpServer.ID, "get_task",
                        "list_task_comments", "create_task_comment")
                .allowTools(scm.id(), "list_pull_requests", "pull_request_read", "get_file_contents")
                .promptGuidance("""
                        Use the opaque Epic taskId. Verify its project and read comments before reviewing.
                        Read a proposed file from the PR's head repository at the exact head SHA.
                        """)
                .build();
    }

    private ToolProfile.Builder readonly(String id) {
        return developerHub.addDeliveryReads(ToolProfile.builder(id))
                .mcpServer(kaneo.definition())
                .mcpServer(scm.definition())
                .mcpServer(mattermost.definition())
                .allowTools(KaneoMcpServer.ID,
                        "whoami",
                        "list_workspaces",
                        "list_workspace_members",
                        "get_project",
                        "list_project_columns",
                        "list_tasks",
                        "search",
                        "get_task",
                        "get_task_by_ticket_id",
                        "get_task_relations",
                        "list_task_comments",
                        "list_task_activity")
                .allowTools(scm.id(), scm.repositoryReads())
                .allowTools(MattermostMcpServer.ID,
                        "get_me",
                        "list_teams",
                        "list_my_channels",
                        "get_channel",
                        "get_channel_by_name",
                        "get_channel_members",
                        "get_channel_messages",
                        "get_thread",
                        "get_user",
                        "get_user_by_username")
                .promptGuidance(KaneoWorkGuidance.PROJECT + KaneoWorkGuidance.TASKS
                        + DeveloperHubToolProfile.CATALOG_LOOKUP + RepositoryWritingGuidance.DISCOVERY
                        + TeamChatToolProfile.DISCOVERY
                        + (OBSERVATION_ID.equals(id) ? OpenShiftObservationToolProfile.RELEASE : ""));
    }
}
