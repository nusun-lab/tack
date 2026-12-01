package us.nusun.tack.framework.tool;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import us.nusun.tack.framework.run.Mission;

public record ToolProfile(
        String id,
        Map<String, ServerPolicy> policies,
        String promptGuidance,
        int maxToolCalls
) {
    public ToolProfile {
        if (maxToolCalls < 0) {
            throw new IllegalArgumentException("Tool call limit must be nonnegative");
        }
        policies = Map.copyOf(policies);
        promptGuidance = promptGuidance == null ? "" : promptGuidance.strip();
    }

    public ToolProfile(String id, Map<String, ServerPolicy> policies, String promptGuidance) {
        this(id, policies, promptGuidance, 0);
    }

    public int toolCallLimit(int laneLimit) {
        if (maxToolCalls == 0) {
            return laneLimit;
        }
        return laneLimit > 0 ? Math.min(laneLimit, maxToolCalls) : maxToolCalls;
    }

    public static Builder builder(String id) {
        return new Builder(id);
    }

    public boolean none() {
        return "none".equals(id) || policies.isEmpty();
    }

    public boolean allowsTool(String server, String toolName) {
        ServerPolicy policy = policies.get(server);
        return policy != null && !policy.denied().contains(toolName)
                && (policy.allowAll() || policy.allowed().isEmpty() || policy.allowed().contains(toolName));
    }

    public void checkExecution(String server, String tool) {
        if (!allowsTool(server, tool)) {
            throw new IllegalArgumentException("Tool " + tool + " is not allowed by profile " + id);
        }
    }

    public boolean permitsArguments(String server, String tool, Mission mission, String arguments) {
        return argumentRejection(server, tool, mission, arguments) == null;
    }

    public String argumentRejection(String server, String tool, Mission mission, String arguments) {
        var guard = policies.get(server).argumentGuards().get(tool);
        return guard == null ? null : guard.apply(mission, arguments);
    }

    public record ServerPolicy(McpServerDefinition connection, Set<String> allowed, Set<String> denied,
                               boolean allowAll, Map<String, BiFunction<Mission, String, String>> argumentGuards) {
        public ServerPolicy {
            allowed = Set.copyOf(allowed);
            denied = Set.copyOf(denied);
            argumentGuards = Map.copyOf(argumentGuards);
        }
    }

    public static final class Builder {
        private final String id;
        private final Map<String, ServerBuilder> policies = new LinkedHashMap<>();
        private String promptGuidance = "";
        private int maxToolCalls;

        private Builder(String id) {
            this.id = id;
        }

        private ServerBuilder policy(String server) {
            return policies.computeIfAbsent(server, ignored -> new ServerBuilder());
        }

        /** Declares a logical server for rules. Use mcpServer to register a connection. */
        public Builder server(String server) {
            policy(server);
            return this;
        }

        public Builder servers(String... servers) {
            for (String server : servers) {
                server(server);
            }
            return this;
        }

        public Builder mcpServer(McpServerDefinition server) {
            if (server != null && server.id() != null && !server.id().isBlank()) {
                policy(server.id()).connection = server;
            }
            return this;
        }

        public Builder allowTool(String server, String toolName) {
            policy(server).allowed.add(toolName);
            return this;
        }

        public Builder allowTools(String server, String... toolNames) {
            for (String toolName : toolNames) {
                allowTool(server, toolName);
            }
            return this;
        }

        public Builder denyTool(String server, String toolName) {
            policy(server).denied.add(toolName);
            return this;
        }

        public Builder denyTools(String server, String... toolNames) {
            for (String toolName : toolNames) {
                denyTool(server, toolName);
            }
            return this;
        }

        public Builder allowAllTools(String server) {
            policy(server).allowAll = true;
            return this;
        }

        public Builder guardToolArguments(String server, String tool, Predicate<String> guard) {
            return guardMissionToolArguments(server, tool, (mission, arguments) -> guard.test(arguments));
        }

        public Builder guardMissionToolArguments(String server, String tool, BiPredicate<Mission, String> guard) {
            return rejectToolArguments(server, tool, (mission, arguments) -> guard.test(mission, arguments)
                    ? null : "This request is outside the configured scope for this tool.");
        }

        /** Checks the original arguments and supplies a tool error when an operation must not be dispatched. */
        public Builder rejectToolArguments(String server, String tool, BiFunction<Mission, String, String> rejection) {
            policy(server).argumentGuards.put(tool, rejection);
            return this;
        }

        public Builder promptGuidance(String promptGuidance) {
            this.promptGuidance = promptGuidance;
            return this;
        }

        /** Caps calls in a single Act. Zero inherits the inference lane limit. */
        public Builder maxToolCalls(int maxToolCalls) {
            this.maxToolCalls = maxToolCalls;
            return this;
        }

        public ToolProfile build() {
            Map<String, ServerPolicy> built = new LinkedHashMap<>();
            policies.forEach((name, policy) -> built.put(name, policy.build()));
            return new ToolProfile(id, built, promptGuidance, maxToolCalls);
        }

        private static final class ServerBuilder {
            private McpServerDefinition connection;
            private final Set<String> allowed = new LinkedHashSet<>();
            private final Set<String> denied = new LinkedHashSet<>();
            private final Map<String, BiFunction<Mission, String, String>> argumentGuards = new LinkedHashMap<>();
            private boolean allowAll;

            private ServerPolicy build() {
                return new ServerPolicy(connection, allowed, denied, allowAll, argumentGuards);
            }
        }
    }
}
