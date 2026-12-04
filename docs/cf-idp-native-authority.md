# CF-IDP native authority follow-up

[Lab rollout PR #17](https://github.com/nusun-lab/platform-components/pull/17)
tracks the staged lab rollout. The follow-up source is on separate
`feature/cf-idp-native-authority` branches. The deployed GitOps baseline remains
the recovery point until the staged rollout is reconciled.

## Completed source changes

Tack expands a selected shorthand such as `#26` when the current Act contains
one matching structured link. It preserves the URL and its source tool through
thought graduation. Ambiguous numbers require a complete reference and
incidental links consume none of the identifier budget. The source identifies
where Tack obtained a reference. Current resource state requires separate
evidence from the authoritative system.

A replay used the original logged Spline PM orientation results and its actual
synthesis selection. Ten of twelve logged tool responses were complete,
including the Gitea result containing the Domain activation PR. Two tool
responses were truncated before capture. With a common 800-character
identifier budget, the old eager capture retained 787 characters and lost the
activation URL. The selection-driven version retained 440 characters and kept
the activation URL and its Gitea tool source. A separate framework test covers
two distinct PR locators through graduation and a chat report conflating them.

A Director can deliberately reactivate an eligible completed role using that
role's latest completed run ID. Ordinary admission still protects completed
coverage. Admission rejects active duplicates, old completions and references
from another mission. No platform artifact determines role eligibility.

The CF-IDP descriptions are serialized as scalar data in generated YAML and
JSON. The template test includes quotes, newlines, YAML syntax, and Unicode.
This permits removing the legacy description grammar and 140-character limit
in Tack. The native template owns the required boolean and profile schema.
The Architect activity no longer repeats the API authoring and activation
sequence from platform documentation or forces an immediate provisioning pass
after familiarization.

The compatibility harness validates chart and release version metadata. It
accepts an exact deployment SHA only when the clean checkout matches it.
For published releases the version tag must resolve to the tested checkout.
The effective Agent Domain chart pin passed, and a mismatched commit failed.
The Agent override was applied to a local target fixture. The shared
non-Agent chart pin was preserved.

## Native identity and plugin deployment

Backstage 1.49.4 supports constrained experimental OAuth client registration
and offline refresh. Its authorization-code flow establishes a Backstage
user through the configured sign-in resolver. An unbound service bearer
credential still produces no task owner. Initial persona sign-in and consent
are prerequisites for the authorization-code flow. Offline refresh addresses
periodic renewal within the configured session lifetime. Native client
credentials alone do not establish Backstage user ownership.

The release-matched completion-output backport `5ccced2` was compiled into
the exact installed 0.4.1 dynamic distribution. Its original source map
matches upstream release commit `b3377516`. The resulting artifact is
`scaffolder-mcp-extras-0.4.1-nusun.1.tgz`, SHA-256
`73b6a8dea6af9e0256072569ad59abd53b5d8ca7bd12cdb3c2567f5840f9a57c`.
A test invoked the packaged action with a user credential and checked the
delegation call, event cursor, exact structured PR/entity URL output and
upstream 403 behavior. This used a local HTTP fixture. The release is published
to the lab package registry. The running Developer Hub pod fetched it by the
proposed GitOps URL with a matching SHA-256. Native task inspection still
requires the identity and permissions described below.

For owner-scoped recovery use the native `scaffolder.task.read` condition
`IS_TASK_OWNER` with `createdBy: ["$currentUser"]` under the RHDH permission
policy after inventorying current portal consumers. Scope task creation and
template reads to the Architect's approved templates. Validate both native
task listing and individual events under the creator and an unrelated user.
The portal's existing disabled permission backend and shared service
credential require a live migration. Task output and task ownership are
separate rollout gates.

[Backstage authentication and offline access](https://backstage.io/docs/auth/offline-access/)
[Backstage Scaffolder permissions](https://backstage.io/docs/features/software-templates/authorizing-scaffolder-template-details/)
[RHDH policy reference](https://docs.redhat.com/en/documentation/red_hat_developer_hub/1.10/html/authorization_in_red_hat_developer_hub/permission-policies-reference_authorization-in-rhdh)

## Remaining mechanisms

| Mechanism | Disposition |
| --- | --- |
| `GoldenPathArguments` | Description and boolean validation removed. Template allowlist and object envelope guard provisioning power and credential overrides. Reserved System, entity names and same-System API references remain a temporary mission isolation boundary. Upload remains restricted pending platform-side safety controls for untrusted document handling. |
| `ContractFirstScope` | Reserved admission identity remains essential. Namespace and name conventions remain pending a trusted binding between the admitted System and native platform identities. A catalog annotation alone cannot authorize egress or a mutation. |
| `ContractFirstSandboxAccess` | Retains scoped Registry access and the existing native Maven path. Cross-System access needs independent read entitlement and isolated publication identity. Making an API readable must confer neither provider Git write nor permission to publish into its group. |
| `RuntimeRouteAccess` | Retained pending a tested native namespace or destination binding. The pinned OpenShell endpoint policy matches hosts, ports and process rules. CNI control-channel policy alone does not prove workload namespace authorization for brokered destinations. The current refresh requests 32 Routes and does not follow the cursor. Successful replacement removes obsolete hosts observed on that refresh. Discovery failure can leave earlier access. There is no atomic relationship between a Route target and an already-applied host rule. |
| `observer-gateway.py` | Retained while the lab grants cluster-wide view to authenticated identities. Native OpenShift MCP can forward caller credentials, but Kubernetes RBAC must first deny unrelated namespaces under those credentials. Migration needs explicit grants for consumers of the legacy binding, then removal and a negative-control matrix. |
| Developer Hub shared credentials | Retained as the staged baseline. Persona-specific Backstage identities, owner-scoped RBAC, and validated unattended renewal are prerequisites for removing them. |
| Same-System API consumption | Still restricted. An approved provider contract may be read without allowing provider mutation, publication or service invocation. The two-System fixture awaits platform authorization and live access. |
| Native delivery activation pattern | Kept for the staged Agent rollout. The chart already supports ordinary names when the native policy is enabled and the lab-specific pattern is absent. Extending the rollout requires signing, publisher and compatibility checks, including the explicit legacy-System exclusion. |
| Lab template and chart forks | Staged revisions remain recoverable. Focused description and compatibility commits are separated for upstream review. The chart, compatibility plugin and publication changes are still maintained in their existing branches. |
| Legacy OpenShell | The migrated gateway remains the validated path. Retirement requires confirming active session and storage ownership, then draining the legacy installation after preserving its rollback material. |
| CF-IDP-specific prompts | Removed repeated API sequencing and the forced provisioning pass. Mission scope, Architect responsibility and platform discovery guidance remain authored behavior. |

The same source evidence shows why the native replacement needs cooperation
from its owner. The OpenShift MCP server supports passthrough and token
exchange, while Kubernetes decides effective read authority. OpenShell can
use platform-specific controls on sandbox pods, while application destination
authority must still be enforced at the network boundary where its broker
connects.

[OpenShift MCP configuration](https://github.com/containers/kubernetes-mcp-server/blob/main/docs/configuration.md)
[OpenShell Kubernetes runtime](https://github.com/ai-openshell/openshell/blob/main/docs/how-it-works/sandboxes/runtimes.mdx)

## Validation boundaries

The independent Larch tests remain valid evidence for native transport and
contract conformance. They predate this follow-up and provide no autonomous
completion evidence. The templates now document version-controlled examples
in the primary OpenAPI contract and native secondary examples with a separate
owner. The Apicurio Maven shutdown exception resembles an upstream
Vert.x/class-realm teardown report. Existing successful retrieval and the
cold-cache timeout do not establish the same root cause.

The follow-up retains the component publication Lease and the immutable
Deployment selection. The shared `latest` write is still used during initial
bootstrap before a Deployment exists. Removing it needs a replacement
bootstrap contract and controlled tests of interrupted publication and Argo
reconciliation. Those tests, live two-team isolation, comparable inference
measurements, and a fresh Director-led mission were blocked by the expired
lab login. No production privilege or isolation boundary was widened.

[Apicurio shutdown report](https://github.com/Apicurio/apicurio-registry/issues/5629)
