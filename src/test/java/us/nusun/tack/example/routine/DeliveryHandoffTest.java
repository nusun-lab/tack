package us.nusun.tack.example.routine;

import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.impl.DefaultCamelContext;
import org.apache.camel.model.Model;
import org.apache.camel.support.DefaultExchange;
import org.junit.jupiter.api.Test;
import us.nusun.tack.framework.run.AgentRun;
import us.nusun.tack.framework.run.AgentRunRequest;
import us.nusun.tack.framework.run.AgentRunStore;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class DeliveryHandoffTest {
    @Test
    void directorChecksHandoffsOnlyAfterThreeConsecutiveWaits() throws Exception {
        try (var context = new DefaultCamelContext()) {
            var exchange = new DefaultExchange(context);
            for (String focus : new String[]{"wait", "wait", "staffing", "wait", "wait", "guidance", "wait", "complete"}) {
                String key = "decision.director-focus.result";
                exchange.setProperty(key, focus.equals("guidance") ? "wait" : focus);
                DirectorRoutine.checkRepeatedWait(exchange);
                assertEquals(focus, exchange.getProperty(key));
            }
        }
    }

    @Test
    void earlyArchitectExitRoutesBackToObservationUntilProductOwnerFinishes() throws Exception {
        var runs = new AgentRunStore();
        var po = new AgentRun("po", "here", "director", new AgentRunRequest("po", ProductOwnerRoutine.ID, Map.of()));
        runs.putRun(po);
        runs.putRun(new AgentRun("other", "elsewhere", "director",
                new AgentRunRequest("po", ProductOwnerRoutine.ID, Map.of())));
        var architect = new AgentRun("arch", "here", "director", new AgentRunRequest("arch", ArchitectRoutine.ID, Map.of()));

        try (var context = new DefaultCamelContext()) {
            context.addRoutes(new ArchitectRoutine(runs, "domain", "docs", "rules"));
            var model = context.getCamelContextExtension().getContextPlugin(Model.class);
            model.removeRouteDefinitions(model.getRouteDefinitions().stream()
                    .filter(route -> !route.getId().equals("architect-focus-complete")).toList());
            context.addRoutes(new RouteBuilder() {
                public void configure() {
                    from("direct:architect-focus-wait").setProperty("observing", constant(true));
                }
            });
            context.start();
            try (var producer = context.createProducerTemplate()) {
                String key = "decision.architect-mission-complete.result";
                for (String status : new String[]{"accepted", "scheduled", "running", "complete"}) {
                    po.status(status);
                    var result = producer.request("direct:architect-focus-complete", exchange -> {
                        exchange.setProperty("agentRun", architect);
                        exchange.setProperty(key, "no");
                    });
                    assertFalse(result.isFailed());
                    boolean done = "complete".equals(status);
                    assertEquals(done ? "yes" : "no", result.getProperty(key));
                    assertEquals(!done, result.getProperty("observing", false, Boolean.class));
                }
            }
        }
    }
}
