package us.nusun.tack.framework.routine;

import java.time.Instant;
import java.util.List;

public record ThoughtFrame(String id, String name, String context, int maxTokens, String content, Instant updatedAt,
                           List<Identifier> identifiers) {
    record Receipt(String value, String source) {}

    public record Identifier(int reference, String label, String value, String source) {
        public Identifier(int reference, String label, String value) {
            this(reference, label, value, null);
        }

        Receipt receipt() {
            return new Receipt(value, source);
        }

        String display() {
            String provenance = source == null ? "" : " (via " + source + ")";
            return ThoughtBudget.citation(Integer.toString(reference)) + " " + label + " = " + value + provenance;
        }
    }

    public ThoughtFrame(String id, String name, String context, int maxTokens, String content, Instant updatedAt) {
        this(id, name, context, maxTokens, content, updatedAt, List.of());
    }

    public ThoughtFrame(String id, String context, int maxTokens, String content) {
        this(id, "(unnamed)", context, maxTokens, content, Instant.now());
    }

    public ThoughtFrame(String id, String name, String context, int maxTokens, String content) {
        this(id, name, context, maxTokens, content, Instant.now());
    }

    public ThoughtFrame {
        name = name == null || name.isBlank() ? "(unnamed)" : name.strip();
        context = context == null ? "" : context.strip();
        content = content == null ? "" : content;
        updatedAt = updatedAt == null ? Instant.now() : updatedAt;
        identifiers = identifiers == null ? List.of() : List.copyOf(identifiers);
    }

    public ThoughtFrame withContent(String content) {
        return withContent(content, Instant.now());
    }

    public ThoughtFrame withContent(String content, Instant updatedAt) {
        return new ThoughtFrame(id, name, context, maxTokens, content, updatedAt, identifiers);
    }

    int semanticChars() {
        return Math.clamp(maxTokens * 4L, 4, Integer.MAX_VALUE);
    }

    int referenceChars() {
        return Math.clamp(maxTokens * 2L, 0, Integer.MAX_VALUE);
    }

    int identifierChars() {
        return identifiers.stream().mapToInt(entry -> entry.display().length() + 1).sum();
    }
}
