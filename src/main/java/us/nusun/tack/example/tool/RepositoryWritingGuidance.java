package us.nusun.tack.example.tool;

public final class RepositoryWritingGuidance {
    private RepositoryWritingGuidance() {}

    public static String contractPreflight(String rulesUrl) {
        String check = rulesUrl.isBlank()
                ? "Save the CF-IDP project Spectral ruleset to /sandbox/cf-idp-ruleset.yaml before validating."
                : "curl -fsS '%s' -o /sandbox/cf-idp-ruleset.yaml".formatted(rulesUrl);
        return """
                For specification.yaml changes use the same Spectral rules as the publication pipeline.
                Write a self-contained specification first. Keep examples schema-valid and
                malformed requests in negative tests. Run the pinned lint command directly.
                Rule names and descriptions are not dependencies to download. Investigate
                supporting files only for an actual resolution error from this command.
                %s
                Run npx --yes @stoplight/spectral-cli@6.15.0 lint --ruleset /sandbox/cf-idp-ruleset.yaml
                on the exact proposed document. Fix errors. Commit, then run the same check on clean HEAD,
                printing git rev-parse HEAD with the exit code, error and warning counts. Copy that receipt
                from output. Re-read the PR after push to confirm the same head. Distinguish local lint
                from later Tekton validation. Warnings alone do not require rejection.
                """.formatted(check).stripTrailing();
    }

    static final String OWNERSHIP = """
            Establish the System from this mission's own activation or Architect handoff, independently
            of any Story repository suggestion. Match the Component's spec.system to that exact System
            and verify its provided or consumed API. Similar requirements in another System never
            identify an owner. On mismatch stop before assignment, claim or checkout and report it.
            """;

    static final String DISCOVERY = OWNERSHIP + """
            Reuse verified SCM owner/repo pairs. Search by the full mission System name only.
            An empty result means the repository may not exist yet. Never substitute another System
            by topic, description or partial name. Copy owner and bare repo from the PR URL, preserving
            repeated suffixes. Read the PR in its base repo. Read proposed files in the head repo at the
            reviewed SHA. For a fork these owners differ. Recheck the base after a sibling PR merges.
            For Gitea use pull_request_read with method=get and pull_number. Include method on
            pull_request_write. To find paths use get_repository_tree with tree_sha set to the ref when
            available. Give get_file_contents a relative file path, never ".". For history use
            commit_read method=list. Compare, status and branch methods may be disabled. Retain denials.
            """;

    static final String SHELL = """
            Each shell starts fresh. Use git -C <checkout> or cd into the verified checkout first.
            Limit output at the source (git log -n, grep -m). Piping to head can cause exit 141.
            """;

    static final String CHECKOUT = DISCOVERY + SHELL + """
            Reuse the checkout under /sandbox/repos. Verify the upstream remote against clone_url.
            Inspect git status and diff first. Preserve unfinished edits. Fetch the upstream base.
            For new work after a merge, branch from that updated base, even if the last PR's
            files look identical. For an open PR, keep its branch. If the base advanced, integrate
            it into the clean feature branch and revalidate. Check ancestry with
            git merge-base --is-ancestor <upstream>/<base> HEAD (exit 0 means included).
            Use git commit -m with the provisioned identity. Omit -c user.*, --author and identity overrides.
            """;

    static final String REPOSITORY_GUIDANCE = CHECKOUT + """
            Validate in the sandbox. Link the exact Kaneo project and its slug-prefixed ticket in PRs.
            Check git remote first. Reuse your verified personal fork and open the upstream PR
            with head <login>:<branch>. A direct contributor can use an upstream topic branch.
            After a denied push, find your fork before creating one. Push the same validated commit.
            As author, create or update the PR, verify its head and stop. Leave PR merging to review.
            The Architect reviews and merges in the integration activity.
            """;

    static final String CLIENT_TARGET = """
            When a Component calls a peer, compare its effective runtime URL with the provider.
            Read src/main/resources/application.properties and check deployment overrides.
            A generated openapi.client.<client>.host can default to the API name.
            Use resources_list with apiVersion v1, kind Service in the verified namespace.
            Compare the actual Service metadata.name and spec.ports[].port to the host and port.
            A test fixture overrides that URL and can pass despite an unreachable runtime target.
            A mismatch belongs in the client configuration. Keep the provider and contract intact.
            """;

    static final String BUILD = CLIENT_TARGET + """
            For assigned source work, use get_task on the selected ID before validation and
            again before publishing. A long edit can outlive its assignment. If archived, done,
            reassigned or superseded, preserve the checkout, report NOOP and stop. Never reopen
            it to match local edits. Return a conflict with the pinned contract to the PO.
            The assigned Story's criteria take precedence over a partial handoff. If it owns
            a screen, deliver its controls here, even in an API provider. When the diff touches
            a page, load the changed build locally, capture browser page errors and exercise the
            affected controls. Include inline scripts after merges. Report what actually ran
            separately from API tests. A script parse error blocks submission.
            For a consumer capture the upstream method, path, query and headers in the fixture.
            Exercise the pinned operation over HTTP. Assert status, media type and body.
            Write a unique value and read it back with the expected visibility. For a returned
            link, test the actual URL and verify the deployed destination. Rebuilding a path
            from its ID can hide a broken public address. Use an ID when the API returns only an ID.
            When a starter returns an example, trace the operation ID to your handler before
            investigating dependencies. Preserve the generated dispatch and unrelated mocks.
            Check the README, contract and current main for a working sibling or a shared
            implementation before creating your own. Isolate the first failing assertion.
            Keep each command's output short. Reuse the known checkout, reports and fixture.
            Run Maven in the foreground with a concise log. For example:
            log=$(mktemp); mvn -B -ntp clean verify >"$log" 2>&1; rc=$?; tail -60 "$log"; exit "$rc"
            Maven clean deletes target/ including any log there. After a timeout check
            ps -C java -o pid,etime,comm and the checkout's reports before retrying.
            For local servers record the PID from $! at launch and stop that process only.
            Pattern kills can terminate the sandbox shell itself. Use OpenShift tools for cluster
            reads. The sandbox does not supply a logged-in oc session.

            In a Camel consumer, generated direct: routes call a peer. Supply your own HTTP entry points.
            Keep only validated contract parameters. For example, removeHeaders("*", "itemId", "Accept")
            retains those two headers. Extra arguments are exceptions. Forwarding CamelHttpPath can
            double the path. removeHeaders("*") wipes even temporary headers. Use exchange properties
            to save values across it. Check the fixture's received request before changing the client.
            Test the consumer entry point with both fixed-length and chunked responses. For a JDK
            HttpServer fixture, sendResponseHeaders(200, 0) streams the body in chunks. Identical
            JSON can reach a Camel HTTP consumer as byte[] or InputStreamCache. Convert with
            getBody(byte[].class) before JSON parsing. Serializing a stream as a POJO can fail.
            For a transport or parsing fix, check the other callers of that operation and the
            same conversion in this Component. Reproduce the failure through affected entry points
            with the shared fixture. Assert visible results because a fallback can return HTTP 200.
            For isolated Quarkus tests start a JDK HttpServer on 127.0.0.1:0 in a QuarkusTestResourceLifecycleManager.
            Return the client host property with the fixture URL from start(), stop the server in stop(),
            and register via @QuarkusTestResource. Assert the received path, parameters and response.
            """;
}
