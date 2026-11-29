package us.nusun.tack.example.tool;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.enterprise.context.ApplicationScoped;
import org.apache.camel.ExchangeProperty;
import us.nusun.tack.framework.run.Mission;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

@ApplicationScoped
public class GoldenPathArguments {
    private static final String SYSTEM = "template:cf-idp-lab/system-golden-path";
    public static final String API = "template:cf-idp-lab/openapi-specification-golden-path";
    private static final String COMPONENT = "template:cf-idp-lab/component-golden-path";
    private static final String JSON_UPLOAD = "data:application/json;base64,";
    private static final Pattern DESCRIPTION = Pattern.compile("[A-Za-z0-9][A-Za-z0-9 .,-]{0,139}");
    private static final Pattern COMMIT = Pattern.compile("[a-f0-9]{40}");

    private final ContractFirstScope scope;
    private final ObjectMapper mapper;
    private final Set<String> submitted = ConcurrentHashMap.newKeySet();

    public GoldenPathArguments(ContractFirstScope scope, ObjectMapper mapper) {
        this.scope = scope;
        this.mapper = mapper;
    }

    public String nextTemplate(@ExchangeProperty("mission") Mission mission) {
        if (!scope.hasMissionScope(mission)) {
            return "";
        }
        return List.of(SYSTEM, API, COMPONENT).stream()
                .filter(template -> !submitted.contains(mission.id() + "/" + template))
                .findFirst().orElse("");
    }

    public boolean permits(Mission mission, String arguments) {
        if (!scope.hasMissionScope(mission) || arguments == null || arguments.length() > 96_000) {
            return false;
        }
        try {
            JsonNode request = parse(arguments);
            if (!exactFields(request, "templateRef", "values")) {
                return false;
            }
            JsonNode values = request.path("values");
            JsonNode description = values.path("description");
            if (!description.isTextual() || !DESCRIPTION.matcher(description.textValue()).matches()) {
                return false;
            }
            String system = scope.system(mission);
            String systemRef = "system:default/" + system;
            String template = request.path("templateRef").asText();
            boolean authorized = switch (template) {
                case SYSTEM -> exactFields(values, "systemName", "domainRef", "description")
                        && system.equals(values.path("systemName").asText())
                        && "domain:default/agent".equals(values.path("domainRef").asText());
                case API -> exactFields(values, "systemRef", "apiId", "description", "specificationFile")
                        && systemRef.equals(values.path("systemRef").asText())
                        && (system + "-api").equals(values.path("apiId").asText())
                        && selfContainedContract(values.path("specificationFile").asText());
                case COMPONENT -> componentFields(values)
                        && systemRef.equals(values.path("systemRef").asText())
                        && (system + "-app").equals(values.path("componentName").asText())
                        && "quarkus-camel-openapi".equals(values.path("implementationProfile").asText())
                        && values.path("implementsApi").isBoolean() && values.path("implementsApi").booleanValue()
                        && ("api:default/" + system + "-api").equals(values.path("apiRef").asText())
                        && COMMIT.matcher(values.path("providedApiVersion").asText()).matches()
                        && values.path("consumedApis").isArray() && values.path("consumedApis").isEmpty();
                default -> false;
            };
            return authorized && submitted.add(mission.id() + "/" + template);
        } catch (JsonProcessingException | IllegalArgumentException invalid) {
            return false;
        }
    }

    private boolean selfContainedContract(String upload) throws JsonProcessingException {
        if (!upload.startsWith(JSON_UPLOAD)) {
            return false;
        }
        byte[] document = Base64.getDecoder().decode(upload.substring(JSON_UPLOAD.length()));
        if (document.length == 0 || document.length > 64_000) {
            return false;
        }
        JsonNode contract = parse(new String(document, StandardCharsets.UTF_8));
        return contract.isObject() && contract.path("openapi").asText().startsWith("3.")
                && contract.path("paths").isObject() && !contract.path("paths").isEmpty()
                && contract.findValues("$ref").stream().allMatch(ref -> ref.isTextual() && ref.textValue().startsWith("#/"))
                && Set.of("$dynamicRef", "$recursiveRef", "$id", "$schema", "operationRef", "externalValue")
                        .stream().allMatch(field -> contract.findValues(field).isEmpty());
    }

    private static boolean componentFields(JsonNode values) {
        var fields = new HashSet<>(Set.of("systemRef", "componentName", "description", "implementationProfile",
                "implementsApi", "apiRef", "providedApiVersion", "consumedApis"));
        if ("jvm".equals(values.path("quarkusBuildTarget").textValue())) {
            fields.add("quarkusBuildTarget");
        }
        return exactFields(values, fields);
    }

    private static boolean exactFields(JsonNode node, String... fields) {
        return exactFields(node, Set.of(fields));
    }

    private static boolean exactFields(JsonNode node, Set<String> fields) {
        return node.isObject() && node.size() == fields.size() && fields.stream().allMatch(node::hasNonNull);
    }

    private JsonNode parse(String input) throws JsonProcessingException {
        return mapper.reader()
                .with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY, DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .readTree(input);
    }
}
