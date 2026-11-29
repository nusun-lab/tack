package us.nusun.tack.example.tool;

final class RepositoryWritingGuidance {
    private RepositoryWritingGuidance() {}

    static final String DISCOVERY = """
            Reuse verified Gitea owner/repo pairs. To recover, search by mission anchor and confirm the exact
            repository and owner. Use the verified repository owner from the catalog or mission repository map.
            """;

    static final String REPOSITORY_GUIDANCE = DISCOVERY + """
            Use the returned clone_url and reuse the checkout under /sandbox/repos, task branch and PR.
            Validate in the sandbox. Link the exact Kaneo project and its slug-prefixed ticket in PRs. Merge through integration.
            """;
}
