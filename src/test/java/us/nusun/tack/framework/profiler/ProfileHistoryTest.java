package us.nusun.tack.framework.profiler;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.prometheus.PrometheusConfig;
import io.micrometer.prometheus.PrometheusMeterRegistry;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class ProfileHistoryTest {
    @Test
    void onlyFixedWindowsReachMonitoringAndOnlyProfileDimensionsReturn() throws Exception {
        var source = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var request = new AtomicReference<String>();
        source.createContext("/api/v1/query", exchange -> {
            try (exchange) {
                var body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                request.set(URLDecoder.decode(body, StandardCharsets.UTF_8));
                byte[] data = """
                        {"status":"success","data":{"resultType":"vector","result":[
                         {"metric":{"series":"tack_step_duration_seconds_count","step":"focus","pod":"private"},"value":[1,"2.5"]},
                         {"metric":{"series":"unrelated"},"value":[1,"999"]}]}}
                        """.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, data.length);
                exchange.getResponseBody().write(data);
            }
        });
        source.start();
        var registry = new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);
        try {
            var endpoint = URI.create("http://127.0.0.1:" + source.getAddress().getPort() + "/api/v1/query");
            var history = new ProfileHistory(Optional.of(endpoint), Optional.empty(),
                    Optional.of("namespace=\"test\""), new ObjectMapper());
            var view = new ProfileView(registry, new RunTimeline(registry), history);
            assertNotNull(view.view("1m]) or up").error());
            assertNull(request.get());
            var result = view.view("1h");
            assertNull(result.error());
            assertTrue(request.get().contains("increase(tack_step_duration_seconds_bucket{namespace=\"test\"}[1h])"));
            assertEquals(1, result.samples().size());
            assertEquals(2.5, result.samples().getFirst().value());
            assertEquals(java.util.Map.of("step", "focus"), result.samples().getFirst().labels());
            assertTrue(result.periods().isEmpty());
        } finally {
            source.stop(0);
            registry.close();
        }
    }
}
