# Contract-First IDP in Tack

Start a software-team mission with `software-team/noah` and routine
`software-team/director`. Include `scope.cfIdpAnchor` with a fresh lowercase
anchor of 3–9 letters. Tack combines the anchor and admitted mission ID to
derive the Agent Domain System identifier. Child runs inherit that scope.
Use distinct anchors for separate Kaneo projects and Mattermost channels.

The Director decides staffing from mission needs and the roster. Admission
enforces capacity and keeps each active or completed persona covered for that
mission. A failed run can be deliberately replaced. Application repository
creation and Epic state do not gate staffing.

The Architect uses Developer Hub MCP to discover the platform and initiate
the System, OpenAPI Specification and Component golden paths. Tack checks
the admitted Domain and System, reserves names within that System, limits
credential overrides, and restricts Components to mission API references.
The native template and platform build policy define the supported
implementation profiles.

For Git-based contract authoring, create the API draft with the golden path's
optional upload empty. Author and validate the contract in its API repository.
Review and integrate that contract on its protected branch. Then review the
generated System wiring PR. Its merge activates API publication from the
protected branch. Use the completed task's native links when the portal
exposes them, and check the exact repository and PR in Gitea before merging.
The Architect can use both sets of native tools in the same platform activity.

Each persona accepts a `<PERSONA>_DEVELOPER_HUB_MCP_TOKEN` credential. The
Architect is configured through `AVERY_DEVELOPER_HUB_MCP_TOKEN` with a
compatibility fallback to `DEVELOPER_HUB_MCP_TOKEN`. Other team members can
use the separately restricted `DEVELOPER_HUB_READ_TOKEN`. Only the
Architect's platform activity offers provisioning tools. The installed
shared service token does not establish Scaffolder task ownership.

Gitea signs build events and Tekton verifies them. CF-IDP publishes
contracts, isolates compilation from image publication, and selects the
development image by immutable digest. OpenShift MCP readers are scoped to
the activated development namespace through the internal observer gateway.
QA learns Route hosts from admitted, labeled Route objects returned by that
native MCP endpoint and replaces its sandbox's scoped HTTPS rule before
deployed verification. Contracts are read within the mission's registry group.

The lab authenticates `POST /missions` and `POST /workspace/reset` with the
separately managed `TACK_WORKSPACE_WRITE_TOKEN`. Workspace reads retain their
existing access policy. See the lab platform repository's
`docs/tack-contract-first-idp.md` for the submission command and deployment
configuration.

Managed application PRs use the protected branch's normal merge path. Use
native Gitea inspection for the specific repository and PR. Gitea rejects
stale protected-branch merges. Update the existing contribution branch and
rerun checks after an outdated-head rejection. Force merge is disabled.

A malformed working-memory update retries once. If it still fails, Tack keeps
the previous validated thought and carries the Act observations into the next
routine step. Workspace reports the deferred update. An Act that already ran
is never rerun by this recovery path. Active AgentRun memory is local to the
Tack process. Preserve mission evidence before replacing the deployment, then
submit a fresh mission if the previous run cannot continue.

The Director and Product Owner use MCP and run without a sandbox. Shell roles
wait for one combined OpenShell network-policy revision. An unavailable
lookup retries the read before sandbox creation. If a lookup or policy read
still fails, the Director defers child admission and checks eligibility on its
normal loop. Once OpenShell acknowledges a policy write, the next admission
resumes observing that revision. Other admission and execution failures keep
their existing error handling.

The lab's isolated image build currently supports Quarkus JVM packages.
The generated Maven lifecycle downloads the independently
published API version during `initialize`. Implement its generated Camel
operation routes using the published paths and operation IDs. The contract
belongs to the API repository and stays outside the application source tree.

OpenShell 0.1.9 supplies inspected Java HTTPS and HTTP access under process
policy. The lab sets the internal Apicurio endpoint through `MAVEN_ARGS` and
sets `-Dvertx.disableDnsResolver=true -Djava.net.preferIPv4Stack=true` through
`JAVA_TOOL_OPTIONS`. Use ordinary Maven commands. The policy permits Java to
read version-content paths inside the mission's registry group over the designated Service
port. The generated Maven invocation and dependency remain intact in Tekton.
