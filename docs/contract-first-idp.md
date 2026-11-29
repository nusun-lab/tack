# Contract-First IDP in Tack

Start a software-team mission with `software-team/noah` and routine
`software-team/director`. Include `scope.cfIdpAnchor` in the mission request
with a fresh lowercase anchor of 3–9 letters. Tack combines the anchor with
the admitted mission ID to derive the Agent Domain System name. Child runs
retain that scope. The lab uses one active Agent Domain mission at a time.

After the project and channel are established, the Director checks the
managed System's reviewed Component source receipt and the Product Owner's
ready Epic. The existing admission route starts any missing Developer and
Quality Engineer runs within mission capacity. A stale conversation about a
scaffolding delay cannot keep those roles out once both gates are satisfied.

The Architect's main routine discovers catalog entities and invokes the
System, OpenAPI Specification and Component golden paths through native
Developer Hub MCP. The action profile checks the template, Domain, System,
exact input keys and approved component profile. It accepts one self-contained
OpenAPI JSON upload and one Quarkus Camel JVM component pinned to a published
contract commit. It reserves one submission per template. Inspect the task,
catalog and Git outputs before retrying an uncertain submission.

Configure the Architect's Developer Hub external identity with
`DEVELOPER_HUB_MCP_URL` and `DEVELOPER_HUB_MCP_TOKEN`. The lab enables
`TACK_CF_IDP_EXECUTE_GOLDEN_PATHS` after configuring the portal identity and
Gitea handoff account. The handoff account validates generated PRs and records
the protected application branch commit in the System's delivery configuration.
The existing platform controllers publish contracts, build images and reconcile
development workloads from Git. Both credentials stay outside OpenShell.

The observation profile uses `OPENSHIFT_MCP_URL` and `OPENSHIFT_MCP_TOKEN`
to read the managed dev namespace through the internal OpenShift MCP gateway.
The System chart grants its observer permissions after activation. The profile
covers deployments, pods, events, services, routes and Tekton runs. OpenShell
grants curl and the sandbox Java 21 runtime read-only access to the exact
contract artifact. This lets Maven retrieve the pinned contract for local tests.
Curl can exercise the deterministic dev Route. The QA routine uses it for
behavioral evidence.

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

Apicurio's Maven plugin uses a Vert.x client that ignores the OpenShell JVM
proxy settings. For a scoped sandbox Maven invocation, Tack's authored
application uses a short-lived loopback adapter for reads of that mission's
published artifact. It uses OpenShell's existing inspected curl policy and
accepts only a pinned version-content request. Developer builds still run the
generated Maven lifecycle. Tekton and developer environments with direct
registry connectivity use the generated Apicurio URL.
