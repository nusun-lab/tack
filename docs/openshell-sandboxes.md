# OpenShell persona sandboxes

Tack can use OpenShell as the execution boundary for repository work without moving the Tack runtime itself into a sandbox.

## Execution model

A sandbox belongs to one **mission + persona** pair. The same persona reuses that sandbox across its AgentRuns for the mission, so repository checkouts and other working state survive routine boundaries. Different missions or personas get different sandboxes.

Tack records the sandbox name on the AgentRun and uses `/sandbox/repos` as the repository working area.

When enabled, Tack prepares required persona sandboxes synchronously for both initial and delegated AgentRuns. It waits for readiness, applies one combined network policy revision, attaches and configures the persona’s Git provider when needed, and checks Java and Maven before publishing `AgentRunScheduled`. A failed preparation leaves the batch unscheduled. Personas declared with `withoutSandbox()` skip preparation.

An Act can call `sandbox_exec` when its persona has a prepared sandbox and its tool profile allows logical server `sandbox` and tool `sandbox_exec`. Use the sandbox for repository checkout, source changes, builds, tests, and pushes.

## Git identity

When a persona has a configured source identity, Tack creates or updates an OpenShell provider for that persona, attaches it to the sandbox, and configures Git identity and credential handling in the sandbox.

When a Git identity and endpoint are available, Tack registers the provider and limits the credential helper to that HTTP(S) origin. Git redirects are disabled for that origin. GitHub mode binds the Git helper and provider to `https://github.com` and uses `GITHUB_TOKEN`. In Gitea mode set `GITEA_URL` explicitly or supply `repositoryUrl` in the AgentRun input for endpoint derivation.

## Network policy

Developer sandboxes allow outbound package access to:

- `repo.maven.apache.org`
- `maven.repository.redhat.com`
- `registry.npmjs.org`
- `pypi.org`
- `files.pythonhosted.org`

The npm rule enables `allow_encoded_slash`, which is required for scoped package paths such as `@scope/package`.

Applications can supply additional process and destination rules via a CDI `SandboxNetworkAccess` implementation. OpenShell enforces the resulting policy. A package host outside this set needs an applicable rule.

## Filesystem policy

Tack preserves OpenShell's restrictive filesystem baseline and adds `/home/tooling` as read-only so the Devfile UDI's Java, Maven, Gradle, and Node toolchains are usable without making the image toolchain writable.

Repository work remains under `/sandbox`. Common writable state is redirected there as well:

- Maven user home: `/sandbox/.m2`
- Maven local repository: `/sandbox/.m2/repository`
- Gradle user home: `/sandbox/.gradle`
- npm cache: `/sandbox/.npm`
- global Git config: `/sandbox/.gitconfig`

This keeps the developer toolchain immutable while allowing dependency caches, repository state, and Git identity configuration to persist with the persona sandbox.

Each `sandbox_exec` call selects the UBI9 Universal Developer Image's bundled JDK 21 after the login shell has loaded its profiles. It uses the image's `JAVA_HOME_21` or locates a Java 21 installation in its SDKMAN candidates, then exports `JAVA_HOME` and places that JDK first on `PATH`. This makes `java`, `javac`, and Maven use the same JDK in each call. Custom images should expose their JDK 21 through `JAVA_HOME_21` or their default Java environment.

When OpenShell supplies a sandbox CA, Tack copies the JDK truststore to `/sandbox/.m2/tack-cacerts` and imports the sandbox CA into the copy. Maven uses that truststore and OpenShell's proxy for repository downloads.

## Configuration

| Environment variable | Default | Purpose |
| --- | --- | --- |
| `AGENT_SANDBOX_OPENSHELL_ENABLED` | `false` | Enable persona sandboxes |
| `OPENSHELL_GATEWAY_HOST` | `localhost` | OpenShell gRPC host |
| `OPENSHELL_GATEWAY_PORT` | `8080` | OpenShell gRPC port |
| `OPENSHELL_GRPC_PLAIN_TEXT` | `true` | Set to `false` for TLS |
| `OPENSHELL_CLIENT_CERT` | unset | Path to the mTLS client certificate in the Tack process |
| `OPENSHELL_CLIENT_KEY` | unset | Path to the mTLS client key |
| `OPENSHELL_TRUST_STORE` | unset | Path to the gateway CA or trust store |
| `OPENSHELL_CONTROL_TIMEOUT_SECONDS` | `180` | Sandbox/provider RPC and policy status deadline |
| `OPENSHELL_PROVISION_TIMEOUT_SECONDS` | `900` | Readiness wait budget for one sandbox |
| `OPENSHELL_EXEC_TIMEOUT_SECONDS` | `120` | `sandbox_exec` command timeout |
| `OPENSHELL_SANDBOX_IMAGE` | `quay.io/devfile/universal-developer-image:ubi9-latest` | OCI image requested for new persona sandboxes |
| `AGENT_SANDBOX_OPENSHELL_MAVEN_ARGUMENTS` | unset | `MAVEN_ARGS` in the sandbox |
| `AGENT_SANDBOX_OPENSHELL_JAVA_OPTIONS` | unset | `JAVA_TOOL_OPTIONS` in the sandbox |
| `GITEA_URL` | unset | HTTP(S) endpoint for managed sandbox Git credentials |

Tack uses the pinned [OpenShell 0.1.9 gRPC protocol](../src/main/proto/README.md) for lifecycle and execution. Host, port, TLS and client credentials configure the `openshell` Quarkus gRPC client. If migrating a configuration that supplied `OPENSHELL_GATEWAY_ENDPOINT`, use the host and port settings above. For a local run, set the gateway port to the actual listener and keep it distinct from Tack’s HTTP port.

The 120-second execution timeout matters for builds, package installation, and test suites. Raise `OPENSHELL_EXEC_TIMEOUT_SECONDS` when a legitimate command needs more time rather than assuming a timed-out command failed inside the sandbox.

## Lifecycle and reset

Tack sends the configured sandbox image in the OpenShell create request rather than inheriting the gateway's default workload image.

A missing sandbox is created during admission. A provisioning sandbox is watched within the readiness budget. A Ready sandbox proceeds to initialization, and a stopped or otherwise terminal sandbox fails preparation. A readiness timeout leaves the sandbox available for inspection.

Tack retries transient sandbox lookups and policy-status locks within configured deadlines. If an acknowledged policy revision cannot be confirmed because of a temporary read failure, a later admission attempt in the same Tack process can resume observing it. Application routes can catch `SandboxAdmissionDeferredException` to try the admission again when appropriate.

A later AgentRun with the same mission and persona can reuse the sandbox. A second `POST /missions` with an already-admitted mission ID is rejected while Tack still holds that mission. Use [child-run admission](authoring.md#start-additional-agentruns) for a second run in an active mission.

For a stopped sandbox, inspect its OpenShell phase, pod, and workspace volume. Use the gateway’s native lifecycle operation to restore the same sandbox as supported by its backend and verify readiness and volume attachment before retrying Tack admission. Tack does not automatically start stopped sandboxes. Use [workspace reset](configuration.md#write-access-and-reset) only when intentionally discarding workspace state and sandbox storage.

## Troubleshooting

### Sandbox never appears

Confirm `AGENT_SANDBOX_OPENSHELL_ENABLED=true` and that the gateway is reachable. Check Tack's admission logs for the mission, persona, sandbox name, failed preparation stage, elapsed time, applicable timeout, and last known phase and conditions. Sandbox preparation occurs during admission. The selected tool profile controls whether the admitted run can call `sandbox_exec`.

### `sandbox_exec` is unavailable

The selected `ToolProfile` must explicitly allow `sandbox/sandbox_exec`. Read-only or MCP-only profiles do not receive the tool.

### Git authentication fails

Confirm the persona has the configured source identity and the repository uses the expected host. For Gitea check that `GITEA_URL` is correct when fallback discovery is required. Provider attachment prepares sandbox Git credentials; ordinary Git then performs clone, fetch, commit, and push operations.

### Package installation cannot reach a registry

Check the requested host against the sandbox package allowlist. npm scoped packages also depend on the `allow_encoded_slash` policy setting for `registry.npmjs.org`.

### A sandbox command times out

The default execution timeout is 120 seconds. Increase `OPENSHELL_EXEC_TIMEOUT_SECONDS` for valid long-running commands and keep individual agent execution steps focused.

### Reset leaves old work behind

Inspect `sandboxesDestroyed` in the reset response. Reset discovers Tack-owned sandboxes on the configured gateway, including sandboxes absent from the current process. For targeted cleanup, inventory active mission and persona pairs first and delete only known idle sandboxes through their owning OpenShell gateway.

## Deployment smoke test

Use a staging deployment with OpenShell enabled and a persona routine that can call `sandbox_exec`. For each attempt record the sandbox workload's actual image digest (container status `imageID`), pod `spec.runtimeClassName` or the platform default, Tack's readiness `elapsedMs`, and the full HTTP admission time.

1. Send a cold-start request to the normal `POST /missions` endpoint with a fresh `requestId` header and one selected persona. Use a fresh ID so the sandbox has an empty workspace and Maven cache. Use `curl -w '%{http_code} %{time_total}\n'` or equivalent to record the status and admission time. Confirm HTTP 202 and confirm the readiness and preparation log entries precede the scheduled event and routine start. Record whether the sandbox node had the image cached.
2. Have the routine use Tack's `sandbox_exec` to create the fixture below under `/sandbox/repos/tack-maven-smoke` and run `java -version && javac -version && mvn -version && mvn -B clean test` there. Verify Java 21 for all three tools, the test passes, and Commons Lang was downloaded to `/sandbox/.m2/repository/org/apache/commons/commons-lang3/3.17.0/`.
3. After the first run finishes, have a coordinator in the same mission submit another AgentRun for the same sandbox-enabled persona through child-run admission. Have this run use a separate `sandbox_exec` call in the existing fixture directory to run `java -version && javac -version && mvn -version && mvn -B -o clean test`. Verify the sandbox name is unchanged, readiness is immediate, Java is still 21, and the offline build passes without recreating the fixture. Record the warm admission time separately.
4. To validate timeout recovery, use a short provisioning budget on staging and arrange a sandbox startup longer than that budget. Verify the failed admission publishes no scheduled event and leaves the sandbox available for inspection. After it becomes ready, confirm that the failed initial submission did not admit the mission, then retry with the same request ID and persona. Verify developer dependency downloads and any configured Git clone work before marking the smoke test complete.

Set the external HTTP client's timeout and the OpenShift Route or proxy budget to cover total synchronous admission. One request may wait for several personas in sequence and for post-readiness policy, provider, and Git operations. Size those budgets from observed cold-start timings and the configured stage timeouts. Apply cluster-level timeout changes as a deployment follow-up.

Use this fixture `pom.xml`.

```xml
<project>
  <modelVersion>4.0.0</modelVersion>
  <groupId>us.nusun</groupId>
  <artifactId>tack-maven-smoke</artifactId>
  <version>1.0.0</version>
  <properties>
    <maven.compiler.release>21</maven.compiler.release>
  </properties>
  <dependencies>
    <dependency>
      <groupId>org.apache.commons</groupId>
      <artifactId>commons-lang3</artifactId>
      <version>3.17.0</version>
    </dependency>
    <dependency>
      <groupId>org.junit.jupiter</groupId>
      <artifactId>junit-jupiter</artifactId>
      <version>5.11.4</version>
      <scope>test</scope>
    </dependency>
  </dependencies>
  <build>
    <plugins>
      <plugin>
        <artifactId>maven-compiler-plugin</artifactId>
        <version>3.14.0</version>
      </plugin>
      <plugin>
        <artifactId>maven-surefire-plugin</artifactId>
        <version>3.5.3</version>
      </plugin>
    </plugins>
  </build>
</project>
```

Save this as `src/test/java/SmokeTest.java`. `List.getFirst()` also checks that the test compiles against the Java 21 API.

```java
import java.util.List;
import org.apache.commons.lang3.StringUtils;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

class SmokeTest {
    @Test
    void linksDownloadedDependencyAndRunsOnJava21() {
        assertEquals(21, Runtime.version().feature());
        assertEquals("Tack", StringUtils.capitalize(List.of("tack").getFirst()));
    }
}
```
