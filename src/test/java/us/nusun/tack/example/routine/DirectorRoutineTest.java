package us.nusun.tack.example.routine;

import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.impl.DefaultCamelContext;
import org.apache.camel.model.Model;
import org.junit.jupiter.api.Test;
import us.nusun.tack.framework.run.AgentRun;
import us.nusun.tack.framework.run.AgentRunStore;
import us.nusun.tack.framework.run.AgentRunRequest;
import us.nusun.tack.framework.sandbox.SandboxAdmissionDeferredException;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DirectorRoutineTest {
    @Test
    void directorChecksForDeferredRolesOnlyUntilBothJoinThisMission() throws Exception {
        var runs = new AgentRunStore();
        var director = new DirectorRoutine(runs);
        var current = new AgentRun("director", "here", null,
                new AgentRunRequest("director", DirectorRoutine.ID, Map.of()));
        var qa = new AgentRunRequest("qa", QualityEngineerRoutine.ID, Map.of());
        var dev = new AgentRunRequest("dev", ApplicationDeveloperRoutine.ID, Map.of());
        runs.putRun(new AgentRun("elsewhere", "other", "director", qa));
        runs.putRun(new AgentRun("start", "here", "director", dev));
        var visits = new ArrayList<String>();
        try (var context = new DefaultCamelContext()) {
            context.addRoutes(director);
            var model = context.getCamelContextExtension().getContextPlugin(Model.class);
            model.removeRouteDefinitions(model.getRouteDefinitions().stream()
                    .filter(route -> !route.getId().equals("director-check-progress"))
                    .toList());
            context.addRoutes(new RouteBuilder() {
                @Override
                public void configure() {
                    for (var step : List.of("orientation", "focus-staffing", "team-update")) {
                        from("direct:director-" + step).process(exchange -> visits.add(step));
                    }
                }
            });
            context.start();
            try (var producer = context.createProducerTemplate()) {
                producer.send("direct:director-check-progress", e -> e.setProperty("agentRun", current));
                assertEquals(List.of("orientation", "focus-staffing"), visits);
                visits.clear();
                runs.putRun(new AgentRun("second", "here", "director", qa));
                producer.send("direct:director-check-progress", e -> e.setProperty("agentRun", current));
                assertEquals(List.of("team-update"), visits);
            }
        }
    }

    @Test
    void startsEachSelectedTeammateEvenWhenAnotherAdmissionIsDeferred() throws Exception {
        var started = new ArrayList<String>();
        var requests = List.of(
                new AgentRunRequest("product-owner", "product-owner", Map.of()),
                new AgentRunRequest("project-manager", "project-manager", Map.of()),
                new AgentRunRequest("architect", "architect", Map.of()));
        var constructor = SandboxAdmissionDeferredException.class.getDeclaredConstructor(String.class, Throwable.class);
        constructor.setAccessible(true);
        var deferred = constructor.newInstance("sandbox lookup is temporarily unavailable", null);

        try (var context = new DefaultCamelContext()) {
            context.addRoutes(new DirectorRoutine(new AgentRunStore()));
            var model = context.getCamelContextExtension().getContextPlugin(Model.class);
            model.removeRouteDefinitions(model.getRouteDefinitions().stream()
                    .filter(route -> !route.getId().equals("director-admit-staff"))
                    .toList());
            context.addRoutes(new RouteBuilder() {
                @Override
                public void configure() {
                    from("direct:start-agent-run").process(exchange -> {
                        var request = exchange.getMessage().getBody(AgentRunRequest.class);
                        if (request.personaId().equals("project-manager")) {
                            assertEquals(List.of("product-owner"), started);
                            throw deferred;
                        }
                        started.add(request.personaId());
                    });
                }
            });

            context.start();
            try (var producer = context.createProducerTemplate()) {
                producer.requestBody("direct:director-admit-staff", requests);
            }
        }

        assertEquals(List.of("product-owner", "architect"), started);
    }
}
