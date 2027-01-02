package us.nusun.tack.example.routine;

import jakarta.enterprise.context.ApplicationScoped;
import org.apache.camel.builder.RouteBuilder;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import us.nusun.tack.example.tool.ArchitectSourceControlWriteToolProfile;
import us.nusun.tack.example.tool.DeveloperHubToolProfile;
import us.nusun.tack.example.tool.EngineeringWorkToolProfile;
import us.nusun.tack.example.tool.IntegrationToolProfile;
import us.nusun.tack.example.tool.ProjectDocumentationToolProfile;
import us.nusun.tack.example.tool.RepositoryWritingGuidance;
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
public class ArchitectRoutine extends RouteBuilder implements RoutineProvider {
    public static final String ID = "software-team/architect";
    private static final String REVIEW_OWNERSHIP = """
            You own review and integration of every mission PR, including another engineer's
            implementation. They own their Story and its closure. Review an open handoff before
            starting another Component or assignment. Respect repository approvals.
            You can integrate the first contract of each API after validating the proposed head.
            For changes to established APIs require the Developer's independent Epic verdict.
            Correct requested changes on the same PR. Integrate unrelated work while blocked.
            For your own merged Stories choose reconcile until you verify and close them or
            identify a specific unmet criterion or release dependency. Pending QA assessments
            and PO decisions on Epic acceptance never block that check.
            """;

    private final AgentRunStore runs;
    private final String domain;
    private final String platformDocumentation;
    private final String contractPreflight;

    public ArchitectRoutine(
            AgentRunStore runs,
            @ConfigProperty(name = "agent.software-team.platform-domain") String domain,
            @ConfigProperty(name = "agent.software-team.platform-documentation") String platformDocumentation,
            @ConfigProperty(name = "agent.software-team.spectral-rules-url") String spectralRulesUrl) {
        this.runs = runs;
        this.domain = domain;
        this.platformDocumentation = platformDocumentation;
        this.contractPreflight = RepositoryWritingGuidance.contractPreflight(spectralRulesUrl);
    }

    @Override
    public List<RoutineDefinition> routines() {
        return List.of(routine());
    }

    public RoutineDefinition routine() {
        return RoutineDefinition.builder(ID)
                .name("Architect")
                .main("Own architecture, platform provisioning of implementation repositories, and PR integration.",
                        "direct:example-software-team-architect")
                .subroutine("platform-discovery", "Discover CF-IDP catalog relationships and golden paths.",
                        "direct:architect-platform-discovery")
                .subroutine("repository-architecture", "Establish the system and component repository model.",
                        "direct:architect-repository-architecture")
                .subroutine("design", "Revisit decisions and maintain the System design.", "direct:architect-focus-design")
                .subroutine("integration", "Resolve and integrate system/component pull requests.",
                        "direct:architect-review")
                .subroutine("implementation", "Check integration first, then take a bounded technical assignment.",
                        "direct:architect-focus-implementation")
                .defaultLane("high-pass")
                .withLaneBinding(LlmPassType.SYNTHESIS, "low-pass")
                .withLaneBinding(LlmPassType.CONSOLIDATION, "low-pass")
                .build();
    }

    @Override
    public void configure() {
        from("direct:architect-platform-discovery")
                .routeId("architect-platform-discovery")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Study the assigned Domain, %s, and its developer platform documentation at %s.
                        Understand the architecture and the native interfaces relevant to this assignment.
                        Keep authoritative references and useful findings for subsequent work.
                        """.formatted(domain, platformDocumentation)))
                .to("tack:act?id=architect-platform-discovery&toolProfile=" + DeveloperHubToolProfile.ID);

        from("direct:example-software-team-architect")
                .routeId("example-software-team-architect")
                .setHeader(TackHeaders.THOUGHT_PURPOSE, constant("""
                        For the in-progress Epic, check the journey against the existing contracts,
                        service boundaries and deployed behavior. Reuse existing repositories, extending the
                        reviewed API first when a new capability requires it. Start with open work. Keep assigned tickets, failed checks after merge, unresolved
                        feedback and open System or Component PRs at the top with the next action for each.
                        Replace stale conclusions on fresh evidence. Compress completed work to locators.
                        Keep uncovered Story boundaries alongside wired Components. State which Component
                        will serve each client. A client-only Component consumes an existing API.
                        API (catalog ref, repo, reviewed PR head, merge, publication PipelineRun, Registry version)
                        and Component (catalog ref, Component task ID, implementation repo, provided/consumed pins,
                        System wiring PR, build and running image). Track which prerequisite is missing first.
                        Retain exact owner/repo pairs from verified source URLs in a compact
                        repository map alongside open reviews, Kaneo and channel IDs.
                        """))
                .to("tack:thought-enter?name=architect-root&maxTokens=1200")
                .to("direct:architect-orientation")
                .setProperty("decision.architect-mission-complete.result", constant("no"))
                .loopDoWhile(exchangeProperty("decision.architect-mission-complete.result").isNotEqualTo("yes"))
                    .to("direct:architect-operate")
                .end()
                .to("tack:thought-exit?name=architect-root");

        from("direct:architect-operate")
                .routeId("architect-operate")
                .setHeader(TackHeaders.PROMPT, constant(REVIEW_OWNERSHIP + """
                        Recheck a reported mismatch against your Story's criteria. Skip unchanged PR holds.
                        Choose exactly one highest-value Architect focus. Each focus grants its own tools.
                        Only a failed operation in the owning focus establishes an access problem.
                        A missing Component is your provisioning responsibility even without an assigned Story.
                        Treat comments as historical requests. If a release receipt or merged wiring
                        already proves a Component exists, skip provisioning unless newer catalog
                        evidence contradicts it. A failed check after merge
                        needs a correction even on an accepted Epic. Choose implementation for your assigned
                        correction or design for a handbook edit. An open System PR still needs integration
                        even when every Component PR is closed. Never choose complete with either outstanding.
                        Keep a row per responsibility with System, API ref, repo, authored PR, publication SHA,
                        providing Component, consumed refs and wiring. Start independent contracts while waiting.
                        Work in order for each API you provision:
                        0. Activated System with no API? Choose contract to create the first draft and author it.
                        1. Check for an authored PR first. Main can still be empty throughout review.
                           Only a draft without an authored PR needs initial contract work.
                        2. Integrate your validated initial contract, then its System wiring.
                           For a revision to an established contract choose feedback for a pending
                           verdict, author for requested changes or integration for an approved head.
                        3. After API and wiring merge, publication verifies the required versions
                           and checks which responsibilities still need a Component.
                           A client may start while its provider builds.
                        Start with the simplest boundaries that satisfy the mission. Separate ownership
                        or extract services only for demonstrated needs. Preserve required deployment boundaries.
                        - design: publish the design in the System. Correct stale architecture guidance
                          here when raised by PO or QA, even without a Story or further code changes.
                          Track your design PR through integration before finishing.
                        - platform: create the missing System and activate it in the Domain.
                        - scaffolder-status: an unresolved Developer Hub submission needs its result or
                          wiring. Once wired, use secondary. PM owns Story decomposition and assignment.
                          A pending build or missing Kaneo Story cannot be resolved by the Scaffolder.
                        - feedback: recheck a requested Developer verdict on a contract revision.
                        - refresh: a missing or contradicted repository map needs catalog discovery.
                        - contract: locate or provision a missing API draft.
                        - author: edit a verified API draft or correct an authored PR with concrete findings.
                          Use one API per service boundary. Group operations for the same responsibility.
                          Keep System API wiring pending until API merge.
                        - publication: provision a missing provider or client after API wiring.
                          A client-only Component needs only its consumed APIs.
                          For a shared UI owner give PM the exact existing Component instead.
                        - repository-architecture, when offered: repo structure or its validation path needs repair,
                          or an interface contract needs reconciliation with a recorded PO decision.
                        - reconcile: your own in-review ticket has merged. Verify the live release
                          and resolve it now. Other engineers keep their assignments.
                        - integration: review, merge or recover a conflict. Name the repository
                          and number. Ready integration outranks new implementation.
                          For a held PR, check only the head or outstanding response. A repeated
                          reading of the same diff cannot clear a hold. Give its author the reason once.
                          After packaging, check the other engineer's pending PR before taking new work.
                          Reconcile your own merged assignment as soon as its build is ready.
                        - implementation: only a short independent technical assignment from PM,
                          after urgent reviews and provisioning. DEV normally builds the product.
                          Do not take another engineer's work or QA's System tests.
                        - coordination: a fresh architecture/product/QA/developer question needs Architect judgment.
                          Answer a blocked engineer even without an assigned task. If an existing provider's
                          Service is known, confirm its address and leave client configuration with the client owner.
                        - complete: require the Product Owner's recorded acceptance of every required Epic and
                          closure of assigned work. While a provider Story or QA work is pending, stay available
                          to integrate their PRs. Wait for DEV only after verifying the actual Component repository.
                        - secondary: consider open integration and design work while awaiting external evidence.
                        For a new software delivery mission, platform work can start while PM sets up the project.
                        Use author for a confirmed draft. Reserve contract for missing or uncertain targets.
                        When a pending GitOps change has just been checked, choose another useful focus or choose secondary.
                        Choose implementation only for a verified assigned Story or Defect with an identified owner
                        repository and actionable scope. Choose exactly one value.
                        """))
                .to("tack:decide?id=architect-focus&choices="
                        + "platform,scaffolder-status,contract,author,feedback,publication,repository-architecture,reconcile,integration,"
                        + "implementation,design,coordination,refresh,complete,secondary")
                .filter(exchangeProperty("decision.architect-focus.result").in("integration", "repository-architecture"))
                    .setHeader(TackHeaders.DECISION, body())
                .end()
                .toD("direct:architect-focus-${exchangeProperty.decision.architect-focus.result}");

        from("direct:architect-focus-refresh")
                .routeId("architect-focus-refresh")
                .to("direct:architect-orientation");

        from("direct:architect-orientation")
                .routeId("architect-orientation")
                .setHeader(TackHeaders.PROMPT, simple("""
                        On first entry look up kind System by the exact lowercase product name from the
                        mission. If absent, stop here and report the missing System for platform work.
                        A previous project with identical requirements is still a different System.
                        Otherwise find open PRs, including implementation and System changes.
                        For a new team PR, stop at the list result. Hand owner, repo, number and title
                        to integration immediately. It resolves the SHA and checks the diff, status,
                        reviews, comments, target and mergeability. Do not pre-review here.
                        Your assignment queue alone cannot establish whether a team PR needs integration.
                        Retain each catalog ref paired with the complete source URL from its annotation.
                        For list_pull_requests copy the repository segment verbatim, including repeated
                        suffixes. Discard a failed alias. For an unchanged hold check only its prerequisite.
                        When no PR needs review, find your assignments with whoami and assigneeId.
                        For your own in-review work report the exact user criterion, last observed result,
                        and what you have personally verified on this build. Keep pending QA automation
                        separate. Leave release checks to reconciliation. For a provisioning gap
                        identify the next draft, authored review, wiring, publication or Component.
                        Route an open initial API PR to integration. For a contract revision
                        check the requested verdict on the Epic against the current PR head.
                        For pending API publication, use tekton.dev/v1 PipelineRun and TaskRun only in
                        the verified System build namespace. Do not search infrastructure namespaces.
                        Use its TaskRun for a missing source revision. Return the publication status and evidence
                        after that check for publication focus. Record a 403 as a denied read and retain
                        the exact namespace for the next check. For pending System activation, check the generated PR in the
                        Domain repository. For pending API or Component wiring, check the System repository.
                        Use narrow queries for assigned work, runtime blockers, disputed closure, or a Product Owner
                        decision affecting the interface when they could change the next action. Report exact locators.
                        """))
                .to("tack:act?id=architect-orientation&toolProfile=" + WorkspaceReadonlyToolProfile.OBSERVATION_ID);

        from("direct:architect-focus-design")
                .routeId("architect-focus-design")
                .to("direct:architect-check-queue")
                .filter(and(exchangeProperty("act.architect-refresh.interrupted").isNotEqualTo(true),
                        exchangeProperty("act.architect-refresh.outcome").isEqualTo("NOOP")))
                    .to("direct:architect-design")
                .end();

        from("direct:architect-design")
                .routeId("architect-design")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Work in the System repository only. Check docs/architecture.md and any open
                        design PR first. Leave Component edits to assigned implementation. Skip unchanged design.
                        Open or update a System PR for a missing page or material new findings. Capture the
                        currently verified topology, a request from client to provider, ownership and
                        failure paths, tradeoffs and how the contract evolves. Use the known contract and
                        wiring. Keep research bounded. Integrate your own page via normal review.
                        Include concise maintainer instructions for the actual build, deployment, recovery
                        and testing paths. Link the integrated System tests and verify references.
                        Consider reliability, operability and latency. Explain failure recovery, compatibility
                        and migration for real state or interface changes. Be explicit about unhandled
                        failures. Run a small local experiment when it can resolve a material uncertainty.
                        Revisit decisions after reviews, implementation and exploratory testing. Keep
                        technical follow-up out of docs. Return specific risks and coaching for the team.
                        """))
                .to("tack:act?id=architect-design&toolProfile=" + ProjectDocumentationToolProfile.ID)
                .filter(exchangeProperty("act.architect-design.outcome").in("SUCCEEDED", "PARTIAL"))
                    .to("direct:architect-design-followup")
                .end();

        from("direct:architect-design-followup")
                .routeId("architect-design-followup")
                .setHeader(TackHeaders.PROMPT, constant("""
                        For new findings only, record technical backlog on the related Kaneo Epic with
                        risk, affected behavior, observable completion criterion and priority recommendation.
                        Check existing work first. PM decomposes Stories. Ask PO about uncertain quality
                        requirements. Skip the comment if no new finding needs work.
                        """))
                .to("tack:act?id=architect-design-followup&toolProfile=" + EngineeringWorkToolProfile.ID);

        from("direct:architect-focus-repository-architecture")
                .routeId("architect-focus-repository-architecture")
                .to("direct:architect-repository-architecture");

        from("direct:architect-repository-architecture")
                .routeId("architect-repository-architecture")
                .setHeader(TackHeaders.THOUGHT_PURPOSE, constant(
                        "Exact system/component repository locators, responsibilities, canonical baseline paths and repository readiness."))
                .to("tack:thought-enter?name=architect-repository-architecture-focus&maxTokens=400")
                .setHeader(TackHeaders.PROMPT, constant("""
                        If reconciling a recorded PO decision, update the affected interface contract in its existing repo,
                        link the Epic decision and report the impact on open PRs. Leave unresolved product intent to PO.
                        Use the catalog System and its Component and API relationships to locate repositories.
                        Add the exact scaffolded component repository and contract version to task coordination.
                        Review generated System and Domain desired state as their maintainer.
                        The System, OpenAPI Specification and Component golden paths own repository provisioning.
                        Record a provisioning blocker if those operations are unavailable. Use the System repository
                        for design references. Keep source changes in the platform or assigned implementation activity.
                        Verify the baseline and record missing contracts, builds, deployments or QA evidence separately.
                        Prefer an executable validation path that identifies each component revision and dependency.
                        Do not create a separate docs or QA repository. Avoid duplicate/near-duplicate repositories.
                        """))
                .to("tack:act?id=architect-repository-step&toolProfile=" + WorkspaceReadonlyToolProfile.ID)
                .to("direct:architect-awareness")
                .to("tack:thought-exit?name=architect-repository-architecture-focus");

        from("direct:architect-focus-platform")
                .routeId("architect-focus-platform")
                .setHeader(TackHeaders.PROMPT, constant("""
                        In Domain %s identify one System for the whole product. For a new product use
                        its lowercase name alone for systemName, without a -system suffix.
                        Check the exact System, repository and Domain
                        PRs before creation. Other Systems with similar goals belong to different teams.
                        Existing repo, task or PR: return its locator for reconciliation. Never resubmit.
                        If absent, fetch metadata and execute system-golden-path once. Guidance: %s.
                        Return SUCCEEDED with taskId only for a submission. Activation follows.
                        """.formatted(domain, platformDocumentation)))
                .to("tack:act?id=architect-platform&toolProfile=" + DeveloperHubToolProfile.SYSTEM)
                .filter(exchangeProperty("act.architect-platform.outcome").isEqualTo("SUCCEEDED"))
                    .to("direct:architect-observe-submission")
                .end();

        from("direct:architect-observe-draft")
                .routeId("architect-observe-draft")
                .delay(8000)
                .setHeader(TackHeaders.PROMPT, constant("""
                        Verify the new API draft only. Read the exact submitted task's last completion
                        event. On failure or pending, preserve the task ID, step and error for task recovery.
                        On success read the generated catalog-info.yaml and confirm its System and API.
                        Identify the System wiring PR and leave it open. Return SUCCEEDED with API owner/repo,
                        branch, specification.yaml and wiring PR once these match. Stop. Contract work follows.
                        """))
                .to("tack:act?id=architect-draft&lane=low-pass&toolProfile=" + DeveloperHubToolProfile.DRAFT)
                .filter(exchangeProperty("act.architect-draft.outcome").isEqualTo("SUCCEEDED"))
                    .to("direct:architect-focus-author")
                .end();

        from("direct:architect-observe-submission")
                .routeId("architect-observe-submission")
                .delay(8000)
                .to("direct:architect-focus-scaffolder-status");

        from("direct:architect-focus-scaffolder-status")
                .routeId("architect-focus-scaffolder-status")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Check only the intended Developer Hub submission. Already verified the
                        repository and merged wiring? Return NOOP immediately. If no UUID was returned,
                        check for its repository and wiring, then report the exact missing prerequisite. Never repeat
                        creation for an existing repo. Report unresolved evidence without guessing.
                        Resolve one submitted task using get-scaffolder-task-logs. Copy the UUID from the verified
                        execute-template taskId. A bracketed reference number is a local index. Never send it
                        or guess an ID. A failed log read does not establish submission failure. Inspect
                        the LAST completion event message and failed step. A task ID only acknowledges submission.
                        Pending: retain ID and next check, yield. Failed: record exact step, reason, repo/branches
                        and residual resources. Hand failures to coordination once. An empty repo after
                        publish failure needs platform recovery. Never bootstrap it manually or retry unchanged.
                        If a failed task left only an unused empty repo, preserve it. Select a distinct unused
                        short name for that same missing responsibility on the next platform/provider pass only
                        after checking failed events, no branch or PR, no catalog entity or System wiring. Escalate
                        ambiguous ownership or residual wiring to the Director. Keep independent work moving.
                        Completed: verify generated repo, catalog metadata and actual generated PR.
                        Pair the entity ref with its full source URL in the repository map. For
                        System activation use the Domain repo (domain-org and domain-repo). Verify and
                        merge that activation. Verify the merge once, return the annotated System
                        repository and stop. Contract discovery belongs to the next activity.
                        An API draft always returns to contract without
                        merging its System PR. For Component wiring confirm its
                        provided API (if any) and consumed versions in the generated source. A completed task
                        with an open wiring PR still needs integration here. Review its diff and current
                        head, merge when safe, verify the merge and report the exact implementation repo
                        and pins with the behavior it hosts. Exit after one check if pending.
                        """))
                .to("tack:act?id=architect-task&lane=low-pass&toolProfile=" + DeveloperHubToolProfile.TASK);

        from("direct:architect-focus-contract")
                .routeId("architect-focus-contract")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Locate ONE target API in this mission's activated System before authoring.
                        Map each API to the service that owns it. A client-only Component needs no draft.
                        Discover existing APIs through System hasPart and open wiring PRs.
                        Keep the service and namespace webhook DNS label within 63 characters.
                        Check open authored PRs before inspecting the default branch. For an open PR
                        report its head and review status. A placeholder on main is expected until merge.
                        Verify the API's catalog descriptor with get_file_contents on the generated repository.
                        Match the System, API and source owner. Report the exact repository, ref, draft path
                        and open wiring PR or existing wiring. An existing published API can be extended.
                        System activation alone creates no API. For a missing draft check pending tasks,
                        catalog and System PRs first. If absent, fetch metadata. Choose a specific apiId.
                        Last check before creation: query kind API with name exactly equal to apiId,
                        never the generated repository slug. A different owner means rename and recheck.
                        On an empty result submit that exact name once to openapi-specification-golden-path
                        under this System without specificationFile.
                        Stop at submission and return its taskId. Pending or mismatched evidence is
                        incomplete. Do not read other Systems for examples or bootstrap a repository.
                        """))
                .to("tack:act?id=architect-api-target&toolProfile=" + DeveloperHubToolProfile.GOLDEN_PATHS)
                .setHeader(TackHeaders.PROMPT, constant("""
                        Choose observe for a submitted API task with a verified task ID awaiting
                        confirmation. The presence of a generated wiring PR does not change this.
                        Choose author only for the verified API repository with a matching descriptor,
                        System, branch, and draft path and a required specification change.
                        Choose integrate for an open initial contract PR ready for review.
                        Hold a pending independent review unless a specific correction is required.
                        Also hold for an uncertain owner, pending provisioning or no change.
                        """))
                .to("tack:decide?id=architect-target&lane=low-pass&choices=observe,author,integrate,hold")
                .to("direct:architect-after-target");

        from("direct:architect-after-target")
                .routeId("architect-after-target")
                .choice()
                    .when(exchangeProperty("decision.architect-target.result").isEqualTo("observe"))
                        .to("direct:architect-observe-draft")
                    .when(exchangeProperty("decision.architect-target.result").isEqualTo("author"))
                        .to("direct:architect-focus-author")
                    .when(exchangeProperty("decision.architect-target.result").isEqualTo("integrate"))
                        .to("direct:architect-focus-integration")
                .end();

        from("direct:architect-focus-author")
                .routeId("architect-author-contract")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Deliver the authored contract PR. Resolve kind API by the descriptor's metadata.name
                        with verbose=true. Compare catalog spec.system and source repository with the
                        intended draft before writing. Report a different owner as a naming conflict.
                        Check branch and live PR head. Resume existing edits. Save operations in small
                        sections before linting. Skip exploratory lint on the empty starter or throwaway probes.
                        For a correction match the findings to that head and amend the same PR.
                        Leave a changed head or a head still awaiting review untouched.
                        If the descriptor or ownership does not match,
                        return to contract discovery without writes. Read the product-ready Epic including identity,
                        authorization and state transitions before authoring. Raise any conflict with
                        explicit mission requirements to PO before encoding the disputed rule.
                        Read dependent API schemas and align IDs. Walk each actor from entry to completion
                        and recovery. Which operation supplies every view field and authority? Distinguish
                        what each caller receives from what the view renders. Shared entry information
                        alone cannot establish a privileged role. Raise conflicting rules with PO.
                        Protect mutations atomically with identity or version, including stale retries.
                        Define all browser-facing operations the product needs. Prefer simple JSON and explicit
                        error bodies. Author specification.yaml on a Git branch with unique operationIds, required
                        requests, responses and valid examples. Check each stated invariant against
                        each operation, including required inputs, error cases and examples.
                        Omit servers until a serving Route is known.
                        An EventListener or webhook URL receives build events and cannot serve this API.
                        Use sandbox_exec for git and validation.
                        %s
                        Push the branch and confirm remote SHA. Open/update the API PR with actual exit code, error and
                        warning counts and head copied from output. Re-read the PR and correct mismatches.
                        If the base is the generated draft with no implemented operations, return
                        SUCCEEDED with the initial contract PR, head, lint receipt, Epic and wiring PR.
                        Integration follows immediately. For a change to an established API, request
                        independent Developer review once per head on the Epic with repository, PR URL,
                        SHA and lint result. Return PARTIAL while awaiting that verdict.
                        """.formatted(contractPreflight)))
                .choice()
                    .when(exchangeProperty("act.architect-contract.interrupted").isEqualTo(true))
                        .setHeader(TackHeaders.PROMPT, simple("""
                                Resume the interrupted contract. Inspect branch, diff and existing PR first.
                                Preserve completed writes. Work in small edits, starting with a usable operation.
                                Validate the complete document before handing it off.
                                ${header.TackPrompt}
                                """))
                        .to("tack:act?id=architect-contract&lane=low-pass&toolProfile=" + DeveloperHubToolProfile.CONTRACT)
                    .otherwise()
                        .to("tack:act?id=architect-contract&toolProfile=" + DeveloperHubToolProfile.CONTRACT)
                .end()
                .filter(and(exchangeProperty("act.architect-contract.interrupted").isNotEqualTo(true),
                        exchangeProperty("act.architect-contract.outcome").isEqualTo("SUCCEEDED")))
                    .to("direct:architect-focus-integration")
                .end();

        from("direct:architect-focus-feedback")
                .routeId("architect-contract-feedback")
                .delay(30000)
                .setHeader(TackHeaders.PROMPT, constant("""
                        Read list_task_comments once on the Kaneo Epic for your pending API review.
                        Match the Developer's verdict to your request by repository, PR and full SHA.
                        Your own review request is not a verdict. Return the matching head, comment,
                        verdict and findings, or pending. Integration will recheck the live head.
                        """))
                .to("tack:act?id=architect-contract-feedback&lane=low-pass&toolProfile=" + WorkspaceReadonlyToolProfile.VERDICT_ID)
                .setHeader(TackHeaders.PROMPT, simple("""
                        Latest check: ${exchangeProperty.act.architect-contract-feedback.summary}
                        On the requested API head choose integrate for Developer APPROVE,
                        author for REQUEST CHANGES with concrete findings. Otherwise choose other.
                        """))
                .to("tack:decide?id=architect-verdict&lane=low-pass&choices=integrate,author,other")
                .choice()
                    .when(exchangeProperty("decision.architect-verdict.result").isEqualTo("integrate"))
                        .setHeader(TackHeaders.DECISION, body())
                        .to("direct:architect-focus-integration")
                    .when(exchangeProperty("decision.architect-verdict.result").isEqualTo("author"))
                        .to("direct:architect-focus-author")
                .end();

        from("direct:architect-focus-publication")
                .routeId("architect-focus-publication")
                .to("direct:architect-check-publication")
                .filter(and(exchangeProperty("act.architect-publication.interrupted").isNotEqualTo(true),
                        exchangeProperty("act.architect-publication.outcome").isEqualTo("PARTIAL")))
                    .delay(30000)
                    .to("direct:architect-check-publication")
                .end();

        from("direct:architect-check-publication")
                .routeId("architect-check-publication")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Read-only verification. Resuming confirmed merged wiring? Check its PipelineRun
                        first in the known development namespace. Reuse verified repository and PR
                        locators. Otherwise check the API PR first. An open authored PR ends this
                        check immediately. Report its head and missing review or integration. An empty
                        draft needs contract work. Open System wiring needs integration after API merge.
                        Never use the shell to change Git or call the SCM write API here. Only integration
                        merges PRs. Only the Registry comparison below needs a shell.
                        Match each locally owned API to a Component that lists it in providesApis.
                        Type service, repository names and consumesApis cannot establish ownership.
                        For any unmatched local API target its provider first. Then consider other
                        planned boundaries. Exclude externally served APIs and Component builds.
                        Reuse an exact, byte-verified publication for an unchanged API merge.
                        For new or uncertain versions verify the needed API publications now.
                        Resolve the development namespace from System and Domain namespaceSuffix.
                        Use resources_list with apiVersion tekton.dev/v1, kind PipelineRun or
                        TaskRun and explicit namespace. A 403 without namespace was cluster-wide.
                        Correct the scope before diagnosing access. No run yet following wiring,
                        or Registry 404 before publication completed, means pending.
                        Never sleep in the sandbox or poll within this activity. Confirm Spectral,
                        Registry publication and Microcks import. Pending: return run name and resume after wait.
                        Failed: return exact failure. Only after success use sandbox_exec for publication proof.
                        Read schema-registry-group-id and schema-registry-artifact-id in each API catalog-info.yaml.
                        Compare that commit's specification.yaml with its exact published bytes using
                        the publication profile guidance. Report the full Git revision from command output.
                        Include the verified development namespace and clone TaskRun name in the summary
                        alongside each API ref, repository, PR, clone COMMIT, published version and
                        comparison. In the summary map each existing Component to its responsibility,
                        provided and consumed APIs. Name one uncovered role and its verified pins,
                        or report that all roles are covered. A PR head is not a publication.
                        SUCCEEDED for a ready target even when verification made no writes.
                        PARTIAL only for publication in flight after merged wiring. NOOP for pending
                        review or no missing target. BLOCKED for failed or unverifiable publication.
                        """))
                .to("tack:act?id=architect-publication&toolProfile=" + DeveloperHubToolProfile.PUBLICATION)
                .filter(and(exchangeProperty("act.architect-publication.interrupted").isNotEqualTo(true),
                        exchangeProperty("act.architect-publication.outcome").isEqualTo("SUCCEEDED")))
                    .setHeader(TackHeaders.PROMPT, simple("""
                            Current publication evidence: ${exchangeProperty.act.architect-publication.summary}
                            Does a distinct responsibility still need its own Component?
                            - covered: the current check found no gap. Reuse a scaffold even if
                              it lacks implementation or a Story still lacks an owner.
                            - provider: a locally owned API lacks an implementing Component.
                            - caller: a distinct client needs a repository and the provider is known.
                              Compare existing consumers by purpose, regardless of name.
                            - hold: evidence conflicts, wiring is pending or a required pin is missing.
                            Use the current check over older plans. Identify the role and API in your reason.
                            """))
                    .to("tack:decide?id=architect-component-gap&choices=covered,provider,caller,hold")
                    .filter(exchangeProperty("decision.architect-component-gap.result").in("provider", "caller"))
                        .setHeader(TackHeaders.DECISION, body())
                        .to("direct:architect-submit-component")
                    .end()
                .end();

        from("direct:architect-submit-component")
                .routeId("architect-submit-component")
                .setHeader(TackHeaders.THOUGHT_PURPOSE, constant("""
                        One Component submission and its outcome. Keep the API refs, clone commits and the
                        exact taskId from execute-template through the task check. Report the repository
                        and wiring or the failed step and changed prerequisite.
                        """))
                .to("tack:thought-enter?name=architect-component&maxTokens=850")
                .setHeader(TackHeaders.PROMPT, simple("""
                        Last publication check: ${exchangeProperty.act.architect-publication.summary}
                        Reuse only matching verified API versions. Publication owns the Tekton
                        and Registry checks. Component deployment is downstream of this task.
                        Submit only the selected ${exchangeProperty.decision.architect-component-gap.result}.
                        If existing wiring or a pending task covers that responsibility, return NOOP.
                        Read the System, exact API entities and template metadata once. A catalog
                        owner differing from the verified API publication is BLOCKED. Report both
                        sources and stop. Check pending wiring and repositories. Choose a componentName for
                        that responsibility and verify its availability in the catalog.
                        Require separate verified publication receipts for every API. If missing, return the missing
                        API and next stage without submitting anything.
                        Submit component-golden-path with componentName, description, systemRef,
                        implementationProfile="quarkus-camel-openapi" and quarkusBuildTarget="jvm".
                        For provider set implementsApi=true, apiRef and providedApiVersion.
                        For caller set implementsApi=false and omit both top-level API fields.
                        In either case list only the APIs it calls in consumedApis, with
                        entries {"apiRef":"api:default/<dependency>","version":"<that dependency's clone COMMIT>"}.
                        Copy the full version from the matching verified publication. Cross-check
                        the exact SHA against the API PR merge commit or an existing Component's
                        pinned dependency for that API in pom.xml. Neither source proves publication
                        on its own. If absent or inconsistent, return to publication without submitting.
                        Leave consumedApis empty when there are no dependencies.
                        End this activity on the execute-template reply. Return SUCCEEDED with
                        taskId, name and API pins. A Scaffolder task is in Developer Hub.
                        The next activity checks it and merges wiring. Never submit twice.
                        """))
                .to("tack:act?id=architect-provider&toolProfile=" + DeveloperHubToolProfile.PROVIDER)
                .removeProperty("act.architect-task.outcome")
                .filter(or(exchangeProperty("act.architect-provider.outcome").isEqualTo("SUCCEEDED"),
                        exchangeProperty("act.architect-provider.interrupted").isEqualTo(true)))
                    .to("direct:architect-observe-submission")
                .end()
                .to("tack:thought-exit?name=architect-component")
                .filter(exchangeProperty("act.architect-task.outcome").isEqualTo("SUCCEEDED"))
                    .setHeader(TackHeaders.PROMPT, simple("""
                            Component result: ${exchangeProperty.act.architect-task.summary}
                            For verified merged wiring, give PM and DEV the newly available behavior,
                            Component and exact source URL once in the private mission channel.
                            Distinguish a place to implement from a working release. Skip duplicates.
                            """))
                    .to("tack:act?id=architect-component-handoff&toolProfile=" + TeamChatToolProfile.ID)
                    .to("direct:architect-check-queue")
                    .filter(and(exchangeProperty("act.architect-refresh.interrupted").isNotEqualTo(true),
                            exchangeProperty("act.architect-refresh.outcome").isEqualTo("NOOP")))
                        .to("direct:architect-check-coverage")
                    .end()
                .end();

        from("direct:architect-focus-reconcile")
                .routeId("architect-focus-reconcile")
                .to("direct:engineering-reconcile-assignment")
                .filter(exchangeProperty("act.engineering-story-reconcile.outcome").in("SUCCEEDED", "BLOCKED", "FAILED"))
                    .to("direct:architect-awareness")
                .end();

        from("direct:architect-focus-implementation")
                .routeId("architect-focus-implementation")
                .to("direct:architect-check-queue")
                .filter(and(exchangeProperty("act.architect-refresh.interrupted").isNotEqualTo(true),
                        exchangeProperty("act.architect-refresh.outcome").isEqualTo("NOOP")))
                    .to("direct:architect-assignment")
                .end();

        from("direct:architect-assignment")
                .routeId("architect-assignment")
                .setHeader(TackHeaders.THOUGHT_PURPOSE, constant("""
                        One assigned Story or Defect. Keep its exact ticket and title paired with the parent outcome,
                        the concrete acceptance criteria, and which are proven or still open. Preserve branch, PR and blockers.
                        """))
                .to("tack:thought-enter?name=architect-implementation-focus&maxTokens=500")
                .to("direct:architect-implementation")
                .to("tack:thought-exit?name=architect-implementation-focus");

        from("direct:architect-implementation")
                .routeId("architect-implementation")
                .setHeader(TackHeaders.PROMPT, constant("""
                        List your in-progress and to-do assignments by projectId, whoami assigneeId
                        and status. Prefer an assigned repair or a focused architectural investigation.
                        Leave ordinary feature development with DEV. If the proposed change needs a
                        long coding session, ask PM on the ticket to split it before claiming it.
                        Verify get_task still names you and the work is ready. An unassigned, planned
                        or other owner's item is never yours to claim. QA owns System tests,
                        including harness repairs. Skip items awaiting QA retest.
                        Check labels, the in-progress parent Epic and actual prerequisites.
                        A to-do Epic is future work. Report a misrouted ticket to PM without changes.
                        Claim only your own eligible to-do item with update_task_status.
                        Return the verified in-progress taskId, ticket, assignee, outcome, repository,
                        criteria and validation target. Otherwise return NOOP.
                        """))
                .to("tack:act?id=architect-work-select&toolProfile=" + EngineeringWorkToolProfile.ID)
                .setHeader(TackHeaders.PROMPT, constant("""
                        Choose repair for a claimed runtime failure that still needs diagnosis.
                        Choose implementation for a bounded change or to resume a diagnosed repair.
                        A repair assignment needs a fix even when someone suggested a deployment issue.
                        Choose investigation only when findings alone satisfy the assignment.
                        Choose none for unclear scope, ownership or a needed split.
                        """))
                .to("tack:decide?id=architect-work-kind&lane=low-pass&choices=investigation,implementation,repair,none")
                .filter(exchangeProperty("decision.architect-work-kind.result").in("investigation", "implementation", "repair"))
                    // This assignment may stop before packaging or be an investigation.
                    .removeProperty("act.architect-package.outcome")
                    .toD("direct:architect-work-${exchangeProperty.decision.architect-work-kind.result}")
                    .setHeader(TackHeaders.PROMPT, constant("""
                            Record the selected diagnosis, investigation or packaging result on your ticket only.
                            Leave closed, archived or reassigned work unchanged. For a matching validated
                            PR record repository, number, head and coverage. Move the ticket to in-review.
                            Report mismatches to PM and leave unfinished work in-progress. A completed
                            investigation with verified findings as its sole deliverable can go to done.
                            """))
                    .to("tack:act?id=architect-work-evidence&toolProfile=" + EngineeringWorkToolProfile.HANDOFF)
                    .choice()
                        .when(and(exchangeProperty("act.architect-package.outcome").isEqualTo("SUCCEEDED"),
                                exchangeProperty("act.architect-package.interrupted").isNotEqualTo(true)))
                            .to("direct:architect-focus-integration")
                        // A failed validation or interrupted edit can outlast a teammate's handoff.
                        .otherwise()
                            .to("direct:architect-check-queue")
                    .end()
                .end();

        from("direct:architect-work-investigation")
                .routeId("architect-work-investigation")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Inspect the source boundaries, contracts and related tasks relevant to the selected technical
                        question. Return verified findings and dependency implications for PM, including unresolved
                        product questions. Use source and task reads to answer the investigation.
                        """))
                .to("tack:act?id=architect-topology-investigation&toolProfile=" + WorkspaceReadonlyToolProfile.ID);

        from("direct:architect-work-repair")
                .routeId("architect-work-repair")
                .to("direct:engineering-diagnose")
                .filter(and(exchangeProperty("act.engineering-diagnosis.interrupted").isNotEqualTo(true),
                        exchangeProperty("act.engineering-diagnosis.outcome").isEqualTo("SUCCEEDED")))
                    .to("direct:architect-work-implementation")
                .end();

        from("direct:architect-work-implementation")
                .routeId("architect-work-implementation")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Work in the selected ticket's repository only. Verify ownership, branch
                        and unfinished work. Solve one testable behavior. Keep necessary wiring
                        with the interaction it enables. Hand other repositories to their owners.
                        A starter has no working interaction yet. For a client, exercise its entry
                        against a local fixture of the published API and assert the rendered result.
                        Resume unfinished edits from the diff and last check. Run a focused test.
                        Fix the first failure and retest. If still blocked, name the missing
                        observation. Preserve the checkout, branch, edits, result and next action. Leave full
                        validation, commit and PR to the next activities.
                        """))
                .to("tack:act?id=architect-implementation-step&toolProfile=" + ArchitectSourceControlWriteToolProfile.ID)
                .filter(and(exchangeProperty("act.architect-implementation-step.interrupted").isNotEqualTo(true),
                        exchangeProperty("act.architect-implementation-step.outcome").in("SUCCEEDED", "PARTIAL")))
                    .to("direct:architect-verify")
                    .filter(and(exchangeProperty("act.architect-validation-step.outcome").isEqualTo("SUCCEEDED"),
                            exchangeProperty("act.architect-validation-step.interrupted").isNotEqualTo(true)))
                        .to("direct:architect-package")
                    .end()
                .end();

        from("direct:architect-verify")
                .routeId("architect-verify")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Recheck the live assignment before validation. Inspect status and the last
                        command first. Fix the concrete failure or missing assertion, then check the
                        affected behavior. For a UI exercise rendered interactions and the actual proxy
                        request including credentials and query parameters with an isolated fixture.
                        Report the runtime client URL and the actual provider Service and port. Repair a
                        mismatch before committing. Keep fixture settings confined to tests.
                        For Maven run clean verify. For a guide check its references. Commit only validated
                        edits locally. Return commit, diff scope, counts and gaps. Report success only for
                        the validated local change. Do not push here.
                        """))
                .to("tack:act?id=architect-validation-step&toolProfile=" + ArchitectSourceControlWriteToolProfile.ID);

        from("direct:architect-package")
                .routeId("architect-package")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Reread the live task. Match the validated commit and diff to its assignment, branch and clean
                        checkout. With gaps, unverified changes or a changed head stop and report the issue.
                        Otherwise push this commit and open or update the existing upstream PR. Verify the
                        actual head and base. Return SUCCEEDED with the repository, PR number, head,
                        ticket, covered behavior and test receipt only for that verified handoff.
                        Do not merge here.
                        """))
                .to("tack:act?id=architect-package&toolProfile=" + ArchitectSourceControlWriteToolProfile.ID);

        from("direct:architect-focus-integration")
                .routeId("architect-focus-integration")
                .to("direct:architect-review")
                .filter(exchangeProperty("decision.architect-merge-followup.result").isEqualTo("publication"))
                    .to("direct:architect-focus-publication")
                .end();

        from("direct:architect-review")
                .routeId("architect-review")
                .setHeader(TackHeaders.THOUGHT_PURPOSE, constant("""
                        Keep the next waiting review visible by repository and number.
                        Review critical behavior end to end. For UI changes inspect what the actual client
                        receives, including bundled data. For test changes compare assertions with their
                        stated coverage. Request a specific correction if a prohibited outcome would pass.
                        Resolve one review and its related wiring. Preserve exact selected SCM owner/repo/PR, linked Kaneo
                        work, head/base, mergeability, validation evidence, and any concrete blocker across selection,
                        conflict recovery, and final merge. Exact locators are the most important memory in this scope.
                        """))
                .to("tack:thought-enter?name=architect-integration-focus&maxTokens=850")
                .to("direct:architect-integration")
                .to("tack:thought-exit?name=architect-integration-focus");

        from("direct:architect-integration")
                .routeId("architect-integration")
                .removeProperty("decision.architect-merge-followup.result")
                .setHeader(TackHeaders.PROMPT, constant("""
                        First match the target to the exact System named in the mission. Check the
                        catalog-info.yaml name for a System, spec.system for a Component or API, or the
                        activation path for a Domain PR. A mismatch ends this review without writes.
                        Check for teammate handoffs since checkout. Prefer PRs unblocking delivery,
                        then the oldest eligible handoff before your own independent work. Include
                        System tests and documentation. For stacked changes integrate the
                        base first and refresh the remaining diff. Skip closed PRs and unchanged holds. This activity has merge tools even when observation
                        reported no write access. Check related System API wiring immediately after API merge.
                        When a different repo is blocked, handle independent ready PRs first.
                        Include platform-generated Domain and System wiring PRs and team-authored PRs. Inspect which
                        repository and environment a generated change affects before merging. A PR that first adds a
                        deployable Component must come from its Component golden path and use its published, authored contract.
                        Hold handwritten provisioning substitutes and record the missing platform prerequisite.
                        Check that the receiving repository owns the changed behavior. Redirect application code
                        submitted to a contract or configuration repository to its owning Component.
                        A client-only Component consumes the published API without providing its own. Review the oldest
                        safe PRs first and keep independent changes moving when another PR needs work.

                        For each candidate, fresh-read the exact owner/repo/PR and linked Kaneo work needed to verify:
                        intended base, current head/base, mergeability/conflicts, credible validation, acceptance scope,
                        and applicable repository requirements. Return withdrawn work to its author without
                        merging. Compare each changed operation with its pinned contract, including
                        failures, media types and closed schemas. Hold this PR for a mismatch even
                        if its author called it deferred. A review note cannot amend a contract.
                        Require HTTP read-back for required reads. For public links verify the
                        deployed origin and that tests use the returned URL intact. Hold a rebuilt
                        test URL, loopback public link or mocked required read. Unrelated operations may remain mocked.
                        Tests calling a local peer must start a fixture for the clean build pod.
                        For a client verify the runtime target at this head, even when the default host
                        is unchanged in the diff. Return a confirmed mismatch to the client owner.
                        Coach the author on material design or test gaps and identify follow-up for design.
                        Review System docs for accuracy and working links. Merge useful QA foundations
                        in the System before implementation with offline checks. Do not require the future
                        deployed behavior for that PR. QA contributes tests only to System. Review
                        concurrency claims against actual execution: synchronous curl calls
                        in Promise.all are serial. Merge valid coverage before Test closure. Other Tests awaiting
                        another Component are independent of this PR.
                        Apply actual CI and approval requirements and let the repository host
                        enforce repository policy.
                        Review your own initial API against the Epic and base specification.
                        For revisions follow the independent review procedure in the tool guidance.
                        Confirm the local Spectral receipt for this head. Incorrect counts require correction
                        in contract work. Warnings alone do not block.
                        After merge confirm main contains the authored paths, then merge the matching System
                        API wiring PR. Publication waits for wiring. Never wait for publication before wiring.
                        Own integration for your own Component PRs too. Check actual required approvals.
                        QA owns System regression coverage. A pending System test alone need not block
                        a Component fix. Inspect diff and test evidence. CI with zero checks
                        proves nothing. When no check is required, do not wait for a post-merge build. If eligible,
                        merge now. Use a head precondition where supported. Verify the merge and preserve its exact
                        commit and remaining deployment checks for the lifecycle owner.
                        Re-read the merged PR. Distinguish the original head, any updated head and merge_commit_sha.
                        Return the exact merge and next PR. API wiring triggers publication checks. Hand off to DEV
                        only after the distinct Component task creates a service repository and wiring merges.

                        Skip unsafe candidates and record concise blocker evidence. If one remaining candidate needs a
                        concrete source-level conflict recovery or small integration patch that does not require product
                        judgment, preserve its exact owner/repo/PR locator for the follow-up recovery decision. Do not
                        require a Kaneo in-review transition, Director approval, QA "green", review-ready phrases,
                        or chat handoffs. If a merge is rejected, record the exact repository rejection. Exit after this review.
                        """))
                .to("tack:act?id=architect-integration-batch&toolProfile=" + IntegrationToolProfile.ID)
                .filter(exchangeProperty("act.architect-integration-batch.outcome").isNotEqualTo("NOOP"))
                    .setHeader(TackHeaders.PROMPT, simple("""
                            Integration result: ${exchangeProperty.act.architect-integration-batch.summary}
                            publication: reviewed contract and its System API wiring have merged.
                            A triggered build still requires verification. The next activity supplies those tools.
                            recover: a specific PR needs safe source conflict repair without product or QA judgment.
                            other: anything else, including a docs, tests or implementation merge alone.
                            """))
                    .to("tack:decide?id=architect-merge-followup&choices=publication,recover,other")
                .end()
                .choice()
                    .when(exchangeProperty("decision.architect-merge-followup.result").isEqualTo("recover"))
                        .setHeader(TackHeaders.PROMPT, constant("""
                                Recover only the exact preserved PR against its current intended base. Resolve the concrete
                                conflict/integration incompatibility, preserve product behavior, rerun relevant validation,
                                commit/push to the same branch, and reuse the same PR. If resolution requires product
                                judgment, do not guess; stop with the exact question for PO. The next integration batch
                                will fresh-read and merge it when safe.
                                """))
                        .to("tack:act?id=architect-conflict-recovery&toolProfile="
                                + ArchitectSourceControlWriteToolProfile.ID)
                .end();

        from("direct:architect-focus-coordination")
                .routeId("architect-focus-coordination")
                .to("direct:architect-awareness");

        from("direct:architect-awareness")
                .routeId("architect-awareness")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Use the current-mission shared channel for ordinary team coordination. Send/reply once only when
                        repository architecture, integration result, conflict, product question, QA finding, or DEV unblock
                        will help another routine act sooner. Route unresolved intended behavior to PO with technical evidence.
                        An API repository cannot receive provider code. If a Component is missing, take ownership of
                        provisioning it through publication next. Never declare an API merge alone ready.
                        Chat is awareness only and never establishes merge authority
                        or an approval gate. Missing channel access is onboarding work, not a reason
                        to use a DM. Avoid generic status.
                        """))
                .to("tack:act?id=architect-awareness&toolProfile=" + TeamChatToolProfile.ID);

        from("direct:architect-focus-complete")
                .routeId("architect-focus-complete")
                .choice()
                    .when(exchange -> ProductOwnerRoutine.activeForMission(runs, exchange.getProperty("agentRun",
                            AgentRun.class).missionId()))
                        .to("direct:architect-focus-secondary")
                    .otherwise()
                        .setProperty("decision.architect-mission-complete.result", constant("yes"))
                .end();

        from("direct:architect-check-coverage")
                .routeId("architect-check-coverage")
                .setHeader(TackHeaders.PROMPT, constant("""
                        First account for each locally authored API. If you cannot name a wired
                        provider, return the missing implementation and its verified publication
                        now, even if every client exists. Otherwise check the first journey with
                        one list_tasks. Identify its first uncovered action or existing owner and
                        your own open assignments. Component rollout is independent of this check.
                        Treat proposed names as intent. Provisioning will verify them in the catalog.
                        """))
                .to("tack:act?id=architect-coverage&toolProfile=" + WorkspaceReadonlyToolProfile.BACKLOG_ID);

        from("direct:architect-focus-secondary")
                .routeId("architect-focus-secondary")
                .setHeader(TackHeaders.PROMPT, constant(REVIEW_OWNERSHIP + """
                        A newly eligible review takes precedence over secondary work. Check your
                        merged assignments before beginning a new edit or handbook work.
                        - publication: a planned Component is missing and its API wiring has merged.
                        - integration: any unreviewed PR, new verdict, unhandled feedback or eligible merge.
                        - reconcile: your merged assignment needs release verification or closure.
                        - implementation: a short independent technical assignment after integration and provisioning.
                        - design: update a missing or stale maintainer guide, test a concrete assumption
                          or turn a newly identified recovery risk into a technical recommendation.
                        - coordination: an engineer needs an answer or PM needs the existing UI owner.
                        - feedback: check a pending verdict on a revision to an established API.
                        - wait: only other external dependencies remain. Name one and what will change.
                        Leave cosmetic cleanup for the next relevant edit. Skip unchanged review holds.
                        """))
                .to("tack:decide?id=architect-capacity&choices=publication,integration,reconcile,implementation,design,coordination,feedback,wait")
                .setHeader(TackHeaders.DECISION, body())
                .toD("direct:architect-focus-${exchangeProperty.decision.architect-capacity.result}");

        from("direct:architect-focus-wait")
                .routeId("architect-focus-wait")
                .delay(45000)
                .filter(and(exchangeProperty("act.architect-publication.interrupted").isNotEqualTo(true),
                        exchangeProperty("act.architect-publication.outcome").isEqualTo("PARTIAL")))
                    .to("direct:architect-check-publication")
                .end()
                .to("direct:architect-check-queue")
                .filter(and(exchangeProperty("act.architect-refresh.interrupted").isNotEqualTo(true),
                        exchangeProperty("act.architect-refresh.outcome").isEqualTo("NOOP"),
                        exchangeProperty("act.engineering-story-reconcile.outcome").isEqualTo("PARTIAL")))
                    .to("direct:engineering-reconcile-assignment")
                .end();

        from("direct:architect-check-queue")
                .routeId("architect-check-queue")
                .setHeader(TackHeaders.PROMPT, constant("""
                        List open PRs once per known mission repository. Include implementation PRs
                        regardless of Story assignee. Start with a reported handoff, then Components,
                        System and APIs. Use exact SCM names. Stop
                        on a new review, changed head or eligible merge. Skip unchanged holds
                        and wiring awaiting its contract. Return SUCCEEDED with owner, repo,
                        number and title. Integration checks the diff, validation and approvals.
                        With no review target, return NOOP with your next assignment or pending
                        prerequisite. Check only your own queue if unknown. A missing or rejected
                        repo locator needs refresh via the catalog. Return BLOCKED without
                        guessing a variation or claiming there are no PRs.
                        """))
                .to("tack:act?id=architect-refresh&lane=low-pass&toolProfile=" + WorkspaceReadonlyToolProfile.QUEUE_ID)
                .filter(and(exchangeProperty("act.architect-refresh.interrupted").isNotEqualTo(true),
                        exchangeProperty("act.architect-refresh.outcome").isEqualTo("SUCCEEDED")))
                    .to("direct:architect-focus-integration")
                .end();
    }
}
