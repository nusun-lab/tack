package us.nusun.tack.example.routine;

import jakarta.enterprise.context.ApplicationScoped;
import org.apache.camel.builder.RouteBuilder;
import us.nusun.tack.example.tool.ProductOwnershipToolProfile;
import us.nusun.tack.example.tool.ProjectDocumentationToolProfile;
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
                .subroutine("experience", "Use the deployed product and assess a user journey.", "direct:po-focus-experience")
                .subroutine("documentation", "Maintain the System user guide.", "direct:po-documentation-entry")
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
                .to("tack:thought-enter?name=po-root&maxTokens=950")
                .to("direct:po-focus-project-setup")
                .setProperty("decision.product-owner-mission-complete.result", constant("no"))
                .loopDoWhile(exchangeProperty("decision.product-owner-mission-complete.result").isNotEqualTo("yes"))
                    .setHeader(TackHeaders.PROMPT, constant("""
                            Choose exactly one highest-value Product Owner focus.
                            - defect-triage: a QA-created planned defect needs product validation, Epic association,
                              priority, or rejection with clarified test intent.
                            - experience: use the deployed product yourself as soon as a real journey is
                              available. Return after material UI changes. Do this before acceptance.
                            - documentation: use delivery waits to maintain the System user guide when
                              facts are available or change. Reuse the open PR. Check its integration.
                            - acceptance: review a to-do or in-progress Epic when required children are done.
                              Also choose this to confirm existing acceptance before finishing the mission.
                              Wait for the assignee to reconcile in-review work.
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
                            - wait: the mission is not complete and none of the other focuses is useful now.
                            Resolve a concrete product conflict before accepting the affected Epic, creating scope or waiting.
                            Own the Epic lifecycle. A chat announcement or request that someone else close an Epic leaves it open.
                            Group acceptance cases for the same deliverable. Activate assigned work before waiting.
                            """))
                    .to("tack:decide?id=po-focus&lane=low-pass&choices=defect-triage,acceptance,refine-epic,create-epic,"
                            + "project-setup,qa-feedback,viability,coordination,experience,documentation,refresh,wait")
                    .filter(exchangeProperty("decision.po-focus.result").in("acceptance", "experience", "documentation",
                            "refine-epic", "create-epic", "qa-feedback", "coordination"))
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
                        Once active, keep project, Epic and channel IDs. Check recent questions and the Epic's
                        get_task_relations for unresolved children. Inspect a specific new decision or blocker.
                        Check newly deployed Stories for a usable Route. If product behavior is available,
                        name a journey to try or a guide update. If no other work can advance, record
                        the pending dependency and stop. When ready, route to Epic acceptance.
                        """))
                .to("tack:act?id=po-orientation&toolProfile=" + WorkspaceReadonlyToolProfile.STATUS_ID);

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
                        Read the same Epic and its discussion. Revisit the initial product assumptions against the
                        latest contract review, prototype, builder questions and test findings. Put material
                        decisions from chat into Kaneo so they survive the conversation. Recheck what a user
                        can do when something goes wrong. Do not invent progress or repeat earlier comments.
                        Compare the current Epic against the new evidence. Resolve an ambiguous decision or
                        usability gap with a concrete example, preserve existing requirements and update the
                        same Epic. Comment once with what changed, why, and the impact on Stories and Tests.
                        If evidence supports the existing decision leave it alone. Clarify
                        and reprioritize Epics. Combine duplicates, split separate outcomes or retire
                        superseded scope with rationale, links and a PM handoff. Never drop required work.
                        Refine the selected Epic's ownership, priority or Given/When/Then acceptance. If a partially
                        filed Epic matches the mission and has no epic label, attach it with create_label (epic, #7c3aed)
                        on the existing task, verify the label, and retain its ticket. For a label lookup that reports
                        Workspace not found, read list_workspaces and copy the exact ID for the project's workspace.
                        Check the known ticket or title even when an epic-filtered query is empty.
                        Promote product-ready planned Epics to to-do independently of delivery preparation. Activate within the shallow active
                        set when an assigned, executable first Story is to-do, in-progress, in-review, or done and
                        capacity permits. A single Epic with a working team has capacity even during provider work.
                        Refine to-do Epics while the active set is full. A defect-driven reopen can exceed the active target.
                        Leave Defect edits to defect-triage. A confirmed blocker still planned needs
                        that handoff even if the Epic already documents it. PM owns Story decomposition.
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
                        Record the product vision in Kaneo. Name the intended users and the long-term
                        value. Distinguish this working milestone from market readiness. Keep future
                        possibilities separate from required delivery. Keep a single coherent outcome together in one Epic, including its
                        failure paths, UI and supporting services. Split only independently valuable outcomes.
                        Treat documentation and evidence as delivery responsibilities. Avoid separate Epics
                        for them. Record the initial product assumptions that need validation with a user. Decide all authority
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
                        to-do for PM routing. Verify the Defect status and Epic subtask relation before
                        handing off. Priority or a blocks relation alone leaves the repair unassigned.
                        Reopen an affected done Epic first. Defer other validated Defects as planned
                        when appropriate. Leave repair assignment to PM.
                        If the claim is invalid or duplicate, comment with the disposition and archive it. Clarify Epic
                        acceptance when needed and request retest on the originating Test. QA owns Test lifecycle.
                        """))
                .to("tack:act?id=po-defect-triage&toolProfile=" + ProductOwnershipToolProfile.ID)
                .to("tack:thought-exit?name=po-defect-triage-focus");

        from("direct:po-documentation-entry")
                .routeId("po-documentation-entry")
                .setHeader(TackHeaders.THOUGHT_PURPOSE, constant(
                        "Retain the System repository, verified behavior, guide corrections and submitted PR."))
                .to("tack:thought-enter?name=po-guide&maxTokens=600")
                .to("direct:po-focus-documentation")
                .to("tack:thought-exit?name=po-guide");

        from("direct:po-focus-documentation")
                .routeId("po-focus-documentation")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Maintain docs/product.md in the System. Explain what users can actually do,
                        how to start and recover from common errors, with fictional examples and known
                        limits. Verify against the integrated behavior and your own experience.
                        Use the current verified API contract, System links and demo observations. Document
                        implemented parts first. Distinguish expected behavior from verified experience and
                        explicitly identify unavailable steps. Update the page when the journey changes.
                        PM owns navigation. Report the docs PR and any newly discovered product questions.
                        """))
                .to("tack:act?id=po-documentation&toolProfile=" + ProjectDocumentationToolProfile.ID);

        from("direct:po-focus-experience")
                .routeId("po-focus-experience")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Use the current deployed product as a first-time user. Find the exact Route in
                        the Story or Test receipts under the Epic. If absent discover Routes via OpenShift
                        in the verified System development namespace. A missing receipt need not prevent
                        exploration. If no implemented page is live yet, return the specific blocker at once.
                        Use unique fictional inputs. Try a
                        primary journey and recovery from a mistake. For UI work, inspect rendered labels,
                        feedback and usability on a phone-sized viewport. Record the Route, revision,
                        actions and observed outcome on the Epic. Separate usability gaps that affect
                        the agreed journey from future opportunities. For a blocker include reproduction
                        steps and request a QA assessment on this Epic. QA verifies and files Defects.
                        """))
                .to("tack:act?id=po-experience&toolProfile=" + ProductOwnershipToolProfile.EXPERIENCE_ID)
                .filter(exchange -> exchange.getProperty("lastSuccessfulTools") instanceof List<?> tools
                        && tools.contains("sandbox_exec") && tools.contains("kaneo__create_task_comment"))
                    .to("direct:po-after-experience")
                .end();

        from("direct:po-after-experience")
                .routeId("po-after-experience")
                .to("direct:po-focus-refine-epic")
                .to("direct:po-focus-documentation");

        from("direct:po-focus-acceptance")
                .routeId("po-focus-acceptance")
                .setHeader(TackHeaders.THOUGHT_PURPOSE, constant("""
                        Focused acceptance for one active Epic: exact Gherkin, successful delivery/test evidence, open
                        defects, QA behavioral proof, product gaps, and the final Epic lifecycle decision. Keep exact Epic,
                        Story, Test and Defect IDs and evidence locators.
                        """))
                .to("tack:thought-enter?name=po-acceptance-focus&maxTokens=500")
                .to("direct:po-epic-acceptance")
                .to("direct:po-check-closure")
                .to("tack:thought-exit?name=po-acceptance-focus");

        from("direct:po-epic-acceptance")
                .routeId("po-epic-acceptance")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Read the selected Epic and its comments. Activate it with update_task_status if still to-do
                        with assigned work. Accept only when current QA evidence demonstrates its Gherkin, required Story
                        and Test children are done, and validated acceptance-blocking Defects are resolved with passing evidence.
                        Identify the exact Final verification Test for this Epic. If missing, request it
                        from QA and stop. An early assessment or your own browser check cannot replace it.
                        For a disputed integration check the linked PR with pull_request_read (method get)
                        and verify the relevant file on main. Reuse your own observations on the same
                        deployed revision. Require both a passing Final and your own use, with fresh evidence
                        for failed cases and the full journey after repair. If your own evaluation is
                        missing, return to experience with the live Route before deciding.
                        Use get_task_relations on this Epic now. Before accepting, read back every previously
                        open required child by ID with get_task. A merge receipt cannot establish Done.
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
                        with the tested revision and result on the Epic, then move it to done. Reuse an existing
                        matching acceptance comment. Read back the Epic with get_task. Report the observed status,
                        PO acceptance comment and any other required Epics or product decisions still open.
                        Accept only this milestone. Name limits to further adoption explicitly.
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

        from("direct:po-check-closure")
                .routeId("po-check-closure")
                .filter(exchange -> exchange.getProperty("lastSuccessfulTools") instanceof List<?> tools
                        && tools.contains("kaneo__get_task_relations") && tools.contains("kaneo__get_task")
                        && (tools.contains("kaneo__create_task_comment") || tools.contains("kaneo__list_task_comments")))
                    .setHeader(TackHeaders.PROMPT, constant("""
                            Did this review verify that every required Epic is already done in Kaneo with an
                            explicit PO acceptance comment and no open product decision or blocking work?
                            Answer no for merely ready children, a plan to accept, or missing read-back evidence.
                            """))
                    .to("tack:decide?id=product-owner-mission-complete&lane=low-pass")
                .end();

        from("direct:po-focus-project-setup")
                .routeId("po-focus-project-setup")
                .delay(60000)
                .to("direct:po-focus-create-epic");

        from("direct:po-focus-wait")
                .routeId("po-focus-wait")
                .delay(120000)
                .to("direct:po-focus-refresh")
                .to("direct:po-review-on-wait");

        // Revisit scope, try the live product and maintain its guide independently of one another.
        from("direct:po-review-on-wait")
                .routeId("po-review-on-wait")
                .filter(exchange -> exchange.getProperty("act.po-epic-work.outcome") != null
                        || "SUCCEEDED".equals(exchange.getProperty("act.po-scope-gap.outcome"))
                        || Boolean.TRUE.equals(exchange.getProperty("act.po-scope-gap.durableProgress")))
                    .process(exchange -> exchange.setProperty("poReviewTurn",
                            (exchange.getProperty("poReviewTurn", 0, Integer.class) + 1) % 4))
                    .choice()
                        .when(exchangeProperty("poReviewTurn").isEqualTo(1))
                            .to("direct:po-focus-refine-epic")
                        .when(exchangeProperty("poReviewTurn").isEqualTo(2))
                            .to("direct:po-focus-experience")
                        .when(exchangeProperty("poReviewTurn").isEqualTo(3))
                            .to("direct:po-focus-documentation")
                    .end()
                .end();
    }
}
