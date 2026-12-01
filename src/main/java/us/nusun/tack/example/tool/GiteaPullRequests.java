package us.nusun.tack.example.tool;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.enterprise.context.ApplicationScoped;
import us.nusun.tack.framework.run.Mission;

import java.util.Set;

@ApplicationScoped
class GiteaPullRequests {
    private final ObjectMapper mapper;
    private final ContractFirstScope scope;

    GiteaPullRequests(ObjectMapper mapper, ContractFirstScope scope) {
        this.mapper = mapper;
        this.scope = scope;
    }

    String rejection(Mission mission, String arguments) {
        if (arguments == null || arguments.isBlank()) {
            return "Use native pull request arguments.";
        }
        try {
            JsonNode values = mapper.reader().with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY,
                    DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(arguments);
            if (values == null || !values.isObject()
                    || (values.has("force_merge") && !values.path("force_merge").isBoolean())) {
                return "Use the native pull request arguments. Force merging is disabled.";
            }
            if (values.path("force_merge").asBoolean(false)) {
                return "Force merging is disabled. Resolve the protected branch conditions before requesting a normal merge.";
            }
            if (!scope.hasMissionScope(mission) || !"merge".equals(values.path("method").asText())) {
                return null;
            }
            String system = scope.system(mission);
            String repository = values.path("repo").asText();
            Set<String> authorized = Set.of("agent-domain", system + "-system",
                    system + "-" + system + "-api-api", ContractFirstScope.applicationRepository(system));
            int number = values.path("pull_number").asInt();
            if (!"agent".equals(values.path("owner").asText())
                    || !authorized.contains(repository) || number < 1) {
                return "This mission may integrate changes only in its Agent Domain and System repositories.";
            }
            return null;
        } catch (JsonProcessingException invalid) {
            return "Use a single native pull request JSON object without duplicate keys.";
        }
    }
}
