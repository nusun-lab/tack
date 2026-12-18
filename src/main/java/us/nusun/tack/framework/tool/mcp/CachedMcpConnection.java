package us.nusun.tack.framework.tool.mcp;

import dev.langchain4j.mcp.client.McpCallContext;
import dev.langchain4j.mcp.client.McpClient;
import dev.langchain4j.mcp.client.McpClientListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.function.Function;

final class CachedMcpConnection implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger(CachedMcpConnection.class);

    private final Function<McpClientListener, McpClient> connect;
    private Connection current;
    private boolean closed;

    CachedMcpConnection(Function<McpClientListener, McpClient> connect) {
        this.connect = connect;
    }

    synchronized McpClient client() {
        if (closed) {
            throw new IllegalStateException("MCP connection is closed");
        }
        if (current != null && current.health().initializationFailed) {
            Connection stale = current;
            current = null;
            try {
                stale.client().close();
            } catch (Exception failure) {
                LOG.warn("Unable to close unusable MCP connection: {}", failure.getClass().getSimpleName());
            }
        }
        if (current == null) {
            var health = new InitializationHealth();
            current = new Connection(connect.apply(health), health);
        }
        return current.client();
    }

    @Override
    public synchronized void close() throws Exception {
        closed = true;
        Connection opened = current;
        current = null;
        if (opened != null) {
            opened.client().close();
        }
    }

    private record Connection(McpClient client, InitializationHealth health) {}

    private static final class InitializationHealth implements McpClientListener {
        private volatile boolean initializationFailed;

        @Override
        public void afterInitialize(McpCallContext context) {
            initializationFailed = false;
        }

        @Override
        public void onInitializeError(McpCallContext context, Throwable error) {
            initializationFailed = true;
        }
    }
}
