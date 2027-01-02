package us.nusun.tack.example.routine;

import jakarta.enterprise.context.ApplicationScoped;
import us.nusun.tack.framework.run.AgentRun;
import us.nusun.tack.framework.run.AgentRunStore;
import org.apache.camel.LoggingLevel;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.model.dataformat.JsonLibrary;
import us.nusun.tack.example.tool.TeamChatToolProfile;
import us.nusun.tack.example.tool.WorkspaceReadonlyToolProfile;
import us.nusun.tack.framework.routine.RoutineProvider;
import us.nusun.tack.framework.inference.LlmPassType;
import us.nusun.tack.framework.run.AgentRunRequest;
import us.nusun.tack.framework.routine.RoutineDefinition;
import us.nusun.tack.framework.run.AgentRunAdmissionService;
import us.nusun.tack.framework.routine.TackHeaders;
import us.nusun.tack.framework.sandbox.SandboxAdmissionDeferredException;

import java.util.List;

import static org.apache.camel.builder.PredicateBuilder.and;

@ApplicationScoped
public class DirectorRoutine extends RouteBuilder implements RoutineProvider {
    public static final String ID = "software-team/director";
    static final int MAX_ACTIVE_MISSION_RUNS = 7;


    public record AgentRunBatch(List<AgentRunRequest> agentRuns) {}

    private final AgentRunStore runs;

    public DirectorRoutine(AgentRunStore runs) {
        this.runs = runs;
    }

    @Override
    public List<RoutineDefinition> routines() {
        return List.of(routine());
    }

    public RoutineDefinition routine() {
        return RoutineDefinition.builder(ID)
                .name("Director")
                .main("Direct mission execution and product viability through completion.", "direct:example-software-team-director")
                .defaultLane("high-pass")
                .withLaneBinding(LlmPassType.SYNTHESIS, "low-pass")
                .withLaneBinding(LlmPassType.CONSOLIDATION, "low-pass")
                .build();
    }

    // While either specialty has yet to join, decide admission directly from the
    // observation. A second focus decision was discarding observed staffing gaps.
    private boolean unstaffed(AgentRun current, String routineId) {
        return runs.runsByMission(current.missionId()).stream().noneMatch(run -> routineId.equals(run.routineId()));
    }

    @Override
    public void configure() {
        from("direct:example-software-team-director")
                .routeId("example-software-team-director")
                .setHeader(TackHeaders.THOUGHT_PURPOSE, constant("""
                        Cite the verified private mission channel, team, project and active Epic
                        in working memory. Keep the current product question and its thread,
                        last recognition, adoption outlook, roster gaps and decisions. Compress
                        engineering progress to user outcomes. Drop individual tests, PRs
                        and resolved handoffs unless you must personally act on them.
                        """))
                .to("tack:thought-enter?name=director-root&maxTokens=450")
                .setProperty(AgentRunAdmissionService.CAPACITY_MAXIMUM_PROPERTY, constant(MAX_ACTIVE_MISSION_RUNS))
                .setProperty(AgentRunAdmissionService.ONE_RUN_PER_PERSONA_PROPERTY, constant(true))
                .to("direct:director-focus-staffing")
                .setProperty("decision.director-mission-complete.result", constant("no"))
                .loopDoWhile(exchangeProperty("decision.director-mission-complete.result").isNotEqualTo("yes"))
                    .to("direct:director-check-progress")
                    .setHeader("directorRoster", method("missionRosterService",
                            "rosterView(${exchangeProperty.mission.id}, 'history', 'coverage', null, null, null, ${exchangeProperty.agentRunCapacityMaximum})"))
                    .setHeader(TackHeaders.PROMPT, simple("""
                            You alone staff roles here. Never delegate staffing to a teammate.
                            Initial staffing is checked separately. A deferred specialty is healthy.
                            Current AgentRuns:
                            ${header.directorRoster}

                            Choose exactly one highest-value Director focus. Acceptance ends a milestone.
                            Keep the team available through PO investment review. A new Epic reuses the team.
                            Never restart a completed PO solely because all work was accepted.
                            Reassess completion even on an unchanged update. Distinguish an outstanding
                            mission commitment from feedback the PO wants before investing again.
                            A prerequisite being built is normal. Do not chase routine handoffs.
                            Never add gates. Implementation PRs precede deployed acceptance evidence.
                            - staffing (when offered): replace a failed owner, recover declined admission
                              or reactivate a completed role for new work.
                            - milestone: set direction once at kickoff. Later name the new achievement
                              and who earned credit. An unfinished task or reminder is not a milestone.
                            - direction: test the PO's adoption case at first definition or when actual
                              use changes the evidence. Follow through on a new product tradeoff.
                            - guidance: recover a missing private channel ID once PM has onboarded you,
                              or resolve a fresh cross-role blocker, mission interpretation or PO question.
                            - complete: all required Epic outcomes are accepted and done and no unresolved
                              delivery, architecture, QA, product, or mission blocker remains.
                            - wait: name the unfinished commitment and the change you expect.
                              A parked idea or optional future trial alone needs no monitoring.
                            """))
                    .removeHeader("directorRoster")
                    .to("direct:director-select-focus")
                    .filter(exchangeProperty("decision.director-focus.result").isEqualTo("staffing"))
                        .setProperty("directorStaffingReason", simple("${body.reason}"))
                    .end()
                    .toD("direct:director-focus-${exchangeProperty.decision.director-focus.result}")
                .end()
                .to("tack:thought-exit?name=director-root");

        from("direct:director-admit-staff")
                .routeId("director-admit-staff")
                .split(body())
                    .doTry()
                        .to("direct:start-agent-run")
                    .doCatch(SandboxAdmissionDeferredException.class)
                        .log(LoggingLevel.WARN, "Director deferred staffing while waiting for sandbox admission evidence: "
                                + "${exchangeProperty.CamelExceptionCaught.message}")
                    .end()
                .end();

        from("direct:director-check-progress")
                .routeId("director-check-progress")
                .choice()
                    .when(exchange -> unstaffed(exchange.getProperty("agentRun", AgentRun.class), ApplicationDeveloperRoutine.ID)
                            || unstaffed(exchange.getProperty("agentRun", AgentRun.class), QualityEngineerRoutine.ID))
                        .setProperty("directorStaffingChecked", constant(true))
                        .to("direct:director-orientation")
                        .setProperty("directorStaffingReason", simple("""
                                Active backlog: ${exchangeProperty.act.director-orientation.summary}
                                Scaffold evidence: ${exchangeProperty.directorScaffolds}
                                """))
                        .to("direct:director-focus-staffing")
                    .otherwise()
                        .removeProperty("directorStaffingChecked")
                        .to("direct:director-team-update")
                .end();

        // Do not reconsider a deferred admission on the very same observation.
        from("direct:director-select-focus")
                .routeId("director-select-focus")
                .choice()
                    .when(exchangeProperty("directorStaffingChecked").isEqualTo(true))
                        .to("tack:decide?id=director-focus&choices=guidance,milestone,direction,complete,wait")
                    .otherwise()
                        .to("tack:decide?id=director-focus&choices=staffing,guidance,milestone,direction,complete,wait")
                .end();

        from("direct:director-team-update")
                .routeId("director-team-update")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Read one page of get_channel_messages (per_page=5) with the verified
                        private channel ID. If unavailable check the current Epic only.
                        Look for a PO adoption question or reply, including the known thread.
                        Report one new escalation, achievement, product decision or acceptance.
                        On no change stop. Recover missing channel coordinates in guidance only.
                        Leave engineering handoffs to their owners.
                        """))
                .to("tack:act?id=director-team-update&toolProfile=" + WorkspaceReadonlyToolProfile.STATUS_ID);

        from("direct:director-orientation")
                .routeId("director-orientation")
                .removeProperty("directorScaffolds")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Check the active Epic and its implementation Stories only. Reuse the verified
                        project or locate it by mission ID. Read get_task_relations for the Epic and
                        get_task for the first relevant Story. This check establishes testable
                        intent. Report the Epic, acceptance target and linked implementation Story.
                        A qualified to-do Story is sufficient even with no assignee, Component,
                        QA ticket or deployed code. QA writes the tests from these requirements.
                        SUCCEEDED for this evidence, PARTIAL if only the implementation target
                        is missing, NOOP for missing decomposition or planned placeholders alone.
                        Include any known Component for DEV. Verify repositories separately.
                        """))
                .to("tack:act?id=director-orientation&toolProfile=" + WorkspaceReadonlyToolProfile.BACKLOG_ID)
                .filter(and(exchangeProperty("act.director-orientation.interrupted").isNotEqualTo(true),
                        exchangeProperty("act.director-orientation.outcome").in("SUCCEEDED", "PARTIAL")))
                    .setHeader(TackHeaders.PROMPT, simple("""
                            Backlog: ${exchangeProperty.act.director-orientation.summary}
                            Without a qualified Story on an active Epic return NOOP. Otherwise
                            query the mission System by exact name with verbose=true. Return its
                            annotated source repository for QA even before assignment. If DEV has a target,
                            follow the matching hasPart Component by exact name with verbose=true.
                            Confirm its System and annotated source repository match that work.
                            A provider or consumer can qualify. Omit missing or unrelated targets.
                            Return SUCCEEDED with verified repository coordinates for both, PARTIAL
                            with just the System for QA or NOOP when the System is missing.
                            """))
                    .to("tack:act?id=director-system&toolProfile=" + WorkspaceReadonlyToolProfile.SYSTEM_ID)
                    .filter(and(exchangeProperty("act.director-system.interrupted").isNotEqualTo(true),
                            exchangeProperty("act.director-system.outcome").in("SUCCEEDED", "PARTIAL")))
                        .setProperty("directorScaffolds", exchangeProperty("act.director-system.summary"))
                    .end()
                .end();

        from("direct:director-focus-staffing")
                .routeId("director-focus-staffing")
                .setHeader("directorRoster", method("missionRosterService",
                        "rosterView(${exchangeProperty.mission.id}, 'history', 'runs', null, null, null, ${exchangeProperty.agentRunCapacityMaximum})"))
                .setHeader(TackHeaders.PROMPT, simple("""
                        Staff uncovered work now using the latest observations.
                        Assignable personas: ${bean:personaCatalog.agentRunStartAssignablePromptJson}
                        Available routines: ${bean:routineCatalog.startableJson}
                        Mission roster (maximum ${exchangeProperty.agentRunCapacityMaximum} active runs):
                        ${header.directorRoster}

                        Latest staffing evidence (supersedes older absences and placeholders):
                        ${exchangeProperty.directorStaffingReason}

                        With no teammates start only the Project Manager, Product Owner and Architect.
                        Reuse the active roster. A deferred role may now have work even while others are busy.
                        For the first QA or DEV start require a decomposed active Epic with acceptance
                        scenarios and qualified Stories. Start QA now with the scaffolded System
                        repository, including on a System-only PARTIAL result. QA needs no owner,
                        Test ticket, Component or deployment to start authoring. Separately,
                        start DEV with concrete work in its matching
                        scaffolded Component repository. A contract PR, proposed repository or
                        unrelated Component never qualifies. No need to wait for a deployment.
                        Use the current backlog and scaffold evidence above. Missing evidence
                        defers that role. Start both together when both are ready.
                        For input.context copy stable locators only: System and Component owner/repo,
                        Kaneo project and Epic IDs, channel ID. Omit assignments and progress.
                        Check the latest run per persona. Select whole-mission routines.
                        For a first start, retry after a decline, or replacement after failure use
                        personaId, routineId and optional input only. A restart can leave an active project
                        with no prior runs. Trust the current roster. Never use another role's run ID.
                        To intentionally reactivate a completed role for new work, include its latest completed AgentRun
                        ID in reactivateAfter. Leave it unset for ordinary staffing. For pending Developer or QA
                        PRs, select the Architect's whole-mission routine when no Architect is active. Use the
                        latest completed Architect run ID from this mission history for reactivation.
                        Likewise reactivate a completed PO if an Epic is ready but still unaccepted.
                        Return {"agentRuns":[]} when no start is useful.
                        """))
                .removeHeader("directorRoster")
                .removeProperty("directorStaffingReason")
                .to("tack:create?id=planned-agent-runs&schemaId=agent-run-request-list&schema=classpath:schemas/example/software-team/agent-run-requests-schema.json")
                .unmarshal().json(JsonLibrary.Jackson, AgentRunBatch.class)
                .setBody(simple("${body.agentRuns}"))
                .to("direct:director-admit-staff");

        from("direct:director-focus-guidance")
                .routeId("director-focus-guidance")
                .setHeader(TackHeaders.THOUGHT_PURPOSE, constant("""
                        One true Director-level escalation: mission interpretation, product viability, staffing, or a
                        cross-role conflict no existing role owns. An ownership cycle needs your intervention.
                        QA closes executed Tests after integration regardless of verdict. PO decides acceptance
                        separately. Direct the named owner to the next action. Challenge low-value churn.
                        """))
                .to("tack:thought-enter?name=director-guidance-focus&maxTokens=350")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Recover a missing private channel ID once after PM onboarding. Remember
                        it for team updates. Without an issue stop there. Resolve a concrete
                        cross-role issue once. Keep technical
                        handoffs with the team. PM routes application work to DEV. Protect ARCH's
                        time for architecture, provisioning and integration. Verify any claimed
                        access denial in the engineer's implementation activity before escalating.
                        Leave sequencing to PM. A review request belongs
                        with the engineers. Do not act as a relay for routine approvals.
                        Normal build or implementation time needs no intervention. Avoid repeating a prior notice.
                        Respond when PO asks about product viability or mission interpretation, or when a cross-role blocker
                        needs a decision above PO/PM/ARCH/DEV/QA ownership. Do not invent source-control approval roles,
                        Story assignments, or delivery sequencing when existing role policy already owns them. Keep Product
                        Owner authority over epics and acceptance. Avoid generic status and avoid doing another role's work.
                        """))
                .to("tack:act?id=director-guidance&toolProfile=" + TeamChatToolProfile.ID)
                .to("tack:thought-exit?name=director-guidance-focus");

        from("direct:director-focus-direction")
                .routeId("director-focus-direction")
                .setHeader(TackHeaders.PROMPT, constant("""
                        In the private mission channel, read the PO's case and answer in its thread.
                        Who would try this first, what would they have to give up and why return?
                        Offer one independent counterexample or alternative. Ask what observable result
                        would justify wider use. A passing demonstration leaves room for doubt.
                        If the PO answered, weigh the new evidence and let a sound decision stand.
                        Leave the decision with PO. Never prescribe tickets, set a release gate or
                        repeat an unchanged challenge. Retain the thread and what would change your mind.
                        """))
                .to("tack:act?id=director-direction&toolProfile=" + TeamChatToolProfile.CHANNEL);

        from("direct:director-focus-milestone")
                .routeId("director-focus-milestone")
                .setHeader(TackHeaders.PROMPT, simple("""
                        Selected occasion: ${body.reason}
                        Use the last team update and verified private channel. If missing, unchanged
                        or already recognized, return NOOP. No roster or channel discovery here.
                        At kickoff explain the user outcome. Later credit the contributors by name,
                        explain what now works and give one user-centered priority or reason to rest.
                        Only PO can confirm acceptance. Post once and retain the milestone.
                        """))
                .to("tack:act?id=director-milestone&toolProfile=" + TeamChatToolProfile.CHANNEL);

        from("direct:director-focus-complete")
                .routeId("director-focus-complete")
                .choice()
                    .when(exchange -> ProductOwnerRoutine.activeForMission(runs, exchange.getProperty("agentRun",
                            AgentRun.class).missionId()))
                        .to("direct:director-focus-wait")
                    .otherwise()
                        .setProperty("decision.director-mission-complete.result", constant("yes"))
                .end();

        from("direct:director-focus-wait")
                .routeId("director-focus-wait")
                .choice()
                    .when(exchangeProperty("directorStaffingChecked").isEqualTo(true))
                        .delay(30000).endChoice()
                    .otherwise()
                        .delay(120000)
                .end();
    }
}
