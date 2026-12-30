package us.nusun.tack.framework.run;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.apache.camel.Body;
import org.apache.camel.Exchange;
import org.apache.camel.ExchangeProperty;
import org.apache.camel.Header;
import us.nusun.tack.framework.persona.PersonaCatalog;
import us.nusun.tack.framework.routine.RoutineCatalog;
import us.nusun.tack.framework.sandbox.PersonaSandboxManager;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

@ApplicationScoped
public class AgentRunAdmissionService {
    public static final String CAPACITY_MAXIMUM_PROPERTY = "agentRunCapacityMaximum";
    public static final String ONE_RUN_PER_PERSONA_PROPERTY = "agentRunOnePerPersona";

    @Inject PersonaCatalog personas;
    @Inject RoutineCatalog routines;
    @Inject AgentRunProjectionManager projections;
    @Inject AgentRunStore agentRuns;
    @Inject PersonaSandboxManager sandboxes;

    private final ConcurrentHashMap<String, CompletableFuture<Void>> admissions = new ConcurrentHashMap<>();

    public List<AgentRunHandle> admitAll(
            @Body List<AgentRunRequest> requests,
            @ExchangeProperty("mission") Mission mission,
            @ExchangeProperty("agentRun") AgentRun parent,
            Exchange exchange) {
        if (mission == null) {
            throw new IllegalArgumentException("AgentRun admission requires mission exchange property");
        }
        return admit(mission, parent, requests, exchange, false);
    }

    public List<AgentRunHandle> admitMission(@Body MissionRequest request, @Header("requestId") String requestedId,
                                             Exchange exchange) {
        if (request == null) {
            throw new IllegalArgumentException("Mission request is required");
        }
        if (request.goal() == null || request.goal().isBlank()) {
            throw new IllegalArgumentException("Mission request missing goal");
        }
        if (request.agentRuns() == null || request.agentRuns().isEmpty()) {
            throw new IllegalArgumentException("Mission request requires at least one AgentRunRequest");
        }

        Mission mission = new Mission(
                requestedId == null || requestedId.isBlank() ? "mission-" + UUID.randomUUID() : requestedId,
                request.goal(),
                List.of(),
                "active",
                Instant.now());
        var handles = admit(mission, null, request.agentRuns(), exchange, true);
        exchange.setProperty("mission", mission);
        return handles;
    }

    private List<AgentRunHandle> admit(Mission mission, AgentRun parent, List<AgentRunRequest> requests,
                                       Exchange exchange, boolean initial) {
        if (requests == null) {
            throw new IllegalArgumentException("AgentRun admission requires AgentRunRequest list");
        }
        // Serialize admission for this ID through publication to the store. OpenShell can take
        // minutes, so do not hold the store monitor while waiting for sandbox readiness.
        var finished = new CompletableFuture<Void>();
        var previous = admissions.put(mission.id(), finished);
        try {
            if (previous != null) {
                previous.join();
            }
            if (initial && agentRuns.getMission(mission.id()) != null) {
                throw new IllegalArgumentException("Mission ID is already in use");
            }
            var runs = requests.stream().map(request -> prepareRun(mission, parent, request)).toList();
            var admitted = oneRunPerPersona(exchange) ? availablePersonas(mission, requests, runs) : runs;
            validateCapacity(mission, admitted.size(), capacityMaximum(exchange));
            for (AgentRun run : admitted) {
                sandboxes.ensureReady(mission, personas.getRequired(run.personaId()), run);
            }
            agentRuns.putMission(mission);
            for (AgentRun run : admitted) {
                run.status(AgentRun.STATUS_ACCEPTED);
                agentRuns.putRun(run);
                projections.recordAccepted(mission, run);
            }
            return admitted.stream().map(AgentRunAdmissionService::acceptedHandle).toList();
        } finally {
            // Wake the next caller even on failed preparation. Never remove its reservation.
            finished.complete(null);
            admissions.remove(mission.id(), finished);
        }
    }

    private List<AgentRun> availablePersonas(Mission mission, List<AgentRunRequest> requests, List<AgentRun> runs) {
        var history = agentRuns.runsByMission(mission.id());
        var covered = new HashSet<String>();
        history.stream().filter(run -> AgentRunStore.isActiveStatus(run.status()))
                .map(AgentRun::personaId).forEach(covered::add);

        var admitted = new ArrayList<AgentRun>();
        for (int index = 0; index < runs.size(); index++) {
            AgentRun run = runs.get(index);
            if (covered.contains(run.personaId())) {
                continue;
            }
            var last = history.stream().filter(previous -> previous.personaId().equals(run.personaId()))
                    .max(Comparator.comparing(AgentRun::startedAt).thenComparing(AgentRun::id));
            String reactivation = requests.get(index).reactivateAfter();
            boolean completed = last.filter(previous -> AgentRun.STATUS_COMPLETE.equals(previous.status())).isPresent();
            if (reactivation == null ? completed : !completed || !reactivation.equals(last.orElseThrow().id())) {
                continue;
            }
            covered.add(run.personaId());
            admitted.add(run);
        }
        return admitted;
    }

    private static boolean oneRunPerPersona(Exchange exchange) {
        return exchange != null && Boolean.TRUE.equals(exchange.getProperty(ONE_RUN_PER_PERSONA_PROPERTY));
    }

    private AgentRun prepareRun(Mission mission, AgentRun parent, AgentRunRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("AgentRun request is required");
        }

        var persona = personas.getRequired(request.personaId());
        if (parent != null && !persona.agentRunStartAssignable()) {
            throw new IllegalArgumentException("Persona is not available for delegated AgentRuns: " + persona.id());
        }
        var routine = routines.getRequired(request.routineId());
        if (request.subroutineId() != null) {
            routine.requireSubroutine(request.subroutineId());
        }

        return new AgentRun(
                "run-" + UUID.randomUUID(),
                mission.id(),
                parent == null ? null : parent.id(),
                request);
    }

    private void validateCapacity(Mission mission, int requested, Integer maximum) {
        if (maximum == null || requested == 0) {
            return;
        }
        if (maximum < 0) {
            throw new IllegalArgumentException(CAPACITY_MAXIMUM_PROPERTY + " must be non-negative");
        }
        int active = agentRuns.activeRunCount(mission.id());
        int remaining = Math.max(0, maximum - active);
        if (requested > remaining) {
            throw new IllegalStateException("Mission " + mission.id() + " active run capacity exceeded: maximum "
                    + maximum + ", active " + active + ", requested " + requested);
        }
    }

    private static Integer capacityMaximum(Exchange exchange) {
        if (exchange == null) {
            return null;
        }
        Object value = exchange.getProperty(CAPACITY_MAXIMUM_PROPERTY);
        if (value == null) {
            value = exchange.getIn().getHeader(CAPACITY_MAXIMUM_PROPERTY);
        }
        if (value == null) {
            return null;
        }
        if (value instanceof Number number) {
            return number.intValue();
        }
        String text = String.valueOf(value);
        if (text.isBlank()) {
            return null;
        }
        return Integer.parseInt(text.trim());
    }

    public Map<String, Object> acceptedMissionResponse(@ExchangeProperty("mission") Mission mission,
                                                       @Body List<AgentRunHandle> handles) {
        boolean withdrawn = agentRuns.releaseIfUnscheduled(mission, handles);
        return Map.of("missionId", mission.id(), "status", withdrawn ? "failed" : "accepted", "agentRuns", handles);
    }

    private static AgentRunHandle acceptedHandle(AgentRun run) {
        return new AgentRunHandle(run.id(), run.missionId(), run.parentAgentRunId(), run.personaId(),
                run.routineId(), run.subroutineId(), AgentRun.STATUS_ACCEPTED);
    }
}
