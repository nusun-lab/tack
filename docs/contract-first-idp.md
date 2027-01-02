# Run the CF-IDP software-team example

[Software-team setup](local-mcp-agent-identities.md) · [Roles and workflow](software-team.md) · [Authority and verification](cf-idp-native-authority.md)

This application uses Tack to coordinate a Director-led software team on a Contract-First Internal Developer Platform. Configure Developer Hub, GitHub or Gitea, Kaneo, Mattermost, OpenShift observation, and OpenShell before submitting a mission. For a small exercise without these services, use the [Tack authoring tutorial](authoring.md#write-your-first-routine).

See [qualification evidence and limits](cf-idp-qualification.md) for the tested source and workload revisions.

## Check the installation

Use the [CF-IDP workshop bootstrap](https://github.com/contract-first-idp/platform-components/tree/v1.1.0)
and the templates and charts it pins. Verify the Domain, Argo CD synchronization, Developer Hub
catalog and a working default scaffold before involving agents. The v1.1.0 workshop uses templates
v1.0.0 and charts v1.0.3. The proposed 1.1.0 template and chart releases retain GitHub defaults. Adopt them
through the platform's dependency pins after release. A Gitea installation also needs
[the packaged modules and organization coverage](https://github.com/davgordo/backstage-gitea/blob/bf643716fe7e905e87ef54b37b8c7e661ff33e61/rhdh-packaging/README.md).

The separate [team services](local-mcp-agent-identities.md) include
the source MCP endpoint, six identities, work tracking, chat, observation and sandbox access.
Choose the GitHub example settings for stock CF-IDP. Configure only one Tack instance and one gateway.
For development restart delivery, verify the CLI Task can pull its image. Check the ready Pod imageID
against the successful build. No System image-selection commit is needed.

A Component may consume a published API without providing one. Set `implementsApi` to false,
omit the top-level `apiRef` and `providedApiVersion` and list the dependency in `consumedApis`.
For a service that both exposes and calls APIs, keep its own contract separate from those dependencies.
Verify the provider Service name and port before testing across Components.

Verify the sandbox can run Java 21 and Maven, reach the approved registry and ruleset, and access
the application Route with TLS verification. Require a workspace write token when exposing Tack.
Confirm the application can read the selected Domain and the Architect can submit golden paths.
Use a distinct, short System and Component name, as the generated webhook DNS label is limited to
63 characters. Do not start a second mission while the first still owns the workspace.

For the Architect, verify that Developer Hub exposes
`scaffolder-mcp-extras.get-scaffolder-task-logs` and permits the identity to read events for its
submitted task ID. Check a known task through that identity before a mission. A submission
receipt alone says nothing about the final publish step.

For multiple services, check the provided and consumed APIs independently. Each pin belongs to
one Registry group and artifact. Resolve the actual provider Service and port. In an isolated
environment, verify the client can resolve cluster DNS and reach that specific provider.
A catalog relationship alone grants no network access. Scope any required connectivity through
the site's normal deployment configuration.

For a browser goal, verify the QA sandbox can install the [browser dependencies](../src/main/java/us/nusun/tack/example/routine/QualityEngineerRoutine.java),
launch Chromium with the sandbox proxy and access the HTTPS application using trusted certificates.
Exercise real controls and inspect the visible state and network results after each action.
Some headless Chromium builds lack the OpenShell proxy CA. Prefer a trusted browser profile.
If Chromium alone rejects that CA, the example allows a session-only certificate exception
for its locally derived public key after curl verifies the Route. This relaxes Chromium checks
for chains containing that key. Keep the session on the application and disclose the exception.
Independently verify the journey with a normally trusted browser outside the sandbox.

## Start Tack

For a local Tack process that points at your configured services, copy the [example environment file](local-agent-identities.env.example) to `.env` and fill in the values. Run from the repository root with Kafka and your model endpoint available.

```bash
cp docs/local-agent-identities.env.example .env
# Fill in .env before starting Tack.
set -a
source .env
set +a
./mvnw quarkus:dev
```

For a deployed Tack instance, use its authenticated HTTPS endpoint. Supply the deployment's workspace write token to write to it.

## Submit a Director-only mission

Write a product goal describing the behavior and the evidence required for acceptance. Choose a distinct project name for a fresh run. The Project Manager correlates collaboration resources with the exact mission ID. The Architect selects meaningful catalog names in the configured Domain using the golden path inputs.

```json
{
  "goal": "Deliver a service for library staff to register a book cart by inventory code and look it up. Demonstrate on the deployed service that duplicate codes are rejected and unknown codes return not found.",
  "agentRuns": [
    {
      "personaId": "software-team/noah",
      "routineId": "software-team/director"
    }
  ]
}
```

Save the body as `mission.json` and submit it from Bash. Pick a new `requestId` for each new mission, or omit the header to have Tack generate the ID.

```bash
write_auth=()
if [[ -n ${TACK_WORKSPACE_WRITE_TOKEN:-} ]]; then
    write_auth=(-H "Authorization: Bearer ${TACK_WORKSPACE_WRITE_TOKEN}")
fi
curl --fail-with-body -i http://localhost:8080/missions \
  -H 'Content-Type: application/json' \
  -H 'requestId: book-cart-pilot-001' \
  "${write_auth[@]}" \
  --data-binary @mission.json
```

HTTP 202 means the initial Director run was accepted. Staffing and delivery continue asynchronously. Follow the [workspace dashboard](http://localhost:8080/workspace.html) and the project's external records. For request and reset behavior, see the [workspace API](configuration.md#workspace-api).

## Follow the delivery

1. **Staff and coordinate.** The Director staffs unmet responsibilities from the roster. The Project Manager establishes a Kaneo project and private Mattermost channel and grants access as roles start. Product definition and architecture preparation can proceed in parallel.
2. **Establish the System.** The Architect gets the exact System golden path inputs from Developer Hub, submits in the configured Domain, and reviews the generated activation PR in its owning repository. Keep the native entity, repository and PR references.
3. **Author and publish the contract.** Use the OpenAPI Specification golden path and its API repository. For Git-based authoring, leave the optional upload empty when the selected template offers it. Validate the contract with the platform's published rules, integrate through the protected source branch and the required generated wiring PR, and verify the exact published Apicurio version. Use a draft, then open an API PR and validate the exact head with the same Spectral rules as the pipeline. The Developer checks the diff against the Epic and records the PR, full head SHA, findings and decision on the Epic. The Architect verifies approval of that revision and any native repository requirements, merges the API PR, then merges the System wiring that triggers initial publication. Keep malformed requests in negative tests. OpenAPI request examples must satisfy their schemas. Verify the clone TaskRun `COMMIT` against the artifact version and content in Apicurio. Record validation and Microcks import results.
4. **Scaffold and implement the provider.** Run the Component golden path with the published contract coordinates. Verify generated wiring and the actual provider repository before handing off implementation. For Quarkus Camel, preserve the generated Maven retrieval and REST binding. The starter mocks unimplemented operations. Add routes for the exact published `direct:<operationId>` endpoints in the generated Component. Author application code and its tests in the provider repository. Keep the OpenAPI contract in its API repository.
5. **Integrate, deploy, and verify.** Review source changes on the selected source host and let the configured platform build and deployment workflows run. Observe the exact Deployment, image and admitted HTTPS Route through OpenShift MCP. QA verifies the running Pod digest against the build, then tests the Route from OpenShell with TLS verification. Register a unique code, retrieve it, reject a duplicate without changing the record and check an unknown code. Compare response media types with the contract and try an extra field when the request schema disallows additional properties. Reject sample data and 501 responses as acceptance evidence. Record the source or pipeline revision, observed endpoint, input, expected and actual behavior, and result.
6. **Accept the outcome.** The Product Owner accepts the required Epics in Kaneo based on current QA evidence. The Director checks the accepted outcomes and remaining blockers before completing its run.

For repeatable qualification, keep one deployment and freeze the candidate across two distinct products. For each, request a single Epic, one generated provider, automated tests and independent QA on the development Route. Save API review and merge times, registry version, provider creation time, build source, running digest, HTTPS observations and the acceptance decision. Treat operator intervention or an unresolved blocker as an unsuccessful rehearsal. Retire the mission and verify an empty workspace before the next one.

A scaffolder receipt, green pipeline, HTTP health check, or merged source PR establishes only its own milestone. To demonstrate end-to-end delivery, retain the contract version, source and deployment revisions, executed Test evidence, and the Product Owner's acceptance record.

## Check response media types with Camel JSON binding

A handler can set the correct response header and still send `application/json` over HTTP.
When the pinned operation specifies another JSON media type, assert the actual HTTP
`Content-Type` in a Quarkus test. If the JSON data format overwrites it, configure the
generated provider's REST binding to preserve the explicit header.

```java
restConfiguration().bindingMode(RestBindingMode.json)
    .dataFormatProperty("contentTypeHeader", "false")
    .bindingPackageScan("your.provider.package");
```

Keep the generated package name and OpenAPI binding. Set `Exchange.CONTENT_TYPE` in the
operation handler to the type for that response status. For example, a contract might
declare `application/hal+json` for a successful read and `application/problem+json` for
errors. Return a structured value for Camel to serialize once. Test both success and
error bodies, then repeat the assertions at the deployed Route. This is an application
setting. Leave the template and its mock defaults intact.

## Reconcile a partial scaffold

Read the terminal event, failed step and original inputs before trying another submission.
For a publish timeout followed by a repository conflict, inspect the original repository,
branches, commits, hooks, catalog registration, Domain activation and System wiring. Check for
pending tasks and PRs as well as merged changes.

- If publication succeeded, reconcile the remaining native steps against that exact revision.
  Escalate incomplete wiring or ambiguous ownership to the platform operator.
- If only an unused empty repository remains, preserve it and its failure evidence. Resolve the
  transport issue. Use a fresh unused name for the same responsibility if the product allows it.
  When a fixed name is required, have the operator verify ownership and retire or rename the
  empty repository before retrying the native golden path.
- Verify the new default branch and generated files, registration, hooks and generated PRs.
  For an API, review the authored contract before merging the wiring and compare the published
  Registry bytes with the merged specification. For a Component, check its own API and each
  consumed version in the generated build, then verify the initial build and mock on its Route.

## Recover interrupted work

If admission or execution fails, retain the workspace view, failing stage, and native references. Reconcile the current state in Kaneo, Mattermost, the source host, Developer Hub, Tekton, Apicurio, and the deployed runtime before attempting the next action. A process restart loses active workflow state. A new Director submission can be given an explicit recovery goal pointing to existing records. To reuse an existing persona sandbox, preserve its mission ID and verify the gateway and workspace volume before submitting against a fresh Tack process. Use [sandbox recovery](openshell-sandboxes.md#lifecycle-and-reset) for stopped environments.
