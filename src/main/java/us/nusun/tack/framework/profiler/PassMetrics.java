package us.nusun.tack.framework.profiler;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.TextContent;
import dev.langchain4j.exception.ToolArgumentsException;
import dev.langchain4j.invocation.InvocationContext;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.observability.api.listener.AiServiceRequestIssuedListener;
import dev.langchain4j.observability.api.listener.AiServiceResponseReceivedListener;
import dev.langchain4j.service.AiServices;
import dev.langchain4j.service.tool.AiServiceTool;
import dev.langchain4j.service.tool.ToolExecutionResult;
import dev.langchain4j.service.tool.ToolExecutor;
import dev.langchain4j.service.tool.ToolProvider;
import dev.langchain4j.service.tool.ToolProviderResult;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import org.apache.camel.Exchange;
import us.nusun.tack.framework.sandbox.OpenShellGrpcClient;

import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeoutException;

import static us.nusun.tack.framework.profiler.ExecutionProfiler.observe;

/** Per claimed pass, never shared via lane models, cached MCP clients or thread-local state. */
public record PassMetrics(MeterRegistry registry, Tags inference, Tags tools) {
    public static PassMetrics on(Exchange exchange) {
        return exchange.getProperty(PassMetrics.class.getName(), PassMetrics.class);
    }

    public void listen(AiServices<?> builder) {
        builder.registerListener((AiServiceRequestIssuedListener) event ->
                observe(() -> registry.counter("tack.model.calls", inference).increment()));
        builder.registerListener((AiServiceResponseReceivedListener) event ->
                observe(() -> response(event.response())));
    }

    private void response(ChatResponse response) {
        var usage = response.tokenUsage();
        String finish = response.finishReason() == null ? "unknown" : response.finishReason().name();
        registry.counter("tack.model.responses", inference.and("finish", finish)).increment();
        tokens("input", usage == null ? null : usage.inputTokenCount());
        tokens("output", usage == null ? null : usage.outputTokenCount());
        var message = response.aiMessage();
        if (message != null && message.hasToolExecutionRequests()) {
            registry.counter("tack.tool.proposals", tools).increment(message.toolExecutionRequests().size());
        }
    }

    private void tokens(String direction, Integer value) {
        var tags = inference.and("direction", direction);
        if (value == null) registry.counter("tack.model.unmetered", tags).increment();
        else registry.counter("tack.model.tokens", tags).increment(value);
    }

    public void rejected(String reason) {
        observe(() -> registry.counter("tack.tool.rejections", tools.and("reason", reason)).increment());
    }

    public ToolProvider routeTools(ToolProvider provider) {
        if (provider == null) return null;
        return request -> new ToolProviderResult(provider.provideTools(request).aiServiceTools().stream()
                .map(tool -> instrument("camel", tool)).toList());
    }

    public AiServiceTool instrument(String server, AiServiceTool tool) {
        return tool.toBuilder().toolExecutor(instrument(server, tool.name(), tool.toolExecutor())).build();
    }

    public ToolExecutor instrument(String server, String name, ToolExecutor delegate) {
        var tags = tools.and("server", server, "tool", name);
        return new ToolExecutor() {
            @Override
            public String execute(ToolExecutionRequest request, Object memoryId) {
                return executeWithContext(request, InvocationContext.builder().chatMemoryId(memoryId).build()).resultText();
            }

            @Override
            public ToolExecutionResult executeWithContext(ToolExecutionRequest request, InvocationContext context) {
                long start = System.nanoTime();
                ToolExecutionResult result;
                try {
                    result = delegate.executeWithContext(request, context);
                } catch (ToolArgumentsException invalid) {
                    rejected("arguments");
                    throw invalid;
                } catch (RuntimeException failure) {
                    long elapsed = System.nanoTime() - start;
                    observe(() -> record(tags, elapsed, request, null, failure));
                    throw failure;
                }
                long elapsed = System.nanoTime() - start;
                observe(() -> record(tags, elapsed, request, result, null));
                return result;
            }
        };
    }

    private void record(Tags tags, long elapsed, ToolExecutionRequest request, ToolExecutionResult result, Throwable failure) {
        ExecutionProfiler.duration(registry, "tack.tool.duration", tags, elapsed);
        String error = null;
        if (failure != null) error = timeout(failure) ? "timeout" : "exception";
        else if (result == null || result.isError()) error = "error";
        else if (result.result() instanceof OpenShellGrpcClient.SandboxExecResult shell && shell.exitCode() != 0) {
            error = "nonzero";
        }
        if (error != null) registry.counter("tack.tool.failures", tags.and("reason", error)).increment();
        size(tags, "request", request.arguments());
        if (result != null && result.resultContents() != null) {
            for (var content : result.resultContents()) {
                if (content instanceof TextContent text) size(tags, "response", text.text());
            }
        }
    }

    private void size(Tags tags, String direction, String value) {
        if (value != null) registry.counter("tack.tool.bytes", tags.and("direction", direction))
                .increment(value.getBytes(StandardCharsets.UTF_8).length);
    }

    private static boolean timeout(Throwable failure) {
        for (int i = 0; i < 10 && failure != null; i++, failure = failure.getCause()) {
            if (failure instanceof TimeoutException || failure instanceof HttpTimeoutException
                    || failure instanceof SocketTimeoutException) return true;
        }
        return false;
    }
}
