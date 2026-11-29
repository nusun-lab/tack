package us.nusun.tack.example.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.enterprise.context.ApplicationScoped;
import org.apache.camel.ExchangeProperty;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import us.nusun.tack.framework.run.Mission;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@ApplicationScoped
public class ContractFirstGitHandoff {
    private static final String OWNER = "/api/v1/repos/agent/";
    private final ContractFirstScope scope;
    private final ObjectMapper mapper;
    private final String baseUrl;
    private final String authorization;
    private final String publisher;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    public ContractFirstGitHandoff(ContractFirstScope scope, ObjectMapper mapper,
                                   @ConfigProperty(name = "agent.cf-idp.git-url") String baseUrl,
                                   @ConfigProperty(name = "agent.cf-idp.git-password") String password,
                                   @ConfigProperty(name = "agent.cf-idp.git-publisher") String publisher) {
        this.scope = scope;
        this.mapper = mapper;
        this.baseUrl = baseUrl.replaceAll("/+$", "");
        this.publisher = publisher;
        this.authorization = password.isBlank() ? "" : "Basic " + Base64.getEncoder().encodeToString(
                ("cf-idp-delivery:" + password).getBytes(StandardCharsets.UTF_8));
    }

    public String reconcile(@ExchangeProperty("mission") Mission mission) {
        if (!scope.hasMissionScope(mission) || baseUrl.isBlank() || authorization.isBlank()) {
            return "";
        }
        String system = scope.system(mission);
        List<String> evidence = new ArrayList<>();
        String repo = system + "-system";
        String component = system + "-app";
        String directory = "components/" + component + "/";
        try {
            integrate("agent-domain", "add-system-" + system + "-to-dev",
                    Set.of("systems/" + system + "/environments/dev.yaml"), evidence);
            integrate(repo, "add-api-" + system + "-api",
                    Set.of("apis/" + system + "-api/values.yaml"), evidence);
            integrate(repo, "add-component-" + component, Set.of(directory + "values.yaml",
                    directory + "environments/dev.yaml", directory + "environments/test.yaml",
                    directory + "environments/prod.yaml", directory + "releases/dev.yaml"), evidence);
            updateDevelopmentSource(system, repo, component, directory, evidence);
        } catch (IOException failure) {
            evidence.add(failure.getMessage());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            evidence.add("Gitea delivery observation interrupted");
        }
        return String.join("\n", evidence);
    }

    private void integrate(String repo, String branch, Set<String> expectedFiles, List<String> evidence)
            throws IOException, InterruptedException {
        String prefix = OWNER + repo + "/pulls";
        JsonNode pulls = request("GET", prefix + "?state=open&limit=50", null);
        if (pulls == null) {
            return;
        }
        for (JsonNode pull : pulls) {
            if (!branch.equals(pull.path("head").path("ref").asText())
                    || !"main".equals(pull.path("base").path("ref").asText())
                    || !publisher.equals(pull.path("user").path("login").asText())
                    || !("agent/" + repo).equals(pull.path("head").path("repo").path("full_name").asText())) {
                continue;
            }
            int number = pull.path("number").asInt();
            String commit = pull.path("head").path("sha").asText();
            if (number < 1 || !commit.matches("[a-f0-9]{40}")) {
                continue;
            }
            String pullPath = prefix + "/" + number;
            JsonNode files = request("GET", pullPath + "/files", null);
            Set<String> changed = new HashSet<>();
            if (files != null) {
                files.forEach(file -> changed.add(file.path("filename").asText()));
            }
            if (!changed.equals(expectedFiles)) {
                evidence.add("Unexpected generated files on agent/" + repo + " PR #" + number);
                continue;
            }
            request("POST", pullPath + "/merge", Map.of("Do", "merge", "head_commit_id", commit));
            JsonNode after = request("GET", pullPath, null);
            if (after != null && after.path("merged").asBoolean()) {
                evidence.add("Merged agent/" + repo + " PR #" + number + " at " + after.path("merge_commit_sha").asText());
            }
        }
    }

    private void updateDevelopmentSource(String system, String repo, String component, String directory,
                                         List<String> evidence) throws IOException, InterruptedException {
        if (request("GET", OWNER + repo + "/contents/" + directory + "environments/dev.yaml", null) == null) {
            return;
        }
        JsonNode head = request("GET", OWNER + ContractFirstScope.applicationRepository(system) + "/branches/main", null);
        String commit = head == null ? "" : head.path("commit").path("id").asText();
        if (!commit.matches("[a-f0-9]{40}")) {
            return;
        }
        String path = OWNER + repo + "/contents/" + directory + "source-dev.yaml";
        String desired = "build:\n  revision: '" + commit + "'\nimage:\n  tag: git-" + commit + "\n";
        JsonNode current = request("GET", path, null);
        String content = Base64.getEncoder().encodeToString(desired.getBytes(StandardCharsets.UTF_8));
        if (current == null) {
            request("POST", path, Map.of("branch", "main", "message", "Build the reviewed dev source " + commit,
                    "content", content));
        } else {
            String existing = current.path("content").asText().replaceAll("\\s", "");
            if (content.equals(existing)) {
                return;
            }
            request("PUT", path, Map.of("branch", "main", "message", "Build the reviewed dev source " + commit,
                    "content", content, "sha", current.path("sha").asText()));
        }
        evidence.add("Set dev delivery of " + component + " to " + commit);
    }

    private JsonNode request(String method, String path, Map<String, String> body)
            throws IOException, InterruptedException {
        var builder = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(Duration.ofSeconds(12)).header("Authorization", authorization);
        if (body != null) {
            builder.header("Content-Type", "application/json");
        }
        var response = http.send(builder.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body))).build(),
                HttpResponse.BodyHandlers.ofString());
        if ("GET".equals(method) && response.statusCode() == 404) {
            return null;
        }
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException("Gitea " + method + " " + path + " returned " + response.statusCode());
        }
        return response.body().isBlank() ? null : mapper.readTree(response.body());
    }
}
