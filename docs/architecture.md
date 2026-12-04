# Tack architecture

[Back to getting started](../README.md)

Tack separates the author-defined workflow from framework-owned execution. Camel routes describe agent behavior; Tack's synthetic routes run in the same CamelContext and manage admission, scheduling, model work, tool dispatch, thought state, and workspace projections. Kafka absorbs bursty model demand and lets lanes bound model-call concurrency. OpenShell supplies an explicit execution environment when a tool profile allows it.

The [authoring guide](authoring.md) describes the public component and provider contracts. This document describes the runtime behind them.

## Execution flow

```text
POST /missions
  -> admit Mission and AgentRuns
  -> publish AgentRunScheduled
  -> execute application routine
  -> tack:act / tack:decide / tack:create / thought operations
  -> queue model work on an inference lane when needed
  -> run the selected model and permitted tools
  -> complete the primitive and update the workspace projection
```

## AgentRun Scheduling

AgentRun scheduling is event-driven. Admission is deliberately short:

```text
direct:start-agent-run
  -> validate AgentRunRequest, including optional subroutineId
  -> enforce any caller-supplied active-run capacity limit
  -> create/record AgentRun as accepted
  -> publish AgentRunScheduled
  -> return AgentRunHandle
```

`AgentRunScheduled` is a Kafka start signal on `agent-runs.scheduled`, shaped as:

```json
{
  "missionId": "mission-...",
  "agentRunId": "run-..."
}
```

The Kafka consumer unmarshals the event, performs an idempotent accepted/scheduled-to-running transition, launches `direct:execute-agent-run` asynchronously, and returns. It does not hold the Kafka message open for the full routine.

`direct:execute-agent-run` rebuilds mission and AgentRun context from state, resolves either the full routine route or the selected declared subroutine route, invokes that route, and records complete or failed projection state. Duplicate scheduled events for running, complete, failed, or otherwise ineligible runs are ignored.

There is no global hard-coded AgentRun concurrency limit. The framework exposes active-run counting and an optional admission capacity property so routines can enforce a mission-specific limit. Active runs are accepted, scheduled, and running; complete and failed runs are terminal for capacity. LLM/model concurrency remains controlled by inference lanes.

Lifecycle hardening is future work. AgentRun admission records accepted state and then publishes `AgentRunScheduled`. If publication fails after admission, a run can remain accepted without a scheduled event. That is acceptable for this local/in-memory prototype; a future reconciler should scan stale accepted runs and republish `AgentRunScheduled`.

## Persona execution environments

OpenShell provides an execution boundary for tools that need a real working environment. Tack itself remains outside the sandbox.

A sandbox is owned by one mission + persona pair. The sandbox name is deterministic for that pair and the same sandbox is reused across that persona's AgentRuns in the mission. Repository checkouts and other working state therefore survive routine boundaries while different missions and personas remain isolated.

`LlmAgentFactory` injects `sandbox_exec` when the selected `ToolProfile` explicitly allows logical server `sandbox` and tool `sandbox_exec`. The AgentRun stores the sandbox name so later execution can reconnect to the same environment.

When a persona has Gitea credentials, the sandbox manager prepares an OpenShell provider and configures Git identity and credentials. Repository contents are then manipulated with ordinary Git, filesystem, build, and test commands inside `/sandbox/repos`. Gitea MCP remains the remote control surface for repository discovery/provisioning, branch and commit metadata, pull requests, releases, and remote verification.

Developer sandbox network policy explicitly allows Maven Central, the Red Hat Maven repository, npm, and PyPI package hosts. The npm endpoint permits encoded slashes so scoped package paths work.

Sandbox lifecycle is independent of AgentRun lifecycle. `POST /workspace/reset` asks the sandbox manager to discover and delete Tack-owned sandboxes so persistent execution state does not leak between experiments. See [OpenShell persona sandboxes](openshell-sandboxes.md).

## Tool-pass safety

Tool/action memory is ephemeral to one tool pass. Tack keeps the original execution history for accounting and projects the model request after it knows the current prompt and tool schemas.

The default controls are:

- 50,000 transcript tokens, bounded by the model context available after protected prompts, schemas, and reserved output;
- a semantic budget of 50 individual tool calls per tool pass.

When a request exceeds the effective budget, Tack replaces payloads one at a time, starting with the largest savings and preferring older results among similar sizes. It aims for 90% of the budget. The result notices preserve tool-call correlation and reported outcomes. When the remaining messages still cannot fit, Tack stops the pass. Previously completed calls remain executed.

Tack also detects repeated completed tool executions, including cycles up to length five, and checks the call budget before executing more tools.

Thoughts retain exact references separately from semantic working memory. Synthesis can propose references supported by case-sensitive matches in original successful results. The match checks the value; the model still supplies its association. Raw results stay in-process for the Act. References count against the existing thought budget, with room reserved for prose. Consolidation keeps existing references and adds eligible child references that fit; diagnostics count capacity refusals and exclusions.

These mechanisms are safety rails, not the primary routine design. Act prompts should still define a valid stop when evidence is found, when required state is absent, or when an exact blocker is known.

## Inference Lane Parallelism

An inference lane is a shared Kafka-backed model work pool. Its `parallelism` controls how many jobs that lane can work on concurrently in the current single-orchestrator-instance topology.

`parallelism = 1` keeps the lane serialized. With run- or mission-keyed lanes, higher parallelism uses one Kafka consumer per worker and preserves ordering within each partition. A job-keyed lane uses one Kafka consumer to feed a bounded Camel queue shared by the configured number of workers. Independent requests can use any available worker even if Kafka placed them on the same partition.

When topic provisioning is enabled, missing lane request topics are created with partitions equal to lane parallelism. Provisioning does not silently increase partitions for existing topics; existing request topics must already have at least `lane.parallelism()` partitions or startup fails clearly. Reply topics remain single-partition in the current single-orchestrator topology.

Lane-wide completion order can vary when `parallelism > 1`. `AGENT_RUN` uses `agentRunId -> missionId -> jobId` and `MISSION` uses `missionId -> agentRunId -> jobId`. Those strategies serialize jobs with the same key. `JOB` uses `jobId` and supports independent execution.

One active orchestrator owns its local lane workers and in-memory waiters. The worker commits the Kafka offset before claiming the job, then completes the waiter by `jobId` when the tool loop exits. It also publishes the result to the lane's single-partition reply topic. Lane worker parallelism is supported within that process.

The reply deadline withdraws a queued request. Once claimed, the job holds its AgentRun until the tool loop exits. A process crash after commit can leave external effects incomplete or unknown, and the committed request is skipped on restart.

## Application boundaries

The bundled [software-team example](software-team.md) demonstrates how application-owned tool profiles and routines can express a delivery operating model without embedding that policy in framework code.

## Runtime boundaries

Tack is a single-orchestrator prototype. Mission state, AgentRuns, projections, and model reply waiters are in memory. A process restart loses that state; committed model jobs are not replayed. AgentRun admission and publication are not transactional. Horizontal scaling requires durable state and a reply-routing strategy. There is no global hard AgentRun limit; lanes bound model concurrency instead. Inspect external state before retrying interrupted work.

- A capability package owns its declarations, registration and behavior. A routine declares
  steps and thought scopes, a run manages one execution, and inference manages one model pass.
  The workspace assembles views from those capabilities and owns HTTP, reset and topic setup.
- Workspace and prompt inventory use credential-free views. Workspace profiles expose a
  `servers` object keyed by server ID, with connection details and tool grants under each server.
  Connections expose header names. Persona views expose
  public handles. The dashboard derives thought presentation from the retained frames.
- Camel binds HTTP JSON to request types. Mission and child routes validate a complete batch,
  prepare its sandboxes and commit accepted runs before publishing scheduled events from the
  accepted handles. Kafka retains its job, result, and scheduling event contracts.
- The LLM route admits a typed envelope and resolves its per-pass context once. The worker
  restores that context from the Kafka metadata snapshot. Agent setup, partitioning, projection
  and diagnostics read the typed context. The LangChain4j request transformer observes the
  prepared request and applies tool choice and provider response format on the configured model.
- A normalized schema drives the creation prompt, provider constraints when enabled, and local
  validation before returning a queued response. The provider and local validator enforce
  different boundaries even when they share the same schema.
- Projection updates are atomic per run. The visible operation starts when its primary call
  dispatches, and completion updates that operation by ID. The latest completed primitive is
  tracked separately from the most recent act used for decision context. The timeline keeps
  ten events, and retained thought events remain available after a frame exits.
- LangChain4j supplies MCP discovery, namespacing and dispatch. Tack opens the persona
  connection on first discovery, checks tool grants at dispatch, and passes through the
  native schema, arguments and result content. The persona execution log includes an
  abbreviated preview of the response.

## Development

Run tests:

```bash
./mvnw test
```

Run the full verification lifecycle:

```bash
./mvnw verify
```

Automated tests cover reusable framework behavior. Use synthetic personas, routines, tool profiles, routes, and test-owned configuration. Validate the bundled example's workflows and service integrations through explicit mission and environment runs.

JaCoCo reports handwritten framework code in `target/site/jacoco`, including sandbox clients, manager, and tool. The report excludes the example and generated protobuf and gRPC code.

Run the Kafka rebalance regression against a local broker:

```bash
TACK_TEST_KAFKA_BOOTSTRAP=localhost:9092 ./mvnw -Dtest=LlmKafkaRebalanceTest test
```

The test creates temporary topics, forces a consumer poll timeout, and uses a simulated side effect in place of a model.

### Project layout

| Path | Purpose |
| --- | --- |
| `framework.persona` | Persona declarations, external accounts, catalog and safe views |
| `framework.routine` | Routine declarations and catalog, `tack:` component, prompts, thought scopes and primitive results |
| `framework.run` | Mission and run admission, scheduling, state, roster and projections |
| `framework.inference` | LLM jobs, queue routes, replies, model execution and schemas |
| `framework.inference.lane` | Lane declarations, registry, configuration and effective settings |
| `framework.inference.memory` | Transcript compaction, tool-loop guards and token counting |
| `framework.tool` | Tool profiles, safe views and MCP server declarations |
| `framework.tool.mcp` | MCP connections, tool discovery, dispatch and logging |
| `framework.sandbox` | OpenShell readiness, lifecycle, policy and execution |
| `framework.workspace` | HTTP endpoints, workspace views, topic provisioning and reset |
| `framework.logging` | Shared logging helpers |
| `src/main/java/us/nusun/tack/example` | Bundled software-team example |

Framework packages are under `src/main/java/us/nusun/tack`. Tests mirror the capability packages under
`src/test/java` and use test-owned consumers and configuration.
