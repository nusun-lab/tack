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

import static org.apache.camel.builder.PredicateBuilder.and;
import static org.apache.camel.builder.PredicateBuilder.or;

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
                .main("Own the product vision, deliver the first useful experience and decide each subsequent investment.",
                        "direct:example-software-team-product-owner")
                .subroutine("epic-definition", "Define and prioritize product Epics.", "direct:po-focus-refine-epic")
                .subroutine("discovery", "Develop and rank the next user outcome in Kaneo.", "direct:po-focus-discovery")
                .subroutine("experience", "Use the deployed product and assess a user journey.", "direct:po-focus-experience")
                .subroutine("documentation", "Maintain the System user guide.", "direct:po-documentation-entry")
                .subroutine("epic-acceptance", "Accept an Epic using current completion evidence.",
                        "direct:po-focus-acceptance")
                .subroutine("defect-triage", "Validate a filed QA Defect and decide product priority.",
                        "direct:po-focus-triage-ticket")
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
                        product questions with their source and affected Epic until decided. Track the current milestone,
                        the strongest observed opportunity, the next user outcome and the evidence for investing or resting.
                        Keep the System repo, guide PR, last release tried, friction observed,
                        Director challenge, assumption to test and successor Epic ID if prepared.
                        Retain a short accepted history by ticket. Keep the current Epic distinct from past increments.
                        """))
                .to("tack:thought-enter?name=po-root&maxTokens=950")
                .to("direct:po-focus-create-epic")
                // Give PM time to create the project before selecting work that needs its ID.
                .filter(exchangeProperty("act.po-scope-gap.outcome").isEqualTo("BLOCKED"))
                    .to("direct:po-focus-project-setup")
                .end()
                .setProperty("productReviewComplete", constant("no"))
                .loopDoWhile(exchangeProperty("productReviewComplete").isNotEqualTo("yes"))
                    .setHeader(TackHeaders.PROMPT, constant("""
                            Protect the first working journey. Decide open product questions and triage
                            confirmed failures first. For a merged user-facing slice, choose experience,
                            even for an in-review Story. Use it before drafting instructions or adding
                            further hypotheses. Revisit a changed journey after a repair. A missing
                            link in chat cannot establish that the deployment is unavailable.
                            Planned behavior belongs to delivery. An unmerged change, pending
                            rollout or missing walkthrough target needs no Defect. A missing
                            commitment belongs on this Epic. Keep one in-progress Epic for delivery.
                            A to-do Epic is qualified for planning only.
                            - project-setup: retry initial setup only when the first Epic is missing.
                            - refine-epic: a new decision changes scope, ownership or priority, or
                              the first Epic needs activation after a product question is resolved.
                            - qa-feedback: settle a new product question or disagreement in Kaneo.
                            - triage-ticket: assign priority or resolve a dispute on a specific Defect
                              already filed in Kaneo. Identify that Defect by ticket in your reason.
                            - coordination: share a new product decision. PM handles Story assignment.
                              Leave failure reports to experience and filed Defects to triage.
                            - experience: verify the implementation handoff and try the new slice.
                              Recheck a pending PR here after waiting. This activity can find its URL.
                            - documentation: correct the guide for a task you have tried in the product.
                            - acceptance: a passing Final verification, all required children done
                              and your own successful walkthrough, or confirmation of prior PO acceptance.
                            - viability: challenge a consequential product assumption with Director at
                              first definition or after actual use exposes a new tradeoff. Resolve a reply.
                            - propose-epic: name the next user outcome beyond today's commitments.
                              Develop one successor for PM while the current Epic is being built.
                            - secondary: independent product work while delivery needs an external change.
                              Check the dependency after waiting. Each focused activity can verify its own evidence.
                            Preserve the active Epic. Never treat the next opportunity as active delivery.
                            """))
                    .to("tack:decide?id=po-focus&choices=triage-ticket,acceptance,refine-epic,"
                            + "project-setup,qa-feedback,viability,propose-epic,coordination,experience,documentation,secondary")
                    .filter(exchangeProperty("decision.po-focus.result").in("acceptance", "experience", "documentation",
                            "refine-epic", "qa-feedback", "coordination", "triage-ticket"))
                        .setHeader(TackHeaders.DECISION, body())
                    .end()
                    .toD("direct:po-focus-${exchangeProperty.decision.po-focus.result}")
                    .filter(exchangeProperty("decision.po-focus.result").in("experience", "documentation", "viability"))
                        .to("direct:po-check-defects")
                    .end()
                    .filter(exchangeProperty("decision.po-milestone-ready.result").isEqualTo("yes"))
                        .removeProperty("decision.po-milestone-ready.result")
                        .to("direct:po-product-review")
                    .end()
                .end()
                .end()
                .to("tack:thought-exit?name=po-root");

        from("direct:po-focus-refresh")
                .routeId("po-orientation")
                .setHeader(TackHeaders.PROMPT, constant("""
                        What changed for the user? Read get_task_relations once on the current Epic.
                        It includes child status and assignee. Use project-scoped list_tasks for a
                        missing Epic or new Defects. Check the Epic for product questions. For an open
                        adoption question, read the Director's reply in its private thread once.
                        Report a question, Defect, missing activation of the first Epic or Final ready
                        to assess. For an untried interaction in review or done, use its Story
                        comments to locate the implementation PR. Recheck that base PR with
                        pull_request_read method=get. An unchanged ticket cannot confirm a PR
                        is still open. Give experience the merged change or return the exact
                        pending dependency. Leave cluster and product checks to experience.
                        """))
                .to("tack:act?id=po-orientation&toolProfile=" + WorkspaceReadonlyToolProfile.PLANNING_ID);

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
                        Read the selected Epic. Activate the first product-ready Epic in-progress
                        and verify it. Only the investment review can authorize delivery of a successor.
                        Otherwise address the new question or observed gap. Decide which user outcome is required now from
                        the mission and the Epic. You own that decision even if the implementation
                        boundary is unsettled. Record the decision once where the team can use it.
                        Preserve the ranked outlook and every required user outcome. Clarify
                        only the affected rule with a concrete example. Tell PM and QA
                        which Stories and Tests are affected. Leave the outlook to discovery.
                        If evidence supports the existing decision leave it alone. Clarify
                        and reprioritize Epics. Combine duplicates, split separate outcomes or retire
                        superseded scope with rationale, links and a PM handoff. Never drop required work.
                        Refine the selected Epic's ownership, priority or Given/When/Then acceptance. If a partially
                        filed Epic matches the mission and has no epic label, attach it with create_label (epic, #7c3aed)
                        on the existing task, verify the label, and retain its ticket. For a label lookup that reports
                        Workspace not found, read list_workspaces and copy the exact ID for the project's workspace.
                        Check the known ticket or title even when an epic-filtered query is empty.
                        Keep a qualified successor to-do while delivery remains open.
                        Resolve a reopened gap first.
                        Edit only the Epic. PM links Stories and QA links Tests. Leave those
                        relations alone. Replace superseded text in place. Keep delivery status,
                        task lists, checklists and dated progress out of its description. Leave the
                        implementation backlog to PM. Leave Defect edits to triage-ticket. A confirmed blocker still planned needs
                        that handoff even if the Epic already documents it. PM owns Story decomposition.
                        """))
                .to("tack:act?id=po-epic-work&toolProfile=" + ProductOwnershipToolProfile.EPIC_WORK_ID);

        from("direct:po-focus-create-epic")
                .routeId("po-focus-create-epic")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Reuse the verified Kaneo project or make one scoped project search using the current Mission ID.
                        If absent, return BLOCKED for project-setup. Only a verified first Epic
                        is SUCCEEDED. Recover a partial creation before attempting another.
                        PM creates the project and decomposes your Epic into Stories afterwards.
                        Check the project for an existing Epic, including partially filed work. If found, return
                        its exact locator and current decision for refinement or acceptance.
                        Otherwise create the first Epic for the core journey. Define observable
                        Given/When/Then acceptance, assign yourself and attach the epic label.
                        Start this first delivery in-progress now. Use planned only for a concrete
                        unresolved product question. Before ending, verify
                        the task, label, assignee and status. A verified Kaneo project is sufficient for ready product work
                        while repository provisioning, channel access and delivery staffing are pending.
                        Record the product vision in Kaneo. Name the intended users and the long-term
                        value. Distinguish this working milestone from market readiness. Keep future
                        possibilities separate from required delivery. Keep a single coherent outcome together in one Epic, including its
                        failure paths, UI and supporting services. Split only independently valuable outcomes.
                        Keep handbook and test evidence as acceptance responsibilities on this Epic. Name
                        the owners explicitly. PO writes the user guide, ARCH the maintainer guide, PM the
                        System index and QA the System tests. Leave these out of Component decomposition.
                        Include how a first-time user reaches the experience without prepared
                        data or operator help. Check each mission constraint against a concrete example.
                        Walk the same person through first use, a mistake, recovery and return under
                        the conditions they asked for. What must still hold? Try to break your proposed
                        rules. An assumption cannot waive a requested outcome. Resolve contradictions
                        before marking ready. State only genuine unknowns for user validation.
                        Check the consequences for everyone affected, including a second participant
                        taking an allowed action. Does the rule protect what the user meant?
                        Leave optional enhancements out. Keep the Epic short enough for every role
                        to use. Write each rule once. No status report, test script or project plan.
                        """))
                .to("tack:act?id=po-scope-gap&toolProfile=" + ProductOwnershipToolProfile.NEW_EPIC_ID);

        // Newly filed QA work may precede the Epic relation added during triage.
        from("direct:po-check-defects")
                .routeId("po-check-defects")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Is a filed QA Defect waiting on you? Use one list_tasks with projectId
                        and status=planned. Read pagination.total first. Zero means NOOP now.
                        The other columns are empty by design. Never try other filters.
                        From planned tasks only, skip Stories, Tests and prior deferrals. Check
                        comments only on an uncertain Defect. Return SUCCEEDED with one pending
                        taskId, title and failed criterion even before Epic linking, otherwise NOOP.
                        """))
                .to("tack:act?id=po-check-defects&toolProfile=" + ProductOwnershipToolProfile.INBOX_ID)
                .filter(and(exchangeProperty("act.po-check-defects.interrupted").isNotEqualTo(true),
                        exchangeProperty("act.po-check-defects.outcome").isEqualTo("SUCCEEDED")))
                    .setProperty("poPendingDefect", exchangeProperty("act.po-check-defects.summary"))
                    .to("direct:po-focus-triage-ticket")
                    .removeProperty("poPendingDefect")
                .end();

        from("direct:po-focus-triage-ticket")
                .routeId("po-focus-triage-ticket")
                .setHeader(TackHeaders.THOUGHT_PURPOSE, constant(
                        "Exact Defect, Test and Epic locators, observed behavior, product disposition and repair handoff."))
                .to("tack:thought-enter?name=po-defect-triage-focus&maxTokens=400")
                .setHeader(TackHeaders.PROMPT, simple("""
                        New evidence from the inbox when available: ${exchangeProperty.poPendingDefect}
                        Triage one filed QA Defect, even if already assigned. Stop if there
                        is no such ticket. An unfinished Story is delivery work.
                        Read the selected taskId and disposition. Use QA's release, expected and
                        actual result to decide product impact directly. Consult the pinned contract
                        for a disputed rule. Ask QA for the specific missing evidence on a prediction,
                        mock or superseded release. Leave reproduction and retest to QA, diagnosis to
                        engineering. Complete missing transitions even after a decision comment.
                        For a validated failure add a subtask relation from the Epic to the Defect, set
                        product priority, and comment whether it blocks acceptance and why. An acceptance-blocking Defect goes
                        to-do for PM routing. Verify the Defect status and Epic subtask relation before
                        handing off. Priority or a blocks relation alone leaves the repair unassigned.
                        Reopen an affected done Epic first. Defer other validated Defects as planned
                        when appropriate. Leave repair assignment to PM.
                        If part is valid, correct the title and description to match the remaining issue.
                        For an invalid or duplicate claim comment why and set status archived. Read it back.
                        If it was reactivated without new evidence, restore the disposition without duplicating the comment. Clarify Epic
                        acceptance when needed and request retest on the originating Test. QA owns Test lifecycle.
                        """))
                .to("tack:act?id=po-defect-triage&toolProfile=" + ProductOwnershipToolProfile.TRIAGE_ID)
                .to("tack:thought-exit?name=po-defect-triage-focus");

        from("direct:po-focus-discovery")
                .routeId("po-focus-discovery")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Develop one compelling reason for the intended users to return. Start from
                        the most recent walkthrough or QA observation. Before delivery, label your
                        assumption and choose a concrete experiment for the first usable slice.
                        If only part of the journey works, update the outlook with what that part
                        proved and the remaining question. A planned fix is not a future opportunity.
                        Who would still need a workaround after this Epic? Walk their next visit,
                        mistake or handoff. Compare possible user journeys including a simpler
                        step. Explain your preference. Leave code placement and deployment to ARCH.
                        Read the Epic. If the outlook is missing, use update_task to include the first
                        hypothesis now, even before live evidence. Keep the existing promise verbatim.
                        Separate a better outcome beyond this Epic from a fix for a current issue.
                        In one paragraph name the user, workaround, proposed improvement and one
                        question you will test on the first usable journey. Rank up to two alternatives
                        in one line each. After a walkthrough replace that paragraph with the finding
                        and its effect on the ranking. Verify the saved outlook with get_task. Skip
                        the write only if the same experiment and conclusion already appear there.
                        Keep a confirmed hypothesis when the evidence supports it. Compare a
                        concrete cost today with the change a returning user would notice.
                        Never add a progress diary or activate the next Epic here. A broken current
                        promise goes to its existing owner now. Separate real feedback from your
                        observations. Retain the next question to try on the actual product.
                        """))
                .to("tack:act?id=po-discovery&toolProfile=" + ProductOwnershipToolProfile.OUTLOOK_ID)
                // The first outlook supplies an assumption even before a live trial.
                .filter(and(exchangeProperty("act.po-discovery.outcome").isEqualTo("SUCCEEDED"),
                        exchangeProperty("act.po-viability.outcome").isNull()))
                    .to("direct:po-focus-viability")
                .end();

        from("direct:po-focus-documentation")
                .routeId("po-focus-documentation")
                .choice()
                    .when(exchangeProperty("act.po-experience.outcome").isEqualTo("SUCCEEDED"))
                        .to("direct:po-documentation-entry")
                    .otherwise()
                        .to("direct:po-focus-experience")
                .end();

        from("direct:po-documentation-entry")
                .routeId("po-documentation-entry")
                .setHeader(TackHeaders.THOUGHT_PURPOSE, constant(
                        "Retain the System repository, verified behavior, guide corrections and submitted PR."))
                .to("tack:thought-enter?name=po-guide&maxTokens=600")
                .setHeader(TackHeaders.PROMPT, simple("""
                        Your walkthrough: ${exchangeProperty.act.po-experience.summary}
                        Maintain docs/product.md in the System. Use the interaction you tried
                        or the verified steps in a standalone handbook assignment. Without a
                        usable task, return NOOP. Keep plans and mock observations in Kaneo.
                        Check main and any open guide PR. Walk a newcomer through a real task with a
                        fictional example, the exact choice to select, its confirmation, a likely mistake
                        and how to recover. Verify each claim against what you tried, including which
                        controls were disabled and which identity you used. Never promise an untried
                        alternate path. Explain how to return and what the product remembers.
                        Give the entry point and current limitations. Omit release history and test counts.
                        If the guide already explains the current experience and limitations, stop without edits.
                        PM owns navigation. Report the docs PR and any newly discovered product questions.
                        """))
                .to("tack:act?id=po-documentation&toolProfile=" + ProjectDocumentationToolProfile.ID)
                .to("tack:thought-exit?name=po-guide");

        from("direct:po-focus-experience")
                .routeId("po-focus-experience")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Check one interaction on the Component responsible for it. For a browser
                        journey identify the screen owner, which may also provide the API.
                        Recheck a pending PR or rollout against live evidence, even on an unchanged Story.
                        Check the Story comments for the implementing engineer's handoff.
                        A PM assignment or a wiring receipt only establishes setup. Without an
                        implementation handoff return NOOP. No issue to report. Copy its exact
                        Component repository and PR number together. Preserve repeated names.
                        Read that PR in its own repository. If open, return PARTIAL with that
                        precise pending review. For a merge match the HTTPS Route to its ready
                        image using engineering or QA evidence or the current rollout. A build
                        or rollout still pending is PARTIAL. Keep that dependency for next time.
                        Return NOOP for a starter alone, missing evidence or an unchanged visit
                        with no new question. On success give the URL, served revision, Epic and Story taskIds and
                        one supported interaction. Leave other Stories for their own releases.
                        """))
                .to("tack:act?id=po-walkthrough-target&toolProfile=" + ProductOwnershipToolProfile.ENTRY_ID)
                .filter(and(exchangeProperty("act.po-walkthrough-target.interrupted").isNotEqualTo(true),
                        exchangeProperty("act.po-walkthrough-target.outcome").isEqualTo("SUCCEEDED")))
                    .to("direct:po-use-product")
                .end();

        from("direct:po-use-product")
                .routeId("po-use-product")
                .setHeader(TackHeaders.PROMPT, simple("""
                        Visit: ${exchangeProperty.act.po-walkthrough-target.summary}
                        Begin with the product itself. For a UI open the page on a phone viewport,
                        use the actual controls and inspect the result. Reuse your browser setup
                        and unique fictional inputs. Stay outside repository checkouts. No source
                        inspection or diagnosis. For an API product use its documented public calls.
                        Stay within the verified interaction. If you reach a starter, an unfinished
                        operation or an unexpected revision, stop and recheck the release later.
                        If a promised interaction is missing, decide whether existing planned
                        work covers it. Leave covered work with its owner. Name any gap in the
                        current Epic. A technical probe alone cannot prove a user journey.
                        On a Story report only a concrete failure of its criteria with the release,
                        interaction, expectation and result. Its engineer decides repair or closure.
                        If successful, try to disprove your leading assumption. Let another
                        participant act, interrupt the journey or return later. Check the effect
                        on someone who trusted the earlier result. Challenge even behavior that
                        matches your own specification. Separate observed effects from assumptions.
                        Describe what you actually tried, what the person sees, the cost of
                        getting stuck and whether that changes the next investment. Record the
                        release and observation once as a short Epic comment. Separate acceptance gaps from
                        future opportunities. Reuse unchanged evidence without duplicating comments.
                        Report any affected Defect by ticket. Leave Defect triage to its own activity.
                        """))
                .to("tack:act?id=po-experience&toolProfile=" + ProductOwnershipToolProfile.EXPERIENCE_ID)
                .filter(or(exchangeProperty("act.po-experience.outcome").isEqualTo("SUCCEEDED"),
                        and(exchangeProperty("act.po-experience.outcome").in("BLOCKED", "PARTIAL"),
                            exchangeProperty("act.po-experience.durableProgress").isEqualTo(true))))
                    .to("direct:po-after-walkthrough")
                .end();

        from("direct:po-after-walkthrough")
                .routeId("po-after-walkthrough")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Judge only what shipped. A pending Story outside this release is neither
                        a failure nor a reason to discard what you learned from a working interaction.
                        - ticket: product issue with an identified Defect number or ID. Include that ticket
                          even when already described as triaged, prioritized, routed or addressed.
                        - gap: a required user step has no delivery owner or was treated as optional.
                          Identify the current commitment to clarify with PM, even if the API works.
                        - report: a demonstrated failure of delivered behavior without a Defect.
                        - learn: a real attempt now lets you test or refine the leading hypothesis.
                          Include the observed user effort and what would still be hard after all
                          planned Stories ship. Prefer a better journey to incidental polish.
                        - guide: usable behavior to document without new product insight.
                        - none: no observation.
                        """))
                .to("tack:decide?id=po-visit-next&choices=ticket,gap,report,learn,guide,none")
                .choice()
                    .when(exchangeProperty("decision.po-visit-next.result").isEqualTo("gap"))
                        .setHeader(TackHeaders.DECISION, body())
                        .to("direct:po-focus-refine-epic")
                        .to("direct:po-product-awareness")
                    .when(exchangeProperty("decision.po-visit-next.result").isEqualTo("ticket"))
                        .setHeader(TackHeaders.DECISION, body())
                        .to("direct:po-focus-triage-ticket")
                    .when(exchangeProperty("decision.po-visit-next.result").isEqualTo("report"))
                        .setHeader(TackHeaders.PROMPT, simple("""
                                Your walkthrough: ${exchangeProperty.act.po-experience.summary}
                                Ask QA once in the private mission channel to reproduce a violated
                                commitment. Give the Story, served revision, action, expected and
                                observed result. Without that evidence, or for an improvement,
                                outstanding Story or pending deployment, send nothing.
                                """))
                        .to("tack:act?id=po-request-reproduction&toolProfile=" + TeamChatToolProfile.ID)
                    .when(exchangeProperty("decision.po-visit-next.result").isEqualTo("learn"))
                        .setHeader(TackHeaders.DECISION, body())
                        .to("direct:po-focus-discovery")
                        .to("direct:po-documentation-entry")
                    .when(exchangeProperty("decision.po-visit-next.result").isEqualTo("guide"))
                        .to("direct:po-documentation-entry")
                .end();

        from("direct:po-focus-acceptance")
                .routeId("po-focus-acceptance")
                .setHeader(TackHeaders.THOUGHT_PURPOSE, constant("""
                        Focused acceptance for one active Epic: exact Gherkin, successful delivery/test evidence, open
                        defects, QA behavioral proof, product gaps, and the final Epic lifecycle decision. Keep exact Epic,
                        Story, Test and Defect IDs and evidence locators.
                        """))
                .to("tack:thought-enter?name=po-acceptance-focus&maxTokens=500")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Check the selected Epic's delivery state only. Use get_task and get_task_relations.
                        Account for every required Story and Test, including early assessments. Verify the
                        last open children by ID. In-review remains open even after merge and passing QA.
                        Return BLOCKED with the ticket, state and owner for any open or unknown child.
                        Only explicitly deferred nonblocking Defects may remain planned.
                        Return SUCCEEDED only with the Epic ID, all required children confirmed done
                        and the exact Final Test ID. Leave product judgment to acceptance.
                        """))
                .to("tack:act?id=po-delivery-state&toolProfile=" + WorkspaceReadonlyToolProfile.STATUS_ID)
                .filter(and(exchangeProperty("act.po-delivery-state.interrupted").isNotEqualTo(true),
                        exchangeProperty("act.po-delivery-state.outcome").isEqualTo("SUCCEEDED")))
                    .to("direct:po-epic-acceptance")
                    .to("direct:po-check-closure")
                .end()
                .to("tack:thought-exit?name=po-acceptance-focus");

        from("direct:po-epic-acceptance")
                .routeId("po-epic-acceptance")
                .setHeader(TackHeaders.PROMPT, simple("""
                        Delivery check: ${exchangeProperty.act.po-delivery-state.summary}
                        Assess this Epic against its Gherkin, passing Final and resolved blocking Defects.
                        Match the QA run to integrated System tests. A pass relying on an unmerged
                        repair needs a recheck by QA. An early assessment or your own browser check
                        cannot replace Final.
                        For a disputed integration check the linked PR with pull_request_read (method get)
                        and verify the relevant file on main. Reuse your own observations on the same
                        deployed revision. Require both a passing Final and your own use, with fresh evidence
                        for failed cases and the full journey after repair. If your own evaluation is
                        missing, return to experience with the live Route before deciding.
                        Before recording acceptance recheck the Epic. If the child count or status
                        conflicts with the delivery check, leave it open and report the owner and gap.
                        Check every required user journey against actual child coverage, including the UI and
                        cross-service interactions. For a browser require QA's real clicks, observed UI changes and
                        network results. Ask what counterexample would still pass. Inspect the relevant integrated
                        assertion for the riskiest claim. Check the actual audience, inputs and payloads it covers.
                        A test name, aggregate count or backend-only check cannot establish a browser guarantee.
                        Distinguish a deliberately deferred usability issue from a violated requirement. Keep
                        deferred friction in the opportunity ranking. Require deployed evidence per build.
                        A scaffold, mock, merged PR or green pipeline cannot substitute for a passing behavioral test.
                        Verify required product guidance on System main against what you tried.
                        A missing or outdated user guide is your work. Correct it before acceptance.
                        Match QA evidence to the published API version, deployed source and image digest.
                        Verify contract merge before wiring and publication. Only revisions to established
                        APIs require the independent Epic verdict. If evidence is missing,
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
                        establish what shipped. Keep unresolved acceptance questions on the Epic.
                        Read the latest affected decision before asking its owner again. Update the
                        Epic rule in place, including the rationale, superseded assumption and
                        example that must pass. Identify affected taskIds for PM, ARCH and QA.
                        A comment alone cannot replace contradictory acceptance criteria.
                        Before changing a rule, replay the original example with two independent users.
                        Check who gains or loses control. Preserving the user outcome comes before avoiding
                        a contract revision. Leave Story, test and interface changes to their owners.
                        """))
                .to("tack:act?id=po-qa-feedback&toolProfile=" + ProductOwnershipToolProfile.ID);

        from("direct:po-focus-viability")
                .routeId("po-focus-viability")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Read the current Epic. Before release, test the logic of the proposed
                        experience with a realistic scenario. Label predictions as hypotheses.
                        After release compare with actual use. Who would choose this over
                        their current practice, who else bears the consequences and what could
                        make them stop? Challenge one of your own rules with a realistic counterexample.
                        Meeting a rule cannot by itself prove the rule was sound. Could a smaller
                        change preserve the user's constraints? Compare the cost of leaving it alone.
                        Distinguish a missing promise, a barrier to wider adoption and a question
                        requiring field evidence. Record new findings and the cheapest discriminating
                        trial in one Epic comment. State your recommendation and the uncertainty
                        worth challenging. Return SUCCEEDED with a new assessment or NOOP if unchanged.
                        """))
                .to("tack:act?id=po-viability&toolProfile=" + ProductOwnershipToolProfile.OUTLOOK_ID)
                .filter(exchangeProperty("act.po-viability.outcome").isEqualTo("SUCCEEDED"))
                    .setHeader(TackHeaders.PROMPT, simple("""
                            Product assessment: ${exchangeProperty.act.po-viability.summary}
                            Read the relevant exchange in the private mission channel. Give Director
                            your adoption case and ask for one counterexample or alternative. If already
                            challenged, answer in that thread with your decision or what you will test.
                            Retain the thread ID and open question. Never block delivery awaiting a reply.
                            """))
                    .to("tack:act?id=po-director-viability&toolProfile=" + TeamChatToolProfile.ID)
                .end();

        from("direct:po-focus-propose-epic")
                .routeId("po-focus-propose-epic")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Read the active Epic's outlook. Assume every current promise works.
                        What would still make someone stick with their old way of doing this?
                        Choose one obstacle to adoption. Describe the actual workaround, who
                        loses out and what change would justify switching. Mark assumptions.
                        Leave unrelated ideas in the outlook. With no credible investment, return NOOP.
                        Refine the existing successor or create one Epic for that outcome.
                        Compare the before/after journey with observable Given/When/Then including
                        recovery. Decide what you can now. Keep it planned for a specific open
                        product question. Once PM can decompose it, set to-do even before technical
                        design. Assign yourself, attach the epic label and verify ID and status.
                        Leave the current Epic in-progress. Await acceptance and investment review
                        before activating the successor. Report both IDs and the next trial.
                        """))
                .to("tack:act?id=po-propose-epic&toolProfile=" + ProductOwnershipToolProfile.NEW_EPIC_ID);

        from("direct:po-focus-coordination")
                .routeId("po-focus-coordination")
                .to("direct:po-product-awareness");

        from("direct:po-product-awareness")
                .routeId("po-product-awareness")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Use the current-mission shared channel. Give PM the journey, priority and
                        product decision. Leave Story boundaries, staffing and sequencing to PM.
                        Service and UI work can deliver the same outcome in parallel. Planned
                        Stories pending provisioning need no escalation.
                        At an investment decision tell Director and PM why to proceed or rest.
                        A planned feature, pending release or skipped visit needs no announcement.
                        No defect requests here. Walkthroughs handle reproductions separately.
                        Relay product decisions only from the Epic. If a new question changes behavior,
                        bring it back to qa-feedback before answering. For a verified new Epic give the
                        ticket, outcome and first question for PM, QA and ARCH.
                        For rest state the reason and evidence needed to resume. Otherwise send once when an Epic lifecycle change,
                        defect triage, acceptance decision, product clarification, or viability question will help PM, QA,
                        Architect, Developer, or Director act sooner. For a product clarification, link the Epic decision
                        and name the Stories for PM, Tests for QA, and interface contracts for Architect to reconcile.
                        Missing channel access is onboarding work, not a reason to use a DM. Avoid generic status.
                        """))
                .to("tack:act?id=po-product-awareness&toolProfile=" + TeamChatToolProfile.ID);

        from("direct:po-check-closure")
                .routeId("po-check-closure")
                .filter(exchangeProperty("act.po-epic-acceptance.outcome").in("SUCCEEDED", "NOOP"))
                    .setHeader(TackHeaders.PROMPT, constant("""
                            Did this review verify that every required Epic is already done in Kaneo with an
                            explicit PO acceptance comment, verified child states, required documentation
                            and no open product decision or blocking work?
                            Answer no for merely ready children, a plan to accept, or missing read-back evidence.
                            """))
                    .to("tack:decide?id=po-milestone-ready&lane=low-pass")
                .end();

        from("direct:po-focus-project-setup")
                .routeId("po-focus-project-setup")
                .choice()
                    .when(exchangeProperty("act.po-scope-gap.outcome").isEqualTo("SUCCEEDED"))
                        .to("direct:po-focus-refresh")
                    .otherwise()
                        .delay(20000)
                        .to("direct:po-focus-create-epic")
                .end();

        from("direct:po-focus-secondary")
                .routeId("po-focus-secondary")
                .to("direct:po-check-defects")
                .filter(exchangeProperty("act.po-check-defects.outcome").isEqualTo("NOOP"))
                    .to("direct:po-independent-work")
                .end();

        from("direct:po-independent-work")
                .routeId("po-independent-work")
                .choice()
                    .when(exchangeProperty("act.po-discovery.outcome").isNull())
                        .to("direct:po-focus-discovery")
                    .otherwise()
                        .to("direct:po-consider-work")
                .end();

        from("direct:po-consider-work")
                .routeId("po-consider-work")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Reassess your proposed secondary work after the Defect check.
                        Which independent contribution can you finish while delivery proceeds?
                        - experience: a merged implementation or live QA observation warrants
                          checking the owning Component and trying it. Before the first merge
                          skip cluster and guide work. No waiting for a teammate to send a URL.
                        - viability: challenge an unexamined risk or act on a Director counterexample.
                        - discovery: revisit the ranking with new evidence or an alternative.
                        - propose-epic: a ranked opportunity beyond this Epic merits a successor.
                          Name the user and the improvement that today's plan leaves out.
                        - wait: only an external change remains after your own checks. Name it.
                        A release blocks live evaluation only. Do not repeat a completed or unchanged investigation.
                        """))
                .to("tack:decide?id=po-capacity&choices=experience,discovery,viability,propose-epic,wait")
                .filter(exchangeProperty("decision.po-capacity.result").isNotEqualTo("propose-epic"))
                    .setHeader(TackHeaders.DECISION, body())
                .end()
                .toD("direct:po-focus-${exchangeProperty.decision.po-capacity.result}");

        from("direct:po-focus-wait")
                .routeId("po-focus-wait")
                .delay(120000)
                .to("direct:po-check-defects")
                .filter(exchangeProperty("act.po-check-defects.outcome").isEqualTo("NOOP"))
                    .to("direct:po-focus-refresh")
                .end();

        // Only the main delivery loop expands scope. An explicit acceptance subroutine stays bounded.
        from("direct:po-product-review")
                .routeId("po-product-review")
                .setHeader(TackHeaders.THOUGHT_PURPOSE, constant("""
                        Accepted outcome and observed limits, current vision, strongest next user outcome
                        and tradeoff, decision, next Epic and handoff if created. Preserve the project ID.
                        """))
                .to("tack:thought-enter?name=po-product-review&maxTokens=500")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Read the accepted Epic and any prospective Epic separately. Revisit the
                        ranked next outcome against what you and
                        QA actually experienced and any Director feedback. Which assumption changed?
                        Use that evidence to advance, replace or retire the proposal. Verify that no newer Epic is active.
                        Imagine the next regular user. Why would they return, struggle, abandon it or prefer
                        an alternative? Contrast two plausible improvements, including removing a limitation.
                        Weigh observed pain, breadth, value, cost and risk. Favor a substantial, testable
                        improvement over polish for its own sake. Preserve the mission's audience and constraints.
                        In Kaneo replace the outlook in place if priorities changed. Preserve its acceptance history.
                        Choose the strongest next outcome, its evidence and a measurable before/after journey.
                        Keep a small ranked set of alternatives. Retire weak or overlapping ideas.
                        A violated requirement is a gap to address on its owning Epic. Respect an
                        explicit stopping point. The first list of features alone does not set one.
                        Invest when a real improvement within scope can be tested independently.
                        Stop for user research when the choice genuinely depends on external evidence.
                        When returns diminish, say what evidence would justify resuming. Report your recommendation.
                        """))
                .to("tack:act?id=po-product-review&toolProfile=" + ProductOwnershipToolProfile.OUTLOOK_ID)
                .setHeader(TackHeaders.PROMPT, constant("""
                        Choose invest for a worthwhile, distinct user outcome within scope backed by experience
                        or a clear testable hypothesis. A functional MVP alone is no reason to stop an ongoing
                        product. A prepared to-do Epic still needs your investment decision.
                        Choose resume for existing in-progress work, unresolved acceptance or an incomplete
                        review. Choose rest for an explicitly bounded delivery or when remaining ideas lack
                        sufficient value. Never invest just to fill a queue or rest to dodge an open requirement.
                        """))
                .to("tack:decide?id=po-investment&choices=invest,resume,rest")
                .to("direct:po-after-review")
                .to("tack:thought-exit?name=po-product-review");

        from("direct:po-after-review")
                .routeId("po-after-review")
                .choice()
                    .when(exchangeProperty("decision.po-investment.result").isEqualTo("invest"))
                        .to("direct:po-next-increment")
                    .when(exchangeProperty("decision.po-investment.result").isEqualTo("rest"))
                        .to("direct:po-product-awareness")
                        .setProperty("productReviewComplete", constant("yes"))
                .end();

        from("direct:po-next-increment")
                .routeId("po-next-increment")
                .removeProperty("act.po-discovery.outcome")
                .removeProperty("act.po-viability.outcome")
                .removeProperty("act.po-walkthrough-target.outcome")
                .removeProperty("act.po-experience.outcome")
                .removeProperty("act.po-documentation.outcome")
                .setHeader(TackHeaders.PROMPT, constant("""
                        In the SAME project, list Epics first. Never start a second in-progress Epic.
                        Reuse the prepared Epic and its existing children for the chosen outcome.
                        If absent, create one PO-owned Epic with the epic label. Activate the selected
                        Epic in-progress with update_task_status. Keep the existing System,
                        services and contracts as the baseline. State what users can do today, why improving
                        it matters, and observable Given/When/Then examples for the new journey, failure or
                        recovery, and regression protection. Decide product ambiguities. Carry forward the
                        vision and a short ranked outlook. Leave accepted work closed and Story planning to PM.
                        Read back the new ticket, assignee, label and status. Give the exact ID and user outcome
                        for the team. If creation was ambiguous, recover by reading the project before retrying.
                        """))
                .to("tack:act?id=po-next-increment&toolProfile=" + ProductOwnershipToolProfile.NEW_EPIC_ID)
                .to("direct:po-product-awareness");
    }
}
