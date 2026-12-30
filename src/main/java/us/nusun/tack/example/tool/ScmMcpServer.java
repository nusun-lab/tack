package us.nusun.tack.example.tool;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import us.nusun.tack.framework.persona.PersonaAccounts;
import us.nusun.tack.framework.tool.McpServerDefinition;
import us.nusun.tack.framework.tool.ToolProfile;

import java.util.Arrays;
import java.util.Optional;
import java.util.stream.Stream;

/** One SCM connection for the team. Git pushes run in the sandbox under each persona's identity. */
@ApplicationScoped
public class ScmMcpServer {
    private final McpServerDefinition definition;

    @Inject
    public ScmMcpServer(@ConfigProperty(name = "agent.software-team.scm", defaultValue = "gitea") String provider,
                        @ConfigProperty(name = "agent.tool.mcp.gitea.url") Optional<String> giteaUrl,
                        @ConfigProperty(name = "agent.tool.mcp.github.url") Optional<String> githubUrl) {
        definition = switch (provider) {
            case "gitea" -> McpServerDefinition.builder(provider).url(giteaUrl.orElse(""))
                    .protocolVersion("2026-07-28").authHeaderValueFormat("token %s").build();
            case "github" -> {
                if (githubUrl.filter(value -> !value.isBlank()).isEmpty()) {
                    throw new IllegalArgumentException("Set GITHUB_MCP_URL for the GitHub software team");
                }
                yield McpServerDefinition.builder(provider).url(githubUrl.orElseThrow()).build();
            }
            default -> throw new IllegalArgumentException("SOFTWARE_TEAM_SCM must be github or gitea");
        };
    }

    public McpServerDefinition definition() {
        return definition;
    }

    public String id() {
        return definition.id();
    }

    private boolean github() {
        return id().equals("github");
    }

    public String handle(PersonaAccounts.Account account, String fallback) {
        var identity = account.identity().get(id());
        if (!github()) {
            return identity == null ? fallback : identity.handle().orElse(fallback);
        }
        if (identity == null || identity.handle().isEmpty() || account.token(id()).isBlank()) {
            throw new IllegalStateException("Configure a GitHub handle and token for every software-team persona");
        }
        return identity.handle().get();
    }

    private static String[] plus(String[] tools, String... extra) {
        return Stream.concat(Arrays.stream(tools), Arrays.stream(extra)).distinct().toArray(String[]::new);
    }

    String[] pullRequestReads() {
        return new String[]{github() ? "search_repositories" : "search_repos", "list_pull_requests", "pull_request_read"};
    }

    String[] provisioningTools() {
        String[] reads = {"get_file_contents", github() ? "list_branches" : "branch_read",
                "list_pull_requests", "pull_request_read"};
        return github() ? plus(reads, "create_pull_request", "update_pull_request") : reads;
    }

    String[] deliveryReads() {
        return plus(pullRequestReads(), "get_me", "get_repository_tree", "get_file_contents",
                github() ? "list_branches" : "branch_read", github() ? "get_commit" : "commit_read");
    }

    String[] repositoryReads() {
        return github() ? deliveryReads() : plus(deliveryReads(), "get_dir_contents");
    }

    String[] sourceReads() {
        return github() ? plus(repositoryReads(), "get_release_by_tag", "list_releases")
                : plus(repositoryReads(), "release_read");
    }

    String[] authoringTools() {
        return github() ? plus(repositoryReads(), "create_pull_request", "update_pull_request")
                : plus(repositoryReads(), "pull_request_write");
    }

    String[] contributionTools() {
        return plus(authoringTools(), github() ? "fork_repository" : "repo_write");
    }

    String[] mergeTools() {
        return new String[]{github() ? "merge_pull_request" : "pull_request_write"};
    }

    ToolProfile.Builder allowNormalMerges(ToolProfile.Builder profile, ObjectMapper mapper) {
        profile.allowTools(id(), mergeTools());
        if (github()) {
            return profile;
        }
        return profile.rejectToolArguments(id(), "pull_request_write", arguments -> {
            try {
                var request = mapper.readTree(arguments);
                if (request != null && request.isObject()) {
                    var force = request.get("force_merge");
                    if (force == null || (force.isBoolean() && !force.booleanValue())) {
                        return null;
                    }
                    return "Omit force_merge. Resolve the reported prerequisite and review the current head.";
                }
            } catch (JsonProcessingException | IllegalArgumentException invalid) {
                // Report the same guidance for invalid JSON and non-object input.
            }
            return "Supply pull request arguments as a JSON object.";
        });
    }

    String[] integrationReads() {
        return plus(pullRequestReads(), "get_repository_tree", "get_file_contents",
                github() ? "get_commit" : "commit_read");
    }
}
