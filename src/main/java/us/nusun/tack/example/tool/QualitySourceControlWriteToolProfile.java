package us.nusun.tack.example.tool;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import us.nusun.tack.framework.tool.ToolProfileProvider;
import us.nusun.tack.framework.tool.ToolProfile;

import java.util.List;

@ApplicationScoped
public class QualitySourceControlWriteToolProfile implements ToolProfileProvider {
    public static final String ID = "quality-source-control-write";
    public static final String TEST_EDIT_ID = "quality-test-edit";
    public static final String TEST_AUTHORING_ID = "quality-test-authoring";
    public static final String TEST_EXECUTION_ID = "quality-test-execution";

    private static final String SYSTEM_SUITE = """
            Read docs/testing.md and tests/package.json in the System first. For the generated
            Cucumber + TypeScript starter work in tests/. Reuse SystemWorld, named Playwright pages,
            API client, fixtureId and reports. Put Gherkin in features/ and steps in step_definitions/.
            Keep examples/ isolated. npm run demo proves the harness only. npm test runs product cases.
            For older Systems use the existing suite and its documented command.
            Use git ls-files tests/ from the root. Avoid searching node_modules and build output.
            In OpenShell run npm ci once in tests/. For the generated suite run npm test -- --dry-run
            to compile and check product step bindings offline. Check for undefined or ambiguous steps.
            """;

    private static final String SYSTEM_CHECKS = SYSTEM_SUITE + """
            For browser support install outside the repo:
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
                sourceControl(ID).build(),
                ToolProfile.builder(TEST_EDIT_ID)
                        .allowTool("sandbox", "sandbox_exec")
                        .mcpServer(scm.definition())
                        .allowTools(scm.id(), scm.repositoryReads())
                        .promptGuidance(SYSTEM_SUITE)
                        .build(),
                testRecords(ToolProfile.builder(TEST_AUTHORING_ID)
                        .allowTool("sandbox", "sandbox_exec")
                        .mcpServer(scm.definition())
                        .allowTools(scm.id(), scm.contributionTools())
                        .promptGuidance(RepositoryWritingGuidance.REPOSITORY_GUIDANCE + SYSTEM_SUITE + """
                                For denied branch writes reuse your fork or fork the verified System.
                                Push there and submit to upstream with head <login>:<branch>.
                                """)),
                testRecords(observations.addTo(ToolProfile.builder(TEST_EXECUTION_ID))
                        .allowTool("sandbox", "sandbox_exec")
                        .mcpServer(scm.definition())
                        .allowTool(scm.id(), "get_file_contents")
                        .promptGuidance(OpenShiftObservationToolProfile.RELEASE + SYSTEM_CHECKS)));
    }

    private ToolProfile testRecords(ToolProfile.Builder builder) {
        return builder.mcpServer(kaneo.definition())
                .allowTools(KaneoMcpServer.ID, "get_task", "list_task_comments", "create_task_comment", "update_task_status")
                .build();
    }

    private ToolProfile.Builder sourceControl(String id) {
        return observations.addTo(ToolProfile.builder(id))
                .mcpServer(scm.definition())
                .allowTool("sandbox", "sandbox_exec")
                .allowTools(scm.id(), scm.contributionTools())
                .promptGuidance(RepositoryWritingGuidance.REPOSITORY_GUIDANCE
                        + OpenShiftObservationToolProfile.RELEASE + SYSTEM_CHECKS + """
                        Exercise the real browser journey. Derive selectors from served HTML or the current UI source.
                        Match each claimed check to a real assertion. For a negative claim include a positive
                        control proving that the observation works. Test that bad input to the assertion fails.
                        Missing controls or skipped assertions must be reported as uncovered. Remove temporary
                        skips when the feature lands. Verify unique values round-trip and unknown IDs do not
                        return examples. A scripted HTTP client cannot prove interactions with a rendered page.
                        QA commits only to tests/ in the System repository, including single-service cases.
                        Verify kind System in catalog-info.yaml before writing. Developer owns Component tests.
                        If a contribution branch push is denied, reuse your existing fork or request a fork
                        of the verified upstream repository with the available fork tool. Push the same
                        branch to that fork, then open a PR in the upstream repository with head `<login>:<branch>`.
                        Report any denied fork or PR alongside the actual behavioral result for the Test record.
                        """);
    }
}
