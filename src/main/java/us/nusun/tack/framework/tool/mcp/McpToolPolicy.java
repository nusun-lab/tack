package us.nusun.tack.framework.tool.mcp;

import static us.nusun.tack.framework.logging.LogTokens.abbreviateToolValue;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.invocation.InvocationContext;
import dev.langchain4j.mcp.McpToolProvider;
import dev.langchain4j.mcp.client.McpClient;
import dev.langchain4j.service.tool.ToolExecutionResult;
import dev.langchain4j.service.tool.ToolExecutor;
import dev.langchain4j.service.tool.ToolProvider;
import dev.langchain4j.service.tool.ToolProviderResult;
import us.nusun.tack.framework.profiler.PassMetrics;
import us.nusun.tack.framework.logging.LogTokens;
import us.nusun.tack.framework.persona.Persona;
import us.nusun.tack.framework.tool.ToolProfile;

import java.util.function.BiFunction;

final class McpToolPolicy {
    private final String server;
    private final ToolProfile profile;
    private final Persona persona;
    private final LogTokens logTokens;
    private final PassMetrics metrics;

    private McpToolPolicy(String server, ToolProfile profile, Persona persona, LogTokens logTokens, PassMetrics metrics) {
        this.metrics = metrics;
        this.server = server;
        this.profile = profile;
        this.persona = persona;
        this.logTokens = logTokens;
    }

    static ToolProvider provider(McpClient client, String server, ToolProfile profile, Persona persona,
                                 LogTokens logTokens) {
        return provider(client, server, profile, persona, logTokens, null);
    }

    static ToolProvider provider(McpClient client, String server, ToolProfile profile, Persona persona,
                                 LogTokens logTokens, PassMetrics metrics) {
        var policy = new McpToolPolicy(server, profile, persona, logTokens, metrics);
        boolean multipleServers = profile.policies().values().stream()
                .filter(entry -> entry.connection() != null).limit(2).count() == 2;
        String prefix = multipleServers ? server.replaceAll("[^A-Za-z0-9_]", "_") + "__" : "";
        var builder = McpToolProvider.builder()
                .mcpClients(client)
                .filter((delegate, tool) -> profile.allowsTool(server, tool.name()));
        if (multipleServers) {
            builder.toolNameMapper((delegate, tool) -> prefix + tool.name());
        }
        var provider = builder.build();

        // Bind the execution check to the same tool as the native executor.
        return request -> new ToolProviderResult(provider.provideTools(request).aiServiceTools().stream()
                .map(tool -> tool.toBuilder()
                        .toolExecutor(policy.wrap(tool.name(), tool.name().substring(prefix.length()), tool.toolExecutor()))
                        .build())
                .toList());
    }

    static ToolExecutionResult invoke(McpClient client, String server, ToolProfile profile, Persona persona,
                                      LogTokens logTokens, ToolExecutionRequest request,
                                      InvocationContext context) {
        var policy = new McpToolPolicy(server, profile, persona, logTokens, null);
        return policy.executeGuarded(request.name(), request, context, client::executeTool);
    }

    private ToolExecutor wrap(String exposedName, String toolName, ToolExecutor executor) {
        // The guarded executor runs only after name, access and argument validation.
        var admitted = metrics == null ? executor : metrics.instrument(server, toolName, executor);
        return new ToolExecutor() {
            @Override
            public String execute(ToolExecutionRequest request, Object memoryId) {
                return executeWithContext(request, InvocationContext.builder().chatMemoryId(memoryId).build()).resultText();
            }

            @Override
            public ToolExecutionResult executeWithContext(ToolExecutionRequest request, InvocationContext context) {
                if (!exposedName.equals(request.name())) {
                    throw new IllegalArgumentException("MCP executor for " + exposedName + " cannot execute " + request.name());
                }
                return executeGuarded(toolName, request, context, admitted::executeWithContext);
            }
        };
    }

    private ToolExecutionResult executeGuarded(String toolName, ToolExecutionRequest request, InvocationContext context,
                                        BiFunction<ToolExecutionRequest, InvocationContext, ToolExecutionResult> executor) {
        profile.checkExecution(server, toolName);
        String tool = "TOOL " + server + "." + toolName;
        String rejection = profile.argumentRejection(server, toolName, request.arguments());
        if (rejection != null) {
            if (metrics != null) metrics.rejected("policy");
            log(tool + " DENIED by argument policy: " + abbreviateToolValue(rejection));
            return ToolExecutionResult.builder().isError(true).resultText(rejection).build();
        }
        log(tool + " REQUEST " + abbreviateToolValue(request.arguments()));
        try {
            ToolExecutionResult result = executor.apply(request, context);
            log(tool + " RESPONSE isError=" + result.isError() + " " + abbreviateToolValue(result.resultContents()));
            return result;
        } catch (RuntimeException failure) {
            log(tool + " ERROR " + abbreviateToolValue(failure.getMessage()));
            throw failure;
        }
    }

    private void log(String message) {
        if (logTokens != null) {
            logTokens.printTool(persona, message);
        }
    }
}
