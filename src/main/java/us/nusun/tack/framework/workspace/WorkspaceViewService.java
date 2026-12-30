package us.nusun.tack.framework.workspace;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Named;
import us.nusun.tack.framework.inference.InFlightReplyManager;
import us.nusun.tack.framework.inference.lane.InferenceLaneRegistry;
import us.nusun.tack.framework.persona.PersonaCatalog;
import us.nusun.tack.framework.profiler.RunTimeline;
import us.nusun.tack.framework.routine.RoutineCatalog;
import us.nusun.tack.framework.tool.ToolProfileRegistry;
import us.nusun.tack.framework.run.AgentRunProjection;
import us.nusun.tack.framework.inference.lane.InferenceLaneDefinition;
import us.nusun.tack.framework.persona.PersonaView;
import us.nusun.tack.framework.routine.RoutineDefinition;
import us.nusun.tack.framework.tool.ToolProfileView;
import us.nusun.tack.framework.run.ProjectionStore;

import java.util.List;
import java.util.Map;

@ApplicationScoped
@Named("workspaceViewService")
public class WorkspaceViewService {
    private final List<PersonaView> personas;
    private final List<RoutineDefinition> routines;
    private final List<InferenceLaneDefinition> lanes;
    private final List<ToolProfileView> toolProfiles;
    private final ProjectionStore projections;
    private final InFlightReplyManager replies;
    private final RunTimeline timeline;

    public WorkspaceViewService(PersonaCatalog personas, RoutineCatalog routines, InferenceLaneRegistry lanes,
                                ToolProfileRegistry toolProfiles, ProjectionStore projections, InFlightReplyManager replies,
                                RunTimeline timeline) {
        this.personas = personas.views();
        this.routines = routines.all();
        this.lanes = lanes.allLanes();
        this.toolProfiles = toolProfiles.views();
        this.projections = projections;
        this.replies = replies;
        this.timeline = timeline;
    }

    public WorkspaceView view() {
        return new WorkspaceView(personas, routines, lanes, toolProfiles, projections.all(), replies.outstanding(),
                timeline.sleepMillisByRun());
    }

    public record WorkspaceView(
            List<PersonaView> personas,
            List<RoutineDefinition> routines,
            List<InferenceLaneDefinition> inferenceLanes,
            List<ToolProfileView> toolProfiles,
            List<AgentRunProjection> agentRunProjections,
            List<InFlightReplyManager.Outstanding> outstandingRequests,
            Map<String, Long> sleepMillisByRun
    ) {}
}
