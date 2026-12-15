package us.nusun.tack.example.tool;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import us.nusun.tack.framework.tool.ToolProfileProvider;
import us.nusun.tack.framework.tool.ToolProfile;

import java.util.List;

@ApplicationScoped
public class EngineeringWorkToolProfile implements ToolProfileProvider {
    public static final String ID = "engineering-work";

    private final KaneoMcpServer kaneo;
    private final ScmMcpServer scm;

    @Inject
    public EngineeringWorkToolProfile(
            KaneoMcpServer kaneo, ScmMcpServer scm) {
        this.kaneo = kaneo;
        this.scm = scm;
    }

    @Override
    public List<ToolProfile> toolProfiles() {
        return List.of(ToolProfile.builder(ID)
                .mcpServer(kaneo.definition())
                .mcpServer(scm.definition())
                .allowTools(KaneoMcpServer.ID,
                        "whoami",
                        "list_workspaces",
                        "list_projects",
                        "list_tasks",
                        "search",
                        "get_task",
                        "get_task_by_ticket_id",
                        "get_task_relations",
                        "list_task_comments",
                        "update_task_status",
                        "create_task_comment")
                .allowTools(scm.id(), scm.pullRequestReads())
                .allowTool(scm.id(), "get_file_contents")
                .promptGuidance(KaneoWorkGuidance.PROJECT + KaneoWorkGuidance.TASKS + KaneoWorkGuidance.LIFECYCLE
                        + RepositoryWritingGuidance.DISCOVERY)
                .build());
    }
}
