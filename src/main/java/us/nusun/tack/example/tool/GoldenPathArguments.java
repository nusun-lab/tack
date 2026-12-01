package us.nusun.tack.example.tool;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.enterprise.context.ApplicationScoped;
import us.nusun.tack.framework.run.Mission;

import java.util.regex.Pattern;

@ApplicationScoped
public class GoldenPathArguments {
    private static final String SYSTEM = "template:cf-idp-lab/system-golden-path";
    private static final String API = "template:cf-idp-lab/openapi-specification-golden-path";
    private static final String COMPONENT = "template:cf-idp-lab/component-golden-path";
    private static final Pattern DESCRIPTION = Pattern.compile("[A-Za-z0-9][A-Za-z0-9 .,-]{0,139}");

    private final ContractFirstScope scope;
    private final ObjectMapper mapper;

    public GoldenPathArguments(ContractFirstScope scope, ObjectMapper mapper) {
        this.scope = scope;
        this.mapper = mapper;
    }

    public String rejection(Mission mission, String arguments) {
        if (!scope.hasMissionScope(mission)) {
            return "Golden-path execution requires a mission with an admitted CF-IDP System.";
        }
        if (arguments == null) {
            return "Supply a native template reference and values.";
        }
        try {
            JsonNode request = parse(arguments);
            if (request == null || !request.isObject() || request.size() != 2 || !request.path("templateRef").isTextual()
                    || !request.path("values").isObject()) {
                return "Supply only the native templateRef and values fields. Credential overrides are forbidden.";
            }

            JsonNode values = request.path("values");
            String template = request.path("templateRef").asText();
            String system = scope.system(mission);
            if (SYSTEM.equals(template)) {
                if (!system.equals(values.path("systemName").asText())
                        || !"domain:default/agent".equals(values.path("domainRef").asText())) {
                    return "The System golden path must target the admitted mission name in domain:default/agent.";
                }
            } else if (API.equals(template) || COMPONENT.equals(template)) {
                if (!("system:default/" + system).equals(values.path("systemRef").asText())) {
                    return "The template must target the admitted mission System.";
                }
            } else {
                return "Use an approved System, OpenAPI Specification, or Component golden path.";
            }

            if (!DESCRIPTION.matcher(values.path("description").asText()).matches()) {
                return "Use a one-line description of up to 140 characters with letters, numbers, spaces, periods, commas or hyphens.";
            }
            if (API.equals(template)) {
                if (!(system + "-api").equals(values.path("apiId").asText())) {
                    return "The current sandbox policy admits only the mission's reserved API identifier.";
                }
                if (!values.path("specificationFile").asText().isBlank()) {
                    return "Leave specificationFile empty and author the contract in the generated API repository.";
                }
            }
            if (COMPONENT.equals(template)) {
                return componentRejection(system, values);
            }
            return null;
        } catch (JsonProcessingException invalid) {
            return "Golden-path arguments must be a single JSON object without duplicate keys.";
        }
    }

    private static String componentRejection(String system, JsonNode values) {
        if (!(system + "-app").equals(values.path("componentName").asText())) {
            return "The current sandbox policy admits only the mission's reserved Component identifier.";
        }
        String profile = values.path("implementationProfile").asText();
        if (!"jvm".equals(values.path("quarkusBuildTarget").asText())
                || !("quarkus-camel-openapi".equals(profile) || "quarkus-camel-openapi-yaml".equals(profile))) {
            return "The lab's isolated publication pipeline supports the Quarkus JVM build recipe.";
        }
        if (!values.path("implementsApi").isBoolean()) {
            return "Specify whether the Component provides an API.";
        }
        if (values.path("implementsApi").asBoolean() && !("api:default/" + system + "-api").equals(values.path("apiRef").asText())) {
            return "A provided API must belong to the admitted mission scope.";
        }
        if (values.path("consumedApis").isArray() && !values.path("consumedApis").isEmpty()) {
            return "The current sandbox policy does not include consumed contracts.";
        }
        return null;
    }

    private JsonNode parse(String input) throws JsonProcessingException {
        return mapper.reader()
                .with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY, DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .readTree(input);
    }
}
