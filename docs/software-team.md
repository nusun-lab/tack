# The software team

[Back to getting started](../README.md)

The bundled example is a concrete Tack application, not part of the generic framework contract. It models a software team whose roles work concurrently through a shared project, conversation, and source repositories. [Run the example](../README.md#get-started) or [provision its services and identities](local-mcp-agent-identities.md).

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
| Avery | `software-team/architect` | Owns repository architecture, integration, conflicts, and architecture-heavy engineering |
| Miles | `software-team/application-developer` | Owns assigned component `story` work and prioritized defect repairs |
| Quinn | `software-team/quality-engineer` | Owns test engineering, system behavior evidence, defect recording, and retest closure |

## Delivery model

Give every mission a unique lowercase anchor word in the goal. The team uses it to locate and name the mission's project, channel, and repositories. Use a new anchor for a new experiment rather than reusing unrelated resources.

Kaneo tasks carry exactly one classification label. Each task has its own attached label record.

- **`epic`** is an independently valuable product outcome with PO-authored Gherkin and evidence-based acceptance.
- **`story`** is PM-planned engineering work under an Epic. DEV or ARCH closes it after verified integration.
- **`test`** is QA-owned coverage and evidence under an Epic.
- **`defect`** starts as a planned, unassigned QA finding related to its originating Test. PO validates it, links it to its Epic, and records its priority and acceptance impact. PM routes repairs and QA closes proven fixes.

Engineering work normally moves from `planned` to `to-do`, `in-progress`, `in-review`, and `done`. Only `done` satisfies completed-work prerequisites. Archived work requires a recorded reason. A `subtask` relation points from an Epic to its child, and a `blocks` relation points from prerequisite to dependent. PM verifies direction and repairs incorrect relations before feeding executable queues.

PM creates the mission project with default columns and reconciles active roster access to the Mattermost channel. Kaneo workspace grants are provisioned once and inherited by mission projects. PM maintains `docs/project-basics.md` in the system repository with the project, channel, and Gitea locators.

The Director keeps PM active, adds PO and ARCH after the project and channel are usable, and adds DEV and QA after the system/component repository map is established and a PO-owned Epic is `to-do` or `in-progress`. PO prepares the first product-ready Epic while ARCH publishes the smallest locally buildable repository baseline.

PM plans Story coverage and dependencies for ready and active Epics, including dedicated investigations for unresolved technical questions. PM can assign and promote the first executable Story under a `to-do` Epic once its repository, classification, parent, and dependencies are verified. The assigned engineer can claim it immediately. PO activates the Epic when that Story is ready or underway and downstream capacity supports delivery. PO normally keeps 2–3 active Epics with a deeper ready backlog. PM separately replenishes roughly 2–3 executable queued Stories for each engineer where the work supports it.

DEV and ARCH prioritize actionable Defects over Stories. An assigned engineer records the exact PR and moves a validated slice into `in-review` when its PR is open and ready. Architect integrates eligible PRs, including QA test code. Gitea is authoritative for merge eligibility and requires no Kaneo status or chat acknowledgment. Work awaiting integration leaves room to code another slice. Concrete review feedback returns work to `in-progress`. After verified merge and validation, the assigned engineer completes a Story. A merged Defect returns to `in-progress` for QA retest, and QA closes it after passing evidence.

QA maintains a separate executable Test queue and can author automation as soon as an Epic is product-ready. A Test with a required open code PR goes to `in-review`. Verified integration returns it to `in-progress` when execution remains. `done` requires integrated automation where applicable and actual behavioral evidence. Local runs against integrated source count for behavior they directly exercise. Record deployment-dependent checks separately. PO accepts an Epic only after its required work and Gherkin evidence are complete.

The repository model is deliberately simple:

```text
system-repo/
├── README.md
├── gitops/
├── docs/
└── tests/
    └── system/

component-repo(s)/
└── independently deployable application components
    ├── <anchor>-service   # runtime service, including API implementations
    └── <anchor>-api       # reserved for API specification/contract repositories
```

The system repository is the canonical home for system GitOps, documentation, architecture decisions, and cross-component behavior tests. The example expects mission Git repositories under the `agent-workspace` organization.

## Feedback loops

- **PO ↔ QE:** PO defines acceptance intent and Defect acceptance impact; QE owns Test lifecycle, builds evidence, raises defects, and retests clarified or repaired behavior; PO accepts the Epic.
- **PO ↔ DIR:** evidence-backed viability or mission-interpretation questions flow to Director without transferring backlog ownership.
- **DEV ↔ QE:** QE exposes failed behavior/testability needs; DEV implements component fixes and useful test seams.
- **ARCH ↔ DEV:** Architect integrates component work, resolves conflicts, and handles cross-cutting/system implementation.
- **PM ↔ everyone:** PM maintains synchronization, dependencies, assignments, accepted Defect routing, and flow reconciliation.

## Tool ownership

- **Kaneo:** projects, label-classified tasks, relations, assignments, lifecycle, dependencies, priorities, blockers, and evidence comments.
- **Gitea:** repositories, branches, commits, pull requests, releases, and integration evidence.
- **OpenShell:** local repository contents, builds, tests, diffs, commits, conflict recovery, and pushes.
- **Mattermost:** the shared current-mission channel for ordinary questions, handoffs, blockers, decisions, and awareness; DMs are reserved for genuinely private exchanges.

Gitea issue tracking, labels, milestones, and time tracking are intentionally excluded so Kaneo remains the delivery source of truth.

## Example tool profiles

| Profile | Scope |
| --- | --- |
| `workspace-readonly` | Read-only orientation across Kaneo, Gitea, and Mattermost |
| `workspace-coordination` | PM-only project/channel bootstrap and access alignment |
| `product-ownership` | PO Epic lifecycle/acceptance plus validation and prioritization of `defect` findings |
| `delivery-management` | PM Story planning, dependency/assignment flow, and routing of validated `to-do` Defects |
| `quality-management` | QE `test` lifecycle, `defect` creation/retest evidence, and Epic evidence |
| `engineering-work` | DEV/ARCH execution updates for already-assigned `story` or `defect` work |
| `source-control` | Read-only Gitea source discovery and evidence |
| `source-control-write` | DEV source writes in Architect-established component repositories |
| `quality-source-control-write` | QA source writes in the Architect-established system repository |
| `project-documentation` | PM documentation writes to `docs/project-basics.md` in the system repository |
| `architect-source-control-write` | ARCH source writes plus repository provisioning/conflict recovery |
| `integration` | ARCH final pull-request integration authority |
| `team-chat` | Mattermost conversation and notifications |

Routine authors should choose the narrowest profile that supports one coherent act. Ownership rules belong in tool surfaces and durable work semantics, not repeated ad hoc prompt conventions.

## Source

The [example package](../src/main/java/us/nusun/tack/example) contains the persona, routine, tool profile, and inference lane declarations. The workflow belongs to this application; you can use a different operating model in your own [Tack application](authoring.md).
