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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DirectorRoutineTest {
    @Test
    void directorChecksForDeferredRolesOnlyUntilBothJoinThisMission() {
        var runs = new AgentRunStore();
        var director = new DirectorRoutine(runs);
        var qa = new AgentRunRequest("qa", QualityEngineerRoutine.ID, Map.of());
        var dev = new AgentRunRequest("dev", ApplicationDeveloperRoutine.ID, Map.of());
        runs.putRun(new AgentRun("elsewhere", "other", "director", qa));
        runs.putRun(new AgentRun("start", "here", "director", dev));
        assertTrue(director.initialStaffingOpen("here"));
        runs.putRun(new AgentRun("second", "here", "director", qa));
        assertFalse(director.initialStaffingOpen("here"));
        assertTrue(director.initialStaffingOpen("other"));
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
