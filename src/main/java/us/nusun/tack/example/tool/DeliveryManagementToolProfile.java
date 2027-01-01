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
                work(PLANNING).allowTools(KaneoMcpServer.ID, "create_task", "create_label", "update_task_status")
                        .rejectToolArguments(KaneoMcpServer.ID, "update_task_status", this::checkPromotion)
                        .rejectToolArguments(KaneoMcpServer.ID, "create_task", args -> checkStory(args, "title"))
                        .rejectToolArguments(KaneoMcpServer.ID, "create_label", args -> checkStory(args, "name"))
                        .build(),
                developerHub.addNamedCatalogRead(work(ID))
                        .mcpServer(scm.definition())
                        .allowTools(scm.id(), scm.deliveryReads())
                        .allowTool(KaneoMcpServer.ID, "update_task_assignee")
                        .build());
    }

    private String checkStory(String arguments, String field) {
        try {
            var request = mapper.readTree(arguments);
            if ("title".equals(field) && (request == null || !"planned".equals(request.path("status").asText()))) {
                return "Create the Story with status=planned. Verify its Epic link and qualify it before assignment.";
            }
            String value = request == null ? "" : request.path(field).asText().strip();
            if ("name".equals(field) ? "story".equals(value)
                    : !value.matches("(?is)^(epic|test|defect)\\s*[:–—-].*")) {
                return null;
            }
        } catch (JsonProcessingException ignored) {
            return "Supply valid Kaneo Story arguments.";
        }
        return "PM creates only Stories. Find an existing PO-owned Epic in to-do or in-progress, "
                + "then create a planned Story beneath it with the story label. If none exists, return to onboarding or wait.";
    }

    private String checkEdit(String profile, String arguments) {
        try {
            var request = mapper.readTree(arguments);
            if (request != null && request.isObject() && !request.has("status")
                    && !request.has("userId") && !request.has("assigneeId")
                    && (PLANNING.equals(profile) || !request.has("title"))) {
                return null;
            }
        } catch (JsonProcessingException ignored) {
            return "Supply valid Kaneo task fields.";
        }
        return "Edit existing Story content only. Leave titles to planning. Omit status and assignee fields. "
                + "Use update_task_status in planning and update_task_assignee in delivery flow. Leave claims and closure to engineers.";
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
                .rejectToolArguments(KaneoMcpServer.ID, "update_task", args -> checkEdit(id, args))
                .promptGuidance(KaneoWorkGuidance.PROJECT + KaneoWorkGuidance.TASKS + KaneoWorkGuidance.LIFECYCLE
                        + (ID.equals(id) ? RepositoryWritingGuidance.OWNERSHIP : "") + """
                        - Only create planned Stories under an existing PO-owned Epic. Use a behavior title
                          such as "Story — A visitor can find a record" and create_label name story, color #2563eb.
                          Check existing Epic children before creating. Verify each subtask relation from Epic to Story.
                          Qualify in planning with update_task_status to to-do. Assign separately in flow.
                          Never create an Epic, Test or Defect. A missing Epic belongs to PO.
                        - Keep dependencies acyclic. Repair a relation only after reading its exact ID, direction, and
                          downstream consequences. Verify the corrected graph before promoting work.
                        """);
    }
}
