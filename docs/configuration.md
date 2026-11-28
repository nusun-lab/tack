# Runtime configuration

[Back to getting started](../README.md)

Tack needs JDK 21, a Kafka broker, and an OpenAI-compatible model endpoint. The model must support the capabilities selected by the routines (including tool calling for acts that use tools). Additional services depend on the application. The bundled software team requires the [MCP services and identities](local-mcp-agent-identities.md) and [OpenShell execution](openshell-sandboxes.md).

The Maven Wrapper (`./mvnw` or `mvnw.cmd` on Windows) downloads Maven 3.9.11 automatically. Set `JAVA_HOME` or put JDK 21 on your PATH. Kafka Dev Services is disabled; start your broker before Tack.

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

The software-team example defaults to temperature `0.2`, top-p `0.90`, and top-k `20` on low-pass, and temperature `0.30`, top-p `0.90`, and presence penalty `0.0` on high-pass. The corresponding `LLM_LOW_*` and `LLM_HIGH_*` settings override these defaults.

The bundled lanes also accept `LLM_LOW_ENDPOINT` / `LLM_HIGH_ENDPOINT`, `LLM_LOW_MODEL` / `LLM_HIGH_MODEL`, and `LLM_LOW_API_KEY` / `LLM_HIGH_API_KEY` overrides. The `LLM_LOW_PARALLELISM` and `LLM_HIGH_PARALLELISM` settings default to `1`; their partition strategies default to `AGENT_RUN` and `JOB` respectively. See [model sampling](model-sampling.md) and [lane parallelism](architecture.md#inference-lane-parallelism).

| Additional environment variable | Default |
| --- | --- |
| `LLM_MODEL_DEFAULT_OPENAI_CONTEXT_WINDOW` | `69632` |
| `LLM_MODEL_DEFAULT_STRUCTURED_OUTPUT_PROVIDER_SCHEMA_ENABLED` | `false` |
| `LLM_MODEL_DEFAULT_OPENAI_REASONING_EFFORT` | empty |
| `LLM_KAFKA_PROVISION_TOPICS` | `true` |

When provider-side schema constraints are enabled, the provider must support them. Tack validates structured results locally. See the [application properties](../src/main/resources/application.properties) for all supported per-lane settings.

### OpenShell and MCP

See [OpenShell configuration](openshell-sandboxes.md#configuration) for sandbox lifecycle, execution timeouts and image selection.

| Environment variable | Default |
| --- | --- |
| `AGENT_MCP_TRANSPORT_TIMEOUT_MS` | `60000` |
| `AGENT_MCP_INITIALIZATION_TIMEOUT_MS` | `30000` |
| `AGENT_MCP_LOG_TRANSPORT_REQUESTS` | `false` |
| `AGENT_MCP_LOG_TRANSPORT_RESPONSES` | `false` |

## Deploy on OpenShift

The [deployment](../deploy/openshift/deployment.yaml) and [Kafka topic manifests](../deploy/openshift/kafka-topics.yaml) are starting points, not a complete installation. Supply your image, broker, model endpoint, OpenShell connection, and application credentials. Keep secrets in your secret store and inject them as environment variables. Ensure lane request topics have at least as many partitions as their configured workers.

Run a single Tack replica with its workers; see [runtime boundaries](architecture.md#runtime-boundaries).

## Workspace API

| Endpoint | Method | Purpose |
| --- | --- | --- |
| `/missions` | POST | Admit a mission and schedule its initial AgentRuns |
| `/workspace/view` | GET | Inspect catalogs, missions, AgentRuns, thoughts, and timelines |
| `/workspace.html` | GET | Open the live workspace dashboard |
| `/workspace/reset` | POST | Clear runtime state and delete Tack-owned sandboxes |

The mission request must include a nonblank `goal` and at least one `agentRuns` entry. Each entry requires a known `personaId` and `routineId`, with optional `subroutineId` and JSON-object `input`. The optional `requestId` HTTP header supplies the mission ID; otherwise Tack generates one. It is not an idempotency key: resubmitting can admit new runs. Successful admission returns HTTP 202 with the mission ID and accepted handles, not completed results.

**Reset is destructive.** Use it only when you intend to discard the current experiment and its sandbox state. It is not an external-resource cleanup: projects, chat, and repositories may remain in their backing services.

```bash
curl -i -X POST http://localhost:8080/workspace/reset
```

## Troubleshooting

### A mission is accepted but never starts

Check the scheduler consumer, Kafka connectivity, `agent-runs.scheduled`, and whether the run remains `accepted` in `/workspace/view`. Admission and publication are not yet transactional.

### An LLM request times out

Check the selected lane's worker logs for the job ID, AgentRun ID, and Kafka partition and offset. Check the model endpoint timeout and `LLM_REPLY_TIMEOUT_MS` to distinguish a slow active worker from a request that never started.

### MCP tools do not appear

Confirm the selected profile includes the server, the server URL is present, the persona has the required identity, the tool is allowed, and MCP initialization completed.

### `sandbox_exec` or sandbox work fails

See [OpenShell persona sandboxes](docs/openshell-sandboxes.md#troubleshooting) for sandbox creation, profile exposure, Git provider/authentication, package egress, execution timeouts, and reset/orphan cleanup.

### A tool response exceeds the inference budget

MCP result content enters inference in LangChain4j's native representation. Check the lane's token budget logs and use a narrower query when the server supports one, such as a smaller page or an explicit field selection.

### Jobs from one AgentRun execute out of order

Use `PartitionKeyStrategy.AGENT_RUN`, verify request-topic partitioning, and remember that ordering applies only within one Kafka partition. Different lanes are independent queues.
