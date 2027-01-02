package us.nusun.tack.example.tool;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import us.nusun.tack.framework.tool.ToolProfileProvider;
import us.nusun.tack.framework.tool.ToolProfile;

import java.util.List;

@ApplicationScoped
public class ProductOwnershipToolProfile implements ToolProfileProvider {
    public static final String ID = "product-ownership";
    public static final String INBOX_ID = "product-inbox";
    public static final String TRIAGE_ID = "product-defect-triage";
    public static final String ENTRY_ID = "product-entry";
    public static final String EXPERIENCE_ID = "product-experience";
    public static final String OUTLOOK_ID = "product-outlook";
    public static final String EPIC_WORK_ID = "product-epic-work";
    public static final String NEW_EPIC_ID = "product-new-epic";

    private final KaneoMcpServer kaneo;
    private final OpenShiftObservationToolProfile observer;
    private final ScmMcpServer scm;
    private final ObjectMapper mapper;

    @Inject
    public ProductOwnershipToolProfile(
            KaneoMcpServer kaneo, OpenShiftObservationToolProfile observer,
                                       ScmMcpServer scm, ObjectMapper mapper) {
        this.mapper = mapper;
        this.observer = observer;
        this.kaneo = kaneo;
        this.scm = scm;
    }

    @Override
    public List<ToolProfile> toolProfiles() {
        return List.of(
                review(ID).build(),
                ToolProfile.builder(INBOX_ID)
                        .mcpServer(kaneo.definition())
                        .allowTools(KaneoMcpServer.ID, "get_task", "list_tasks", "list_task_comments")
                        .promptGuidance(KaneoWorkGuidance.BOARD)
                        .build(),
                review(TRIAGE_ID)
                        .rejectToolArguments(KaneoMcpServer.ID, "update_task_status", this::triageRejection)
                        .rejectToolArguments(KaneoMcpServer.ID, "update_task", this::triageRejection)
                        .build(),
                observer.addTo(ToolProfile.builder(ENTRY_ID))
                        .mcpServer(scm.definition())
                        .allowTools(scm.id(), "get_file_contents", "list_pull_requests", "pull_request_read")
                        .mcpServer(kaneo.definition())
                        .allowTools(KaneoMcpServer.ID, "get_task", "get_task_relations", "list_task_comments")
                        .promptGuidance(OpenShiftObservationToolProfile.BUILD_NAMESPACE
                                + OpenShiftObservationToolProfile.RESOURCES
                                + OpenShiftObservationToolProfile.POD_CHECK + """
                                Match the Route to the owning service and use spec.host. Resolve
                                the user path and served revision from delivery evidence.
                                """)
                        .build(),
                ToolProfile.builder(EXPERIENCE_ID)
                        .mcpServer(kaneo.definition())
                        .allowTools(KaneoMcpServer.ID, "get_task", "get_task_relations", "list_task_comments",
                                "list_tasks", "create_task_comment")
                        .promptGuidance(BrowserGuidance.VISIT)
                        .allowTool("sandbox", "sandbox_exec")
                        .build(),
                product(OUTLOOK_ID)
                        .rejectToolArguments(KaneoMcpServer.ID, "update_task", this::outlookEdit)
                        .build(),
                profile(EPIC_WORK_ID).allowTool(KaneoMcpServer.ID, "create_label").build(),
                profile(NEW_EPIC_ID)
                        .allowTools(KaneoMcpServer.ID, "create_task", "create_label")
                        .promptGuidance(KaneoWorkGuidance.PROJECT + KaneoWorkGuidance.TASKS
                                + KaneoWorkGuidance.LIFECYCLE + KaneoWorkGuidance.CLASSIFICATION)
                        .build());
    }

    private ToolProfile.Builder review(String id) {
        return profile(id).mcpServer(scm.definition())
                .allowTools(scm.id(), "pull_request_read", "get_file_contents");
    }

    private String triageRejection(String arguments) {
        try {
            var request = mapper.readTree(arguments);
            if (request != null && "done".equalsIgnoreCase(request.path("status").asText().strip())) {
                return "QA closes Defects after retest. Record the disposition and request verification on the Test.";
            }
            return null;
        } catch (JsonProcessingException | IllegalArgumentException invalid) {
            return "Supply the task ID and triage change as a JSON object.";
        }
    }

    private ToolProfile.Builder profile(String id) {
        return product(id).allowTools(KaneoMcpServer.ID,
                "update_task_status", "update_task_assignee", "create_task_relation");
    }

    private String outlookEdit(String arguments) {
        try {
            var request = mapper.readTree(arguments);
            if (request != null && request.isObject() && !request.has("status")
                    && !request.has("assigneeId")) {
                return null;
            }
        } catch (JsonProcessingException | IllegalArgumentException invalid) {
            return "Supply the Epic ID and product outlook as a JSON object.";
        }
        return "Update the Epic outlook only. Leave lifecycle and assignment unchanged.";
    }

    private ToolProfile.Builder product(String id) {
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
                        "update_task",
                        "create_task_comment")
                .promptGuidance(KaneoWorkGuidance.PROJECT + KaneoWorkGuidance.TASKS + KaneoWorkGuidance.LIFECYCLE + """
                        Record acceptance decisions and missing QA evidence on the Epic.
                        Leave Story status and closure decisions to the assigned engineer.
                        """);
    }
}
