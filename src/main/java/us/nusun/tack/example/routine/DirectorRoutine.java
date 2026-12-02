package us.nusun.tack.example.routine;

import jakarta.enterprise.context.ApplicationScoped;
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
import us.nusun.tack.framework.tool.ToolProfileRegistry;

import java.util.List;

@ApplicationScoped
public class DirectorRoutine extends RouteBuilder implements RoutineProvider {
    public static final String ID = "software-team/director";
    static final int MAX_ACTIVE_MISSION_RUNS = 7;


    public record AgentRunBatch(List<AgentRunRequest> agentRuns) {}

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
                        Mission outcomes, roster and capacity, staffing decisions and escalations. Preserve complete
                        references for evidence that affects a decision. Distinguish verified state from reports.
                        """))
                .to("tack:thought-enter?name=director-root&maxTokens=450")
                .setProperty(AgentRunAdmissionService.CAPACITY_MAXIMUM_PROPERTY, constant(MAX_ACTIVE_MISSION_RUNS))
                .setProperty(AgentRunAdmissionService.ONE_RUN_PER_PERSONA_PROPERTY, constant(true))
                .to("direct:director-focus-staffing")
                .setProperty("decision.director-mission-complete.result", constant("no"))
                .loopDoWhile(exchangeProperty("decision.director-mission-complete.result").isNotEqualTo("yes"))
                    .to("direct:director-orientation")
                    .setHeader(TackHeaders.PROMPT, constant("""
                            Choose exactly one highest-value Director focus.
                            - staffing: an active or imminent delivery responsibility lacks an owner on the roster.
                            - guidance: a fresh cross-role blocker, mission interpretation, or PO product-viability
                              question needs Director judgment.
                            - complete: all required Epic outcomes are accepted and done and no unresolved
                              delivery, architecture, QA, product, or mission blocker remains.
                            - wait: the mission is not complete and neither staffing nor Director judgment is useful now.
                            Before choosing wait, name the next unfinished prerequisite, who owns it, and whether
                            a current AgentRun covers that responsibility. Choose staffing when that owner is absent.
                            Director does not arbitrate routine merge authority or integrate pull requests. Architect owns
                            the integration queue for all current-mission PRs regardless of author. Director does not own
                            backlog decomposition; PO owns epic product outcomes and PM owns delivery flow.
                            Choose exactly one value.
                            """))
                    .to("tack:decide?id=director-focus&choices=staffing,guidance,complete,wait")
                    .filter(exchangeProperty("decision.director-focus.result").isEqualTo("staffing"))
                        .setHeader(TackHeaders.DECISION, body())
                    .end()
                    .toD("direct:director-focus-${exchangeProperty.decision.director-focus.result}")
                .end()
                .to("tack:thought-exit?name=director-root");

        from("direct:director-admit-staff")
                .routeId("director-admit-staff")
                .doTry()
                    .to("direct:start-agent-runs")
                .doCatch(SandboxAdmissionDeferredException.class)
                    .log(LoggingLevel.WARN, "Director deferred staffing while waiting for sandbox admission evidence: "
                            + "${exchangeProperty.CamelExceptionCaught.message}")
                    .setBody(constant(List.of()))
                .end();

        from("direct:director-orientation")
                .routeId("director-orientation")
                .setHeader(TackHeaders.PROMPT, simple("""
                        Check for changes that affect staffing, product completion, or Director-level escalations.
                        Reuse prior observations and inspect fresh state only when it can change your decision.
                        Use the mission roster for run status. Leave delivery sequencing with the team.
                        """))
                .to("tack:act?id=director-orientation&toolProfile=" + WorkspaceReadonlyToolProfile.ID);

        from("direct:director-focus-staffing")
                .routeId("director-focus-staffing")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Read mission_roster using scope history and view coverage. Decide which roles can advance
                        this mission now. Staff the owner of a blocking dependency and include useful parallel work.
                        Architect owns interface contracts, publication recovery, repository provisioning, and PR
                        integration. PM turns product Epics into assigned engineering work.
                        Developer implements assigned work. Product Owner and QA prepare acceptance and test coverage
                        while engineering is blocked. Account for completed roles and capacity.
                        """))
                .to("tack:act?id=director-staffing-read&toolProfile=" + ToolProfileRegistry.NONE_ID)
                .to("direct:director-start-missing-runs");

        from("direct:director-start-missing-runs")
                .routeId("director-start-missing-runs")
                .setHeader(TackHeaders.PROMPT, simple("""
                        Decide which missing AgentRuns are required now. Mission: ${exchangeProperty.mission.goal}
                        Assignable personas: ${bean:personaCatalog.agentRunStartAssignablePromptJson}
                        Available routines: ${bean:routineCatalog.startableJson}
                        Select the personas and whole-mission routines that can contribute now.
                        Use the latest roster and capacity. Prioritize the owner of any verified unmet prerequisite
                        before treating downstream work as ready. Account for running and completed teammates.
                        To intentionally reactivate a completed role for new work, include its latest completed AgentRun
                        ID in reactivateAfter. Leave it unset for ordinary staffing.
                        Leave room for future work if appropriate. Return {"agentRuns":[]} when no start is useful.
                        """))
                .to("tack:create?id=planned-agent-runs&schemaId=agent-run-request-list&schema=classpath:schemas/example/software-team/agent-run-requests-schema.json")
                .unmarshal().json(JsonLibrary.Jackson, AgentRunBatch.class)
                .setBody(simple("${body.agentRuns}"))
                .to("direct:director-admit-staff");

        from("direct:director-focus-guidance")
                .routeId("director-focus-guidance")
                .setHeader(TackHeaders.THOUGHT_PURPOSE, constant("""
                        One true Director-level escalation: mission interpretation, product viability, staffing, or a
                        cross-role conflict no existing role owns. Ordinary delivery flow is explicitly out of scope.
                        """))
                .to("tack:thought-enter?name=director-guidance-focus&maxTokens=350")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Read only recent current-mission team conversation needed for one Director-level intervention.
                        Respond when PO asks about product viability or mission interpretation, or when a cross-role blocker
                        needs a decision above PO/PM/ARCH/DEV/QA ownership. Do not invent source-control approval roles,
                        Story assignments, or delivery sequencing when existing role policy already owns them. Keep Product
                        Owner authority over epics and acceptance. Avoid generic status and avoid doing another role's work.
                        """))
                .to("tack:act?id=director-guidance&toolProfile=" + TeamChatToolProfile.ID)
                .to("tack:thought-exit?name=director-guidance-focus");

        from("direct:director-focus-complete")
                .routeId("director-focus-complete")
                .setProperty("decision.director-mission-complete.result", constant("yes"));

        from("direct:director-focus-wait")
                .routeId("director-focus-wait")
                .delay(120000);
    }
}
