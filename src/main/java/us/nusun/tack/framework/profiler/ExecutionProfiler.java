package us.nusun.tack.framework.profiler;

import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import io.micrometer.core.instrument.Timer;
import io.micrometer.prometheus.PrometheusMeterRegistry;
import jakarta.inject.Singleton;
import org.apache.camel.Exchange;
import org.slf4j.LoggerFactory;
import us.nusun.tack.framework.inference.LlmJobEnvelope;
import us.nusun.tack.framework.run.AgentRun;

import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** Timers own counts. Secondary counters describe subsets of those same executions. */
@Singleton
public class ExecutionProfiler {
    private static final Set<String> OUTCOMES = Set.of("SUCCEEDED", "PARTIAL", "BLOCKED", "NOOP", "FAILED");
    private static final Duration[] LATENCIES = {Duration.ofMillis(1), Duration.ofMillis(5), Duration.ofMillis(20),
            Duration.ofMillis(50), Duration.ofMillis(100), Duration.ofMillis(250), Duration.ofMillis(500),
            Duration.ofSeconds(1), Duration.ofSeconds(2), Duration.ofSeconds(5), Duration.ofSeconds(10),
            Duration.ofSeconds(20), Duration.ofMinutes(1), Duration.ofMinutes(2), Duration.ofMinutes(5),
            Duration.ofMinutes(10), Duration.ofMinutes(30)};
    private static final AtomicBoolean WARNED = new AtomicBoolean();
    private final MeterRegistry registry;

    // The composite registry can still be empty when Camel starts processing routes.
    public ExecutionProfiler(PrometheusMeterRegistry registry) {
        this.registry = registry;
    }

    // A metrics export or registration failure must never change a route or retry a tool.
    static void observe(Runnable observation) {
        try {
            observation.run();
        } catch (RuntimeException e) {
            if (WARNED.compareAndSet(false, true)) {
                LoggerFactory.getLogger(ExecutionProfiler.class).warn("Profiler observation skipped ({})", e.getClass().getSimpleName());
            }
        }
    }

    static void duration(MeterRegistry registry, String name, Tags tags, long nanos) {
        Timer.builder(name).tags(tags).serviceLevelObjectives(LATENCIES).register(registry)
                .record(nanos, TimeUnit.NANOSECONDS);
    }

    static Tags step(String persona, String routine, String primitive, String id) {
        return Tags.of("persona", persona, "routine", routine, "primitive", primitive, "step", id);
    }

    private static Tags current(AgentRun run) {
        return step(run.personaId(), run.routineId(), run.currentPrimitive(), run.currentId());
    }

    public void finished(AgentRun run, String primitive, String id, long nanos, boolean completed) {
        finished(run, primitive, id, nanos, completed, false);
    }

    public void finished(AgentRun run, String primitive, String id, long nanos, boolean completed, boolean exhausted) {
        if (run == null || id == null) return;
        observe(() -> {
            Tags tags = step(run.personaId(), run.routineId(), primitive, id);
            duration(registry, "tack.step.duration", tags, nanos);
            // Partition exits on one counter family without multiplying the timer's histogram buckets.
            registry.counter("tack.step.exits", tags.and("reason", exhausted ? "budget" : "other")).increment();
            if (!completed) registry.counter("tack.step.failures", tags).increment();
        });
    }

    public void reported(AgentRun run, String result, Double confidence) {
        observe(() -> {
            // Decisions have already passed their configured choice check.
            if (result == null || ("act".equals(run.currentPrimitive()) && !OUTCOMES.contains(result))) return;
            var tags = current(run);
            registry.counter("tack.step.results", tags.and("result", result)).increment();
            if (confidence != null && Double.isFinite(confidence) && confidence >= 0 && confidence <= 1) {
                DistributionSummary.builder("tack.step.confidence").tags(tags)
                        .serviceLevelObjectives(0.25, 0.5, 0.75, 0.9, 0.95, 1).register(registry).record(confidence);
            }
        });
    }

    public void interrupted(AgentRun run, boolean budget) {
        observe(() -> registry.counter("tack.step.interruptions",
                current(run).and("reason", budget ? "budget" : "other")).increment());
    }

    public void deferred(AgentRun run) {
        observe(() -> registry.counter("tack.step.deferred", current(run)).increment());
    }

    /** The worker owns this immutable binding only after winning the job claim. */
    public void claimed(Exchange exchange, LlmJobEnvelope job, Long queueMs) {
        Map<String, Object> meta = job.metadata();
        if (!(meta.get("routineId") instanceof String routine)
                || !(meta.get("personaId") instanceof String persona)
                || !(meta.get("primitive") instanceof String primitive)
                || !(meta.get("primitiveId") instanceof String id)) return;
        observe(() -> {
            var tags = step(persona, routine, primitive, id);
            var inference = tags.and("lane", job.laneId(), "model", (String) meta.getOrDefault("model", "default"),
                    "pass", job.passType().name());
            var tools = tags.and("profile", (String) meta.getOrDefault("toolProfile", "none"));
            exchange.setProperty(PassMetrics.class.getName(), new PassMetrics(registry, inference, tools));
            if (queueMs != null) registry.timer("tack.inference.queue", inference).record(queueMs, TimeUnit.MILLISECONDS);
        });
    }
}
