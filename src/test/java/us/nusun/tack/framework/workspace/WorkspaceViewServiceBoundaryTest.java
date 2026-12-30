package us.nusun.tack.framework.workspace;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.prometheus.PrometheusConfig;
import io.micrometer.prometheus.PrometheusMeterRegistry;
import org.junit.jupiter.api.Test;
import us.nusun.tack.framework.inference.InFlightReplyManager;
import us.nusun.tack.framework.persona.PersonaCatalog;
import us.nusun.tack.framework.profiler.RunTimeline;
import us.nusun.tack.framework.routine.ThoughtFrame;
import us.nusun.tack.framework.routine.ThoughtStack;
import us.nusun.tack.framework.tool.ToolProfileRegistry;
import us.nusun.tack.framework.tool.McpServerDefinition;
import us.nusun.tack.framework.persona.Persona;
import us.nusun.tack.framework.tool.ToolProfile;
import us.nusun.tack.framework.run.AgentRunProjection;
import us.nusun.tack.framework.run.AgentRunProjectionManager;
import us.nusun.tack.framework.run.ProjectionStore;
import us.nusun.tack.framework.run.AgentRun;
import us.nusun.tack.framework.run.AgentRunRequest;
import us.nusun.tack.framework.tests.support.FrameworkFixtures;

import java.util.List;
import java.util.Map;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;

class WorkspaceViewServiceBoundaryTest {
    @Test
    void viewIncludesStaticCatalogsAndEmptyProjectionListWhenNoRunsExist() {
        WorkspaceViewService service = service(FrameworkFixtures.projectionStore());

        var view = service.view();

        assertTrue(view.personas().size() >= 2);
        assertTrue(view.routines().size() >= 2);
        assertTrue(view.inferenceLanes().size() >= 2);
        assertTrue(view.toolProfiles().size() >= 3);
        assertEquals(List.of(), view.agentRunProjections());
        assertEquals(Map.of(), view.sleepMillisByRun());
    }

    @Test
    void completeWorkspaceResponseExposesPolicyAndExcludesCredentials() throws Exception {
        var persona = Persona.builder("developer").name("Developer").color("blue")
                .identity("mcp", "SENTINEL_PERSONA_TOKEN", "@developer").build();
        var profile = ToolProfile.builder("profile").mcpServer(McpServerDefinition.builder("mcp")
                .authHeaderValueFormat("SENTINEL_AUTH_FORMAT %s")
                .extraHeader("X-Private", "SENTINEL_EXTRA_HEADER").build())
                .allowTool("mcp", "workitem")
                .build();
        var service = new WorkspaceViewService(new PersonaCatalog(List.of(persona)), FrameworkFixtures.routineCatalog(),
                FrameworkFixtures.inferenceLaneRegistry(), new ToolProfileRegistry(List.of(profile)),
                FrameworkFixtures.projectionStore(), new InFlightReplyManager(), timeline());

        var mapper = new ObjectMapper().findAndRegisterModules();
        String serialized = mapper.writeValueAsString(service.view());
        var publicProfile = mapper.readTree(serialized).path("toolProfiles").get(0);

        assertEquals("workitem", publicProfile.at("/servers/mcp/allowedTools/0").asText());
        assertEquals("X-Private", publicProfile.at("/servers/mcp/connection/extraHeaderNames/0").asText());
        assertFalse(publicProfile.has("mcpServers"));
        assertFalse(serialized.contains("SENTINEL_"));
        assertTrue(serialized.contains("@developer"));
        assertTrue(serialized.contains("blue"));
        assertTrue(serialized.contains("X-Private"));
    }

    @Test
    void viewReturnsMultipleAndChildAgentRunProjectionsWithThoughtStacks() throws Exception {
        ProjectionStore store = FrameworkFixtures.projectionStore();
        AgentRunProjectionManager manager = FrameworkFixtures.projectionManager(store);
        WorkspaceViewService service = service(store);

        var parentExchange = FrameworkFixtures.exchangeWithRun(FrameworkFixtures.PERSONA_A, FrameworkFixtures.ROUTINE_A);
        AgentRun parent = new AgentRun("parent-run", "mission-1", null,
                new AgentRunRequest(FrameworkFixtures.PERSONA_A, FrameworkFixtures.ROUTINE_A, Map.of()));
        parent.currentPrimitive("act");
        parent.currentId("review");
        parentExchange.setProperty("agentRun", parent);
        manager.record(parentExchange, "PARENT_STARTED");

        var childExchange = FrameworkFixtures.exchangeWithRun(FrameworkFixtures.PERSONA_A, FrameworkFixtures.ROUTINE_A);
        AgentRun child = new AgentRun("child-run", "mission-1", "parent-run",
                new AgentRunRequest(FrameworkFixtures.PERSONA_A, FrameworkFixtures.ROUTINE_A, Map.of()));
        child.currentPrimitive("act");
        child.currentId("implement");
        childExchange.setProperty("agentRun", child);
        var childThoughts = new ThoughtStack();
        childThoughts.push(new ThoughtFrame("child-scope", null, "Child implementation context", 200,
                "The resource is ready.", Instant.now(),
                List.of(new ThoughtFrame.Identifier(7, "Child resource", "Abc_9Z-0fBv"))));
        childExchange.setProperty(ThoughtStack.PROPERTY, childThoughts);
        manager.record(childExchange, "CHILD_STARTED");

        List<AgentRunProjection> projections = service.view().agentRunProjections();
        AgentRunProjection childProjection = projections.stream()
                .filter(item -> item.agentRunId().equals("child-run"))
                .findFirst()
                .orElseThrow();

        assertEquals(2, projections.size());
        assertEquals("parent-run", childProjection.parentAgentRunId());
        assertTrue(childProjection.current().isEmpty());
        assertEquals("Child implementation context", childProjection.thoughtStack().getFirst().context());
        assertEquals("(unnamed)", childProjection.thoughtStack().getFirst().name());
        var json = new ObjectMapper().findAndRegisterModules().valueToTree(childProjection);
        var thought = json.at("/thoughtStack/0");
        assertTrue(thought.has("updatedAt"));
        assertEquals(7, thought.at("/identifiers/0/reference").asInt());
        assertEquals("Child resource", thought.at("/identifiers/0/label").asText());
        assertEquals("Abc_9Z-0fBv", thought.at("/identifiers/0/value").asText());
        assertFalse(thought.path("content").asText().contains("Abc_9Z-0fBv"));
        assertTrue(projections.stream().filter(item -> item.agentRunId().equals("parent-run"))
                .findFirst().orElseThrow().thoughtStack().isEmpty());
        assertFalse(thought.has("displayId"));
        assertFalse(thought.has("contentPreview"));
        assertFalse(thought.has("truncated"));
    }

    private static WorkspaceViewService service(ProjectionStore store) {
        return new WorkspaceViewService(FrameworkFixtures.personaCatalog(), FrameworkFixtures.routineCatalog(),
                FrameworkFixtures.inferenceLaneRegistry(), FrameworkFixtures.toolProfileRegistry(), store,
                new InFlightReplyManager(), timeline());
    }

    private static RunTimeline timeline() {
        return new RunTimeline(new PrometheusMeterRegistry(PrometheusConfig.DEFAULT));
    }
}
