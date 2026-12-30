package us.nusun.tack.framework.run;

import static us.nusun.tack.framework.FrameworkText.firstNonBlank;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.apache.camel.Body;
import org.apache.camel.Exchange;
import org.apache.camel.ExchangeProperty;
import org.apache.camel.LoggingLevel;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.component.kafka.KafkaConstants;
import org.apache.camel.model.dataformat.JsonLibrary;
import us.nusun.tack.framework.profiler.RunTimeline;
import us.nusun.tack.framework.routine.RoutineCatalog;
import us.nusun.tack.framework.routine.RoutineDefinition;

import java.util.List;
import java.util.Map;
import java.util.Objects;

@ApplicationScoped
public class AgentRunRoute extends RouteBuilder {
    @Inject RoutineCatalog routines;
    @Inject AgentRunProjectionManager projections;
    @Inject AgentRunStore agentRuns;
    @Inject AgentRunAdmissionService admissions;
    @Inject ObjectMapper mapper;
    @Inject RunTimeline timeline;

    @Override
    public void configure() {
        if (timeline != null) getContext().addLifecycleStrategy(timeline);
        errorHandler(noErrorHandler());

        from("direct:start-agent-run")
                .routeId("start-agent-run")
                .setBody(exchange -> {
                    Object input = exchange.getMessage().getBody();
                    AgentRunRequest request = input instanceof AgentRunRequest typed
                            ? typed : mapper.convertValue(input, AgentRunRequest.class);
                    exchange.setProperty("singleRunRequest", request);
                    return List.of(request);
                })
                .to("direct:start-agent-runs")
                .setBody(exchange -> {
                    var request = exchange.getProperty("singleRunRequest", AgentRunRequest.class);
                    exchange.removeProperty("singleRunRequest");
                    var handles = exchange.getMessage().getBody(List.class);
                    if (!handles.isEmpty()) {
                        return handles.getFirst();
                    }
                    var mission = exchange.getProperty("mission", Mission.class);
                    var parent = exchange.getProperty("agentRun", AgentRun.class);
                    return new AgentRunHandle(null, mission.id(), parent == null ? null : parent.id(),
                            request.personaId(), request.routineId(), request.subroutineId(), "declined");
                })
                .filter(simple("${body.status} == 'declined'"))
                    .log(LoggingLevel.WARN, "Staffing declined for ${body.personaId}. Check active coverage "
                            + "and latest status. Only completed roles take reactivateAfter.")
                .end();

        from("direct:start-agent-runs")
                .routeId("start-agent-runs")
                .validate(exchangeProperty("mission").isNotNull())
                .validate(body().isInstanceOf(List.class))
                .bean(admissions, "admitAll")
                .to("direct:publish-accepted-agent-runs");

        from("direct:publish-accepted-agent-runs")
                .routeId("publish-accepted-agent-runs")
                .split(body())
                    .setBody(method(this, "scheduledEvent"))
                    .setProperty("scheduledRun", body())
                    .to("direct:publish-scheduled-agent-run")
                .end()
                .setBody(method(this, "publicationResults"));

        // Retry only this event with the original identity, never admission or the batch.
        from("direct:publish-scheduled-agent-run")
                .routeId("publish-scheduled-agent-run")
                .errorHandler(defaultErrorHandler())
                .onException(Exception.class)
                    .maximumRedeliveries(1).redeliveryDelay(0)
                    .handled(true)
                    .process(this::publicationFailed)
                    .log(LoggingLevel.WARN, "Schedule publish failed after retry for ${exchangeProperty.scheduledRun.agentRunId}, see run status")
                .end()
                .setHeader(KafkaConstants.KEY, simple("${body.agentRunId}"))
                .marshal().json(JsonLibrary.Jackson, AgentRunScheduled.class)
                .convertBodyTo(String.class)
                .to("kafka:{{agent-run.scheduled.topic:agent-runs.scheduled}}");

        from("kafka:{{agent-run.scheduled.topic:agent-runs.scheduled}}"
                + "?groupId={{agent-run.scheduled.consumer.group:agent-run-scheduler}}"
                + "&autoOffsetReset=earliest"
                + "&maxPollRecords=1"
                + "&maxPollIntervalMs=900000")
                .routeId("agent-run-scheduled-consumer")
                .autoStartup("{{agent-run.scheduled.consumer.enabled:true}}")
                .unmarshal().json(JsonLibrary.Jackson, AgentRunScheduled.class)
                .to("direct:handle-agent-run-scheduled");

        from("direct:handle-agent-run-scheduled")
                .routeId("handle-agent-run-scheduled")
                .validate(body().isInstanceOf(AgentRunScheduled.class))
                .choice()
                    .when(method(agentRuns, "startIfEligible"))
                        .wireTap("direct:execute-agent-run")
                        .endChoice()
                    .otherwise()
                        .log(LoggingLevel.DEBUG, "Ignoring duplicate or ineligible AgentRunScheduled missionId=${body.missionId} agentRunId=${body.agentRunId}")
                .end();

        from("direct:execute-agent-run")
                .routeId("execute-agent-run")
                .doTry()
                    .validate(body().isInstanceOf(AgentRunScheduled.class))
                    .bean(this, "restoreAgentRunContext")
                    .toD("${exchangeProperty.agentRunRouteUri}")
                    .bean(this, "completeAgentRun")
                .doCatch(Exception.class)
                    .bean(this, "failAgentRun")
                .doFinally()
                    .process(exchange -> {
                        if (timeline != null) timeline.finish(exchange.getProperty("agentRun", AgentRun.class));
                    })
                .end();
    }

    private void publicationFailed(Exchange exchange) {
        var scheduled = exchange.getProperty("scheduledRun", AgentRunScheduled.class);
        AgentRun failed = agentRuns.failIfUnscheduled(scheduled);
        if (failed != null) {
            projections.recordSchedulingFailure(agentRuns.requireMission(failed.missionId()), failed);
        }
    }

    public List<AgentRunHandle> publicationResults(@Body List<AgentRunHandle> handles) {
        return handles.stream().map(handle -> {
            AgentRun run = agentRuns.getRun(handle.agentRunId());
            if (run != null && AgentRun.STATUS_FAILED.equals(run.status())) {
                return new AgentRunHandle(run.id(), run.missionId(), run.parentAgentRunId(), run.personaId(),
                        run.routineId(), run.subroutineId(), run.status());
            }
            return handle;
        }).toList();
    }

    public AgentRunScheduled scheduledEvent(@Body AgentRunHandle handle) {
        return new AgentRunScheduled(handle.missionId(), handle.agentRunId());
    }

    public void completeAgentRun(@ExchangeProperty("agentRun") AgentRun run, Exchange exchange) {
        if (run != null && !AgentRun.STATUS_COMPLETE.equals(run.status()) && !AgentRun.STATUS_FAILED.equals(run.status())) {
            run.status(AgentRun.STATUS_COMPLETE);
            projections.record(exchange, "AGENT_RUN_COMPLETED");
        }
    }

    public void failAgentRun(@ExchangeProperty("agentRun") AgentRun run, Exchange exchange) {
        Exception failure = exchange.getProperty(Exchange.EXCEPTION_CAUGHT, Exception.class);
        if (run != null) {
            run.status(AgentRun.STATUS_FAILED);
            if (failure != null) {
                exchange.setProperty("latestPrimitiveFailure", firstNonBlank(
                        exchange.getProperty("latestPrimitiveFailure", String.class),
                        failure.getMessage(), failure.getClass().getSimpleName()));
            }
            projections.record(exchange, "AGENT_RUN_FAILED");
        }
    }

    public void restoreAgentRunContext(@Body AgentRunScheduled scheduled, Exchange exchange) {
        AgentRun run = agentRuns.requireRun(scheduled);
        exchange.setProperty("agentRun", run);
        exchange.setProperty("mission", agentRuns.requireMission(scheduled.missionId()));
        RoutineDefinition routine = routines.getRequired(run.routineId());
        exchange.setProperty("routine", routine);
        exchange.setProperty("agentRunRouteUri", routine.routeUri(run.subroutineId()));
        exchange.getMessage().setBody(Objects.requireNonNullElse(run.input(), Map.of()));
        projections.record(exchange, "AGENT_RUN_STARTED");
        if (timeline != null) timeline.start(run);
    }
}
