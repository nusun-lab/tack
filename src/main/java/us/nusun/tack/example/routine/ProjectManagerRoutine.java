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

                Match names and roles by Kaneo user ID. Resolve missing IDs by email: DEV %s, ARCH %s.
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

                            Keep two decisions separate. Qualify detailed Stories as unassigned to-do
                            even while provisioning or engineering capacity is pending. Assign only
                            executable work on the in-progress Epic. Give DEV the first usable
                            journey and a ready successor. Keep ARCH available for integration.
                            Rebalance only unclaimed work. Verify the owner and notify both on a change.
                            If only chat setup is pending, serve an uncovered Epic or assign ready
                            work first. After a merge, deployment checks belong to engineering
                            and QA. Prefer secondary over repeating the same handoff.
                            - bootstrap: the Kaneo project, default lifecycle verification, or shared channel is missing.
                            - onboarding: an active teammate's channel membership is unverified, missing, or denied.
                              Compare the current roster with the last verified members. Prioritize this when a teammate
                              has a handoff to make or receive, including anyone staffed during kickoff.
                            - defect-flow: an unassigned PO-validated to-do Defect needs routing.
                            - planning: decompose or qualify Stories on the current Epic. Once covered,
                              prepare the PO's next to-do Epic while delivery proceeds. Name the target
                              Epic in your reason. Resolve gaps from new product or design decisions.
                            - active-flow: assign the first executable Story to DEV using the configured
                              identity, even before staffing. Fix a handoff missing its source first.
                              Name the Story, engineer and missing or newly available prerequisite.
                              Once DEV has a current task and a ready successor, use secondary.
                              A gap in provisioning or review needs ARCH's attention.
                            - documentation: maintain System project basics from the first available repository.
                              Use waits to publish them, then refresh for new repositories or pages. Verify
                              the PR is integrated before finishing. Other work may proceed independently.
                            - coordination: a new decision, unanswered blocker or PR mismatch needs
                              attention beyond the ticket. Routine assignments are visible in Kaneo.
                              ARCH integrates all PRs including initial contracts. DEV independently
                              reviews changes to established contracts when requested on the Epic.
                            - refresh: one project, work, or membership fact needs a targeted read before a decision.
                            - complete: every required Epic is accepted and done and no delivery or coordination blocker remains.
                            - secondary: check for an independent planning or documentation need.
                            Planning and delivery flow have the Kaneo write tools. Establish a grant problem with an actual
                            failed write. After acceptance, check for the next PO Epic by project before waiting.
                            An empty Epic queue calls for Product Owner scope before Story planning.
                            Use the lifecycle columns verified in Kaneo. The PM owns Story planning, assignment and
                            promotion to to-do. QA owns all System test scripts, including browser checks,
                            and the Test queue. Keep work on those scripts with QA through integration.
                            The Product Owner owns Epic status. Director starts roles. You choose
                            assignees using the configured Kaneo identities.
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
                        an unassigned priority Defect or a missing successor for DEV.
                        Do not reread the project when checking a specific dependency. Reuse the verified
                        project, channel, owner IDs and repository map. Compare the active contacts with
                        your last verified onboarding. A new contact needs onboarding.
                        Check child relations only for a changed acceptance target or a delivery gap.
                        Check a pending guide PR by repository and number. When it merges, hand the
                        new page path to documentation for an index check. Mark that handoff complete
                        only after verifying the link on main or in your open navigation PR.
                        Report one next action. Missing or unqualified Stories need planning.
                        A qualified Story awaiting a Component needs flow once it is available.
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
                            Use the project slug, check collisions and put only the Mission ID in
                            the channel purpose (250 characters maximum). Preserve the project
                            description and its mission marker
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
                        Route by affected behavior and existing ownership. Prefer DEV for Component
                        repairs. Give ARCH bounded integration work. Pass on the failed interaction,
                        release and QA evidence. Leave technical diagnosis to the engineer. An
                        unexpected response alone cannot establish deployment drift or a rebuild.
                        Leave it to-do for claim. For a merged fix the engineer handles verification
                        and QA handoff. QA owns closure. Report only a missing or changed dependency.
                        """ + engineeringIdentities))
                .to("tack:act?id=pm-defect-flow&toolProfile=" + DeliveryManagementToolProfile.ID);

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
                        without providing one. Check the boundary that can free an idle engineer
                        first. Include an independent consumer alongside a busy provider. For each
                        target return its name, System, API relationship and annotated repository URL.
                        Leave assignment, source verification and project reads to flow.
                        """))
                .to("tack:act?id=pm-readiness&toolProfile=" + WorkspaceReadonlyToolProfile.SYSTEM_ID)
                .setHeader(TackHeaders.PROMPT, simple("""
                        Readiness: ${exchangeProperty.act.pm-readiness.summary}
                        Choose assign to repair an incomplete source handoff on a claimed Story
                        or match a to-do Story to its Component and engineer. Name the user action and visible result.
                        Identify where the screen lives. Independent client and service Stories can
                        share one Component when their edits are independent. Follow the actual design.
                        Walk from an empty product to the first visible result. Prefer the
                        missing entry step over actions that presuppose it. Pair it with
                        independent work on that same journey using a contract and fixture.
                        Choose assign for a first buildable Story with a matching Component.
                        You select DEV for product code. No Director decision, second Component,
                        successful build or deployment is required to start implementation.
                        Reserve ARCH for independent technical work when integration is clear.
                        For operations sharing state, defer assignment until
                        the common implementation is usable. Prefer independent work in the
                        meantime. Use assign to verify a remembered merge dependency
                        in SCM before deferring. If a client exists, assign its first usable
                        interaction against the published contract even while its provider
                        is missing. Choose provision only if no ready work has a target.
                        A browser requirement alone does not imply a separate Component.
                        Otherwise defer for the unresolved prerequisite.
                        """ + engineeringIdentities))
                .to("tack:decide?id=pm-readiness-next&choices=assign,provision,defer")
                .choice()
                    .when(exchangeProperty("decision.pm-readiness-next.result").isEqualTo("assign"))
                        .setHeader(TackHeaders.DECISION, body())
                        .to("direct:pm-flow")
                    .when(exchangeProperty("decision.pm-readiness-next.result").isEqualTo("provision"))
                        .delay(30000).endChoice()
                    .otherwise()
                        .to("direct:pm-queue")
                .end()
                .to("tack:thought-exit?name=pm-active-flow-focus");

        from("direct:pm-flow")
                .routeId("pm-flow")
                .setHeader(TackHeaders.PROMPT, simple("""
                        Selected handoff: ${body.reason}
                        Catalog: ${exchangeProperty.act.pm-readiness.summary}
                        For a new assignment verify a story-labeled to-do child of the in-progress Epic. If qualification
                        is missing, return to planning. Never assign its parent or a future increment.
                        Read the chosen ticket and its siblings. Repair a missing source on an existing
                        Story before assigning overlapping work. For claimed work give the same engineer
                        the verified source in a comment and stop. Preserve owner and status. Skip complete handoffs.
                        Prioritize the earliest missing user interaction over refinements or actions
                        requiring it. If it is stuck, recover its actual prerequisite. Tell DEV what
                        comes first and why in the Story. Assign it when usable, even before staffing.
                        Assign ARCH only a short independent technical task with clear boundaries
                        and no competing review or provisioning work. Leave further work
                        unassigned when DEV has a ready successor.
                        Split a multi-owner outcome in planning. Keep promised controls and visible
                        results together. A caller still needs a place to commit its code.
                        Check catalog-info.yaml on main in the annotated repository. Verify the
                        Component, System and provided or consumed API. Can this change build on
                        main today? A fixture lets a client use a published contract. Two operations
                        on the same state need a common implementation. If a teammate is still
                        creating it, leave the dependent Story unassigned and prefer independent
                        work. Verify a pending merge in the base repository. Preserve ARCH review time.
                        Before assignment, ensure this Story's description names the verified
                        target Component and owner/repo. Add them with update_task even if no
                        placeholder exists. Preserve the criteria. If hosting is undecided,
                        return the question for ARCH. A verified contract alone is insufficient.
                        Use update_task_assignee only for a missing owner. Keep it to-do.
                        Read back this Story. Report its actual owner, status, Component and
                        source. Engineers claim and close their own work.
                        """ + engineeringIdentities))
                .to("tack:act?id=pm-flow&toolProfile=" + DeliveryManagementToolProfile.ID);

        from("direct:pm-focus-planning")
                .routeId("pm-focus-planning")
                .setHeader(TackHeaders.THOUGHT_PURPOSE, constant("""
                        Select the first unserved active PO Epic in product priority order. Reuse the SAME System on later increments.
                        Decompose one existing PO Epic into engineering Stories. Preserve exact Epic and Story IDs,
                        PO Gherkin, necessary technical investigations and independent delivery opportunities.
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
                        Work on one Epic per pass. Cover the active Epic first. Once its first
                        journey is qualified, return that handoff now. Prepare a successor in a
                        separate pass when active work is covered. Never assign here.
                        Reuse existing Stories. Revisit planned children with enough detail to qualify.
                        Before declaring coverage complete check the latest Epic decisions against
                        affected children. Replace superseded criteria in place. Preserve the original
                        intent and link the decision. Report unresolved contradictions to PO.
                        Read the Epic Gherkin and child relations. If coverage and qualification
                        are complete, return the next handoff. Never create missing parent work.
                        If none exists, report the missing Epic for the Product Owner and finish this activity.
                        Read any Architect technical backlog comments and fold concrete work into
                        relevant criteria or an investigation with a clear decision to make.
                        When PO reconciles acceptance, align the affected existing Stories and hand any premature
                        completion back to the assigned engineer. Raise unresolved product intent with PO.
                        Cover the journey with planned behavior Stories
                        even when the provider does not yet exist. Split by independently testable user
                        outcomes, risk and delivery order. A repository can support several Stories.
                        Trace a first-time user from an empty installation through entry,
                        action and visible result. Can they get started without seeded data,
                        privileged tools or an unexplained link? Cover each missing step.
                        Mark the first usable journey and order its prerequisites in the Stories.
                        Verify each necessary operation is explicitly in scope somewhere, including
                        how the person sees a saved result. A related title cannot prove coverage.
                        When client and service can start independently,
                        give each its own Story for that journey, with
                        one owner each. Name the provider or caller role in the title.
                        Until a Component exists, describe its job and leave the repository
                        open. The API repository holds the contract, never the implementation.
                        A guard belongs with its operation.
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
                        when assigning. Name who serves each screen. For a combined Component
                        include the controls and the operation together. For separate owners
                        link the UI Story to the operation it exercises.
                        Model the actual prerequisite. A published contract can support independent
                        client work before the provider deploys. Avoid unnecessary dependencies on QA.
                        This activity has Kaneo only. Use known Component names and product acceptance criteria,
                        never guess repository locators. Create unassigned planned Stories with story labels
                        and subtask relations beneath the Epic. Verify each relationship once. Add blocks
                        only for genuine dependencies. Read back the Epic children, then qualify each
                        Story whose outcome, observable acceptance, owning responsibility and
                        prerequisites are clear. Promote it to to-do now, without an assignee.
                        Capacity, provisioning and a known unfinished dependency affect assignment,
                        not qualification. Leave unclear work planned with the question and owner.
                        Verify statuses and report qualified tickets separately by Epic.
                        """))
                .to("tack:act?id=pm-planning&toolProfile=" + DeliveryManagementToolProfile.PLANNING);

        from("direct:pm-focus-coordination")
                .routeId("pm-focus-coordination")
                .to("direct:pm-awareness");

        from("direct:pm-awareness")
                .routeId("pm-awareness")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Use the selected handoff and known contacts. Read the relevant thread or
                        latest five messages once. No roster discovery. Skip routine assignments,
                        acknowledgments and unchanged status. Send one update only for a decision,
                        blocker or mismatch another person can act on now. Cite the exact ticket,
                        observed facts and next owner. Leave technical conclusions to engineering.
                        """))
                .to("tack:act?id=pm-awareness&toolProfile=" + TeamChatToolProfile.CHANNEL);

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
                        - active-flow: a new source, partial delivery or merge can unlock work
                          even without a board change. Verify before waiting for a reply.
                        - planning: qualify refined Stories or prepare the next to-do Epic before waiting.
                        - documentation: update System navigation for new pages or changed project basics.
                        - coordination: a concrete unresolved product, design, guide or coverage gap
                          needs its owner. Ask once. Leave the work and lifecycle with that owner.
                        - wait: assignments are covered and nothing changed. A qualified backlog
                          may remain unassigned. No status chatter.
                        Do not fill capacity with speculative tasks or duplicate a pending handoff.
                        """))
                .to("tack:decide?id=pm-capacity&lane=low-pass&choices=active-flow,planning,documentation,coordination,wait")
                .setHeader(TackHeaders.DECISION, body())
                .toD("direct:pm-focus-${exchangeProperty.decision.pm-capacity.result}");

        from("direct:pm-focus-wait")
                .routeId("pm-focus-wait")
                .delay(120000)
                .to("direct:pm-queue")
                // A board refresh alone cannot resolve a missing Component.
                .filter(exchangeProperty("decision.pm-readiness-next.result").isEqualTo("provision"))
                    .to("direct:pm-focus-active-flow")
                .end();

        from("direct:pm-queue")
                .routeId("pm-queue")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Read one unfiltered page with list_tasks for the verified projectId.
                        Report changed status or owner by taskId, including unassigned Defects.
                        When waiting on a handoff or in-review work, check the last five posts
                        once in the known private mission channel for new decisions, blockers or
                        Components. Stop there. In-review cannot tell you whether a PR merged.
                        Route changed prerequisites to active flow for verification.
                        """))
                .to("tack:act?id=pm-queue&toolProfile=" + WorkspaceReadonlyToolProfile.FLOW_ID);
    }
}
