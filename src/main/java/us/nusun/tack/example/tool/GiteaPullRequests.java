package us.nusun.tack.example.tool;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.enterprise.context.ApplicationScoped;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import us.nusun.tack.framework.run.Mission;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Set;
import java.util.regex.Pattern;

@ApplicationScoped
class GiteaPullRequests {
    private static final Pattern SHA = Pattern.compile("[a-f0-9]{40}");
    private final ObjectMapper mapper;
    private final ContractFirstScope scope;
    private final String gitUrl;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();

    GiteaPullRequests(ObjectMapper mapper, ContractFirstScope scope,
                     @ConfigProperty(name = "agent.cf-idp.git-url") String gitUrl) {
        this.mapper = mapper;
        this.scope = scope;
        this.gitUrl = gitUrl.replaceAll("/+$", "");
    }

    String rejection(Mission mission, String arguments) {
        if (arguments == null || arguments.isBlank()) {
            return "Use native pull request arguments.";
        }
        try {
            JsonNode values = mapper.reader().with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY,
                    DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(arguments);
            if (values == null || !values.isObject()
                    || (values.has("force_merge") && !values.path("force_merge").isBoolean())) {
                return "Use the native pull request arguments. Force merging is disabled.";
            }
            if (values.path("force_merge").asBoolean(false)) {
                return "Force merging is disabled. Resolve the protected branch conditions before requesting a normal merge.";
            }
            if (!scope.hasMissionScope(mission) || !"merge".equals(values.path("method").asText())) {
                return null;
            }
            String system = scope.system(mission);
            String repository = values.path("repo").asText();
            Set<String> authorized = Set.of("agent-domain", system + "-system",
                    system + "-" + system + "-api-api", ContractFirstScope.applicationRepository(system));
            int number = values.path("pull_number").asInt();
            if (!"agent".equals(values.path("owner").asText())
                    || !authorized.contains(repository) || number < 1) {
                return "This mission may integrate changes only in its Agent Domain and System repositories.";
            }
            if (gitUrl.isBlank()) {
                return "The managed Gitea API is unavailable. Verify configuration before requesting a merge.";
            }
            return checkOpenPull(repository, number);
        } catch (IOException failure) {
            return "Unable to verify the pull request through Gitea. Check service availability before retrying the merge.";
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            return "The pull request check was interrupted. Verify state before retrying.";
        }
    }

    private String checkOpenPull(String repository, int number) throws IOException, InterruptedException {
        // Managed application repositories are public synthetic sources. The preflight needs no credential.
        var request = HttpRequest.newBuilder(URI.create(gitUrl + "/api/v1/repos/agent/" + repository + "/pulls/" + number))
                .timeout(Duration.ofSeconds(8)).GET().build();
        var response = client.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            return "Gitea did not return current state for PR #" + number + ". Check the exact repository and PR first.";
        }
        JsonNode pull = mapper.readTree(response.body());
        if (!"open".equals(pull.path("state").asText()) || pull.path("merged").asBoolean()) {
            return "PR #" + number + " is already closed or merged. Reconcile the existing workflow state.";
        }
        String base = pull.path("base").path("sha").asText();
        String ancestor = pull.path("merge_base").asText();
        String head = pull.path("head").path("sha").asText();
        if (!SHA.matcher(base).matches() || !SHA.matcher(ancestor).matches() || !SHA.matcher(head).matches()) {
            return "Gitea has not reported merge ancestry for PR #" + number + ". Observe its state again before merging.";
        }
        if (!base.equals(ancestor)) {
            return "PR #" + number + " head " + head + " is behind its base " + base
                    + ". Ask the author to update the existing contribution branch from the base and rerun validation. "
                    + "Retry only after the head and its validation change.";
        }
        if (!pull.path("mergeable").asBoolean()) {
            return "Gitea reports PR #" + number + " is not mergeable. Resolve its conflict or wait for the check to finish.";
        }
        return null;
    }
}
