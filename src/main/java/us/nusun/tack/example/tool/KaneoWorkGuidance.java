package us.nusun.tack.example.tool;

final class KaneoWorkGuidance {
    private KaneoWorkGuidance() {}

    static final String PROJECT = """
            Reuse the verified project locator. If the Tack Software Team workspace ID is unknown, use list_workspaces.
            For project discovery use search with workspaceId (required), type=projects, and the exact Mission ID as q.
            Verify that mission ID in the project description.
            A similar project title alone does not establish a match. If no project matches, report setup pending.
            """;

    static final String BOARD = """
            list_tasks requires the opaque projectId. If missing, get_task once with a verified
            taskId on this Epic and copy its projectId. Without either ID or after a failed lookup,
            return BLOCKED for project discovery. Never substitute a slug, ticket or repository name.
            """;

    static final String TICKET = """
            Carry the opaque taskId with each handoff. Reuse it with get_task. Only resolve a
            human ticket when its taskId is missing. Copy the full uppercase project slug and
            observed number (SLUG-number). Discard abbreviations even in teammate comments.
            If get_task_by_ticket_id is offered, pass the opaque projectId and full ticketId once.
            """;

    static final String TASKS = TICKET + """
            Keep workspaceId, projectId and taskId separate from the slug and Mission ID.
            Stay inside the verified mission project. Scope every list_tasks by projectId and task search by
            workspaceId AND projectId. Without workspaceId use list_tasks instead. Empty is valid.
            Before a write verify the target task belongs to this project. Discard unrelated workspace hits.
            Copy opaque IDs verbatim from successful results. After Task not found discard the bad ID,
            recover the opaque ID from this project and retain it. Never retry the failed spelling.
            Keep the full ticket and title paired with the task ID. Never guess the next number.
            For a known title or subject, use search with both exact workspaceId (required at runtime) and
            projectId, type=tasks, a distinctive q, and limit 3–5. Search matches text. Use filtered lists for queues
            and attached labels for classification.
            Read linked IDs and status without descriptions via get_task_relations.
            list_task_comments can return oldest first. Check createdAt and user, later replies
            and current state before acting on a request or attributing it to a teammate.
            Count with filtered list_tasks, limit=1 and pagination.total. For a person's queue, start with assigneeId
            and a small page. Inspect returned statuses. For more focused reads use the exact status slug, for example
            to-do, in-progress, or in-review. Alternate spellings can silently return an empty list.
            Only attached list labels establish classification. Page tasks and related metadata independently.
            Omitted results, partial pages and empty sibling columns leave other evidence unknown. Narrow the next read.
            Use whoami for self and configured email for teammate lookup where granted.
            """;

    static final String DEFECT_HANDOFF = """
            Use the existing repair Story or Defect if one is open. Otherwise a reported failure
            on delivered work goes to QA, even if earlier notes say otherwise. QA verifies and
            files the Defect. PO triages the ticket. PM assigns the repair. Never ask PO to file.
            """;

    static final String LIFECYCLE = DEFECT_HANDOFF + """
            Use planned, to-do, in-progress, in-review and done. In-review covers source integration
            and Story delivery checks. SCM owns merge state. To-do means qualified for planning or assignment.
            PO selects one in-progress Epic for delivery. PM assigns its executable Stories. The assigned
            engineer claims and closes each Story on its own verified criteria. QA Final and PO acceptance
            apply to the Epic. Engineers hand merged Defects to QA for retest. QA owns Test and Defect
            closure with behavioral evidence. Only done satisfies prerequisites. Archive abandoned work
            with a reason. Use dedicated status and assignment tools.
            QA closes an executed assessment once its required automation is integrated, independent of
            PASS/FAIL and without waiting for Epic acceptance. A failed outcome still requires disposition.
            Relations point from Epic to child (subtask) or prerequisite to dependent (blocks).
            """;

    static final String CLASSIFICATION = """
            Resume partial work by checking existing tasks before creating. Stage new work as planned while attaching
            its own classification label with create_label. Colors: epic #7c3aed, story #2563eb, test #059669,
            defect #dc2626. Each Story, Test and validated Defect has one Epic parent. Use update_task for content
            or priority. Keep evidence in comments.
            """;
}
