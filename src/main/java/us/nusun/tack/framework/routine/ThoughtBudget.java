package us.nusun.tack.framework.routine;

import us.nusun.tack.framework.routine.ThoughtFrame.Identifier;
import us.nusun.tack.framework.routine.ThoughtFrame.Receipt;

import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/** One memory update. Only previously displayed numbers can be cited by the model. */
final class ThoughtBudget {
    private static final Pattern CITATION = Pattern.compile("\\[\\[ref:([^\\[\\]\\r\\n]*)]]");
    private static final String MISSING = citation("?");
    private static final String GAP = " … ";
    private static final System.Logger LOG = System.getLogger(ThoughtBudget.class.getName());

    static String citation(String number) {
        return "[[ref:" + number + "]]";
    }

    private final ThoughtFrame frame;
    private final Map<String, String> aliases = new HashMap<>();
    private final Set<String> visible = new HashSet<>();
    private final LinkedHashMap<Receipt, Identifier> candidates = new LinkedHashMap<>();
    private final Set<Receipt> invalidated = new HashSet<>();
    private int excluded;
    private int duplicates;

    ThoughtBudget(ThoughtFrame frame, List<ThoughtFrame> ancestors, List<Integer> invalidate) {
        this.frame = frame;
        for (var ancestor : ancestors) {
            for (var entry : ancestor.identifiers()) {
                String number = Integer.toString(entry.reference());
                aliases.put(number, number);
                visible.add(number);
            }
        }
        for (var entry : frame.identifiers()) {
            if (invalidate != null && invalidate.contains(entry.reference())) {
                invalidated.add(entry.receipt());
            } else {
                include(entry, true);
            }
        }
    }

    void inherit(ThoughtFrame child, List<Integer> exclude) {
        for (var entry : child.identifiers()) {
            if ((exclude != null && exclude.contains(entry.reference())) || invalidated.contains(entry.receipt())) {
                excluded++;
            } else {
                include(entry, true);
            }
        }
    }

    // New captures are numbered for the next pass. Do not bind guesses in this response to them.
    boolean capture(int number, String label, Receipt receipt) {
        if (invalidated.contains(receipt)) {
            excluded++;
            return false;
        }
        return include(new Identifier(number, label, receipt.value(), receipt.source()), false);
    }

    private boolean include(Identifier entry, boolean alreadyDisplayed) {
        var key = entry.receipt();
        var previous = candidates.get(key);
        var canonical = previous == null ? entry : previous;
        if (previous != null) {
            duplicates++;
        }
        candidates.putLast(key, canonical);
        if (alreadyDisplayed) {
            aliases.put(Integer.toString(entry.reference()), Integer.toString(canonical.reference()));
        }
        return previous == null;
    }

    ThoughtFrame finish(String content, Instant time, int rejected) {
        String generated = Objects.requireNonNullElse(content, "").strip();
        String canonical = CITATION.matcher(generated).replaceAll(m -> citation(aliases.getOrDefault(m.group(1), "?")));
        String prose = compact(canonical, frame.semanticChars());
        var cited = new HashSet<String>();
        CITATION.matcher(prose).results().forEach(m -> cited.add(m.group(1)));
        var kept = select(cited);
        String resolved = markUnavailable(prose, visible);
        var result = new ThoughtFrame(frame.id(), frame.name(), frame.context(), frame.maxTokens(), resolved, time, kept);
        log(generated.length(), result, rejected, canonical.length() > frame.semanticChars());
        return result;
    }

    private List<Identifier> select(Set<String> cited) {
        // Cited evidence wins. Within each tier prefer the most recently observed receipt.
        int remaining = frame.referenceChars();
        for (boolean priority : List.of(true, false)) {
            for (var entry : candidates.reversed().values()) {
                String number = Integer.toString(entry.reference());
                if (cited.contains(number) != priority) {
                    continue;
                }
                int cost = entry.display().length() + 1;
                if (cost <= remaining) {
                    visible.add(number);
                    remaining -= cost;
                }
            }
        }

        return candidates.values().stream()
                .filter(entry -> visible.contains(Integer.toString(entry.reference()))).toList();
    }

    private static String markUnavailable(String text, Set<String> available) {
        return CITATION.matcher(text).replaceAll(m -> available.contains(m.group(1)) ? m.group() : MISSING);
    }

    // The last step may belong to a child that has since exited.
    static String visibleSummary(String summary, List<ThoughtFrame> frames) {
        if (summary == null || !summary.contains("[[ref:")) {
            return summary;
        }
        var available = new HashSet<String>();
        frames.forEach(frame -> frame.identifiers().forEach(id -> available.add(Integer.toString(id.reference()))));
        return markUnavailable(summary, available);
    }

    private void log(int generated, ThoughtFrame result, int rejected, boolean compacted) {
        LOG.log(System.Logger.Level.INFO, () -> "Thought budget frame=" + frame.id() + " scope=" + frame.name()
                + " maxTokens=" + frame.maxTokens() + " semanticLimit=" + frame.semanticChars()
                + " generatedChars=" + generated + " retainedChars=" + result.content().length()
                + " referenceLimit=" + frame.referenceChars() + " referenceChars=" + result.identifierChars()
                + " retained=" + result.identifiers().size() + " rejected=" + rejected
                + " invalidated=" + invalidated.size() + " excluded=" + excluded
                + " duplicates=" + duplicates + " displaced=" + (candidates.size() - result.identifiers().size())
                + " unresolved=" + CITATION.matcher(result.content()).results().filter(m -> MISSING.equals(m.group())).count()
                + " overflow=" + Math.max(0, generated - frame.semanticChars())
                + " compacted=" + compacted);
    }

    // A last resort after semantic compression. Keep both ends, preferring nearby word boundaries.
    private static String compact(String text, int limit) {
        if (text.length() <= limit) {
            return text;
        }
        int room = limit - GAP.length();
        int left = room / 2;
        int right = text.length() - (room - left);
        int window = room / 8;
        for (int i = left; i >= left - window; i--) {
            if (Character.isWhitespace(text.charAt(i))) {
                left = i;
                break;
            }
        }
        for (int i = right; i < Math.min(text.length(), right + window); i++) {
            if (Character.isWhitespace(text.charAt(i))) {
                right = i;
                break;
            }
        }
        // Never leave fragments of a numbered citation at the cut.
        var citation = CITATION.matcher(text);
        while (citation.find()) {
            if (citation.start() < left && left < citation.end()) {
                left = citation.start();
            }
            if (citation.start() < right && right < citation.end()) {
                right = citation.end();
            }
        }
        if (left > 0 && Character.isHighSurrogate(text.charAt(left - 1))) {
            left--;
        }
        if (right < text.length() && Character.isLowSurrogate(text.charAt(right))) {
            right++;
        }
        return (text.substring(0, left).stripTrailing() + GAP + text.substring(right).stripLeading()).strip();
    }
}
