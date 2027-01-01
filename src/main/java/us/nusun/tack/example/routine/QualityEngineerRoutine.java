package us.nusun.tack.example.routine;

import jakarta.enterprise.context.ApplicationScoped;
import us.nusun.tack.framework.run.AgentRun;
import us.nusun.tack.framework.run.AgentRunStore;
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

import static org.apache.camel.builder.PredicateBuilder.and;

@ApplicationScoped
public class QualityEngineerRoutine extends RouteBuilder implements RoutineProvider {
    public static final String ID = "software-team/quality-engineer";

    private static final String REPORT_FAILURE = """
            For a new failure, first check the Test's saved reproduction on the verified
            release against the required journey or pinned API. An unreachable user action
            counts even if the handler works. Separate product failures from broken checks,
            expected rejections, mock behavior and work still awaiting implementation.
            A broken test, wrong target or missing fixture leaves coverage incomplete.
            Keep it on the Test and take it to foundation yourself. Stop before filing.
            Only for a demonstrated product failure, give the covering Story or Defect
            owner the evidence once, or file a planned Defect with defect label and no-priority.
            Include expected vs observed behavior, steps, release and Test evidence.
            Link the originating Test as related. Leave Epic, priority and assignment
            to triage. Do this before waiting for automation or another deployment.
            """;

    private final AgentRunStore runs;

    public QualityEngineerRoutine(AgentRunStore runs) {
        this.runs = runs;
    }

    @Override
    public List<RoutineDefinition> routines() {
        return List.of(routine());
    }

    public RoutineDefinition routine() {
        return RoutineDefinition.builder(ID)
                .name("Quality Engineer")
                .main("Engineer system-level behavioral evidence for Epic completion.",
                        "direct:example-software-team-quality-engineer")
                .subroutine("foundation", "Prepare reusable black-box coverage in the System.", "direct:qa-focus-foundation")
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
                        behavioral evidence, execution limits and outstanding questions. Separate code you
                        can write from live assertions you can run. Keep the next missing case and changed pin.
                        """))
                .to("tack:thought-enter?name=qa-root&maxTokens=950")
                .to("direct:qa-focus-test-planning")
                .setProperty("decision.qa-mission-complete.result", constant("no"))
                .loopDoWhile(exchangeProperty("decision.qa-mission-complete.result").isNotEqualTo("yes"))
                    .setHeader(TackHeaders.PROMPT, constant("""
                            Verify a repair before adding more scenarios. For a merged product
                            fix choose defect-retest to check deployment, even if the last build
                            was pending. For a merged harness repair choose test-engineering to
                            rerun the affected case. Keep active Epics and required Tests in scope.
                            After acceptance, check the project for a new Epic. Give it its own assessment and Final.
                            A test harness failure needs your System correction via foundation,
                            even during Final. Close an executed assessment once its PR is merged.
                            - defect-retest: a Defect has a merged fix. Retest independently of other
                              Stories, even if the ticket still says in-review or names the engineer.
                            - defect-feedback: an implemented revision has reproducible product-failure evidence.
                              A starter's expected example responses are never grounds for a Defect.
                              Confirm a discrepancy in delivered behavior first. A planned Story or an in-flight
                              contract amendment is a dependency. Never duplicate it as a Defect.
                            - test-review: reconcile an open Test awaiting closure, PR merge or a review decision.
                              You own this even when a teammate says the PO or Architect must close your Test.
                            - foundation: fix any changes requested on your System PR first. You are the
                              author. ARCH reviews and merges. Waiting for the reviewer to edit your branch
                              would strand it. A known mismatch between tests and the reviewed API, stale
                              helper, missing fixture or unimplemented scenario is actionable immediately.
                              Choose this to publish required reruns that exist only in your sandbox.
                            - test-engineering: run available black-box checks or explore changed behavior.
                              Run Final verification after all required Stories are done and deployed.
                            - explore: try a newly available browser journey or reproduce a PO
                              finding. API checks leave the UI untested. You can open an early assessment.
                            - test-planning: an Epic lacks an assessment or Final verification, a dependency
                              has cleared, or scope, test ownership or regression needs changed. An unchanged
                              plan with a gated Final calls for secondary work, not replanning.
                            - epic-evidence: publish results on the Epic once per material change.
                              After publication leave acceptance to PO. Never repost unchanged results.
                            - coordination: send a new verified finding or answer a fresh question that helps another role act.
                            - refresh: look up a missing Epic, Test or pending review decision once. Release
                              readiness belongs to test-engineering. After a pending build check, choose
                              independent coverage or secondary work.
                            - complete: every required product Epic is accepted and done, no QA test engineering/evidence remains,
                              no repaired defect awaits retest, and no unresolved QA finding remains.
                            - secondary: seek independent coverage while your primary check is blocked.
                            Work from the most recent direct observations first. Coordination reports are leads for verification.
                            A planned Final with unfinished Stories is ineligible for test-engineering or test-review.
                            Browser access is checked inside test-engineering with sandbox_exec. A read-only
                            planning or observation profile says nothing about that capability.
                            Choose test-engineering to verify a merged implementation for a selected Test.
                            The release activity can recover missing build evidence. A digest first observed
                            after merge could already be the intended release. Never wait for a second rollout.
                            """))
                    .to("tack:decide?id=qa-focus&choices=defect-retest,defect-feedback,test-review,test-engineering,explore,"
                            + "foundation,test-planning,epic-evidence,coordination,refresh,complete,secondary")
                    .toD("direct:qa-focus-${exchangeProperty.decision.qa-focus.result}")
                .end()
                .end()
                .to("tack:thought-exit?name=qa-root");

        from("direct:qa-focus-refresh")
                .routeId("qa-orientation")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Refresh one mutable fact. First check the least recently checked open Defect by its
                        task ID, even if last seen awaiting triage or assigned to engineering. Read
                        the latest handoff for an in-review fix and check its PR. Return the current
                        ticket, title and status. A verified merge goes to defect-retest.
                        For a pending PR look up its current state. A merge hands the Test and revision
                        to test-engineering for release checks. A request for changes goes to foundation.
                        Check the latest Epic handoff for an unverified product failure or newly
                        delivered interaction. Take it to explore, even with an open automation PR.
                        If no Test is known, find the ready Epic and its children for planning.
                        Skip source review. Stop at the first actionable fact or unchanged prerequisite.
                        """))
                .to("tack:act?id=qa-orientation&toolProfile=" + WorkspaceReadonlyToolProfile.PLANNING_ID);

        from("direct:qa-focus-test-planning")
                .routeId("qa-focus-test-planning")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Plan Tests only. Find the active or ready Epic, its acceptance criteria and
                        existing child Tests and open Defects. Preserve each ID with its title, label
                        and status. Check in-review and in-progress Defects for a fix handoff.
                        Check the latest Epic comments for a reported failure on a delivered slice.
                        Carry its action, actual result and revision forward if QA has not checked
                        it on this build. A passing check on an older release does not settle it.
                        If covered, return the next missing check or merged-fix candidate immediately.
                        Treat a suspected problem as a case to exercise. Leave investigation, execution
                        and filing Defects to their respective activities.
                        Default to two QA-owned Tests per Epic, independent of Story count. Create only
                        missing coverage. Attach the test label, Epic subtask relation and yourself.
                        1. System assessment, to-do immediately. Build a reusable black-box suite in
                        the System, exercise available behavior early and record scope and limitations.
                        Split only for distinct fixtures, timing or risks that need separate evidence.
                        Leave new exploratory work on a delivered slice to explore. Avoid planning
                        comments when the existing Tests already describe the work.
                        2. Final verification, planned. Promote to to-do after required Stories are done
                        and their implementations deployed. Rerun after fixes or relevant release changes.
                        Cover the user journey, mistakes, concurrent actions and recovery. Keep expected
                        behavior distinct from results. Use update_task_status only to promote a ready Test.
                        Carry one actionable Test and the next case into selection.
                        """))
                .to("tack:act?id=qa-test-planning&toolProfile=" + QualityManagementToolProfile.PLANNING)
                .removeProperty("decision.qa-plan-next.result")
                .choice()
                    // On the first successful plan, check for an open assessment
                    // before editing. Later planning can redirect to a retest or Final.
                    .when(and(exchangeProperty("act.qa-test-planning.outcome").isEqualTo("SUCCEEDED"),
                            exchangeProperty("act.qa-test-planning.interrupted").isNotEqualTo(true),
                            exchangeProperty("act.qa-foundation-context.outcome").isNull()))
                        .to("direct:qa-focus-foundation")
                    .otherwise()
                        .to("direct:qa-after-planning")
                .end();

        from("direct:qa-after-planning")
                .routeId("qa-after-planning")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Choose the first applicable next action from current evidence.
                        - retest: a Defect has a reported merge to verify.
                        - explore: a reported product failure still needs reproduction on the
                          current release. Do this before unrelated test maintenance.
                        - assessment: a non-Final Test remains open, including in-progress,
                          blocked and in-review. Name that Test, even if earlier Tests are done.
                        - explore also when all assessments are done and Final still needs Stories.
                        - final: only Final verification remains and all required Stories are done.
                        - none: there is no active Epic with Test records.
                        """))
                .to("tack:decide?id=qa-plan-next&lane=low-pass&choices=retest,explore,assessment,final,none")
                .choice()
                    .when(exchangeProperty("decision.qa-plan-next.result").isEqualTo("retest"))
                        .to("direct:qa-focus-defect-retest")
                    .when(exchangeProperty("decision.qa-plan-next.result").isEqualTo("assessment"))
                        .to("direct:qa-focus-foundation")
                    .when(exchangeProperty("decision.qa-plan-next.result").isEqualTo("explore"))
                        .to("direct:qa-focus-explore")
                    .when(exchangeProperty("decision.qa-plan-next.result").isEqualTo("final"))
                        .to("direct:qa-focus-test-engineering")
                .end();

        from("direct:qa-focus-explore")
                .routeId("qa-focus-explore")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Select one early assessment for the new user interaction or PO finding. Check
                        the active Epic, latest comments and child Tests. Before creating work,
                        return NOOP if already exercised on this revision, no new risk exists
                        or the journey is only planned. Preserve completed results. Reuse the
                        open assessment covering this journey, including a partially created one.
                        If no open assessment covers the reported risk or untested browser
                        journey, create one QA-owned Test for that interaction, label it test and
                        link it as a child of the Epic. Keep Final separate and unchanged.
                        Verify the Test, owner and Epic link. Claim the early Test in-progress.
                        Return SUCCEEDED with its ID, the live slice, owning services and the exact
                        action and expected result. The next activity finds the Route and runs it.
                        If the Test cannot be verified, return BLOCKED.
                        Skip status commentary and release checks.
                        """))
                .to("tack:act?id=qa-exploration-select&toolProfile=" + QualityManagementToolProfile.PLANNING)
                .filter(exchangeProperty("act.qa-exploration-select.outcome").isEqualTo("SUCCEEDED"))
                    .to("direct:qa-check-release")
                .end();

        from("direct:qa-focus-foundation")
                .routeId("qa-focus-foundation")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Confirm an open assessment on this Epic by ID, or a specific broken
                        check on an active Final. Without either return NOOP. The Epic and
                        System are enough to write the first scenario. Final execution stays gated.
                        List the System's open PRs once. Ignore wiring and other
                        authors. If your PR is open and only review is pending, return NOOP.
                        Carry requested changes forward from the Test or review handoff.
                        Leave review lookup to test-review and unpublished work to the checkout.
                        Claim your to-do Test once. For an in-progress Test return
                        SUCCEEDED with the Test ID, System, known branch or PR, contract locator
                        and one case with its action and expected result. The next step
                        inspects the actual checkout, including any uncommitted changes.
                        """))
                .to("tack:act?id=qa-foundation-context&toolProfile=" + QualityManagementToolProfile.CLAIM)
                .filter(exchangeProperty("act.qa-foundation-context.outcome").isEqualTo("SUCCEEDED"))
                    .to("direct:qa-author-coverage")
                .end();

        from("direct:qa-focus-test-review")
                .routeId("qa-focus-test-review")
                .setHeader(TackHeaders.THOUGHT_PURPOSE, constant("""
                        One Test only: ID, verdict, outstanding checks and linked Defect disposition.
                        Keep the Test's own automation PR and merge separate from any product repair.
                        """))
                .to("tack:thought-enter?name=qa-test-review-focus&maxTokens=350")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Reconcile only the selected Test. Read its Epic and latest execution comment.
                        Verify any reported Defect by ticket. A comment alone leaves filing outstanding.
                        """ + REPORT_FAILURE + """
                        Check only this Test's required automation. Leave other Tests and their
                        PRs for separate reviews. Report any new Defect ID and who acts next.
                        For Final recheck required Stories. If scope changed during the run,
                        preserve partial findings and leave Final open until the new work is deployed.
                        Match the tested System revision to integrated automation. A feature
                        listing or earlier PR merge cannot cover a later local binding fix.
                        A broken probe or unmerged fix needs foundation and a rerun from main.
                        Keep the Test in-progress. For completed checks on the applicable revision,
                        close the Test with update_task_status and read it back. Record the
                        verdict separately. FAIL still completes an executed assessment and needs defect handling.
                        PO acceptance, Architect disposition and PM permission are never Test prerequisites.
                        Never rerun unchanged checks solely to obtain closure. Leave an open required
                        test-code PR in-review while waiting for integration. After verified integration, resume
                        in-progress when behavior still needs execution. Concrete source feedback or unmerged closure
                        also returns it to in-progress for revision. Record the exact merge and checks.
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
                        Select only. Execution, browser access and release checks are in the next activities.
                        Read your assessment and Final verification with their Epic. A missing Final
                        must not block early checks. Report missing Tests for planning. Select Final
                        only after all required Stories are done and deployed. Then promote it to to-do. Check all
                        statuses. A merged assessment PR with current integrated evidence needs test-review.
                        Only missing execution or a relevant change warrants returning to in-progress.
                        Check the known assessment by ID even in-review. A pending System test PR
                        prevents closure, but you can still exercise delivered behavior independently.
                        Keep the PR state intact. Select ONE Test. Name its exact ticket and ONLY its
                        required components. Skip integration-only waits after execution. Once selected,
                        avoid further selection comments. Prioritize reconciling already merged test PRs. Verify the test label, Epic parent, Gherkin,
                        owning repository and done prerequisites before claiming to-do. A ready Epic permits early test
                        authoring. For an in-progress Test with confirmed parent and scope, return it immediately.
                        A done Epic permits a clarified retest after PO rejects a related Defect and records
                        expected behavior. Use the dedicated status tool.
                        """))
                .to("tack:act?id=qa-test-work-select&toolProfile=" + QualityManagementToolProfile.ID)
                .setHeader(TackHeaders.PROMPT, constant("""
                        Choose the next activity. Selection only reads and manages work.
                        - release: reach the execution sandbox through a release check. Choose
                          this for an outstanding run or rerun, even with a known release.
                          Recheck a repaired scenario before writing unrelated coverage.
                        - revise: the selected case itself is missing or needs correction.
                        - none: no actionable Test was selected.
                        """))
                .to("tack:decide?id=qa-next-test-step&choices=revise,release,none")
                .to("direct:qa-after-selection");

        from("direct:qa-after-selection")
                .routeId("qa-after-selection")
                .choice()
                    .when(exchangeProperty("decision.qa-next-test-step.result").isEqualTo("revise"))
                        .to("direct:qa-author-coverage")
                    .when(exchangeProperty("decision.qa-next-test-step.result").isEqualTo("release"))
                        .to("direct:qa-check-release")
                .end();

        from("direct:qa-check-release")
                .routeId("qa-check-release")
                .to("direct:qa-resolve-release")
                .to("direct:qa-after-release");

        from("direct:qa-resolve-release")
                .routeId("qa-resolve-release")
                .to("direct:qa-assess-release")
                .filter(exchangeProperty("decision.qa-release-ready.result").isEqualTo("rolling"))
                    .to("direct:qa-wait-rollout")
                    .to("direct:qa-assess-release")
                .end();

        from("direct:qa-wait-rollout")
                .routeId("qa-wait-rollout")
                .delay(90000);

        from("direct:qa-assess-release")
                .routeId("qa-assess-release")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Locate the deployment for the Test just selected. An early assessment can
                        exercise any delivered slice while Stories remain open. Keep that Test ID.
                        Inspect OpenShift directly, even if the deployment handoff is missing.
                        Return one release receipt per required service using tool guidance.
                        Resolve implementation PRs in the base repository.
                        Check the merge commit even if an earlier handoff named a superseded author head.
                        Discover missing URLs from Routes. Recheck the ready Pod and Route. Reuse verified
                        PR, clone COMMIT, IMAGE_DIGEST and Registry pin for the same image. Look up
                        missing or changed fields once. Ignore unrelated services and open work.
                        A starter permits preparation. A required merged change on an older image
                        needs rollout. For either, name the prerequisite and return promptly.
                        Carry applicable System checks and merged revision into execution. Skip
                        application source inspection and selector discovery here. A reported defect
                        on a live implementation is ready to reproduce before a fix exists.
                        For independent local non-platform tests use their documented revision and runtime.
                        """))
                .to("tack:act?id=qa-release-evidence&toolProfile=" + WorkspaceReadonlyToolProfile.RELEASE_ID)
                .setHeader(TackHeaders.PROMPT, constant("""
                        Choose the activity that takes over from the read-only release check.
                        - execute: open the sandbox to run the selected case on the verified release.
                          Rerun an integrated test repair against the same application image.
                          For a product repair verify the running image contains the fix first.
                          Reproduce fresh reports even without regression code.
                          Missing results or an expected failure on a live slice means execute now. Ignore unrelated open
                          Stories for an early assessment. Only a Final requires all its Stories done.
                        - author: required coverage is missing, your harness failed or your PR needs a correction.
                          Feedback for you takes priority even when live testing is blocked.
                        - build-failed: a named implementation PipelineRun has a failed build step.
                          A behavioral FAIL belongs to defect-feedback or retest.
                        - rolling: required build or rollout still in progress. A matching ready
                          Pod means rollout is complete, even when tests have not run.
                        - blocked: a concrete prerequisite prevents execution, such as starter-only
                          behavior or a PR awaiting someone else's action. Name the missing prerequisite.
                        """))
                .to("tack:decide?id=qa-release-ready&choices=execute,build-failed,author,rolling,blocked");

        from("direct:qa-after-release")
                .routeId("qa-after-release")
                .choice()
                    .when(exchangeProperty("decision.qa-release-ready.result").isEqualTo("execute"))
                        .to("direct:qa-test-behavior")
                    .when(exchangeProperty("decision.qa-release-ready.result").isEqualTo("author"))
                        .to("direct:qa-author-coverage")
                    .when(exchangeProperty("decision.qa-release-ready.result").isEqualTo("build-failed"))
                        .to("direct:qa-build-feedback")
                    .otherwise()
                        .delay(60000)
                .end();

        from("direct:qa-build-feedback")
                .routeId("qa-build-feedback")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Stop without writing unless you have a failed PipelineRun and failed step.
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
                        Check one System test. For a case label without criteria, read the selected
                        Test with get_task. Match by behavior across scenarios. Verify kind System
                        and name in catalog-info.yaml, then branch, status and diff. If the local
                        patch addresses this case, hand it to verification immediately as PARTIAL
                        with the remaining check. Keep the working tree intact.
                        For missing coverage fetch the upstream default branch and check tracked files.
                        For requested changes use the open PR branch. After a merge branch from updated
                        upstream, even when a squash means the old head is absent from Git history.
                        Use the pinned API for payloads and acceptance for expected user behavior.
                        Read only the nearest scenario, relevant bindings and helpers. Already covered
                        on the integrated revision? Cite the assertion and revision and return NOOP.
                        A private probe or API-only scenario leaves a browser regression uncovered.
                        Extend the existing suite for the missing behavior.
                        Work under tests/ only. Do not read Component internals or derive expectations
                        from implementation. Use observed controls. Leave live checks to execution.
                        A deployment is unnecessary. Use git rev-parse --show-toplevel and
                        git status -sb. Pass the absolute checkout path, branch,
                        changed files, projectId, Test taskId, full ticket, contract revision
                        and expected behavior to verification.
                        Leave verification, commit and submission for the next activity. Return
                        BLOCKED with the missing prerequisite if unable to edit.
                        """))
                .to("direct:qa-coverage-pass")
                .filter(exchangeProperty("act.qa-author-coverage.budgetExhausted").isEqualTo(true))
                    .setHeader(TackHeaders.PROMPT, constant("""
                            Resume the same System test edit. Check status and diff, preserve the current
                            work, finish one assertion or helper only. Hand the exact checkout and change
                            to verification. Skip discovery, validation, commit, push and PR creation.
                            """))
                    .to("direct:qa-coverage-pass")
                .end()
                .filter(and(exchangeProperty("act.qa-author-coverage.interrupted").isNotEqualTo(true),
                        exchangeProperty("act.qa-author-coverage.budgetExhausted").isNotEqualTo(true),
                        exchangeProperty("act.qa-author-coverage.outcome").in("SUCCEEDED", "PARTIAL")))
                    .to("direct:qa-verify-coverage")
                .end();

        from("direct:qa-coverage-pass")
                .routeId("qa-coverage-pass")
                .to("tack:act?id=qa-author-coverage&toolProfile=" + QualitySourceControlWriteToolProfile.TEST_EDIT_ID);

        from("direct:qa-verify-coverage")
                .routeId("qa-verify-coverage")
                .setHeader(TackHeaders.PROMPT, simple("""
                        Authored patch: ${exchangeProperty.act.qa-author-coverage.summary}
                        Check git status -sb and git diff in that exact checkout. Verify the
                        branch and untracked files before testing. Never switch branches or
                        create a second clone to recover a missing diff. Review the changed
                        bindings. Check whose page and state each assertion uses after switching
                        users. A missing required control must fail the test.
                        Run one binding check for this patch. Select the changed case by tag or
                        name. With positive counts, all skipped and exit zero, finish immediately.
                        For SUCCEEDED start the summary with projectId, Test taskId and full ticket.
                        Include absolute checkout path, branch, files, scenario, command and counts.
                        Local binding evidence qualifies the patch for review only.
                        For zero cases, test errors or misleading assertions return PARTIAL with
                        the correction needed. Preserve product failures. Leave live verification
                        pending and Git writes to submission.
                        """))
                .to("direct:qa-verification-pass")
                .filter(exchangeProperty("act.qa-verify-coverage.interrupted").isEqualTo(true))
                    .setHeader(TackHeaders.PROMPT, constant("""
                            Recover the interrupted local check. Confirm branch, diff and saved
                            report in the same System checkout. Use the completed observations
                            for that diff. Run only a missing check. Return SUCCEEDED only with
                            the verified change, scenario, command, result and limits. If unclear,
                            return PARTIAL with the unresolved issue. Leave live checks pending.
                            """))
                    .to("direct:qa-verification-pass")
                .end()
                .filter(and(exchangeProperty("act.qa-verify-coverage.interrupted").isNotEqualTo(true),
                        exchangeProperty("act.qa-verify-coverage.budgetExhausted").isNotEqualTo(true),
                        exchangeProperty("act.qa-verify-coverage.outcome").isEqualTo("SUCCEEDED")))
                    .to("direct:qa-submit-coverage")
                .end();

        from("direct:qa-verification-pass")
                .routeId("qa-verification-pass")
                .to("tack:act?id=qa-verify-coverage&toolProfile=" + QualitySourceControlWriteToolProfile.TEST_VERIFY_ID);

        from("direct:qa-submit-coverage")
                .routeId("qa-submit-coverage")
                .setHeader(TackHeaders.PROMPT, simple("""
                        Verification: ${exchangeProperty.act.qa-verify-coverage.summary}
                        Use the verified absolute checkout path. Match the System, branch
                        and diff including untracked files. Stop on a mismatch.
                        Commit only the intended tests/ changes. Check existing remote head and PR
                        before pushing. Update the same open PR for corrections, otherwise open one
                        System PR. Resolve the Test with get_task(taskId) or get_task_by_ticket_id
                        using projectId and the full ticket. If missing, return the PR and head for
                        reconciliation. Never search sandbox files for task IDs. Record commands,
                        results, limits, PR and verified head on the Test. Request Architect review.
                        Move to in-review only for an open PR.
                        Leave integrated behavioral verification outstanding.
                        """))
                .to("tack:act?id=qa-submit-coverage&toolProfile=" + QualitySourceControlWriteToolProfile.TEST_AUTHORING_ID);

        from("direct:qa-test-behavior")
                .routeId("qa-test-behavior")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Execute the selected Test on the just-verified release. Start with its
                        product checks in the System checkout. Use the published version and
                        release receipts already supplied. Match each base URL to the role
                        it serves. Prove setup and one real interaction before expanding a new
                        suite. If the Pod changed, stop for a new receipt. Diagnose test code
                        yourself and leave product internals to engineering.
                        For a fresh report first reproduce just the interaction and its postcondition.
                        On a shared stateful service check that the fixture is still in the required
                        phase. Separate a missing precondition from an observed rule violation.
                        Otherwise run the relevant scenario first. Save output to a file.
                        Stop at a demonstrated mismatch and record it immediately, even if more
                        cases remain. If the required regression is missing and there is no fresh
                        report, name the missing case for foundation and stop. Do not rebuild the
                        suite in temporary scripts.
                        For Final require all Stories done and deployed. Start from clean,
                        current System main. Record git rev-parse HEAD before running the full
                        suite and browser journey. A stale branch, local edits or a harness
                        failure make Final incomplete. Preserve the evidence and return PARTIAL
                        for foundation. Leave edits and commits to test authoring.
                        Follow actual UI controls on a phone viewport. Confirm the intended choice
                        is enabled and selected before submit. Verify the same user's resulting
                        state after reload and in any independent session required by this Test.
                        For the first state change, read it back through the public contract
                        with a unique value. Verify the observer's view and privacy. A static
                        example on a required path cannot demonstrate delivered behavior.
                        For API checks match status, media type, body and side effects to the pinned
                        operation. Check state after rejected, stale and concurrent writes. Include
                        malformed payloads and closed schema violations when testing input validation.
                        Your only write to Kaneo is the result on this Test. Reuse an existing
                        matching comment. Include the tested System revision, API version, commit
                        and image per service, time, Route, method, path, status and expected vs
                        actual results. Verify the saved identifiers. For local checks report only
                        their actual runtime and stop what you start.
                        A failing product check is valid evidence. Report the assessment as
                        SUCCEEDED if executed or PARTIAL if incomplete, with its separate verdict,
                        new failure and outstanding checks. A comment is evidence. The following
                        review files any Defect and updates status. Leave both pending.
                        """))
                .to("direct:qa-execution-pass")
                .filter(exchangeProperty("act.qa-test-engineering-step.budgetExhausted").isEqualTo(true))
                    .setHeader(TackHeaders.PROMPT, constant("""
                            Recover this Test's results from the previous observations, saved reports
                            and latest Test comment. Keep the same revision and inputs. Do not repeat
                            writes or rerun completed checks. Record any missing evidence once with
                            release identifiers, expected and actual behavior, and outstanding cases.
                            If results cannot be recovered, report BLOCKED. Leave status to review.
                            """))
                    .to("direct:qa-execution-pass")
                .end()
                .filter(and(exchangeProperty("act.qa-test-engineering-step.interrupted").isNotEqualTo(true),
                        exchangeProperty("act.qa-test-engineering-step.outcome").in("SUCCEEDED", "PARTIAL")))
                    .to("direct:qa-focus-test-review")
                .end();

        from("direct:qa-execution-pass")
                .routeId("qa-execution-pass")
                .to("tack:act?id=qa-test-engineering-step&toolProfile=" + QualitySourceControlWriteToolProfile.TEST_EXECUTION_ID);

        from("direct:qa-focus-defect-feedback")
                .routeId("qa-focus-defect-feedback")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Handle one new discrepancy from a Test. For an HTTP failure verify the
                        operation, response schema and actual postcondition. Without a behavioral
                        result return to execution. Send product ambiguity to PO. Keep test
                        corrections in the System and record outstanding work on the Test.
                        """ + REPORT_FAILURE))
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
                        Select one open Defect with a reported fix. Read its Epic via subtask and the
                        originating Test via related. Verify the reproduction and the actual PR merge
                        in the base repository. Return SUCCEEDED with the Defect and Test IDs, affected
                        service, merge commit and original failed cases. A closed Test is still a valid
                        source. An open regression PR prevents closure but permits a live retest.
                        Without a verified merge return BLOCKED. If no candidate remains return NOOP.
                        """))
                .to("tack:act?id=qa-defect-retest-context&toolProfile=" + WorkspaceReadonlyToolProfile.PLANNING_ID)
                .filter(exchangeProperty("act.qa-defect-retest-context.outcome").isEqualTo("SUCCEEDED"))
                    .to("direct:qa-reproduce-defect")
                .end();

        from("direct:qa-reproduce-defect")
                .routeId("qa-reproduce-defect")
                .to("direct:qa-resolve-release")
                .choice()
                    .when(exchangeProperty("decision.qa-release-ready.result").isEqualTo("execute"))
                        .to("direct:qa-run-retest")
                    .otherwise()
                        .to("direct:qa-after-release")
                .end();

        from("direct:qa-run-retest")
                .routeId("qa-run-retest")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Use the release just verified. Retest the original failure now. For browser
                        issues use the served controls, submit and check the resulting state. Reuse
                        the existing probe or System test. A missing regression PR does not prevent
                        a live check. Report the action, observed result, revision and any missing
                        automation. Leave edits and submission to foundation. Leave ticket updates
                        to the next activity. Return BLOCKED if the check could not run.
                        """))
                .to("tack:act?id=qa-defect-retest-execution&toolProfile=" + QualitySourceControlWriteToolProfile.TEST_EXECUTION_ID)
                .filter(and(exchangeProperty("act.qa-defect-retest-execution.interrupted").isNotEqualTo(true),
                        exchangeProperty("act.qa-defect-retest-execution.outcome").in("SUCCEEDED", "PARTIAL")))
                    .to("direct:qa-retest-result")
                .end();

        from("direct:qa-retest-result")
                .routeId("qa-retest-result")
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
                        Use the verified release and observed results. If no case ran, leave status
                        unchanged. An unpublished regression is your own work for foundation.
                        If yes, return a previously executed Final verification to to-do for a full rerun
                        after the repair. Close the Defect as done and close other Tests only when their integrated automation and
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
                        them, exact tested revisions, failures, unresolved gaps and limitations. Distinguish
                        completed assessments from passing results. A failed Final requires repair and rerun. PO owns the acceptance decision and Epic status.
                        """))
                .to("tack:act?id=qa-epic-evidence&toolProfile=" + QualityManagementToolProfile.ID)
                .to("tack:thought-exit?name=qa-epic-evidence-focus");

        from("direct:qa-focus-coordination")
                .routeId("qa-focus-coordination")
                .to("direct:qa-awareness");

        from("direct:qa-awareness")
                .routeId("qa-awareness")
                .setHeader(TackHeaders.PROMPT, constant("""
                        You own Test readiness. A request to try a slice early can start an assessment
                        without changing Final's prerequisites. Verify the required children in Kaneo.
                        Use the current-mission shared channel for ordinary team coordination. Send/reply once only when QA
                        evidence, new defect, retest result, acceptance ambiguity, testability issue, or validation
                        limitation will help PO, PM, Architect, or Developer act sooner. QA reports evidence; it does not
                        create merge-approval rituals or require a "green" chat phrase. Missing channel access is onboarding
                        work, not a reason to use a DM. Avoid generic status.
                        """))
                .to("tack:act?id=qa-awareness&toolProfile=" + TeamChatToolProfile.ID);

        from("direct:qa-focus-complete")
                .routeId("qa-focus-complete")
                .choice()
                    .when(exchange -> ProductOwnerRoutine.activeForMission(runs, exchange.getProperty("agentRun",
                            AgentRun.class).missionId()))
                        .to("direct:qa-focus-secondary")
                    .otherwise()
                        .setProperty("decision.qa-mission-complete.result", constant("yes"))
                .end();

        from("direct:qa-wait-review")
                .routeId("qa-wait-review")
                .choice()
                    .when(exchangeProperty("act.qa-submit-coverage.outcome").in("SUCCEEDED", "PARTIAL"))
                        .removeProperty("act.qa-submit-coverage.outcome")
                        .removeProperty("decision.qa-next-test-step.result")
                        .to("direct:qa-focus-test-review")
                    .when(exchangeProperty("decision.qa-next-test-step.result").isEqualTo("none"))
                        .removeProperty("decision.qa-next-test-step.result")
                        .to("direct:qa-focus-test-planning")
                    .otherwise()
                        .to("direct:qa-focus-refresh")
                .end();

        from("direct:qa-focus-secondary")
                .routeId("qa-focus-secondary")
                .choice()
                    .when(and(exchangeProperty("decision.qa-plan-next.result").isEqualTo("assessment"),
                            exchangeProperty("act.qa-test-work-select.outcome").isNull()))
                        .to("direct:qa-focus-test-engineering")
                    .otherwise()
                        .to("direct:qa-consider-work")
                .end();

        from("direct:qa-consider-work")
                .routeId("qa-consider-work")
                .setHeader(TackHeaders.PROMPT, constant("""
                        What can you finish independently of the next deployment?
                        - defect-retest: an actual fix merged, even during other work.
                        - test-review: an executed assessment needs closure or a PR needs disposition.
                        - foundation: a to-do assessment needs its first executable scenario,
                          even before Story assignment. Also use it when a fixture needs repair or a check
                          exists only in your sandbox or by hand. You can push it and open a System PR here.
                          A probe script outside the System is unfinished coverage. Turn the first
                          observed browser failure into a repeatable black-box regression now,
                          even while its repair is pending. API assertions cannot exercise controls.
                        - explore: an untested slice or new walkthrough finding is available.
                        - test-engineering: run a changed slice or an unexecuted Test.
                        - test-planning: the Epic lacks an assessment or Final.
                        - wait: only external work remains. Name the missing evidence.
                          Skip unchanged release, PR and board checks.
                        """))
                .to("tack:decide?id=qa-capacity&lane=low-pass&choices=defect-retest,explore,foundation,test-review,test-engineering,test-planning,wait")
                .setHeader(TackHeaders.DECISION, body())
                .toD("direct:qa-focus-${exchangeProperty.decision.qa-capacity.result}");

        from("direct:qa-focus-wait")
                .routeId("qa-focus-wait")
                .delay(120000)
                .to("direct:qa-wait-review");
    }
}
