package us.nusun.tack.framework.workspace;

import io.quarkus.test.common.LauncherUtil;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class WorkspaceAssetsIT {
    private static final Path RESOURCES = Path.of("src/main/resources/META-INF/resources");
    private static final Pattern LISTENING = Pattern.compile("Listening on: (http://127\\.0\\.0\\.1:\\d+)");

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "local-smoke"})
    void servesPackagedWorkspace(String token, @TempDir Path directory) throws Exception {
        // Start each variant outside the checkout, without inheriting a developer's token or .env.
        Path java = Path.of(System.getProperty("java.home"), "bin", "java");
        Path jar = Path.of("target/quarkus-app/quarkus-run.jar").toRealPath();
        Path log = directory.resolve("startup.log");
        var launch = new ProcessBuilder(java.toString(), "-jar", jar.toString())
                .directory(directory.toFile())
                .redirectErrorStream(true)
                .redirectOutput(log.toFile());
        var env = launch.environment();
        env.clear();
        env.put("HOME", directory.toString());
        env.put("QUARKUS_HTTP_HOST", "127.0.0.1");
        env.put("QUARKUS_HTTP_PORT", "0");
        env.put("KAFKA_BOOTSTRAP_SERVERS", "127.0.0.1:1");
        env.put("LLM_KAFKA_PROVISION_TOPICS", "false");
        env.put("LLM_WORKER_ENABLED", "false");
        env.put("AGENT_RUN_SCHEDULED_CONSUMER_ENABLED", "false");
        if (token != null) {
            env.put("TACK_WORKSPACE_WRITE_TOKEN", token);
        }

        Process app = launch.start();
        try (var client = HttpClient.newHttpClient()) {
            URI base = awaitStartup(app, log);
            get(client, base.resolve("/workspace/view"));
            get(client, base.resolve("/workspace/profile"));
            checkAsset(client, base, RESOURCES.resolve("workspace.html"));
            try (var files = Files.walk(RESOURCES.resolve("workspace"))) {
                for (Path file : files.filter(Files::isRegularFile).toList()) {
                    checkAsset(client, base, file);
                }
            }
        } finally {
            LauncherUtil.destroyProcess(app, Duration.ofSeconds(10));
        }
    }

    private static URI awaitStartup(Process app, Path log) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (System.nanoTime() < deadline && !app.waitFor(100, TimeUnit.MILLISECONDS)) {
            var match = LISTENING.matcher(Files.readString(log));
            if (match.find()) {
                return URI.create(match.group(1));
            }
        }
        return fail("Packaged Workspace did not start:\n" + Files.readString(log));
    }

    private static HttpResponse<byte[]> get(HttpClient client, URI uri) throws Exception {
        var request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(5)).build();
        var response = client.send(request, HttpResponse.BodyHandlers.ofByteArray());
        assertEquals(200, response.statusCode(), uri.toString());
        return response;
    }

    private static void checkAsset(HttpClient client, URI base, Path file) throws Exception {
        String path = RESOURCES.relativize(file).toString().replace('\\', '/');
        var response = get(client, base.resolve(path));
        assertEquals("no-store", response.headers().firstValue("Cache-Control").orElse(""), path);
        assertArrayEquals(Files.readAllBytes(file), response.body(), path);
        if (path.startsWith("workspace/") && path.endsWith(".html")) {
            String html = new String(response.body(), StandardCharsets.UTF_8);
            assertTrue(html.contains("src=\"/workspace/assets/profiler.js\""), path);
            assertTrue(html.contains("href=\"/workspace/assets/profiler.css\""), path);
            int metrics = html.indexOf("id=\"pf-metrics\"");
            assertTrue(metrics >= 0 && metrics < html.indexOf("id=\"pf-inventory\""), path);
        }
    }
}
