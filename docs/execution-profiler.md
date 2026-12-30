# Execution profiler

Open [Mission](http://localhost:8080/workspace.html) to see live agent runs. Each workspace page has its own URL. The four entity pages combine configuration from `GET /workspace/view` with measurements from `GET /workspace/profile`. Local measurements use the same Micrometer registry as `GET /q/metrics` and require no monitoring service.

| Page | What to inspect |
| --- | --- |
| [Mission](http://localhost:8080/workspace.html) | Select a run from the sidebar or the stacked cards on a phone. Expand a ThoughtFrame to read its full available content and copy retained references. Follow the step ID or an entity link to inspect aggregate measurements. |
| [Personas](http://localhost:8080/workspace/personas.html) | Execution, sleep, model calls, tokens and tool use across routines. Select a persona for its traits, identities, time by routine and activity timeline. |
| [Routines](http://localhost:8080/workspace/routines.html) | Step time, usage, failures and budget interruptions. Select a routine for routes, subroutines, lane bindings and the step ranking. |
| [Inference Lanes](http://localhost:8080/workspace/inference-lanes.html) | Configured parallelism, model calls and replies, tokens, finish reasons and queue time by model and pass. Parallelism is a setting. Queue time measures request to worker claim and excludes model-server scheduling. |
| [Tools](http://localhost:8080/workspace/tools.html) | Sort the tool and profile tables independently. Both use the same filters and observation window. Select a profile to narrow both tables or a tool to see its calling steps. |

Below the measurements, **Inventory** lists configured entries even if they have no activity in the selected window. When you select a persona, routine or profile, its configuration moves alongside its metrics and the remaining entries stay below.

On Tools, each MCP server links to every profile that uses it, including the selected profile. Expand a profile to inspect prompt guidance and allowed or denied tools, including policies for native tools without an MCP connection. Server cards show the endpoint and header names. They omit URL credentials, query strings, fragments and header values.

A dash means no measurement is available. Entity filters and detail selections are linkable. Following one of these links from Mission selects the relevant identity across runs. Metrics have no mission or run ID.

## Investigate a slow routine

1. In **Personas**, compare execution and sleep. Execution includes model calls, queue waits, tools and all other route work outside Camel delays. Multiple personas can run at once. Adding their times gives person-time, which can exceed elapsed time.
2. Select a persona and follow a routine. In **Steps**, sort by total time, input, mean cost or frequency. Open a configured ID. For a decision, inspect the counts and shares of the returned choices. For an act, compare the reported outcome, technical failures, interruptions, tool errors and input consumed per execution.
3. Follow a linked tool to see its calling steps. A server can appear in multiple profiles. The current persona and routine filters limit the list of calling steps.
4. Inspect the **Activity timeline** in Personas. Mission shows a crescent and elapsed seconds while an agent is inside a Camel delay. Both displays use the same intervals, including delays entered without a decision. The latest decision is retained when the agent wakes, so its name alone cannot tell you whether the agent is asleep.

A step spans its entire producer invocation, including tool calls and any nested inference. A tool timer covers its native executor. Queue time runs from the job request to a successful worker claim and includes transport. These are nested measurements. Never add them to persona execution time.

## Scope and accuracy

- **Since startup** covers the local process across all missions, including earlier runs after a workspace reset. **Since opening** subtracts the first local snapshot. Ordinary navigation between the four entity pages keeps that baseline in memory. Reloading the document, reopening an entity page from Mission or restarting the process establishes a new baseline. Keep one Tack replica.
- The UI reads `GET /workspace/profile?window=process`. A visible local view refreshes every 15 seconds. The timeline retains up to 2,048 completed intervals plus open intervals. The registry keeps aggregate measurements independently. A restart loses local measurements.
- Run timing begins at AgentRun context restoration and ends during route cleanup. Sleep measures elapsed delay including scheduler latency. The next child processor resumes execution timing. The UI includes live intervals. Prometheus phase timers record each interval at its end. Closed phases can include activity before the observation window. The timeline is local only.
- Step counts include failed invocations. A technically completed act can report `FAILED`, stop on a budget or defer its memory update. These signals overlap. The UI shows outcome shares among reported results and rates per completed or failed invocation. A missing observation has no implied outcome or confidence. Calls and usage can appear while their step is still running. Compare windows containing whole steps when interpreting averages.
- Latency quantiles interpolate cumulative histogram buckets after aggregation. They are approximate, especially for small samples. For a single local execution the measured duration is shown. The highest finite bucket is 30 minutes.
- Usage comes from each LangChain4j AI Service response, including intermediate tool rounds, synthesis, consolidation and model retries visible to the service. Missing token directions are counted separately. A failure without a response cannot supply usage. Low-level HTTP retries internal to a model client are outside the call count.
- Tool sizes count UTF-8 bytes of arguments and returned text. They exclude transport framing and binary results. The profiler never converts bytes to tokens. Returned errors, typed timeouts, other execution exceptions and nonzero sandbox exits count as failures. A tool returning a normal string containing an error message is still a normal result unless the native executor signals an error.

## Instrumentation and metric names

Camel route policies and message history measure routes and processors. Tack needs the configured primitive ID across worker exchanges. The producer times the invocation, and the existing claimed job binds the step to per-pass AI Service listeners and tool executors. The Camel response headers continue to serve diagnostics. They never increment usage. A Camel lifecycle strategy attaches delay interception to routes containing the Delay EIP.

Step keys are `persona`, `routine`, `primitive` and `step`. For thought entry and exit the step is the configured thought name. Inference metrics extend these keys with `lane`, `model` and `pass`. Tool metrics extend the step keys with the configured `profile`, `server` and native `tool` name. Keep these author-defined identifiers and decision choices stable. Avoid dynamically constructing endpoint IDs from work items. No metric contains prompts, payloads, free-form error messages, credentials or mission IDs.

| Prometheus metric | Dimensions and interpretation |
| --- | --- |
| `tack_step_duration_seconds_{count,sum,bucket}` | Step keys. One observation per invocation, including thrown failures |
| `tack_step_failures_total` | Step keys. Technical failure subset |
| `tack_step_results_total` | Step keys and `result`. Act outcome or validated decision choice |
| `tack_step_confidence_{count,sum,bucket}` | Step keys. Reported confidence in [0, 1] |
| `tack_step_interruptions_total` | Step keys and `reason`. Tool-call limits, exhausted transcript context and an empty final response with finish reason `LENGTH` count as `budget`. Repeated executions, repeated cycles and other interruptions count as `other`. Recorded immediately, before synthesis |
| `tack_step_exits_total` | Step keys and `reason` of `budget` or `other`. Recorded once when the primitive returns or throws. Budget share divides budget exits by all exits in the same window. Windows without exit data show no rate |
| `tack_step_deferred_total` | Step keys. Deferred working-memory updates |
| `tack_model_calls_total`, `tack_model_responses_total` | Inference keys. Requests issued and responses received. Responses add `finish` |
| `tack_model_tokens_total`, `tack_model_unmetered_total` | Inference keys and `direction` of `input` or `output`. Reported tokens and missing usage fields respectively |
| `tack_inference_queue_seconds_{count,sum}` | Inference keys. One queue observation per successful claim with a request timestamp |
| `tack_tool_proposals_total`, `tack_tool_rejections_total` | Step keys and `profile`. Proposals from model responses. Rejections add `reason` of `policy`, `unknown` or `arguments` |
| `tack_tool_duration_seconds_{count,sum,bucket}` | Tool keys. Each admitted executor attempt, including an actual retry |
| `tack_tool_failures_total` | Tool keys and `reason` of `error`, `timeout`, `exception` or `nonzero` |
| `tack_tool_bytes_total` | Tool keys and `direction` of `request` or `response` |
| `tack_persona_time_seconds_{count,sum}` | `persona`, `routine`, `phase` of `execution` or `sleep`. Closed intervals only |

MCP tools are measured inside the existing policy check using the original server and tool names. Native annotated tools and Camel tools use `sandbox`, `framework` and `camel` as local server identifiers. Only calls through the profiled agent pass are included. Direct integration calls outside that pass are outside this measurement. A proposed call can be dropped before dispatch, for example by the tool budget. Do not derive execution counts by subtracting rejections from proposals.

## Optional monitoring history

Use one existing Prometheus scrape job for the Tack HTTP port and `/q/metrics`. On OpenShift this can be a ServiceMonitor selecting the Tack service and its named HTTP port in a user-workload monitoring namespace. Verify the target is up and that its samples have a label such as `namespace` that scopes queries to the intended deployment. Confirm that your query identity can read that namespace.

Set the following runtime configuration only when using a remote query service. The URL is the full Prometheus instant query endpoint. Supply its trusted CA through the normal JVM trust store. The selector contains trusted label matchers without braces. Choose matchers that exclude other applications and duplicate scrapes.

```properties
tack.profiler.query-url=https://monitoring.example.org/api/v1/query
tack.profiler.selector=namespace="tack",service="tack"
tack.profiler.token-file=/var/run/secrets/monitoring/token
```

Equivalent environment variables are `TACK_PROFILER_QUERY_URL`, `TACK_PROFILER_SELECTOR` and `TACK_PROFILER_TOKEN_FILE`. The token file is optional, read at query time, and requires HTTPS. Use a scoped read identity. The server sends only the configured query and does not return credentials. Protect access to the workspace and metrics endpoint according to the sensitivity of the deployment.

The window picker enables **15m**, **1h**, **6h** and **24h** when configured. These views refresh on demand and use PromQL `increase` on each series before aggregation. A query failure is displayed explicitly. Results can be fractional due to scrape extrapolation. Short-lived series or increments before the first scrape can be missed. Empty history can mean missing coverage. Check a known active counter against the local view before interpreting zero as inactivity.

For example, these queries rank step cost, compare decision choices and estimate tool latency. Replace the sample matchers with those on your target.

```promql
topk(10, sum by (persona, routine, primitive, step) (
  increase(tack_step_duration_seconds_sum{namespace="tack",service="tack"}[1h])
))
```

```promql
sum by (persona, routine, step, result) (
  increase(tack_step_results_total{namespace="tack",service="tack",primitive="decide"}[1h])
)
```

```promql
histogram_quantile(0.95, sum by (profile, server, tool, le) (
  increase(tack_tool_duration_seconds_bucket{namespace="tack",service="tack"}[1h])
))
```

## Verify locally

Run `./mvnw clean verify -Pframework-only` to run the framework tests and the packaged Workspace checks.
Failsafe starts the Quarkus JAR on loopback with the write token unset, empty, whitespace-only and configured.
It verifies both read endpoints, the served assets, cache headers and profiler links without external services.
For focused unit tests, use `./mvnw -Dtest=ProfilerTest,ProfiledRoutineTest,ProfileHistoryTest,McpClientFactoryTest test`.

Run `node src/test/smoke/workspace-metrics.test.mjs` with Node.js 22.7 or newer to check the browser's aggregation
and window calculations. The test uses the built-in Node.js test runner and needs no package installation.

Check the configured Workspace on a running instance with the following commands.

```sh
curl -fsS http://localhost:8080/workspace/profile | jq '.samples | map(select(.metric == "tack_step_duration_seconds_count"))'
curl -fsS http://localhost:8080/q/metrics | grep '^tack_step_duration_seconds_count'
```

Take the snapshots between activities when comparing counts. A profile is empty before observed work. To examine changes during a run, open the page just before admission and select **Since opening**. Compare the dominant decision choices with the persona timeline and the relevant step's tool usage. Preserve the run interval and deployed revision separately when recording an experiment.
