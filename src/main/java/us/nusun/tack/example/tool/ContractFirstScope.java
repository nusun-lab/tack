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

    boolean ownsName(String system, String name) {
        return !system.isBlank() && name.startsWith(system + "-") && name.length() > system.length() + 1
                && name.matches("[a-z][a-z0-9]*(?:-[a-z0-9]+)*");
    }

    public boolean hasMissionScope(@ExchangeProperty("mission") Mission mission) {
        return mission != null && mission.scope().containsKey("cfIdpAnchor") && !system(mission).isBlank();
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
