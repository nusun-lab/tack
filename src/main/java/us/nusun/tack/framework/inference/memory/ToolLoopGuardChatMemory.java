package us.nusun.tack.framework.inference.memory;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.memory.ChatMemory;
import dev.langchain4j.memory.chat.MessageWindowChatMemory;

import java.util.List;
import java.util.stream.IntStream;

/**
 * Hard stop for pathological tool loops and tool-pass budget exhaustion.
 */
public final class ToolLoopGuardChatMemory implements ChatMemory {
    private static final System.Logger LOG = System.getLogger(ToolLoopGuardChatMemory.class.getName());
    private static final int MAX_CYCLE_LENGTH = 5;

    private final ChatMemory transcript;
    private final ToolInteractions interactions = new ToolInteractions();
    private final int maxToolCalls;
    private int assistantRounds;

    public static ChatMemory forPass(Object id, int maxToolCalls) {
        return new ToolLoopGuardChatMemory(id, maxToolCalls);
    }

    private ToolLoopGuardChatMemory(Object id, int maxToolCalls) {
        this.transcript = MessageWindowChatMemory.builder().id(id).maxMessages(Integer.MAX_VALUE)
                .alwaysKeepSystemMessageFirst(true).build();
        this.maxToolCalls = Math.max(0, maxToolCalls);
    }

    @Override
    public Object id() {
        return transcript.id();
    }

    @Override
    public synchronized void add(ChatMessage message) {
        if (message instanceof AiMessage aiMessage) {
            assistantRounds++;
            int acceptedToolCalls = interactions.requestCount();
            List<ToolExecutionRequest> requests = aiMessage.toolExecutionRequests();
            LOG.log(System.Logger.Level.INFO,
                    "LLM tool-loop assistant round={0} thinkingChars={1} textChars={2} toolCalls={3} acceptedToolCalls={4}/{5}",
                    assistantRounds,
                    textLength(aiMessage.thinking()),
                    textLength(aiMessage.text()),
                    requests.size(),
                    acceptedToolCalls,
                    maxToolCalls);

            if (maxToolCalls > 0 && acceptedToolCalls + requests.size() > maxToolCalls) {
                throw new ToolCallBudgetExceededException(maxToolCalls, acceptedToolCalls, requests.size());
            }
            for (ToolExecutionRequest request : requests) {
                ToolInteractions.Signature signature = ToolInteractions.Signature.from(request);
                int cycleLength = repeatedCycleLength(signature);
                if (cycleLength > 0) {
                    throw new RepeatedToolExecutionException(signature.toolName(), cycleLength);
                }
            }
        }

        transcript.add(message);
        interactions.record(message);
    }

    @Override
    public synchronized void set(Iterable<ChatMessage> messages) {
        clear();
        messages.forEach(this::add);
    }

    @Override
    public synchronized List<ChatMessage> messages() {
        return transcript.messages();
    }

    @Override
    public synchronized void clear() {
        transcript.clear();
        interactions.clear();
        assistantRounds = 0;
    }

    private int repeatedCycleLength(ToolInteractions.Signature nextRequest) {
        List<ToolInteractions.Execution> completedExecutions = interactions.completed();
        int completed = completedExecutions.size();
        for (int cycleLength = 1; cycleLength <= MAX_CYCLE_LENGTH; cycleLength++) {
            if (completed < cycleLength * 2) {
                continue;
            }
            int firstCycleStart = completed - cycleLength * 2;
            int secondCycleStart = completed - cycleLength;
            if (completedExecutions.get(secondCycleStart).request().equals(nextRequest)
                    && IntStream.range(0, cycleLength).allMatch(i -> completedExecutions.get(firstCycleStart + i)
                            .matches(completedExecutions.get(secondCycleStart + i)))) {
                return cycleLength;
            }
        }
        return 0;
    }

    private static int textLength(String value) {
        return value == null ? 0 : value.length();
    }

    public static class ToolPassTerminatedException extends RuntimeException {
        protected ToolPassTerminatedException(String message) {
            super(message);
        }
    }

    public static final class RepeatedToolExecutionException extends ToolPassTerminatedException {
        public RepeatedToolExecutionException(String toolName, int cycleLength) {
            super(cycleLength == 1
                    ? "TACK_RUNTIME_REPEATED_EXECUTION: Tool '" + toolName
                            + "' was requested unchanged after two identical completed executions. "
                            + "The third execution was refused and this tool pass was terminated. "
                            + "Use the existing tool results and choose a materially different approach in the next step."
                    : "TACK_RUNTIME_REPEATED_CYCLE: Tool '" + toolName
                            + "' would continue a repeated " + cycleLength + "-step tool cycle with unchanged results. "
                            + "The next execution was refused and this tool pass was terminated. "
                            + "Use the existing tool results and choose a materially different approach in the next step.");
        }
    }

    public static final class ToolCallBudgetExceededException extends ToolPassTerminatedException {
        public static final String PREFIX = "TACK_RUNTIME_TOOL_BUDGET_EXHAUSTED: ";

        public ToolCallBudgetExceededException(int maxToolCalls, int acceptedToolCalls, int requestedToolCalls) {
            super(PREFIX + "Tool-pass budget is " + maxToolCalls
                    + " individual tool calls. " + acceptedToolCalls + " have already been accepted and the model requested "
                    + requestedToolCalls + " more. The request was refused before execution and this tool pass was terminated.");
        }
    }
}
