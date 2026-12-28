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
            Use list_teams with exactly {} only for a missing team ID. It accepts no parameters.
            Skip team and channel discovery when the channel ID is known. Reuse verified Mattermost IDs. Confirm the Mission ID in the channel purpose.
            Invalid channel_id or channel not found? Copy the exact 26-character id from list_my_channels
            for this team and mission. Never guess, insert or delete characters. If that exact ID fails,
            stop chat reads for this activity and use Kaneo or SCM. Retain any denied list_teams result.
            For get_channel_messages choose pagination OR since. Use root_id only with a verified
            parent post in the same channel. Use exact channel name lookup when available.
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
