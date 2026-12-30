package us.nusun.tack.framework.routine;

import org.apache.camel.Exchange;
import us.nusun.tack.framework.inference.ActionEvidence;
import us.nusun.tack.framework.routine.ThoughtFrame.Receipt;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Pattern;

public class ThoughtStack {
    public static final String PROPERTY = "thoughtStack";
    private final List<ThoughtFrame> frames = new ArrayList<>();
    private final Map<String, List<DeferredObservation>> deferred = new HashMap<>();
    private int nextReference = 1;

    private static final int MAX_DEFERRED_PER_FRAME = 4;
    private static final int MAX_DEFERRED_CHARS = 4_096;

    private record DeferredObservation(String text, Function<String, Optional<Receipt>> lookup) {}

    private static final Pattern SECRET_LABEL = Pattern.compile(
            "(?i)token|secret|password|credential|cookie|bearer|api[ _-]?key|private[ _-]?key");
    private static final Pattern SECRET_VALUE = Pattern.compile(
            "(?i)^(eyJ[\\w-]+\\.[\\w-]+\\.|gh[pousr]_|github_pat_|sk-|AKIA)|[?]|://[^/]+@");

    static ThoughtStack on(Exchange exchange) {
        ThoughtStack stack = exchange.getProperty(PROPERTY, ThoughtStack.class);
        if (stack == null) {
            stack = new ThoughtStack();
            exchange.setProperty(PROPERTY, stack);
        }
        return stack;
    }

    public void push(ThoughtFrame frame) {
        frames.add(frame);
        for (var entry : frame.identifiers()) {
            nextReference = Math.max(nextReference, entry.reference() + 1);
        }
    }

    public ThoughtFrame pop() {
        if (frames.isEmpty()) {
            throw new IllegalStateException("Cannot pop an empty ThoughtStack");
        }
        ThoughtFrame frame = frames.removeLast();
        deferred.remove(frame.id());
        return frame;
    }

    public List<ThoughtFrame> frames() {
        return List.copyOf(frames);
    }

    public ThoughtFrame leaf() {
        if (frames.isEmpty()) {
            return null;
        }
        return frames.getLast();
    }

    public ThoughtFrame parentOfLeaf() {
        if (frames.size() < 2) {
            return null;
        }
        return frames.get(frames.size() - 2);
    }

    public ThoughtFrame rewrite(String id, String content) {
        return rewrite(id, content, Instant.now());
    }

    public ThoughtFrame rewrite(String id, String content, Instant updatedAt) {
        for (int i = 0; i < frames.size(); i++) {
            ThoughtFrame frame = frames.get(i);
            if (frame.id().equals(id)) {
                ThoughtFrame rewritten = new ThoughtBudget(frame, frames.subList(0, i), null)
                        .finish(content, updatedAt, 0);
                frames.set(i, rewritten);
                return rewritten;
            }
        }
        throw new IllegalArgumentException("Unknown ThoughtFrame id: " + id);
    }

    void deferAct(ThoughtFrame frame, String actId, String observations, ActionEvidence evidence) {
        defer(frame, new DeferredObservation("Act " + actId + " already ran. Observations:\n" + observations,
                value -> verified(evidence, value)));
    }

    void deferConsolidation(ThoughtFrame parent, ThoughtFrame child) {
        String references = String.join("\n", child.identifiers().stream().map(ThoughtFrame.Identifier::display).toList());
        var observations = deferred.getOrDefault(child.id(), List.of());
        for (var observation : observations) {
            defer(parent, observation);
        }
        defer(parent, new DeferredObservation("Exited thought " + child.name() + " (consolidation deferred):\n"
                + references + "\n" + child.content(),
                value -> child.identifiers().stream().filter(entry -> entry.value().equals(value))
                        .map(ThoughtFrame.Identifier::receipt).findFirst()));
        pop();
    }

    boolean hasDeferred(ThoughtFrame frame) {
        return deferred.containsKey(frame.id());
    }

    String deferredContext() {
        return String.join("\n\n", frames.stream().flatMap(frame -> deferred.getOrDefault(frame.id(), List.of()).stream())
                .map(DeferredObservation::text).toList());
    }

    private void defer(ThoughtFrame frame, DeferredObservation observation) {
        var observations = deferred.computeIfAbsent(frame.id(), ignored -> new ArrayList<>());
        boolean overflow = observations.size() == MAX_DEFERRED_PER_FRAME;
        if (overflow) {
            observations.removeFirst();
        }
        observations.add(new DeferredObservation(
                (overflow ? "Older unsynthesized observations omitted. Recheck uncertain external state.\n" : "")
                        + clamp(observation.text(), MAX_DEFERRED_CHARS),
                observation.lookup()));
    }

    private static Optional<Receipt> verified(ActionEvidence evidence, String value) {
        return evidence.locatorSource(value).map(source -> new Receipt(value, source));
    }

    ThoughtFrame synthesize(ThoughtFrame leaf, ActSynthesisResult result, ActionEvidence evidence, Instant updatedAt) {
        var budget = new ThoughtBudget(leaf, frames.subList(0, frames.size() - 1), result.invalidateIdentifiers());
        int rejected = 0;
        List<ActSynthesisResult.IdentifierCandidate> proposals = result.identifiers() == null
                ? List.of() : result.identifiers();
        for (var candidate : proposals) {
            if (candidate == null || !safeIdentifier(candidate.label(), candidate.value())) {
                rejected++;
                continue;
            }
            String value = candidate.value();
            var receipt = evidence.numberedLink(value)
                    .map(link -> new Receipt(link.value(), link.source()))
                    .or(() -> verified(evidence, value))
                    .or(() -> deferred.getOrDefault(leaf.id(), List.of()).stream()
                            .flatMap(observation -> observation.lookup().apply(value).stream()).findFirst());
            if (receipt.isEmpty() || !safeIdentifier(candidate.label(), receipt.get().value())) {
                rejected++;
                continue;
            }
            if (budget.capture(nextReference, candidate.label().strip(), receipt.get())) {
                nextReference++;
            }
        }
        ThoughtFrame updated = budget.finish(result.content(), updatedAt, rejected);
        frames.set(frames.size() - 1, updated);
        deferred.remove(leaf.id());
        return updated;
    }

    private static boolean safeIdentifier(String label, String value) {
        return label != null && value != null && !label.isBlank()
                && label.matches("[^\\p{Cntrl}]{1,80}") && value.length() <= 256
                && !SECRET_LABEL.matcher(label).find() && !SECRET_VALUE.matcher(value).find();
    }

    ThoughtFrame consolidate(ThoughtFrame parent, ThoughtFrame child, String content,
                             List<Integer> invalidateParent, List<Integer> excludeChild, Instant updatedAt) {
        var budget = new ThoughtBudget(parent, frames.subList(0, frames.size() - 2), invalidateParent);
        budget.inherit(child, excludeChild);
        ThoughtFrame updated = budget.finish(content, updatedAt, 0);
        frames.set(frames.size() - 2, updated);
        for (var observation : deferred.getOrDefault(child.id(), List.of())) {
            defer(parent, observation);
        }
        pop();
        return updated;
    }

    private static String clamp(String value, int maxChars) {
        if (value == null) {
            return "";
        }
        if (value.length() <= maxChars) {
            return value.strip();
        }
        String suffix = " [truncated]";
        if (maxChars < suffix.length()) {
            return value.substring(0, maxChars).strip();
        }
        return value.substring(0, maxChars - suffix.length()).strip() + suffix;
    }
}
