package us.nusun.tack.framework.run;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;
import java.util.Map;

@JsonIgnoreProperties(ignoreUnknown = true)
public record MissionRequest(
        String goal,
        List<AgentRunRequest> agentRuns,
        Map<String, String> scope
) {
    public MissionRequest {
        scope = scope == null ? Map.of() : Map.copyOf(scope);
        agentRuns = agentRuns == null ? List.of() : List.copyOf(agentRuns);
    }

    public MissionRequest(String goal, List<AgentRunRequest> agentRuns) {
        this(goal, agentRuns, Map.of());
    }
}
