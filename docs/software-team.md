# The software team

[CF-IDP example quickstart](contract-first-idp.md) · [Software-team setup](local-mcp-agent-identities.md)

The bundled Tack application models a software team whose roles work concurrently through a shared project, a private channel, and source repositories.

The Project Manager links a fresh assignment to its private Kaneo project and Mattermost channel by
recording the exact Tack mission ID in the project description and channel purpose. Teammates search
Kaneo for that ID and use the project slug to find the matching channel. During startup, an absent
match means setup is pending. The mission ID is a collaboration reference for this assignment.

## Roles and responsibilities

| Persona | Routine | Responsibility |
| --- | --- | --- |
| Noah | `software-team/director` | Maintains mission coverage and mission/product viability |
| Ethan | `software-team/product-owner` | Owns `epic` product outcomes through evidence-based acceptance |
| Owen | `software-team/project-manager` | Owns delivery flow, `story` topology, dependencies, WIP, and handoffs |
| Avery | `software-team/architect` | Owns platform provisioning, contract publication, repository architecture, and PR integration |
| Miles | `software-team/application-developer` | Owns assigned component `story` work and prioritized defect repairs |
| Quinn | `software-team/quality-engineer` | Owns test engineering, deployed behavioral evidence, defect recording, and retest closure |

## Delivery model

Start the Director with a product goal and a unique mission ID. Use a distinct project name to make a new experiment easy to identify.

Kaneo tasks carry exactly one classification label. Each task has its own attached label record.

- **`epic`** is an independently valuable product outcome with PO-authored Gherkin and evidence-based acceptance.
- **`story`** is PM-planned engineering work under an Epic. DEV or ARCH closes it after verified integration.
- **`test`** is QA-owned coverage and evidence under an Epic.
- **`defect`** starts as a planned, unassigned QA finding related to its originating Test. PO validates it, links it to its Epic, and records its priority and acceptance impact. PM routes repairs and QA closes proven fixes.

Engineering work normally moves from `planned` to `to-do`, `in-progress`, `in-review`, and `done`. Only `done` satisfies completed-work prerequisites. Archived work requires a recorded reason. A `subtask` relation points from an Epic to its child, and a `blocks` relation points from prerequisite to dependent. PM verifies direction and repairs incorrect relations before feeding executable queues.

PM creates the mission project with default columns and reconciles active roster access to the Mattermost channel. Kaneo workspace grants are provisioned once and inherited by mission projects. PM maintains `docs/project-basics.md` in the system repository with the project, channel, and SCM locators.

The Director starts PM, PO and Architect at kickoff. Before staffing QA or DEV, the Director checks the active Epic for acceptance scenarios and a testable journey decomposed into qualified Stories. The two roles can start separately.

- QA starts when the System repository is available. Early test authoring can proceed before a Component is deployed.
- DEV starts when the backlog has executable work in a matching scaffolded Component repository. An authored API PR alone leaves DEV deferred. PM can assign work to the configured account before the Developer joins.

The Director sets direction and recognizes specific contributions in the private mission channel. Only active roles cover unfinished work. Reactivate a completed owner through staffing if a responsibility remains uncovered, including an Epic awaiting PO acceptance. All five teammates stay available while the whole-mission PO is active.

## From a first release to a better product

State in the mission whether the team should deliver a bounded outcome or continue improving a product. Start with a small, useful journey. Keep a short ranked outlook on the current Epic in Kaneo. Develop the leading opportunity with a concrete user, workaround, failure case and a way to test the assumption. Retire weaker ideas as evidence changes. An idea does not put work in the delivery queue.

During delivery the PO tests the strongest assumption against real use, including behavior that meets the written criteria. The Director challenges the adoption case in the private mission channel. The PO records the decision or experiment in Kaneo. The exchange does not gate a release.

The PO may prepare one successor Epic before acceptance. Keep uncertain outcomes `planned` and move the strongest one to `to-do` once the expected improvement and acceptance examples are clear enough for PM to plan. After acceptance, reconsider that investment against the observed experience, protect existing journeys and activate the chosen Epic in the same project. Reuse its Stories. Leave accepted history intact.

For a bounded assignment or when further work needs new evidence, the PO records what would justify another investment and finishes. The team can then conclude its remaining responsibilities. This is a decision to stop active work. It does not schedule an automatic restart. A standalone acceptance assignment never starts another increment.

## Using delivery waits

The PO writes the user guide from a product walkthrough. A published contract or mock response alone cannot establish a usable task. For a handbook correction on an existing System, supply the verified steps to the PO's standalone `documentation` subroutine to open a guide PR. Give its exact repository, PR number and head to the Architect's standalone `integration` subroutine for review. That assignment ends after review and integration. Use the complete Architect routine for provisioning and publication.

Choose `secondary` to look for work independent of a blocked assignment. The team uses `wait` only to enter a Camel delay. The Director can wait directly after checking staffing, milestones and organizational blockers. Check the `*-capacity` decisions under Routines and compare them with actual sleep in Personas. A second check of an unchanged dependency, a duplicate comment or a new ticket without user value is not progress.

- PO compares alternatives in Kaneo. The first successful discovery leads to a viability assessment. Before release, label assumptions and ask the Director for a counterexample in the private channel. Record decisions on the affected Epic. Exercise useful slices as they arrive, update the outlook from actual use and document only observed behavior. Use `propose-epic` for a worthwhile outcome beyond current commitments.
- PM checks the next handoff, gaps in ownership and navigation. Leave unready work planned. The Director can challenge a specific gap between the mission and the emerging product without assigning work.
- QA can start a suite under `tests/` in a System with no generated tests or extend an existing suite. An open test PR prevents closure but still allows early behavioral checks. The first secondary turn with an open assessment attempts test selection if it has not run yet. After recording behavior, review the Test against its required evidence and integrated automation. A completed assessment can have a failing verdict. Keep Final verification separate.
- ARCH checks integration eligibility and the current head before a merge. Select publication for new API wiring or a missing contract version. After publication ARCH checks whether a provider or distinct caller still needs provisioning. Existing scaffolds can receive implementation work immediately. Each Component still requires verified pins for its provided and consumed APIs. The first contract can proceed directly to integration. Changes to an established API need independent Developer review.
- DEV classifies the assignment during selection. Editing and validation share a local checkout. Only packaging offers DEV the fork and PR creation tools. The sandbox still runs ordinary Git commands. Both engineers work in the same checkout across focused edits, verification and packaging. A validation interruption or failure prevents packaging. Recheck the live assignment before validation and submission. Preserve local work if ownership or scope changed. Reconcile merged work against the build and running image before closure.

Transitions use activity outcomes or decisions about the work. A successful tool invocation alone cannot establish a submission, a merge, a test verdict or acceptance.

Release lookup and browser instructions are available through the relevant tool profiles. A live URL can be recovered from OpenShift even when a teammate has not yet posted it. Use the reviewed specification and Registry version to understand API behavior.

PM plans independently testable user outcomes, revisiting Story boundaries and genuine prerequisites after design and user feedback. PO maintains the product vision and required milestone in Kaneo, records decisions and distinguishes future opportunities from required delivery. ARCH records actionable risks on the Epic for PM to decompose and tests design alternatives locally when a decision warrants it.

Maintain current documentation in the generated System via ordinary contributor PRs. PM owns `docs/project-basics.md`, `docs/index.md` and navigation, including `mkdocs.yml` and the System's `backstage.io/techdocs-ref: dir:.` annotation. PO owns `docs/product.md` and ARCH owns `docs/architecture.md`. Document what exists, including actual limitations. Keep plans, work state and evidence in Kaneo. Use Mattermost for coordination. TechDocs rendering requires the installation's reader, generator and publisher. Check the processed entity and rendered links separately.

With OpenShell enabled, provide capacity for five sandboxes. PM and PO require SCM identities with contributor or fork access. PO, DEV, ARCH and QA need browser dependencies and HTTPS reachability for the deployed application. The engineer assigned a UI change exercises the rendered slice during release reconciliation. PO independently tries a user journey, including recovery from an error, before the acceptance review.

For Systems with the Cucumber.js starter, QA extends the generated TypeScript suite and runs Playwright against the development Routes. The local demo only validates the test environment. Configure `SOFTWARE_TEAM_NODE_EXECUTABLE` with the absolute path reported by `node -p process.execPath` in the sandbox image if Playwright needs API access. This opt-in adds the Node binary to the existing HTTPS application host scope for software-team sandboxes. With the property unset the browser and curl retain their original access. Recheck the path on image changes. Keep sandbox browser installation outside the repository.

A failed Director leaves staffing and mission completion uncovered. A failed QA run blocks acceptance while required behavioral checks remain open. Inspect the run history and outstanding requests. To replace a failed persona the Director uses ordinary staffing, omitting `reactivateAfter`. Only a completed run can be reactivated by ID. A declined admission leaves the existing roster in place.

ARCH owns architecture, scaffolding and PR integration. Check availability using the exact catalog kind and proposed form value (`apiId` or `componentName`). Repository names include additional parts. A successful Git push or Registry publication cannot establish catalog ownership. Compare the registered API’s System and source repository with the draft before authoring.

A validated initial contract goes directly from authoring to review by ARCH. Compare the generated draft and proposed specification, check Spectral evidence for the exact head and verify the Epic’s journeys, constraints, examples and failures. Merge the contract first, then its System wiring, then verify publication. For changes to an established API, DEV records an independent verdict on the Epic for the exact repository, PR and head. A changed head requires fresh review. Native repository requirements apply in both cases.

DEV normally implements provider and client Stories. PM can give ARCH a short independent technical assignment when reviews and provisioning permit. After wiring a Component and before starting an assignment or design documentation, ARCH checks for pending reviews across known mission repositories. ARCH reviews implementation PRs even when a different engineer owns the Story and its closure. A review target goes straight to integration. An interrupted check leaves the coding assignment unclaimed.

After the post-wiring review check, ARCH accounts for each API authored in the System, including when a review intervened. Check for a Component listing the API in `providesApis` before adding clients. The published specification describes the contract. A Component listing it only in `consumesApis` still needs a service to call. Client development can proceed while the provider builds.

PO starts the first product-ready Epic in `in-progress`. PM can plan Stories for both this Epic and a qualified `to-do` successor. A Story starts `planned`. Once its outcome, acceptance examples, owning responsibility and prerequisites are clear, PM verifies the Epic link and moves it to `to-do`, initially unassigned. A repository still being provisioned or a busy engineer need not delay qualification.

Before assignment on the active Epic, PM verifies the dependencies and records the owning Component and source repository on the Story. Independent changes may share a repository. If a handoff leaves the target ambiguous, ask PM and ARCH to clarify it on the Story. Engineers claim their own assignments. Keep a current responsibility and a genuinely executable successor available for DEV when useful. Leave other qualified work visible and unassigned.

DEV and ARCH prioritize actionable Defects over Stories. An assigned engineer records the exact PR and moves a validated slice into `in-review` when its PR is open and ready. Architect integrates eligible PRs, including QA test code. The source host is authoritative for merge eligibility and requires no Kaneo status or chat acknowledgment. Work awaiting integration leaves room to code another slice. Concrete review feedback returns work to `in-progress`.

The assigned Developer or Architect owns Story closure. For a service, the engineer traces the merge through the build to the running image and checks the Story’s criteria against the deployed behavior. A pending rollout or inconclusive check leaves it in review with a specific next check. A failed build, reproduced mismatch or unimplemented criterion returns the Story to `in-progress`. If the next part belongs in a different Component, the same engineer can continue there after verifying its source and checking for overlapping work. Once the criteria pass, the engineer records the evidence and moves the Story to `done`. QA and the PO can flag contrary evidence. Pending assessments, Final verification and product acceptance do not hold a verified Story open.

The engineer returns a merged Defect to `in-progress` for retest. QA can also pick up an `in-review` Defect once the fix is verified merged. QA verifies the deployed revision, reproduces the original cases and closes the Defect only with passing evidence and any required regression PR integrated.

QA owns black-box tests exclusively under `tests/` in the System repository. Component tests stay with DEV. Start an Epic assessment with reusable fixtures and offline checks while implementation is pending. Split only when test needs differ. A useful browser probe in a private sandbox is a candidate for a repeatable System check even while a fix is pending. After deployment QA runs the applicable System checks. This is an agent activity. No additional deployment trigger is installed.

When the early assessment is done and unfinished Stories still block Final verification, planning leads to an exploration check. QA can also choose `explore` as a new journey becomes usable, such as a browser flow after an API assessment. QA selects an existing early Test or opens one for a distinct gap. A successful selection leads directly to release checks and leaves Final verification separate. Unchanged coverage needs no extra Test.

QA plans a **Final verification** Test for each Epic while implementation is underway. After planning, an open assessment leads to a check of the actual System assertions against the contract. A Test ticket alone cannot establish coverage. A ready Final proceeds to release verification. Turn a source concern into a test case. Before filing a Defect compare the deployed response and resulting state with the pinned contract. A rejected operation can be correct behavior. Record PASS or FAIL, file confirmed defects and repeat verification after repair. Execute Final verification after required Stories are done and deployed. A blocked check remains open. Only current passing evidence supports acceptance.

QA checks the release before testing, including when retesting a merged fix. During execution QA can recheck the named Pod, use the System checkout and comment on the selected Test. A tool-budget interruption allows one attempt to recover saved results. Only an uninterrupted result reported as successful or partial moves directly to Test review. Review checks the recorded evidence and integrated automation before changing status.

PO acceptance opens the product review. After an acceptance activity reports `SUCCEEDED` or `NOOP`, the PO judges closure from the recorded Epic, child states, acceptance comment, documentation and outstanding work. The decision depends on the quality of that evidence. The routine does not infer acceptance from tool calls.

QA retests use the same release check and execution profile as other System checks. A pending rollout or interrupted execution yields no retest verdict. Missing regression coverage returns to System test authoring.

Distinguish setup, endpoint behavior and user actions. A test can seed a fixture through an API. To verify the browser journey, operate the controls that the deployed page actually offers. A form constructed by the test can exercise a handler while hiding a missing user action. Record the exact test revision executed and integrate any local corrections before claiming the suite passes on that revision.

QA records behavioral results from a Test execution in the same activity. A Test with a required open code PR goes to `in-review`. Verified integration returns it to `in-progress` when execution remains. `done` requires integrated automation where applicable and actual behavioral evidence. Local runs against integrated source count for behavior they directly exercise. Record deployment-dependent checks separately. The PO checks the Epic’s outgoing subtask relations before accepting it. A merged Story still in review goes back to its assigned engineer for reconciliation. PO accepts only after the required Stories and Tests are done and the evidence demonstrates the Gherkin.

The platform establishes repository roles through its golden paths:

| Repository | Contents |
| --- | --- |
| System | System documentation, environment wiring and tests spanning components |
| API | The version-controlled OpenAPI contract and its publication workflow |
| Component | Provider implementation, component-level tests and the generated build configuration |

A provider Story or Defect targets the verified Component repository. The Developer checks the work item, checkout origin and integrated base before editing. If a pass is interrupted, the Developer inspects the existing checkout and PR to recover the current state. Component-level QA automation stays with the owning source and cross-component tests belong with the System. Use catalog relationships and generated references to locate each repository. See [the delivery sequence](contract-first-idp.md#follow-the-delivery).

## Feedback loops

- **PO ↔ QE:** PO defines acceptance intent and Defect acceptance impact; QE owns Test lifecycle, builds evidence, raises defects, and retests clarified or repaired behavior; PO accepts the Epic.
- **PO ↔ DIR:** evidence-backed viability or mission-interpretation questions flow to Director without transferring backlog ownership.
- **DEV ↔ QE:** QE exposes failed behavior/testability needs; DEV implements component fixes and useful test seams.
- **ARCH ↔ DEV** — DEV implements application behavior and reviews contract revisions. ARCH integrates PRs and resolves conflicts.
- **PM ↔ everyone:** PM maintains synchronization, dependencies, assignments, accepted Defect routing, and flow reconciliation.

## Tool ownership

- **Kaneo:** projects, label-classified tasks, relations, assignments, lifecycle, dependencies, priorities, blockers, and evidence comments.
- **GitHub or Gitea** repositories, branches, commits, pull requests, releases, and integration evidence.
- **Developer Hub:** catalog, TechDocs, and native golden paths.
- **OpenShift MCP:** read access to the provider Deployment, admitted Route, and build evidence allowed by the observer service.
- **OpenShell:** local repository contents, builds, tests, diffs, commits, conflict recovery, pushes, and HTTPS behavioral checks.
- **Mattermost:** the shared current-mission channel for ordinary questions, handoffs, blockers, decisions, and awareness; DMs are reserved for genuinely private exchanges.

The source host issue tracking, labels, milestones, and time tracking are intentionally excluded so Kaneo remains the delivery source of truth.

## Example tool profiles

| Profile | Scope |
| --- | --- |
| `workspace-readonly` | Read-only orientation across Kaneo, SCM, Mattermost and Developer Hub |
| `workspace-observation` | Read-only workspace and OpenShift observation for Architect and QA |
| `release-observation` | QA verifies the selected Test's deployment from the catalog, source and OpenShift. Final prerequisites stay in Test selection and execution. |
| `developer-hub-discovery` | Catalog and TechDocs discovery |
| `developer-hub-golden-paths` | Architect System and draft API submission, review evidence and publication checks |
| `developer-hub-provider` | Architect Component submission with the published contract version |
| `team-status` | Read a known private channel and the relevant tasks. Recover missing channel coordinates through onboarding or guidance. |
| `delivery-queue` | PM checks the project board and recent private handoffs when waiting on a dependency. The assignment activity verifies merge dependencies in source control. |
| `team-backlog` | Read the active Epic and linked Stories for staffing and coverage checks. |
| `integration-queue` | ARCH lists open PRs and checks assignments. The integration activity inspects and merges eligible PRs. |
| `developer-orientation` | Developer identifies assigned work, repository ownership and open contract reviews through read-only queries. |
| `developer-contract-review` | Developer checks a requested revision to an established API against its Epic and records a verdict for that head. Release checks stay in reconciliation. |
| `openshift-observation` | Read-only resource and pod observations |
| `workspace-coordination` | PM sets up or recovers the project and private channel |
| `team-onboarding` | PM checks newly admitted teammates against the channel, adds missing members and shares the project link |
| `product-experience` | PO verifies the release in OpenShift, uses the product in a sandbox and comments in Kaneo without changing status |
| `product-ownership` | PO acceptance and feedback with read-only access to linked PRs and files |
| `product-inbox` | PO checks planned QA Defects before secondary work and after product reviews. A newly filed Defect may still lack its Epic link. |
| `product-defect-triage` | PO classification, acceptance impact and routing. QA closes verified Defects. |
| `product-outlook` | PO discovery, viability and investment review can update the Epic text and comment without changing status, assignment or relations. |
| `product-epic-work`, `product-new-epic` | PO refinement and Epic creation |
| `delivery-planning` | PM Story creation, refinement and qualification for `to-do` |
| `delivery-management` | PM source and dependency checks, Story assignment and routing of validated `to-do` Defects |
| `quality-test-planning` | Kaneo only. Reuse the assessment and Final, then select the next check. |
| `quality-management` | QE `test` lifecycle, `defect` creation/retest evidence, and Epic evidence |
| `engineering-diagnosis` | DEV or ARCH checks the reported release, examines source and reproduces a failure before starting a repair. The engineer can inspect recent application errors only where the MCP server offers `pods_log` and the persona is authorized to read that Pod’s logs. Local reproduction remains available without log access. |
| `engineering-work` | DEV/ARCH execution updates for already-assigned `story` or `defect` work |
| `engineering-reconcile` | DEV or ARCH checks one of their own assignments and its PR, build, ready image and Route. A pending build leaves the ticket in review. |
| `engineering-live-check` | After reconciliation the assigned engineer checks the named Pod and exercises the release. |
| `engineering-handoff` | Engineers claim assignments and record results using the verified task ID. The shared `engineering-live-result` step judges the evidence and updates the assignment. |
| `source-control` | Read-only SCM source discovery and evidence |
| `component-checkout` | DEV local investigation, edits and validation in the sandbox with SCM reads |
| `source-control-write` | DEV publication of a validated Component commit and its PR |
| `quality-test-edit` | One local System test edit with sandbox and SCM reads. An exhausted edit can resume once. |
| `quality-test-verification` | Local review and binding checks. Dry runs execute no product assertions. |
| `quality-test-authoring` | System PR submission and Test handoff |
| `quality-test-execution` | QA sandbox, Pod checks in the build namespace, Test reads and evidence comments. Source review and Test status changes have separate activities. |
| `project-documentation` | PM, PO and ARCH contributions to System documentation and navigation |
| `architect-source-control-write` | ARCH source changes in verified repositories and conflict recovery |
| `integration` | ARCH review and merge under SCM permissions, with OpenShift resource reads to check client targets |
| `mission-channel` | Read or post a specific handoff in the verified private mission channel without repeating discovery. |
| `team-chat` | Mattermost conversation and notifications |

Profiles expose capabilities for each Act. The backing services enforce resource permissions, and Kaneo holds durable work ownership and lifecycle state. See [authority and verification](cf-idp-native-authority.md).

## Source

The [example package](../src/main/java/us/nusun/tack/example) contains the persona, routine, tool profile, and inference lane declarations. Define a different operating model using the [Tack authoring contract](authoring.md#the-authoring-contract).
