# Author a Tack application

[Back to getting started](../README.md)

A Tack application defines behavior; the runtime executes it. Start with one persona and one routine, then introduce more capabilities as the mission requires them.

## Write your first routine

This example plans a small software feature without external tools. It uses the existing `low-pass` inference lane, so you only need JDK 21, Kafka, and a compatible model endpoint. Leave OpenShell disabled and MCP credentials unset for this exercise.

### 1. Define who does the work

Create `src/main/java/us/nusun/tack/example/planning/PlannerPersona.java`. CDI discovers providers automatically.

```java
package us.nusun.tack.example.planning;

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
                .build());
    }
}
```

A persona defines the actor presented to the model, not its tools. Add external identities with `identity(...)` when the persona needs authenticated services. Set `agentRunStartAssignable(false)` when orchestration prompts should not suggest starting that persona.

### 2. Define how it works

Create `src/main/java/us/nusun/tack/example/planning/PlannerRoutine.java`.

```java
package us.nusun.tack.example.planning;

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
                .defaultLane("low-pass")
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

### 3. Define the result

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

### 4. Run the mission

From the repository root, with Kafka and your model already running:

```bash
export KAFKA_BOOTSTRAP_SERVERS=localhost:9092
export LLM_MODEL_DEFAULT_OPENAI_BASE_URL=http://localhost:8000/v1
export LLM_MODEL_DEFAULT_OPENAI_MODEL=qwen-36-27b
export LLM_MODEL_DEFAULT_OPENAI_API_KEY=not-needed
export AGENT_SANDBOX_OPENSHELL_ENABLED=false
./mvnw quarkus:dev
```

Submit the mission with your new catalog IDs:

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

A `Mission` holds the top-level goal. An `AgentRun` is one execution of a persona on a routine, with its own lifecycle, input, thought state, primitive results, and optional parent. A `RoutineDefinition` can declare named public subroutines and bind different inference lanes to different pass types.

### The Tack component

All primitives are synchronous from the calling route's perspective. Each returns after its operation completes or fails.

| Primitive | Purpose |
| --- | --- |
| `tack:thought-enter` | Push a named thought scope with a purpose and approximate token budget. |
| `tack:act` | Perform an action/tool pass and synthesize evidence into the active thought. |
| `tack:decide` | Choose one of a constrained set of values (defaults to `yes,no`). |
| `tack:create` | Generate schema-validated JSON for the application. |
| `tack:thought-exit` | Pop the scope, consolidating a populated child into its parent first. |

Use `TackHeaders.PROMPT` (`TackPrompt`) for act, decide, and create. Use `TackHeaders.THOUGHT_PURPOSE` (`TackThoughtPurpose`) for thought-enter. Keep prompts focused on the evidence, action, and stopping condition for a single step.

`act` requires an active thought. It stores a `StepResult` in the body and exposes `act.<id>.outcome`, `durableProgress`, `confidence`, and `summary` under the same prefix. `decide` stores its structured result under `decisions.<id>` and the chosen value under `decision.<id>.result`. `create` returns JSON text in the body and stores a `CreateResult` under `creates.<id>`. Any subsequent primitive may change the body.

To pass a chosen target and rationale, set `TackHeaders.DECISION` to the `DecisionResult` immediately before dispatching to the selected Act. The Act consumes the header once. The decision's result still controls the branch.

Use `durableProgress` for loops that require a confirmed change or a new executed test result. A read can update working memory without continuing a progress loop.

`thought-exit` pops an empty child or root directly. A malformed synthesis or consolidation response gets one tool-free retry. If it still fails, the previous frames and any completed Act report remain available. See [tool-pass safety](architecture.md#tool-pass-safety) for transcript limits and repetition guards.

### Give a routine tools

Declare a connection and grant only the specific tools needed for a coherent act. Here is a provider that reuses the bundled Gitea MCP server:

```java
@ApplicationScoped
public class RepositoryReadProfile implements ToolProfileProvider {
    private final GiteaMcpServer gitea;

    @Inject
    public RepositoryReadProfile(GiteaMcpServer gitea) {
        this.gitea = gitea;
    }

    @Override
    public List<ToolProfile> toolProfiles() {
        return List.of(ToolProfile.builder("repository-read")
                .mcpServer(gitea.definition())
                .allowTools("gitea", "get_repository_tree", "get_file_contents")
                .promptGuidance("Read only the files needed for this step.")
                .build());
    }
}
```

Select the profile in a route with `tack:act?id=inspect&toolProfile=repository-read`. The persona needs a corresponding identity and the MCP server must be configured. A server without an explicit allow list exposes its tools except those denied, so prefer explicit grants. Use `.allowTool("sandbox", "sandbox_exec")` to opt into [sandbox execution](openshell-sandboxes.md) where the runtime and policy allow it.

### Select model resources

Each provider declares one lane. `configName` selects its group under `llm.inference-lane`.
The framework resolves model and endpoint fallbacks along with sampling and tool-memory settings.

```java
@ApplicationScoped
public class LowPassLane implements InferenceLaneProvider {
    public static final String ID = "low-pass";
    private static final String CONFIG_NAME = "low";

    private final LaneConfiguration.Lane config;

    public LowPassLane(LaneConfiguration configuration) {
        this.config = configuration.lanes().get(CONFIG_NAME);
    }

    @Override
    public InferenceLaneDefinition inferenceLane() {
        return InferenceLaneDefinition.builder(ID)
                .configName(CONFIG_NAME)
                .requestTopic(config.requestTopic().orElse("llm.requests.low"))
                .responseTopic(config.replyTopic().orElse("llm.replies.low"))
                .parallelism(config.parallelism())
                .partitionKeyStrategy(config.partitionKeyStrategy().orElse(PartitionKeyStrategy.AGENT_RUN))
                .endpoint(config.endpoint().orElse(""))
                .model(config.model().orElse(""))
                .apiKeyConfigKey("llm.inference-lane.low.api-key")
                .apiKeyEnvVariable("LLM_LOW_API_KEY")
                .build();
    }
}
```

A routine selects its default lane with `.defaultLane(...)` and can select a different lane for a pass type with `.withLaneBinding(...)`. Individual primitive endpoints can override the lane using `lane=...`. See [runtime configuration](configuration.md#inference) for the bundled low/high settings.

### Start additional AgentRuns

Mission admission and child scheduling use `AgentRunRequest`. The body must contain one request or a list of requests, respectively:

```java
.to("direct:start-agent-run")
.to("direct:start-agent-runs")
```

Each entry point is an alternative; do not chain them as one operation. Tack validates the batch, checks capacity, prepares sandboxes, records the accepted runs, and publishes the schedule events. The caller receives accepted handles without waiting for child routine completion. Publication order does not guarantee execution order. See [AgentRun scheduling](architecture.md#agentrun-scheduling).

## Explore the reference application

Read the bundled [personas](../src/main/java/us/nusun/tack/example/persona), [routines](../src/main/java/us/nusun/tack/example/routine), [tool profiles](../src/main/java/us/nusun/tack/example/tool), and [lanes](../src/main/java/us/nusun/tack/example/runtime). They are application code, not framework internals. The [software-team guide](software-team.md) explains how the pieces fit together.
