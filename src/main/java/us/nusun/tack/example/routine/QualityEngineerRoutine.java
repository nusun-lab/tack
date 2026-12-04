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
                .to("tack:thought-enter?name=qa-root&maxTokens=450")
                .to("direct:qa-focus-refresh")
                .setProperty("decision.qa-mission-complete.result", constant("no"))
                .loopDoWhile(exchangeProperty("decision.qa-mission-complete.result").isNotEqualTo("yes"))
                    .setHeader(TackHeaders.PROMPT, constant("""
                            Choose exactly one highest-value QA focus.
                            - defect-retest: an in-progress defect has merged-fix evidence and needs QA retest.
                            - defect-feedback: a test has reproducible product-failure evidence not already represented
                              by an open defect.
                            - test-review: an assigned Test's PR changed state or requires source work after review.
                            - test-engineering: an assigned to-do/in-progress Test has actionable authoring or execution work.
                            - test-planning: a non-planned test lacks QA ownership; a dependency-ready planned Test
                              can enter the executable queue; a Test needs QE-owned reset to to-do after PO rejected its
                              linked Defect and clarified intent; a recorded PO decision changes Test intent; an obsolete
                              Test should be archived; or a verified ready or active Product Owner Epic
                              lack sufficient test coverage and QA has room for roughly 2-3 active and 2-3 queued
                              executable test units.
                            - epic-evidence: one active Epic's implementation/test work is sufficiently settled to publish
                              a current acceptance-evidence summary for PO.
                            - coordination: send a specific finding or respond to a fresh question that helps another role act.
                            - refresh: a known project, Test, PR or runtime fact may have changed and needs a targeted read.
                            - complete: every required product Epic is accepted and done, no QA test engineering/evidence remains,
                              no repaired defect awaits retest, and no unresolved QA finding remains.
                            - wait: the mission is not complete and none of the other focuses is useful now.
                            Work from the most recent direct observations first. Coordination reports are leads for verification.
                            Read-only orientation can inspect readiness; Test execution separately supplies sandbox_exec.
                            Choose test-engineering when a ready Test can use that execution path.
                            """))
                    .to("tack:decide?id=qa-focus&choices=defect-retest,defect-feedback,test-review,test-engineering,"
                            + "test-planning,epic-evidence,coordination,refresh,complete,wait")
                    .toD("direct:qa-focus-${exchangeProperty.decision.qa-focus.result}")
                .end()
                .end()
                .to("tack:thought-exit?name=qa-root");

        from("direct:qa-focus-refresh")
                .routeId("qa-orientation")
                .setHeader(TackHeaders.PROMPT, simple("""
                        Start with a known Test or the specific change that can open the next QA action. If no Test is known,
                        find the verified project and one ready Epic. Return its criteria and coverage gap for Test planning,
                        which can proceed before implementation. If the project or criteria are missing, report the gap.
                        For a known Test, restrict reads to its Epic, a relevant PR or Defect, or an active product question.
                        Keep Component behavior tests in the Component repository. Use the System repository for genuine
                        cross-component checks where its policy permits.
                        Resolve endpoint paths and methods only for a Test being prepared or executed, using the exact
                        published contract the Component references.
                        If a Test assumes a conflicting path, record the conflict and ask PO to align the criteria. A pending
                        repair does not prevent testing unaffected behavior on an already deployed product revision.
                        If a dependency-ready Test is waiting for deployment, first check the current Deployment and Route.
                        Use the Component's runtime coordinates. If missing, resolve the build namespace from the System
                        name and the Domain's build environment suffix, then look up the Component by its catalog name.
                        Compare the ready image with the reviewed source revision. Record when each was observed and
                        the exact ready Route. An HTTP outcome requires recorded execution against that revision.
                        The Test execution activity runs HTTP checks.
                        """))
                .to("tack:act?id=qa-orientation&toolProfile=" + WorkspaceReadonlyToolProfile.QA_ORIENTATION_ID);

        from("direct:qa-focus-test-planning")
                .routeId("qa-focus-test-planning")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Own Test lifecycle. Resolve your Kaneo user and repair any verified active Test ownership gap.
                        For new coverage, find an existing ready or active Product Owner Epic and compare its child
                        relations with its Gherkin. Add planned Tests with a test label, Epic subtask relation, observable
                        scenario and yourself assigned. If the Epic is missing, report the gap for the Product Owner.
                        Reconcile affected Tests with the recorded Epic decision. Track independent acceptance requirements
                        separately and ask PO about any still in conflict.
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
                        One Test integration handoff: exact Test and Gitea PR, verified head/base and merge,
                        integrated automation and required behavioral execution still outstanding.
                        """))
                .to("tack:thought-enter?name=qa-test-review-focus&maxTokens=350")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Reconcile one assigned test-labeled Test using its exact Gitea PR. Leave an open required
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
                        One QA test-engineering unit: exact Kaneo Test classification/owner, Epic Gherkin, system-repo
                        locator, branch/PR, current test evidence, execution limits, and concrete blocker.
                        """))
                .to("tack:thought-enter?name=qa-test-engineering-focus&maxTokens=500")
                .to("direct:qa-test-engineering")
                .to("tack:thought-exit?name=qa-test-engineering-focus");

        from("direct:qa-test-engineering")
                .routeId("qa-test-engineering")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Find assigned Tests with in-progress or to-do filters. Skip integration-only waits. Verify the test label,
                        Epic parent, Gherkin, system repository and done prerequisites before claiming to-do. For a product-ready
                        Epic you can author tests before implementation is available. A done Epic permits a clarified retest
                        after PO rejects a related Defect and records the expected behavior. Use the dedicated status tool.
                        """))
                .to("tack:act?id=qa-test-work-select&toolProfile=" + QualityManagementToolProfile.ID)
                .setHeader(TackHeaders.PROMPT, constant("""
                        Choose the next action for the selected in-progress Test.
                        - author: required automation is missing or its code requires revision.
                        - execute: integrated automation or a documented deployed check can exercise the behavior.
                        - none: work selection did not verify an actionable Test and its Epic context.
                        Authoring and execution have sandbox, source and runtime tools. Treat access as a blocker only
                        when the corresponding attempt failed.
                        """))
                .to("tack:decide?id=qa-test-next-step&choices=author,execute,none")
                .filter(exchangeProperty("decision.qa-test-next-step.result").in("author", "execute"))
                        .toD("direct:qa-test-${exchangeProperty.decision.qa-test-next-step.result}")
                        .setHeader(TackHeaders.PROMPT, constant("""
                                Record the exact deployed revision, expected and actual results on each Test exercised by the
                                latest run. Include owner/repo/PR for required automation. Move a Test awaiting its required
                                PR to in-review. Done requires the expected evidence and any required integrated automation.
                                Leave Epic lifecycle with PO.
                                """))
                        .to("tack:act?id=qa-test-evidence-update&toolProfile=" + QualityManagementToolProfile.ID)
                .end();

        from("direct:qa-test-author")
                .routeId("qa-test-author")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Author or revise one durable behavior-test slice from the selected Epic's Gherkin. Put a
                        Component's behavior tests in its own repository. Coordinate genuinely cross-component tests
                        in the System repository with its maintainers when required.
                        Check the existing QA checkout and resume the same branch after an incomplete pass. Preserve
                        its test changes and the exact last result. Use ordinary Maven goals and flags in the scoped checkout.
                        Keep live-environment checks explicit and opt-in so normal builds run without a deployed service.
                        Use curl with certificate verification to run checks on an admitted HTTPS Route. Publish tested
                        automation and record actual deployed outcomes on the affected Tests. Keep local checks and
                        deployed results distinct. Report the required behavior still awaiting execution.
                        """))
                .to("tack:act?id=qa-test-engineering-step&toolProfile=" + QualitySourceControlWriteToolProfile.ID);

        from("direct:qa-test-execute")
                .routeId("qa-test-execute")
                .setHeader(TackHeaders.PROMPT, simple("""
                        Execute the selected Test against current integrated source using the documented test path.
                        For a deployed CF-IDP System, use OpenShift MCP to verify Deployment readiness and the exact
                        Route.
                        Execute product behavior checks against the verified HTTPS Route with curl in OpenShell and
                        keep certificate verification enabled.
                        Record the route, pipeline revision, operations, HTTP status codes and exact outcomes.
                        For a local System, use its documented runtime instructions and run the
                        selected behavioral checks. Record revision, command, expected and observed behavior, and stop
                        what you started. If readiness fails, keep the Test open and give Architect the failing prerequisite.
                        A component check counts only when it directly proves the required behavior on integrated source.
                        """))
                .to("tack:act?id=qa-test-execution-step&toolProfile=" + QualitySourceControlWriteToolProfile.ID);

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
