package us.nusun.tack.example.routine;

import jakarta.enterprise.context.ApplicationScoped;
import org.apache.camel.builder.RouteBuilder;
import us.nusun.tack.example.tool.ContractFirstScope;
import us.nusun.tack.example.tool.ProductOwnershipToolProfile;
import us.nusun.tack.example.tool.TeamChatToolProfile;
import us.nusun.tack.example.tool.WorkspaceReadonlyToolProfile;
import us.nusun.tack.framework.routine.RoutineProvider;
import us.nusun.tack.framework.inference.LlmPassType;
import us.nusun.tack.framework.routine.RoutineDefinition;
import us.nusun.tack.framework.routine.TackHeaders;

import java.util.List;


@ApplicationScoped
public class ProductOwnerRoutine extends RouteBuilder implements RoutineProvider {
    public static final String ID = "software-team/product-owner";

    private final ContractFirstScope platformScope;

    public ProductOwnerRoutine(ContractFirstScope platformScope) {
        this.platformScope = platformScope;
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
                .setProperty("cfIdpAnchor", method(platformScope, "anchor"))
                .setProperty("decision.product-owner-mission-complete.result", constant("no"))
                .loopDoWhile(exchangeProperty("decision.product-owner-mission-complete.result").isNotEqualTo("yes"))
                    .to("direct:po-orientation")
                    .setHeader(TackHeaders.PROMPT, constant("""
                            Choose exactly one highest-value Product Owner focus.
                            - defect-triage: a QA-created planned defect needs product validation, Epic association,
                              priority, or rejection with clarified test intent.
                            - acceptance: one in-progress Epic has implementation and QA evidence sufficient for a product
                              acceptance decision.
                            - refine-epic: a verified Kaneo Epic ticket needs ownership, clarified Gherkin, priority or a
                              lifecycle change. Choose this for a product-ready Epic still in planned. Move it to to-do so
                              delivery can start, even while repositories or staffing are pending.
                            - create-epic: a required mission outcome is uncovered by Kaneo Epics. When the verified project has
                              no Epic tasks, choose create-epic. An outline in thought or chat is not a Kaneo Epic.
                            - qa-feedback: QA, DEV or ARCH raised an unresolved product question, or accepted scope,
                              shipped behavior and test intent disagree. A chat answer alone does not settle a product conflict.
                            - viability: evidence suggests product scope/value or mission interpretation needs Director input.
                            - coordination: another fresh product question needs a concise response.
                            - complete: all required mission outcomes are represented by epic tasks, every
                              required Epic is accepted and done, and no unresolved product judgment, acceptance-blocking
                              defect, or viability question remains.
                            - wait: the mission is not complete and none of the other focuses is useful now.
                            Resolve a concrete product conflict before accepting the affected Epic, creating scope or waiting.
                            Normally keep 2–3 Epics active. Wait when product-ready Epics have reached to-do or later and
                            the only remaining gaps are delivery or QA evidence.
                            """))
                    .to("tack:decide?id=po-focus&choices=defect-triage,acceptance,refine-epic,create-epic,qa-feedback,viability,coordination,complete,wait")
                    .filter(exchangeProperty("decision.po-focus.result").in("acceptance", "refine-epic", "create-epic", "qa-feedback", "coordination"))
                        .setHeader(TackHeaders.DECISION, body())
                    .end()
                    .toD("direct:po-focus-${exchangeProperty.decision.po-focus.result}")
                .end()
                .end()
                .to("tack:thought-exit?name=po-root");

        from("direct:po-orientation")
                .routeId("po-orientation")
                .setHeader(TackHeaders.PROMPT, simple("""
                        When supplied, verify project slug "${exchangeProperty.cfIdpAnchor}" in Kaneo before
                        evaluating Epic coverage. Use the same exact channel name in Mattermost.
                        Check a small page of recent mission-channel messages for questions about intended behavior or
                        conflicting acceptance, implementation or tests. Revisit unresolved threads in thought. Read the
                        relevant replies and affected Epic. When a linked PR is offered as a resolution, check what it
                        actually changed.
                        Report unanswered decisions with their source and conflicting requirements, even when delivery is blocked.
                        Use known Epic locators, small PO queue pages or one planned Defect to check other product work.
                        Compare the mission's required outcomes with known Epic coverage. For a suspected gap, check likely
                        existing matches. Report each relevant Epic's exact ticket and status. Identify a product-ready Epic
                        still in planned as an actionable promotion. Incomplete inventory leaves coverage unknown.
                        Report optional ideas separately.
                        """))
                .to("tack:act?id=po-orientation&toolProfile=" + WorkspaceReadonlyToolProfile.ID);

        from("direct:po-focus-refine-epic")
                .routeId("po-focus-refine-epic")
                .setHeader(TackHeaders.THOUGHT_PURPOSE, constant("""
                        Selected Epic, exact locator, Gherkin acceptance, priority, readiness and next product decision.
                        """))
                .to("tack:thought-enter?name=po-epic-work-focus&maxTokens=500")
                .to("direct:po-epic-definition")
                .to("direct:po-product-awareness")
                .to("tack:thought-exit?name=po-epic-work-focus");

        from("direct:po-epic-definition")
                .routeId("po-epic-definition")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Refine the selected Epic's ownership, priority or Given/When/Then acceptance. If a partially
                        filed Epic matches the mission and has no epic label, attach it with create_label (epic, #7c3aed)
                        on the existing task, verify the label, and retain its ticket. An empty queue filtered by epic does
                        not rule out a partially filed Epic. Check its exact ticket or search for its known title.
                        Promote product-ready planned Epics to to-do independently of delivery preparation. Activate within the shallow active
                        set when an assigned, executable first Story is to-do, in-progress, in-review, or done and
                        downstream capacity supports delivery.
                        Refine to-do Epics while the active set is full. A defect-driven reopen can exceed the active target.
                        If the selected Epic needs no action, report the evidence and yield. PM owns Story decomposition.
                        """))
                .to("tack:act?id=po-epic-work&toolProfile=" + ProductOwnershipToolProfile.EPIC_WORK_ID);

        from("direct:po-focus-create-epic")
                .routeId("po-focus-create-epic")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Verify that the selected required mission outcome lacks coverage. Search likely existing Epic titles
                        and verify their Gherkin. Reuse overlapping and partially created work. If coverage remains unknown, record
                        what needs checking. Create one Epic only for a verified gap in required behavior. Define observable
                        Given/When/Then acceptance and assign yourself. If product-ready, create it in to-do and attach the
                        epic label. Use planned when there is a concrete unresolved product question. Before ending, verify
                        the task, label, assignee and status. A verified Kaneo project is sufficient for ready product work
                        while repository provisioning, channel access and delivery staffing are pending.
                        Leave optional enhancements out.
                        """))
                .to("tack:act?id=po-scope-gap&toolProfile=" + ProductOwnershipToolProfile.NEW_EPIC_ID)
                .to("direct:po-product-awareness");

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
                .to("direct:po-product-awareness")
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
                .to("direct:po-product-awareness")
                .to("tack:thought-exit?name=po-acceptance-focus");

        from("direct:po-epic-acceptance")
                .routeId("po-epic-acceptance")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Accept the selected in-progress Epic only when current QA evidence demonstrates its Gherkin, required Story
                        and Test children are done, and validated acceptance-blocking Defects are resolved with passing evidence.
                        Read subtask relations and the recorded product disposition. Deferred nonblocking Defects may remain
                        planned. Merge evidence, unrelated passes, and failed or blocked retests leave behavior unproven.
                        If evidence is insufficient, leave the Epic
                        in-progress and record the exact gap. Otherwise record acceptance evidence and move it to done.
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
                .to("tack:act?id=po-qa-feedback&toolProfile=" + ProductOwnershipToolProfile.ID)
                .to("direct:po-product-awareness");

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

        from("direct:po-focus-wait")
                .routeId("po-focus-wait")
                .delay(120000);
    }
}
