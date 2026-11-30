# Contract-First IDP in Tack

Start a software-team mission with `software-team/noah` and routine
`software-team/director`. Include `scope.cfIdpAnchor` in the mission request
with a fresh lowercase anchor of 3–9 letters. Tack combines the anchor with
the admitted mission ID to derive the Agent Domain System name. Child runs
retain that scope. The lab uses one active Agent Domain mission at a time.

The Director checks the active roster to start the Project Manager. The
Kaneo project and private Mattermost channel gate the Product Owner and
Architect. The native Component repository and its catalog descriptor and the Product Owner's
ready Epic gate the Developer and Quality Engineer. The existing admission
route applies mission capacity to every start.

The Architect's main routine discovers catalog entities and invokes the
System, OpenAPI Specification and Component golden paths through native
Developer Hub MCP. The action profile checks the template, Domain, System, permitted input keys and approved profile.
The lab policy allows one self-contained OpenAPI JSON upload and one Quarkus
Camel JVM component pinned to a published contract commit. Inspect any available
task evidence, catalog state, repositories and PRs before retrying an uncertain
submission. The shared portal identity limits native task visibility.

Configure the Architect's Developer Hub external identity with
`DEVELOPER_HUB_MCP_URL` and `DEVELOPER_HUB_MCP_TOKEN`. The lab enables
`TACK_CF_IDP_EXECUTE_GOLDEN_PATHS` after configuring portal access. The Architect reads the published platform
TechDocs, reviews generated configuration and uses the normal protected PR
merge flow. Gitea signs build events and Tekton verifies them. CF-IDP publishes
contracts, isolates compilation from image publication, and activates the
development image by immutable digest. Webhook signing and publisher
credentials stay outside OpenShell.

The observation profile uses `OPENSHIFT_MCP_URL` and `OPENSHIFT_MCP_TOKEN`
to read the managed dev namespace through the internal OpenShift MCP gateway.
The System chart grants its observer permissions after activation. The profile
covers deployments, pods, events, services, routes and Tekton runs. OpenShell
grants curl read-only access to the exact contract artifact and the mission's
development Route. QA uses the Route for behavioral evidence.

The lab authenticates `POST /missions` and `POST /workspace/reset` with the
separately managed `TACK_WORKSPACE_WRITE_TOKEN`. Workspace reads retain their
existing access policy. See the lab platform repository's
`docs/tack-contract-first-idp.md` for the submission command and deployment
configuration.

Managed application PRs use the protected branch's normal merge path. The
merge tool checks the current PR and its Git ancestry before requesting a
merge. If the base advanced, update the existing contribution branch, rerun
checks, then merge using the new head. Force merge is disabled.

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

The v1 template selects the Quarkus Camel Java DSL profile and its explicit
JVM build target. The generated Maven lifecycle downloads the independently
published API version during `initialize`. Implement its generated Camel
operation routes using the published paths and operation IDs. The contract
belongs to the API repository and stays outside the application source tree.

OpenShell 0.1.9 supplies inspected Java HTTPS and HTTP access under process
policy. The lab sets the internal Apicurio endpoint through `MAVEN_ARGS` and
sets `-Dvertx.disableDnsResolver=true -Djava.net.preferIPv4Stack=true` through
`JAVA_TOOL_OPTIONS`. Use ordinary Maven commands. The policy permits Java to
read the mission artifact's version-content path over the designated Service
port. The generated Maven invocation and dependency remain intact in Tekton.
