package us.nusun.tack.example.tool;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import us.nusun.tack.framework.tool.ToolProfileProvider;
import us.nusun.tack.framework.tool.ToolProfile;

import java.util.List;

@ApplicationScoped
public class QualitySourceControlWriteToolProfile implements ToolProfileProvider {
    public static final String ID = "quality-source-control-write";
    public static final String TEST_AUTHORING_ID = "quality-test-authoring";
    public static final String TEST_EXECUTION_ID = "quality-test-execution";

    private static final String ROUTE_CHECKS = """
            In OpenShell the application HTTPS Route is allowed for /usr/bin/curl and /tmp/chromium.
            Write reusable API checks with curl. A Node runner may drive curl with child_process.execFile.
            Direct Node fetch to a Route can fail even when curl works. If so, run the same cases
            with curl and record the difference. Do not diagnose the proxy or weaken verification.
            Use curl "$url" for GET. For a race, start two separate curl processes with timeouts
            and distinct response files before waiting for either PID. Check both exit codes,
            overlap, a single winner and final state. execFileSync in Promise.all is serial.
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
                testRecords(sourceControl(TEST_AUTHORING_ID)),
                testRecords(observations.addTo(ToolProfile.builder(TEST_EXECUTION_ID))
                        .allowTool("sandbox", "sandbox_exec")
                        .mcpServer(scm.definition())
                        .allowTool(scm.id(), "get_file_contents")
                        .promptGuidance(OpenShiftObservationToolProfile.RELEASE + ROUTE_CHECKS + BrowserGuidance.JOURNEY)));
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
                        + OpenShiftObservationToolProfile.RELEASE + ROUTE_CHECKS + BrowserGuidance.JOURNEY + """
                        Implement the browser journey as an executable script. Provide a documented base URL
                        option and local self-check. Derive selectors from served HTML or the current UI source.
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
