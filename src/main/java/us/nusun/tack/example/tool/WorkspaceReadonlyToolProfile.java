package us.nusun.tack.example.tool;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import us.nusun.tack.framework.tool.ToolProfileProvider;
import us.nusun.tack.framework.tool.ToolProfile;

import java.util.List;

@ApplicationScoped
public class WorkspaceReadonlyToolProfile implements ToolProfileProvider {
    public static final String ID = "workspace-readonly";
    public static final String QA_ORIENTATION_ID = "qa-workspace-readonly";

    private final KaneoMcpServer kaneo;
    private final GiteaMcpServer gitea;
    private final MattermostMcpServer mattermost;
    private final OpenShiftObservationToolProfile observations;
    private final DeveloperHubToolProfile developerHub;

    @Inject
    public WorkspaceReadonlyToolProfile(
            KaneoMcpServer kaneo,
            GiteaMcpServer gitea,
            MattermostMcpServer mattermost,
            OpenShiftObservationToolProfile observations,
            DeveloperHubToolProfile developerHub) {
        this.kaneo = kaneo;
        this.gitea = gitea;
        this.mattermost = mattermost;
        this.observations = observations;
        this.developerHub = developerHub;
    }

    @Override
    public List<ToolProfile> toolProfiles() {
        return List.of(readonly(ID).build(), observations.addTo(readonly(QA_ORIENTATION_ID)).build());
    }

    private ToolProfile.Builder readonly(String id) {
        return developerHub.addReads(ToolProfile.builder(id).maxToolCalls(10))
                .mcpServer(kaneo.definition())
                .mcpServer(gitea.definition())
                .mcpServer(mattermost.definition())
                .allowTools(KaneoMcpServer.ID,
                        "whoami",
                        "list_workspaces",
                        "list_workspace_members",
                        "list_projects",
                        "get_project",
                        "list_project_columns",
                        "list_tasks",
                        "search",
                        "get_task",
                        "get_task_by_ticket_id",
                        "get_task_relations",
                        "list_task_comments",
                        "list_task_activity")
                .allowTools(GiteaMcpServer.ID,
                        "get_me",
                        "search_repos",
                        "get_repository_tree",
                        "get_dir_contents",
                        "get_file_contents",
                        "list_branches",
                        "list_commits",
                        "get_commit",
                        "list_pull_requests",
                        "pull_request_read")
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
                        + RepositoryWritingGuidance.DISCOVERY + TeamChatToolProfile.DISCOVERY);
    }
}
