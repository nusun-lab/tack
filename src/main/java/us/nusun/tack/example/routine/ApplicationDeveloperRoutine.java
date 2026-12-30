package us.nusun.tack.example.routine;

import jakarta.enterprise.context.ApplicationScoped;
import org.apache.camel.builder.RouteBuilder;
import us.nusun.tack.example.tool.EngineeringWorkToolProfile;
import us.nusun.tack.example.tool.SourceControlWriteToolProfile;
import us.nusun.tack.example.tool.TeamChatToolProfile;
import us.nusun.tack.example.tool.WorkspaceReadonlyToolProfile;
import us.nusun.tack.framework.routine.RoutineProvider;
import us.nusun.tack.framework.inference.LlmPassType;
import us.nusun.tack.framework.routine.RoutineDefinition;
import us.nusun.tack.framework.routine.TackHeaders;
import us.nusun.tack.framework.run.AgentRun;
import us.nusun.tack.framework.run.AgentRunStore;

import java.util.List;

import static org.apache.camel.builder.PredicateBuilder.and;
import static org.apache.camel.builder.PredicateBuilder.or;

@ApplicationScoped
public class ApplicationDeveloperRoutine extends RouteBuilder implements RoutineProvider {
    public static final String ID = "software-team/application-developer";

    private final AgentRunStore runs;

    public ApplicationDeveloperRoutine(AgentRunStore runs) {
        this.runs = runs;
    }

    @Override
    public List<RoutineDefinition> routines() { return List.of(routine()); }

    public RoutineDefinition routine() {
        return RoutineDefinition.builder(ID)
                .name("Application Developer")
                .main("Implement and validate assigned behavior in an existing Component repository.",
                        "direct:example-software-team-application-developer")
                .subroutine("work-selection", "Select the next assigned implementation task.", "direct:example-software-team-application-developer-work-selection")
                .subroutine("implementation", "Implement and validate one assigned task.", "direct:example-software-team-application-developer-implementation")
                .defaultLane("high-pass")
                .withLaneBinding(LlmPassType.SYNTHESIS, "low-pass")
                .withLaneBinding(LlmPassType.CONSOLIDATION, "low-pass")
                .build();
    }

    @Override
    public void configure() {
        from("direct:example-software-team-application-developer")
                .routeId("example-software-team-application-developer")
                .to("direct:dev-application-developer-root-enter")
                .to("direct:dev-orientation")
                .setProperty("decision.application-developer-mission-complete.result", constant("no"))
                .loopDoWhile(exchangeProperty("decision.application-developer-mission-complete.result").isNotEqualTo("yes"))
                    .setHeader(TackHeaders.PROMPT, constant("""
                            Choose the highest-priority actionable focus from current evidence.
                            - review: an open API specification PR needs your independent verdict on its current
                              head. Give the Epic ID and PR coordinates. Review before starting new source work.
                            - reconcile: an assigned in-review Story or Defect merged, has review feedback, or
                              a Done Story failed. Return a merged fix to QA before starting another assignment.
                              This activity verifies builds, Routes and images and can update status. A pending build from a
                              previous turn needs a fresh check here, even without a new message. Only a build just
                              observed running in this turn warrants another ready task or secondary work.
                            - implementation: claim an assigned to-do Story or Defect, or advance in-progress work.
                              For a behavior change, choose this when the owning Component and its repository are verified.
                              An assigned to-do task with satisfied prerequisites is ready to claim in work selection.
                              Prioritize validated Defects. An older merged PR does not make reopened work a reconciliation.
                              You own the Component's runtime settings. If your client targets the wrong address
                              and the provider Service is known, choose implementation and fix your client now.
                              This focus selects work and then supplies OpenShell and native source-write tools.
                            - refresh: a specific assignment, API PR or handoff needs a current read.
                            - coordination: a fresh inbound question needs your judgment, or a currently verified failure
                              on assigned work needs a handoff to its owner.
                            - complete: required Epics are accepted and done and your delivery follow-up is settled.
                            - secondary: look for work independent of the current blocker. A reported problem only blocks work when the next
                              required change is outside your ownership.
                            Verify source access during implementation when a task is ready.
                            """))
                    .to("tack:decide?id=dev-focus&lane=low-pass&choices="
                            + "review,reconcile,implementation,coordination,refresh,complete,secondary")
                    .toD("direct:dev-focus-${exchangeProperty.decision.dev-focus.result}")
                .end()
                .end()
                .to("direct:dev-application-developer-root-exit");

        from("direct:dev-focus-reconcile")
                .routeId("dev-focus-reconcile")
                .to("direct:dev-reconcile-assignment")
                .filter(exchangeProperty("act.dev-story-reconcile.outcome").isNotEqualTo("NOOP"))
                    .to("direct:dev-work-closeout-no-source")
                .end();

        from("direct:dev-reconcile-assignment")
                .routeId("dev-reconcile-assignment")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Establish whether ONE assigned change is ready for a live check. Use the
                        verified projectId, assigneeId and in-review with list_tasks. Include a Done
                        Story only for new failure evidence. Read get_task and verify project and
                        owner before any comment or status change. Prefer the oldest merged ticket
                        with an open criterion. Verify its exact PR. No general work search.
                        No assignment, unmerged PR awaiting review or unchanged external hold: NOOP.
                        For requested changes or an unmerged closure, record the feedback, return
                        the ticket to in-progress and report BLOCKED for repair.
                        For a merge, check the matching Component PipelineRun once. If absent,
                        running or rolling out, leave in-review and return NOOP with the pending
                        prerequisite. Never poll. A failed build needs a single comment naming run,
                        revision and failed step. Move the ticket to in-progress, verify it and
                        report BLOCKED for repair.
                        Match clone COMMIT to the merge or a later main containing it. Verify
                        IMAGE_DIGEST against a current ready Pod. Take the HTTPS Route from the
                        cluster. Restrict file reads to a missing contract pin or entry point.
                        Only return SUCCEEDED with ticket, criteria, PR, merge, build, commit,
                        namespace, ready Pod, digest, URL and exact interaction to try. For a
                        non-service change identify the integrated evidence instead. Missing proof
                        is BLOCKED. Leave behavior, diagnosis and closure to the next activities.
                        """))
                .to("tack:act?id=dev-story-reconcile&toolProfile=" + EngineeringWorkToolProfile.RECONCILE)
                .filter(and(exchangeProperty("act.dev-story-reconcile.interrupted").isNotEqualTo(true),
                        exchangeProperty("act.dev-story-reconcile.outcome").isEqualTo("SUCCEEDED")))
                    .to("direct:dev-live-check")
                .end();

        from("direct:dev-live-check")
                .routeId("dev-live-check")
                .setHeader(TackHeaders.PROMPT, simple("""
                        Release handoff: ${exchangeProperty.act.dev-story-reconcile.summary}
                        Check only this change. Use get_task to read the assigned criterion from
                        the verified ticket. Confirm the same Pod and digest with pods_get.
                        A changed release or missing prerequisite is BLOCKED. For a non-service
                        change report the integrated evidence instead.
                        Run your own check before QA retest. Use the sandbox and unique inputs.
                        For UI use a phone browser. Follow the real control, check what the form
                        will submit and verify the visible result. HTTP alone cannot prove a UI fix.
                        Test a provider independently of downstream UI. Stop on the first mismatch.
                        Report ticket, revision, URL, action, expectation, observation and untested
                        criteria. Reproducing a failure completes the check. Leave diagnosis to repair.
                        """))
                .to("tack:act?id=dev-live-check&lane=low-pass&toolProfile=" + EngineeringWorkToolProfile.LIVE)
                .filter(and(exchangeProperty("act.dev-live-check.interrupted").isNotEqualTo(true),
                        exchangeProperty("act.dev-live-check.outcome").in("SUCCEEDED", "PARTIAL")))
                    .to("direct:dev-live-result")
                .end();

        from("direct:dev-live-result")
                .routeId("dev-live-result")
                .setHeader(TackHeaders.PROMPT, simple("""
                        Release handoff: ${exchangeProperty.act.dev-story-reconcile.summary}
                        Live observation: ${exchangeProperty.act.dev-live-check.summary}
                        Use these reports to focus on one assignment. Verify get_task, owner,
                        project, status and criteria. Stop on mismatched tickets or stale evidence.
                        Record the PR, merge, build, ready image and observed behavior once.
                        For a reproduced mismatch include the URL, action, expected and actual result
                        and return the ticket to in-progress for repair. A failed probe alone or
                        missing evidence leaves the assignment open. Name what still needs checking.
                        Match every criterion to actual evidence before closing a Story. HTTP tests
                        with a simulated service cannot establish a browser journey. For a verified
                        merged Defect return it to in-progress for QA retest. QA owns Defect closure.
                        Read back any change. Leave coding and further investigation to implementation.
                        """))
                .to("tack:act?id=dev-live-result&toolProfile=" + EngineeringWorkToolProfile.ID);

        from("direct:dev-focus-implementation")
                .routeId("dev-focus-implementation")
                .setHeader(TackHeaders.THOUGHT_PURPOSE, constant("""
                        One assigned Story or Defect. Keep its exact ticket and title paired with the parent outcome,
                        the concrete acceptance criteria, and which are proven or still open. Preserve branch, PR and blockers.
                        """))
                .to("tack:thought-enter?name=dev-implementation-focus&maxTokens=750")
                .to("direct:dev-implementation-focus")
                .to("tack:thought-exit?name=dev-implementation-focus")
                .to("direct:dev-check-handoffs");

        from("direct:dev-focus-coordination")
                .routeId("dev-focus-coordination")
                .setHeader(TackHeaders.THOUGHT_PURPOSE, constant("""
                        Focused Developer coordination for one fresh inbound technical question or teammate exchange.
                        Implementation closeout handles outbound PR/blocker/finding awareness.
                        """))
                .to("tack:thought-enter?name=dev-coordination-focus&maxTokens=250")
                .to("direct:dev-team-chat-sync")
                .to("tack:thought-exit?name=dev-coordination-focus");

        from("direct:dev-focus-complete")
                .routeId("dev-focus-complete")
                .choice()
                    .when(exchange -> ProductOwnerRoutine.activeForMission(runs, exchange.getProperty("agentRun",
                            AgentRun.class).missionId()))
                        .to("direct:dev-focus-secondary")
                    .otherwise()
                        .setProperty("decision.application-developer-mission-complete.result", constant("yes"))
                .end();

        from("direct:dev-focus-secondary")
                .routeId("dev-focus-secondary")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Before yielding, consider work independent of the blocker.
                        - review: an open authored API head still needs your independent review.
                        - refresh: a specific assignment or PR may have changed.
                        - reconcile: merged work or changed review feedback needs verification.
                        - implementation: a different ready assignment or an unfinished local test or
                          refactoring on an active ticket can advance without the pending dependency.
                        - investigate: a concrete engineering question would unblock design or a test.
                        - wait: no productive work. Name the external change needed. Do not repeat a check.
                        """))
                .to("tack:decide?id=dev-capacity&lane=low-pass&choices=review,refresh,reconcile,implementation,investigate,wait")
                .setHeader(TackHeaders.DECISION, body())
                .toD("direct:dev-focus-${exchangeProperty.decision.dev-capacity.result}");

        from("direct:dev-focus-investigate")
                .routeId("dev-focus-investigate")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Reproduce one specific technical uncertainty from the current Component or contract
                        with a small isolated check. Keep the task checkout intact. Return the result,
                        reproducible check and affected decision. Leave source changes for assigned work.
                        """))
                .to("tack:act?id=dev-investigation&toolProfile=" + SourceControlWriteToolProfile.LOCAL_ID)
                .filter(exchangeProperty("act.dev-investigation.outcome").isEqualTo("SUCCEEDED"))
                    .to("direct:dev-work-closeout-no-source")
                .end();

        from("direct:dev-focus-wait")
                .routeId("dev-focus-wait")
                .delay(120000)
                .to("direct:dev-focus-refresh");

        // Reconcile a fresh package once. Subsequent checks depend on observable assignment state.
        from("direct:dev-check-handoffs")
                .routeId("dev-check-handoffs")
                .filter(exchangeProperty("act.dev-package.outcome").isNotNull())
                    .removeProperty("act.dev-package.outcome")
                    .to("direct:dev-reconcile-assignment")
                .end();

        from("direct:dev-focus-refresh")
                .routeId("dev-focus-refresh")
                .to("direct:dev-orientation");

        from("direct:dev-orientation")
                .routeId("dev-orientation")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Reuse the mission project and your Kaneo ID. If missing, resolve them with search
                        and whoami. Check your assigned tasks, including in-review Stories and Defects.
                        A merged PR or concrete feedback goes to reconciliation for verification and status.
                        Leave all release checks there. Preserve the exact ticket and PR together.
                        For a pending independent review, look for an OPEN specification PR in the API
                        repository, even without an assigned Story. Record its owner, repo, number, head
                        and parent Epic ID. Leave diff and verdict to review. Skip merged API history.
                        Reuse the verified repository map. For a missing owner query kind System with
                        the exact mission System name and verbose=true. Follow hasPart by kind and name.
                        A Component provides or consumes an API. Its annotated repository owns source.
                        Lead with the next action. Stop after identifying actionable work or the one
                        external dependency. Work selection verifies prerequisites and claims the task.
                        """))
                .to("tack:act?id=dev-orientation&toolProfile=" + WorkspaceReadonlyToolProfile.DEVELOPER_ID);

        from("direct:dev-focus-review")
                .routeId("dev-focus-review")
                .setHeader(TackHeaders.DECISION, body())
                .setHeader(TackHeaders.PROMPT, constant("""
                        Independently review one open API specification PR. First read the PR in its base
                        repository. If closed or merged, stop without posting. System wiring is separate.
                        Read the parent Epic and list_task_comments on the Epic itself. An existing verdict
                        for this head stands. Do not renew it after a restart. A new head needs fresh review.
                        Read the diff, specification.yaml at head and Spectral receipt. Verify the validated
                        SHA and warning count. Warnings alone do not block. Reject webhook URLs in servers.
                        An API can omit servers until deployment. Compare operations, schemas, examples,
                        statuses and media types with the Epic. Check dependent operation IDs, every
                        actor's journey and refresh, private data boundaries and stale-operation hazards.
                        Recheck that the PR is open at the same head before commenting. On the verified Epic
                        record owner/repo#PR, full SHA, findings and APPROVE or REQUEST CHANGES once.
                        Confirm the comment. The Architect owns integration. Preserve native host requirements.
                        """))
                .to("tack:act?id=dev-contract-review&toolProfile=" + WorkspaceReadonlyToolProfile.CONTRACT_REVIEW_ID);

        from("direct:dev-implementation-focus")
                .routeId("dev-implementation-focus")
                .to("direct:dev-work-selection")
                .filter(exchangeProperty("decision.developer-work-kind.result").in("source", "investigation"))
                    .to("direct:dev-implementation-loop")
                    .to("direct:dev-work-closeout-no-source")
                .end();

        from("direct:example-software-team-application-developer-work-selection")
                .routeId("example-software-team-application-developer-work-selection")
                .to("direct:dev-application-developer-root-enter")
                .to("direct:dev-project-basics-check")
                .choice()
                    .when(exchangeProperty("decision.developer-has-project-basics.result").isEqualTo("yes"))
                        .to("direct:dev-work-selection")
                        .choice()
                            .when(exchangeProperty("decision.developer-work-kind.result").isEqualTo("none"))
                                .to("direct:dev-no-work-closeout")
                        .end()
                    .endChoice()
                    .otherwise()
                        .to("direct:dev-missing-basics-closeout")
                .end()
                .to("direct:dev-application-developer-root-exit");

        from("direct:example-software-team-application-developer-implementation")
                .routeId("example-software-team-application-developer-implementation")
                .to("direct:dev-application-developer-root-enter")
                .to("direct:dev-project-basics-check")
                .choice()
                    .when(exchangeProperty("decision.developer-has-project-basics.result").isEqualTo("yes"))
                        .to("direct:dev-delivery-loop")
                    .otherwise()
                        .to("direct:dev-missing-basics-closeout")
                .end()
                .to("direct:dev-application-developer-root-exit");

        from("direct:dev-application-developer-root-enter")
                .routeId("dev-application-developer-root-enter")
                .setHeader(TackHeaders.THOUGHT_PURPOSE, constant("""
                        Exact Kaneo workspace/project IDs and slug, authenticated user ID, Mattermost team/channel IDs,
                        API PR and independent review with the exact reviewed head, and Component ref paired with its annotated SCM owner/repo. Keep the selected ticket
                        and title paired with the parent outcome and concrete criteria. Keep the technical question,
                        branch/head/PR, validation, blockers and feedback.
                        """))
                .to("tack:thought-enter?name=application-developer-routine&maxTokens=900");

        from("direct:dev-application-developer-root-exit")
                .routeId("dev-application-developer-root-exit")
                .to("tack:thought-exit?name=application-developer-routine");

        from("direct:dev-project-basics-check")
                .routeId("dev-project-basics-check")
                .setProperty("decision.developer-has-project-basics.result", constant("no"))
                .setHeader(TackHeaders.PROMPT, constant("""
                        Verify the mission project and authenticated user. List assigned in-progress and to-do work. Check
                        linked PR status where needed and resolve the Architect's repository map and main baseline.
                        """))
                .to("tack:act?id=dev-workspace-basics-read&toolProfile=" + WorkspaceReadonlyToolProfile.ID)
                .setHeader(TackHeaders.PROMPT, constant("""
                        Can the Developer access the mission project and authenticated identity, and find the documented
                        repository map and required baseline? Answer from verified evidence.
                        """))
                .to("tack:decide?id=developer-has-project-basics");

        from("direct:dev-missing-basics-closeout")
                .routeId("dev-missing-basics-closeout")
                .setHeader(TackHeaders.PROMPT, constant("""
                        A concrete project basic is actually inaccessible. Initiate or reply to one concise setup
                        question only when it would help PM/ARCH repair that concrete access/basic sooner. An
                        empty/uninitialized assigned repository IS a repository-architecture blocker; untested push
                        permission is not. Do not claim work when a required baseline cannot be accessed.
                        """))
                .to("tack:act?id=dev-missing-basics-closeout&toolProfile=" + TeamChatToolProfile.ID);

        from("direct:dev-delivery-loop")
                .routeId("dev-delivery-loop")
                .setProperty("devProductiveIterations", constant(0))
                .loopDoWhile(and(exchangeProperty("devProductiveIterations").isLessThan(6),
                        or(exchangeProperty("devProductiveIterations").isEqualTo(0),
                            exchangeProperty("devImplementationMadeProgress").isEqualTo(true))))
                    .setProperty("devProductiveIterations",
                            simple("${exchangeProperty.devProductiveIterations}++", Integer.class))
                    .setProperty("devImplementationMadeProgress", constant(false))
                    .setHeader(TackHeaders.THOUGHT_PURPOSE, constant("""
                            One selected Story or Defect: ticket and title, parent outcome, concrete criteria, and evidence
                            for each. Keep branch/PR, Kaneo state, technical question, feedback and blockers as relevant.
                            """))
                    .to("tack:thought-enter?name=dev-cycle&maxTokens=300")
                    .to("direct:dev-work-selection")
                    .choice()
                        .when(exchangeProperty("decision.developer-work-kind.result").in("source", "investigation"))
                            .to("direct:dev-implementation-loop")
                            .to("direct:dev-work-closeout-no-source")
                        .otherwise()
                            .to("direct:dev-no-work-closeout")
                    .end()
                    .to("tack:thought-exit?name=dev-cycle")
                .end();

        from("direct:dev-team-chat-sync")
                .routeId("dev-team-chat-sync")
                .setHeader(TackHeaders.PROMPT, constant("""
                        When asked to review an API, retain the repository and PR for refresh. An acknowledgement
                        leaves that review outstanding until you record the verdict on the Epic.
                        Read only recent project chat needed for one useful technical exchange. Do not require an
                        existing conversation before posting. Initiate one concise message when a new/updated PR, an
                        ACTUAL implementation/access failure, technical finding, validation limitation, or named
                        question would help PM/PO/ARCH/QA/Director act sooner; otherwise answer one fresh technical question. Do
                        not ask PM to re-announce an assignment already represented by Kaneo to-do + assignee. Link
                        authoritative Kaneo/SCM evidence when useful. Do not volunteer
                        for unassigned work or repeat generic status.
                        """))
                .to("tack:act?id=dev-team-chat-sync&toolProfile=" + TeamChatToolProfile.ID);

        from("direct:dev-work-selection")
                .routeId("dev-work-selection")
                .setProperty("decision.developer-work-kind.result", constant("none"))
                .setHeader(TackHeaders.THOUGHT_PURPOSE, constant("""
                        Selected ticket and exact title, parent Epic outcome, concrete acceptance criteria, and verified
                        task, Epic, assignee and repository locators. Keep the criteria paired with this ticket at graduation.
                        """))
                .to("tack:thought-enter?name=dev-selection&maxTokens=250")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Select and claim only. The next activity has sandbox and source writes. Leave Git
                        operations and access checks there. Use the verified mission project and whoami ID.
                        Start with a known repair. If you reproduced a failure on your own merged
                        Story, verify that ticket, its assignment and merged PR. If still in-review
                        with no open repair PR, return it to in-progress and select it for repair.
                        Otherwise list assigned in-progress and to-do tasks.
                        Prioritize a verified Defect. Read the latest PO disposition first, including
                        on resumed work. Assignment alone is not validation. If untriaged or contradicted
                        by the pinned contract, request a PO decision once and select other work.
                        Prefer in-progress over to-do within each kind.
                        Skip pending builds, open PRs awaiting review, and Defects awaiting QA.
                        Prioritize the first working end-to-end journey. Complete the selected slice before
                        expanding scope. Product guides and architecture pages belong to PO and ARCH in System.
                        Read the selected task and its parent Epic. Report the ticket and title together with the parent outcome,
                        concrete task acceptance criteria, the owning Component and its repository, and validation
                        target. If the Component for behavior work is unverified, return to orientation before claiming it.
                        Verify incoming prerequisites
                        are done. The first assigned executable Story is actionable under a to-do or in-progress Epic.
                        For a topology investigation require an explicit technical question and affected items.
                        Before claiming source work read catalog-info.yaml on main using get_file_contents.
                        Compare spec.system against this mission's System independently of the Story text.
                        Require kind: Component providing the API for a server or consuming it for a client.
                        If absent, kind: API, wrong System or
                        unknown: leave it unclaimed, return the mismatch and check outstanding contract reviews.
                        Otherwise claim the assigned to-do task using update_task_status with in-progress.
                        Check the owning repository for an in-progress task's PR. No PR is normal while coding.
                        Resume that checkout unless blocked. A PR awaiting someone else's action frees you for other work.
                        """))
                .to("tack:act?id=dev-work-selection&toolProfile=" + EngineeringWorkToolProfile.ID)
                .setHeader(TackHeaders.PROMPT, constant("""
                        Classify the selected in-progress assignment, regardless of the tools used to select it.
                        - source: an assigned Story or validated Defect has criteria and a verified owning Component.
                          Include tests, refactoring and repairs. The next activity supplies checkout and source writes.
                        - investigation: the assignment specifically asks for a technical finding without code changes.
                        - none: no actionable assignment, unresolved ownership, or a PR waiting only for integration.
                        A selection tool cannot establish checkout access. Leave that check to source.
                        """))
                .to("tack:decide?id=developer-work-kind&lane=low-pass&choices=source,investigation,none")
                .to("tack:thought-exit?name=dev-selection");

        from("direct:dev-implementation-loop")
                .routeId("dev-implementation-loop")
                .setProperty("developerImplementationCycle", constant(0))
                .setProperty("devImplementationMadeProgress", constant(false))
                .setProperty("devImplementationStepProgress", constant(true))
                .setProperty("decision.developer-implementation-complete.result", constant("no"))
                .loopDoWhile(simple("${exchangeProperty.devImplementationStepProgress} == true && ${exchangeProperty.developerImplementationCycle} < 6"))
                    .setProperty("developerImplementationCycle",
                            simple("${exchangeProperty.developerImplementationCycle}++", Integer.class))
                    .setProperty("devImplementationStepProgress", constant(false))
                    .setProperty("act.dev-delivery-step.interrupted", constant(false))
                    .setHeader(TackHeaders.THOUGHT_PURPOSE, constant("""
                            Selected ticket/title and parent outcome, concrete criteria and per-criterion validation,
                            classification, repository, checkout path, branch/HEAD, edits and git status, last command
                            and outcome, unresolved failure and exact next step. Retain completed mutation receipts.
                            A later successful build supersedes earlier retrieval or wrapper errors.
                            """))
                    .to("tack:thought-enter?name=dev-implementation&maxTokens=950")
                    .choice()
                        .when(exchangeProperty("decision.developer-work-kind.result").isEqualTo("investigation"))
                            .setHeader(TackHeaders.PROMPT, constant("""
                                    Investigate only source/docs/affected Kaneo work needed to answer the exact topology question.
                                    Trace referenced dependencies and source boundaries. Do not change source merely to create
                                    progress. Stop when requested facts are established or
                                    remaining uncertainty is clearly product-owned.
                                    """))
                            .to("tack:act?id=dev-topology-investigation&toolProfile=" + WorkspaceReadonlyToolProfile.ID)
                            .setHeader(TackHeaders.PROMPT, constant("""
                                    Update only the selected topology investigation. Add one concise evidence comment containing
                                    affected work IDs, observed source/contract facts,
                                    evidence-backed dependency/sequencing recommendation, and residual product question if any.
                                    Keep unresolved investigation work in-progress. A Story whose sole evidence objective is
                                    fulfilled can be done without a PR. PM owns changes to downstream dependencies.
                                    """))
                            .to("tack:act?id=dev-topology-finding-update&toolProfile=" + EngineeringWorkToolProfile.ID)
                            .choice()
                                .when(exchangeProperty("act.dev-topology-finding-update.durableProgress").isEqualTo(true))
                                    .setProperty("devImplementationMadeProgress", constant(true))
                                    .setProperty("devImplementationStepProgress", constant(true))
                            .end().endChoice()
                        .when(exchangeProperty("decision.developer-work-kind.result").isEqualTo("source"))
                            .setHeader(TackHeaders.PROMPT, constant("""
                                Advance only the selected ticket. Verify its criteria with get_task,
                                the checkout origin and kind: Component on main. Confirm the System
                                and API relationships. On mismatch return the gap to PM without writes.
                                Continue unfinished edits. Start a follow-up to a merged PR from current main.
                                On a live failure with passing tests, reproduce the difference in
                                the fixture first. Compare the actual HTTP request and response
                                headers, body and status before investigating dependencies.
                                Otherwise start with one failing behavior test or the smallest handler.
                                Write it before further exploration. Use the generated README and pinned
                                contract for the affected operations. Diagnose the first real test
                                failure from its report, correct it and rerun in this checkout.
                                Stop after the focused edit and test cycle. Report checkout, branch,
                                HEAD, status, changed behavior, check, gaps and precise next action.
                                Leave full verification, commit and packaging for the next activities.
                                """))
                            .to("direct:dev-code")
                            .to("direct:dev-after-edit")
                            .choice()
                                .when(exchangeProperty("act.dev-delivery-step.interrupted").isEqualTo(true))
                                    .setProperty("devImplementationStepProgress", constant(false))
                                .when(or(exchangeProperty("act.dev-validation-step.durableProgress").isEqualTo(true),
                                        exchangeProperty("act.dev-delivery-step.durableProgress").isEqualTo(true),
                                        exchangeProperty("act.dev-package.durableProgress").isEqualTo(true)))
                                    .setProperty("devImplementationMadeProgress", constant(true))
                                    .setProperty("devImplementationStepProgress", constant(true))
                            .end()
                            .filter(and(exchangeProperty("act.dev-delivery-step.interrupted").isNotEqualTo(true),
                                    exchangeProperty("act.dev-validation-step.interrupted").isNotEqualTo(true),
                                    exchangeProperty("act.dev-package.interrupted").isNotEqualTo(true)))
                                .setHeader(TackHeaders.PROMPT, constant("""
                                        Leave closed, archived or reassigned tasks unchanged. For current work
                                        record exact owner/repo/PR, head, criteria demonstrated and gaps.
                                        A matching validated PR goes to in-review, even when already merged.
                                        Leave it there for the next release check. Only live reconciliation can
                                        close a delivery Story. QA owns Defect closure. Record a mismatch with
                                        the PR, required behavior and actual diff. Keep such work in-progress
                                        and surface it to Architect and PM. Cite only observed access failures.
                                        """))
                                .to("tack:act?id=dev-task-evidence-update&toolProfile=" + EngineeringWorkToolProfile.ID)
                                .filter(exchangeProperty("act.dev-task-evidence-update.durableProgress").isEqualTo(true))
                                    .setProperty("devImplementationMadeProgress", constant(true))
                                    .setProperty("devImplementationStepProgress", constant(true))
                                .end()
                            .end()
                    .end()
                    .filter(exchangeProperty("act.dev-delivery-step.interrupted").isNotEqualTo(true))
                        .setHeader(TackHeaders.PROMPT, constant("""
                                Is this implementation step complete for now because a validated open or merged
                                PR has an in-review handoff, a topology investigation has recorded the
                                requested evidence, or a concrete observed blocker has been durably recorded? Answer no only
                                when an obvious next production-code/test/recovery/investigation step
                                is still required before that natural stop.
                                """))
                        .to("tack:decide?id=developer-implementation-complete")
                        .filter(exchangeProperty("decision.developer-implementation-complete.result").isEqualTo("yes"))
                            .setProperty("devImplementationStepProgress", constant(false))
                        .end()
                    .end()
                    .to("tack:thought-exit?name=dev-implementation")
                .end();

        // Stay in the selected task's thought until a normal report or a bounded return to selection.
        from("direct:dev-code")
                .routeId("dev-code")
                .to("direct:dev-code-pass")
                .setProperty("devContinuations", constant(0))
                .loopDoWhile(and(or(exchangeProperty("act.dev-delivery-step.budgetExhausted").isEqualTo(true),
                                exchangeProperty("act.dev-delivery-step.interrupted").isEqualTo(true)),
                        exchangeProperty("devContinuations").isLessThan(2)))
                    .setHeader(TackHeaders.PROMPT, constant("""
                            Resume this interrupted task in place. Check the task is still yours
                            and confirm the recorded checkout, branch, HEAD and git status/diff. Use the last
                            command result and completed edits. If a test failed, inspect that failure
                            and change one thing before rerunning it. If no implementation edit occurred, change tactics:
                            write the smallest handler or regression test now. Resume the edit or focused test
                            directly. Do not spend this pass researching libraries or re-reading whole files.
                            Resolve uncertain writes by inspecting their effects. Never repeat a confirmed write.
                            If ownership or prerequisites changed, or a failure persists without a new approach,
                            stop with the precise blocker. Otherwise finish the focused check and report
                            task, path, branch, HEAD, status, changes, test results and remaining work.
                            """))
                    .to("direct:dev-code-pass")
                    .setProperty("devContinuations", simple("${exchangeProperty.devContinuations}++", Integer.class))
                .end();

        from("direct:dev-code-pass")
                .routeId("dev-code-pass")
                .to("tack:act?id=dev-delivery-step&toolProfile=" + SourceControlWriteToolProfile.LOCAL_ID);

        from("direct:dev-after-edit")
                .routeId("dev-after-edit")
                .removeProperty("act.dev-validation-step.interrupted")
                .removeProperty("act.dev-validation-step.durableProgress")
                .removeProperty("act.dev-package.outcome")
                .removeProperty("act.dev-package.interrupted")
                .removeProperty("act.dev-package.durableProgress")
                .filter(and(exchangeProperty("act.dev-delivery-step.interrupted").isNotEqualTo(true),
                        exchangeProperty("act.dev-delivery-step.outcome").in("SUCCEEDED", "PARTIAL")))
                    .to("direct:dev-verify")
                    .filter(and(exchangeProperty("act.dev-validation-step.outcome").isEqualTo("SUCCEEDED"),
                            exchangeProperty("act.dev-validation-step.interrupted").isNotEqualTo(true)))
                        .to("direct:dev-package")
                    .end()
                .end();

        from("direct:dev-verify")
                .routeId("dev-verify")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Recheck the live assignment first. Validate only current work in the same
                        checkout. Include the latest upstream base before testing. Compare the diff to the task's acceptance
                        examples. Resolve the first failing test, rerun it and close missing coverage. Use
                        HTTP status, media type and state assertions for API changes. Include malformed
                        inputs, isolation and concurrency as applicable. For UI work exercise rendered
                        controls and proxy calls. Keep build tests isolated from live services. Check the
                        runtime target against the actual provider Service and port before verification.
                        For a Maven service run clean verify. Commit validated changes locally. Report success only
                        for a verified commit with exact HEAD, test command, counts and remaining limitations.
                        If still failing, preserve the edits and name the next concrete fix. Leave push to packaging.
                        """))
                .to("tack:act?id=dev-validation-step&toolProfile=" + SourceControlWriteToolProfile.LOCAL_ID);

        from("direct:dev-package")
                .routeId("dev-package")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Recheck the live assignment before packaging. Read git status, HEAD, origin and
                        diff against current main. Match validation and actual files to the task. If no validated
                        change exists, return the specific next coding or test step without pushing.
                        Reuse an open PR. If this exact fix already merged, return its merge SHA.
                        Reuse the verified clean build and test counts for this exact HEAD. Inspect
                        localhost fixtures and client targets against the verified Service without
                        repeating the build. Return a changed checkout to validation.
                        If a correction is required return it for repair and validation before submission.
                        Never edit source or publish a different commit during packaging.
                        Push the validated feature branch and open or update one upstream PR.
                        Include the task, covered criteria, remaining gaps, test command and counts in the PR.
                        Verify the actual PR head and base. Return exact repository, PR, head and test evidence
                        for the next Kaneo activity. A source failure requires the actual rejected operation.
                        """))
                .to("tack:act?id=dev-package&toolProfile=" + SourceControlWriteToolProfile.ID);

        from("direct:dev-work-closeout-no-source")
                .routeId("dev-work-closeout-no-source")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Initiate or reply to one concise project-chat message when a new/updated PR, real blocker,
                        topology evidence, validation limitation, teammate feedback, or direct question would help
                        another role act sooner. Do not require an existing thread. Avoid generic status.
                        This closeout has no source-write capability.
                        """))
                .to("tack:act?id=dev-team-chat-closeout&toolProfile=" + TeamChatToolProfile.ID);

        from("direct:dev-no-work-closeout")
                .routeId("dev-no-work-closeout")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Send a concise message only when new queue or access evidence helps PM act. Avoid repeating a
                        previous note or requesting another handoff for an already assigned to-do task.
                        """))
                .to("tack:act?id=dev-no-work-note&toolProfile=" + TeamChatToolProfile.ID);
    }
}
