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
                            - reconcile: your own in-review Story or Defect merged, has review feedback, or
                              a Done Story you own failed. Others check their own releases.
                              A pending build leaves capacity for another assignment. Recheck it on
                        a new release signal, after other work or after waiting. Never loop
                        immediately on the same running build.
                        - implementation: claim an assigned to-do Story or Defect, or advance in-progress work.
                              For a behavior change, choose this when the owning Component and its repository are verified.
                              An assigned to-do task with satisfied prerequisites is ready to claim in work selection.
                              Prioritize validated Defects. An older merged PR does not make reopened work a reconciliation.
                              You own the Component's runtime settings. If your client targets the wrong address
                              and the provider Service is known, choose implementation and fix your client now.
                              This focus selects work and then supplies OpenShell and native source-write tools.
                            - investigate: a failure on a delivered Component needs a technical diagnosis.
                              You can reproduce it once with an empty assignment queue. Skip cases already
                              investigated or under repair. Leave code changes for assigned work.
                            - refresh: missing project, identity or review coordinates require discovery.
                              After posting a verdict with no other assignment, choose secondary.
                            - coordination: a fresh inbound question needs your judgment, or a currently verified failure
                              on assigned work needs a handoff to its owner.
                            - complete: required Epics are accepted and done and your delivery follow-up is settled.
                            - secondary: look for work independent of the current blocker. A reported problem only blocks work when the next
                              required change is outside your ownership.
                            Verify source access during implementation when a task is ready.
                            """))
                    .to("tack:decide?id=dev-focus&lane=low-pass&choices="
                            + "review,reconcile,implementation,investigate,coordination,refresh,complete,secondary")
                    .toD("direct:dev-focus-${exchangeProperty.decision.dev-focus.result}")
                .end()
                .end()
                .to("direct:dev-application-developer-root-exit");

        from("direct:dev-focus-reconcile")
                .routeId("dev-focus-reconcile")
                .to("direct:engineering-reconcile-assignment")
                .choice()
                    .when(exchangeProperty("act.engineering-story-reconcile.outcome").isEqualTo("NOOP"))
                        .to("direct:dev-between-releases")
                    .otherwise()
                        .to("direct:dev-work-closeout-no-source")
                .end();

        from("direct:dev-between-releases")
                .routeId("dev-between-releases")
                .setHeader(TackHeaders.PROMPT, simple("""
                        Pending: ${exchangeProperty.act.engineering-story-reconcile.summary}
                        Check your own to-do and in-progress assignments once with assigneeId.
                        Return SUCCEEDED with one independent assigned ticket ready to advance,
                        including a repair. If an earlier change is merged, work from current main
                        while it deploys. Never disturb an unfinished checkout. If nothing is
                        executable return NOOP. Skip PR, pipeline and chat checks.
                        """))
                .to("tack:act?id=dev-ready-work&toolProfile=" + WorkspaceReadonlyToolProfile.UPDATES_ID)
                .choice()
                    .when(exchangeProperty("act.dev-ready-work.outcome").isEqualTo("SUCCEEDED"))
                        .to("direct:dev-focus-implementation")
                    .when(exchangeProperty("act.dev-ready-work.outcome").isEqualTo("NOOP"))
                        .to("direct:dev-focus-wait")
                .end();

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
                        Check one unresolved technical question on the affected Component or contract.
                        Use the reported revision. Reproduce with an isolated check and inspect the
                        relevant code. Return the exact cause if established, evidence and affected
                        decision. Leave existing work intact. No edits, commits or new PR here.
                        """))
                .to("tack:act?id=dev-investigation&toolProfile=" + SourceControlWriteToolProfile.LOCAL_ID)
                .filter(exchangeProperty("act.dev-investigation.outcome").isEqualTo("SUCCEEDED"))
                    .to("direct:dev-work-closeout-no-source")
                .end();

        from("direct:dev-focus-wait")
                .routeId("dev-focus-wait")
                .delay(30000)
                .setHeader(TackHeaders.PROMPT, constant("""
                        Check your assigned queue by project and assigneeId, including in-review.
                        Check for open specification PRs in known API repos. Return the first
                        assignment or review with its exact locator. If neither, check the latest
                        team questions for an unexplained user failure. Give the interaction,
                        actual result, affected Component and any verified diagnosis. Leave priority,
                        ownership and investigation to the next activity. Skip ticket speculation,
                        merged history and deployment forecasts. Name any missing project or repo.
                        """))
                .to("tack:act?id=dev-refresh&toolProfile=" + WorkspaceReadonlyToolProfile.UPDATES_ID);

        // Reconcile a fresh package once. Subsequent checks depend on observable assignment state.
        from("direct:dev-check-handoffs")
                .routeId("dev-check-handoffs")
                .filter(exchangeProperty("act.dev-package.outcome").isNotNull())
                    .removeProperty("act.dev-package.outcome")
                    .to("direct:engineering-reconcile-assignment")
                .end();

        from("direct:dev-focus-refresh")
                .routeId("dev-focus-refresh")
                .to("direct:dev-orientation");

        from("direct:dev-orientation")
                .routeId("dev-orientation")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Check the Architect's review request on the Epic first. Look up the open API
                        PR by owner and repo. Discard System wiring PRs, even if named in your handoff.
                        Return owner/repo, number, head and Epic ID for an outstanding review immediately.
                        Leave the diff, full file and verdict to review. A verdict on this head stands.
                        Otherwise resolve your project and whoami once, then list assigned work including
                        in-review Stories and Defects. Return the first actionable ticket and linked PR.
                        Work selection will verify the Component. Reconciliation will check delivery.
                        With an empty queue check the latest channel handoffs once and stop. Report any
                        concrete user failure on a delivered Component for investigation.
                        """))
                .to("tack:act?id=dev-orientation&toolProfile=" + WorkspaceReadonlyToolProfile.DEVELOPER_ID);

        from("direct:dev-focus-review")
                .routeId("dev-focus-review")
                .setHeader(TackHeaders.DECISION, body())
                .setHeader(TackHeaders.PROMPT, constant("""
                        Independently review one open API specification PR. Read the Epic comments for
                        the Architect's request. Confirm this PR changes specification.yaml in the API
                        repo. A System PR adding API wiring is never a contract. If closed, merged or
                        only wiring, stop without posting. Return the outstanding API request if present.
                        Read the parent Epic and list_task_comments on the Epic itself. An existing verdict
                        for this head stands. Do not renew it after a restart. A new head needs fresh review.
                        Read the diff, specification.yaml at head and Spectral receipt. Verify the validated
                        SHA and warning count. Warnings alone do not block. Reject webhook URLs in servers.
                        An API can omit servers until deployment. Compare operations, schemas, examples,
                        statuses and media types with the Epic. Check dependent operation IDs, every
                        actor's journey and refresh, private data boundaries and stale-operation hazards.
                        Recheck that the PR is open at the same head before commenting. On the verified Epic
                        record owner/repo#PR, full SHA, material findings and APPROVE or REQUEST CHANGES
                        once. Be concise. Give specific fixes for blockers. Skip a recap of the contract.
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
                        Select one assignment for verification. Use your existing project and whoami ID.
                        Read assigned in-progress and to-do work only. Filter by projectId, assigneeId
                        and status. Use the selected task and its parent once. Skip previous deliveries. Planned work belongs to PM even when
                        assigned. Prefer a reproduced repair, then a PO-validated Defect, then a Story.
                        Read the ticket, parent Epic and blocking relations. Skip pending prerequisites,
                        open PRs awaiting review and items awaiting deployment or QA. Preserve an explicit
                        investigation question separately. For a repair of your merged work, verify the
                        failed criterion and absence of an open repair PR.
                        For behavior use the owning Component's source annotation. Read catalog-info.yaml on
                        main. Return ticket ID, status, criterion, owner/repo, kind, System and matching
                        providesApis or consumesApis. Stop at the descriptor. A kind API holds the contract.
                        If no Component exists, return the missing prerequisite now. No checkout or design.
                        """))
                .to("tack:act?id=dev-work-selection&toolProfile=" + WorkspaceReadonlyToolProfile.ID)
                .setHeader(TackHeaders.PROMPT, simple("""
                        Selection: ${exchangeProperty.act.dev-work-selection.summary}
                        none: planned, blocked, no assignment, pending review, or behavior without a
                        verified kind Component. A kind API or System always disqualifies a code target.
                        source: actionable implementation in a verified Component of this System.
                        investigation: assigned technical finding only, without code changes.
                        """))
                .to("tack:decide?id=developer-work-kind&lane=low-pass&choices=source,investigation,none")
                .filter(exchangeProperty("decision.developer-work-kind.result").in("source", "investigation"))
                    .setHeader(TackHeaders.PROMPT, simple("""
                            Claim just this selection: ${exchangeProperty.act.dev-work-selection.summary}
                            Recheck live assignment and status. For behavior, verify the selected repo's main
                            descriptor says kind Component for this System. Stop on API, System or mismatch.
                            Move your to-do ticket or verified in-review repair to in-progress once.
                            Confirm in-progress and report the ticket, acceptance target and owner/repo.
                            Already in progress is ready. Return SUCCEEDED only for a confirmed claim.
                            """))
                    .to("tack:act?id=dev-claim&lane=low-pass&toolProfile=" + EngineeringWorkToolProfile.ID)
                    .filter(exchangeProperty("act.dev-claim.outcome").isNotEqualTo("SUCCEEDED"))
                        .setProperty("decision.developer-work-kind.result", constant("none"))
                    .end()
                .end()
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
                                .to("tack:act?id=dev-task-evidence-update&toolProfile=" + EngineeringWorkToolProfile.HANDOFF)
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
