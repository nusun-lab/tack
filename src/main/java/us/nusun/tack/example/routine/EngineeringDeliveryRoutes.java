package us.nusun.tack.example.routine;

import jakarta.enterprise.context.ApplicationScoped;
import org.apache.camel.builder.RouteBuilder;
import us.nusun.tack.example.tool.EngineeringWorkToolProfile;
import us.nusun.tack.framework.routine.TackHeaders;

import static org.apache.camel.builder.PredicateBuilder.and;

/** Shared by the Developer and Architect for changes assigned to their own account. */
@ApplicationScoped
public class EngineeringDeliveryRoutes extends RouteBuilder {
    @Override
    public void configure() {
        from("direct:engineering-diagnose")
                .routeId("engineering-diagnose")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Investigate one observed failure. Treat proposed causes as hypotheses.
                        Check the exact request, expected result and served revision. Use the
                        TaskRun results and ready Pod even if another activity lacked cluster tools.
                        Repeat a safe probe once or use existing evidence for a state change.
                        Check content and effects even on HTTP success. If pods_log is available,
                        inspect only the relevant application's recent errors. Never copy sensitive data.
                        Trace the actual inputs through the deployed code, including error paths and
                        service responses. If logs are unavailable or inconclusive, reproduce locally
                        at the matching revision with a realistic fixture. Preserve pending edits.
                        Report the failing boundary, evidence, uncertainty and next discriminating
                        test. SUCCEEDED means a concrete repair or failing regression is identified.
                        Otherwise name the unresolved check. No edits, rebuild requests or status changes.
                        """))
                .to("tack:act?id=engineering-diagnosis&toolProfile=" + EngineeringWorkToolProfile.DIAGNOSIS);

        from("direct:engineering-reconcile-assignment")
                .routeId("engineering-reconcile-assignment")
                .setHeader(TackHeaders.PROMPT, constant("""
                        Use whoami and list_tasks with this projectId, your assigneeId and in-review.
                        Prioritize an outstanding merged assignment over PRs awaiting review.
                        Check the last pending build first, including a predecessor superseded
                        by a newer rollout. Include a Done Story only for new failure evidence.
                        Confirm get_task matches your account and project. No match means NOOP now,
                        before any comment, PR or deployment lookup. Merging a teammate's PR never
                        transfers their assignment. For your ticket, verify the exact PR.
                        An open PR awaiting review or unchanged release dependency warrants NOOP
                        only if no other assignment is ready. For a merged Story, carry forward any
                        reported failure against its criteria. A request to wait for QA or PO cannot
                        replace your own check. A release receipt alone still needs a live check.
                        For requested changes or an unmerged closure, record the feedback, return
                        the ticket to in-progress and report BLOCKED for repair.
                        For a merge, check the matching Component PipelineRun once. If absent,
                        running or rolling out, leave in-review and return PARTIAL with the merge
                        and pending build or rollout. A PR receipt cannot verify delivery. Never
                        poll within this check. A failed build needs a single comment naming run,
                        revision and failed step. Move the ticket to in-progress, verify it and
                        report BLOCKED for repair.
                        Match clone COMMIT to the merge or a later main containing it. Verify
                        IMAGE_DIGEST against a current ready Pod. Take the HTTPS Route from the
                        cluster. Restrict file reads to a missing namespace, contract pin or entry point.
                        For SUCCEEDED start the summary with projectId, taskId and ticket from
                        get_task. Include criteria, PR, merge, build, commit,
                        namespace, ready Pod, digest, URL and exact interaction to try. For a
                        non-service change identify the integrated evidence instead. Missing proof
                        is BLOCKED. Leave behavior, diagnosis and closure to the next activities.
                        """))
                .to("tack:act?id=engineering-story-reconcile&toolProfile=" + EngineeringWorkToolProfile.RECONCILE)
                .filter(and(exchangeProperty("act.engineering-story-reconcile.interrupted").isNotEqualTo(true),
                        exchangeProperty("act.engineering-story-reconcile.outcome").isEqualTo("SUCCEEDED")))
                    .to("direct:engineering-live-check")
                .end();

        from("direct:engineering-live-check")
                .routeId("engineering-live-check")
                .setHeader(TackHeaders.PROMPT, simple("""
                        Release handoff: ${exchangeProperty.act.engineering-story-reconcile.summary}
                        Use get_task with the handoff's opaque taskId. On a missing or
                        mismatched assignment return BLOCKED immediately.
                        Confirm Pod and digest with pods_get. Use the handoff for source and build
                        identity. Exercise the running application outside local checkouts.
                        A changed release or missing prerequisite is BLOCKED. For a non-service
                        change report the integrated evidence instead.
                        Run your own check before QA retest. Use the sandbox and unique inputs.
                        For assigned screens start in a phone browser. Missing promised
                        controls are a mismatch even if the API works. Check an API alone
                        when a separate Story owns the screen. For a state change verify
                        its observable consequence through a fresh public read where available.
                        Match the unique input and expected viewer. A write response alone leaves
                        read-back unproven. Stop on the first mismatch.
                        Report ticket, revision, URL, action, expectation, observation and untested
                        criteria. Reproducing a failure completes the check. Leave diagnosis to repair.
                        """))
                .to("tack:act?id=engineering-live-check&toolProfile=" + EngineeringWorkToolProfile.LIVE)
                .filter(and(exchangeProperty("act.engineering-live-check.interrupted").isNotEqualTo(true),
                        exchangeProperty("act.engineering-live-check.outcome").in("SUCCEEDED", "PARTIAL")))
                    .to("direct:engineering-live-result")
                .end();

        from("direct:engineering-live-result")
                .routeId("engineering-live-result")
                .setHeader(TackHeaders.PROMPT, simple("""
                        Release handoff: ${exchangeProperty.act.engineering-story-reconcile.summary}
                        Live observation: ${exchangeProperty.act.engineering-live-check.summary}
                        Use these reports to focus on one assignment. Verify get_task, owner,
                        project, status and criteria. Stop on mismatched tickets or stale evidence.
                        Record the PR, merge, build, ready image and observed behavior once.
                        If a promised interaction is still unbuilt, return the Story to in-progress.
                        Name the unfinished criterion and owning Component or missing source.
                        For a reproduced mismatch record URL, action, expected and actual result and
                        return it to in-progress for repair. If only proof is missing, name the next check.
                        HTTP tests with a simulated service cannot establish a browser journey.
                        When the release meets every criterion of this Story, move it to
                        done now, independently of other Stories, Tests or Epic acceptance. For a verified
                        merged Defect return it to in-progress for QA retest. QA owns Defect closure.
                        Read back any change. Leave coding and further investigation to implementation.
                        """))
                .to("tack:act?id=engineering-live-result&toolProfile=" + EngineeringWorkToolProfile.HANDOFF);
    }
}
