package us.nusun.tack.framework.inference;

import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.TextContent;
import dev.langchain4j.data.message.ToolExecutionResultMessage;

import java.util.List;
import java.util.regex.Pattern;

/** Original successful tool results, kept only for the requesting Act. */
public record ActionEvidence(List<ToolExecutionResultMessage> results) {
    public static final String PROPERTY = "llmActionEvidence";
    static final String RAW_MEMORY_PROPERTY = "llmRawActionMemory";
    public static final ActionEvidence EMPTY = new ActionEvidence(List.of());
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
        if (value == null || !value.matches("[" + LOCATOR_CHARS + "]{1,256}")) {
            return false;
        }
        Pattern exact = Pattern.compile("(?<![" + LOCATOR_CHARS + "])" + Pattern.quote(value)
                + "(?![" + LOCATOR_CHARS + "])");
        return results.stream().flatMap(result -> result.contents().stream())
                .filter(TextContent.class::isInstance).map(TextContent.class::cast)
                .anyMatch(content -> exact.matcher(content.text()).find());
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
