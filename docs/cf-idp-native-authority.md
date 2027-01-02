# CF-IDP authority and verification

[CF-IDP example quickstart](contract-first-idp.md) · [Software-team setup](local-mcp-agent-identities.md)

The example routes use the native services through persona credentials. The mission ID correlates Tack runs and collaboration records. The platform's configured Domain, native permissions, and service policies determine which resources the personas can use.

| Operation | Owning system | Evidence to retain |
| --- | --- | --- |
| Catalog reads and golden path submission | Developer Hub catalog, Scaffolder permissions, and the selected template | Exact template name and inputs, submission receipt, and output entity or PR references |
| Repository edits, forks, pull requests, and integration | SCM repository permissions and branch protection | Base and head repositories, PR number or URL, checks and protected-branch merge SHA |
| Contract validation and publication | The API repository, its configured Tekton checks, and Apicurio | Protected source SHA, validation PipelineRun, and exact published group, artifact, and version |
| Build and deployment | The platform's Tekton and GitOps configuration | PipelineRun for the relevant provider revision, deployed image digest, and Deployment readiness |
| Runtime observation and behavioral QA | OpenShift observation permissions, OpenShell egress policy, and the application endpoint | Observed Deployment and admitted Route, actual HTTPS test output, and the revision under test |
| Delivery and product acceptance | Kaneo task records and the Product Owner's decision | Related Test results, unresolved Defects, Epic lifecycle and acceptance |

## Example profile boundaries

- `developer-hub-discovery` exposes catalog queries and TechDocs reads. `developer-hub-golden-paths` permits System and draft API submissions. `developer-hub-provider` permits the Component template with implementsApi enabled and a full Git SHA. Both reject malformed request objects and caller-provided `secrets`. The argument check verifies the SHA format only. Verify actual publication through the build and Apicurio before submission. Developer Hub and its configured templates own input validation and permissions. Check the task and its outputs using the appropriate native identity before repeating an uncertain submission.
- SCM operations run under the persona's identity. When a protected base needs contributor delivery, use the native fork and PR workflow where permitted. The Architect reviews and integrates eligible PRs under the configured branch policy. Resolve a stale head through the existing contribution branch and rerun checks. Merge receipts, native review comments and repository metadata remain in SCM. The Architect may review and merge an initial contract from the generated draft. For later changes to an established API the Developer also records a verdict for the exact PR head on the Epic. A required native approval still needs an authorized reviewer with an SCM review interface.
- The OpenShift profile exposes resource and pod reads. Configure namespace and resource access on the observation endpoint and verify effective permissions there. The example resolves the actual build namespace and Route from platform evidence. It does not grant read access or derive resource authorization from an identifier in a mission request.
- The example's [`SoftwareTeamSandboxAccess`](../src/main/java/us/nusun/tack/example/tool/SoftwareTeamSandboxAccess.java) supplies deployment-configured egress rules. It permits `curl` to the configured application destination on port 443, a read-only rule for the configured HTTPS ruleset path, and Java `GET` requests to contract version content on the configured registry Service address and port. The registry path matches groups and artifacts by wildcard. Configure native registry permissions for finer-grained access. Route discovery does not install or replace per-mission network rules.

## Validate an installation

Use [the example setup](local-mcp-agent-identities.md) to configure endpoints and persona credentials. Review the effective Developer Hub permissions and task visibility for the identities you use. Verify SCM branch protection with the contributor and integrator roles. Check allowed and unrelated namespace reads through the observation endpoint. Confirm the sandbox can fetch the configured contract version and reach the approved HTTPS destination. Use the deployed template and chart sources as the reference for environment names, generated wiring, and delivery policy.

Keep controlled platform tests separate from evidence produced by a team mission. During a Director-led run, follow native artifacts across the entire delivery and retain the acceptance trace from Kaneo.
