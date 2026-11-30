package us.nusun.tack.example.routine;

import jakarta.enterprise.context.ApplicationScoped;
import org.apache.camel.LoggingLevel;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.model.dataformat.JsonLibrary;
import us.nusun.tack.example.tool.ContractFirstScope;
import us.nusun.tack.example.tool.SoftwareTeamStaffing;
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

    private final ContractFirstScope platformScope;
    private final SoftwareTeamStaffing staffing;

    public DirectorRoutine(ContractFirstScope platformScope, SoftwareTeamStaffing staffing) {
        this.platformScope = platformScope;
        this.staffing = staffing;
    }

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
                        Mission anchor, active roster and capacity, staffing gates and escalations. Preserve exact Kaneo
                        workspace/project IDs and project slug, Mattermost team/channel IDs, Gitea system and component
                        owner/repo pairs, qualifying Epic and PO IDs, and verified readiness across thought updates.
                        """))
                .to("tack:thought-enter?name=director-root&maxTokens=450")
                .setProperty("cfIdpAnchor", method(platformScope, "anchor"))
                .setProperty(AgentRunAdmissionService.CAPACITY_MAXIMUM_PROPERTY, constant(MAX_ACTIVE_MISSION_RUNS))
                .filter(method(platformScope, "hasMissionScope").isEqualTo(false))
                    .setHeader(TackHeaders.PROMPT, constant("""
                            Read mission_roster with view coverage. Record active roles and remaining capacity.
                            PM is always required. A verified PM vacancy can be filled before any external foundation exists.
                            """))
                    .to("tack:act?id=director-startup-roster&toolProfile=" + ToolProfileRegistry.NONE_ID)
                    .to("direct:director-start-missing-runs")
                .end()
                .setProperty("decision.director-mission-complete.result", constant("no"))
                .loopDoWhile(exchangeProperty("decision.director-mission-complete.result").isNotEqualTo("yes"))
                    .filter(method(platformScope, "hasMissionScope"))
                        .to("direct:director-verify-staffing")
                    .end()
                    .to("direct:director-orientation")
                    .setHeader(TackHeaders.PROMPT, constant("""
                            Choose exactly one highest-value Director focus.
                            - staffing, when offered: verify the evidence for any required role missing from the roster.
                            - guidance: a fresh cross-role blocker, mission interpretation, or PO product-viability
                              question needs Director judgment.
                            - complete: all required Epic outcomes are accepted and done and no unresolved
                              delivery, architecture, QA, product, or mission blocker remains.
                            - wait: the mission is not complete and neither staffing nor Director judgment is useful now.
                            Director does not arbitrate routine merge authority or integrate pull requests. Architect owns
                            the integration queue for all current-mission PRs regardless of author. Director does not own
                            backlog decomposition; PO owns epic product outcomes and PM owns delivery flow.
                            Choose exactly one value.
                            """))
                    .choice()
                        .when(method(platformScope, "hasMissionScope"))
                            .to("tack:decide?id=director-focus&choices=guidance,complete,wait")
                        .otherwise()
                            .to("tack:decide?id=director-focus&choices=staffing,guidance,complete,wait")
                    .end()
                    .toD("direct:director-focus-${exchangeProperty.decision.director-focus.result}")
                .end()
                .end()
                .to("tack:thought-exit?name=director-root");

        from("direct:director-verify-staffing")
                .routeId("director-verify-staffing")
                .setBody(method(staffing, "eligible"))
                .filter(simple("${body.size} > 0"))
                    .to("direct:director-admit-staff")
                .end();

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
                        When supplied, "${exchangeProperty.cfIdpAnchor}" is the exact Kaneo project slug and
                        Mattermost channel name for this mission.
                        Read only the smallest fresh slice needed to rank Director focus: authoritative active AgentRun
                        coverage/capacity, verified staffing gates and new signs that missing-role gates can be resolved,
                        product completion and fresh Director-level escalations. Carry forward
                        verified repository readiness and exact locators when this orientation finds no contradictory evidence.
                        Do not audit normal Story/Test queue depth, assignment, merge readiness, dependency sequencing,
                        or role-local blockers; PM, ARCH, DEV, QA, and PO own those. Do not invent a mission-level blocker
                        from ordinary planned/to-do state. External artifacts never prove active AgentRun coverage.
                        Do not mutate.
                        """))
                .to("tack:act?id=director-orientation&toolProfile=" + WorkspaceReadonlyToolProfile.ID);

        from("direct:director-focus-staffing")
                .routeId("director-focus-staffing")
                .setHeader(TackHeaders.THOUGHT_PURPOSE, constant("""
                        Active role roster and capacity, verified mission project/channel and repository gates, and qualifying
                        Epic evidence. Preserve exact resource IDs, slugs, owner/repo pairs, assignee and Epic locators.
                        """))
                .to("tack:thought-enter?name=director-staffing-focus&maxTokens=400")
                .setHeader(TackHeaders.PROMPT, simple("""
                        When supplied, check the exact project slug and channel name "${exchangeProperty.cfIdpAnchor}".
                        Resolve each applicable staffing condition using the current mission and verified facts.
                        - Read mission_roster coverage for active roles and capacity. PM is always required.
                        - Verify a usable Kaneo mission project and team channel. These foundations make PO and ARCH required.
                        - Verify the mission system repository and the component repositories in Architect's documented map.
                          A single deployable component is sufficient when the map calls for one. Repository readiness is a gate
                          for DEV and QA only.
                        - Verify one PO-owned Epic in to-do or in-progress. Reuse the PO's exact Kaneo member ID or resolve
                          it by roster email. Use small assignee/status pages and stop at an attached epic label.

                        When evaluating DEV and QA, resolve both gates. Record each as verified ready, verified missing, or unknown,
                        with evidence. Preserve existing verified readiness and exact locators.
                        """))
                .to("tack:act?id=director-staffing-read&toolProfile=" + WorkspaceReadonlyToolProfile.ID)
                .to("direct:director-start-missing-runs")
                .to("tack:thought-exit?name=director-staffing-focus");

        from("direct:director-start-missing-runs")
                .routeId("director-start-missing-runs")
                .setHeader(TackHeaders.PROMPT, simple("""
                        Decide which missing AgentRuns are required now. Mission: ${exchangeProperty.mission.goal}
                        Assignable personas: ${bean:personaCatalog.agentRunStartAssignablePromptJson}
                        Available routines: ${bean:routineCatalog.startableJson}
                        Use the latest authoritative roster and capacity and the verified readiness in thought.
                        Startup roster evidence alone is sufficient for PM. Other roles require their verified gates.

                        Phase policy for an unfinished mission:
                        - Project Manager is always required.
                        - Once Kaneo project and team channel are usable, Product Owner and Architect are required.
                        - Once a PO-owned Epic with the epic label is to-do or in-progress AND Architect has established
                          the system repository plus the required component repository set, Developer and Quality Engineer
                          are required. Staffing can proceed while the Epic is still to-do.
                        - Keep already-required roles active through mission completion.
                        - Never duplicate an already-active role.
                        - Start one run for every missing required role that capacity allows. When a missing role has verified gates
                        and capacity remains, agentRuns must include it. If PM is missing, include it first.
                        Start each role's whole-mission routine.
                        Return {"agentRuns":[]} when no missing role is eligible or capacity prevents another start.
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
