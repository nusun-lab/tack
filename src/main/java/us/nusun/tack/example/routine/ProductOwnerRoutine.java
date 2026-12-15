package us.nusun.tack.example.routine;

import jakarta.enterprise.context.ApplicationScoped;
import org.apache.camel.builder.RouteBuilder;
import us.nusun.tack.example.tool.ProductOwnershipToolProfile;
import us.nusun.tack.example.tool.TeamChatToolProfile;
import us.nusun.tack.example.tool.WorkspaceReadonlyToolProfile;
import us.nusun.tack.framework.routine.RoutineProvider;
import us.nusun.tack.framework.inference.LlmPassType;
import us.nusun.tack.framework.routine.RoutineDefinition;
import us.nusun.tack.framework.routine.TackHeaders;
import us.nusun.tack.framework.run.AgentRunStore;

import java.util.List;


@ApplicationScoped
public class ProductOwnerRoutine extends RouteBuilder implements RoutineProvider {
    public static final String ID = "software-team/product-owner";

    static boolean activeForMission(AgentRunStore runs, String missionId) {
        return runs.runsByMission(missionId).stream().anyMatch(run ->
                ID.equals(run.routineId()) && run.subroutineId() == null
                        && AgentRunStore.isActiveStatus(run.status()));
    }

    @Override
    public List<RoutineDefinition> routines() {
        return List.of(routine());
    }

    public RoutineDefinition routine() {
        return RoutineDefinition.builder(ID)
                .name("Product Owner")
                .main("Own epic product outcomes from definition through evidence-based acceptance.",
                        "direct:example-software-team-product-owner")
                .subroutine("epic-definition", "Define and prioritize product Epics.", "direct:po-focus-refine-epic")
                .subroutine("epic-acceptance", "Accept an Epic using current completion evidence.",
                        "direct:po-focus-acceptance")
                .subroutine("defect-triage", "Validate QA defects and decide product priority.",
                        "direct:po-defect-triage")
                .defaultLane("high-pass")
                .withLaneBinding(LlmPassType.SYNTHESIS, "low-pass")
                .withLaneBinding(LlmPassType.CONSOLIDATION, "low-pass")
                .build();
    }

    @Override
    public void configure() {
        from("direct:example-software-team-product-owner")
                .routeId("example-software-team-product-owner")
                .setHeader(TackHeaders.THOUGHT_PURPOSE, constant("""
                        Mission value, exact Kaneo workspace/project IDs and slug, authenticated PO ID, prioritized Epic
                        locators, acceptance intent, QA evidence, open Defects, and viability findings. Keep unanswered
                        product questions with their source, affected Epic and conflicting requirements until decided there.
                        """))
                .to("tack:thought-enter?name=po-root&maxTokens=450")
                .to("direct:po-focus-project-setup")
                .setProperty("decision.product-owner-mission-complete.result", constant("no"))
                .loopDoWhile(exchangeProperty("decision.product-owner-mission-complete.result").isNotEqualTo("yes"))
                    .setHeader(TackHeaders.PROMPT, constant("""
                            Choose exactly one highest-value Product Owner focus.
                            - defect-triage: a QA-created planned defect needs product validation, Epic association,
                              priority, or rejection with clarified test intent.
                            - acceptance: one in-progress Epic has all required Story and Test children done and
                              evidence for a product decision. Wait for the assignee to reconcile in-review work.
                            - refine-epic: a verified Kaneo Epic ticket needs ownership, clarified Gherkin, priority or a
                              lifecycle change. Choose this to attach a missing epic label to a partially filed Epic.
                              Move product-ready planned Epics to to-do. Activate a to-do Epic when its first Story is
                              assigned and to-do, in-progress, in-review or done. A single Epic with a working
                              team has capacity. Missing QA results gate acceptance only.
                            - create-epic: the verified project has a required outcome without a Kaneo Epic.
                            - project-setup: the latest scoped check found the mission project missing. Retry after a short
                              delay and create the Epic in that same activity when the project becomes available.
                            - qa-feedback: QA, DEV or ARCH raised an unresolved product question, or accepted scope,
                              shipped behavior and test intent disagree. A chat answer alone does not settle a product conflict.
                            - viability: evidence suggests product scope/value or mission interpretation needs Director input.
                            - coordination: a fresh product question needs a concise response, or a recorded product
                              decision needs a handoff that will help a named teammate act sooner.
                            - refresh: current evidence leaves a specific product decision open and a targeted read can settle it.
                            - complete: all required mission outcomes are represented by epic tasks, every
                              required Epic is accepted and done, and no unresolved product judgment, acceptance-blocking
                              defect, or viability question remains.
                            - wait: the mission is not complete and none of the other focuses is useful now.
                            Resolve a concrete product conflict before accepting the affected Epic, creating scope or waiting.
                            Own the Epic lifecycle. A chat announcement or request that someone else close an Epic leaves it open.
                            Group acceptance cases for the same deliverable. Wait when product-ready Epics have reached
                            to-do or later and the only remaining gaps are delivery or QA evidence.
                            """))
                    .to("tack:decide?id=po-focus&lane=low-pass&choices=defect-triage,acceptance,refine-epic,create-epic,"
                            + "project-setup,qa-feedback,viability,coordination,refresh,complete,wait")
                    .filter(exchangeProperty("decision.po-focus.result").in("acceptance", "refine-epic", "create-epic", "qa-feedback", "coordination"))
                        .setHeader(TackHeaders.DECISION, body())
                    .end()
                    .toD("direct:po-focus-${exchangeProperty.decision.po-focus.result}")
                .end()
                .end()
                .to("tack:thought-exit?name=po-root");

        from("direct:po-focus-refresh")
                .routeId("po-orientation")
                .setHeader(TackHeaders.PROMPT, simple("""
                        Reuse the verified Kaneo project from thought or the PM’s kickoff. If unknown, search once for
                        the current Mission ID. When no project matches, work out acceptance criteria from the mission
                        and report setup pending. When the project is confirmed, inspect its Epic coverage with a small
                        scoped query. An empty project is actionable, even while the collaboration channel is pending.
                        Report exact Epic tickets, statuses, coverage gaps, and actionable promotions. For a deployed
                        Epic, read the linked Test results and QA evidence, including recorded execution output and the
                        deployed revision. Check for unresolved defects and required review work. When a product decision
                        is needed, read its thread and affected Epic. Return any missing evidence.
                        """))
                .to("tack:act?id=po-orientation&toolProfile=" + WorkspaceReadonlyToolProfile.ID);

        from("direct:po-focus-refine-epic")
                .routeId("po-focus-refine-epic")
                .setHeader(TackHeaders.THOUGHT_PURPOSE, constant("""
                        Selected Epic, exact locator, Gherkin acceptance, priority, readiness and next product decision.
                        """))
                .to("tack:thought-enter?name=po-epic-work-focus&maxTokens=500")
                .to("direct:po-epic-definition")
                .to("tack:thought-exit?name=po-epic-work-focus");

        from("direct:po-epic-definition")
                .routeId("po-epic-definition")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Refine the selected Epic's ownership, priority or Given/When/Then acceptance. If a partially
                        filed Epic matches the mission and has no epic label, attach it with create_label (epic, #7c3aed)
                        on the existing task, verify the label, and retain its ticket. For a label lookup that reports
                        Workspace not found, read list_workspaces and copy the exact ID for the project's workspace.
                        Check the known ticket or title even when an epic-filtered query is empty.
                        Promote product-ready planned Epics to to-do independently of delivery preparation. Activate within the shallow active
                        set when an assigned, executable first Story is to-do, in-progress, in-review, or done and
                        capacity permits. A single Epic with a working team has capacity even during provider work.
                        Refine to-do Epics while the active set is full. A defect-driven reopen can exceed the active target.
                        If the selected Epic needs no action, report the evidence and yield. PM owns Story decomposition.
                        """))
                .to("tack:act?id=po-epic-work&toolProfile=" + ProductOwnershipToolProfile.EPIC_WORK_ID);

        from("direct:po-focus-create-epic")
                .routeId("po-focus-create-epic")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Reuse the verified Kaneo project or make one scoped project search using the current Mission ID.
                        If the project is absent, outline the most valuable acceptance criteria and return setup pending.
                        Once verified, inspect its Epic coverage with a small filtered query and reuse overlapping or
                        partially created work. Create one Epic for the highest-value required outcome lacking coverage. Define observable
                        Given/When/Then acceptance and assign yourself. If product-ready, create it in to-do and attach the
                        epic label. Use planned when there is a concrete unresolved product question. Before ending, verify
                        the task, label, assignee and status. A verified Kaneo project is sufficient for ready product work
                        while repository provisioning, channel access and delivery staffing are pending.
                        Cover the complete user journey in one Epic when it is one product. Decide all authority
                        and identity rules now before moving to to-do. For a display-name reservation product
                        define whose name authorizes each cancellation and handoff, how names compare, what the
                        browser must show, and how stale, concurrent and unauthorized requests leave state intact.
                        State explicit Given/When/Then examples. Do not defer these decisions to implementation.
                        Leave optional enhancements out.
                        """))
                .to("tack:act?id=po-scope-gap&toolProfile=" + ProductOwnershipToolProfile.NEW_EPIC_ID);

        from("direct:po-focus-defect-triage")
                .routeId("po-focus-defect-triage")
                .to("direct:po-defect-triage");

        from("direct:po-defect-triage")
                .routeId("po-defect-triage")
                .setHeader(TackHeaders.THOUGHT_PURPOSE, constant(
                        "Exact Defect, Test and Epic locators, observed behavior, product disposition and repair handoff."))
                .to("tack:thought-enter?name=po-defect-triage-focus&maxTokens=400")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Triage one planned QA Defect using the originating Test via its related relation, reproduction evidence,
                        and candidate Epic acceptance. If validated, add a subtask relation from the Epic to the Defect, set
                        product priority, and comment whether it blocks acceptance and why. An acceptance-blocking Defect goes
                        to-do for PM routing. Reopen an affected done Epic first. Defer other validated Defects as planned
                        when appropriate. Leave repair assignment to PM.
                        If the claim is invalid or duplicate, comment with the disposition and archive it. Clarify Epic
                        acceptance when needed and request retest on the originating Test. QA owns Test lifecycle.
                        """))
                .to("tack:act?id=po-defect-triage&toolProfile=" + ProductOwnershipToolProfile.ID)
                .to("tack:thought-exit?name=po-defect-triage-focus");

        from("direct:po-focus-acceptance")
                .routeId("po-focus-acceptance")
                .setHeader(TackHeaders.THOUGHT_PURPOSE, constant("""
                        Focused acceptance for one active Epic: exact Gherkin, successful delivery/test evidence, open
                        defects, QA behavioral proof, product gaps, and the final Epic lifecycle decision. Keep exact Epic,
                        Story, Test and Defect IDs and evidence locators.
                        """))
                .to("tack:thought-enter?name=po-acceptance-focus&maxTokens=500")
                .to("direct:po-epic-acceptance")
                .to("tack:thought-exit?name=po-acceptance-focus");

        from("direct:po-epic-acceptance")
                .routeId("po-epic-acceptance")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Accept the selected in-progress Epic only when current QA evidence demonstrates its Gherkin, required Story
                        and Test children are done, and validated acceptance-blocking Defects are resolved with passing evidence.
                        Use get_task_relations on this Epic now. Check the targetTask status of each required subtask.
                        If a Story or Test is still in-review, even after merge and passing QA, leave the Epic
                        in-progress and report the ticket and assignee for reconciliation. Do not waive it, close it
                        yourself or record acceptance yet. Only deferred nonblocking Defects may remain planned.
                        Check every required user journey against actual child coverage, including the UI and
                        cross-service interactions. For a browser require QA's real clicks, observed UI changes and
                        network results. For reservations require a rejected old operation after replacement with
                        both services still consistent. Require deployed request and response evidence per build.
                        A scaffold, mock, merged PR or green pipeline cannot substitute for a passing behavioral test.
                        Match the QA result to the published API version, deployed source and image digest. For a
                        reviewed contract verify the independent Epic review and merge order. If evidence is missing,
                        keep the Epic in-progress and name the gap and owner. Otherwise explicitly record acceptance
                        with the tested revision and result on the Epic, then move it to done.
                        """))
                .to("tack:act?id=po-epic-acceptance&toolProfile=" + ProductOwnershipToolProfile.ID);

        from("direct:po-focus-qa-feedback")
                .routeId("po-focus-qa-feedback")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Resolve the selected conflict on its existing Epic. Compare the mission goal, Epic acceptance,
                        affected Stories or Tests, and shipped behavior. Decide each independent question separately.
                        A Story marked Done or a PR title is a claim. Use the actual change or behavioral evidence to
                        establish what shipped. Keep unverified behavior open.
                        Record intended behavior and rationale on the Epic. Revise conflicting acceptance criteria and
                        name what is retained, superseded, or still open. A shipped omission alone does not remove a requirement.
                        Leave Story, test and interface changes to their owners. Escalate only unresolved mission-level intent.
                        """))
                .to("tack:act?id=po-qa-feedback&toolProfile=" + ProductOwnershipToolProfile.ID);

        from("direct:po-focus-viability")
                .routeId("po-focus-viability")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Discuss one evidence-backed product viability concern/opportunity with Director: changed mission
                        assumption, disproportionate implementation cost, weak user value, emerging stronger value, or
                        mission/product mismatch. PO retains Epic/backlog authority; Director supplies mission-level
                        judgment. Ask only when that judgment can change product direction.
                        """))
                .to("tack:act?id=po-director-viability&toolProfile=" + TeamChatToolProfile.ID);

        from("direct:po-focus-coordination")
                .routeId("po-focus-coordination")
                .to("direct:po-product-awareness");

        from("direct:po-product-awareness")
                .routeId("po-product-awareness")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Use the current-mission shared channel. Send/reply once only when an Epic lifecycle change,
                        defect triage, acceptance decision, product clarification, or viability question will help PM, QA,
                        Architect, Developer, or Director act sooner. For a product clarification, link the Epic decision
                        and name the Stories for PM, Tests for QA, and interface contracts for Architect to reconcile.
                        Missing channel access is onboarding work, not a reason to use a DM. Avoid generic status.
                        """))
                .to("tack:act?id=po-product-awareness&toolProfile=" + TeamChatToolProfile.ID);

        from("direct:po-focus-complete")
                .routeId("po-focus-complete")
                .setProperty("decision.product-owner-mission-complete.result", constant("yes"));

        from("direct:po-focus-project-setup")
                .routeId("po-focus-project-setup")
                .delay(60000)
                .to("direct:po-focus-create-epic");

        from("direct:po-focus-wait")
                .routeId("po-focus-wait")
                .delay(120000)
                .to("direct:po-focus-refresh");
    }
}
