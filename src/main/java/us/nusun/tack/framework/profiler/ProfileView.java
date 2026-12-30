package us.nusun.tack.framework.profiler;

import io.micrometer.prometheus.PrometheusMeterRegistry;
import jakarta.inject.Named;
import jakarta.inject.Singleton;
import org.apache.camel.Header;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** One allowlist and one wire format for the local registry and Prometheus range deltas. */
@Singleton
@Named("profileView")
public class ProfileView {
    static final Set<String> SERIES = Set.of(
            "tack_step_duration_seconds_count", "tack_step_duration_seconds_sum", "tack_step_duration_seconds_bucket",
            "tack_step_exits_total", "tack_step_failures_total", "tack_step_results_total", "tack_step_interruptions_total", "tack_step_deferred_total",
            "tack_step_confidence_count", "tack_step_confidence_sum", "tack_step_confidence_bucket",
            "tack_tool_duration_seconds_count", "tack_tool_duration_seconds_sum", "tack_tool_duration_seconds_bucket",
            "tack_tool_proposals_total", "tack_tool_rejections_total", "tack_tool_failures_total", "tack_tool_bytes_total",
            "tack_persona_time_seconds_count", "tack_persona_time_seconds_sum",
            "tack_inference_queue_seconds_count", "tack_inference_queue_seconds_sum",
            "tack_model_tokens_total", "tack_model_unmetered_total", "tack_model_calls_total", "tack_model_responses_total");
    static final List<String> LABELS = List.of("persona", "routine", "primitive", "step", "profile", "server", "tool",
            "lane", "model", "pass", "result", "finish", "reason", "direction", "phase", "le");

    public record Sample(String metric, Map<String, String> labels, double value) {}
    public record View(long at, long start, List<Sample> samples, List<RunTimeline.Period> periods, boolean history, String error) {}

    private final long start = ManagementFactory.getRuntimeMXBean().getStartTime();
    private final PrometheusMeterRegistry registry;
    private final RunTimeline timeline;
    private final ProfileHistory history;

    public ProfileView(PrometheusMeterRegistry registry, RunTimeline timeline, ProfileHistory history) {
        this.registry = registry;
        this.timeline = timeline;
        this.history = history;
    }

    public View view(@Header("window") String window) {
        long now = System.currentTimeMillis();
        if (window != null && !window.equals("process")) {
            if (!history.enabled() || !ProfileHistory.WINDOWS.contains(window)) {
                return new View(now, start, List.of(), List.of(), history.enabled(), "Unavailable observation window");
            }
            try {
                return new View(now, start, history.read(window), List.of(), true, null);
            } catch (Exception unavailable) {
                if (unavailable instanceof InterruptedException) Thread.currentThread().interrupt();
                return new View(now, start, List.of(), List.of(), true, "Monitoring query failed. Check the configured source and access.");
            }
        }
        var samples = new ArrayList<Sample>();
        collect(samples, false);
        // Only the phase timers need an atomic read with the live intervals.
        synchronized (timeline) {
            collect(samples, true);
            return new View(System.currentTimeMillis(), start, samples, timeline.periods(), history.enabled(), null);
        }
    }

    private void collect(List<Sample> samples, boolean phases) {
        var families = registry.getPrometheusRegistry().filteredMetricFamilySamples(name ->
                SERIES.contains(name) && phases == name.startsWith("tack_persona_"));
        while (families.hasMoreElements()) {
            for (var point : families.nextElement().samples) {
                if (!SERIES.contains(point.name) || !Double.isFinite(point.value)) continue;
                var labels = new LinkedHashMap<String, String>();
                for (int i = 0; i < point.labelNames.size(); i++) {
                    String name = point.labelNames.get(i);
                    if (LABELS.contains(name)) labels.put(name, point.labelValues.get(i));
                }
                samples.add(new Sample(point.name, labels, point.value));
            }
        }
    }
}
