package us.nusun.tack.framework.inference;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.TextContent;
import dev.langchain4j.data.message.ToolExecutionResultMessage;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/** Original successful tool results, kept only for the requesting Act. */
public record ActionEvidence(List<ToolExecutionResultMessage> results) {
    public static final String PROPERTY = "llmActionEvidence";
    static final String RAW_MEMORY_PROPERTY = "llmRawActionMemory";
    public static final ActionEvidence EMPTY = new ActionEvidence(List.of());
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int MAX_NATIVE_REFERENCES = 8;
    private static final Pattern HTTP_REFERENCE = Pattern.compile("https?://[^\\s@?#]+");
    private static final Pattern CHANGE = Pattern.compile("(?m)^Changed: ([\\w.-]+) — (\\S[^\\r\\n]*)$");
    private static final String LOCATOR_CHARS = "\\p{L}\\p{N}_.:/@+%#~=-";

    public ActionEvidence {
        results = results.stream().filter(result -> Boolean.FALSE.equals(result.isError())).toList();
    }

    static ActionEvidence from(List<ChatMessage> messages) {
        return new ActionEvidence(messages.stream()
                .filter(ToolExecutionResultMessage.class::isInstance)
                .map(ToolExecutionResultMessage.class::cast)
                .toList());
    }

    public boolean containsLocator(String value) {
        return locatorSource(value).isPresent();
    }

    public Optional<String> locatorSource(String value) {
        if (value == null || !value.matches("[" + LOCATOR_CHARS + "]{1,256}")) {
            return Optional.empty();
        }
        Pattern exact = Pattern.compile("(?<![" + LOCATOR_CHARS + "])" + Pattern.quote(value)
                + "(?![" + LOCATOR_CHARS + "])");
        return results.stream().filter(result -> result.contents().stream()
                .anyMatch(content -> content instanceof TextContent text && exact.matcher(text.text()).find()))
                .map(ToolExecutionResultMessage::toolName).filter(Objects::nonNull).findFirst();
    }

    public record NativeReference(String field, String value, String source) {}

    public List<NativeReference> nativeReferences() {
        var references = new ArrayList<NativeReference>();
        for (var result : results) {
            for (var content : result.contents()) {
                if (content instanceof TextContent text) {
                    String body = text.text().strip();
                    if (body.startsWith("```json\n") && body.endsWith("\n```")) {
                        body = body.substring(8, body.length() - 4).strip();
                    }
                    if (body.startsWith("{") || body.startsWith("[")) {
                        try {
                            collectReferences(JSON.readTree(body), result.toolName(), references);
                        } catch (JsonProcessingException invalid) {
                            // Human-readable tool output remains available to ordinary synthesis.
                        }
                    }
                }
            }
        }
        return List.copyOf(references);
    }

    private static void collectReferences(JsonNode node, String source, List<NativeReference> references) {
        if (node == null || references.size() >= MAX_NATIVE_REFERENCES) {
            return;
        }
        if (node.isArray()) {
            node.forEach(child -> collectReferences(child, source, references));
        } else if (node.isObject()) {
            for (var entry : node.properties()) {
                if (references.size() >= MAX_NATIVE_REFERENCES) {
                    break;
                }
                var child = entry.getValue();
                String field = entry.getKey();
                if (child.isTextual() && field.toLowerCase(Locale.ROOT).endsWith("url")
                        && HTTP_REFERENCE.matcher(child.textValue()).matches()) {
                    var reference = new NativeReference(field, child.textValue(), source);
                    if (!references.contains(reference)) {
                        references.add(reference);
                    }
                } else {
                    collectReferences(child, source, references);
                }
            }
        }
    }

    public boolean supportsReportedChange(String report) {
        var change = CHANGE.matcher(report);
        if (!change.find()) {
            return false;
        }
        String tool = change.group(1);
        return results.stream().anyMatch(result -> tool.equals(result.toolName()));
    }
}
