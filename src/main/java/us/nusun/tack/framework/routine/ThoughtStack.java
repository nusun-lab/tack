package us.nusun.tack.framework.routine;

import org.apache.camel.Exchange;
import us.nusun.tack.framework.inference.ActionEvidence;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Predicate;
import java.util.regex.Pattern;

public class ThoughtStack {
    public static final String PROPERTY = "thoughtStack";
    private final List<ThoughtFrame> frames = new ArrayList<>();
    private final Map<String, List<DeferredObservation>> deferred = new HashMap<>();
    private int nextReference = 1;

    private static final int MAX_DEFERRED_PER_FRAME = 4;
    private static final int MAX_DEFERRED_CHARS = 4_096;

    private record DeferredObservation(String text, Predicate<String> verifies) {}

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
                ThoughtFrame rewritten = updated(frame, content, frame.identifiers(), updatedAt);
                frames.set(i, rewritten);
                return rewritten;
            }
        }
        throw new IllegalArgumentException("Unknown ThoughtFrame id: " + id);
    }

    void deferAct(ThoughtFrame frame, String actId, String observations, ActionEvidence evidence) {
        defer(frame, new DeferredObservation("Act " + actId + " already ran. Observations:\n" + observations,
                evidence::containsLocator));
    }

    void deferConsolidation(ThoughtFrame parent, ThoughtFrame child) {
        String references = String.join("\n", child.identifiers().stream().map(ThoughtFrame.Identifier::display).toList());
        var observations = deferred.getOrDefault(child.id(), List.of());
        for (var observation : observations) {
            defer(parent, observation);
        }
        defer(parent, new DeferredObservation("Exited thought " + child.name() + " (consolidation deferred):\n"
                + references + "\n" + child.content(),
                value -> child.identifiers().stream().anyMatch(entry -> entry.value().equals(value))));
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
                observation.verifies()));
    }

    ThoughtFrame synthesize(ThoughtFrame leaf, ActSynthesisResult result, ActionEvidence evidence, Instant updatedAt) {
        var entries = surviving(leaf, result.invalidateIdentifiers());
        int excluded = leaf.identifiers().size() - entries.size();
        int rejected = 0;
        for (var reference : evidence.nativeReferences()) {
            if (safeIdentifier(reference.field(), reference.value())) {
                retain(leaf, entries, new ThoughtFrame.Identifier(nextReference, reference.field(),
                        reference.value(), reference.source()));
            }
        }
        for (var candidate : orEmpty(result.identifiers())) {
            if (candidate == null || !safeIdentifier(candidate.label(), candidate.value())) {
                rejected++;
                continue;
            }
            var source = evidence.locatorSource(candidate.value());
            if (source.isEmpty() && deferred.getOrDefault(leaf.id(), List.of()).stream()
                    .noneMatch(observation -> observation.verifies().test(candidate.value()))) {
                rejected++;
                continue;
            }
            // Preserve the tool provenance on canonical links captured above.
            if (entries.stream().noneMatch(entry -> entry.value().equals(candidate.value())
                    && Objects.equals(entry.source(), source.orElse(null)))) {
                if (!retain(leaf, entries, new ThoughtFrame.Identifier(nextReference, candidate.label().strip(),
                        candidate.value(), source.orElse(null)))) {
                    rejected++;
                }
            }
        }
        logIdentifiers(leaf, entries.size(), rejected, excluded);
        ThoughtFrame updated = updated(leaf, result.content(), entries, updatedAt);
        frames.set(frames.size() - 1, updated);
        deferred.remove(leaf.id());
        return updated;
    }

    private static boolean safeIdentifier(String label, String value) {
        return label != null && value != null && !label.isBlank()
                && label.matches("[^\\p{Cntrl}]{1,80}") && value.length() <= 256
                && !SECRET_LABEL.matcher(label).find() && !SECRET_VALUE.matcher(value).find();
    }

    private boolean retain(ThoughtFrame frame, List<ThoughtFrame.Identifier> entries, ThoughtFrame.Identifier entry) {
        if (contains(entries, entry)) {
            return true;
        }
        if (!fitsIdentifiers(frame, entries, entry)) {
            return false;
        }
        entries.add(entry);
        nextReference++;
        return true;
    }

    ThoughtFrame consolidate(ThoughtFrame parent, ThoughtFrame child, String content,
                             List<Integer> invalidateParent, List<Integer> excludeChild, Instant updatedAt) {
        var entries = surviving(parent, invalidateParent);
        var childEntries = surviving(child, excludeChild);
        int excluded = parent.identifiers().size() - entries.size() + child.identifiers().size() - childEntries.size();
        int rejected = 0;
        for (var entry : childEntries) {
            if (!contains(entries, entry)) {
                if (fitsIdentifiers(parent, entries, entry)) {
                    entries.add(entry);
                } else {
                    rejected++;
                }
            }
        }
        ThoughtFrame updated = updated(parent, content, entries, updatedAt);
        frames.set(frames.size() - 2, updated);
        for (var observation : deferred.getOrDefault(child.id(), List.of())) {
            defer(parent, observation);
        }
        pop();
        logIdentifiers(parent, entries.size(), rejected, excluded);
        return updated;
    }

    private static ArrayList<ThoughtFrame.Identifier> surviving(ThoughtFrame frame, List<Integer> excluded) {
        return new ArrayList<>(frame.identifiers().stream()
                .filter(entry -> !orEmpty(excluded).contains(entry.reference())).toList());
    }

    private static <T> List<T> orEmpty(List<T> entries) {
        return entries == null ? List.of() : entries;
    }

    private static boolean contains(List<ThoughtFrame.Identifier> entries, ThoughtFrame.Identifier candidate) {
        return entries.stream().anyMatch(entry -> entry.label().equals(candidate.label())
                && entry.value().equals(candidate.value())
                && Objects.equals(entry.source(), candidate.source()));
    }

    private static boolean fitsIdentifiers(ThoughtFrame frame, List<ThoughtFrame.Identifier> entries, ThoughtFrame.Identifier candidate) {
        // Reserve room for semantic working memory within the existing thought budget.
        return entries.stream().mapToInt(entry -> entry.display().length() + 1).sum()
                + candidate.display().length() + 1 <= (long) frame.maxTokens() * 2;
    }

    private static void logIdentifiers(ThoughtFrame frame, int retained, int rejected, int excluded) {
        if (retained + rejected + excluded > 0) {
            System.getLogger(ThoughtStack.class.getName()).log(System.Logger.Level.INFO,
                    "Thought identifiers frame={0} retained={1} rejected={2} excluded={3}",
                    frame.id(), retained, rejected, excluded);
        }
    }

    private static ThoughtFrame updated(ThoughtFrame frame, String content, List<ThoughtFrame.Identifier> entries, Instant updatedAt) {
        ThoughtFrame withIdentifiers = new ThoughtFrame(frame.id(), frame.name(), frame.context(), frame.maxTokens(),
                content, updatedAt, entries);
        int available = (int) Math.max(1, Math.min(Integer.MAX_VALUE,
                (long) frame.maxTokens() * 4 - withIdentifiers.identifierChars()));
        return withIdentifiers.withContent(clamp(content, available), updatedAt);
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
