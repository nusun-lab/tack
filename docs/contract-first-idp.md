# Run the CF-IDP software-team example

[Software-team setup](local-mcp-agent-identities.md) · [Roles and workflow](software-team.md) · [Authority and verification](cf-idp-native-authority.md)

This application uses Tack to coordinate a Director-led software team on a Contract-First Internal Developer Platform. Configure Developer Hub, Gitea, Kaneo, Mattermost, OpenShift observation, and OpenShell before submitting a mission. For a small exercise without these services, use the [Tack authoring tutorial](authoring.md#write-your-first-routine).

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

For a deployed Tack instance, use its HTTP endpoint or an authorized local port-forward. Supply the deployment's workspace write token to write to it.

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
3. **Author and publish the contract.** Use the OpenAPI Specification golden path and its API repository. For Git-based authoring, leave the optional upload empty when the selected template offers it. Validate the contract with the platform's published rules, integrate through the protected source branch and the required generated wiring PR, and verify the exact published Apicurio version. Match Tekton evidence to the relevant source SHA.
4. **Scaffold and implement the provider.** Run the Component golden path with the published contract coordinates. Verify generated wiring and the actual provider repository before handing off implementation. For the lab's Quarkus JVM path, use the generated Maven lifecycle and Camel operation routes. Author application code and its tests in the provider repository. Keep the OpenAPI contract in its API repository.
5. **Integrate, deploy, and verify.** Review source changes in native Gitea and let the configured platform build and deployment workflows run. Observe the exact Deployment, image and admitted HTTPS Route through OpenShift MCP. QA runs product behavior on that endpoint from OpenShell with certificate verification enabled. Record the source or pipeline revision, observed endpoint, input, expected and actual behavior, and result.
6. **Accept the outcome.** The Product Owner accepts the required Epics in Kaneo based on current QA evidence. The Director checks the accepted outcomes and remaining blockers before completing its run.

A scaffolder receipt, green pipeline, HTTP health check, or merged source PR establishes only its own milestone. To demonstrate end-to-end delivery, retain the contract version, source and deployment revisions, executed Test evidence, and the Product Owner's acceptance record.

## Recover interrupted work

If admission or execution fails, retain the workspace view, failing stage, and native references. Reconcile the current state in Kaneo, Mattermost, Gitea, Developer Hub, Tekton, Apicurio, and the deployed runtime before attempting the next action. A process restart loses active workflow state. A new Director submission can be given an explicit recovery goal pointing to existing records. To reuse an existing persona sandbox, preserve its mission ID and verify the gateway and workspace volume before submitting against a fresh Tack process. Use [sandbox recovery](openshell-sandboxes.md#lifecycle-and-reset) for stopped environments.
