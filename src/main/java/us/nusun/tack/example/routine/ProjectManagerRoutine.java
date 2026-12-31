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
                .setProperty("decision.project-manager-mission-complete.result", constant("no"))
                .loopDoWhile(exchangeProperty("decision.project-manager-mission-complete.result").isNotEqualTo("yes"))
                    .to("direct:pm-check-arrivals")
                    .setHeader("pmRoster", method("missionRosterService", MATTERMOST_ROSTER))
                    .setHeader(TackHeaders.PROMPT, simple("""
                            Current active team
                            ${header.pmRoster}

                            Keep a small executable queue for this Epic. Remember what each engineer
                            owns now and one useful ready successor. Refill when a ticket is claimed
                            or moves to review. Prefer giving an idle engineer a first task over
                            assigning a second. Count actual dependencies and review load. No quotas.
                            Rebalance only unclaimed work and verify the live owner before changing it.
                            If only chat setup is pending, serve an uncovered Epic or assign ready
                            work first. After a merge, deployment checks belong to engineering
                            and QA. Prefer secondary over repeating the same handoff.
                            - bootstrap: the Kaneo project, default lifecycle verification, or shared channel is missing.
                            - onboarding: an active teammate's channel membership is unverified, missing, or denied.
                              Compare the current roster with the last verified members. Prioritize this when a teammate
                              has a handoff to make or receive, including anyone staffed during kickoff.
                            - defect-flow: an unassigned PO-validated to-do Defect needs routing, or new merged-fix evidence helps QA.
                            - planning: decompose the highest-priority uncovered active Epic. Plan later
                              Epics after the first engineering handoff. While the earliest planned Story
                              awaits a Component, choose active-flow to recheck it before more planning.
                              Replan when design, implementation or product decisions change the work.
                              Plan all behavior and UI even if provisioning failed.
                              ARCH owns contract publication. PO owns product decisions. Neither blocks planning.
                            - active-flow: ready independent work before an engineer finishes.
                              Either engineer can build a client from a published API. Check that
                              opportunity whenever a provider PR frees an engineer. Preserve ARCH
                              review time when teammates have handed off implementation PRs.
                              Otherwise resolve a real dependency or route new review evidence once.
                            - documentation: maintain System project basics from the first available repository.
                              Use waits to publish them, then refresh for new repositories or pages. Verify
                              the PR is integrated before finishing. Other work may proceed independently.
                            - coordination: a new decision, unanswered blocker or PR mismatch needs
                              attention beyond the ticket. Routine assignments are visible in Kaneo.
                              Route contract PR review to DEV on the Epic and provider review and all merges to ARCH.
                              If a reviewer is missing ask the Director to staff that role.
                            - refresh: one project, work, or membership fact needs a targeted read before a decision.
                            - complete: every required Epic is accepted and done and no delivery or coordination blocker remains.
                            - secondary: check for an independent planning or documentation need.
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
                            + "active-flow,planning,coordination,refresh,complete,secondary")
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

                        Refresh the current Epic first. An empty board at kickoff expires as soon as
                        PO starts work. For a missing Epic use list_tasks once with the project ID.
                        If the first active Epic lacks Stories return its ID for planning immediately.
                        Use get_task_relations for a known Epic. Inspect a newly ready Story,
                        an unassigned priority Defect or a missing successor for either engineer.
                        Do not reread the project when checking a specific dependency. Reuse the verified
                        project, channel, owner IDs and repository map. Compare the active contacts with
                        your last verified onboarding. A new contact needs onboarding.
                        Check child relations only for a changed acceptance target or a delivery gap.
                        Check a pending guide PR by repository and number. When it merges, hand the
                        new page path to documentation for an index check. Mark that handoff complete
                        only after verifying the link on main or in your open navigation PR.
                        Report one next action. A missing behavior Story needs planning. A planned Story
                        awaiting a Component needs flow to check that Component and assign when ready.
                        Leave Test status to QA. Stop when the relevant dependency is unchanged.
                        """ + engineeringIdentities))
                .removeHeader("pmRoster")
                .to("tack:act?id=pm-orientation&toolProfile=" + WorkspaceReadonlyToolProfile.PLANNING_ID);

        from("direct:pm-focus-bootstrap")
                .routeId("pm-focus-bootstrap")
                .to("direct:pm-bootstrap");

        from("direct:pm-bootstrap")
                .routeId("pm-bootstrap")
                .removeProperty("pmAdmissionsChecked")
                .removeProperty("act.pm-bootstrap.outcome")
                .setHeader(TackHeaders.THOUGHT_PURPOSE, constant(
                        "Exact Kaneo workspace/project IDs and slug, lifecycle columns, Mattermost team/channel IDs and provisioning gaps."))
                .to("tack:thought-enter?name=pm-bootstrap-focus&maxTokens=400")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Make the private Kaneo project in Tack Software Team usable first. Search for the exact Mission ID
                        and reuse only a project whose description contains it. When creating a project, choose a short
                        unused slug and immediately record the Mission ID in its description with update_project.
                        If a previous create returned this mission's project ID, finish marking it before creating another.
                        Verify default columns and return SUCCEEDED with workspace ID, project ID,
                        slug and link. The PO can start now. Leave chat to the next activity.
                        """))
                .to("tack:act?id=pm-project&toolProfile=" + WorkspaceCoordinationToolProfile.PROJECT_ID)
                .filter(exchangeProperty("act.pm-project.outcome").isEqualTo("SUCCEEDED"))
                    .setHeader(TackHeaders.PROMPT, simple("""
                            Verified project: ${exchangeProperty.act.pm-project.summary}
                            Connect its private Mattermost channel in Nusun Labs. Reuse an existing
                            verified channel. Otherwise resolve the team with list_teams({}) once.
                            Omit team_id entirely. If rejected, stop and report the error.
                            Use the project slug, check collisions and record the Mission ID in the
                            channel purpose. Preserve the project description and its mission marker
                            when adding a missing channel ID. Return the project link and both IDs.
                            Onboarding handles members and kickoff. Channel delays leave work in
                            Kaneo available for planning and assignment.
                            """))
                    .to("tack:act?id=pm-bootstrap&toolProfile=" + WorkspaceCoordinationToolProfile.ID)
                .end()
                .to("tack:thought-exit?name=pm-bootstrap-focus");

        // New admissions can arrive after kickoff. Check channel membership once per
        // new batch, including replacements, without polling Mattermost on every tick.
        from("direct:pm-check-arrivals")
                .routeId("pm-check-arrivals")
                .filter(exchangeProperty("act.pm-bootstrap.outcome").isEqualTo("SUCCEEDED"))
                    .process(exchange -> {
                        var current = exchange.getProperty("agentRun", AgentRun.class);
                        exchange.setProperty("pmAdmissions", runs.runsByMission(current.missionId()).size());
                    })
                    .filter(exchangeProperty("pmAdmissions").isNotEqualTo(exchangeProperty("pmAdmissionsChecked")))
                        .setProperty("pmAdmissionsChecked", exchangeProperty("pmAdmissions"))
                        .to("direct:pm-focus-onboarding")
                    .end()
                .end();

        from("direct:pm-focus-onboarding")
                .routeId("pm-focus-onboarding")
                .setHeader("pmRoster", method("missionRosterService", MATTERMOST_ROSTER))
                .setHeader(TackHeaders.PROMPT, simple("""
                        Current active team
                        ${header.pmRoster}

                        Established project and channel: ${exchangeProperty.act.pm-bootstrap.summary}
                        Retain those exact IDs. Get_project needs the ID, never the slug.
                        Read get_channel_members for the verified mission channel. Match user_id to the verified
                        handle-to-ID pairs you already have. Resolve only unknown handles from the active roster
                        above. Never infer teammates from Git authors. Add missing members and retain the mapping.
                        On first onboarding post the Mission ID and exact project link once if the channel is new.
                        Preserve an existing kickoff across later admissions and restarts.
                        Keep assignments in Kaneo. Report missing access or changed coverage and return.
                        """))
                .removeHeader("pmRoster")
                .to("tack:act?id=pm-onboarding&toolProfile=" + WorkspaceCoordinationToolProfile.ONBOARDING_ID);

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
                .to("tack:thought-exit?name=pm-project-basics-focus");

        from("direct:pm-focus-defect-flow")
                .routeId("pm-focus-defect-flow")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Route one unassigned to-do Defect with verified PO validation, Epic relation and repair priority.
                        If only a report exists, request QA reproduction once and stop. Never route an unfiled issue.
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
                .setHeader(TackHeaders.PROMPT, constant("""
                        Check the catalog for the next implementation target. Query the mission
                        System by name with verbose=true once. List its hasPart Component refs.
                        If none exist, report provisioning pending and stop immediately. An
                        API entity cannot receive implementation. A client can consume an API
                        without providing one. For an available Component return its name,
                        System, provided or consumed APIs and annotated repository URL.
                        Leave assignment, source verification and project reads to flow.
                        """))
                .to("tack:act?id=pm-readiness&toolProfile=" + WorkspaceReadonlyToolProfile.SYSTEM_ID)
                .setHeader(TackHeaders.PROMPT, simple("""
                        Readiness: ${exchangeProperty.act.pm-readiness.summary}
                        Choose assign for a candidate Component with unserved work or an independent
                        technical investigation. A client with its published contract can start
                        against a fixture. Use assign to verify a remembered merge dependency
                        in SCM before deferring. Choose provision when only a missing Component
                        could advance the next Story, including a System with only an API.
                        Otherwise defer for the unresolved prerequisite.
                        """))
                .to("tack:decide?id=pm-readiness-next&choices=assign,provision,defer")
                .choice()
                    .when(exchangeProperty("decision.pm-readiness-next.result").isEqualTo("assign"))
                        .to("direct:pm-flow")
                    .when(exchangeProperty("decision.pm-readiness-next.result").isEqualTo("provision"))
                        .delay(30000).endChoice()
                .end()
                .to("tack:thought-exit?name=pm-active-flow-focus");

        from("direct:pm-flow")
                .routeId("pm-flow")
                .setHeader(TackHeaders.PROMPT, simple("""
                        Catalog: ${exchangeProperty.act.pm-readiness.summary}
                        Read the current Epic's child relations for Story IDs and states. Choose one
                        ready Story for the first useful journey. Serve a free engineer first.
                        Check a consumer or independent service before a second provider assignment.
                        A consumer with a published contract and its own checkout can start
                        against a fixture. The running provider gates live checks. If another PR
                        truly blocks coding, refresh it in the exact base repo and name what
                        is missing from the contract or checkout.
                        For behavior, verify kind Component, System and matching providesApis or
                        consumesApis in catalog-info.yaml on main in its annotated repo. Stop
                        before assignment if the target is absent or wrong. Leave provisioning to
                        ARCH. Resolve one queue gap. Skip a board-wide audit.
                        Promote only a planned Story. Leave Defect status to its owners. If a rejected
                        Defect reappears in the queue, refer it to PO triage once. Moving it to to-do
                        invites another engineer to claim it. A closed PR cannot reverse a disposition.
                        Aim for one ready successor for each busy engineer. Keep changes
                        to the same routes, models or state with their active owner. If only a
                        dependent edit remains, leave it planned. In-review work frees coding
                        capacity. An engineer still owns
                        release checks. Rebalance an unclaimed to-do if it would unblock an
                        idle engineer. Recheck status before reassigning and notify both once.
                        After assignment verify the owner and to-do status.
                        An engineer may already have claimed it. Never move claimed work back to to-do.
                        Never claim or close another role's work, even with PASS evidence. Leave all Test edits
                        and status changes to QA. If QA is executing the remaining Tests, wait. Report missing
                        Story coverage for the planning activity. No extra tasks for platform prerequisites.
                        The Product Owner creates and promotes product Epics. If a ready Epic is still planned, ask the PO
                        to move that exact ticket to to-do. If no PO-owned Epic exists, request one through team coordination.
                        Promote the existing planned Story to to-do once dependencies are met. Include the
                        verified Component owner/repo on the ticket. Leave planned work unassigned until then.
                        DEV and ARCH can each implement providers and consumers. Prefer DEV
                        when ARCH has reviews pending, even if DEV owns a provider in review.
                        Give ARCH independent work when DEV is busy. For an unclear boundary
                        ask ARCH on the Story once. Recheck the catalog even without a reply.
                        ARCH owns integration. Both engineers have writes during implementation.
                        Require an actual failed write there before
                        moving claimed work for lack of access. A read-only review is normal. The named
                        engineer claims the work. A missing live owner is a staffing signal for Director.
                        Do not wait for code, activation of the Epic, a DEV acknowledgment or a first PR.
                        Correct a stale locator on the existing Story when the Architect's repository is verified. An existing
                        to-do, in-progress, in-review or done Story covers its own scope. Keep unrelated planned
                        work visible. The Architect handles contract and scaffolding through the platform directly.
                        Never assign a manual bootstrap of an empty repo. For failed scaffolding retain the failed
                        task and change needed. An unchanged wait needs no more comments. Verify relations before repairing
                        a bad edge. Identify obsolete Stories and the reason for retirement in planning.
                        Route merge, review, test and acceptance evidence to the lifecycle owner for reconciliation.
                        The engineer or QA verifies the deployment. Once a merge handoff is recorded,
                        missing deployment proof needs no PM action. Skip further SCM reads and comments
                        about that revision. Return NOOP if nothing else changed.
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
                        Select the first unserved active PO Epic in product priority order. Reuse the SAME System on later increments.
                        Decompose one existing PO Epic into engineering Stories. Preserve exact Epic and Story IDs,
                        PO Gherkin, necessary technical investigations, and opportunities for independent DEV/ARCH delivery.
                        """))
                .to("tack:thought-enter?name=pm-planning-focus&maxTokens=550")
                .to("direct:pm-planning")
                .to("tack:thought-exit?name=pm-planning-focus")
                .filter(exchangeProperty("act.pm-planning.outcome").isEqualTo("SUCCEEDED"))
                    .to("direct:pm-focus-active-flow")
                .end();

        from("direct:pm-planning")
                .routeId("pm-planning")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Your only deliverable here is implementation Stories under a real existing Epic.
                        First list the active PO-owned Epics in Kaneo. Select one to-do or in-progress Epic.
                        If Stories already cover this outcome, stop on the first ready handoff.
                        Unassigned planned Stories awaiting provisioning are already planned.
                        Reopen decomposition only for a specific changed decision or gap.
                        Read its Gherkin and child relations. Never create missing parent work.
                        If none exists, report the missing Epic for the Product Owner and finish this activity.
                        Read any Architect technical backlog comments and fold concrete work into
                        relevant criteria or an investigation with a clear decision to make.
                        When PO reconciles acceptance, align the affected existing Stories and hand any premature
                        completion back to the assigned engineer. Raise unresolved product intent with PO.
                        In this activity cover the full journey before promotion. Create planned behavior Stories
                        even when the provider does not yet exist. Split by independently testable user
                        outcomes, risk and delivery order. A repository can support several Stories.
                        Plan the smallest useful end-to-end journey first. Pair independent
                        client and service Stories that can begin against the reviewed contract.
                        Give the first writer responsibility for the public read that shows
                        the result. Name both in the Story. A screen cannot supply missing
                        service behavior. Keep transitions and their guards together.
                        Include stale writes and failure cases in the owning behavior. Avoid splitting an invariant across PRs.
                        Aim for a coherent edit-test cycle per Story. Use independent browser sessions
                        to demonstrate multiple users. Require specific engines only for an explicit
                        compatibility goal. Verify the team's available test environment first.
                        Keep additional roles and admin features out unless required. Even a required
                        handbook is System documentation. PO owns product.md, ARCH owns architecture.md
                        and you own navigation and project basics. Ask the appropriate author for missing
                        guidance. Only executable product changes such as an in-app help link belong
                        in a Component Story. Name the owning Component and
                        distinguish the smallest usable journey from later refinements. Revisit boundaries
                        and dependencies after technical findings. Reuse overlapping work and preserve
                        completed history. Specify observable browser behavior, cross-service effects,
                        concurrency and state isolation. Hand System regression coverage to QA on the
                        Epic's Test. Never assign it as a Component Story deliverable. Avoid separate Stories for contracts,
                        provisioning, wiring or build observation. ARCH handles those prerequisites directly.
                        Each Story needs one owning Component. Before provisioning describe the
                        responsibility and leave naming to ARCH. Reconcile the actual catalog name
                        when assigning. Use the provider for service behavior and the consumer for UI.
                        Do not block development on downstream acceptance, QA, another Story's Done state or an
                        in-progress Epic when the contracts and owning repository are ready.
                        This activity has Kaneo only. Use known Component names and product acceptance criteria,
                        never guess repository locators. Create unassigned planned Stories with story labels
                        and subtask relations beneath the Epic. Verify each relationship once. Add blocks
                        only for genuine dependencies. Reuse existing tickets. No assignment or status changes
                        here. Report Story IDs and boundaries for active-flow to verify later.
                        """))
                .to("tack:act?id=pm-planning&toolProfile=" + DeliveryManagementToolProfile.PLANNING);

        from("direct:pm-focus-coordination")
                .routeId("pm-focus-coordination")
                .to("direct:pm-awareness");

        from("direct:pm-awareness")
                .routeId("pm-awareness")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Use the known private mission channel. Read the relevant thread or recent
                        messages once. If nothing changed, finish immediately. Send one message
                        only when a changed assignment, dependency,
                        defect routing, merge reconciliation, QA handoff, blocker, or WIP pressure will help another
                        routine act sooner. For a selected PR mismatch, link the exact PR and ticket, state expected
                        versus changed behavior, and ask its owner and Architect to correct, re-scope, or hold it.
                        Date runtime claims to the check that established them. Never send a rebuild
                        or retest hold based on a pre-merge pod or an earlier defect report.
                        Chat is awareness only: acknowledgments, approval phrases, "green" signals,
                        and handoff messages never gate Kaneo lifecycle or SCM integration. Missing channel access is
                        onboarding work, not a reason to use a DM. Avoid generic status.
                        """))
                .to("tack:act?id=pm-awareness&lane=low-pass&toolProfile=" + TeamChatToolProfile.ID);

        from("direct:pm-focus-complete")
                .routeId("pm-focus-complete")
                .choice()
                    .when(exchange -> ProductOwnerRoutine.activeForMission(runs, exchange.getProperty("agentRun",
                            AgentRun.class).missionId()))
                        .to("direct:pm-focus-secondary")
                    .otherwise()
                        .setProperty("decision.project-manager-mission-complete.result", constant("yes"))
                .end();

        from("direct:pm-focus-secondary")
                .routeId("pm-focus-secondary")
                .choice()
                    .when(exchangeProperty("act.pm-planning.outcome").isNull())
                        .to("direct:pm-focus-planning")
                    .when(exchangeProperty("act.pm-project-basics.outcome").isNull())
                        .to("direct:pm-focus-documentation")
                        .to("direct:pm-focus-refresh")
                    .otherwise()
                        .to("direct:pm-consider-work")
                .end();

        from("direct:pm-consider-work")
                .routeId("pm-consider-work")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Look ahead one handoff. For the next user-visible result which prerequisite
                        changed, who can act independently, and which dependency is only assumed?
                        - active-flow: a planned Story could start if a Component now exists.
                          Check the catalog even when ARCH has not replied. A generated client
                          can use the contract before the provider implementation merges.
                        - planning: changed requirements, risk or a missing journey require replanning.
                        - documentation: update System navigation for new pages or changed project basics.
                        - coordination: a concrete unresolved product, design, guide or coverage gap
                          needs its owner. Ask once. Leave the work and lifecycle with that owner.
                        - wait: all actionable work has owners and nothing changed. No status chatter.
                        Do not fill capacity with speculative tasks or duplicate a pending handoff.
                        """))
                .to("tack:decide?id=pm-capacity&lane=low-pass&choices=active-flow,planning,documentation,coordination,wait")
                .setHeader(TackHeaders.DECISION, body())
                .toD("direct:pm-focus-${exchangeProperty.decision.pm-capacity.result}");

        from("direct:pm-focus-wait")
                .routeId("pm-focus-wait")
                .delay(120000)
                .setHeader(TackHeaders.PROMPT, constant("""
                        Use one project-scoped list_tasks to check the queue after waiting.
                        First report the earliest unassigned priority Defect or the first
                        planned Story for an available engineer. A pending Component needs
                        active-flow to check the catalog. Leave source and documentation
                        review for a specific handoff. Keep the current owner and next need.
                        """))
                .to("tack:act?id=pm-queue&toolProfile=" + WorkspaceReadonlyToolProfile.REVIEW_REQUEST_ID);
    }
}
