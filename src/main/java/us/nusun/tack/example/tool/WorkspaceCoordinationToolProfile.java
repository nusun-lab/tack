package us.nusun.tack.example.tool;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import us.nusun.tack.framework.tool.ToolProfileProvider;
import us.nusun.tack.framework.tool.ToolProfile;

import java.util.List;

@ApplicationScoped
public class WorkspaceCoordinationToolProfile implements ToolProfileProvider {
    public static final String PROJECT_ID = "mission-project";
    public static final String ID = "workspace-coordination";
    public static final String ONBOARDING_ID = "team-onboarding";

    private final KaneoMcpServer kaneo;
    private final MattermostMcpServer mattermost;

    @Inject
    public WorkspaceCoordinationToolProfile(
            KaneoMcpServer kaneo,
            MattermostMcpServer mattermost) {
        this.kaneo = kaneo;
        this.mattermost = mattermost;
    }

    @Override
    public List<ToolProfile> toolProfiles() {
        return List.of(ToolProfile.builder(PROJECT_ID)
                .mcpServer(kaneo.definition())
                .allowTools(KaneoMcpServer.ID, "whoami", "list_workspaces", "search",
                        "get_project", "create_project", "update_project", "list_project_columns")
                .promptGuidance(KaneoWorkGuidance.PROJECT)
                .build(), ToolProfile.builder(ID)
                .mcpServer(kaneo.definition())
                .allowTools(KaneoMcpServer.ID, "get_project", "update_project")
                .mcpServer(mattermost.definition())
                .allowTools(MattermostMcpServer.ID,
                        "get_me",
                        "list_teams",
                        "list_my_channels",
                        "get_channel",
                        "get_channel_by_name",
                        "create_channel")
                .promptGuidance(TeamChatToolProfile.DISCOVERY)
                .build(), ToolProfile.builder(ONBOARDING_ID)
                .mcpServer(kaneo.definition())
                .mcpServer(mattermost.definition())
                .allowTools(KaneoMcpServer.ID, "get_project", "list_workspace_members")
                .allowTools(MattermostMcpServer.ID, "get_channel", "get_channel_members", "add_user_to_channel",
                        "get_channel_messages", "post_message", "get_user_by_username", "search_users")
                .promptGuidance("""
                        Use the verified private channel. Resolve exact usernames without the @ prefix.
                        Use a focused user search only if the exact lookup fails. Check Kaneo workspace
                        access if a teammate reports a problem.
                        """)
                .build());
    }
}
