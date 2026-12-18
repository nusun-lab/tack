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
    public static final String OBSERVATION_ID = "workspace-observation";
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
                developerReview(), teamStatus());
    }

    private ToolProfile teamStatus() {
        return ToolProfile.builder(STATUS_ID)
                .mcpServer(kaneo.definition())
                .mcpServer(mattermost.definition())
                .allowTools(KaneoMcpServer.ID, "list_workspaces", "search", "get_project", "list_tasks",
                        "get_task", "get_task_by_ticket_id", "get_task_relations", "list_task_comments")
                .allowTools(MattermostMcpServer.ID, "list_teams", "list_my_channels", "get_channel_messages", "get_thread")
                .promptGuidance(KaneoWorkGuidance.PROJECT + KaneoWorkGuidance.TASKS + TeamChatToolProfile.DISCOVERY)
                .build();
    }

    private ToolProfile developerReview() {
        return observations.addTo(developerHub.addCatalogRead(ToolProfile.builder(CONTRACT_REVIEW_ID)))
                .mcpServer(kaneo.definition())
                .mcpServer(scm.definition())
                .mcpServer(mattermost.definition())
                .allowTools(KaneoMcpServer.ID, "whoami", "list_workspaces", "search", "get_project", "list_tasks",
                        "get_task", "get_task_by_ticket_id", "get_task_relations", "list_task_comments",
                        "create_task_comment")
                .allowTools(scm.id(), scm.pullRequestReads())
                .allowTool(scm.id(), "get_file_contents")
                .allowTools(MattermostMcpServer.ID, "list_teams", "list_my_channels", "get_thread", "get_channel_messages")
                .promptGuidance(KaneoWorkGuidance.PROJECT + KaneoWorkGuidance.TASKS + """
                        Use create_task_comment only for the independent API review on the mission Epic.
                        """)
                .build();
    }

    private ToolProfile.Builder readonly(String id) {
        return developerHub.addReads(ToolProfile.builder(id))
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
                        + RepositoryWritingGuidance.DISCOVERY + TeamChatToolProfile.DISCOVERY
                        + (OBSERVATION_ID.equals(id) ? """
                        OpenShift access is namespaced. Never list Namespace or omit namespace. Use apps/v1
                        Deployment, v1 Pod or Service, route.openshift.io/v1 Route and tekton.dev/v1 PipelineRun
                        or TaskRun. Keep the verified namespace and any 403. Retry only after access changes.
                        """ : ""));
    }
}
