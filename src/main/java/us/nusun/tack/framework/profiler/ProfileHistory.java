package us.nusun.tack.framework.profiler;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.inject.Singleton;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/** Only server-configured endpoints and metric selectors, never a user-supplied query or URL. */
@Singleton
public class ProfileHistory {
    static final Set<String> WINDOWS = Set.of("15m", "1h", "6h", "24h");
    private final Optional<URI> endpoint;
    private final Optional<Path> tokenFile;
    private final String selector;
    private final ObjectMapper mapper;
    private final HttpClient client;

    public ProfileHistory(@ConfigProperty(name = "tack.profiler.query-url") Optional<URI> endpoint,
                          @ConfigProperty(name = "tack.profiler.token-file") Optional<Path> tokenFile,
                          @ConfigProperty(name = "tack.profiler.selector") Optional<String> selector,
                          ObjectMapper mapper) {
        this.endpoint = endpoint;
        this.tokenFile = tokenFile;
        this.selector = selector.orElse("");
        this.mapper = mapper;
        this.client = enabled() ? HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build() : null;
    }

    boolean enabled() {
        return endpoint.isPresent();
    }

    List<ProfileView.Sample> read(String window) throws IOException, InterruptedException {
        if (!WINDOWS.contains(window)) throw new IllegalArgumentException("Invalid time window");
        // increase drops the metric name. Restore a fixed name before joining, after per-series counter resets.
        String query = ProfileView.SERIES.stream().sorted().map(name ->
                "label_replace(increase(" + name + "{" + selector + "}[" + window + "]),\"series\",\"" + name + "\",\"__name__\",\".*\")")
                .collect(Collectors.joining(" or ", "sum by (series," + String.join(",", ProfileView.LABELS) + ") (", ")"));
        URI url = endpoint.orElseThrow();
        var request = HttpRequest.newBuilder(url).timeout(Duration.ofSeconds(12))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString("query=" + URLEncoder.encode(query, StandardCharsets.UTF_8)));
        if (tokenFile.isPresent()) {
            if (!"https".equalsIgnoreCase(url.getScheme())) throw new IOException("Monitoring requires TLS");
            request.header("Authorization", "Bearer " + Files.readString(tokenFile.get()).strip());
        }
        var response = client.send(request.build(), HttpResponse.BodyHandlers.ofInputStream());
        try (var body = response.body()) {
            if (response.statusCode() != 200) throw new IOException("Monitoring error");
            var json = mapper.readTree(body);
            if (!"success".equals(json.path("status").asText())
                    || !"vector".equals(json.at("/data/resultType").asText())) throw new IOException("Invalid monitoring result");
            var results = new ArrayList<ProfileView.Sample>();
            for (var item : json.at("/data/result")) {
                var metric = item.path("metric");
                var name = metric.path("series").asText();
                if (!ProfileView.SERIES.contains(name)) continue;
                var labels = new LinkedHashMap<String, String>();
                for (var key : ProfileView.LABELS) if (metric.has(key)) labels.put(key, metric.path(key).asText());
                double value = Double.parseDouble(item.at("/value/1").asText());
                if (Double.isFinite(value)) results.add(new ProfileView.Sample(name, labels, value));
            }
            return results;
        }
    }
}
