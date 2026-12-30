package us.nusun.tack.framework.inference;

import dev.langchain4j.service.AiServices;
import dev.langchain4j.service.MemoryId;
import dev.langchain4j.service.Result;
import dev.langchain4j.service.SystemMessage;
import dev.langchain4j.service.UserMessage;
import dev.langchain4j.service.V;
import dev.langchain4j.service.tool.ToolProvider;
import org.apache.camel.component.langchain4j.agent.api.AbstractAgent;
import org.apache.camel.component.langchain4j.agent.api.Agent;
import org.apache.camel.component.langchain4j.agent.api.AgentConfiguration;
import org.apache.camel.component.langchain4j.agent.api.AiAgentBody;

import java.util.function.BiFunction;

/** Passes assembled prompt text as values so template expressions in observations stay literal. */
final class BoundPromptAgent<S> extends AbstractAgent<S> {
    private final Class<S> serviceType;
    private final BiFunction<S, AiAgentBody<?>, Result<String>> invoke;

    static Agent create(AgentConfiguration configuration) {
        if (configuration.getChatMemoryProvider() == null) {
            return new BoundPromptAgent<>(configuration, StatelessService.class,
                    (service, body) -> service.chat(body.getUserMessage(), body.getSystemMessage()));
        }
        return new BoundPromptAgent<>(configuration, MemoryService.class,
                (service, body) -> service.chat(body.getMemoryId(), body.getUserMessage(), body.getSystemMessage()));
    }

    private BoundPromptAgent(AgentConfiguration configuration, Class<S> serviceType,
                             BiFunction<S, AiAgentBody<?>, Result<String>> invoke) {
        super(configuration);
        this.serviceType = serviceType;
        this.invoke = invoke;
    }

    @Override
    public Result<String> chat(AiAgentBody<?> body, ToolProvider tools) {
        var builder = AiServices.builder(serviceType).chatModel(configuration.getChatModel());
        if (configuration.getChatMemoryProvider() != null) {
            builder.chatMemoryProvider(configuration.getChatMemoryProvider());
        }
        configureBuilder(builder, tools);
        return invoke.apply(builder.build(), body);
    }

    interface StatelessService {
        @UserMessage("{{message}}")
        @SystemMessage("{{instructions}}")
        Result<String> chat(@V("message") String message, @V("instructions") String instructions);
    }

    interface MemoryService {
        @UserMessage("{{message}}")
        @SystemMessage("{{instructions}}")
        Result<String> chat(@MemoryId Object memoryId, @V("message") String message, @V("instructions") String instructions);
    }
}
