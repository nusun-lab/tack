# Camel Tack

![Camel Tack](src/main/resources/META-INF/resources/camel-tack-logo.png)

**Build mission-bound agent teams with Apache Camel.**

Define who your agents are, what they can do, and how they work together using ordinary Camel routes. Give them a mission and watch their work unfold. Tack handles model calls, tool execution, thought management, scheduling, and workspace visibility.

## Get started

Tack includes a small software team that can turn a mission into a backlog, source repositories, pull requests, and tested software. Start its Director; the Director brings the other roles into the mission as their work becomes relevant.

### 1. Prepare the team

You need JDK 21, Kafka, and an OpenAI-compatible model endpoint that supports tool calling and structured JSON output. The bundled software team also needs Kaneo (work tracking), Gitea (source control), Mattermost (conversation), and OpenShell (isolated development environments).

Follow the [software-team setup](docs/local-mcp-agent-identities.md) to provision the six identities, workspace, organization, and MCP connections. For a smaller exercise that needs only Kafka and a model, start with [write your first routine](docs/authoring.md).

```bash
git clone https://github.com/nusun-lab/tack.git
cd tack
cp docs/local-agent-identities.env.example .env
```

Fill in the connection URLs and persona credentials in `.env`. Add these settings, adapting the example addresses and model name to your environment:

```bash
KAFKA_BOOTSTRAP_SERVERS=localhost:9092
LLM_MODEL_DEFAULT_OPENAI_BASE_URL=http://localhost:8000/v1
LLM_MODEL_DEFAULT_OPENAI_MODEL=qwen-36-27b
LLM_MODEL_DEFAULT_OPENAI_API_KEY=not-needed
AGENT_SANDBOX_OPENSHELL_ENABLED=true
OPENSHELL_GATEWAY_ENDPOINT=http://localhost:8080
GITEA_URL=https://gitea.example.com
```

Use a reachable OpenShell gateway (not Tack's own HTTP endpoint); change the example port if running Tack and the gateway locally. See [OpenShell setup](docs/openshell-sandboxes.md) and [runtime configuration](docs/configuration.md). Both bundled inference lanes can share the same model endpoint or use separate models.

### 2. Start Tack

```bash
set -a
source .env
set +a
./mvnw quarkus:dev
```

The Maven Wrapper supplies Maven; Kafka and the model endpoint must already be running. Open the [workspace dashboard](http://localhost:8080/workspace.html).

### 3. Give the team a mission

Save this as `mission.json` and replace the placeholders in the goal with your own requirements. Describe what you want built, any constraints, and what success looks like. Choose a unique lowercase anchor word for the software team to use when naming its resources.

```json
{
  "goal": "Build [describe your application]. It should [describe the expected behavior and any constraints]. Success means [describe your acceptance criteria]. Use the unique mission anchor '[anchor]' in project, channel and repository names.",
  "agentRuns": [
    {
      "personaId": "software-team/noah",
      "routineId": "software-team/director"
    }
  ]
}
```

```bash
curl -i -X POST http://localhost:8080/missions \
  -H 'Content-Type: application/json' \
  --data-binary @mission.json
```

A successful request returns HTTP 202, a mission ID and accepted AgentRun handles. Sandbox preparation happens during admission and can take time. The team works asynchronously after acceptance.

The request contains two required inputs: the **goal** and the initial **agentRuns**. Each run selects a registered persona and routine; it can also select a named `subroutineId` and supply a structured `input` object. The mission anchor is a software-team naming convention in the goal, not a separate API field.

### 4. Watch the work

Open [the workspace dashboard](http://localhost:8080/workspace.html) to follow the live AgentRuns, thoughts, decisions, and operation history. Watch the same mission in Kaneo, Mattermost, and Gitea as the team creates work, collaborates, opens pull requests, and produces evidence.

```bash
curl -s http://localhost:8080/workspace/view
```

The Director starts the Project Manager, then the Product Owner and Architect, and finally the Developer and Quality Engineer when their prerequisites are ready. See [how the software team works](docs/software-team.md).

## Make Tack yours

The software team is just an example. Define your own application by supplying these inputs:

| You define | What it controls |
| --- | --- |
| **Mission** | The goal, starting agents, and structured run inputs. |
| **Persona** | An agent's role, traits, and external identities. |
| **Routine** | The workflow: ordinary Camel routes, decisions, loops, and subroutines. |
| **Prompts and schemas** | Instructions for individual steps and the shape of generated results. |
| **Tool profile** | Which capabilities are available to a particular act. |
| **Inference lane** | The model endpoint, model settings, and concurrency available to the work. |

The routine is where these pieces come together. For example, a coordinator can gather evidence and choose its next step:

```java
from("direct:coordinator")
        .setHeader(TackHeaders.THOUGHT_PURPOSE, constant("Evidence and next step"))
        .to("tack:thought-enter?name=plan&maxTokens=500")
        .setHeader(TackHeaders.PROMPT, constant("Review the current project."))
        .to("tack:act?id=review&toolProfile=workspace-readonly")
        .setHeader(TackHeaders.PROMPT, constant("What should happen next?"))
        .to("tack:decide?id=next&choices=proceed,wait,complete")
        .to("tack:thought-exit?name=plan");
```

The route decides when an agent thinks, acts, chooses, or creates a structured value. The model makes bounded decisions within that workflow, rather than controlling the entire workflow itself. Tack manages the execution behind those steps.

[Write your first routine →](docs/authoring.md)

## Documentation

| I want to… | Read |
| --- | --- |
| Define a persona, routine, prompt, schema, tool profile, or lane | [Authoring](docs/authoring.md) |
| Understand or adapt the bundled example | [Software team](docs/software-team.md) |
| Configure and troubleshoot a deployment | [Runtime configuration](docs/configuration.md) |
| Provision the team's tools and identities | [Software-team setup](docs/local-mcp-agent-identities.md) |
| Tune model sampling | [Model sampling](docs/model-sampling.md) |
| Configure isolated development environments | [OpenShell sandboxes](docs/openshell-sandboxes.md) |
| Understand how Tack works internally or contribute to the framework | [Architecture](docs/architecture.md) |

> Tack is an evolving single-orchestrator prototype. Mission state and model reply waiters are in memory. See [runtime boundaries](docs/architecture.md#runtime-boundaries) before relying on restart recovery or shared deployments.
