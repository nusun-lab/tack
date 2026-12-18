package us.nusun.tack.example.routine;

import jakarta.enterprise.context.ApplicationScoped;
import org.apache.camel.builder.RouteBuilder;
import us.nusun.tack.example.tool.QualityManagementToolProfile;
import us.nusun.tack.example.tool.QualitySourceControlWriteToolProfile;
import us.nusun.tack.example.tool.TeamChatToolProfile;
import us.nusun.tack.example.tool.WorkspaceReadonlyToolProfile;
import us.nusun.tack.framework.routine.RoutineProvider;
import us.nusun.tack.framework.inference.LlmPassType;
import us.nusun.tack.framework.routine.RoutineDefinition;
import us.nusun.tack.framework.routine.TackHeaders;

import java.util.List;

@ApplicationScoped
public class QualityEngineerRoutine extends RouteBuilder implements RoutineProvider {
    public static final String ID = "software-team/quality-engineer";


    @Override
    public List<RoutineDefinition> routines() {
        return List.of(routine());
    }

    public RoutineDefinition routine() {
        return RoutineDefinition.builder(ID)
                .name("Quality Engineer")
                .main("Engineer system-level behavioral evidence for Epic completion.",
                        "direct:example-software-team-quality-engineer")
                .subroutine("test-engineering", "Own and execute system behavior test work.",
                        "direct:qa-focus-test-engineering")
                .subroutine("defect-retest", "Retest repaired product defects and close proven fixes.",
                        "direct:qa-focus-defect-retest")
                .subroutine("epic-evidence", "Publish Epic completion evidence for Product Owner.",
                        "direct:qa-epic-evidence")
                .defaultLane("high-pass")
                .withLaneBinding(LlmPassType.SYNTHESIS, "low-pass")
                .withLaneBinding(LlmPassType.CONSOLIDATION, "low-pass")
                .build();
    }

    @Override
    public void configure() {
        from("direct:example-software-team-quality-engineer")
                .routeId("example-software-team-quality-engineer")
                .setHeader(TackHeaders.THOUGHT_PURPOSE, constant("""
                        Exact Kaneo workspace/project IDs and slug, QA user ID, Mattermost team/channel IDs, system
                        owner/repo and test paths. Keep current Epic acceptance, Test and Defect locators, PRs,
                        behavioral evidence, execution limits and outstanding questions.
                        """))
                .to("tack:thought-enter?name=qa-root&maxTokens=950")
                .to("direct:qa-focus-test-planning")
                .setProperty("decision.qa-mission-complete.result", constant("no"))
                .loopDoWhile(exchangeProperty("decision.qa-mission-complete.result").isNotEqualTo("yes"))
                    .setHeader(TackHeaders.PROMPT, constant("""
                            Choose exactly one highest-value QA focus.
                            - defect-retest: an in-progress defect has merged-fix evidence and needs QA retest.
                            - defect-feedback: an implemented revision has reproducible product-failure evidence.
                              A starter's expected example responses are never grounds for a Defect.
                              Check for existing issues. File only new product failures not already represented
                              by an open defect.
                            - test-review: reconcile a merged Test PR before rechecking an unchanged blocker.
                              Also choose this for review feedback or closure without integration.
                            - test-engineering: an assigned to-do/in-progress Test has actionable authoring or execution work.
                            - test-planning: a non-planned test lacks QA ownership; a dependency-ready planned Test
                              can enter the executable queue; a Test needs QE-owned reset to to-do after PO rejected its
                              linked Defect and clarified intent; a recorded PO decision changes Test intent; an obsolete
                              Test should be archived; or a verified ready or active Product Owner Epic
                              lacks sufficient test coverage and QA has room for roughly 2-3 active and 2-3 queued
                              executable test units.
                            - epic-evidence: one active Epic's implementation/test work is sufficiently settled to publish
                              a current acceptance-evidence summary for PO.
                            - coordination: send a new verified finding or answer a fresh question that helps another role act.
                            - refresh: a known project, Test, PR or runtime fact may have changed and needs a targeted read.
                              Check the current Kaneo project when an earlier pass found no Epic. Refresh before repeating
                              a blocker reported during onboarding.
                            - complete: every required product Epic is accepted and done, no QA test engineering/evidence remains,
                              no repaired defect awaits retest, and no unresolved QA finding remains.
                            - wait: the mission is not complete and none of the other focuses is useful now.
                            Work from the most recent direct observations first. Coordination reports are leads for verification.
                            Read-only orientation can inspect readiness; Test execution separately supplies sandbox_exec.
                            Choose test-engineering to verify a merged implementation for a selected Test.
                            The release activity can recover missing build evidence. A digest first observed
                            after merge could already be the intended release. Never wait for a second rollout.
                            """))
                    .to("tack:decide?id=qa-focus&lane=low-pass&choices=defect-retest,defect-feedback,test-review,test-engineering,"
                            + "test-planning,epic-evidence,coordination,refresh,complete,wait")
                    .toD("direct:qa-focus-${exchangeProperty.decision.qa-focus.result}")
                .end()
                .end()
                .to("tack:thought-exit?name=qa-root");

        from("direct:qa-focus-refresh")
                .routeId("qa-orientation")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Refresh one fact that can change the next QA action. Start from the known Test and exact links in
                        working memory. For an open PR check its merge state. For merged work check the
                        specific PipelineRun by name and its build-and-push TaskRun for IMAGE_DIGEST. Match
                        against the ready Pod imageID. Never infer starter vs implementation from a Deployment
                        alone. If the build finished or its result is uncertain, return the Test ID and merge SHA
                        for test-engineering to reconcile the release now. One check per dependency, then stop.
                        Resolve an unknown deployment namespace from the System name and Domain environment
                        namespaceSuffix. Confirm against build-namespace if present. Use backstage.io/kubernetes-id
                        to locate the Deployment and Route. Supply the namespace explicitly on each observer call.
                        Record the observed image, readiness, route and time. For a review or repair wait, check the
                        referenced PR or Defect. If no Test is known, use the verified project to find one ready Epic
                        and its acceptance criteria for Test planning. Report the observation or the specific missing fact
                        as soon as it is clear. Contract paths and HTTP outcomes belong to Test execution.
                        """))
                .to("tack:act?id=qa-orientation&toolProfile=" + WorkspaceReadonlyToolProfile.OBSERVATION_ID);

        from("direct:qa-focus-test-planning")
                .routeId("qa-focus-test-planning")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Own Test lifecycle. Resolve your Kaneo user and repair any verified active Test ownership gap.
                        For new coverage, find an existing ready or active Product Owner Epic and compare its child
                        relations with its Gherkin. Add planned Tests with a test label, Epic subtask relation, observable
                        scenario and yourself assigned. If the Epic is missing, report the gap for the Product Owner.
                        State the observable product behavior. Use an HTTP method or path only when it comes from the
                        selected published contract. Leave protocol details for Test execution when the contract is unknown.
                        Cover each service and the full cross-service workflow. Include competing writers, rejected
                        self-requests, stale cancellation AND handoff after re-reservation, and actual browser use
                        when requested. Plan the browser Test now even when implementation is pending.
                        Group scenarios sharing one endpoint, state and build into one executable Test with
                        separately identifiable expected results. Reconcile affected Tests with the Epic decision.
                        Promote dependency-ready work to maintain roughly 2–3 active Test units and 2–3 executable to-do
                        Tests where practical. Authoring can run before implementation; gate execution when behavior is unavailable.
                        In-review or deployment-only waits do not consume active execution capacity. Surface ambiguity to PO.
                        When PO rejects a linked Defect and clarifies intent, return its Test to to-do when that retest
                        is actionable. Leave integration-only waits in-review. Archive obsolete Tests with a reason.
                        """))
                .to("tack:act?id=qa-test-planning&toolProfile=" + QualityManagementToolProfile.ID);

        from("direct:qa-focus-test-review")
                .routeId("qa-focus-test-review")
                .setHeader(TackHeaders.THOUGHT_PURPOSE, constant("""
                        One Test integration handoff: exact Test and SCM PR, verified head/base and merge,
                        integrated automation and required behavioral execution still outstanding.
                        """))
                .to("tack:thought-enter?name=qa-test-review-focus&maxTokens=350")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Reconcile one assigned test-labeled Test using its exact SCM PR. Leave an open required
                        test-code PR in-review while waiting for integration. After verified integration, resume
                        in-progress when behavior still needs execution. Concrete source feedback or unmerged closure
                        also returns it to in-progress for revision. Move to done only when required automation is
                        integrated and actual required behavioral evidence is recorded. Record the exact merge and checks.
                        """))
                .to("tack:act?id=qa-test-review&toolProfile=" + QualityManagementToolProfile.ID)
                .to("tack:thought-exit?name=qa-test-review-focus");

        from("direct:qa-focus-test-engineering")
                .routeId("qa-focus-test-engineering")
                .setHeader(TackHeaders.THOUGHT_PURPOSE, constant("""
                        Carry ONE selected Test ID and acceptance cases into execution. Preserve a compact
                        release receipt per required service: Route, repo, Registry pin, clone COMMIT,
                        PipelineRun, ready Pod and image digest. Retain the automation locator and result.
                        Leave the rest of the backlog in the parent thought.
                        """))
                .to("tack:thought-enter?name=qa-test-engineering-focus&maxTokens=950")
                .to("direct:qa-test-engineering")
                .to("tack:thought-exit?name=qa-test-engineering-focus");

        from("direct:qa-test-engineering")
                .routeId("qa-test-engineering")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Find assigned Tests with in-progress or to-do filters. Select ONE Test. Name its exact
                        ticket and ONLY its required components. Skip integration-only waits. Once selected,
                        avoid further selection comments. Prioritize reconciling already merged test PRs. Verify the test label, Epic parent, Gherkin,
                        owning repository and done prerequisites before claiming to-do. A ready Epic permits early test
                        authoring. A done Epic permits a clarified retest after PO rejects a related Defect and records
                        expected behavior. Use the dedicated status tool.
                        """))
                .to("tack:act?id=qa-test-work-select&toolProfile=" + QualityManagementToolProfile.ID)
                .setHeader(TackHeaders.PROMPT, constant("""
                        Did work selection verify actionable in-progress Test work and its Epic context? The next
                        activity can verify current runtime and source, execute behavior checks, or author missing
                        automation. Answer yes when either execution or useful authoring can proceed.
                        """))
                .to("tack:decide?id=qa-has-test-work&lane=low-pass")
                .filter(exchangeProperty("decision.qa-has-test-work.result").isEqualTo("yes"))
                    .to("direct:qa-check-release")
                .end();

        from("direct:qa-check-release")
                .routeId("qa-check-release")
                .to("direct:qa-assess-release")
                .filter(exchangeProperty("decision.qa-release-ready.result").isEqualTo("rolling"))
                    .to("direct:qa-wait-rollout")
                    .to("direct:qa-assess-release")
                .end()
                .to("direct:qa-after-release");

        from("direct:qa-wait-rollout")
                .routeId("qa-wait-rollout")
                .delay(90000);

        from("direct:qa-assess-release")
                .routeId("qa-assess-release")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Determine the stage of the one selected Test. For a single service ignore all other
                        services and Tests. Resolve the System's actual development namespace from Domain
                        configuration (often <system>-dev) and pass it to every OpenShift call. Locate its
                        behavior PR, merge SHA, actual successful build clone COMMIT, IMAGE_DIGEST, ready
                        pod imageID and Route. Record Registry version from the implementation pom.xml,
                        separately from specification info.version and pre-merge PR SHA.
                        Use tekton.dev/v1 for both PipelineRun and TaskRun, with namespace specified.
                        Filter TaskRuns by label tekton.dev/pipelineRun=<exact PipelineRun name>. A generated
                        initial build only proves starter availability. A pending PR allows test preparation.
                        Refresh any earlier running build. Read the build-and-push TaskRun IMAGE_DIGEST even
                        if the Deployment looks unchanged. Distinguish release provenance by clone COMMIT.
                        With restart delivery the Deployment keeps its latest tag. Match the ready Pod imageID
                        after rollout. Do not wait for a System image-selection commit.
                        A merged change with an older image needs rollout. Report which prerequisite is pending
                        and return promptly. Never treat starter responses as an implementation defect.
                        Reuse integrated automated coverage from the linked Story or PR. Name the test source.
                        Identify missing automation only for a specific uncovered requirement. A live check
                        pending execution needs no separate test PR. Return the compact release receipt for
                        each ready service and the exact selected Test ID for immediate use in execution.
                        For independent local non-platform tests use their documented revision and runtime.
                        """))
                .to("tack:act?id=qa-release-evidence&toolProfile=" + WorkspaceReadonlyToolProfile.OBSERVATION_ID)
                .setHeader(TackHeaders.PROMPT, constant("""
                        Classify the selected Test only. ready: all services needed by THIS Test are live
                        at implemented revisions, even when another Test is blocked. failed: the current
                        implementation build failed. author: specific required automated coverage is missing
                        and can be written now. rolling: required PR merged, build or rollout in progress.
                        pending: starter, open PR or other missing prerequisite.
                        """))
                .to("tack:decide?id=qa-release-ready&lane=low-pass&choices=ready,failed,author,rolling,pending");

        from("direct:qa-after-release")
                .routeId("qa-after-release")
                .choice()
                    .when(exchangeProperty("decision.qa-release-ready.result").isEqualTo("ready"))
                        .to("direct:qa-test-behavior")
                    .when(exchangeProperty("decision.qa-release-ready.result").isEqualTo("author"))
                        .to("direct:qa-author-coverage")
                    .when(exchangeProperty("decision.qa-release-ready.result").isEqualTo("failed"))
                        .to("direct:qa-build-feedback")
                    .otherwise()
                        .delay(60000)
                .end();

        from("direct:qa-build-feedback")
                .routeId("qa-build-feedback")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Report this failed build to the implementation owner. Find the linked Story and
                        check comments for the exact PipelineRun. Once per failure, record the failed step,
                        namespace, PR, merge SHA, PipelineRun and affected Test on that Story. Ask the owner
                        to reproduce in a clean checkout without other local services and submit a repair.
                        Keep the Test open. Avoid duplicate notes and check other actionable work next.
                        """))
                .to("tack:act?id=qa-build-feedback&toolProfile=" + QualityManagementToolProfile.ID)
                .filter(exchangeProperty("act.qa-build-feedback.durableProgress").isNotEqualTo(true))
                    .delay(60000)
                .end();

        from("direct:qa-author-coverage")
                .routeId("qa-author-coverage")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Author and validate the one missing automated check for the selected Test. Reuse
                        any existing work. Single-Component tests belong in that Component and end-to-end
                        checks spanning services in the System. Keep live checks opt-in for normal builds.
                        Verify checkout and base, test, push and open or update the PR. Record the actual
                        command, result, PR and head on the Test. Move to in-review only for an open PR.
                        Hand off to Architect for review. Keep the Test open for integrated behavioral QA.
                        """))
                .to("tack:act?id=qa-author-coverage&toolProfile=" + QualitySourceControlWriteToolProfile.TEST_AUTHORING_ID);

        from("direct:qa-test-behavior")
                .routeId("qa-test-behavior")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Execute ONLY the selected Test now. Start with the actual Route and unique inputs.
                        Reuse the release receipt just verified. Recover missing fields only, from the exact
                        Pod, tekton.dev/v1 TaskRun, Maven pin or published contract. Check the current image
                        if a rollout intervened. Do not repeat repository discovery or inspect application
                        source before a check fails. Read UI selectors from the served page for browser work.
                        Use a short reproducible script in /sandbox/qa and retain its results for recovery.
                        Execute before further investigation. Save calls for recording evidence and status.
                        Apply only the checks below that belong to this Test.
                        For a single-service Test use only its own service. Exercise both real services for
                        cross-component tests. Use curl over the sandbox proxy. Use curl "$url" for GET.
                        A bare GET argument becomes another URL. Inspect the exact command before
                        attributing a failed check to the network. For concurrent requests
                        start separate curl processes with timeouts, each writing its own response. Save each
                        PID from $! and wait for those PIDs only. Check both exit codes.
                        execFileSync inside Promise.all serializes them. Verify overlaps and a single winner.
                        Record exact Registry versions from the two Maven pins for cross-service results. Capture actual requests, state before
                        and after invalid operations, and any status mismatch. After a second reservation attempt
                        the first reservation's delayed cancel and complete, then verify the new holder on both
                        services and complete the intended handoff. Send competing requests concurrently.
                        For a browser Test use sandbox_exec and a headless browser against the live HTTPS Route.
                        In /sandbox/ui run npm install --fetch-retries=1 --fetch-timeout=25000 --ignore-scripts
                        --no-audit --no-fund puppeteer-core@23.11.1
                        @sparticuz/chromium@131.0.1 (create the directory first). The image lacks NSS. From the
                        FIRST launch use AWS_EXECUTION_ENV=AWS_Lambda_nodejs22.x node test.cjs to select
                        this package's bundled AL2023 native libraries. In test.cjs use
                        const p=require('puppeteer-core'), c=require('@sparticuz/chromium'); inside async use
                        const browser=await p.launch({executablePath:await c.executablePath(),args:c.args.filter(
                        a=>!a.startsWith('--disable-web-security')).concat(process.env.HTTPS_PROXY ?
                        ['--proxy-server='+process.env.HTTPS_PROXY] : []),headless:true,pipe:true}).
                        Keep requests on the application Route. Verify the exact HTTPS URL with curl -fsS
                        first. If Chromium alone reports ERR_CERT_AUTHORITY_INVALID behind OpenShell,
                        verify the issuer is the OpenShell Sandbox CA. For this browser session only,
                        derive its public key pin from the mounted CA, never from the remote server:
                        openssl x509 -in /run/openshell-supervisor-ca/material/ca.crt -pubkey -noout |
                          openssl pkey -pubin -outform der | openssl dgst -sha256 -binary | openssl enc -base64
                        Append --ignore-certificate-errors-spki-list=<that pin> to the Chromium args.
                        Never use a blanket certificate exception. Report the scoped exception with QA evidence.
                        Use browser.newPage(), record response URLs/status and page errors. Navigate to the Route,
                        fill actual controls and click buttons. Arm waitForResponse for the specific method and
                        URL before clicking. Wait for the resulting visible ID and state in the relevant row.
                        Network idle or a stale success message cannot prove the action. Inspect page
                        HTML or repository for selectors. Close the browser. No mocked responses or direct API
                        substitutes. If blocked preserve the browser error and leave this Test open.
                        For stateful operations use unique inputs, read back the resulting data, and verify rejected
                        writes leave prior state unchanged. Compare actual status, response Content-Type and body
                        with the pinned contract for each status. Record the exact media type. If the request schema
                        sets additionalProperties to false, try a valid request with one extra field and verify its
                        rejection. For JSON writes include malformed syntax and a second trailing object. Test
                        URL-sensitive identifiers when allowed. Report any contract mismatch even on a working happy path.
                        A ready older image leaves that revision pending. When ready, run the documented checks or exercise
                        the acceptance criteria directly with curl in OpenShell, keeping certificate verification enabled.
                        Comment on each selected Test while the output is in view. Copy the published API version,
                        implementation clone COMMIT, running image digest, time,
                        Route, request method and path, HTTP status, and expected and actual results for each case. Compare
                        affected and unaffected state for isolation checks. Record any unavailable checks and their prerequisite.

                        For a local System, follow its documented runtime, record its revision and checks, and stop any
                        runtime you start. Keep local results separate from deployed evidence.

                        Cite the integrated automation from the release check. Leave missing coverage
                        open and name the gap for the separate authoring activity. No PRs in this pass.
                        Before closure compare the saved comment with the native results. Each Git SHA has
                        40 hex digits and each sha256 digest has 64. Correct transcription errors on this Test.
                        Move the Test to done when its behavioral checks pass and its required automation is integrated.
                        Move it to in-review when a required PR is open. The Product Owner owns Epic acceptance.
                        """))
                .to("tack:act?id=qa-test-engineering-step&toolProfile=" + QualitySourceControlWriteToolProfile.TEST_EXECUTION_ID);

        from("direct:qa-focus-defect-feedback")
                .routeId("qa-focus-defect-feedback")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Record a reproducible product failure only when no equivalent open Defect exists. Create a planned
                        Defect with defect classification and no-priority. Put expected and actual behavior in its description.
                        Add reproduction and relevant test commit/PR evidence in a comment. Relate the originating Test to
                        the Defect with related. Leave Epic association, product priority and repair assignment unset until
                        PO triage. Record the failure on the originating Test and preserve in-review if required test
                        code still awaits integration. Send product ambiguity to PO and handle broken test code as Test work.
                        """))
                .to("tack:act?id=qa-defect-record&toolProfile=" + QualityManagementToolProfile.ID);

        from("direct:qa-focus-defect-retest")
                .routeId("qa-focus-defect-retest")
                .setHeader(TackHeaders.THOUGHT_PURPOSE, constant("""
                        One defect retest: exact defect, Epic acceptance, originating test, original failure evidence,
                        merged fix PR/commit, regression test evidence, and current retest result.
                        """))
                .to("tack:thought-enter?name=qa-defect-retest-focus&maxTokens=500")
                .to("direct:qa-defect-retest")
                .to("tack:thought-exit?name=qa-defect-retest-focus");

        from("direct:qa-defect-retest")
                .routeId("qa-defect-retest")
                .setProperty("decision.qa-defect-fixed.result", constant("no"))
                .setHeader(TackHeaders.PROMPT, constant("""
                        Select one in-progress Defect whose fix is verified merged and whose retest is actionable. Read the Epic
                        via subtask and the originating Test via related. Check the reproduction, exact fix PR or commit, and
                        integration of any previously opened required QA PR. Wait for changed evidence if that PR is still open.
                        """))
                .to("tack:act?id=qa-defect-retest-context&toolProfile=" + WorkspaceReadonlyToolProfile.ID)
                .setHeader(TackHeaders.PROMPT, simple("""
                        Retest the original failure on the verified merged revision using the same system runtime path as
                        Test execution.
                        Check readiness first. Record a failed or unavailable retest and route a runtime
                        blocker to Architect. A passing component check counts only if it directly reproduces and exercises
                        the original failure and required acceptance. Add missing regression coverage and await integration
                        of any required QA PR before closing. Preserve exact execution evidence.
                        """))
                .to("tack:act?id=qa-defect-retest-execution&toolProfile=" + QualitySourceControlWriteToolProfile.ID)
                .setHeader(TackHeaders.PROMPT, constant("""
                        Does current retest evidence demonstrate that the originally failed behavior is now fixed and the
                        relevant acceptance behavior passes? Answer yes only for direct evidence on current integrated source,
                        and only when any regression-test PR required by this retest is already merged. An open/unmerged
                        QA regression-test PR means no even if the local test execution passes.
                        """))
                .to("tack:decide?id=qa-defect-fixed")
                .setHeader(TackHeaders.PROMPT, simple("""
                        Update the selected defect and its originating test with the retest evidence. DEFECT FIXED:
                        ${exchangeProperty.decision.qa-defect-fixed.result}
                        Act only on a selected Defect and verified originating Test.
                        If yes, close the Defect as done and close the Test only when its own integrated automation and
                        required behavior evidence are complete. If no, keep the Defect in-progress and move its Test to
                        in-review when its required QA PR is open. Record pending evidence or the concrete retest failure
                        for PM, Architect and the repair engineer.
                        """))
                .to("tack:act?id=qa-defect-retest-update&toolProfile=" + QualityManagementToolProfile.ID);

        from("direct:qa-focus-epic-evidence")
                .routeId("qa-focus-epic-evidence")
                .to("direct:qa-epic-evidence");

        from("direct:qa-epic-evidence")
                .routeId("qa-epic-evidence")
                .setHeader(TackHeaders.THOUGHT_PURPOSE, constant(
                        "Exact Epic, Test and related Defect locators, integrated versions and behavioral evidence for PO acceptance."))
                .to("tack:thought-enter?name=qa-epic-evidence-focus&maxTokens=400")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Assess the active Epic against its PO-authored Given/When/Then acceptance using current integrated
                        Story implementation plus test/system behavior evidence. Read only child work/evidence needed.
                        Add a concise evidence comment on the Epic when results change: behaviors proven, tests/executions supporting
                        them, unresolved gaps, and open defect findings. PO owns the acceptance decision and Epic status.
                        """))
                .to("tack:act?id=qa-epic-evidence&toolProfile=" + QualityManagementToolProfile.ID)
                .to("tack:thought-exit?name=qa-epic-evidence-focus");

        from("direct:qa-focus-coordination")
                .routeId("qa-focus-coordination")
                .to("direct:qa-awareness");

        from("direct:qa-awareness")
                .routeId("qa-awareness")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Use the current-mission shared channel for ordinary team coordination. Send/reply once only when QA
                        evidence, new defect, retest result, acceptance ambiguity, testability issue, or validation
                        limitation will help PO, PM, Architect, or Developer act sooner. QA reports evidence; it does not
                        create merge-approval rituals or require a "green" chat phrase. Missing channel access is onboarding
                        work, not a reason to use a DM. Avoid generic status.
                        """))
                .to("tack:act?id=qa-awareness&toolProfile=" + TeamChatToolProfile.ID);

        from("direct:qa-focus-complete")
                .routeId("qa-focus-complete")
                .setProperty("decision.qa-mission-complete.result", constant("yes"));

        from("direct:qa-focus-wait")
                .routeId("qa-focus-wait")
                .delay(120000)
                .to("direct:qa-focus-refresh");
    }
}
