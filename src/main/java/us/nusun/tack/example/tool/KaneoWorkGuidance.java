package us.nusun.tack.example.tool;

final class KaneoWorkGuidance {
    private KaneoWorkGuidance() {}

    static final String PROJECT = """
            Keep verified locators in thought. Refresh only what the act needs. Match the mission anchor in Tack Software Team.
            Recover missing or rejected scope via list_workspaces or list_projects.
            """;

    static final String TASKS = """
            Known taskId: get_task. Known number: get_task_by_ticket_id with exact projectId and slug-based ticket
            (BLUEBIRD-14 for bluebird). Use these tickets in new artifacts.
            Search titles or subjects with search (type=tasks, workspaceId, projectId, distinctive q, small limit).
            Read linked IDs and status without descriptions via get_task_relations.
            Count with filtered list_tasks, limit=1 and pagination.total. For queues filter by assigneeId, status
            and priority as needed. Stop after enough candidates from small pages.
            Only attached list labels establish classification. Page tasks and related metadata independently.
            Omitted results, partial pages and empty sibling columns leave other evidence unknown. Narrow the next read.
            Use whoami for self and configured email for teammate lookup where granted.
            """;

    static final String LIFECYCLE = """
            Use planned, to-do, in-progress, in-review and done. In-review is for Stories, Tests and Defects
            awaiting source integration and does not occupy active coding capacity. Gitea is authoritative for
            PR state and merge eligibility. Epic acceptance remains with PO. Only done satisfies completed-work
            prerequisites. Archive abandoned work with a reason. Use dedicated status and assignment tools.
            Relations point from Epic to child (subtask) or prerequisite to dependent (blocks).
            """;

    static final String CLASSIFICATION = """
            Resume partial work by checking existing tasks before creating. Stage new work as planned while attaching
            its own classification label with create_label. Colors: epic #7c3aed, story #2563eb, test #059669,
            defect #dc2626. Each Story, Test and validated Defect has one Epic parent. Use update_task for content
            or priority. Keep evidence in comments.
            """;
}
