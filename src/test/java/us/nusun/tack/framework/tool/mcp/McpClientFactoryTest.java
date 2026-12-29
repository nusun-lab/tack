package us.nusun.tack.framework.tool.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.invocation.InvocationContext;
import dev.langchain4j.mcp.client.*;
import dev.langchain4j.service.IllegalConfigurationException;
import dev.langchain4j.service.tool.ToolExecutionResult;
import dev.langchain4j.service.tool.ToolProvider;
import dev.langchain4j.service.tool.ToolProviderRequest;
import io.micrometer.core.instrument.Tags;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import us.nusun.tack.framework.profiler.PassMetrics;
import us.nusun.tack.framework.tool.McpServerDefinition;
import us.nusun.tack.framework.persona.Persona;
import us.nusun.tack.framework.tool.ToolProfile;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class McpClientFactoryTest {
    private static final ToolProviderRequest REQUEST = new ToolProviderRequest("memory", UserMessage.from("Inspect"));

    @Test
    void discoveryIsLazyAndSharesOneConnectionUnderContentionAcrossProfiles() throws Exception {
        FakeFactory factory = new FakeFactory();
        Persona persona = persona("first", "first-token");
        String url = "http://mcp.example";
        ToolProvider first = factory.toolProvidersFor(persona, profile("read",
                McpServerDefinition.builder("mcp").url(url).build())).getFirst();
        ToolProvider second = factory.toolProvidersFor(persona, profile("write",
                new McpServerDefinition("mcp", url, " ", null, "", Map.of()))).getFirst();
        assertEquals(0, factory.attempts.get());

        try (var threads = Executors.newFixedThreadPool(4)) {
            List<Future<Integer>> discoveries = new ArrayList<>();
            for (ToolProvider provider : List.of(first, second, first, second)) {
                discoveries.add(threads.submit(() -> provider.provideTools(REQUEST).aiServiceTools().size()));
            }
            for (var discovery : discoveries) {
                assertEquals(1, discovery.get());
            }
        }
        assertEquals(1, factory.attempts.get());
        assertEquals(List.of("Bearer first-token"), factory.authorization);
        assertEquals(0, factory.closes.get());

        factory.closeCachedClients();
        factory.closeCachedClients();
        assertEquals(1, factory.closes.get());
        assertTrue(first.provideTools(REQUEST).aiServiceTools().isEmpty());
        assertThrows(IllegalStateException.class, () -> factory.toolProvidersFor(persona, profile("read")));
        assertEquals(1, factory.attempts.get());
    }

    @Test
    void skipsUnavailableConnectionAndRetriesAtNextDiscovery() {
        FakeFactory factory = new FakeFactory();
        factory.failure = new IllegalStateException("connection unavailable");
        ToolProvider provider = factory.toolProvidersFor(persona("first", "token"), profile("read")).getFirst();

        assertTrue(provider.provideTools(REQUEST).aiServiceTools().isEmpty());
        assertEquals(1, provider.provideTools(REQUEST).aiServiceTools().size());
        assertEquals(2, factory.attempts.get());
    }

    @Test
    void replacesConnectionAfterFailedReinitializationWithoutExecutingAnotherTool() {
        var factory = new FakeFactory();
        var actor = persona("staff", "test-token");
        var profile = profile("read");
        var provider = factory.toolProvidersFor(actor, profile).getFirst();
        var request = ToolExecutionRequest.builder().name("allowed_tool").arguments("{}").build();

        assertEquals(1, provider.provideTools(REQUEST).aiServiceTools().size());
        assertEquals("ok", factory.executeTool(actor, profile, "mcp", "run", request).resultText());

        McpClientListener stale = factory.listeners.getFirst();
        stale.onInitializeError(null, new IllegalStateException("MCP reinitialization failed"));
        assertEquals(1, factory.attempts.get());
        assertEquals(1, factory.executions.get());

        assertEquals(1, provider.provideTools(REQUEST).aiServiceTools().size());
        assertEquals(2, factory.attempts.get());
        assertEquals(1, factory.closes.get());
        assertEquals(1, factory.executions.get());

        stale.onInitializeError(null, new IllegalStateException("late failure from the retired client"));
        assertEquals(1, provider.provideTools(REQUEST).aiServiceTools().size());
        assertEquals(2, factory.attempts.get());
        factory.closeCachedClients();
    }

    @Test
    void configurationErrorsPropagate() {
        FakeFactory factory = new FakeFactory();
        factory.failure = new IllegalConfigurationException("invalid connection");
        ToolProvider provider = factory.toolProvidersFor(persona("first", "token"), profile("read")).getFirst();

        assertThrows(IllegalConfigurationException.class, () -> provider.provideTools(REQUEST));
    }

    @Test
    void closesUnusedConnectionsWithoutOpeningThem() {
        FakeFactory factory = new FakeFactory();
        ToolProvider provider = factory.toolProvidersFor(persona("first", "token"), profile("read")).getFirst();
        factory.closeCachedClients();

        assertTrue(provider.provideTools(REQUEST).aiServiceTools().isEmpty());
        assertEquals(0, factory.attempts.get());
        assertEquals(0, factory.closes.get());
    }

    @Test
    void separatesPersonaCredentialsAndSkipsMissingCredentials() {
        FakeFactory factory = new FakeFactory();
        ToolProfile profile = profile("read");
        factory.toolProvidersFor(persona("first", "first-token"), profile).getFirst().provideTools(REQUEST);
        factory.toolProvidersFor(persona("second", "second-token"), profile).getFirst().provideTools(REQUEST);

        assertTrue(factory.toolProvidersFor(persona("missing", ""), profile).isEmpty());
        assertEquals(List.of("Token first-token", "Token second-token"), factory.authorization);
        assertEquals(2, factory.attempts.get());
        factory.closeCachedClients();
        assertEquals(2, factory.closes.get());
    }

    @Test
    void authoredCallsUseTheSameToolAndArgumentPolicy() {
        var factory = new FakeFactory();
        var actor = persona("staff", "test-token");
        var profile = ToolProfile.builder("authored")
                .mcpServer(McpServerDefinition.builder("mcp").url("http://mcp.example").build())
                .allowTool("mcp", "allowed_tool")
                .rejectToolArguments("mcp", "allowed_tool", arguments -> "{}".equals(arguments) ? "missing input" : null)
                .build();
        var denied = ToolExecutionRequest.builder().name("allowed_tool").arguments("{}").build();
        var accepted = ToolExecutionRequest.builder().name("allowed_tool")
                .arguments("{\"scope\":\"ready\"}").build();
        var unlisted = ToolExecutionRequest.builder().name("unlisted_tool").arguments("{}").build();

        assertThrows(IllegalArgumentException.class,
                () -> factory.executeTool(actor, profile, "mcp", "run", unlisted));
        assertEquals(0, factory.attempts.get());
        assertTrue(factory.executeTool(actor, profile, "mcp", "run", denied).isError());
        assertEquals("ok", factory.executeTool(actor, profile, "mcp", "run", accepted).resultText());
        assertEquals(1, factory.attempts.get());
        factory.closeCachedClients();
    }

    @Test
    void profileCountsNativeExecutionOnceAndSeparatesPolicyRejectionsFromFailures() {
        var registry = new SimpleMeterRegistry();
        var profile = ToolProfile.builder("review")
                .mcpServer(McpServerDefinition.builder("scm").url("http://mcp.example").build())
                .allowTool("scm", "allowed_tool")
                .rejectToolArguments("scm", "allowed_tool", args -> "{}".equals(args) ? "missing input" : null)
                .build();
        var metrics = new PassMetrics(registry, Tags.empty(), Tags.of("profile", profile.id()));
        var calls = new AtomicInteger();
        var client = new FakeMcpClient() {
            @Override public ToolExecutionResult executeTool(ToolExecutionRequest request) {
                boolean error = calls.incrementAndGet() == 2;
                return ToolExecutionResult.builder().isError(error).resultText(error ? "no" : "ok").build();
            }
        };
        var tools = McpToolPolicy.provider(client, "scm", profile, persona("developer", "test-token"), null, metrics);
        var executor = tools.provideTools(REQUEST).aiServiceTools().getFirst().toolExecutor();
        var ctx = InvocationContext.builder().chatMemoryId("run").build();
        var denied = ToolExecutionRequest.builder().name("allowed_tool").arguments("{}").build();
        var allowed = ToolExecutionRequest.builder().name("allowed_tool").arguments("{\"id\":1}").build();
        assertTrue(executor.executeWithContext(denied, ctx).isError());
        assertEquals(0, calls.get());
        assertNull(registry.find("tack.tool.duration").timer());
        assertEquals(1, registry.get("tack.tool.rejections").tag("reason", "policy").counter().count());
        assertEquals("ok", executor.execute(allowed, "run"));
        assertTrue(executor.executeWithContext(allowed, ctx).isError());
        assertEquals(2, calls.get());
        assertEquals(2, registry.get("tack.tool.duration")
                .tags("profile", "review", "server", "scm", "tool", "allowed_tool").timer().count());
        assertEquals(1, registry.get("tack.tool.failures").tag("reason", "error").counter().count());
        assertEquals(4, registry.get("tack.tool.bytes").tag("direction", "response").counter().count());
    }

    @Test
    void discoversToolsUsingTheServersConfiguredProtocolVersion() throws Exception {
        String version = "2025-11-25";
        var mapper = new ObjectMapper();
        var endpoint = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        endpoint.createContext("/mcp", exchange -> {
            try (exchange) {
                if (!exchange.getRequestMethod().equals("POST")) {
                    exchange.sendResponseHeaders(exchange.getRequestMethod().equals("DELETE") ? 204 : 405, -1);
                    return;
                }
                var request = mapper.readTree(exchange.getRequestBody());
                String method = request.path("method").asText();
                String result;
                switch (method) {
                    case "initialize" -> {
                        if (!version.equals(request.at("/params/protocolVersion").asText())) {
                            exchange.sendResponseHeaders(400, -1);
                            return;
                        }
                        exchange.getResponseHeaders().set("Mcp-Session-Id", "test-session");
                        result = """
                                {"protocolVersion":"2025-11-25","capabilities":{"tools":{}},
                                 "serverInfo":{"name":"protocol-fixture","version":"1"}}
                                """;
                    }
                    case "notifications/initialized" -> {
                        exchange.sendResponseHeaders(202, -1);
                        return;
                    }
                    case "tools/list" -> {
                        var headers = exchange.getRequestHeaders();
                        String requestVersion = headers.getFirst("MCP-Protocol-Version");
                        if ((requestVersion != null && !version.equals(requestVersion))
                                || !"test-session".equals(headers.getFirst("Mcp-Session-Id"))) {
                            exchange.sendResponseHeaders(400, -1);
                            return;
                        }
                        result = """
                                {"tools":[{"name":"allowed_tool","inputSchema":{"type":"object"}}]}
                                """;
                    }
                    default -> {
                        exchange.sendResponseHeaders(400, -1);
                        return;
                    }
                }
                byte[] body = "{\"jsonrpc\":\"2.0\",\"id\":%s,\"result\":%s}"
                        .formatted(request.path("id"), result).getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        endpoint.start();

        var factory = new McpClientFactory();
        try {
            int port = endpoint.getAddress().getPort();
            var definition = McpServerDefinition.builder("mcp").url("http://localhost:" + port + "/mcp")
                    .protocolVersion(version).build();
            var provider = factory.toolProvidersFor(persona("staff", "fixture-token"), profile("read", definition))
                    .getFirst();
            assertEquals(1, provider.provideTools(REQUEST).aiServiceTools().size());
        } finally {
            factory.closeCachedClients();
            endpoint.stop(0);
        }
    }

    private static Persona persona(String id, String token) {
        return Persona.builder(id).name(id).identity("mcp", token, id).build();
    }

    private static ToolProfile profile(String id) {
        return profile(id, McpServerDefinition.builder("mcp")
                .url("http://mcp.example").authHeaderName("X-Token").authHeaderValueFormat("Token %s").build());
    }

    private static ToolProfile profile(String id, McpServerDefinition server) {
        return ToolProfile.builder(id).mcpServer(server).allowTool("mcp", "allowed_tool").build();
    }

    private static class FakeFactory extends McpClientFactory {
        final AtomicInteger attempts = new AtomicInteger();
        final AtomicInteger closes = new AtomicInteger();
        final AtomicInteger executions = new AtomicInteger();
        final List<McpClientListener> listeners = new ArrayList<>();
        final List<String> authorization = new ArrayList<>();
        RuntimeException failure;

        @Override
        McpClient connect(String key, McpServerDefinition server, Map<String, String> headers,
                          McpClientListener listener) {
            attempts.incrementAndGet();
            if (failure != null) {
                var next = failure;
                failure = null;
                throw next;
            }
            authorization.add(headers.getOrDefault("X-Token", headers.get("Authorization")));
            listeners.add(listener);
            return new FakeMcpClient(closes) {
                @Override
                public ToolExecutionResult executeTool(ToolExecutionRequest request, InvocationContext context) {
                    executions.incrementAndGet();
                    return super.executeTool(request, context);
                }
            };
        }
    }

    private static class FakeMcpClient implements McpClient {
        private final AtomicInteger closes;

        FakeMcpClient() {
            this(new AtomicInteger());
        }

        FakeMcpClient(AtomicInteger closes) {
            this.closes = closes;
        }

        @Override public String key() { return "delegate-key"; }
        @Override public List<ToolSpecification> listTools() { return List.of(ToolSpecification.builder().name("allowed_tool").description("Allowed").build()); }
        @Override public List<ToolSpecification> listTools(InvocationContext invocationContext) { return listTools(); }
        @Override public ToolExecutionResult executeTool(ToolExecutionRequest executionRequest) { return ToolExecutionResult.builder().isError(false).resultText("ok").build(); }
        @Override public ToolExecutionResult executeTool(ToolExecutionRequest executionRequest, InvocationContext invocationContext) { return executeTool(executionRequest); }
        @Override public List<McpResource> listResources() { return List.of(); }
        @Override public List<McpResource> listResources(InvocationContext invocationContext) { return List.of(); }
        @Override public List<McpResourceTemplate> listResourceTemplates() { return List.of(); }
        @Override public List<McpResourceTemplate> listResourceTemplates(InvocationContext invocationContext) { return List.of(); }
        @Override public McpReadResourceResult readResource(String uri) { return null; }
        @Override public McpReadResourceResult readResource(String uri, InvocationContext invocationContext) { return null; }
        @Override public void subscribeToResource(String uri) {}
        @Override public void unsubscribeFromResource(String uri) {}
        @Override public List<McpPrompt> listPrompts() { return List.of(); }
        @Override public McpGetPromptResult getPrompt(String name, Map<String, Object> arguments) { return null; }
        @Override public void checkHealth() {}
        @Override public void setRoots(List<McpRoot> roots) {}
        @Override public void close() { closes.incrementAndGet(); }
    }
}
