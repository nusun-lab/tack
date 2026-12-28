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
                    .setHeader("directorRoster", method("missionRosterService",
                            "rosterView(${exchangeProperty.mission.id}, 'history', 'coverage', null, null, null, ${exchangeProperty.agentRunCapacityMaximum})"))
                    .setHeader(TackHeaders.PROMPT, simple("""
                            For delivery check all SIX roles individually: Director, PM, PO, Architect, Developer,
                            Quality Engineer (QA). Missing initial QA means choose staffing now, even before coding.
                            Mission history, newest first. Only accepted, scheduled and running roles cover work.
                            Replace a failed required role promptly unless a newer run covers it. A failed QA
                            leaves verification uncovered. Failed engineering leaves its PRs or merges uncovered.
                            An open Epic ready for acceptance needs a live PO. A completed run has exited
                            and cannot act. Reactivate a completed PO for missing acceptance. Use staffing
                            for these gaps.
                            Current AgentRuns:
                            ${header.directorRoster}

                            Choose exactly one highest-value Director focus. Acceptance ends a milestone.
                            Keep the team available through PO investment review. A new Epic reuses the team.
                            Never restart a completed PO solely because all work was accepted.
                            After staffing, prioritize a milestone over waiting for every material new outcome.
                            If two owners are waiting on each other, choose guidance and break the cycle now.
                            - staffing: an active or imminent delivery responsibility lacks an owner on the roster.
                              A Developer or QA PR awaiting integration with no active Architect requires staffing now.
                              Reactivate the Architect even if its provisioning run completed. PO, PM and QA lack
                              merge tools. Waiting for their response cannot cover the missing integration role.
                            - milestone: after staffing, set one clear direction in the mission channel.
                              Later recognize a concrete new achievement once, credit its owners and set
                              the next outcome. Skip unchanged progress. Staffing outranks celebration.
                            - guidance: a fresh cross-role blocker, mission interpretation, or PO product-viability
                              question needs Director judgment.
                            - complete: all required Epic outcomes are accepted and done and no unresolved
                              delivery, architecture, QA, product, or mission blocker remains.
                            - wait: the mission is not complete and neither staffing nor Director judgment is useful now.
                            Use this roster for actual coverage. Choose staffing when an uncovered responsibility can
                            make useful progress, including parallel preparation for a later delivery milestone.
                            PO acceptance is the final judgment after delivery. An open Epic alone is normal.
                            Allow newly started teammates to do their work before checking their outputs.
                            """))
                    .removeHeader("directorRoster")
                    .to("tack:decide?id=director-focus&lane=low-pass&choices=staffing,guidance,milestone,complete,wait")
                    .filter(exchangeProperty("decision.director-focus.result").isEqualTo("staffing"))
                        .setProperty("directorStaffingReason", simple("${body.reason}"))
                    .end()
                    .toD("direct:director-focus-${exchangeProperty.decision.director-focus.result}")
                    .filter(exchangeProperty("decision.director-mission-complete.result").isNotEqualTo("yes"))
                        .to("direct:director-orientation")
                    .end()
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

        from("direct:director-orientation")
                .routeId("director-orientation")
                .setHeader(TackHeaders.PROMPT, simple("""
                        The next decision receives fresh role coverage automatically. Keep the project, Epic IDs
                        and channel ID. Once known, skip workspace/team discovery. Check the latest project Epics
                        and recent channel messages for a changed decision or new user value. Look for a first
                        working journey, an accepted increment or two owners waiting on one another.
                        Compare the next investment with the vision. Identify the people and impact of an
                        unrecognized milestone. If unchanged, report the single pending dependency and stop.
                        """))
                .to("tack:act?id=director-orientation&toolProfile=" + WorkspaceReadonlyToolProfile.STATUS_ID);

        from("direct:director-focus-staffing")
                .routeId("director-focus-staffing")
                .setHeader("directorRoster", method("missionRosterService",
                        "rosterView(${exchangeProperty.mission.id}, 'history', 'runs', null, null, null, ${exchangeProperty.agentRunCapacityMaximum})"))
                .setHeader(TackHeaders.PROMPT, simple("""
                        Decide which missing AgentRuns are required now. Mission: ${exchangeProperty.mission.goal}
                        Assignable personas: ${bean:personaCatalog.agentRunStartAssignablePromptJson}
                        Available routines: ${bean:routineCatalog.startableJson}
                        Mission roster (maximum ${exchangeProperty.agentRunCapacityMaximum} active runs):
                        ${header.directorRoster}

                        Recent staffing rationale, when available:
                        ${exchangeProperty.directorStaffingReason}

                        For contract-first delivery start all five teammates at kickoff: PM, PO, Architect,
                        Developer and Quality Engineer. Include Quinn (quality-engineer) for early test design,
                        fixtures and exploratory planning. DEV reviews the Architect's API PR before coding.
                        Staff unmet responsibilities from the mission and current evidence. Consider what each missing
                        teammate can start in parallel while other work is in flight. List teammates who can begin
                        useful work immediately before those preparing for later milestones.
                        Check the latest run per persona. Select whole-mission routines.
                        Replace a FAILED teammate with an ordinary request containing only personaId and routineId.
                        Never set reactivateAfter for failed or active runs. A declined request starts nobody.
                        Check history again for a newer run before retrying.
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
                        Check the recent mission channel for a stalled handoff. If the same PR is repeatedly
                        waiting on an unavailable reviewer, route it once to its owner. DEV reviews the API on
                        the Epic, ARCH reviews DEV/QA code and owns merges. Reassess missing roles at staffing.
                        If implementation is waiting on missing Components after API merges, remind ARCH once to
                        verify Registry publications and run Component golden paths. PM then assigns Stories before
                        DEV starts. API repositories are contract sources only.
                        Normal build or implementation time needs no intervention. Avoid repeating a prior notice.
                        Respond when PO asks about product viability or mission interpretation, or when a cross-role blocker
                        needs a decision above PO/PM/ARCH/DEV/QA ownership. Do not invent source-control approval roles,
                        Story assignments, or delivery sequencing when existing role policy already owns them. Keep Product
                        Owner authority over epics and acceptance. Avoid generic status and avoid doing another role's work.
                        """))
                .to("tack:act?id=director-guidance&toolProfile=" + TeamChatToolProfile.ID)
                .to("tack:thought-exit?name=director-guidance-focus");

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
                .to("tack:act?id=director-milestone&toolProfile=" + TeamChatToolProfile.ID);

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
                    .when(exchange -> exchange.getProperty("act.director-orientation.outcome") != null
                            && exchange.getProperty("act.director-milestone.outcome") == null)
                        .to("direct:director-focus-milestone")
                    .otherwise()
                        .delay(120000)
                .end();
    }
}
