package us.nusun.tack.framework.inference;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.TextContent;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import us.nusun.tack.framework.sandbox.SandboxExecTool;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/** Completed tool invocations, including diagnostic command exits, kept only for the requesting Act. */
public record ActionEvidence(List<ToolExecutionResultMessage> results) {
    public static final String PROPERTY = "llmActionEvidence";
    static final String RAW_MEMORY_PROPERTY = "llmRawActionMemory";
    public static final ActionEvidence EMPTY = new ActionEvidence(List.of());
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern HTTP_REFERENCE = Pattern.compile("https?://[^\\s@?#]+");
    private static final Pattern NUMBERED_REFERENCE = Pattern.compile("#[1-9][0-9]{0,17}");
    private static final Pattern CHANGE = Pattern.compile("(?m)^Changed: ([\\w.-]+) — (\\S[^\\r\\n]*)$");
    private static final String LOCATOR_CHARS = "\\p{L}\\p{N}_.:/@+%#~=-";
    private static final Pattern LOCATOR = Pattern.compile("[" + LOCATOR_CHARS + "]++");
    private static final int INTERRUPTED_RECEIPT_LIMIT = 512;
    private static final int INTERRUPTED_TOOL_LIMIT = 4_096;
    private static final int INTERRUPTED_OBSERVATION_LIMIT = 8_192;

    public ActionEvidence {
        results = results.stream().filter(result -> Boolean.FALSE.equals(result.isError())).toList();
    }

    private static boolean successful(ToolExecutionResultMessage result) {
        Integer exit = SandboxExecTool.exitCode(result);
        return exit == null || exit == 0;
    }

    public List<String> successfulTools() {
        return results.stream().filter(ActionEvidence::successful).map(ToolExecutionResultMessage::toolName)
                .filter(Objects::nonNull).distinct().toList();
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
        return results.stream().filter(ActionEvidence::successful).filter(result -> result.contents().stream()
                .anyMatch(content -> content instanceof TextContent text && exact.matcher(text.text()).find()))
                .map(ToolExecutionResultMessage::toolName).filter(Objects::nonNull).findFirst();
    }

    /** Detach exact locators visible in a bounded recovery excerpt. Never retain the tool messages. */
    public Map<String, String> locatorSources(String excerpt) {
        var sources = new LinkedHashMap<String, String>();
        var candidates = LOCATOR.matcher(excerpt);
        while (candidates.find()) {
            String value = candidates.group();
            if (value.length() <= 256 && !NUMBERED_REFERENCE.matcher(value).matches()) {
                sources.putLast(value, null);
            }
        }
        // Check original token boundaries, even where the excerpt cuts through a locator.
        for (var result : results.reversed()) {
            if (result.toolName() == null || !successful(result)) continue;
            for (var content : result.contents()) {
                if (!(content instanceof TextContent text)) continue;
                var matches = LOCATOR.matcher(text.text());
                while (matches.find()) {
                    if (matches.end() - matches.start() <= 256) {
                        String value = matches.group();
                        if (sources.containsKey(value)) sources.putIfAbsent(value, result.toolName());
                    }
                }
            }
        }
        sources.values().removeIf(Objects::isNull);
        return sources;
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
            if (result.toolName() == null || !successful(result)) {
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
        var observations = new ArrayList<String>();
        var seen = new HashSet<String>();
        var toolSizes = new HashMap<String, Integer>();
        int observationSize = 0;
        for (var result : results.reversed()) {
            String tool = result.toolName();
            if (tool == null) {
                continue;
            }
            for (var content : result.contents().reversed()) {
                if (content instanceof TextContent text && !text.text().isBlank()) {
                    String receipt = text.text();
                    if (receipt.length() > INTERRUPTED_RECEIPT_LIMIT) {
                        int excerptLength = INTERRUPTED_RECEIPT_LIMIT / 2 - 8;
                        receipt = receipt.substring(0, excerptLength) + " … [excerpt] … "
                                + receipt.substring(receipt.length() - excerptLength);
                    }
                    String line = tool + ": " + receipt + "\n";
                    int toolSize = toolSizes.getOrDefault(tool, 0) + line.length();
                    if (toolSize <= INTERRUPTED_TOOL_LIMIT
                            && observationSize + line.length() <= INTERRUPTED_OBSERVATION_LIMIT
                            && seen.add(line)) {
                        observations.add(line);
                        toolSizes.put(tool, toolSize);
                        observationSize += line.length();
                    }
                }
            }
        }
        return String.join("", observations.reversed());
    }

    public boolean supportsReportedChange(String report) {
        var change = CHANGE.matcher(report);
        if (!change.find()) {
            return false;
        }
        // A completed command can supply a new test result even when the test failed.
        String tool = change.group(1);
        return results.stream().anyMatch(result -> tool.equals(result.toolName()));
    }
}
