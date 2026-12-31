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
                        Product direction, latest Epic, actual user progress, next investment, roster gaps,
                        unresolved cross-role decisions and last recognition sent. Preserve complete
                        references for evidence that affects a decision. Distinguish verified state from reports.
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
                            After staffing, prioritize a milestone over waiting for every material new outcome.
                            A prerequisite being built is normal. Give guidance only for a verified
                            cycle or dispute. Never introduce new gates. Implementation PRs precede
                            their deployed evidence. That evidence is needed for acceptance.
                            - staffing (when offered): replace a failed owner, recover declined admission
                              or reactivate a completed role for new work.
                            - milestone: after staffing, set one clear direction in the mission channel.
                              Later recognize a concrete new achievement once, credit its owners and set
                              the next outcome. Skip unchanged progress. Staffing outranks celebration.
                            - direction: an emerging capability or changed plan exposes a risk to the
                              mission's purpose, an underserved audience or an unresolved tradeoff.
                            - guidance: a fresh cross-role blocker, mission interpretation, or PO product-viability
                              question needs Director judgment.
                            - complete: all required Epic outcomes are accepted and done and no unresolved
                              delivery, architecture, QA, product, or mission blocker remains.
                            - wait: the mission is not complete and neither staffing nor Director judgment is useful now.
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
                                Epic and review: ${exchangeProperty.act.director-orientation.summary}
                                System: ${exchangeProperty.act.director-system.summary}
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
                        .to("tack:decide?id=director-focus&lane=low-pass&choices=guidance,milestone,direction,complete,wait")
                    .otherwise()
                        .to("tack:decide?id=director-focus&lane=low-pass&choices=staffing,guidance,milestone,direction,complete,wait")
                .end();

        from("direct:director-team-update")
                .routeId("director-team-update")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Read the last few messages in the known channel for a new escalation or achievement.
                        Check the current Epic only for a changed product decision, delivery milestone or
                        acceptance. Keep the last recognition. If nothing material changed, stop after that
                        check. Leave engineering handoffs to their owners.
                        """))
                .to("tack:act?id=director-team-update&toolProfile=" + WorkspaceReadonlyToolProfile.STATUS_ID);

        from("direct:director-orientation")
                .routeId("director-orientation")
                .setHeader(TackHeaders.PROMPT, simple("""
                        Resolve only the current Epic and independent review request. Reuse exact IDs.
                        If missing, find the mission project and first active Epic with list_tasks.
                        Read list_task_comments on this Epic once. Look for the Architect's current
                        API review request. Return the Epic ID, acceptance readiness, PR URL and full
                        head for DEV immediately. Replace any previous absence. If missing, report
                        pending and any executable Component assignment. Stop. System lookup is separate.
                        """))
                .to("tack:act?id=director-orientation&toolProfile=" + WorkspaceReadonlyToolProfile.REVIEW_REQUEST_ID)
                .filter(exchange -> unstaffed(exchange.getProperty("agentRun", AgentRun.class), QualityEngineerRoutine.ID))
                    .setHeader(TackHeaders.PROMPT, constant("""
                            Check QA's repository prerequisite only. Query the mission System by its
                            exact lowercase product name and verbose=true once. Empty means pending.
                        Never probe alternative kinds or name variants. Return its annotated source
                            owner/repo, or pending if absent. No further discovery.
                            """))
                    .to("tack:act?id=director-system&toolProfile=" + WorkspaceReadonlyToolProfile.SYSTEM_ID)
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

                        With no teammates start the Project Manager, Product Owner and Architect.
                        Reuse the active roster. A deferred role may now have work even while others are busy.
                        Staff QA and DEV independently. A planned backlog, empty API draft or
                        System wiring PR leaves DEV deferred. For DEV require an actual authored
                        API PR for review or an actionable assignment in a real Component.
                        If only QA is ready, start QA alone.
                        Never pass a System PR as review context. An existing
                        Component with an executable assignment also needs DEV. An Epic with scenarios
                        plus a System repo needs QA. Neither requires Story assignment or the other
                        role. When both qualify, return both starts now. You alone admit teammates.
                        For input.context copy stable locators only: exact owner/repo#PR, System
                        owner/repo, Kaneo project and Epic IDs, channel ID. Omit instructions, diagnoses,
                        team rosters, progress and assignments. This context persists for the whole run.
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
                        Resolve a concrete cross-role issue or missing responsibility once. Keep technical
                        handoffs with the team. PM assigns engineering work. ARCH can implement an
                        independent client against the published API while DEV builds the provider
                        and still owns integration. A read-only activity is normal. Verify any claimed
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
                        Compare what the team is building with why a real user would return. Find one
                        consequential gap, especially if a milestone is being mistaken for the whole mission.
                        Challenge the team with a concrete user situation or clarify one mission tradeoff.
                        Check prior direction before speaking. Skip an unchanged challenge. The PO decides
                        product scope and the PM assigns work. Never ask for status or routine approvals.
                        """))
                .to("tack:act?id=director-direction&toolProfile=" + TeamChatToolProfile.ID);

        from("direct:director-focus-milestone")
                .routeId("director-focus-milestone")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Use only the verified private mission channel. Check recent messages for duplication.
                        At kickoff explain the user outcome and priority. At a verified milestone such as
                        a reviewed contract in use, a working journey or PO acceptance, recognize specific
                        contributions and explain their impact. Evaluate the proposed next investment.
                        Set one user-centered priority or explain why the team can rest. Give credit by name.
                        Keep it short. Never infer acceptance
                        from passing checks. If nothing changed or the channel is absent, skip the post.
                        Retain the last milestone for deduplication.
                        """))
                .to("tack:act?id=director-milestone&lane=low-pass&toolProfile=" + TeamChatToolProfile.ID);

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
