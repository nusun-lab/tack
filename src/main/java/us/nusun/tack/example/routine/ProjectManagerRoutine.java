package us.nusun.tack.example.routine;

import jakarta.enterprise.context.ApplicationScoped;
import us.nusun.tack.framework.run.AgentRun;
import us.nusun.tack.framework.run.AgentRunStore;
import org.apache.camel.builder.RouteBuilder;
import us.nusun.tack.example.tool.DeliveryManagementToolProfile;
import us.nusun.tack.example.tool.ProjectDocumentationToolProfile;
import us.nusun.tack.example.tool.TeamChatToolProfile;
import us.nusun.tack.example.tool.WorkspaceCoordinationToolProfile;
import us.nusun.tack.example.tool.WorkspaceReadonlyToolProfile;
import us.nusun.tack.framework.persona.PersonaAccounts;
import us.nusun.tack.framework.routine.RoutineProvider;
import us.nusun.tack.framework.inference.LlmPassType;
import us.nusun.tack.framework.routine.RoutineDefinition;
import us.nusun.tack.framework.routine.TackHeaders;

import java.util.List;

@ApplicationScoped
public class ProjectManagerRoutine extends RouteBuilder implements RoutineProvider {
    public static final String ID = "software-team/project-manager";
    private static final String MATTERMOST_ROSTER =
            "rosterView(${exchangeProperty.mission.id}, 'active', 'contacts', null, null, 'mattermost', null)";

    private final String engineeringIdentities;

    private final AgentRunStore runs;

    public ProjectManagerRoutine(PersonaAccounts accounts, AgentRunStore runs) {
        this.runs = runs;
        engineeringIdentities = """

                Reuse verified engineer IDs. Resolve missing IDs by exact Kaneo email: DEV %s, ARCH %s.
                Unconfigured or unmatched accounts are provisioning blockers.
                """.formatted(accounts.accounts().get("miles").email().orElse("unconfigured"),
                accounts.accounts().get("avery").email().orElse("unconfigured"));
    }

    @Override
    public List<RoutineDefinition> routines() {
        return List.of(routine());
    }

    public RoutineDefinition routine() {
        return RoutineDefinition.builder(ID)
                .name("Project Manager")
                .main("Manage delivery flow, synchronization, and ready-work buffers across the team.",
                        "direct:example-software-team-project-manager")
                .subroutine("bootstrap", "Establish shared coordination basics.", "direct:pm-bootstrap")
                .subroutine("planning", "Prepare active and ready Epics into executable Story work.", "direct:pm-focus-planning")
                .subroutine("documentation", "Keep canonical project basics current in the system repository.",
                        "direct:pm-project-basics")
                .subroutine("flow", "Synchronize active delivery, defects, and handoffs.", "direct:pm-focus-active-flow")
                .defaultLane("high-pass")
                .withLaneBinding(LlmPassType.SYNTHESIS, "low-pass")
                .withLaneBinding(LlmPassType.CONSOLIDATION, "low-pass")
                .build();
    }

    @Override
    public void configure() {
        from("direct:example-software-team-project-manager")
                .routeId("example-software-team-project-manager")
                .setHeader(TackHeaders.THOUGHT_PURPOSE, constant("""
                        Durable flow anchors: exact Kaneo workspace and mission project IDs/slug, default lifecycle, Mattermost
                        team/channel IDs and active-roster parity, provider Component refs paired with annotated SCM
                        repositories, separate System and API contract locators, project basics, and active/ready Epics,
                        implementation/test queues, defects, dependencies, PR consequences, blockers, and handoffs. PM's
                        primary responsibility is keeping delivery work coherent, assigned, and executable.
                        """))
                .to("tack:thought-enter?name=pm-root&maxTokens=850")
                .to("direct:pm-bootstrap")
                .filter(exchangeProperty("act.pm-bootstrap.outcome").isEqualTo("SUCCEEDED"))
                    .to("direct:pm-focus-onboarding")
                .end()
                .setProperty("decision.project-manager-mission-complete.result", constant("no"))
                .loopDoWhile(exchangeProperty("decision.project-manager-mission-complete.result").isNotEqualTo("yes"))
                    .setHeader("pmRoster", method("missionRosterService", MATTERMOST_ROSTER))
                    .setHeader(TackHeaders.PROMPT, simple("""
                            Current active team
                            ${header.pmRoster}

                            Choose the highest-value focus for the current mission.
                            - bootstrap: the Kaneo project, default lifecycle verification, or shared channel is missing.
                            - onboarding: an active teammate's channel membership is unverified, missing, or denied.
                              Compare the current roster with the last verified members. Prioritize this when a teammate
                              has a handoff to make or receive, including anyone staffed during kickoff.
                            - defect-flow: an unassigned PO-validated to-do Defect needs routing, or new merged-fix evidence helps QA.
                            - planning: a to-do or in-progress Epic without full Story coverage REQUIRES planning.
                              Replan when design, implementation or product decisions change the work.
                              Plan all behavior and UI even if provisioning failed.
                              ARCH owns contract publication. PO owns product decisions. Neither blocks planning.
                            - active-flow: assign an engineer and move a planned Story to to-do when its Component exists. Resolve a real
                              dependency or route new review evidence. Avoid repeated status audits and nudges.
                            - documentation: maintain System project basics from the first available repository.
                              Use waits to publish them, then refresh for new repositories or pages. Verify
                              the PR is integrated before finishing. Other work may proceed independently.
                            - coordination: a fresh delivery question or a specific PR scope mismatch needs an owner handoff.
                              Route contract PR review to DEV on the Epic and provider review and all merges to ARCH.
                              If a reviewer is missing ask the Director to staff that role.
                            - refresh: one project, work, or membership fact needs a targeted read before a decision.
                            - complete: every required Epic is accepted and done and no delivery or coordination blocker remains.
                            - wait: none of the other actions is useful now.
                            Planning and delivery flow have the Kaneo write tools. Establish a grant problem with an actual
                            failed write. After acceptance, check for the next PO Epic by project before waiting.
                            An empty Epic queue calls for Product Owner scope before Story planning.
                            Use the lifecycle columns verified in Kaneo. The PM owns Story planning, assignment and
                            promotion to to-do. QA owns all System test scripts, including browser checks,
                            and the Test queue. Keep work on those scripts with QA through integration.
                            The Product Owner owns Epic status. Send staffing gaps to the Director.
                            Prioritize actionable defects and existing executable work. Plan from a ready Epic while
                            onboarding proceeds unless its missing access blocks a specific handoff.
                            """))
                    .removeHeader("pmRoster")
                    .to("tack:decide?id=pm-focus&lane=low-pass&choices=bootstrap,onboarding,documentation,defect-flow,"
                            + "active-flow,planning,coordination,refresh,complete,wait")
                    .filter(exchangeProperty("decision.pm-focus.result").in("active-flow", "planning", "coordination"))
                        .setHeader(TackHeaders.DECISION, body())
                    .end()
                    .toD("direct:pm-focus-${exchangeProperty.decision.pm-focus.result}")
                .end()
                .end()
                .to("tack:thought-exit?name=pm-root");

        from("direct:pm-focus-refresh")
                .routeId("pm-orientation")
                .setHeader("pmRoster", method("missionRosterService", MATTERMOST_ROSTER))
                .setHeader(TackHeaders.PROMPT, simple("""
                        Current team contacts:
                        ${header.pmRoster}

                        Reuse the verified project and repository map. Read the Kaneo queue before team-chat status.
                        Keep Epic-to-Story coverage and owner IDs. After planning, refresh get_task_relations on
                        the active Epic and check its latest PO feedback for uncovered changes to acceptance.
                        A new requirement or confirmed gap outside open Stories needs planning even if the
                        original Story is done. Check the dependency blocking the next assignment. If unchanged,
                        report that dependency and stop. Leave Test progress and closure to QA.
                        For new scope report coverage by behavior including planned Stories.
                        Identify missing backend or UI Stories even if no provider is available. Tests do not fill this gap.
                        Verify the Story label, assignee and status on the board. Treat chat requests as leads and
                        take the actual assignment from Kaneo. Leave Epic stewardship with the Product Owner.
                        For a ready behavior Story with unknown ownership, pair the System's catalog Component ref
                        with its annotated repository. Match providesApis for contract-driven work. An API entity identifies
                        the contract source.
                        Report one concrete delivery or onboarding target. When the active roster has changed,
                        verify the new teammates in the current channel before assuming they have access.
                        """ + engineeringIdentities))
                .removeHeader("pmRoster")
                .to("tack:act?id=pm-orientation&toolProfile=" + WorkspaceReadonlyToolProfile.ID);

        from("direct:pm-focus-bootstrap")
                .routeId("pm-focus-bootstrap")
                .to("direct:pm-bootstrap");

        from("direct:pm-bootstrap")
                .routeId("pm-bootstrap")
                .setHeader(TackHeaders.THOUGHT_PURPOSE, constant(
                        "Exact Kaneo workspace/project IDs and slug, lifecycle columns, Mattermost team/channel IDs, roster parity and provisioning gaps."))
                .to("tack:thought-enter?name=pm-bootstrap-focus&maxTokens=400")
                .setHeader("pmRoster", method("missionRosterService", MATTERMOST_ROSTER))
                .setHeader(TackHeaders.PROMPT, simple("""
                        Current active team:
                        ${header.pmRoster}

                        Make the private Kaneo project in Tack Software Team usable first. Search for the exact Mission ID
                        and reuse only a project whose description contains it. When creating a project, choose a short
                        unused slug and immediately record the Mission ID in its description with update_project.
                        If a previous create returned this mission's project ID, finish marking it before creating another.
                        Use the project slug for this mission's private Mattermost channel in Nusun Labs. Check for
                        name collisions before choosing a new slug. Record the Mission ID in the channel purpose.
                        Use the active roster for team identities. A repository creator or PR author may
                        be a platform identity. Never infer a teammate from generated Git history.
                        Add the verified channel link or exact ID to the Kaneo project description. Keep its mission marker.
                        Invite missing teammates from the active roster above. Post one kickoff with the Mission ID
                        and exact project link. Use Kaneo for work assignments.
                        Keep exact verified channel members for comparison with the current roster on the next pass.
                        Verify default project columns after sharing the locator.
                        """))
                .removeHeader("pmRoster")
                .to("tack:act?id=pm-bootstrap&toolProfile=" + WorkspaceCoordinationToolProfile.ID)
                .to("tack:thought-exit?name=pm-bootstrap-focus");

        from("direct:pm-focus-onboarding")
                .routeId("pm-focus-onboarding")
                .setHeader("pmRoster", method("missionRosterService", MATTERMOST_ROSTER))
                .setHeader(TackHeaders.PROMPT, simple("""
                        Current active team
                        ${header.pmRoster}

                        Compare these contacts with get_channel_members for the verified private mission channel.
                        Resolve and add only missing teammates. Keep the channel ID and verified member handles.
                        If the last Epic check was empty, refresh the verified Kaneo project with a small to-do task query
                        and check returned Epic labels before reporting whether delivery work can start.
                        """))
                .removeHeader("pmRoster")
                .to("tack:act?id=pm-onboarding&toolProfile=" + WorkspaceCoordinationToolProfile.ID);

        from("direct:pm-focus-documentation")
                .routeId("pm-focus-documentation")
                .to("direct:pm-project-basics");

        from("direct:pm-project-basics")
                .routeId("pm-project-basics")
                .setHeader(TackHeaders.THOUGHT_PURPOSE, constant(
                        "Exact system repository, mission project and channel locators, project-basics changes and docs PR."))
                .to("tack:thought-enter?name=pm-project-basics-focus&maxTokens=400")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Maintain docs/project-basics.md in the System with the mission anchor, verified
                        Kaneo project, private channel, repository map and role responsibilities. Show where
                        the System wiring identifies each repository. Link the topology in architecture.md
                        when present. Avoid placeholders promising future repositories. Link project basics
                        and existing product and architecture pages from docs/index.md.
                        Enable Backstage TechDocs on this System by adding backstage.io/techdocs-ref: dir:.
                        under metadata.annotations in catalog-info.yaml, preserving all existing fields.
                        Include mkdocs.yml with site_name and plugins: [techdocs-core]. Prefer automatic
                        page discovery. If nav already exists, include all present pages and verify links.
                        Leave deployments, templates and other authors' pages alone. Share the PR with ARCH.
                        """))
                .to("tack:act?id=pm-project-basics&toolProfile=" + ProjectDocumentationToolProfile.ID)
                .to("direct:pm-awareness")
                .to("tack:thought-exit?name=pm-project-basics-focus");

        from("direct:pm-focus-defect-flow")
                .routeId("pm-focus-defect-flow")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Route one unassigned to-do Defect with verified PO validation, Epic relation and repair priority.
                        Assign the persistent DEV identity for component work or ARCH for system, integration, or cross-cutting work.
                        Leave it to-do for the engineer to claim. Deferred planned Defects stay with PO.
                        For a newly merged fix, surface exact evidence to the repair engineer and QA. The repair engineer
                        returns the Defect to in-progress for retest. QA owns successful closure.
                        """ + engineeringIdentities))
                .to("tack:act?id=pm-defect-flow&toolProfile=" + DeliveryManagementToolProfile.ID)
                .to("direct:pm-awareness");

        from("direct:pm-focus-active-flow")
                .routeId("pm-focus-active-flow")
                .setHeader(TackHeaders.THOUGHT_PURPOSE, constant("""
                        Focused delivery supervision: Epic and Story locators, exact engineer IDs and independent executable
                        queues, dependency promotions, integration changes, and concrete blockers/handoffs.
                        """))
                .to("tack:thought-enter?name=pm-active-flow-focus&maxTokens=500")
                .to("direct:pm-flow")
                .filter(exchangeProperty("act.pm-flow.outcome").isNotEqualTo("NOOP"))
                    .to("direct:pm-awareness")
                .end()
                .to("tack:thought-exit?name=pm-active-flow-focus");

        from("direct:pm-flow")
                .routeId("pm-flow")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Resolve the selected Story, dependency, handoff, or engineer queue gap. Read its verified locator and
                        relevant Epic child relations. Stop after that intervention or report no action; skip a board-wide audit.
                        Keep the first usable journey ahead of secondary work. Count
                        in-review outside coding capacity. Leave correctly assigned executable work for the engineer to claim.
                        Read the Story again after assignment. Promote only if still planned and ready.
                        An engineer may already have claimed it. Never move claimed work back to to-do.
                        Never claim or close another role's work, even with PASS evidence. Leave all Test edits
                        and status changes to QA. If QA is executing the remaining Tests, wait. Report missing
                        Story coverage for the planning activity. No extra tasks for platform prerequisites.
                        The Product Owner creates and promotes product Epics. If a ready Epic is still planned, ask the PO
                        to move that exact ticket to to-do. If no PO-owned Epic exists, request one through team coordination.
                        For each ready Component, promote its existing planned Story instead of creating a
                        replacement. A ready to-do Epic is sufficient even before activation. For behavior work,
                        query kind System with name equal to the mission's verified System name and verbose=true
                        and follow its hasPart Component relation. Match the contract to providesApis for a server
                        or consumesApis for a client. Record the owning Component's annotated implementation repository.
                        An API catalog entry and its Maven POM identify the contract
                        repository. A repository with catalog-info.yaml kind: API cannot own provider code.
                        If the Component is absent, ask ARCH once for Component provisioning and leave it planned.
                        As soon as a matching Component repo exists, set the existing planned Story's assignee to
                        DEV and move it to to-do. When the published API allows a consumer to proceed
                        independently, give that Component to ARCH while DEV builds the provider.
                        Respect existing assignments and review load. Verify both fields. The named
                        engineer claims the work. A missing live owner is a staffing signal for Director.
                        Do not wait for code, activation of the Epic, a DEV acknowledgment or a first PR.
                        Correct a stale locator on the existing Story when the Architect's repository is verified. An existing
                        to-do, in-progress, in-review or done Story covers its own scope. Keep unrelated planned
                        work visible. The Architect handles contract and scaffolding through the platform directly.
                        Never assign a manual bootstrap of an empty repo. For failed scaffolding retain the failed
                        task and change needed. An unchanged wait needs no more comments. Verify relations before repairing
                        a bad edge. Identify obsolete Stories and the reason for retirement in planning.
                        Route merge, review, test and acceptance evidence to the lifecycle owner for reconciliation.
                        A merged Developer Story belongs to DEV for build verification and closure. A missing
                        optional host review comment after merge requires no follow-up.
                        A failed service package belongs to the implementation owner. Send the failed build
                        to that Story for repair. Do not assign a deployment or image change to the Architect
                        when no new image exists. Distinguish PR head SHA from merge commit in handoffs.
                        """ + engineeringIdentities))
                .to("tack:act?id=pm-flow&toolProfile=" + DeliveryManagementToolProfile.ID);

        from("direct:pm-focus-planning")
                .routeId("pm-focus-planning")
                .setHeader(TackHeaders.THOUGHT_PURPOSE, constant("""
                        Select the latest unaccepted, ready PO Epic. Reuse the SAME System on later increments.
                        Decompose one existing PO Epic into engineering Stories. Preserve exact Epic and Story IDs,
                        PO Gherkin, necessary technical investigations, and opportunities for independent DEV/ARCH delivery.
                        """))
                .to("tack:thought-enter?name=pm-planning-focus&maxTokens=550")
                .to("direct:pm-planning")
                .to("tack:thought-exit?name=pm-planning-focus");

        from("direct:pm-planning")
                .routeId("pm-planning")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Your only deliverable here is implementation Stories under a real existing Epic.
                        First list the active PO-owned Epics in Kaneo. Select one to-do or in-progress Epic.
                        Read its Gherkin and child relations. Never create missing parent work.
                        If none exists, report the missing Epic for the Product Owner and finish this activity.
                        Read any Architect technical backlog comments and fold concrete work into
                        relevant criteria or an investigation with a clear decision to make.
                        When PO reconciles acceptance, align the affected existing Stories and hand any premature
                        completion back to the assigned engineer. Raise unresolved product intent with PO.
                        In this activity cover the full journey before promotion. Create planned behavior Stories
                        even when the provider does not yet exist. Split by independently testable user
                        outcomes, risk and delivery order. A repository can support several Stories.
                        Group changes that only make sense together. Keep one coherent edit-test cycle
                        per Story. Put edge cases with their behavior. Use independent browser sessions
                        to demonstrate multiple users. Require specific engines only for an explicit
                        compatibility goal. Verify the team's available test environment first.
                         Avoid additional CRUD, roles, security
                        or admin features beyond mission scope. PO and ARCH maintain their System guides
                        independently. Developer Stories own product code, not those guides. Name the owning Component and
                        distinguish the smallest usable journey from later refinements. Revisit boundaries
                        and dependencies after technical findings. Reuse overlapping work and preserve
                        completed history. Include browser behavior, cross-service tests, concurrency
                        and state isolation in the owning Story's criteria. Avoid separate Stories for contracts,
                        provisioning, wiring or build observation. ARCH handles those prerequisites directly.
                        Walk a real user journey before deciding the split. Separate independently demonstrable
                        behavior, even within one Component. Avoid one catch-all ticket per repository.
                        Each Story needs one owning Component. A single
                        coherent service change can cover several related operations and failure cases.
                        System docs, QA and provisioning need no engineering Stories. Use the actual API
                        owner for service behavior and the consumer for UI. An API repo is never a Component.
                        Do not block development on downstream acceptance, QA, another Story's Done state or an
                        in-progress Epic when the contracts and owning repository are ready.
                        This activity has Kaneo only. Use Component names and product acceptance criteria,
                        never guess repository locators. Create unassigned planned Stories with story labels
                        and subtask relations beneath the Epic. Verify each relationship once. Add blocks
                        only for genuine dependencies. Reuse existing tickets. No assignment or status changes
                        here. Report Story IDs and intended Component names for active-flow to verify later.
                        """))
                .to("tack:act?id=pm-planning&toolProfile=" + DeliveryManagementToolProfile.PLANNING);

        from("direct:pm-focus-coordination")
                .routeId("pm-focus-coordination")
                .to("direct:pm-awareness");

        from("direct:pm-awareness")
                .routeId("pm-awareness")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Use the current-mission shared channel. Send/reply once only when changed assignment, dependency,
                        defect routing, merge reconciliation, QA handoff, blocker, or WIP pressure will help another
                        routine act sooner. For a selected PR mismatch, link the exact PR and ticket, state expected
                        versus changed behavior, and ask its owner and Architect to correct, re-scope, or hold it.
                        Chat is awareness only: acknowledgments, approval phrases, "green" signals,
                        and handoff messages never gate Kaneo lifecycle or SCM integration. Missing channel access is
                        onboarding work, not a reason to use a DM. Avoid generic status.
                        """))
                .to("tack:act?id=pm-awareness&toolProfile=" + TeamChatToolProfile.ID);

        from("direct:pm-focus-complete")
                .routeId("pm-focus-complete")
                .choice()
                    .when(exchange -> ProductOwnerRoutine.activeForMission(runs, exchange.getProperty("agentRun",
                            AgentRun.class).missionId()))
                        .to("direct:pm-focus-wait")
                    .otherwise()
                        .setProperty("decision.project-manager-mission-complete.result", constant("yes"))
                .end();

        from("direct:pm-focus-wait")
                .routeId("pm-focus-wait")
                .choice()
                    .when(exchangeProperty("act.pm-planning.outcome").isNull())
                        .to("direct:pm-focus-planning")
                    .when(exchangeProperty("act.pm-project-basics.outcome").isNull())
                        .to("direct:pm-focus-documentation")
                    .otherwise()
                        .delay(120000)
                        .to("direct:pm-focus-refresh")
                .end();
    }
}
