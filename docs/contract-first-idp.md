# Contract-First IDP in Tack

The Architect's `platform-discovery` subroutine uses Developer Hub's native
streamable HTTP MCP endpoint. It reads Domain, System and platform Target
entities, golden-path metadata and TechDocs through the
`developer-hub-discovery` tool profile. Configure the URL and the Architect's
dedicated bearer credential through `DEVELOPER_HUB_MCP_URL` and
`DEVELOPER_HUB_MCP_TOKEN`. The token is an external identity in Tack and stays
outside OpenShell sandboxes.

Submit a discovery mission by starting `software-team/avery` with routine
`software-team/architect` and `subroutineId` set to `platform-discovery`.
Include the System name in the goal. The result and MCP history are visible
in Workspace. This subroutine is intended for platform discovery. It does
not create a System, invoke a template or perform application delivery.

On the lab deployment, `POST /missions` and `POST /workspace/reset` require
`Authorization: Bearer <token>` from the separately managed
`TACK_WORKSPACE_WRITE_TOKEN` setting. Workspace reads retain their existing
access policy. Local instances may leave the setting blank for development.
