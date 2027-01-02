# Camel Tack

![Camel Tack](src/main/resources/META-INF/resources/camel-tack-logo.png)

**Build mission-bound agent teams with Apache Camel.**

Define who your agents are, what they can do, and how they work together using ordinary Camel routes. Tack manages model calls, tool dispatch, thought state, scheduling, and workspace visibility. The application supplies its workflow, tools, and external identities.

## Get started

- **Write a Tack application.** Build a one-person planning routine using JDK 21, Kafka, and an OpenAI-compatible model endpoint. [Authoring tutorial](docs/authoring.md#write-your-first-routine)
- **Run the bundled software team.** Configure the example's services, then submit a mission with only the Director. [CF-IDP example quickstart](docs/contract-first-idp.md)

With Tack running, open [Mission](http://localhost:8080/workspace.html) to follow agent runs. Select a persona, routine, inference lane or tool profile to inspect its configuration and [execution metrics](docs/execution-profiler.md).

## Framework documentation

| I want to… | Read |
| --- | --- |
| Define personas, routines, tool profiles, or inference lanes | [Authoring a Tack application](docs/authoring.md) |
| Configure the runtime or use the workspace HTTP API | [Runtime configuration](docs/configuration.md) |
| Compare step costs, decisions, tool failures and sleep time | [Execution profiler](docs/execution-profiler.md) |
| Understand model and lane settings | [Model sampling](docs/model-sampling.md) |
| Enable sandbox execution and diagnose admission failures | [OpenShell persona sandboxes](docs/openshell-sandboxes.md) |
| Understand scheduling, memory, and runtime boundaries | [Architecture](docs/architecture.md) |

## Software-team example documentation

| I want to… | Read |
| --- | --- |
| Submit a mission and follow contract-first delivery | [CF-IDP example quickstart](docs/contract-first-idp.md) |
| Provision service identities and configure the example | [Software-team setup](docs/local-mcp-agent-identities.md) |
| Understand roles, workflow, and tool profiles | [The software team](docs/software-team.md) |
| Understand which system authorizes each operation | [CF-IDP authority and verification](docs/cf-idp-native-authority.md) |

Tack runs as a single orchestrator. A process restart loses in-memory mission and AgentRun state. Review the [runtime boundaries](docs/architecture.md#runtime-boundaries) before deploying or retrying interrupted work.
