package us.nusun.tack.example.tool;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import us.nusun.tack.framework.tool.ToolProfileProvider;
import us.nusun.tack.framework.tool.ToolProfile;

import java.util.List;

@ApplicationScoped
public class DeliveryManagementToolProfile implements ToolProfileProvider {
    public static final String ID = "delivery-management";
    public static final String PLANNING = "delivery-planning";

    private final KaneoMcpServer kaneo;
    private final ScmMcpServer scm;
    private final DeveloperHubToolProfile developerHub;

    @Inject
    public DeliveryManagementToolProfile(
            KaneoMcpServer kaneo,
            ScmMcpServer scm,
            DeveloperHubToolProfile developerHub) {
        this.kaneo = kaneo;
        this.scm = scm;
        this.developerHub = developerHub;
    }

    @Override
    public List<ToolProfile> toolProfiles() {
        return List.of(planning(PLANNING).build(), developerHub.addCatalogRead(planning(ID))
                .mcpServer(scm.definition())
                .allowTools(scm.id(), scm.deliveryReads())
                .allowTools(KaneoMcpServer.ID, "update_task_status", "update_task_assignee")
                .build());
    }

    private ToolProfile.Builder planning(String id) {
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
                        "create_task_relation",
                        "create_task_comment",
                        "delete_task_relation")
                .promptGuidance(KaneoWorkGuidance.PROJECT + KaneoWorkGuidance.TASKS + KaneoWorkGuidance.LIFECYCLE + KaneoWorkGuidance.CLASSIFICATION + """
                        - Keep dependencies acyclic. Repair a relation only after reading its exact ID, direction, and
                          downstream consequences. Verify the corrected graph before promoting work.
                        """);
    }
}
