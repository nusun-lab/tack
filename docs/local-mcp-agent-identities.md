# Set up the software team's services and identities

[CF-IDP example quickstart](contract-first-idp.md) · [Authority and verification](cf-idp-native-authority.md)

The example uses separate persona identities. Provision the shared services and credentials once, then let the team create mission-specific work through its normal workflow.

## Services

| Service | Setup |
| --- | --- |
| Kaneo | A native Streamable HTTP MCP endpoint and a dedicated workspace named `Tack Software Team`. Grant the six users access to existing and future mission projects. |
| Mattermost | A Streamable HTTP MCP endpoint and a team accessible to the six accounts. Let the Project Manager create private channels, resolve teammates and grant access. |
| GitHub or Gitea | Use the organization named by the Domain catalog annotations. Verify repository permissions, contributor branches or forks and Architect merge rights under branch protection. |
| Developer Hub | A native MCP endpoint that exposes catalog, TechDocs, and the System, OpenAPI Specification, and Component golden paths for the assigned Domain. Give the Architect template submission and appropriate task/output access. Give other personas the catalog and documentation access needed by their profiles. |
| OpenShift observation | A native MCP observation endpoint with effective read access to the configured build and application environments. The Architect and QA use the deployment, pipeline and Route evidence. Use the endpoint's supported MCP version when an explicit override is needed. |
| OpenShell | A reachable 0.1.9 gateway and a Java 21/Maven sandbox image. The PM, Architect, Developer and QA use sandboxes. The Director and Product Owner opt out. [OpenShell configuration](openshell-sandboxes.md#configuration) |

The permissions for Tekton builds, Apicurio publication, GitOps reconciliation and runtime deployment belong to the platform. Verify the installed golden paths and their generated outputs before running the example.

## Select the source host

Set `SOFTWARE_TEAM_SCM=github` for a GitHub.com Domain. Configure `GITHUB_MCP_URL` with the
[GitHub MCP server](https://github.com/github/github-mcp-server) endpoint approved for your organization.
The sample uses its hosted endpoint. Each account needs its own `<NAME>_GITHUB_HANDLE` and
`<NAME>_GITHUB_TOKEN` for MCP and HTTPS Git. Confirm the endpoint and access policies before
supplying credentials. Never put credentials in the mission, a clone URL or a tool argument.

Verify that the server exposes identity, repository, Git and pull request tools. As each persona,
confirm `get_me` and read the Domain repository. Check that contributors can push a feature branch or
use `fork_repository` and `create_pull_request`. The Architect needs access to review the exact diff,
checks and current head using `pull_request_read` and to use `merge_pull_request` when permitted.
The platform GitHub App still handles scaffolding. Keep persona credentials separate from that app.

Existing deployments default to `SOFTWARE_TEAM_SCM=gitea`. Configure `GITEA_MCP_URL`, `GITEA_URL`
and the Gitea tokens for this mode. Only the selected source host is registered. Switch modes only
Override a default Gitea login with `PERSONA_<NAME>_IDENTITY_GITEA_HANDLE` when it differs from the table.
with an empty workspace and no active sandboxes. Never point a source token at the other server.

## Accounts

Configure accounts with the handles declared by the [persona providers](../src/main/java/us/nusun/tack/example/persona). Configure each persona's email consistently across Tack, Kaneo and Developer Hub where used.

| Persona | Environment prefix | Gitea handle | Mattermost username |
| --- | --- | --- | --- |
| Noah (Director) | `NOAH` | `director-agent` | `director-agent` |
| Owen (Project Manager) | `OWEN` | `project-manager-agent` | `project-manager-agent` |
| Ethan (Product Owner) | `ETHAN` | `product-owner-agent` | `product-owner-agent` |
| Avery (Architect) | `AVERY` | `architect-agent` | `architect-agent` |
| Miles (Developer) | `MILES` | `application-developer-agent` | `app-developer-agent` |
| Quinn (Quality Engineer) | `QUINN` | `qa-agent` | `qa-agent` |

Use one native Kaneo MCP OAuth bearer token per persona. Verify the Kaneo IDs with `whoami` and `list_workspace_members`. The Director reads. The PM manages projects, work, assignment, labels, relations and coordination. PO and QA need assignment where their routines use it, along with work and evidence editing. The Architect and Developer need access to their assignments and evidence. Renew tokens according to the site's authorization flow and configured lifetime.

## Environment

Use the [example environment file](local-agent-identities.env.example) for a gitignored local `.env`. On OpenShift, supply secrets through the deployment's configured secret references and use GitOps for deployment changes. Restart the Tack process to load rotated environment credentials.

| Variable | Purpose |
| --- | --- |
| `KANEO_MCP_URL`, `GITEA_MCP_URL`, `MATTERMOST_MCP_URL` | MCP endpoints for work, source, and chat |
| `DEVELOPER_HUB_MCP_URL`, `OPENSHIFT_MCP_URL` | MCP endpoints for the portal and runtime observation |
| `OPENSHIFT_MCP_PROTOCOL_VERSION` | Optional protocol version for the configured observer |
| `GITEA_URL` | HTTP(S) origin used for sandbox Git credentials |
| `PERSONA_<NAME>_EMAIL` | Persona's configured email |
| `<NAME>_KANEO_TOKEN`, `<NAME>_MATTERMOST_TOKEN`, `<NAME>_GITEA_TOKEN` | Credentials for work, chat and the optional Gitea connection |
| `<NAME>_DEVELOPER_HUB_MCP_TOKEN`, `<NAME>_OPENSHIFT_MCP_TOKEN` | Credentials for each persona that uses the portal or the observer |
| `SOFTWARE_TEAM_PLATFORM_DOMAIN`, `SOFTWARE_TEAM_PLATFORM_DOCUMENTATION` | Domain reference and the platform guide the Architect should consult |
| `SOFTWARE_TEAM_SPECTRAL_RULES_URL` | Published HTTPS ruleset used for local contract preflight |
| `SOFTWARE_TEAM_APPLICATION_HOSTS` | Approved application host or gateway-supported host pattern for HTTPS QA |
| `SOFTWARE_TEAM_INTERNAL_REGISTRY` | Approved HTTP Apicurio Service URL, including port and registry API base path |
| `SOFTWARE_TEAM_REGISTRY_ADDRESS`, `SOFTWARE_TEAM_JAVA_EXECUTABLE` | Registry address allowed by policy and Java executable path in the sandbox image |

Gitea uses `Authorization: token`. Other example MCP connections use bearer authentication. Each configured endpoint verifies its own credentials. Use the corresponding persona token variable in the table. For a platform that needs Maven arguments or JVM options to reach its internal registry, set the [OpenShell environment settings](openshell-sandboxes.md#configuration) to the deployment's approved values.

Gitea mode uses the tool names from Gitea MCP 1.13. The example pins that server to MCP `2026-07-28` so transient outages cannot trigger LangChain4j's legacy protocol fallback during reconnect. Configure the server's `--tools` option with the upstream `fork_repo` alias so it publishes `repo_write` with only the `fork` method. Gitea continues to enforce repository permissions for each persona's token.

The example also pins Kaneo to MCP `2026-07-28`, which Kaneo 2.50 supports. Both connections recover from transient errors using their configured protocol.

## Bundled inference lanes

The example registers `low-pass` and `high-pass`, with config names `low` and `high`. Both use the framework default model unless you set `LLM_LOW_ENDPOINT`, `LLM_LOW_MODEL`, `LLM_LOW_API_KEY`, or the `LLM_HIGH_` equivalents. Both default to one worker. Low-pass uses `AGENT_RUN` partitioning and high-pass uses `JOB`. Low-pass defaults to temperature `0.2`, and high-pass to `0.30`. Both set top-p to `0.90` and top-k to `20`. See the [example lane properties](../src/main/resources/application.properties) and [model sampling](model-sampling.md) for overrides.
