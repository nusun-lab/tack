package us.nusun.tack.example.tool;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.DeserializationFeature;
import jakarta.enterprise.context.ApplicationScoped;
import org.apache.camel.ExchangeProperty;
import us.nusun.tack.framework.run.Mission;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

@ApplicationScoped
public class ContractFirstScope {
    private static final String PLATFORM_DOCS = "component:cf-idp-lab/contract-first-idp";

    private final ObjectMapper mapper;

    public ContractFirstScope(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    public String anchor(@ExchangeProperty("mission") Mission mission) {
        String anchor = mission == null ? "" : mission.scope().getOrDefault("cfIdpAnchor", "");
        return anchor.matches("[a-z]{3,9}") ? anchor : "";
    }

    public String system(@ExchangeProperty("mission") Mission mission) {
        String anchor = anchor(mission);
        if (anchor.isEmpty()) {
            return "";
        }
        String suffix = UUID.nameUUIDFromBytes(mission.id().getBytes(StandardCharsets.UTF_8))
                .toString().replace("-", "").substring(0, 12);
        return "tack-" + anchor + "-" + suffix;
    }

    static String applicationRepository(String system) {
        return system + "-" + system + "-app-service";
    }

    public boolean hasMissionScope(@ExchangeProperty("mission") Mission mission) {
        return mission != null && mission.scope().containsKey("cfIdpAnchor") && !system(mission).isBlank();
    }

    public boolean techDocs(Mission mission, String arguments) {
        JsonNode query = parse(arguments);
        String system = system(mission);
        String entity = query.path("entityRef").asText();
        String page = query.path("pagePath").asText("index.html");
        if (PLATFORM_DOCS.equals(entity)) {
            return page.matches("[a-z][a-z-]*(?:/index)?(?:\\.html)?");
        }
        return !system.isBlank() && ("system:default/" + system).equals(entity) && page.equals("index.html");
    }

    public boolean runtimeQuery(Mission mission, String arguments) {
        String system = system(mission);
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
