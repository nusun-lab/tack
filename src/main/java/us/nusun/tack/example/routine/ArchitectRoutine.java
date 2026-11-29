package us.nusun.tack.example.routine;

import jakarta.enterprise.context.ApplicationScoped;
import org.apache.camel.builder.RouteBuilder;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import us.nusun.tack.example.tool.ArchitectSourceControlWriteToolProfile;
import us.nusun.tack.example.tool.ContractFirstScope;
import us.nusun.tack.example.tool.ContractFirstApiSubmission;
import us.nusun.tack.example.tool.ContractFirstGitHandoff;
import us.nusun.tack.example.tool.ContractFirstSandboxAccess;
import us.nusun.tack.example.tool.DeveloperHubToolProfile;
import us.nusun.tack.example.tool.GoldenPathArguments;
import us.nusun.tack.example.tool.OpenShiftObservationToolProfile;
import us.nusun.tack.example.tool.EngineeringWorkToolProfile;
import us.nusun.tack.example.tool.IntegrationToolProfile;
import us.nusun.tack.example.tool.SourceControlToolProfile;
import us.nusun.tack.example.tool.TeamChatToolProfile;
import us.nusun.tack.example.tool.WorkspaceReadonlyToolProfile;
import us.nusun.tack.framework.routine.RoutineProvider;
import us.nusun.tack.framework.inference.LlmPassType;
import us.nusun.tack.framework.routine.RoutineDefinition;
import us.nusun.tack.framework.routine.TackHeaders;

import java.util.List;

import static org.apache.camel.builder.PredicateBuilder.and;
import static org.apache.camel.builder.PredicateBuilder.or;

@ApplicationScoped
public class ArchitectRoutine extends RouteBuilder implements RoutineProvider {
    public static final String ID = "software-team/architect";

    private final ContractFirstScope platformScope;
    private final boolean goldenPathExecutionEnabled;
    private final ContractFirstGitHandoff gitHandoff;
    private final ContractFirstSandboxAccess sandboxAccess;
    private final GoldenPathArguments goldenPaths;
    private final ContractFirstApiSubmission apiSubmission;

    public ArchitectRoutine(ContractFirstScope platformScope, ContractFirstGitHandoff gitHandoff,
                            ContractFirstSandboxAccess sandboxAccess, GoldenPathArguments goldenPaths,
                            ContractFirstApiSubmission apiSubmission,
                            @ConfigProperty(name = "agent.cf-idp.golden-path-execution-enabled")
                            boolean goldenPathExecutionEnabled) {
        this.platformScope = platformScope;
        this.gitHandoff = gitHandoff;
        this.sandboxAccess = sandboxAccess;
        this.goldenPaths = goldenPaths;
        this.apiSubmission = apiSubmission;
        this.goldenPathExecutionEnabled = goldenPathExecutionEnabled;
    }

    @Override
    public List<RoutineDefinition> routines() {
        return List.of(routine());
    }

    public RoutineDefinition routine() {
        return RoutineDefinition.builder(ID)
                .name("Architect")
                .main("Make architecture concrete through repositories, implementation, and integration.",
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

    @Override
    public void configure() {
        from("direct:architect-platform-discovery")
                .routeId("architect-platform-discovery")
                .setHeader(TackHeaders.THOUGHT_PURPOSE, constant("""
                        Exact Developer Hub entity references and originating Gitea revisions,
                        OpenShift dev namespace, observed workloads and builds, and missing prerequisites.
                        """))
                .to("tack:thought-enter?name=contract-first-platform&maxTokens=850")
                .to("direct:architect-catalog-discovery")
                .setHeader(TackHeaders.PROMPT, simple("""
                        Observe the System's dev namespace ${exchangeProperty.cfIdpSystem}-dev through OpenShift MCP. Use resources_list with
                        apiVersion apps/v1 and kind Deployment, then tekton.dev/v1 and kind PipelineRun. Use the exact
                        namespace on each request. Record real names and statuses, including empty result sets.
                        Preserve the catalog references and clearly identify any missing deployment or build evidence.
                        """))
                .to("tack:act?id=architect-runtime-observation&toolProfile=" + OpenShiftObservationToolProfile.ID)
                .to("tack:thought-exit?name=contract-first-platform");

        from("direct:architect-catalog-discovery")
                .routeId("architect-catalog-discovery")
                .setProperty("cfIdpSystem", method(platformScope, "system"))
                .setHeader(TackHeaders.PROMPT, simple("""
                        Use Developer Hub MCP to read Domain agent, Resource lab and System ${exchangeProperty.cfIdpSystem}. Query each by exact
                        kind and name, with verbose=true to recover relationships and repository URLs. Discover Template
                        system-golden-path, openapi-specification-golden-path and component-golden-path by their exact
                        names. Use each entity's managed-by-location to identify the cf-idp-lab template from Gitea.
                        Record exact references and missing prerequisites. Catalog presence by itself proves no deployment.
                        """))
                .to("tack:act?id=architect-platform-discovery&toolProfile=" + DeveloperHubToolProfile.ID);

        from("direct:example-software-team-architect")
                .routeId("example-software-team-architect")
                .setHeader(TackHeaders.THOUGHT_PURPOSE, constant("""
                        Exact Kaneo workspace/project IDs and slug, authenticated user, Mattermost team/channel IDs, and Gitea
                        system/component owner/repo pairs and readiness. Keep a selected ticket and title paired with
                        its parent outcome and criteria. Preserve architecture decisions, PR scope, blockers and questions.
                        """))
                .to("tack:thought-enter?name=architect-root&maxTokens=450")
                .filter(method(platformScope, "hasMissionScope"))
                    .to("direct:architect-catalog-discovery")
                .end()
                .setProperty("decision.architect-mission-complete.result", constant("no"))
                .loopDoWhile(exchangeProperty("decision.architect-mission-complete.result").isNotEqualTo("yes"))
                    .filter(method(platformScope, "hasMissionScope"))
                        .setProperty("cfIdpDeliveryEvidence", method(gitHandoff, "reconcile"))
                    .end()
                    .setProperty("cfIdpTemplate", method(goldenPaths, "nextTemplate"))
                    .choice()
                        .when(and(constant(goldenPathExecutionEnabled).isEqualTo(true),
                                exchangeProperty("cfIdpTemplate").isNotEqualTo("")))
                            .to("direct:architect-golden-path")
                        .otherwise()
                            .to("direct:architect-operate")
                    .end()
                .end()
                .to("tack:thought-exit?name=architect-root");

        from("direct:architect-operate")
                .routeId("architect-operate")
                .to("direct:architect-orientation")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Choose exactly one highest-value Architect focus.
                        - repository-architecture: repo structure or its validation path needs repair, or an interface
                          contract needs reconciliation with a recorded PO decision.
                        - reconcile: an ARCH task has a verified merge, its PR needs source changes, or new evidence
                          shows a completed Story still lacks required behavior.
                        - integration: any current-mission open PR can be safely merged, needs conflict recovery, or
                          needs a small integration adjustment. Architect owns and drains the whole integration queue,
                          including Architect-authored PRs. Safe integration work outranks new ARCH implementation work.
                        - implementation: an assigned, classification-verified ARCH story or defect is actionable
                          and no safe integration candidate is waiting.
                        - coordination: a fresh architecture/product/QA/developer question needs Architect judgment.
                        - complete: every required product Epic is accepted and done, the repository model is established, no
                          ARCH-assigned engineering or integration remains, and no architecture blocker remains.
                        - wait: the mission is not complete and none of the other focuses is useful now.
                        Prefer concrete implementation/integration over passive review. Choose exactly one value.
                        """))
                .to("tack:decide?id=architect-focus&choices=repository-architecture,reconcile,integration,implementation,coordination,complete,wait")
                .filter(exchangeProperty("decision.architect-focus.result").in("integration", "repository-architecture"))
                    .setHeader(TackHeaders.DECISION, body())
                .end()
                .toD("direct:architect-focus-${exchangeProperty.decision.architect-focus.result}");

        from("direct:architect-orientation")
                .routeId("architect-orientation")
                .setHeader(TackHeaders.PROMPT, simple("""
                        Latest managed CF-IDP Git delivery changes: ${exchangeProperty.cfIdpDeliveryEvidence}
                        API golden path result: ${exchangeProperty.cfIdpApiTask}
                        When a managed handoff records the Component source, treat the generated System GitOps
                        as authoritative. Verify the current PR and build before carrying forward a provisioning
                        blocker. Do not create deployment manifests in the application repository.
                        Read only enough fresh current-mission state to rank Architect focus. Reuse the verified
                        repository map already in thought. Filter tasks by your Kaneo user ID in to-do,
                        in-progress and in-review. Check verification gaps in repository architecture, assigned work needing
                        reconciliation, open PRs across known mission repos, QA runtime readiness blockers, and actionable Defects before Stories.
                        Check targeted conversation for disputed completion or a PO decision affecting an interface
                        contract. Integration candidates outrank new implementation. Report exact locators without mutation.
                        """))
                .to("tack:act?id=architect-orientation&toolProfile=" + WorkspaceReadonlyToolProfile.ID);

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
                        Keep the generated System desired state under the managed delivery identity.
                        For a single-component System, put architecture and behavior test documentation in its
                        component repository when the generated System repository only permits managed writes.
                        The System, OpenAPI Specification and Component golden paths own repository provisioning.
                        Record a provisioning blocker if those operations are unavailable. Use the System repository
                        for design and cross-component tests where its repository policy permits. Verify the known
                        baseline and record missing contracts, builds, deployments or QA evidence separately.
                        Prefer an executable validation path that identifies each component revision and dependency.
                        Do not create a separate docs or QA repository. Avoid duplicate/near-duplicate repositories.
                        """))
                .to("tack:act?id=architect-repository-step&toolProfile="
                        + ArchitectSourceControlWriteToolProfile.ID)
                .to("direct:architect-awareness")
                .to("tack:thought-exit?name=architect-repository-architecture-focus");

        from("direct:architect-golden-path")
                .routeId("architect-golden-path")
                .setProperty("cfIdpSystem", method(platformScope, "system"))
                .choice()
                    .when(exchangeProperty("cfIdpTemplate").isEqualTo(GoldenPathArguments.API))
                        .to("direct:architect-author-contract")
                    .otherwise()
                        .to("direct:architect-provision")
                .end()
                .delay(15000);

        from("direct:architect-author-contract")
                .routeId("architect-author-contract")
                .setProperty("cfIdpSpectralRules", method(sandboxAccess, "spectralRulesUrl"))
                .setHeader(TackHeaders.PROMPT, simple("""
                        Prepare the OpenAPI contract for System ${exchangeProperty.cfIdpSystem} using the product goal
                        and verified acceptance. Query the exact catalog System if its availability is uncertain.
                        Author self-contained OpenAPI JSON in OpenShell at /sandbox/openapi-draft.json.
                        The lab requires application/hal+json for successful response bodies. When a rules URL is
                        configured, download ${exchangeProperty.cfIdpSpectralRules} with curl to /sandbox/cf-idp-ruleset.yaml.
                        Run npx --yes @stoplight/spectral-cli@6.15.0 lint --ruleset /sandbox/cf-idp-ruleset.yaml
                        /sandbox/openapi-draft.json. Correct lint errors. After a zero exit status, move the file to
                        /sandbox/openapi.json and report readiness. Tack reads those exact bytes for the native
                        scaffolder submission, then handles the generated Git handoff.
                        """))
                .to("tack:act?id=architect-author-openapi&toolProfile=" + DeveloperHubToolProfile.CONTRACT_AUTHORING)
                .setProperty("cfIdpApiTask", method(apiSubmission, "submit"));

        from("direct:architect-provision")
                .routeId("architect-provision")
                .setProperty("cfIdpVersions", method(sandboxAccess, "registryVersions(${exchangeProperty.cfIdpSystem})"))
                .setHeader(TackHeaders.PROMPT, simple("""
                        Advance only ${exchangeProperty.cfIdpTemplate} for System ${exchangeProperty.cfIdpSystem}.
                        For template:cf-idp-lab/system-golden-path, use the exact System name
                        ${exchangeProperty.cfIdpSystem} and Domain reference domain:default/agent.
                        Before template:cf-idp-lab/component-golden-path, check the published versions once with
                        sandbox curl at ${exchangeProperty.cfIdpVersions}. If there is no published version, yield.
                        Use Quarkus Camel Java DSL, the exact published commit version of
                        api:default/${exchangeProperty.cfIdpSystem}-api, and Component ${exchangeProperty.cfIdpSystem}-app.
                        For the Component, set consumedApis to an empty array and supply the provided API fields.
                        Set quarkusBuildTarget to jvm, as required by the v1 Quarkus form. Omit other optional parameters.
                        Use fetch-template-metadata with the applicable plain name. Pass the native parameters
                        inside the execute-template values object. If Tack denies the arguments, recheck the exact
                        template, mission identifiers and parameter names before retrying. Return when a task ID is available.
                        Tack coordinates the generated Git handoff and the platform controllers handle publication and deployment.
                        """))
                .to("tack:act?id=architect-golden-path&toolProfile=" + DeveloperHubToolProfile.GOLDEN_PATHS);

        from("direct:architect-focus-reconcile")
                .routeId("architect-focus-reconcile")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Reconcile one ARCH-assigned Story or Defect using its exact Gitea PR. Leave an open PR awaiting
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
                        done incoming prerequisites. The first executable assigned Story can start under a
                        to-do Epic. Claim one eligible to-do task with the dedicated status tool.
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
                        Implement one coherent slice of those criteria and reuse the task branch/PR. Before pushing,
                        compare the diff and behavioral checks to the criteria. In the PR, state which criteria the current
                        head demonstrates and which remain open. Correct or accurately re-scope a mismatched PR; otherwise hold it.
                        """))
                .to("tack:act?id=architect-implementation-step&toolProfile=" + ArchitectSourceControlWriteToolProfile.ID)
                .setHeader(TackHeaders.PROMPT, constant("""
                        Check the exact branch/head and Gitea PR state. Compare the diff and checks that actually ran with
                        the selected ticket's criteria, naming any mismatch or remaining gap.
                        """))
                .to("tack:act?id=architect-validation-step&toolProfile=" + SourceControlToolProfile.ID);

        from("direct:architect-focus-integration")
                .routeId("architect-focus-integration")
                .setHeader(TackHeaders.THOUGHT_PURPOSE, constant("""
                        Drain the current integration queue. Preserve exact selected Gitea owner/repo/PR, linked Kaneo
                        work, head/base, mergeability, validation evidence, and any concrete blocker across selection,
                        conflict recovery, and final merge. Exact locators are the most important memory in this scope.
                        """))
                .to("tack:thought-enter?name=architect-integration-focus&maxTokens=550")
                .to("direct:architect-integration-focus")
                .to("direct:architect-awareness")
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
                        Include DEV-, QA-, and Architect-authored PRs. Process oldest safe PRs first, but never let an unsafe,
                        conflicted, stale, or ambiguous PR block independent safe PRs behind it.

                        For each candidate, fresh-read the exact owner/repo/PR and linked Kaneo work needed to verify:
                        intended base, current head/base, mergeability/conflicts, credible validation, acceptance scope,
                        and applicable repository requirements. A combined pending status with zero checks means no checks
                        were reported. Apply actual CI and approval requirements and let Gitea enforce repository policy.
                        If eligible, merge now, including Architect-authored PRs. Verify the merge and preserve its exact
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
                .setHeader(TackHeaders.PROMPT, constant("""
                        Did the batch leave a current PR with a concrete source-level conflict or small integration patch
                        that Architect can safely repair without a product/QA judgment? Answer yes only when the batch
                        preserved an exact owner/repo/PR locator and concrete recovery evidence.
                        """))
                .to("tack:decide?id=architect-needs-conflict-recovery")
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
                .setProperty("decision.architect-mission-complete.result", constant("yes"));

        from("direct:architect-focus-wait")
                .routeId("architect-focus-wait")
                .delay(120000);
    }
}
