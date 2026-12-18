package us.nusun.tack.example.tool;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import us.nusun.tack.framework.tool.ToolProfileProvider;
import us.nusun.tack.framework.tool.ToolProfile;

import java.util.List;

@ApplicationScoped
public class TeamChatToolProfile implements ToolProfileProvider {
    public static final String ID = "team-chat";

    static final String DISCOVERY = """
            Reuse the team ID or call list_my_channels first. If list_teams is denied, retain that fact. For get_channel_messages choose pagination OR since. Use root_id
            only with a verified parent post in the same channel.
            Reuse verified Mattermost team and channel IDs. Verify the exact Mission ID in the channel purpose.
            Use exact name lookup from the verified project slug when available. If you need to list your
            team's channels, use the recorded purpose to identify the channel for this mission.
            """;

    private final MattermostMcpServer mattermost;

    @Inject
    public TeamChatToolProfile(
            MattermostMcpServer mattermost) {
        this.mattermost = mattermost;
    }

    @Override
    public List<ToolProfile> toolProfiles() {
        return List.of(ToolProfile.builder(ID)
                .mcpServer(mattermost.definition())
                .allowTools(MattermostMcpServer.ID,
                        "get_me",
                        "list_teams",
                        "list_my_channels",
                        "get_channel",
                        "get_channel_by_name",
                        "get_channel_messages",
                        "get_thread",
                        "post_message",
                        "update_message",
                        "get_user",
                        "get_user_by_username")
                .promptGuidance(DISCOVERY + """
                        Read the relevant exchange. Use chat for concise awareness or questions and link durable evidence.
                        """)
                .build());
    }
}
