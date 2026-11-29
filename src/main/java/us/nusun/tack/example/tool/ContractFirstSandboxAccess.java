package us.nusun.tack.example.tool;

import jakarta.enterprise.context.ApplicationScoped;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import us.nusun.tack.framework.run.Mission;
import us.nusun.tack.framework.sandbox.MissionSandboxAccess;
import us.nusun.tack.framework.sandbox.grpc.NetworkBinary;
import us.nusun.tack.framework.sandbox.grpc.NetworkEndpoint;
import us.nusun.tack.framework.sandbox.grpc.NetworkPolicyRule;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

@ApplicationScoped
public class ContractFirstSandboxAccess implements MissionSandboxAccess {
    private static final Pattern MAVEN_COMMAND = Pattern.compile("\\bmvnw?\\b");

    // The Apicurio Maven plugin uses Vert.x directly. Use the existing inspected
    // OpenShell endpoint for its one credential-free contract read.
    private static final String REGISTRY_SETUP = """
            tack_registry_dir=$(mktemp -d /sandbox/.tack-registry.XXXXXX) || exit 1
            tack_registry_pid=
            trap 'if test -n "$tack_registry_pid"; then kill "$tack_registry_pid" 2>/dev/null || :; fi
                  rm -rf -- "$tack_registry_dir"' EXIT
            python3 - "$tack_registry_dir/port" '%s' '%s' <<'TACK_REGISTRY_PROXY' &
            import http.server
            import pathlib
            import re
            import subprocess
            import sys

            port_file, host, artifact = sys.argv[1:]
            allowed_path = re.compile(re.escape(artifact) + r"/versions/[0-9a-f]{40}/content")

            class RegistryRead(http.server.BaseHTTPRequestHandler):
                def do_GET(self):
                    if not allowed_path.fullmatch(self.path):
                        self.send_error(403)
                        return
                    result = subprocess.run(
                        ["/usr/bin/curl", "-q", "--proto", "=https", "--fail", "--silent",
                         "--show-error", "--max-time", "20", "--max-filesize", "1048576",
                         "https://" + host + self.path],
                        capture_output=True, check=False,
                    )
                    if result.returncode:
                        self.send_error(502, "Published contract could not be retrieved")
                        return
                    self.send_response(200)
                    self.send_header("Content-Type", "application/octet-stream")
                    self.send_header("Content-Length", str(len(result.stdout)))
                    self.end_headers()
                    self.wfile.write(result.stdout)

                def log_message(self, *_):
                    pass

            with http.server.HTTPServer(("127.0.0.1", 0), RegistryRead) as server:
                output = pathlib.Path(port_file)
                temporary = output.with_suffix(".tmp")
                temporary.write_text(str(server.server_port), encoding="ascii")
                temporary.replace(output)
                server.serve_forever()
            TACK_REGISTRY_PROXY
            tack_registry_pid=$!
            for tack_attempt in 1 2 3 4 5; do
                if test -s "$tack_registry_dir/port"; then break; fi
                sleep 1
            done
            test -s "$tack_registry_dir/port" || { echo "Contract registry relay did not start" >&2; exit 1; }
            tack_registry_port=$(cat "$tack_registry_dir/port")
            export MAVEN_ARGS="${MAVEN_ARGS:-} -Dschema.registry.api.url=http://127.0.0.1:$tack_registry_port/apis/registry/v3"
            """;

    private final ContractFirstScope scope;
    private final String registryHost;
    private final String routerDomain;
    private final String registryGroup;
    private final String spectralRulesUrl;

    public ContractFirstSandboxAccess(ContractFirstScope scope,
                                      @ConfigProperty(name = "agent.cf-idp.registry-host") String registryHost,
                                      @ConfigProperty(name = "agent.cf-idp.router-domain") String routerDomain,
                                      @ConfigProperty(name = "agent.cf-idp.registry-group") String registryGroup,
                                      @ConfigProperty(name = "agent.cf-idp.spectral-rules-url") String spectralRulesUrl) {
        this.scope = scope;
        this.registryHost = registryHost;
        this.routerDomain = routerDomain;
        this.registryGroup = registryGroup;
        this.spectralRulesUrl = spectralRulesUrl;
    }

    @Override
    public List<NetworkPolicyRule> rules(Mission mission) {
        if (!scope.hasMissionScope(mission) || registryHost.isBlank() || routerDomain.isBlank() || registryGroup.isBlank()) {
            return List.of();
        }
        String system = scope.system(mission);
        String contract = artifactPath(system) + "/**";
        List<NetworkPolicyRule> rules = new ArrayList<>();
        rules.add(rule("tack-contract-registry", registryHost, contract, "read-only").toBuilder()
                .addBinaries(NetworkBinary.newBuilder()
                        .setPath("/home/tooling/.sdkman/candidates/java/21.*/bin/java"))
                .build());
        rules.add(rule("tack-development-service", applicationHost(system), "/**", "full"));
        if (!spectralRulesUrl.isBlank()) {
            URI ruleset = URI.create(spectralRulesUrl);
            if ("https".equals(ruleset.getScheme()) && ruleset.getHost() != null) {
                rules.add(rule("tack-contract-validation", ruleset.getHost(), ruleset.getRawPath(), "read-only"));
            }
        }
        return List.copyOf(rules);
    }

    @Override
    public String executionSetup(Mission mission, String command) {
        if (!scope.hasMissionScope(mission) || !MAVEN_COMMAND.matcher(command).find()
                || !registryHost.matches("[A-Za-z0-9.-]+") || !registryGroup.matches("[A-Za-z0-9.-]+")) {
            return "";
        }
        return REGISTRY_SETUP.formatted(registryHost, artifactPath(scope.system(mission)));
    }

    public String spectralRulesUrl() {
        return spectralRulesUrl;
    }

    public String registryVersions(String system) {
        return "https://" + registryHost + artifactPath(system) + "/versions";
    }

    private String artifactPath(String system) {
        return "/apis/registry/v3/groups/" + registryGroup + "." + system.replace("-", "")
                + "/artifacts/" + system + "-api";
    }

    public String applicationHost(String system) {
        return system + "-app-" + system + "-dev." + routerDomain;
    }

    private static NetworkPolicyRule rule(String name, String host, String path, String access) {
        return NetworkPolicyRule.newBuilder().setName(name)
                .addBinaries(NetworkBinary.newBuilder().setPath("/usr/bin/curl"))
                .addEndpoints(NetworkEndpoint.newBuilder().setHost(host).setPath(path)
                        .setPort(443).addPorts(443).setProtocol("rest").setEnforcement("enforce").setAccess(access))
                .build();
    }
}
