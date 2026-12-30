# Tack architecture

[Back to getting started](../README.md)

Tack separates the author-defined workflow from framework-owned execution. Camel routes describe agent behavior. Tack's runtime routes run in the same CamelContext and manage admission, scheduling, model work, tool dispatch, thought state, and workspace projections. Kafka absorbs bursty model demand and lets lanes bound model-call concurrency. OpenShell supplies an explicit execution environment when a tool profile allows it.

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

AgentRun scheduling is event-driven. Admission can wait for sandbox preparation:

```text
direct:start-agent-run
  -> validate AgentRunRequest, including optional subroutineId
  -> apply optional persona coverage and active-run capacity
  -> prepare required persona sandbox
  -> record AgentRun as accepted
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

The Kafka consumer unmarshals the event, checks whether the run can start, launches `direct:execute-agent-run` asynchronously, and returns. It does not hold the Kafka message open for the full routine.

`direct:execute-agent-run` rebuilds mission and AgentRun context from state, resolves either the full routine route or the selected declared subroutine route, invokes that route, and records complete or failed projection state. Duplicate scheduled events for running, complete, failed, or otherwise ineligible runs are ignored.

Admission is serialized per mission ID through sandbox preparation and recording accepted runs. A slow sandbox does not hold the admission lock for unrelated missions. There is no global hard-coded AgentRun concurrency limit. The framework exposes active-run counting and an optional admission capacity property so routines can enforce a mission-specific limit. Accepted, scheduled, and running runs count toward capacity. Routines can also opt into per-mission persona coverage and explicitly reactivate a completed role. Inference lanes control model concurrency. See [child-run authoring](authoring.md#start-additional-agentruns) for both controls.

Admission publishes each `AgentRunScheduled` event with one retry using the original run ID. On publication failure, withdrawal and worker startup compete under the same run lock. Only withdrawal of every initial run releases the mission ID for a new submission. A started run keeps the mission reserved even if execution fails immediately. An acknowledged event still depends on a functioning consumer. There is no background reconciliation.

## Persona execution environments

OpenShell provides an execution boundary for tools that need a real working environment. Tack itself remains outside the sandbox.

A sandbox belongs to one mission and persona pair and can be reused by that persona’s later AgentRuns in the mission. The AgentRun records the sandbox name. When OpenShell is enabled, personas can opt out of provisioning and `sandbox_exec` with `withoutSandbox()`. A persona that uses the sandbox also needs a profile grant for `sandbox/sandbox_exec`.

Tack combines its standard egress rules with any rules supplied through `SandboxNetworkAccess` and waits for the policy revision before admitting the run. The extension supplies application rules and OpenShell enforces them. Workspace reset can delete these persistent sandboxes on the configured gateway. See [OpenShell persona sandboxes](openshell-sandboxes.md) for setup, reuse, and recovery.

## Tool-pass safety

Tool/action memory is ephemeral to one tool pass. Tack keeps the original execution history for accounting and projects the model request after it knows the current prompt and tool schemas.

The default controls are:

- 50,000 transcript tokens, bounded by the model context available after protected prompts, schemas, and reserved output.
- 50 individual tool calls per tool pass.

When a request exceeds the effective budget, Tack replaces payloads one at a time, starting with the largest savings and preferring older results among similar sizes. It aims for 90% of the budget. The result notices preserve tool-call correlation and reported outcomes. When the remaining messages still cannot fit, Tack stops the pass. Previously completed calls remain executed.

Tack also detects repeated completed tool executions, including cycles up to length five, and checks the call budget before executing more tools.

When these controls interrupt a pass, the Act carries a bounded set of observations from completed tool calls into synthesis. The Act uses the same recovery when a provider returns an empty final report after successful tool calls. The route can inspect `act.<id>.interrupted`. Prior tool effects can survive the interrupted pass.

### Working memory

Each active thought has two independent allowances. For a scope configured with `maxTokens=N`, synthesis and consolidation can retain up to `4 × N` UTF-16 units of semantic prose and `2 × N` units of verified reference rows. Each row includes its number, label, value, optional source and a newline. The combined bound for these fields is `6 × N` per frame. Fixed prompt text, scope metadata, deferred observations and other active frames contribute separately. The four-character estimate is approximate and actual model token usage varies.

Tack verifies proposed locators against successful tool results and can expand a unique numbered structured link. A reference establishes where Tack saw a value. Check current state with the resource's owning service. Within one Act, each distinct tool that returned the same whole locator supplies a separate receipt, subject to the reference and deferred evidence limits. A shorthand number requires structured evidence from each credited tool. Reobserving a value from the same tool refreshes its position while keeping its established number. When a child exits, citations to a duplicate resolve to the parent's number. Invalidating a parent receipt prevents its immediate reintroduction by a duplicate. Excluding a child entry leaves the parent's evidence intact.

Sandbox invocation and command outcomes are separate. LangChain4j keeps the exit code in result attributes even when the transcript omits output. A nonzero exit counts as a command failure, cannot verify locators and does not qualify the call for `lastSuccessfulTools`. The original output remains available for diagnosis. A failed test can still provide new evidence for the Act assessment.

Memory passes receive the destination's limits and compress completed history in the existing response. When prose still overflows, Tack keeps both ends around `…`. This fallback can omit information in the middle. For reference rows, Tack gives priority to entries cited in retained prose, newest first, then fills remaining space with other recent evidence. Ancestor references remain visible while their scopes are active. Only previously displayed references can be cited using markers such as `[[ref:3]]`. Ordinary bracketed numbers remain literal. Unknown, invalidated, excluded or displaced citations become `[[ref:?]]`, which signals the need to verify the reference again.

When the worker reports an empty final answer for Create or Decide, Tack records `LLM_EMPTY_RESPONSE_RETRY` and retries that tool-free request with a fresh job ID. This shares a single retry allowance with rejection before claim. The next route step runs only after a valid result. A second failure ends the primitive.

Synthesis and consolidation cap output at 3,072 tokens or the selected lane’s lower output limit. These passes get one tool-free retry for malformed output and eligible transient failures. If recovery still fails, Tack keeps the previous validated thought and carries bounded observations forward, including into the parent when exiting a child. Each frame keeps up to four deferred excerpts of 4,096 characters each, favoring recent observations. Each excerpt retains at most 64 verified receipts totaling at most 4,096 characters of values and tool names. Act recovery checks whole locators against successful tool results before releasing the messages. Recheck omitted evidence when needed. This recovery leaves executed tool calls in place. Monitor `MEMORY_UPDATE_RETRY`, `MEMORY_UPDATE_DEFERRED`, and the Act's reported outcome in the workspace.

## Inference Lane Parallelism

An inference lane is a shared Kafka-backed model work pool. Its `parallelism` controls how many jobs that lane can work on concurrently in the current single-orchestrator-instance topology.

`parallelism = 1` keeps the lane serialized. With run- or mission-keyed lanes, higher parallelism uses one Kafka consumer per worker and preserves ordering within each partition. A job-keyed lane uses one Kafka consumer to feed a bounded Camel queue shared by the configured number of workers. Independent requests can use any available worker even if Kafka placed them on the same partition.

When topic provisioning is enabled, missing lane request topics are created with partitions equal to lane parallelism. Provisioning leaves existing partition counts in place. An undersized request topic causes provisioning to report an error in the startup logs. Reply topics remain single-partition in the current single-orchestrator topology.

Lane-wide completion order can vary when `parallelism > 1`. `AGENT_RUN` uses `agentRunId -> missionId -> jobId` and `MISSION` uses `missionId -> agentRunId -> jobId`. Those strategies serialize jobs with the same key. `JOB` uses `jobId` and supports independent execution.

One active orchestrator owns its local lane workers and in-memory waiters. The worker commits the Kafka offset before claiming the job, then completes the waiter by `jobId` when the tool loop exits. It also publishes the result to the lane's single-partition reply topic. Lane worker parallelism is supported within that process.

If a worker cannot commit the offset, it settles an unclaimed waiter immediately. The routine can retry this rejection once with a fresh job ID when Tack assigns the ID. A redelivery cannot claim the rejected job, and a failing redelivery cannot revoke an existing claim. An unclaimed request that never reaches a worker is withdrawn at the earlier of the claim and reply deadlines. Once claimed, the job holds its AgentRun until the tool loop exits. A process crash after commit can leave external effects incomplete or unknown, and the committed request is skipped on restart.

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
  connection on demand and checks tool grants and configured argument checks before dispatch.
  Native tool schemas and result content stay intact. Failed reinitialization invalidates the cached client. The persona execution log includes an
  abbreviated preview of the response.

## Development

Run tests:

```bash
./mvnw test
```

CI runs these checks with Java 21 and Node.js 24.

```bash
./mvnw -B clean package -Dmaven.test.skip=true
./mvnw -B clean verify -Pframework-only
node src/test/smoke/workspace-metrics.test.mjs
```

The first build compiles and packages the complete application, including the example.
The second starts from a clean target, excludes the example classes and schemas, and runs
the framework suite once. Failsafe checks the packaged Workspace in this isolated build.
Both Maven commands enforce the routine Checkstyle rules. The Node.js command exercises
the browser's [profiler calculations](execution-profiler.md#verify-locally).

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

Framework packages are under `src/main/java/us/nusun/tack`. Tests mirror the capability packages under
`src/test/java` and use test-owned consumers and configuration.
