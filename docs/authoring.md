# Author a Tack application

[Back to getting started](../README.md)

A Tack application defines behavior; the runtime executes it. Start with one persona and one routine, then introduce more capabilities as the mission requires them.

## Write your first routine

This tutorial plans a small feature using a dedicated inference lane. It requires JDK 21, Kafka, and a compatible model endpoint. Clone the Tack repository and add the following files from its root. Leave OpenShell disabled and omit MCP credentials.

### 1. Define who does the work

Create `src/main/java/us/nusun/tack/planning/PlannerPersona.java`. CDI discovers providers automatically.

```java
package us.nusun.tack.planning;

import jakarta.enterprise.context.ApplicationScoped;
import us.nusun.tack.framework.persona.Persona;
import us.nusun.tack.framework.persona.PersonaProvider;
import java.util.List;

@ApplicationScoped
public class PlannerPersona implements PersonaProvider {
    @Override
    public List<Persona> personas() {
        return List.of(Persona.builder("planning/planner")
                .name("Planner")
                .description("Turns a product goal into a small actionable plan.")
                .trait("Keeps scope small and calls out missing requirements.")
                .withoutSandbox()
                .build());
    }
}
```

A persona defines the actor and its external identities. The selected tool profile controls the tools available to an Act. Use `withoutSandbox()` for roles that never need shell access. Set `agentRunStartAssignable(false)` for personas allowed only as initial runs. Tack rejects delegated starts for those personas and omits them from the assignable roster.

### 2. Register an inference lane

Create `src/main/java/us/nusun/tack/planning/PlanningLane.java`.

```java
package us.nusun.tack.planning;

import jakarta.enterprise.context.ApplicationScoped;
import us.nusun.tack.framework.inference.lane.InferenceLaneDefinition;
import us.nusun.tack.framework.inference.lane.InferenceLaneProvider;

@ApplicationScoped
public class PlanningLane implements InferenceLaneProvider {
    @Override
    public InferenceLaneDefinition inferenceLane() {
        return InferenceLaneDefinition.builder("planning")
                .requestTopic("llm.requests.planning")
                .responseTopic("llm.replies.planning")
                .build();
    }
}
```

The lane uses the framework model defaults. By default Tack provisions its Kafka topics at startup. If topic provisioning is disabled, create them before starting Tack.

### 3. Define how it works

Create `src/main/java/us/nusun/tack/planning/PlannerRoutine.java`.

```java
package us.nusun.tack.planning;

import jakarta.enterprise.context.ApplicationScoped;
import org.apache.camel.builder.RouteBuilder;
import us.nusun.tack.framework.routine.RoutineDefinition;
import us.nusun.tack.framework.routine.RoutineProvider;
import us.nusun.tack.framework.routine.TackHeaders;
import java.util.List;

@ApplicationScoped
public class PlannerRoutine extends RouteBuilder implements RoutineProvider {
    @Override
    public List<RoutineDefinition> routines() {
        return List.of(RoutineDefinition.builder("planning/plan")
                .name("Feature planning")
                .main("Plan a small feature.", "direct:planning-plan")
                .defaultLane("planning")
                .build());
    }

    @Override
    public void configure() {
        from("direct:planning-plan")
                .setHeader(TackHeaders.THOUGHT_PURPOSE, constant(
                        "Requirements, assumptions, and the smallest useful plan."))
                .to("tack:thought-enter?name=planning&maxTokens=500")
                .setHeader(TackHeaders.PROMPT, constant(
                        "Read the mission and run input. Identify a small plan. "
                        + "Record assumptions rather than inventing requirements."))
                .to("tack:act?id=plan")
                .setHeader(TackHeaders.PROMPT, constant(
                        "Is there enough information to propose a plan?"))
                .to("tack:decide?id=ready&choices=yes,no")
                .choice()
                    .when(exchangeProperty("decision.ready.result").isEqualTo("yes"))
                        .setHeader(TackHeaders.PROMPT, constant(
                                "Create a concise plan from the available evidence."))
                        .to("tack:create?id=feature-plan&schemaId=feature-plan"
                                + "&schema=classpath:schemas/feature-plan.json")
                .end()
                .to("tack:thought-exit?name=planning");
    }
}
```

The route controls the sequence and branches on a constrained model decision. Since `tack:act` has no explicit tool profile, it uses the built-in `none` profile rather than exposing external tools.

### 4. Define the result

Create `src/main/resources/schemas/feature-plan.json`.

```json
{
  "type": "object",
  "properties": {
    "summary": { "type": "string" },
    "steps": {
      "type": "array",
      "items": { "type": "string" }
    }
  },
  "required": ["summary", "steps"],
  "additionalProperties": false
}
```

The schema describes the structured value the application needs. Tack validates the generated JSON before returning it to the route.

### 5. Run the mission

From the repository root, with Kafka and your model already running:

```bash
export KAFKA_BOOTSTRAP_SERVERS=localhost:9092
export LLM_MODEL_DEFAULT_OPENAI_BASE_URL=http://localhost:8000/v1
export LLM_MODEL_DEFAULT_OPENAI_MODEL=qwen-36-27b
export LLM_MODEL_DEFAULT_OPENAI_API_KEY=not-needed
export AGENT_SANDBOX_OPENSHELL_ENABLED=false
./mvnw quarkus:dev
```

Submit the mission with your new catalog IDs. In a deployment with a [workspace write token](configuration.md#write-access-and-reset), add the bearer authorization header.

```bash
curl -i -X POST http://localhost:8080/missions \
  -H 'Content-Type: application/json' \
  --data '{
    "goal": "Plan a small feature for creating and viewing records.",
    "agentRuns": [{
      "personaId": "planning/planner",
      "routineId": "planning/plan",
      "input": {"language": "Java", "scope": "one small feature"}
    }]
  }'
```

In the [workspace dashboard](http://localhost:8080/workspace.html), inspect the run's thought, decision, and generated feature plan (if the decision is yes). The routine is finite and does not start other agents.

## The authoring contract

| Provider | Registers |
| --- | --- |
| `PersonaProvider` | Personas |
| `RoutineProvider` | Routine definitions and route URIs |
| `ToolProfileProvider` | Tool capability profiles |
| `InferenceLaneProvider` | Model work pools |

A `Mission` holds the top-level goal and identifier. Tack passes both in the routine’s prompt context along with run input. An `AgentRun` is one execution of a persona on a routine, with its own lifecycle, input, thought state, primitive results, and optional parent. A `RoutineDefinition` can declare named public subroutines and bind different inference lanes to different pass types.

### The Tack component

All primitives are synchronous from the calling route's perspective. Each returns after its operation completes or fails.

| Primitive | Purpose |
| --- | --- |
| `tack:thought-enter` | Push a named thought scope with a purpose and approximate prose token budget. |
| `tack:act` | Perform an action/tool pass and synthesize evidence into the active thought. |
| `tack:decide` | Choose one of a constrained set of values (defaults to `yes,no`). |
| `tack:create` | Generate schema-validated JSON for the application. |
| `tack:thought-exit` | Pop the scope, consolidating a populated child into its parent first. |

Use `TackHeaders.PROMPT` (`TackPrompt`) for act, decide, and create. Use `TackHeaders.THOUGHT_PURPOSE` (`TackThoughtPurpose`) for thought-enter. Keep prompts focused on the evidence, action, and stopping condition for a single step.

With `maxTokens=500`, a scope can retain 2,000 characters of prose plus up to 1,000 characters of verified reference rows. Describe what matters at the next decision in the scope's purpose. The framework handles [reference selection and overflow](architecture.md#working-memory). A citation such as `[[ref:7]]` denotes a displayed reference. Treat `[[ref:?]]` as unavailable and verify the relevant fact before relying on it.

To tune a scope, group `Thought budget` log entries by `scope` and use `frame` to follow one instance. Compare `generatedChars` and `retainedChars` with `semanticLimit`, then compare `referenceChars` with `referenceLimit`. `overflow` measures excess generated characters after trimming. `compacted` indicates an actual cut after alias resolution. `rejected` counts unsafe or unverified proposals, `displaced` counts eligible rows that did not fit, and `unresolved` counts retained `[[ref:?]]` markers. Check these alongside repeated tool reads and subsequent decisions before increasing a budget.

`act` requires an active thought. It stores a `StepResult` in the body and exposes `act.<id>.outcome`, `durableProgress`, `confidence`, `summary`, and `interrupted` under the same prefix. `decide` stores its structured result under `decisions.<id>` and the chosen value under `decision.<id>.result`. `create` returns JSON text in the body and stores a `CreateResult` under `creates.<id>`. Any subsequent primitive may change the body.

To pass a chosen target and rationale, set `TackHeaders.DECISION` to the `DecisionResult` immediately before dispatching to the selected Act. The Act consumes the header once. The decision's result still controls the branch.

Use `durableProgress` for loops that require a confirmed change or a new executed test result. A read can update working memory without continuing a progress loop. `interrupted` marks a stopped tool pass with potentially completed calls. Use the retained observations to verify external state before trying the operation again.

`thought-exit` pops a root or an empty child directly. A malformed memory response or eligible transient failure gets one tool-free retry. A still-failed synthesis retains bounded Act observations for subsequent steps while keeping the prior thought. A deferred consolidation pops the child and carries its observations to the parent. See [tool-pass safety](architecture.md#tool-pass-safety).

### Give a routine tools

Declare an MCP connection and grant the tools needed for one coherent Act. The tool names in this example represent a project catalog service supplied by the application.

```java
package us.nusun.tack.planning;

import jakarta.enterprise.context.ApplicationScoped;
import us.nusun.tack.framework.tool.McpServerDefinition;
import us.nusun.tack.framework.tool.ToolProfile;
import us.nusun.tack.framework.tool.ToolProfileProvider;
import java.util.List;

@ApplicationScoped
public class CatalogReadProfile implements ToolProfileProvider {
    @Override
    public List<ToolProfile> toolProfiles() {
        var server = McpServerDefinition.builder("catalog")
                .url("https://catalog.example.com/mcp")
                .build();
        return List.of(ToolProfile.builder("catalog-read")
                .mcpServer(server)
                .allowTools("catalog", "list_projects", "get_project")
                .promptGuidance("Read the project relevant to the current mission.")
                .build());
    }
}
```

Select the profile with `tack:act?id=inspect&toolProfile=catalog-read`. Register a matching persona identity with `identity("catalog", token)` and load its credential from configuration. A registered MCP server without an allowlist exposes every discovered tool except explicit denials. Prefer explicit grants and enforce resource permissions at the service under the persona's identity.

Set `McpServerDefinition.Builder.protocolVersion(...)` when the server needs a particular MCP version. Authored MCP calls can use `McpClientFactory.executeTool(...)` to apply the same grants and logging as model-dispatched calls. An application can register a `rejectToolArguments` check that returns a tool error before dispatch. The check does not grant resource access. Use `.allowTool("sandbox", "sandbox_exec")` to expose [sandbox execution](openshell-sandboxes.md) when available to the persona.

### Select model resources

Each provider declares one lane. `configName` selects its group under `llm.inference-lane`.
The framework resolves model and endpoint fallbacks along with sampling and tool-memory settings. Set a property such as `llm.inference-lane.review.parallelism=2` before registering this configuration-backed provider.

```java
package us.nusun.tack.planning;

import jakarta.enterprise.context.ApplicationScoped;
import us.nusun.tack.framework.inference.lane.InferenceLaneDefinition;
import us.nusun.tack.framework.inference.lane.InferenceLaneProvider;
import us.nusun.tack.framework.inference.lane.LaneConfiguration;
import us.nusun.tack.framework.inference.lane.PartitionKeyStrategy;

@ApplicationScoped
public class ReviewLane implements InferenceLaneProvider {
    public static final String ID = "review";
    private static final String CONFIG_NAME = "review";

    private final LaneConfiguration.Lane config;

    public ReviewLane(LaneConfiguration configuration) {
        this.config = configuration.lanes().get(CONFIG_NAME);
    }

    @Override
    public InferenceLaneDefinition inferenceLane() {
        return InferenceLaneDefinition.builder(ID)
                .configName(CONFIG_NAME)
                .requestTopic(config.requestTopic().orElse("llm.requests.review"))
                .responseTopic(config.replyTopic().orElse("llm.replies.review"))
                .parallelism(config.parallelism())
                .partitionKeyStrategy(config.partitionKeyStrategy().orElse(PartitionKeyStrategy.AGENT_RUN))
                .endpoint(config.endpoint().orElse(""))
                .model(config.model().orElse(""))
                .apiKeyConfigKey("llm.inference-lane.review.api-key")
                .apiKeyEnvVariable("LLM_REVIEW_API_KEY")
                .build();
    }
}
```

A routine selects its default lane with `.defaultLane(...)` and can select a different lane for a pass type with `.withLaneBinding(...)`. Individual primitive endpoints can override the lane using `lane=...`. See [runtime configuration](configuration.md#inference) for shared defaults.

### Start additional AgentRuns

Use `direct:start-agent-run` with an `AgentRunRequest`, or `direct:start-agent-runs` with a list of requests. Call either route from a running routine with the current mission on the exchange. Tack validates the batch, prepares sandboxes for the admitted runs, records those runs, and publishes schedule events. The caller receives accepted handles before child execution completes. Publication order does not guarantee execution order.

The batch route returns only accepted handles. If admission skips a singular request, `direct:start-agent-run` returns a handle with status `declined` and a null AgentRun ID. Check the current roster and capacity before deciding whether to request another run.

To set a mission-specific capacity, set `AgentRunAdmissionService.CAPACITY_MAXIMUM_PROPERTY` to the maximum number of active runs. For one-run-per-persona staffing, set `AgentRunAdmissionService.ONE_RUN_PER_PERSONA_PROPERTY` to `true`. Active and completed roles are skipped during ordinary staffing in this mode. Set the request’s `reactivateAfter` to the persona’s latest completed run ID in the current mission to deliberately assign it more work. A failed role can be staffed again with an ordinary request. See [AgentRun scheduling](architecture.md#agentrun-scheduling).

## Explore the reference application

Read the bundled [personas](../src/main/java/us/nusun/tack/example/persona), [routines](../src/main/java/us/nusun/tack/example/routine), [tool profiles](../src/main/java/us/nusun/tack/example/tool), and [lanes](../src/main/java/us/nusun/tack/example/runtime). They are application code, not framework internals. The [software-team guide](software-team.md) explains how the pieces fit together.
