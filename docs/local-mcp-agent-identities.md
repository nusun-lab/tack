# Set up the software team's services and identities

[Back to getting started](../README.md)

The bundled team uses distinct identities for each persona. Set up the shared services once; each mission then creates its own project, channel and repositories. This setup is specific to the software-team example. Custom Tack applications only need the tools they declare.

## 1. Provision the services

- **Kaneo:** a native Streamable HTTP MCP endpoint and a dedicated workspace named **Tack Software Team**.
- **Gitea:** a Streamable HTTP MCP endpoint and an organization named `agent-workspace`. The Architect must be able to create repositories and integrate PRs; other roles need access appropriate to their duties.
- **Mattermost:** a Streamable HTTP MCP endpoint and a team accessible to all six accounts. The Project Manager must be able to create private mission channels and add the active personas.
- **OpenShell:** a reachable gateway for development sandboxes. See [OpenShell configuration](openshell-sandboxes.md#configuration).

## 2. Create the persona accounts

The example's public handles are declared in the [persona providers](../src/main/java/us/nusun/tack/example/persona). Configure matching Gitea and Mattermost accounts and use the same persona email in Kaneo and Tack.

| Persona | Gitea and Mattermost username |
| --- | --- |
| Noah (Director) | `director-agent` |
| Owen (Project Manager) | `project-manager-agent` |
| Ethan (Product Owner) | `product-owner-agent` |
| Avery (Architect) | `architect-agent` |
| Miles (Developer) | `app-developer-agent` |
| Quinn (Quality Engineer) | `qa-agent` |

### Kaneo permissions and tokens

Grant the six Kaneo users workspace-wide access so they inherit access to existing and future mission projects. Their emails must match the corresponding `PERSONA_<NAME>_EMAIL` settings. Verify the six user IDs with `whoami` and `list_workspace_members`.

| Persona | Kaneo workspace permissions |
| --- | --- |
| Noah | Viewer |
| Owen | Read, create and update projects; create, read, update and assign tasks; create task labels; write comments and manage relations. The provisioned Owen account owns this dedicated workspace. |
| Ethan and Quinn | Member permissions plus `task: assign`. The provisioned workspace uses the `tack-planner` role. |
| Avery and Miles | Member |

Issue a separate native MCP OAuth access token as each persona using the site's
authorization-code flow with PKCE. Kaneo 2.50.0 issues 30-day bearer tokens and
advertises only the authorization-code grant. Rotate ahead of expiration by
authorizing again and restarting Tack with the replacement secret. Tack sends
the supplied bearer token directly to the native endpoint. Developer API keys
are for other Kaneo surfaces. [Kaneo 2.50.0 MCP authorization](https://github.com/usekaneo/kaneo/blob/v2.50.0/apps/api/src/mcp/index.ts)

## 3. Configure Tack

Use [the environment template](local-agent-identities.env.example) as the starting point for a local `.env` file. The template contains the model API keys, MCP URLs, persona emails, and per-persona tokens. Keep secrets out of source control.

| Variable | Purpose |
| --- | --- |
| `KANEO_MCP_URL` | Kaneo native MCP endpoint (for example, `https://kaneo.example.com/api/mcp`) |
| `GITEA_MCP_URL` | Gitea MCP server endpoint |
| `MATTERMOST_MCP_URL` | Mattermost MCP server endpoint |
| `GITEA_URL` | Base URL for sandbox Git operations |
| `PERSONA_<NAME>_EMAIL` | Persona's configured email |
| `<NAME>_KANEO_TOKEN` | Native MCP OAuth bearer token |
| `<NAME>_GITEA_TOKEN` | Gitea token |
| `<NAME>_MATTERMOST_TOKEN` | Mattermost token |

Replace `<NAME>` with `NOAH`, `OWEN`, `ETHAN`, `AVERY`, `MILES`, or `QUINN`. Gitea uses `Authorization: token`, and Kaneo and Mattermost use `Authorization: Bearer`. Set `AGENT_MCP_LOG_TRANSPORT_REQUESTS=false` and `AGENT_MCP_LOG_TRANSPORT_RESPONSES=false` to avoid logging sensitive transport details. Model credentials are separate from persona credentials.

On OpenShift, populate a Secret with these variables and reference it from the Tack container's `envFrom`. For example, a deployment that separates existing settings and Kaneo credentials can use:

```yaml
envFrom:
  - secretRef:
      name: tack
  - secretRef:
      name: tack-kaneo
```

Create or update the corresponding Secrets before referencing them. Restart Tack to pick up rotated credentials.

## 4. Start the example

Return to [getting started](../README.md#get-started). If a persona cannot find or modify an expected resource, verify its account, workspace/team membership, token, and permitted tools. See the [tool profile table](software-team.md#example-tool-profiles).
