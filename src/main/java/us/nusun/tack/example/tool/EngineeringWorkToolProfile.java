package us.nusun.tack.example.tool;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import us.nusun.tack.framework.tool.ToolProfileProvider;
import us.nusun.tack.framework.tool.ToolProfile;

import java.util.List;

@ApplicationScoped
public class EngineeringWorkToolProfile implements ToolProfileProvider {
    public static final String ID = "engineering-work";

    public static final String HANDOFF = "engineering-handoff";
    public static final String RECONCILE = "engineering-reconcile";
    public static final String DIAGNOSIS = "engineering-diagnosis";
    public static final String LIVE = "engineering-live-check";

    private final OpenShiftObservationToolProfile observer;
    private final KaneoMcpServer kaneo;
    private final ScmMcpServer scm;
    private final ObjectMapper mapper;

    @Inject
    public EngineeringWorkToolProfile(
            KaneoMcpServer kaneo, ScmMcpServer scm, OpenShiftObservationToolProfile observer, ObjectMapper mapper) {
        this.mapper = mapper;
        this.observer = observer;
        this.kaneo = kaneo;
        this.scm = scm;
    }

    @Override
    public List<ToolProfile> toolProfiles() {
        return List.of(work(ID).build(),
                ToolProfile.builder(HANDOFF)
                        .mcpServer(kaneo.definition())
                        .allowTools(KaneoMcpServer.ID, "whoami", "get_task",
                                "list_task_comments", "create_task_comment", "update_task_status")
                        .promptGuidance(KaneoWorkGuidance.TASKS + KaneoWorkGuidance.LIFECYCLE + """
                                Use get_task with the opaque taskId from selection. Record the
                                supplied engineering evidence on your assignment only.
                                Check the live owner, status and existing receipt. Cite the verified
                                revision, scope and checks once. Return gaps to engineering.
                                Leave review and integration to the review activity.
                                """)
                        .build(),
                observer.addTo(work(RECONCILE)).denyTool(KaneoMcpServer.ID, "search")
                        .rejectToolArguments(KaneoMcpServer.ID, "update_task_status", this::checkRepair)
                        .build(),
                observer.addTo(ToolProfile.builder(DIAGNOSIS))
                        .allowTool(OpenShiftObservationToolProfile.SERVER, "pods_log")
                        .mcpServer(scm.definition()).allowTools(scm.id(), scm.repositoryReads())
                        .mcpServer(kaneo.definition())
                        .allowTools(KaneoMcpServer.ID, "get_task", "list_task_comments")
                        .allowTool("sandbox", "sandbox_exec")
                        .promptGuidance(OpenShiftObservationToolProfile.RELEASE
                                + RepositoryWritingGuidance.DISCOVERY)
                        .build(),
                observer.addPodReads(ToolProfile.builder(LIVE))
                        .mcpServer(kaneo.definition())
                        .allowTool(KaneoMcpServer.ID, "get_task")
                        .allowTool("sandbox", "sandbox_exec")
                        .promptGuidance(OpenShiftObservationToolProfile.POD_CHECK + BrowserGuidance.JOURNEY)
                        .build());
    }

    private String checkRepair(String arguments) {
        try {
            var request = mapper.readTree(arguments);
            if (request != null && "in-progress".equals(request.path("status").asText())) {
                return null;
            }
        } catch (JsonProcessingException ignored) {
            return "Supply a valid task ID and in-progress status for repair.";
        }
        return "Reconciliation can only return work to in-progress for repair. "
                + "Report the ready release for the live check. Closure follows verification.";
    }

    private ToolProfile.Builder work(String id) {
        return ToolProfile.builder(id)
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
                        + RepositoryWritingGuidance.DISCOVERY
                        + (RECONCILE.equals(id) ? OpenShiftObservationToolProfile.RELEASE : ""));
    }
}
