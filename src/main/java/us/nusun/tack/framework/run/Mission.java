package us.nusun.tack.framework.run;

import java.time.Instant;
import java.util.List;
import java.util.Map;

public record Mission(
        String id,
        String goal,
        List<String> constraints,
        String status,
        Instant createdAt,
        Map<String, String> scope
) {
    public Mission {
        scope = scope == null ? Map.of() : Map.copyOf(scope);
        constraints = constraints == null ? List.of() : List.copyOf(constraints);
        createdAt = createdAt == null ? Instant.now() : createdAt;
    }

    public Mission(String id, String goal, List<String> constraints, String status, Instant createdAt) {
        this(id, goal, constraints, status, createdAt, Map.of());
    }
}
