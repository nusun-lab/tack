package us.nusun.tack.example.tool;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import us.nusun.tack.framework.tool.ToolProfileProvider;
import us.nusun.tack.framework.tool.ToolProfile;

import java.util.List;

@ApplicationScoped
public class TeamChatToolProfile implements ToolProfileProvider {
    public static final String ID = "team-chat";

    public static final String CHANNEL = "mission-channel";
    static final String DISCOVERY = KaneoWorkGuidance.DEFECT_HANDOFF + """
            Posts are dated leads. Check current work in its system of record. Only the current
            roster establishes who's active. Earlier absences and assignment forecasts can expire.
            Use list_teams with exactly {} only for a missing team ID. It accepts no parameters.
            Reuse the verified private channel with this Mission ID in its purpose.
            If missing or inaccessible, leave the update pending for PM onboarding.
            Never substitute a public channel, direct message or another project's channel.
            Invalid channel_id or channel not found? Copy the exact 26-character id from list_my_channels
            for this team and mission. Never guess, insert or delete characters. If that exact ID fails,
            stop chat reads for this activity and use Kaneo or SCM. Retain any denied list_teams result.
            For get_channel_messages choose pagination OR since. To reply to a thread use its
            original top-level post ID as root_id. A reply's own ID is invalid. Omit root_id for
            a new topic. Use exact channel name lookup when available.
            """;

    private final MattermostMcpServer mattermost;

    @Inject
    public TeamChatToolProfile(
            MattermostMcpServer mattermost) {
        this.mattermost = mattermost;
    }

    @Override
    public List<ToolProfile> toolProfiles() {
        return List.of(ToolProfile.builder(CHANNEL)
                .mcpServer(mattermost.definition())
                .allowTools(MattermostMcpServer.ID, "get_channel_messages", "get_thread", "post_message")
                .promptGuidance("""
                        Use the verified private mission channel ID only. Missing or inaccessible
                        channel goes to onboarding. For a reply use the top-level post as root_id.
                        Send at most one short update. A successful post ends this activity.
                        """)
                .build(), ToolProfile.builder(ID)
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
                        "get_user",
                        "get_user_by_username")
                .promptGuidance(DISCOVERY + """
                        Use at most three short sentences in post_message. Lead with the change or question,
                        name the next owner and action if needed, and give one relevant ticket or PR link.
                        Keep verification lists, identifiers, status recaps and internal reasoning out of chat.
                        A successful post finishes the handoff. Never resend it for wording changes.
                        The act report format applies only to your final response after the tool returns.
                        """)
                .build());
    }
}
