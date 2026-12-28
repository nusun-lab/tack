package us.nusun.tack.example.tool;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import us.nusun.tack.framework.tool.ToolProfileProvider;
import us.nusun.tack.framework.tool.ToolProfile;

import java.util.List;

@ApplicationScoped
public class ProductOwnershipToolProfile implements ToolProfileProvider {
    public static final String ID = "product-ownership";
    public static final String EXPERIENCE_ID = "product-experience";
    public static final String EPIC_WORK_ID = "product-epic-work";
    public static final String NEW_EPIC_ID = "product-new-epic";

    private final KaneoMcpServer kaneo;
    private final OpenShiftObservationToolProfile observer;
    private final ScmMcpServer scm;

    @Inject
    public ProductOwnershipToolProfile(
            KaneoMcpServer kaneo, OpenShiftObservationToolProfile observer, ScmMcpServer scm) {
        this.observer = observer;
        this.kaneo = kaneo;
        this.scm = scm;
    }

    @Override
    public List<ToolProfile> toolProfiles() {
        return List.of(
                profile(ID).mcpServer(scm.definition())
                        .allowTools(scm.id(), "pull_request_read", "get_file_contents").build(),
                observer.addTo(ToolProfile.builder(EXPERIENCE_ID))
                        .mcpServer(kaneo.definition())
                        .allowTools(KaneoMcpServer.ID, "get_task", "get_task_relations", "list_task_comments",
                                "get_task_by_ticket_id", "list_tasks", "create_task_comment")
                        .promptGuidance(OpenShiftObservationToolProfile.RELEASE + BrowserGuidance.JOURNEY)
                        .allowTool("sandbox", "sandbox_exec")
                        .build(),
                profile(EPIC_WORK_ID).allowTool(KaneoMcpServer.ID, "create_label").build(),
                profile(NEW_EPIC_ID)
                        .allowTools(KaneoMcpServer.ID, "create_task", "create_label")
                        .promptGuidance(KaneoWorkGuidance.PROJECT + KaneoWorkGuidance.TASKS
                                + KaneoWorkGuidance.LIFECYCLE + KaneoWorkGuidance.CLASSIFICATION)
                        .build());
    }

    private ToolProfile.Builder profile(String id) {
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
                        "get_task_by_ticket_id",
                        "get_task_relations",
                        "list_task_comments",
                        "update_task",
                        "update_task_status",
                        "update_task_assignee",
                        "create_task_relation",
                        "create_task_comment")
                .promptGuidance(KaneoWorkGuidance.PROJECT + KaneoWorkGuidance.TASKS + KaneoWorkGuidance.LIFECYCLE);
    }
}
