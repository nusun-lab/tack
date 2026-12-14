package us.nusun.tack.example.tool;

public final class RepositoryWritingGuidance {
    private RepositoryWritingGuidance() {}

    public static String contractPreflight(String rulesUrl) {
        String check = rulesUrl.isBlank()
                ? "Save the CF-IDP project Spectral ruleset to /sandbox/cf-idp-ruleset.yaml before validating."
                : "curl -fsS '%s' -o /sandbox/cf-idp-ruleset.yaml".formatted(rulesUrl);
        return """
                For specification.yaml changes use the same Spectral rules as the publication pipeline.
                Keep all OpenAPI examples schema-valid. Put malformed requests in negative tests.
                %s
                Run npx --yes @stoplight/spectral-cli@6.15.0 lint --ruleset /sandbox/cf-idp-ruleset.yaml
                on the exact proposed document. Fix errors before submission. Record the command, result and
                validated commit in the PR. A structural OpenAPI check alone misses invalid example data.
                """.formatted(check).stripTrailing();
    }

    static final String DISCOVERY = """
            Reuse verified SCM owner/repo pairs. To recover, search by mission anchor and confirm the exact
            repository and owner. Use the verified repository owner from the catalog or mission repository map.
            """;

    static final String REPOSITORY_GUIDANCE = DISCOVERY + """
            Use the returned clone_url and reuse the checkout under /sandbox/repos, task branch and PR.
            Validate in the sandbox. Link the exact Kaneo project and its slug-prefixed ticket in PRs. Merge through integration.
            """;
}
