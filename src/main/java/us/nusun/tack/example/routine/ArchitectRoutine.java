package us.nusun.tack.example.routine;

import jakarta.enterprise.context.ApplicationScoped;
import org.apache.camel.builder.RouteBuilder;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import us.nusun.tack.example.tool.ArchitectSourceControlWriteToolProfile;
import us.nusun.tack.example.tool.DeveloperHubToolProfile;
import us.nusun.tack.example.tool.EngineeringWorkToolProfile;
import us.nusun.tack.example.tool.IntegrationToolProfile;
import us.nusun.tack.example.tool.RepositoryWritingGuidance;
import us.nusun.tack.example.tool.SourceControlToolProfile;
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
                .subroutine("integration", "Resolve and integrate system/component pull requests.",
                        "direct:architect-focus-integration")
                .subroutine("implementation", "Execute assigned architecture-heavy engineering work.",
                        "direct:architect-focus-implementation")
                .defaultLane("high-pass")
                .withLaneBinding(LlmPassType.SYNTHESIS, "low-pass")
                .withLaneBinding(LlmPassType.CONSOLIDATION, "low-pass")
                .build();
    }

    // Keep the integration owner available while the product owner is still assessing delivery.
    static boolean productOwnerActive(AgentRunStore runs, String missionId) {
        return runs.runsByMission(missionId).stream().anyMatch(run ->
                ProductOwnerRoutine.ID.equals(run.routineId()) && run.subroutineId() == null
                        && AgentRunStore.isActiveStatus(run.status()));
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
                        Exact Kaneo workspace/project IDs and slug, authenticated user, Mattermost team/channel IDs, and SCM
                        system/component owner/repo pairs. Keep each PipelineRun paired with its observed build namespace
                        and preserve the published contract SHA. Keep implementation and deployment evidence, ticket scope,
                        PRs, and unfinished work.
                        """))
                .to("tack:thought-enter?name=architect-root&maxTokens=450")
                .setProperty("decision.architect-mission-complete.result", constant("no"))
                .loopDoWhile(exchangeProperty("decision.architect-mission-complete.result").isNotEqualTo("yes"))
                    .to("direct:architect-operate")
                .end()
                .to("tack:thought-exit?name=architect-root");

        from("direct:architect-operate")
                .routeId("architect-operate")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Choose exactly one highest-value Architect focus.
                        - platform: establish the System and publish its authored API contract. Use this focus while
                          publication is unverified and there is an advance to make or a check due. An accepted
                          System request with no observed activation PR calls for a scoped repository check.
                        - provider: provision a Component for a verified published contract, or finish its pending
                          wiring. Provisioning is complete when its implementation repo and merged wiring are verified.
                          Use this while a published API still needs a provider for product behavior. The stock Camel
                          starter serves mocks. A successful sample response proves only scaffolding.
                        - repository-architecture, when offered: repo structure or its validation path needs repair,
                          or an interface contract needs reconciliation with a recorded PO decision.
                        - reconcile: an ARCH task has a verified merge, its PR needs source changes, or new evidence
                          shows a completed Story still lacks required behavior.
                        - integration: any current-mission open PR can be safely merged, needs conflict recovery, or
                          needs a small integration adjustment. Own all merges. For your API PR require DEV's
                          independent Epic review of the exact head. For DEV and QA PRs perform the review yourself. When delivery prerequisites are ready, safe integration work
                          outranks new architecture implementation.
                        - implementation: an assigned architecture Story or Defect is actionable in its verified owning
                          repository. Application behavior belongs to the Developer in the provider Component.
                        - coordination: a fresh architecture/product/QA/developer question needs Architect judgment.
                        - complete: require the Product Owner's recorded acceptance of every required Epic and
                          closure of assigned work. While a provider Story or QA work is pending, stay available
                          to integrate their PRs. An empty PR list after provisioning calls for wait.
                        - wait: the mission is incomplete and the next useful action needs fresh external evidence.
                        For a new software delivery mission, platform work can start while PM sets up the project.
                        If the product interface already exists in source, diagnose publication before authoring anew.
                        When a pending GitOps change has just been checked, choose another useful focus or wait.
                        Choose implementation only for a verified assigned Story or Defect with an identified owner
                        repository and actionable scope. Choose exactly one value.
                        """))
                .to("tack:decide?id=architect-focus&lane=low-pass&choices="
                        + "platform,provider,repository-architecture,reconcile,integration,implementation,coordination,complete,wait")
                .filter(exchangeProperty("decision.architect-focus.result").in("integration", "repository-architecture"))
                    .setHeader(TackHeaders.DECISION, body())
                .end()
                .toD("direct:architect-focus-${exchangeProperty.decision.architect-focus.result}");

        from("direct:architect-orientation")
                .routeId("architect-orientation")
                .setHeader(TackHeaders.PROMPT, simple("""
                        For a pending API PR check the Epic for the Developer's review of that PR head.
                        For pending API publication, read the PipelineRun in the API's verified build namespace.
                        Use its TaskRun for a missing source revision. Return the publication status and evidence
                        after that check, so the provider focus can proceed. Record a 403 as a denied read and retain
                        the exact namespace for the next check. For pending System activation, check the generated PR in the
                        Domain repository. For pending API or Component wiring, check the System repository.
                        Once the provider is established, start with open PRs in the affected repositories. A combined
                        status of pending with zero checks means no check has been recorded. Report the exact PR for
                        integration review, where applicable requirements are verified.
                        Use narrow queries for assigned work, runtime blockers, disputed closure, or a Product Owner
                        decision affecting the interface when they could change the next action. Report exact locators.
                        """))
                .to("tack:act?id=architect-orientation&toolProfile=" + WorkspaceReadonlyToolProfile.OBSERVATION_ID);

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
                        In Domain %s, advance one unresolved prerequisite from current evidence. Start from this product's
                        verified System. If none is known, choose a name that describes the product and look up that exact
                        System. If absent, fetch system-golden-path metadata, submit it in the admitted Domain, and retain
                        the receipt. After acceptance, check the Domain repository once for the generated System
                        activation PR. The exact Domain catalog entity with verbose=true exposes domain-org and domain-repo
                        under contract-first-idp.github.io/. Review its changes and merge when safe. If it is absent,
                        return the receipt and checked repository. Follow generated PRs in the repositories they link.
                        Before submitting a template, fetch metadata by its exact catalog name: system-golden-path
                        or openapi-specification-golden-path. Use that schema for retries.
                        If a step needs more guidance, read %s. If TechDocs is unavailable, query that catalog entity
                        for the documentation links in metadata.links and use the linked SCM repository and path.
                        Use the configured native Developer Hub and SCM identities for platform operations.
                        Review generated activation or wiring PRs in their actual repositories. The OpenAPI golden
                        path creates the API repository. Author specification.yaml with PO-approved behavior, unique
                        operationIds, request/response schemas, status codes and errors. Create a draft without
                        specificationFile and submit the document through an API PR. Include the Spectral receipt
                        for this commit. Request Developer review with the PR link and head in the verified
                        mission channel. Require an approving Developer review of this exact head in the Epic
                        comments before merging. If missing, return the PR link, head and review request and wait.
                        A changed head needs a new review. Address requested changes on the same PR.
                        Inspect main. Hold the System API wiring PR until the authored contract is merged and verified.
                        Empty paths are a draft even when lint succeeds. Author the complete document and run the
                        pinned Spectral command first. Diagnose only reported validation errors. Use the PR head's
                        local Spectral result for initial review.
                        When the status is pending with zero checks, verify actual required branch rules.
                        The publication PipelineRun can only start after the System wiring merges. Keep System
                        and API names short enough for the webhook DNS label.
                        When a current native observation shows that publication is still pending, return the receipt
                        and observed status. The Architect wait focus handles pacing.
                        Change source when a verified quality failure affects the published contract's source revision.
                        For tekton.dev/v1 reads use the System name plus the Domain build environment namespaceSuffix.
                        Confirm against the catalog build-namespace annotation if present. Retain the namespace
                        and exact PipelineRun together for the next pass. Record an access denial
                        against that namespace and refresh later. Use the failed TaskRun and owning quality rules to repair
                        a validation error.
                        %s
                        Confirm a successful API PipelineRun including validation, publication and Microcks import.
                        Use the clone TaskRun COMMIT as the Registry version. Confirm the matching artifact and
                        authored paths in Apicurio before provisioning. Retain group, artifact, SHA and source PR.
                        """.formatted(domain, platformDocumentation, contractPreflight)))
                .to("tack:act?id=architect-platform&toolProfile=" + DeveloperHubToolProfile.GOLDEN_PATHS);

        from("direct:architect-focus-provider")
                .routeId("architect-focus-provider")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Before submitting a new provider, require a successful publication PipelineRun and a
                        matching Apicurio download by clone COMMIT. A source SHA alone cannot prove publication.
                        If either receipt is missing, return to platform without submitting the Component.
                        Reuse a Component only when its catalog
                        relationship identifies this System and API. Reuse existing wiring for that Component.
                        Otherwise fetch component-golden-path metadata by exact name and choose a short name derived
                        from the product. Check that exact Component name in the default catalog namespace before
                        submission. Submit the native Quarkus Camel provider with componentName, description, systemRef,
                        implementationProfile="quarkus-camel-openapi", implementsApi=true, apiRef, and the exact
                        published SHA as providedApiVersion, quarkusBuildTarget="jvm" and consumedApis=[] unless
                        a dependency is required. Check the installed schema before submission. Never use latest for
                        a provided contract. Verify the combined webhook label el-<component>-<namespace> fits 63 characters.
                        After template acceptance, check once for the generated Component wiring PR in the System
                        repository. Review and merge the wiring when safe. The API PipelineRun establishes the contract
                        version. Track provider readiness using its own wiring and starter build. Once wiring is merged,
                        verify the implementation repo and hand it off with the pinned API version. Engineering can begin
                        while the starter builds.
                        Share references only in the channel whose purpose matches this Mission ID, or retain them in
                        thought. If the next step needs a Scaffolder task or build to finish, end this activity with the
                        exact receipt and next check. Leave provider implementation and tests to assigned engineering.
                        """))
                .to("tack:act?id=architect-provider&toolProfile=" + DeveloperHubToolProfile.PROVIDER);

        from("direct:architect-focus-reconcile")
                .routeId("architect-focus-reconcile")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Reconcile one ARCH-assigned Story or Defect using its exact SCM PR. Leave an open PR awaiting
                        merge in-review. Concrete feedback requiring implementation or unmerged closure returns the task
                        to in-progress. Before closing a Story after merge, read its current acceptance criteria and match
                        each to integrated behavior and relevant checks. Keep or return incomplete Stories to in-progress
                        with the exact gap. Return a merged Defect to in-progress for QA retest. Record exact merge/validation
                        evidence, and leave successful Defect closure to QA.
                        """))
                .to("tack:act?id=architect-story-reconcile&toolProfile=" + EngineeringWorkToolProfile.ID)
                .to("direct:architect-awareness");

        from("direct:architect-focus-implementation")
                .routeId("architect-focus-implementation")
                .setHeader(TackHeaders.THOUGHT_PURPOSE, constant("""
                        One assigned Story or Defect. Keep its exact ticket and title paired with the parent outcome,
                        the concrete acceptance criteria, and which are proven or still open. Preserve branch, PR and blockers.
                        """))
                .to("tack:thought-enter?name=architect-implementation-focus&maxTokens=500")
                .to("direct:architect-implementation")
                .to("direct:architect-awareness")
                .to("tack:thought-exit?name=architect-implementation-focus");

        from("direct:architect-implementation")
                .routeId("architect-implementation")
                .setProperty("decision.architect-has-work.result", constant("no"))
                .setHeader(TackHeaders.PROMPT, constant("""
                        Use your authenticated Kaneo user ID to list assigned in-progress and to-do tasks. Prioritize
                        actionable Defects before Stories, and in-progress before to-do within each kind. Skip in-review,
                        integration-only waits and Defects awaiting QA. Read the selected task and parent Epic. Report the ticket
                        and title with the parent outcome, concrete criteria, repository and validation target. Verify labels and
                        done incoming prerequisites. Claim one eligible architecture task with the dedicated status tool.
                        A runtime behavior ticket pointing to the API publication repository needs a corrected assignment.
                        Report that mismatch for PM and leave the task unclaimed. The first executable assigned Story can
                        start under a to-do Epic.
                        """))
                .to("tack:act?id=architect-work-select&toolProfile=" + EngineeringWorkToolProfile.ID)
                .setHeader(TackHeaders.PROMPT, constant("""
                        Is one valid ARCH-assigned engineering unit now selected in-progress with enough context to
                        implement? Answer yes or no.
                        """))
                .to("tack:decide?id=architect-has-work")
                .choice()
                    .when(exchangeProperty("decision.architect-has-work.result").isEqualTo("yes"))
                        .setHeader(TackHeaders.PROMPT, constant("""
                                Choose investigation for a selected Story explicitly asking a bounded technical or
                                topology question. Choose implementation for source delivery or defect repair.
                                """))
                        .to("tack:decide?id=architect-work-kind&choices=investigation,implementation")
                        .toD("direct:architect-work-${exchangeProperty.decision.architect-work-kind.result}")
                        .setHeader(TackHeaders.PROMPT, constant("""
                                Record exact owner/repo/PR, head and criteria demonstrated or still open on the selected task.
                                Move it to in-review when the open PR matches its stated task scope and has relevant validation.
                                Record a mismatch with the PR, required behavior and actual diff. Keep it in-progress and notify PM.
                                Reconcile after merge in the separate focus.
                                For an investigation, record verified findings for PM. A Story whose sole evidence
                                objective is fulfilled can be done without a PR.
                                """))
                        .to("tack:act?id=architect-work-evidence&toolProfile=" + EngineeringWorkToolProfile.ID)
                .end();

        from("direct:architect-work-investigation")
                .routeId("architect-work-investigation")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Inspect the source boundaries, contracts and related tasks relevant to the selected technical
                        question. Return verified findings and dependency implications for PM, including unresolved
                        product questions. Use source and task reads to answer the investigation.
                        """))
                .to("tack:act?id=architect-topology-investigation&toolProfile=" + WorkspaceReadonlyToolProfile.ID);

        from("direct:architect-work-implementation")
                .routeId("architect-work-implementation")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Before editing, use get_task on the selected task ID. Verify its ticket, title and concrete criteria
                        against the parent outcome in thought. Route conflicting or missing scope to PM/PO.
                        An API contract Story belongs in its scaffolded API repository. Work there and verify the
                        authored revision in the Registry before reporting delivery. Repair a failed quality gate there.
                        %s
                        Provider business behavior belongs to DEV. Do not edit it to close an architecture Story.
                        Use the Component golden path for a new provider and keep its generated delivery configuration.
                        Implement one coherent slice of those criteria and reuse the task branch/PR. Before pushing,
                        compare the diff and behavioral checks to the criteria. In the PR, state which criteria the current
                        head demonstrates and which remain open. Correct or accurately re-scope a mismatched PR; otherwise hold it.
                        """.formatted(contractPreflight)))
                .to("tack:act?id=architect-implementation-step&toolProfile=" + ArchitectSourceControlWriteToolProfile.ID)
                .setHeader(TackHeaders.PROMPT, constant("""
                        Check the exact branch/head and SCM PR state. Compare the diff and checks that actually ran with
                        the selected ticket's criteria, naming any mismatch or remaining gap.
                        """))
                .to("tack:act?id=architect-validation-step&toolProfile=" + SourceControlToolProfile.ID);

        from("direct:architect-focus-integration")
                .routeId("architect-focus-integration")
                .setHeader(TackHeaders.THOUGHT_PURPOSE, constant("""
                        Drain the current integration queue. Preserve exact selected SCM owner/repo/PR, linked Kaneo
                        work, head/base, mergeability, validation evidence, and any concrete blocker across selection,
                        conflict recovery, and final merge. Exact locators are the most important memory in this scope.
                        """))
                .to("tack:thought-enter?name=architect-integration-focus&maxTokens=550")
                .to("direct:architect-integration-focus")
                .filter(or(exchangeProperty("architectIntegrationIterations").isGreaterThan(1),
                        exchangeProperty("act.architect-integration-batch.outcome").isNotEqualTo("NOOP")))
                    .to("direct:architect-awareness")
                .end()
                .to("tack:thought-exit?name=architect-integration-focus");

        from("direct:architect-integration-focus")
                .routeId("architect-integration-focus")
                .setProperty("architectIntegrationIterations", constant(0))
                .loopDoWhile(and(exchangeProperty("architectIntegrationIterations").isLessThan(4),
                        or(exchangeProperty("architectIntegrationIterations").isEqualTo(0),
                            or(exchangeProperty("act.architect-integration-batch.durableProgress").isEqualTo(true),
                               exchangeProperty("act.architect-conflict-recovery.durableProgress").isEqualTo(true)))))
                    .setProperty("architectIntegrationIterations",
                            simple("${exchangeProperty.architectIntegrationIterations}++", Integer.class))
                    .to("direct:architect-integration")
                .end();

        from("direct:architect-integration")
                .routeId("architect-integration")
                .setProperty("decision.architect-needs-conflict-recovery.result", constant("no"))
                .setProperty("act.architect-integration-batch.durableProgress", constant(false))
                .setProperty("act.architect-conflict-recovery.durableProgress", constant(false))
                .setHeader(TackHeaders.PROMPT, constant("""
                        Drain the current open integration queue across the known current-mission repositories in this act.
                        Include platform-generated Domain and System wiring PRs and team-authored PRs. Inspect which
                        repository and environment a generated change affects before merging. A PR that first adds a
                        deployable Component must come from its Component golden path and use its published, authored contract.
                        Hold handwritten provisioning substitutes and record the missing platform prerequisite.
                        Check that the receiving repository owns the changed behavior. Redirect application code
                        submitted to a contract or configuration repository to its owning provider. Review the oldest
                        safe PRs first and keep independent changes moving when another PR needs work.

                        For each candidate, fresh-read the exact owner/repo/PR and linked Kaneo work needed to verify:
                        intended base, current head/base, mergeability/conflicts, credible validation, acceptance scope,
                        and applicable repository requirements. For provider code check tests against the pinned
                        contract, including response media types and closed request schemas. Return gaps to the author.
                        Apply actual CI and approval requirements and let the repository host
                        enforce repository policy.
                        For an Architect-authored API PR verify the approving Developer review on the mission
                        Epic covering this exact head and the local Spectral result. Check for requested changes.
                        For DEV or QA code you are the reviewer. Inspect diff and test evidence. CI with zero checks
                        proves nothing. When no check is required, do not wait for a post-merge build. If eligible,
                        merge now. Use a head precondition where supported. Verify the merge and preserve its exact
                        commit and any unfulfilled criteria for the lifecycle owner.
                        Continue to the next candidate in the same act. For another PR in the same repository, refresh
                        its PR/base state before deciding. QA test-code PRs in the system repository are first-class.

                        Skip unsafe candidates and record concise blocker evidence. If one remaining candidate needs a
                        concrete source-level conflict recovery or small integration patch that does not require product
                        judgment, preserve its exact owner/repo/PR locator for the follow-up recovery decision. Do not
                        require a Kaneo in-review transition, Director approval, QA "green", review-ready phrases,
                        or chat handoffs. If a merge is rejected, record the exact repository rejection. Continue until no
                        immediately safe candidate remains or the tool budget is reached.
                        """))
                .to("tack:act?id=architect-integration-batch&toolProfile=" + IntegrationToolProfile.ID)
                .filter(exchangeProperty("act.architect-integration-batch.outcome").isNotEqualTo("NOOP"))
                    .setHeader(TackHeaders.PROMPT, constant("""
                            Did the batch leave a current PR with a concrete source-level conflict or small integration patch
                            that Architect can safely repair without a product/QA judgment? Answer yes only when the batch
                            preserved an exact owner/repo/PR locator and concrete recovery evidence.
                            """))
                    .to("tack:decide?id=architect-needs-conflict-recovery")
                .end()
                .choice()
                    .when(exchangeProperty("decision.architect-needs-conflict-recovery.result").isEqualTo("yes"))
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
                        Chat is awareness only and never establishes merge authority
                        or an approval gate. Missing channel access is onboarding work, not a reason
                        to use a DM. Avoid generic status.
                        """))
                .to("tack:act?id=architect-awareness&toolProfile=" + TeamChatToolProfile.ID);

        from("direct:architect-focus-complete")
                .routeId("architect-focus-complete")
                .choice()
                    .when(exchange -> productOwnerActive(runs, exchange.getProperty("agentRun",
                            AgentRun.class).missionId()))
                        .to("direct:architect-focus-wait")
                    .otherwise()
                        .setProperty("decision.architect-mission-complete.result", constant("yes"))
                .end();

        from("direct:architect-focus-wait")
                .routeId("architect-focus-wait")
                .delay(120000)
                .to("direct:architect-orientation");
    }
}
