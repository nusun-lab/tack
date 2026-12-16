package us.nusun.tack.example.tool;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import us.nusun.tack.framework.tool.ToolProfileProvider;
import us.nusun.tack.framework.tool.ToolProfile;

import java.util.List;

@ApplicationScoped
public class DeliveryManagementToolProfile implements ToolProfileProvider {
    public static final String ID = "delivery-management";
    public static final String PLANNING = "delivery-planning";

    private final ObjectMapper mapper;
    private final KaneoMcpServer kaneo;
    private final ScmMcpServer scm;
    private final DeveloperHubToolProfile developerHub;

    @Inject
    public DeliveryManagementToolProfile(
            KaneoMcpServer kaneo,
            ScmMcpServer scm,
            DeveloperHubToolProfile developerHub,
            ObjectMapper mapper) {
        this.mapper = mapper;
        this.kaneo = kaneo;
        this.scm = scm;
        this.developerHub = developerHub;
    }

    @Override
    public List<ToolProfile> toolProfiles() {
        return List.of(
                work(PLANNING).allowTools(KaneoMcpServer.ID, "create_task", "create_label").build(),
                developerHub.addCatalogRead(work(ID))
                        .mcpServer(scm.definition())
                        .allowTools(scm.id(), scm.deliveryReads())
                        .allowTools(KaneoMcpServer.ID, "update_task_status", "update_task_assignee")
                        .rejectToolArguments(KaneoMcpServer.ID, "update_task_status", this::checkPromotion)
                        .build());
    }

    private String checkPromotion(String arguments) {
        try {
            var request = mapper.readTree(arguments);
            if (request != null && "to-do".equals(request.path("status").asText())) {
                return null;
            }
        } catch (JsonProcessingException ignored) {
            return "Supply a valid task ID and to-do status.";
        }
        return "PM promotes ready Stories to to-do. Leave claims and closure to the assignee. "
                + "QA manages Tests and PO manages Epics. Send evidence to the owner.";
    }

    private ToolProfile.Builder work(String id) {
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
