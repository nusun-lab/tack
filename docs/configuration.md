# Runtime configuration

[Back to getting started](../README.md)

Tack needs JDK 21, a Kafka broker, and an OpenAI-compatible model endpoint. Use a model that supports the capabilities selected by your routines, including tool calling for Acts with tools. Additional services depend on the application.

The Maven Wrapper (`./mvnw` or `mvnw.cmd` on Windows) downloads Maven 3.9.11 automatically. Set `JAVA_HOME` or put JDK 21 on your PATH. Kafka Dev Services is disabled. Start your broker before Tack.

## Configuration reference

The [application properties](../src/main/resources/application.properties) are authoritative. Set overrides in the environment, or keep local values in the gitignored `.env` file and export them before starting the application.

```bash
set -a
source .env
set +a
./mvnw quarkus:dev
```

### Kafka and runtime

| Environment variable | Default |
| --- | --- |
| `KAFKA_BOOTSTRAP_SERVERS` | `localhost:9092` |
| `AGENT_RUN_SCHEDULED_TOPIC` | `agent-runs.scheduled` |
| `AGENT_RUN_SCHEDULED_CONSUMER_GROUP` | `agent-run-scheduler` |
| `AGENT_RUN_SCHEDULED_CONSUMER_ENABLED` | `true` |
| `LLM_TOPIC_DEAD_LETTER` | `llm.dead-letter` |
| `LLM_WORKER_ENABLED` | `true` |
| `LLM_CONSUMER_GROUP` | `tack-workers` |
| `LLM_KAFKA_PROVISION_TOPICS` | `true` |
| `LLM_KAFKA_TOPIC_PARTITIONS` | `1` |
| `LLM_KAFKA_TOPIC_REPLICATION_FACTOR` | `1` |
| `LLM_CLAIM_TIMEOUT_MS` | `180000` |
| `LLM_REPLY_TIMEOUT_MS` | `900000` |

## Inference

| Environment variable | Default |
| --- | --- |
| `LLM_MODEL_DEFAULT_OPENAI_BASE_URL` | `http://localhost:8000/v1` |
| `LLM_MODEL_DEFAULT_OPENAI_API_KEY` | `not-needed` |
| `LLM_MODEL_DEFAULT_OPENAI_MODEL` | `qwen-36-27b` |
| `LLM_MODEL_DEFAULT_OPENAI_TEMPERATURE` | `0` |
| `LLM_MODEL_DEFAULT_OPENAI_MAX_TOKENS` | `4092` |
| `LLM_MODEL_DEFAULT_OPENAI_TIMEOUT_MS` | `300000` |
| `LLM_MODEL_DEFAULT_OPENAI_STRICT_JSON_SCHEMA` | `true` |
| `LLM_MODEL_DEFAULT_OPENAI_THINKING_OFF_ENABLED` | `true` |
| `LLM_MODEL_DEFAULT_TOOL_MEMORY_MAX_TOKENS` | `50000` |
| `LLM_MODEL_DEFAULT_MAX_TOOL_CALLING_ROUND_TRIPS` | `50` |

The tool-call budget counts individual calls in one action pass. Lanes can override the transcript limit, call budget, context window, and output budget. Increasing the transcript budget cannot expand the model's context window. See [tool-pass safety](architecture.md#tool-pass-safety).

| Additional environment variable | Default |
| --- | --- |
| `LLM_MODEL_DEFAULT_OPENAI_CONTEXT_WINDOW` | `69632` |
| `LLM_MODEL_DEFAULT_STRUCTURED_OUTPUT_PROVIDER_SCHEMA_ENABLED` | `false` |
| `LLM_MODEL_DEFAULT_OPENAI_REASONING_EFFORT` | unset |

Tack validates structured results locally. When provider-side schema constraints are enabled, the provider must also support them. A lane provider declares its own endpoint, model and Kafka topics, and can associate settings under `llm.inference-lane.<config-name>`. See [model sampling](model-sampling.md) and [lane authoring](authoring.md#select-model-resources).

### OpenShell and MCP

See [OpenShell configuration](openshell-sandboxes.md#configuration) for sandbox lifecycle, execution timeouts and image selection.

| Environment variable | Default |
| --- | --- |
| `AGENT_MCP_TRANSPORT_TIMEOUT_MS` | `60000` |
| `AGENT_MCP_INITIALIZATION_TIMEOUT_MS` | `30000` |
| `AGENT_MCP_LOG_TRANSPORT_REQUESTS` | `false` |
| `AGENT_MCP_LOG_TRANSPORT_RESPONSES` | `false` |

## Deploy on OpenShift

Adapt the [deployment](../deploy/openshift/deployment.yaml) and [Strimzi topic manifests](../deploy/openshift/kafka-topics.yaml) to your image, broker, model, and lane declarations. The sample enables OpenShell and supplies a plaintext endpoint. Change those settings or disable the integration according to your gateway. Supply application credentials through your secret store. Ensure existing request topics have at least as many partitions as their lane parallelism. Provision each reply topic with one partition.

Run a single Tack replica with its workers. See [runtime boundaries](architecture.md#runtime-boundaries).

## Workspace API

| Endpoint | Method | Purpose |
| --- | --- | --- |
| `/missions` | POST | Admit a mission and schedule its initial AgentRuns |
| `/workspace/view` | GET | Inspect catalogs, missions, AgentRuns, thoughts, and timelines |
| `/workspace/profile` | GET | Read [execution profiler](execution-profiler.md) measurements and recent local intervals |
| `/q/metrics` | GET | Scrape the Micrometer Prometheus registry |
| `/workspace.html` | GET | Open Mission, the default agent run dashboard |
| `/workspace/personas.html` | GET | Compare persona activity and inspect traits and identities |
| `/workspace/routines.html` | GET | Inspect routines, steps, decisions and resource use |
| `/workspace/inference-lanes.html` | GET | Inspect lane configuration and measurements by model and pass |
| `/workspace/tools.html` | GET | Inspect tool executions, profiles, policies and MCP servers |
| `/workspace/reset` | POST | Clear runtime state and delete Tack-owned sandboxes |

### Mission submission

Send a nonblank `goal` and a nonempty `agentRuns` array. Each entry requires a registered `personaId` and `routineId`. An optional `subroutineId` selects a declared subroutine, and `input` supplies a JSON object for that run.

The optional `requestId` HTTP header sets the mission ID. Tack generates one when the header is absent or blank. Tack rejects an ID already in use in the current process. A repeated POST never returns the previous response or resumes an existing run. If an HTTP request times out, check the run in `/workspace/view` and inspect admission logs before retrying. Any sandbox setup occurs before acceptance.

HTTP 202 means at least one initial run was published or started. Inspect the individual handles for partial failures. If every initial publication fails and Tack withdraws every run before execution, HTTP 503 returns `status: failed` with the failed handles. Only then can you submit the same ID again to create fresh runs. The failed projections remain visible under the original run IDs.

### Write access and reset

Set `TACK_WORKSPACE_WRITE_TOKEN` to require `Authorization: Bearer <token>` on `POST /missions` and `POST /workspace/reset`. A missing or incorrect token returns HTTP 401 when this setting is enabled. An unset token leaves the writes open. This setting applies to HTTP writes only. Control network and read access using your deployment's ingress policy.

Mission reads `GET /workspace/view`. The entity pages also read `GET /workspace/profile`. The projection includes mission goals, thoughts, and workflow evidence. Restrict access to those views according to the data they carry.

**Reset is destructive.** Use it on an idle deployment when you intend to discard the current workspace. It purges records from the configured Tack Kafka topics, deletes Tack-owned sandboxes on the configured OpenShell gateway when enabled, and clears in-memory missions, runs, and projections. Backing services retain projects, chat, repositories, and deployed resources. The reset response lists purged topics and deleted sandboxes.

## Troubleshooting

### A mission is accepted but never starts

Tack retries a failed schedule publication once with the original run ID. If neither attempt is acknowledged and execution has not started, the handle and projection report `failed` and the slot becomes available. A late event cannot start a withdrawn run. Check each handle independently. If a run remains `accepted` after a successful publish, check the scheduler consumer and `agent-runs.scheduled`. State remains process-local.

### An LLM request times out

Both `LLM_CLAIM_TIMEOUT_MS` and `LLM_REPLY_TIMEOUT_MS` must be positive integers in milliseconds. Invalid settings stop submission before reply registration and publication to the inference lane.

Check the selected lane's worker logs for the job ID, AgentRun ID, and Kafka partition and offset. In `/workspace/view`, match `outstandingRequests` to each AgentRun and check `claimed` and `ageMs`. An unclaimed request is withdrawn at the shorter of `LLM_CLAIM_TIMEOUT_MS` and `LLM_REPLY_TIMEOUT_MS`. A claimed job retains ownership while the worker finishes, even beyond that threshold. Check the last tool call and the model endpoint timeout before intervening. Check for failed runs even if their teammates are still active.

### MCP tools do not appear

Confirm that the profile allows the tool, the server URL is configured, and the persona has a valid identity for that server ID. Check initialization errors and the server’s supported protocol version. A configured per-server protocol version is applied during initialization. A failed reinitialization invalidates the cached client so the next discovery can connect again.

### `sandbox_exec` or sandbox work fails

See [OpenShell persona sandboxes](openshell-sandboxes.md#troubleshooting) for sandbox creation, profile exposure, Git provider/authentication, package egress, execution timeouts, and reset/orphan cleanup.

### A tool response exceeds the inference budget

MCP result content enters inference in LangChain4j's native representation. Check the lane's token budget logs and use a narrower query when the server supports one, such as a smaller page or an explicit field selection.

### Jobs from one AgentRun execute out of order

Use `PartitionKeyStrategy.AGENT_RUN`, verify request-topic partitioning, and remember that ordering applies only within one Kafka partition. Different lanes are independent queues.
