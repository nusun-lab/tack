package us.nusun.tack.framework.inference;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.TextContent;
import dev.langchain4j.data.message.ToolExecutionResultMessage;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/** Original successful tool results, kept only for the requesting Act. */
public record ActionEvidence(List<ToolExecutionResultMessage> results) {
    public static final String PROPERTY = "llmActionEvidence";
    static final String RAW_MEMORY_PROPERTY = "llmRawActionMemory";
    public static final ActionEvidence EMPTY = new ActionEvidence(List.of());
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern HTTP_REFERENCE = Pattern.compile("https?://[^\\s@?#]+");
    private static final Pattern NUMBERED_REFERENCE = Pattern.compile("#[1-9][0-9]{0,17}");
    private static final Pattern CHANGE = Pattern.compile("(?m)^Changed: ([\\w.-]+) — (\\S[^\\r\\n]*)$");
    private static final String LOCATOR_CHARS = "\\p{L}\\p{N}_.:/@+%#~=-";
    private static final int INTERRUPTED_RECEIPT_LIMIT = 512;
    private static final int INTERRUPTED_TOOL_LIMIT = 4_096;
    private static final int INTERRUPTED_OBSERVATION_LIMIT = 8_192;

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
        if (value == null || NUMBERED_REFERENCE.matcher(value).matches()
                || !value.matches("[" + LOCATOR_CHARS + "]{1,256}")) {
            return Optional.empty();
        }
        Pattern exact = Pattern.compile("(?<![" + LOCATOR_CHARS + "])" + Pattern.quote(value)
                + "(?![" + LOCATOR_CHARS + "])");
        return results.stream().filter(result -> result.contents().stream()
                .anyMatch(content -> content instanceof TextContent text && exact.matcher(text.text()).find()))
                .map(ToolExecutionResultMessage::toolName).filter(Objects::nonNull).findFirst();
    }

    public record NumberedLink(String value, String source) {}

    /**
     * Expand a selected shorthand only when one structured resource identifies it.
     * An ambiguous number, or one that appears only in prose, stays unverified.
     */
    public Optional<NumberedLink> numberedLink(String selection) {
        if (selection == null || !NUMBERED_REFERENCE.matcher(selection).matches()) {
            return Optional.empty();
        }
        var matches = new LinkedHashMap<String, String>();
        for (var result : results) {
            if (result.toolName() == null) {
                continue;
            }
            for (var content : result.contents()) {
                if (content instanceof TextContent text) {
                    collectNumberedLinks(structuredBody(text.text()), selection.substring(1), result.toolName(), matches);
                    if (matches.size() > 1) {
                        return Optional.empty();
                    }
                }
            }
        }
        return matches.entrySet().stream().findFirst()
                .map(entry -> new NumberedLink(entry.getKey(), entry.getValue()));
    }

    private static JsonNode structuredBody(String response) {
        String body = response.strip();
        if (body.startsWith("```json\n") && body.endsWith("\n```")) {
            body = body.substring(8, body.length() - 4).strip();
        }
        if (!body.startsWith("{") && !body.startsWith("[")) {
            return null;
        }
        try {
            return JSON.readTree(body);
        } catch (JsonProcessingException invalid) {
            return null;
        }
    }

    private static void collectNumberedLinks(JsonNode node, String number, String source, Map<String, String> matches) {
        if (node == null || !node.isContainerNode() || matches.size() > 1) {
            return;
        }
        if (node.isObject() && node.path("number").isIntegralNumber() && node.path("number").asText().equals(number)) {
            String value = node.path("html_url").asText(node.path("url").asText());
            if (value.length() <= 256 && HTTP_REFERENCE.matcher(value).matches()) {
                matches.putIfAbsent(value, source);
            }
        }
        for (JsonNode child : node) {
            collectNumberedLinks(child, number, source, matches);
        }
    }

    /** Supplies concise native receipts when the model did not produce an action report. */
    public String interruptedActionObservations() {
        var byTool = new LinkedHashMap<String, LinkedHashSet<String>>();
        for (var result : results.reversed()) {
            if (result.toolName() == null) {
                continue;
            }
            for (var content : result.contents()) {
                if (content instanceof TextContent text && !text.text().isBlank()) {
                    String receipt = text.text();
                    if (receipt.length() > INTERRUPTED_RECEIPT_LIMIT) {
                        int excerptLength = INTERRUPTED_RECEIPT_LIMIT / 2 - 8;
                        receipt = receipt.substring(0, excerptLength) + " … [excerpt] … "
                                + receipt.substring(receipt.length() - excerptLength);
                    }
                    byTool.computeIfAbsent(result.toolName(), ignored -> new LinkedHashSet<>()).add(receipt);
                }
            }
        }
        var observations = new StringBuilder();
        for (var entry : byTool.entrySet()) {
            int toolChars = 0;
            for (String receipt : entry.getValue()) {
                String line = entry.getKey() + ": " + receipt + "\n";
                if (toolChars + line.length() <= INTERRUPTED_TOOL_LIMIT
                        && observations.length() + line.length() <= INTERRUPTED_OBSERVATION_LIMIT) {
                    observations.append(line);
                    toolChars += line.length();
                }
            }
        }
        return observations.toString();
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
