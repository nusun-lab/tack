package us.nusun.tack.example.tool;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import us.nusun.tack.framework.tool.ToolProfileProvider;
import us.nusun.tack.framework.tool.ToolProfile;

import java.util.List;

@ApplicationScoped
public class QualitySourceControlWriteToolProfile implements ToolProfileProvider {
    public static final String TEST_EDIT_ID = "quality-test-edit";
    public static final String TEST_VERIFY_ID = "quality-test-verification";
    public static final String TEST_AUTHORING_ID = "quality-test-authoring";
    public static final String TEST_EXECUTION_ID = "quality-test-execution";

    private static final String PRODUCT_COMMAND = """
            In the generated Cucumber suite use tests/ and npm ci once. npm test builds
            TypeScript and selects the product profile. Bare npx cucumber-js bypasses
            that setup and can report every binding undefined with exit code zero.
            Check bindings with npm test -- --dry-run. This executes no assertions.
            For a live case use the known APP_URL and API_URL, source /sandbox/browser-env.sh
            if present and run npm test -- --tags '@yourTag'. Save output once. Inspect
            the selected count and first failure in that output before repeating a run.
            """;

    private static final String SYSTEM_SUITE = BrowserGuidance.COVERAGE + """
            Check the System checkout with git ls-files tests/ docs/testing.md. If no suite exists,
            start a small executable check in tests/ with configurable URLs, isolated fixtures,
            assertions, a documented command and locked dependencies when needed. Include a
            browser check for a UI. Use the existing suite and its command when present.
            If present read tests/package.json and docs/testing.md. In the Cucumber starter reuse
            SystemWorld, Playwright sessions, API client and reports. Use features/ and step_definitions/.
            On a shared service, make test data distinct with fixtureId where allowed. Track
            server-issued IDs across steps. A display label or a fresh browser cannot isolate
            shared state. Check ordering prerequisites before writes. Leave other users' data alone.
            Keep examples/ isolated. npm run demo proves the harness only. npm test runs product cases.
            """ + PRODUCT_COMMAND;

    private static final String SYSTEM_CHECKS = BrowserGuidance.COVERAGE + """
            Execute actual product cases from the System's tests/ directory. The starter demo
            proves only the harness. For an interactive browser check use Playwright in the
            System checkout with separate contexts per user. Derive selectors from served HTML.
            Check setup and cleanup before running shared tests. Only mutate fixtures owned
            by this test. If unrelated records block a case, report the unmet precondition.
            Reuse the suite's requests and assertions. Add a probe only for an uncovered case.
            Before a race or repeated writes, check one positive control against the pinned
            operation. Compare the actual status, Content-Type header and JSON paths for that
            response. Creation and retrieval may have different shapes. A missing field must
            fail visibly. Never substitute an empty collection or infer media type from body text.
            Diagnose a probe mismatch before running more trials. Skip Component source searches.
            Capture actual response bodies for data exposure checks. Require a positive control
            and fail unreadable captures. Never infer absence from a hidden control alone.
            In each fresh shell reuse the sandbox browser with . /sandbox/browser-env.sh and
            test -x "$CHROMIUM_PATH". If missing, install outside the repo:
            npm install --prefix /sandbox/ui --no-audit --no-fund --ignore-scripts @sparticuz/chromium@158.0.1
            Save the following as /sandbox/browser-env.sh, source it before each browser command:
              export AWS_EXECUTION_ENV=AWS_Lambda_nodejs22.x
              export CHROMIUM_PATH=$(node --input-type=module -e "import c from '/sandbox/ui/node_modules/@sparticuz/chromium/build/index.js'; console.log(await c.executablePath())")
              export LD_LIBRARY_PATH="/tmp/al2023/lib:${LD_LIBRARY_PATH:-}"
              export CHROMIUM_ARGS='["--no-zygote"]'
            Run APP_URL=<web HTTPS Route> API_URL=<API HTTPS Route> npm test. For a browser-only
            session error ERR_CERT_AUTHORITY_INVALID verify the OpenShell Sandbox CA first. Only then
            append its SPKI pin to the arguments. Never disable certificate checking:
              pin=$(openssl x509 -in /run/openshell-supervisor-ca/material/ca.crt -pubkey -noout | openssl pkey -pubin -outform der | openssl dgst -sha256 -binary | openssl enc -base64)
              export CHROMIUM_ARGS=$(printf '["--no-zygote","--ignore-certificate-errors-spki-list=%s"]' "$pin")
            Confirm the exact HTTPS endpoint with curl -fsS. If Node reports EACCES use curl to
            isolate an access problem. Keep sandbox setup outside the committed suite.
            Assert the response and changed visible state, including after reload. Collect page errors.
            For concurrency submit independent requests before awaiting either. Check overlap, both
            responses and final state. Synchronous calls wrapped in Promise.all remain serial.
            """;

    private final ScmMcpServer scm;
    private final KaneoMcpServer kaneo;
    private final OpenShiftObservationToolProfile observations;

    @Inject
    public QualitySourceControlWriteToolProfile(
            ScmMcpServer scm, KaneoMcpServer kaneo, OpenShiftObservationToolProfile observations) {
        this.scm = scm;
        this.kaneo = kaneo;
        this.observations = observations;
    }

    @Override
    public List<ToolProfile> toolProfiles() {
        return List.of(
                ToolProfile.builder(TEST_EDIT_ID)
                        .allowTool("sandbox", "sandbox_exec")
                        .mcpServer(kaneo.definition())
                        .allowTool(KaneoMcpServer.ID, "get_task")
                        .mcpServer(scm.definition())
                        .allowTools(scm.id(), scm.repositoryReads())
                        .promptGuidance(SYSTEM_SUITE)
                        .build(),
                ToolProfile.builder(TEST_VERIFY_ID)
                        .allowTool("sandbox", "sandbox_exec")
                        .promptGuidance(BrowserGuidance.COVERAGE + """
                                Follow the project's test script. In generated Cucumber projects use
                                tests/ and install with npm ci only if dependencies are missing.
                                npm test -- --dry-run --tags '<existing tag>' builds TypeScript and
                                checks product bindings. Use the exit code and console counts.
                                Skipped is expected. A dry run executes no product assertions.
                                """)
                        .build(),
                testRecords(ToolProfile.builder(TEST_AUTHORING_ID)
                        .allowTool("sandbox", "sandbox_exec")
                        .mcpServer(scm.definition())
                        .allowTools(scm.id(), scm.contributionTools()),
                        RepositoryWritingGuidance.REPOSITORY_GUIDANCE + SYSTEM_SUITE)
                        .allowTool(KaneoMcpServer.ID, "update_task_status")
                        .build(),
                testRecords(observations.addPodReads(ToolProfile.builder(TEST_EXECUTION_ID)),
                        OpenShiftObservationToolProfile.POD_CHECK + SYSTEM_CHECKS)
                        .allowTool("sandbox", "sandbox_exec")
                        .build());
    }

    private ToolProfile.Builder testRecords(ToolProfile.Builder builder, String guidance) {
        return builder.mcpServer(kaneo.definition())
                .allowTools(KaneoMcpServer.ID, "get_task", "get_task_by_ticket_id",
                        "list_task_comments", "create_task_comment")
                .promptGuidance(guidance + """
                        For a Test record use get_task(taskId) or get_task_by_ticket_id with
                        projectId and the full ticket. Verify the Test before commenting.
                        If unresolved, return the evidence for reconciliation. Never search
                        sandbox files for task IDs or substitute the parent Epic.
                        """);
    }
}
