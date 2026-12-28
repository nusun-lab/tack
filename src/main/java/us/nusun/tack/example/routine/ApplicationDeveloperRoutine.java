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
                            - reconcile: use this for a merged in-review Story, review feedback or evidence contradicting
                              a Done Story. It provides OpenShift reads and update_task_status. A pending build from a
                              previous turn needs a fresh check here, even without a new message. Only a build just
                              observed running in this turn warrants a wait or another ready task.
                            - implementation: claim an assigned to-do Story or Defect, or advance in-progress work.
                              For a behavior change, choose this when the owning Component and its repository are verified.
                              An assigned to-do task with satisfied prerequisites is ready to claim in work selection.
                              Prioritize validated Defects. An older merged PR does not make reopened work a reconciliation.
                              This focus selects work and then supplies OpenShell and native source-write tools.
                            - coordination: a fresh inbound question needs your judgment, or a currently verified failure
                              on assigned work needs a handoff to its owner.
                            - refresh: a specific task, PR, inbound report, or newly available provider needs a fresh check.
                            - complete: required Epics are accepted and done and your delivery follow-up is settled.
                            - wait: nothing else is actionable, including when provisioning is still in progress or a blocker has been reported.
                            Orientation reviews API PRs and records the decision on the Epic. Verify source access during implementation when a task is ready.
                            """))
                    .to("tack:decide?id=dev-focus&lane=low-pass&choices="
                            + "reconcile,implementation,coordination,refresh,complete,wait")
                    .toD("direct:dev-focus-${exchangeProperty.decision.dev-focus.result}")
                .end()
                .end()
                .to("direct:dev-application-developer-root-exit");

        from("direct:dev-focus-reconcile")
                .routeId("dev-focus-reconcile")
                .to("direct:dev-reconcile-assignment")
                .to("direct:dev-work-closeout-no-source");

        from("direct:dev-reconcile-assignment")
                .routeId("dev-reconcile-assignment")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Work only in the verified mission project. Use projectId + assigneeId + in-review
                        with list_tasks. An empty queue ends this act unless a specific current-project
                        ticket has new failure evidence. No general search for work. Verify get_task.projectId
                        and assignee before any comment, status change or repository investigation.
                        Reconcile one assigned Story or Defect using its exact linked SCM PR and fresh evidence.
                        Prefer the oldest merged work with an unresolved criterion or missing status transition.
                        Skip open PRs in favor of merged ones. With no in-review work or new failure stop
                        immediately, without writing. Suppress repeated handoffs. For a ready change publish
                        the exact HTTPS Route, tested operation, commit, build and digest in the Story
                        comment now so QA and PO can run independently. Test the owning slice against its
                        own criteria. Downstream UI and Final verification do not gate a provider Story.
                        If open and awaiting merge, leave it in-review. Concrete feedback requiring implementation or an
                        unmerged closure returns it to in-progress for repair on the existing branch where possible.
                        For a merged CF-IDP service follow the per-Component release guidance.
                        Read its PipelineRun once.
                        Missing or running build: leave in-review and END this activity immediately with
                        its name, status and next check. No polling Pods or TaskRuns to wait for a build.
                        On completion match the clone TaskRun COMMIT to the merge, or to a later main
                        containing the change. If rollout is pending report it once and yield.
                        Failed package: record PipelineRun, revision and failed step once, return your Story to
                        in-progress now. Next implementation activity reproduces with mvn -B clean verify
                        without other services running.
                        A merged PR with failed build requires a new fix PR from current main.
                        Successful build: match its IMAGE_DIGEST to the ready Pod before claiming delivery.
                        Exercise your deployed slice directly with unique inputs. For rendered UI
                        use the browser recipe in tool guidance. Confirm a real interaction and service response
                        on the current image. If a dependency is still a starter, exercise available
                        behavior, identify what remains unproven and revisit once deployed.
                        For a merged Story, match each criterion to the integrated change and checks. When verified,
                        record the merge SHA and validation on your Story, use update_task_status to move it to done
                        and read it back. PO waits for this before acceptance. If a criterion is missing, return it to
                        in-progress and record the gap. Move a merged Defect back to in-progress for QA retest and
                        record the fix locator. QA alone closes Defects. This pass changes work records. Leave code changes
                        to implementation on the next cycle. A missing write tool here is not a SCM denial.
                        """))
                .to("tack:act?id=dev-story-reconcile&toolProfile=" + EngineeringWorkToolProfile.RECONCILE);

        from("direct:dev-focus-implementation")
                .routeId("dev-focus-implementation")
                .setHeader(TackHeaders.THOUGHT_PURPOSE, constant("""
                        One assigned Story or Defect. Keep its exact ticket and title paired with the parent outcome,
                        the concrete acceptance criteria, and which are proven or still open. Preserve branch, PR and blockers.
                        """))
                .to("tack:thought-enter?name=dev-implementation-focus&maxTokens=750")
                .to("direct:dev-implementation-focus")
                .to("tack:thought-exit?name=dev-implementation-focus")
                .to("direct:dev-check-handoffs")
                .to("direct:dev-focus-refresh");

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
                        .to("direct:dev-focus-wait")
                    .otherwise()
                        .setProperty("decision.application-developer-mission-complete.result", constant("yes"))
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
                        Reuse the verified mission project and Kaneo identity. Use whoami with {} if identity is unknown.
                        Keep the project, self ID, verified Component map and approved contract heads. On refresh,
                        check your assignment queue and the exact pending PR or handoff. Skip discovery for known
                        owners. Once API reviews are merged, revisit them only for a new contract change.
                        Check unreviewed mission APIs for an open specification PR, including the next API
                        while another provider is under development. Prioritize a pending independent review,
                        even without an assigned Story. Use its exact repository from the mission or verified channel.
                        The System wiring PR is separate. Review the API PR that changes specification.yaml.
                        If the current head lacks your Epic review, complete it in this activity. Read the actual
                        diff, file at head and Spectral receipt. Reject webhook URLs in servers. An API can
                        omit servers until deployment. Compare operations, schemas, examples, statuses and
                        media types with the Epic. Recheck the head and Epic comments. Use create_task_comment
                        on the Epic once with owner/repo#PR, full SHA, findings and APPROVE or REQUEST CHANGES.
                        Compare each validated SHA with the actual head. Request correction for inaccurate receipts.
                        Allow reported warnings when policy permits. Check dependent operations have compatible IDs.
                        Walk every actor through the journey and a refresh using only the proposed responses.
                        Check how each screen obtains its data and what must never reach that client.
                        Identify missing transitions and stale-operation hazards before approving.
                        Review is complete only when your comment exists for that head. A changed head needs fresh
                        review. Leave all merges to ARCH and honor the source host's separate approval requirements.
                        Orientation lacks source and status tools by design. Route a merged Story to reconcile and
                        an eligible task to implementation. Only actual source-tool denials establish a blocker.
                        Read list_tasks with the verified projectId and your assigneeId. For an in-review Story check
                        its exact PR for merge or feedback. If merged with an outstanding build check, read the
                        named PipelineRun once (openshift resources_get, tekton.dev/v1, kind PipelineRun,
                        development namespace). Report its current result. A completed or unknown build needs
                        reconcile for the release check and status transition. Route pending code review to ARCH only. Check a handoff
                        by its ticket, thread, or verified channel. A merged Defect awaiting QA is a handoff until
                        concrete retest evidence requires more repair. For an assigned to-do Story or Defect, verify its
                        label and prerequisites. Report it as ready to claim when those and repository ownership are
                        verified. The generated Component starts on main. An empty Component PR list is normal.
                        You open the implementation PR. Work selection claims the Story before source work.
                        For a ready work item that names a repository, check its catalog-info.yaml for the Component,
                        System and provided or consumed APIs. For a known Component ref, query its exact kind and name with verbose=true
                        to get its relationships and annotated repository. When ownership is missing, use the verified API's
                        spec.system or the Architect's System ref. Query that exact System with verbose=true and follow the
                        hasPart Component relation. Report a verified owner to PM for a planned Story.
                        Lead your report with the current assignment, status and next action from list_tasks.
                        Explicitly replace any older "unassigned" or "planned" conclusion when assigned.
                        Once task and ownership are verified, leave implementation to the source-write activity.
                        """))
                .to("tack:act?id=dev-orientation&toolProfile=" + WorkspaceReadonlyToolProfile.CONTRACT_REVIEW_ID);

        from("direct:dev-implementation-focus")
                .routeId("dev-implementation-focus")
                .setProperty("decision.developer-has-work.result", constant("no"))
                .to("direct:dev-work-selection")
                .filter(exchangeProperty("decision.developer-has-work.result").isEqualTo("yes"))
                    .to("direct:dev-implementation-loop")
                    .to("direct:dev-work-closeout-no-source")
                .end();

        from("direct:example-software-team-application-developer-work-selection")
                .routeId("example-software-team-application-developer-work-selection")
                .to("direct:dev-application-developer-root-enter")
                .to("direct:dev-project-basics-check")
                .choice()
                    .when(exchangeProperty("decision.developer-has-project-basics.result").isEqualTo("yes"))
                        .setProperty("decision.developer-has-work.result", constant("no"))
                        .to("direct:dev-work-selection")
                        .choice()
                            .when(exchangeProperty("decision.developer-has-work.result").isNotEqualTo("yes"))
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
                    .setProperty("decision.developer-has-work.result", constant("no"))
                    .to("direct:dev-work-selection")
                    .choice()
                        .when(exchangeProperty("decision.developer-has-work.result").isEqualTo("yes"))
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
                .setHeader(TackHeaders.THOUGHT_PURPOSE, constant("""
                        Selected ticket and exact title, parent Epic outcome, concrete acceptance criteria, and verified
                        task, Epic, assignee and repository locators. Keep the criteria paired with this ticket at graduation.
                        """))
                .to("tack:thought-enter?name=dev-selection&maxTokens=250")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Use the verified mission project and your whoami user ID. List assigned in-progress and to-do tasks.
                        Select an actionable verified Defect before a Story. Prefer in-progress over to-do within each kind.
                        Skip in-review, merge reconciliation, and Defects awaiting QA, and consider independent assigned work.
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
                        If PR evidence for an in-progress candidate is unknown, leave it unresolved and consider eligible to-do work.
                        """))
                .to("tack:act?id=dev-work-selection&toolProfile=" + EngineeringWorkToolProfile.ID)
                .setHeader(TackHeaders.PROMPT, constant("""
                        Is one assigned actionable defect or story now selected in-progress? Answer no when
                        behavior work lacks a verified kind: Component repo, including an API repo. Answer yes for
                        active normal implementation/recovery or explicit topology investigation. An open PR waiting only
                        on integration is not actionable implementation, but it does not make another assigned to-do
                        ineligible. Answer no only when no actionable in-progress or eligible assigned to-do source unit exists.
                        """))
                .to("tack:decide?id=developer-has-work&lane=low-pass")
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
                    .setProperty("decision.developer-work-kind.result", constant("blocked"))
                    .setProperty("act.dev-delivery-step.interrupted", constant(false))
                    .setHeader(TackHeaders.THOUGHT_PURPOSE, constant("""
                            Selected ticket/title and parent outcome, concrete criteria and per-criterion validation,
                            classification, repository, checkout path, branch/HEAD, edits and git status, last command
                            and outcome, unresolved failure and exact next step. Retain completed mutation receipts.
                            A later successful build supersedes earlier retrieval or wrapper errors.
                            """))
                    .to("tack:thought-enter?name=dev-implementation&maxTokens=950")
                    .setHeader(TackHeaders.PROMPT, constant("""
                            Choose how to advance the assigned Story or Defect from the verified task context.
                            - source: a behavior change with concrete acceptance criteria and a verified owning Component
                              repository.
                            - investigation: the task explicitly asks for evidence on an exact technical sequencing or
                              integration question and identifies the affected work.
                            - blocked: the task context is missing or conflicting, including an unknown source owner or
                              an implementation task aimed at the contract repository.
                            """))
                    .to("tack:decide?id=developer-work-kind&lane=low-pass&choices=source,investigation,blocked")
                    .choice()
                        .when(exchangeProperty("decision.developer-work-kind.result").in("source", "investigation"))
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
                                .otherwise()
                                    .setHeader(TackHeaders.PROMPT, constant("""
                                        Before editing, use get_task on the selected task ID to verify its ticket, title and concrete acceptance
                                        criteria against the parent outcome in thought. If scope is missing or conflicting, report it for PM/PO.
                                        Open the verified implementation repository. Check its Git origin and read
                                        `git show origin/main:catalog-info.yaml` to verify kind: Component and the expected
                                        System and provided or consumed APIs. A kind: API entry identifies the contract repository.
                                        For a repository mismatch, stop immediately. Report the kind to PM and return
                                        to orientation. Never adapt a different application's scaffold or code an API repo.
                                        Use git status and git diff to recover work after a tool-pass limit. If a source path fails,
                                        run git ls-files from the checkout root to find the actual path. Preserve useful edits in place.
                                        Checkpoint them on the local task branch before any reset or replacement of the checkout.
                                        Read the task once per pass and keep the exact checkout path, branch and validation result in evidence.
                                        Start with a small test or one direct handler. Write it to disk before planning
                                        the remaining operations. Keep each edit small enough to compile immediately.
                                        For UI work reuse existing backend handlers. Preserve the published paths.
                                        A client-only Component calls the configured provider Service. Verify the Service and
                                        port. Test against a fixture and use the live provider for deployed checks.
                                        Apply contract dispatch guidance only to operations this Component provides.
                                        For CF-IDP, read the provider instructions near the top of the Component README if present.
                                        Check the exact published API version in the generated Maven configuration
                                        and verify the relevant paths and operation IDs against that artifact.
                                        Run ordinary Maven goals and flags in the scoped checkout. Treat a contradiction
                                        with the work item as a PO/Architect question. Keep the Camel rest().openApi() binding.
                                        The stock starter mocks missing operations. Implement from("direct:<operationId>") for
                                        each assigned operation in the Component using the exact published operationId.
                                        Keep missingOperation("mock") for unimplemented operations. Do not add rest().get()
                                        or similar Rest DSL mappings alongside the contract: they can make contract paths
                                        return 404. Use separate platform-http routes for extra UI proxy endpoints.
                                        Replace any placeholder for that operation. Test status, response Content-Type, body and
                                        state changes over HTTP. Match each declared media type, including application/hal+json
                                        when specified. Check error paths too. When the request
                                        schema sets additionalProperties to false, reject unknown fields before storing data.
                                        Test missing, empty, wrong-type and extra fields and unchanged state after rejection.
                                        Test malformed JSON and trailing JSON over HTTP. Enforce one document before mutation
                                        and check the actual 400 body even for errors raised before the handler. Respect any
                                        identifier pattern. For unrestricted strings test URL-sensitive values, encode HAL
                                        path segments and verify a client can follow the returned link.
                                        Leave the platform template intact and keep Apicurio retrieval in Maven initialize. If it fails,
                                        capture its exact error and repair or escalate it. Never bundle the specification or disable retrieval.
                                        Own Component design and automated tests. Refactor the affected code
                                        when it simplifies the next change. Keep a coherent edit-test-fix cycle
                                        together. Checkpoint before switching concerns. For dependent services use
                                        java.net.http.HttpClient with a configurable URL (same namespace http://<component>:8080,
                                        read the actual Service name from the provider wiring or cluster
                                        and check client properties against it before packaging. An API
                                        name can differ from its provider Service). Use exact pinned schemas, propagate errors and change local
                                        state only on successful downstream operations. Tekton runs mvn -B clean verify in
                                        a fresh pod with no other application on localhost. Start a JDK HttpServer fixture
                                        inside tests or use an injected fake. See the generated README fixture. Inject a
                                        @TestHTTPResource URI and resolve("/path") to avoid double slashes.
                                        A live sibling integration test needs explicit opt-in. Leave real two-service
                                        execution to deployed QA. Validate with the same Maven
                                        command and no manually started servers. If a previous merge failed package, fix
                                        the failure before continuing new work. Preserve real coverage in the default suite.
                                        Check the expected identity or version inside the atomic transition. Exercise concurrent
                                        requests and stale retries. Keep restricted data out of client assets and responses.
                                        For a browser Story serve the page and same-origin proxy through the owning service.
                                        Camel OpenAPI can shadow static files and later routes. Put the HTML in
                                        src/main/resources/META-INF/resources/index.html and serve it explicitly with
                                        from("platform-http:/?httpMethodRestrict=GET").startupOrder(1), read the classpath
                                        resource as bytes and set text/html. Give each extra platform-http route a distinct
                                        early startupOrder(2), (3), ... before OpenAPI. Use {id} for a path parameter.
                                        Read Exchange.HTTP_METHOD, HTTP_QUERY and path parameters from message headers.
                                        Verify the HTML, proxy GET/POST and original API over HTTP together on a cold start.
                                        Show real responses and errors. Give the entry URL and controls in the PR.
                                        Exercise rendered UI yourself during reconciliation. QA tests independently.
                                        Commit the validated changes on the local task branch. Stop at a local checkpoint.
                                        Report exact path, branch, HEAD, git status and test command/result. Packaging has a
                                        separate source-write activity. On a test failure keep the checkout for repair.
                                        """))
                                    .to("direct:dev-code")
                                    .filter(exchangeProperty("act.dev-delivery-step.interrupted").isNotEqualTo(true))
                                        .to("direct:dev-package")
                                    .end()
                                    .choice()
                                        .when(exchangeProperty("act.dev-delivery-step.interrupted").isEqualTo(true))
                                            .setProperty("devImplementationStepProgress", constant(false))
                                        .when(or(exchangeProperty("act.dev-delivery-step.durableProgress").isEqualTo(true),
                                                exchangeProperty("act.dev-package.durableProgress").isEqualTo(true)))
                                            .setProperty("devImplementationMadeProgress", constant(true))
                                            .setProperty("devImplementationStepProgress", constant(true))
                                    .end()
                                    .filter(and(exchangeProperty("act.dev-delivery-step.interrupted").isNotEqualTo(true),
                                            exchangeProperty("act.dev-package.interrupted").isNotEqualTo(true)))
                                        .setHeader(TackHeaders.PROMPT, constant("""
                                                Record exact owner/repo/PR, head, criteria demonstrated and gaps on the selected task.
                                                Move it to in-review when the open PR matches its task scope and has relevant validation.
                                                Record a mismatch with the PR, required behavior and actual diff. Keep the Story in-progress
                                                and surface it to Architect and PM. After integration, close a Story only with evidence for
                                                every acceptance criterion. Cite access failures only from the source pass's actual rejection.
                                                QA owns Defect retest and closure.
                                                """))
                                        .to("tack:act?id=dev-task-evidence-update&toolProfile=" + EngineeringWorkToolProfile.ID)
                                        .filter(exchangeProperty("act.dev-task-evidence-update.durableProgress").isEqualTo(true))
                                            .setProperty("devImplementationMadeProgress", constant(true))
                                            .setProperty("devImplementationStepProgress", constant(true))
                                        .end()
                                    .end()
                            .end().endChoice()
                        .otherwise()
                            .setHeader(TackHeaders.PROMPT, constant("""
                                    Do not touch source. Keep selected child in-progress and add one concise evidence
                                    comment naming the observed gap and its owner. Architect owns any missing or incorrect main
                                    baseline. PM owns missing or malformed delivery context. Untested source permission and missing
                                    Mattermost confirmation are not blockers. Do not encode a named BLOCKED workflow state.
                                    """))
                            .to("tack:act?id=dev-invalid-context-blocked&toolProfile=" + EngineeringWorkToolProfile.ID)
                            .choice()
                                .when(exchangeProperty("act.dev-invalid-context-blocked.durableProgress").isEqualTo(true))
                                    .setProperty("devImplementationMadeProgress", constant(true))
                                    .setProperty("devImplementationStepProgress", constant(true))
                            .end()
                    .end()
                    .filter(exchangeProperty("act.dev-delivery-step.interrupted").isNotEqualTo(true))
                        .setHeader(TackHeaders.PROMPT, constant("""
                                Is this implementation step complete for now because normal source delivery has an open
                                reviewable PR with current validation and an in-review handoff, verified integrated source already
                                meets the Story with required validation, topology investigation has recorded the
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
                .loopDoWhile(and(exchangeProperty("act.dev-delivery-step.budgetExhausted").isEqualTo(true),
                        exchangeProperty("devContinuations").isLessThan(2)))
                    .setHeader(TackHeaders.PROMPT, constant("""
                            Continue this task after the pass limit. Check the task is still yours
                            and confirm the recorded checkout, branch, HEAD and git status/diff. Use the last
                            command result and completed edits. If no implementation edit occurred, change tactics:
                            write the smallest handler or regression test now. Resume the edit or focused test
                            directly. Do not spend this pass researching libraries or re-reading whole files.
                            Resolve uncertain writes by inspecting their effects. Never repeat a confirmed write.
                            If ownership or prerequisites changed, or a failure persists without a new approach,
                            stop with the precise blocker. Otherwise finish validation, commit locally and report
                            task, path, branch, HEAD, status, changes, test results and remaining work. Leave
                            push and PR creation to packaging.
                            """))
                    .to("direct:dev-code-pass")
                    .setProperty("devContinuations", simple("${exchangeProperty.devContinuations}++", Integer.class))
                .end();

        from("direct:dev-code-pass")
                .routeId("dev-code-pass")
                .to("tack:act?id=dev-delivery-step&toolProfile=" + SourceControlWriteToolProfile.ID);

        from("direct:dev-package")
                .routeId("dev-package")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Package the selected task from its existing checkout. Read git status, HEAD, origin and
                        diff against current main. Match validation and actual files to the task. If no validated
                        change exists, return the specific next coding or test step without pushing. Reuse the
                        existing branch and PR. If the work already merged, return the merge SHA.
                        For a Maven service check that default tests can run in an empty build pod, including
                        any test that calls localhost. Fix undeclared dependencies before submitting.
                        Push the validated feature branch and open or update one upstream PR. For contributor
                        restrictions use the native fork tool and verified fork upstream. Push the same commit
                        to the fork, then open upstream with head <login>:<branch>. Do not repeat a denied push.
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
