package us.nusun.tack.framework.run;

import us.nusun.tack.framework.JsonValues;
import us.nusun.tack.framework.routine.RoutineDefinition;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.Map;

@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public record AgentRunRequest(
        String personaId,
        String routineId,
        String subroutineId,
        Map<String, Object> input,
        String reactivateAfter
) {
    public AgentRunRequest(String personaId, String routineId, Map<String, Object> input) {
        this(personaId, routineId, null, input, null);
    }

    public AgentRunRequest(String personaId, String routineId, String subroutineId, Map<String, Object> input) {
        this(personaId, routineId, subroutineId, input, null);
    }

    public AgentRunRequest {
        if (personaId == null || personaId.isBlank()) {
            throw new IllegalArgumentException("AgentRun request missing personaId");
        }
        if (routineId == null || routineId.isBlank()) {
            throw new IllegalArgumentException("AgentRun request missing routineId");
        }
        personaId = personaId.trim();
        routineId = routineId.trim();
        subroutineId = RoutineDefinition.normalizeSubroutineId(subroutineId);
        input = JsonValues.snapshot(input);
        reactivateAfter = reactivateAfter == null || reactivateAfter.isBlank() ? null : reactivateAfter.strip();
    }
}
