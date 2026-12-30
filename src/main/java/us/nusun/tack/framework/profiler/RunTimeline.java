package us.nusun.tack.framework.profiler;

import io.micrometer.core.instrument.Clock;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.prometheus.PrometheusMeterRegistry;
import jakarta.inject.Singleton;
import org.apache.camel.AsyncCallback;
import org.apache.camel.CamelContext;
import org.apache.camel.Exchange;
import org.apache.camel.NamedNode;
import org.apache.camel.Processor;
import org.apache.camel.Route;
import org.apache.camel.model.DelayDefinition;
import org.apache.camel.model.ProcessorDefinitionHelper;
import org.apache.camel.model.RouteDefinition;
import org.apache.camel.processor.Delayer;
import org.apache.camel.spi.InterceptStrategy;
import org.apache.camel.support.AsyncProcessorConverterHelper;
import org.apache.camel.support.LifecycleStrategySupport;
import org.apache.camel.support.processor.DelegateAsyncProcessor;
import us.nusun.tack.framework.run.AgentRun;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static us.nusun.tack.framework.profiler.ExecutionProfiler.observe;

/** One open interval per run. The ring holds display data only, never totals. */
@Singleton
public class RunTimeline extends LifecycleStrategySupport implements InterceptStrategy {
    private static final int LIMIT = 2048;
    private final MeterRegistry registry;
    private final Clock clock;
    private final Map<String, Open> active = new HashMap<>();
    private final ArrayDeque<Period> history = new ArrayDeque<>();

    private record Open(long start, long nanos, String phase, String persona, String routine) {
        Period until(long now, boolean live) {
            return new Period(persona, routine, phase, start, start + TimeUnit.NANOSECONDS.toMillis(now - nanos), live);
        }
    }

    public record Period(String persona, String routine, String phase, long start, long end, boolean live) {}

    public RunTimeline(PrometheusMeterRegistry registry) {
        this.registry = registry;
        this.clock = registry.config().clock();
    }

    // Camel reifies some nested EIPs through their parent, so scope interception to routes with delays.
    @Override
    public void onRouteContextCreate(Route route) {
        if (route.getRoute() instanceof RouteDefinition definition
                && ProcessorDefinitionHelper.findFirstTypeInOutputs(definition.getOutputs(), DelayDefinition.class) != null) {
            route.getInterceptStrategies().add(this);
        }
    }

    public void start(AgentRun run) {
        observe(() -> transition(run, null, "execution"));
    }

    public void finish(AgentRun run) {
        if (run != null) observe(() -> transition(run, null, null));
    }

    private synchronized void transition(AgentRun run, String expected, String next) {
        var previous = active.get(run.id());
        if (expected != null && (previous == null || !previous.phase.equals(expected))) return;
        long now = clock.monotonicTime();
        if (next == null) active.remove(run.id());
        else active.put(run.id(), new Open(clock.wallTime(), now, next, run.personaId(), run.routineId()));
        if (previous != null) {
            if (history.size() == LIMIT) history.removeFirst();
            history.addLast(previous.until(now, false));
            registry.timer("tack.persona.time", "persona", previous.persona, "routine", previous.routine,
                    "phase", previous.phase).record(now - previous.nanos, TimeUnit.NANOSECONDS);
        }
    }

    public synchronized List<Period> periods() {
        var periods = new ArrayList<>(history);
        long now = clock.monotonicTime();
        for (var current : active.values()) periods.add(current.until(now, true));
        return periods;
    }

    /** Live Mission cards only. Run IDs stay out of timers and retained periods. */
    public synchronized Map<String, Long> sleepMillisByRun() {
        long now = clock.monotonicTime();
        Map<String, Long> sleeping = new HashMap<>();
        active.forEach((id, period) -> {
            if ("sleep".equals(period.phase)) {
                sleeping.put(id, TimeUnit.NANOSECONDS.toMillis(now - period.nanos));
            }
        });
        return sleeping;
    }

    @Override
    public Processor wrapProcessorInInterceptors(CamelContext context, NamedNode node, Processor target, Processor next) {
        if (!(node instanceof DelayDefinition) || !(target instanceof Delayer delay)) {
            return AsyncProcessorConverterHelper.convert(target);
        }

        // Camel's delay can enclose other processors. End sleep at the first child, before it runs.
        if (delay.getProcessor() != null) {
            delay.setProcessor(new DelegateAsyncProcessor(delay.getProcessor()) {
                @Override public boolean process(Exchange exchange, AsyncCallback callback) {
                    endDelay(exchange);
                    return super.process(exchange, callback);
                }
            });
        }
        return new DelegateAsyncProcessor(delay) {
            @Override public boolean process(Exchange exchange, AsyncCallback callback) {
                AgentRun run = exchange.getProperty("agentRun", AgentRun.class);
                if (run != null) observe(() -> transition(run, "execution", "sleep"));
                return super.process(exchange, sync -> {
                    // A failed/interrupted delay may skip the child.
                    endDelay(exchange);
                    callback.done(sync);
                });
            }
        };
    }

    private void endDelay(Exchange exchange) {
        AgentRun run = exchange.getProperty("agentRun", AgentRun.class);
        if (run != null) observe(() -> transition(run, "sleep", "execution"));
    }
}
