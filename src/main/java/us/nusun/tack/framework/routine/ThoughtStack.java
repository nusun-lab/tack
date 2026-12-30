package us.nusun.tack.framework.routine;

import org.apache.camel.Exchange;
import us.nusun.tack.framework.inference.ActionEvidence;
import us.nusun.tack.framework.routine.ThoughtFrame.Receipt;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

public class ThoughtStack {
    public static final String PROPERTY = "thoughtStack";
    private final List<ThoughtFrame> frames = new ArrayList<>();
    private final Map<String, List<DeferredObservation>> deferred = new HashMap<>();
    private int nextReference = 1;

    private static final int MAX_DEFERRED_PER_FRAME = 4;
    private static final int MAX_DEFERRED_CHARS = 4_096;
    private static final int MAX_DEFERRED_RECEIPTS = 64;

    private record DeferredObservation(String text, List<Receipt> receipts) {
        DeferredObservation {
            // Bound provenance independently of the rendered excerpt, newest first.
            int remaining = MAX_DEFERRED_CHARS;
            var kept = new ArrayList<Receipt>();
            for (var receipt : receipts.reversed()) {
                int cost = receipt.value().length() + (receipt.source() == null ? 0 : receipt.source().length());
                if (cost <= remaining && safeValue(receipt.value())) {
                    kept.add(receipt);
                    remaining -= cost;
                    if (kept.size() == MAX_DEFERRED_RECEIPTS) break;
                }
            }
            receipts = List.copyOf(kept.reversed());
        }
    }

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
        String text = excerpt(frame, "Act " + actId + " already ran. Observations:\n", observations);
        var receipts = new LinkedHashSet<Receipt>();
        evidence.forEachLocatorSource(text, (value, source) -> {
            if (safeValue(value)) {
                receipts.addLast(new Receipt(value, source));
                if (receipts.size() > MAX_DEFERRED_RECEIPTS) receipts.removeFirst();
            }
        });
        defer(frame, new DeferredObservation(text, List.copyOf(receipts)));
    }

    void deferConsolidation(ThoughtFrame parent, ThoughtFrame child) {
        for (var observation : deferred.getOrDefault(child.id(), List.of())) {
            defer(parent, observation);
        }
        String references = String.join("\n", child.identifiers().stream().map(ThoughtFrame.Identifier::display).toList());
        String text = excerpt(parent, "Exited thought " + child.name() + " (consolidation deferred):\n",
                references + "\n" + child.content());
        defer(parent, new DeferredObservation(text, child.identifiers().stream()
                .map(ThoughtFrame.Identifier::receipt).toList()));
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
        if (observations.size() == MAX_DEFERRED_PER_FRAME) {
            observations.removeFirst();
        }
        observations.add(observation);
    }

    private List<Receipt> verified(ThoughtFrame leaf, ActionEvidence evidence, String value) {
        var matches = new LinkedHashSet<Receipt>();
        for (var observation : deferred.getOrDefault(leaf.id(), List.of())) {
            for (var receipt : observation.receipts()) {
                if (receipt.value().equals(value)) matches.addLast(receipt);
            }
        }
        for (var source : evidence.sourcesForLocator(value)) matches.addLast(new Receipt(value, source));
        for (var link : evidence.numberedLinks(value)) {
            if (safeValue(link.value())) matches.addLast(new Receipt(link.value(), link.source()));
        }
        return List.copyOf(matches);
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
            var receipts = verified(leaf, evidence, candidate.value());
            if (receipts.isEmpty()) {
                rejected++;
                continue;
            }
            for (var receipt : receipts) {
                if (budget.capture(nextReference, candidate.label().strip(), receipt)) nextReference++;
            }
        }
        ThoughtFrame updated = budget.finish(result.content(), updatedAt, rejected);
        frames.set(frames.size() - 1, updated);
        deferred.remove(leaf.id());
        return updated;
    }

    private static boolean safeIdentifier(String label, String value) {
        return label != null && !label.isBlank()
                && label.matches("[^\\p{Cntrl}]{1,80}") && !SECRET_LABEL.matcher(label).find()
                && safeValue(value);
    }

    private static boolean safeValue(String value) {
        return value != null && value.length() <= 256 && !SECRET_VALUE.matcher(value).find();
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

    private String excerpt(ThoughtFrame frame, String heading, String body) {
        if (deferred.getOrDefault(frame.id(), List.of()).size() == MAX_DEFERRED_PER_FRAME) {
            heading = "Older unsynthesized observations omitted. Recheck uncertain external state.\n" + heading;
        }
        String prefix = heading.substring(0, Math.min(heading.length(), MAX_DEFERRED_CHARS / 4));
        int space = MAX_DEFERRED_CHARS - prefix.length();
        if (body.length() <= space) return prefix + body;
        String marker = "[earlier observations omitted] ";
        int start = body.length() - space + marker.length();
        if (Character.isLowSurrogate(body.charAt(start))) start++;
        return prefix + marker + body.substring(start);
    }
}
