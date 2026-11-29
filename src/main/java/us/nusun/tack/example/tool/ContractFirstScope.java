package us.nusun.tack.example.tool;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.DeserializationFeature;
import jakarta.enterprise.context.ApplicationScoped;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.util.Set;

@ApplicationScoped
public class ContractFirstScope {
    private static final Set<String> TEMPLATES = Set.of(
            "system-golden-path", "openapi-specification-golden-path", "component-golden-path");

    private final String system;
    private final ObjectMapper mapper;

    public ContractFirstScope(@ConfigProperty(name = "agent.cf-idp.system") String system, ObjectMapper mapper) {
        this.system = system;
        this.mapper = mapper;
    }

    public String system() {
        return system;
    }

    public boolean catalogQuery(String arguments) {
        JsonNode query = parse(arguments);
        String name = query.path("name").asText();
        return switch (query.path("kind").asText()) {
            case "Domain" -> name.equals("agent");
            case "Resource" -> name.equals("lab");
            case "System" -> !system.isBlank() && name.equals(system);
            case "Template" -> TEMPLATES.contains(name);
            default -> false;
        };
    }

    public boolean techDocs(String arguments) {
        JsonNode query = parse(arguments);
        return !system.isBlank() && ("system:default/" + system).equals(query.path("entityRef").asText())
                && query.path("pagePath").asText("index.html").equals("index.html");
    }

    public boolean runtimeQuery(String arguments) {
        return !system.isBlank() && (system + "-dev").equals(parse(arguments).path("namespace").asText());
    }

    private JsonNode parse(String arguments) {
        try {
            return mapper.reader()
                    .with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY, DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .readTree(arguments == null ? "{}" : arguments);
        } catch (JsonProcessingException invalid) {
            return mapper.createObjectNode();
        }
    }
}
