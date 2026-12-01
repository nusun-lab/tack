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
                if (!scope.ownsName(system, values.path("apiId").asText())) {
                    return "Use an API identifier under the admitted System name, followed by a hyphen and an API name.";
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

    private String componentRejection(String system, JsonNode values) {
        if (!scope.ownsName(system, values.path("componentName").asText())) {
            return "Use a Component identifier under the admitted System name, followed by a hyphen and a Component name.";
        }
        if (!values.path("implementsApi").isBoolean()) {
            return "Specify whether the Component provides an API.";
        }
        if (values.path("implementsApi").asBoolean() && !missionApi(system, values.path("apiRef").asText())) {
            return "A provided API must belong to the admitted mission scope.";
        }
        for (JsonNode api : values.path("consumedApis")) {
            if (!missionApi(system, api.path("apiRef").asText())) {
                return "Each consumed API must belong to the admitted mission scope.";
            }
        }
        return null;
    }

    private boolean missionApi(String system, String ref) {
        String prefix = "api:default/";
        return ref.startsWith(prefix) && scope.ownsName(system, ref.substring(prefix.length()));
    }

    private JsonNode parse(String input) throws JsonProcessingException {
        return mapper.reader()
                .with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY, DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .readTree(input);
    }
}
