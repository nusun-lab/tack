package us.nusun.tack.example.tool;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.enterprise.context.ApplicationScoped;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import us.nusun.tack.framework.tool.McpServerDefinition;
import us.nusun.tack.framework.tool.ToolProfile;
import us.nusun.tack.framework.tool.ToolProfileProvider;

import java.util.List;

@ApplicationScoped
public class DeveloperHubToolProfile implements ToolProfileProvider {
    public static final String ID = "developer-hub-discovery";
    public static final String SERVER = "developer-hub";
    private static final String CATALOG_IDENTITY = """
            Use a specific lowercase business capability. Omit the System prefix, entity-type
            suffix and generic names like api. The template adds these to the repository name.
            Catalog names are shared across Systems within a kind and namespace. Check the
            literal form value with query-catalog-entities before execute-template:
            API: {"kind":"API","name":"<apiId>","verbose":true}
            Component: {"kind":"Component","name":"<componentName>","verbose":true}
            A repository lookup cannot establish availability. Reuse a matching owner here.
            If another System owns the name, choose a more specific capability and check again.
            Copy the available name unchanged to the form.
            """;
    private static final String PUBLICATION_READS = """
            A catalog API can be an unpublished draft. Until the authored API and its System wiring
            have merged, stop before build lookup. Read tekton.dev/v1 PipelineRun and TaskRun only
            in this System's verified development namespace. An empty result or denied read is
            not a reason to probe guessed namespaces, other projects or unrelated pods.
            After git fetch in the API clone let Git expand the clone TaskRun COMMIT's unique
            prefix. Never retype the full hash. In one command with the verified Apicurio Route,
            group and artifact, use the same shell variable for both reads:
              dir=$(mktemp -d) &&
              v=$(git rev-parse --verify '<first 12 hex digits>^{commit}') && echo "$v" &&
              git show "$v:specification.yaml" > "$dir/source" &&
              curl -fsS "$route/apis/registry/v3/groups/$group/artifacts/$artifact/versions/$v/content" -o "$dir/published" &&
              cmp "$dir/source" "$dir/published"
            Match the printed full revision to the TaskRun. On 404 check this artifact's versions.
            Stay on this API. Other artifacts and alternate endpoints cannot verify its publication.
            """;
    public static final String SYSTEM = "developer-hub-system";
    public static final String GOLDEN_PATHS = "developer-hub-golden-paths";
    public static final String PROVIDER = "developer-hub-provider";

    public static final String DRAFT = "developer-hub-draft";
    public static final String TASK = "developer-hub-task";
    public static final String CONTRACT = "developer-hub-contract";
    public static final String PUBLICATION = "developer-hub-publication";
    private static final String TASK_LOGS = "scaffolder-mcp-extras.get-scaffolder-task-logs";
    private static final String QUERY = "software-catalog-mcp-extras.query-catalog-entities";
    static final String CATALOG_LOOKUP = """
            Reuse verified repository coordinates. For a missing map start query-catalog-entities
            with {"kind":"System","name":"<exact mission System name>","verbose":true}.
            Follow hasPart by kind and name with verbose=true for SCM annotations. Always include
            name for Systems, Components and APIs. A kind-only list will be denied.
            Keep the complete source URL as the verified locator. An owner/repo fragment
            extracted from that URL is useful for SCM arguments only.
            """;
    private static final String TECHDOCS = "techdocs-mcp-extras.retrieve-techdocs-content";
    private static final String TEMPLATE_METADATA = "scaffolder-mcp-extras.fetch-template-metadata";
    private static final String EXECUTE_TEMPLATE = "scaffolder-mcp-extras.execute-template";
    private final McpServerDefinition server;
    private final ScmMcpServer scm;
    private final OpenShiftObservationToolProfile observations;
    private final ObjectMapper mapper;
    private final KaneoMcpServer kaneo;

    public DeveloperHubToolProfile(@ConfigProperty(name = "agent.tool.mcp.developer-hub.url") String url,
                                   ScmMcpServer scm, OpenShiftObservationToolProfile observations,
                                   ObjectMapper mapper, KaneoMcpServer kaneo) {
        this.kaneo = kaneo;
        this.scm = scm;
        this.observations = observations;
        this.mapper = mapper;
        server = McpServerDefinition.builder(SERVER).url(url).build();
    }

    @Override
    public List<ToolProfile> toolProfiles() {
        return List.of(addCatalogRead(ToolProfile.builder(ID)).allowTool(SERVER, TECHDOCS).build(),
                provisioning(SYSTEM), provisioning(GOLDEN_PATHS), provisioning(PROVIDER),
                ToolProfile.builder(DRAFT)
                        .mcpServer(server).allowTool(SERVER, TASK_LOGS)
                        .mcpServer(scm.definition())
                        .allowTools(scm.id(), "get_file_contents", "list_pull_requests", "pull_request_read")
                        .build(),
                scm.allowNormalMerges(addNamedCatalogRead(ToolProfile.builder(TASK))
                        .allowTool(SERVER, TASK_LOGS)
                        .mcpServer(scm.definition())
                        .allowTools(scm.id(), scm.deliveryReads())
                        .denyTools(scm.id(), "search_repos", "search_repositories"), mapper).build(),
                delivery(CONTRACT).allowTool("sandbox", "sandbox_exec")
                        .allowTool(KaneoMcpServer.ID, "create_task_comment")
                        .promptGuidance(RepositoryWritingGuidance.REPOSITORY_GUIDANCE + """
                                Author on a branch of the generated API repository. A missing target belongs
                                to contract discovery. Never create a substitute repository via shell or SCM API.
                                """)
                        .allowTools(scm.id(), scm.authoringTools()).build(),
                observations.addTo(delivery(PUBLICATION))
                        .promptGuidance(PUBLICATION_READS + OpenShiftObservationToolProfile.BUILD_NAMESPACE
                                + OpenShiftObservationToolProfile.RESOURCES)
                        .allowTool("sandbox", "sandbox_exec").build());
    }

    private ToolProfile provisioning(String id) {
        var profile = PROVIDER.equals(id)
                ? addNamedCatalogRead(ToolProfile.builder(id))
                        .mcpServer(scm.definition()).allowTools(scm.id(), scm.pullRequestReads())
                        .allowTool(scm.id(), "get_file_contents")
                        .promptGuidance(CATALOG_IDENTITY + """
                                Verify each API ref resolves to the repository that published the pinned
                                version. A repository name alone cannot establish the API identity.
                                In the build namespace each
                                API X owns the Tekton names X-api and X-api-release. A Component uses its
                                own name and a -release binding. Check all System APIs before submitting, including
                                for clients. Use a different name if a proposed Story name collides.
                                """)
                : delivery(id);
        if (GOLDEN_PATHS.equals(id)) {
            profile.promptGuidance(CATALOG_IDENTITY);
        }
        return profile.allowTools(SERVER, TEMPLATE_METADATA, EXECUTE_TEMPLATE)
                .rejectToolArguments(SERVER, EXECUTE_TEMPLATE, args -> templateRejection(id, args))
                .build();
    }

    private ToolProfile.Builder delivery(String id) {
        return addDeliveryReads(ToolProfile.builder(id))
                .mcpServer(scm.definition())
                .allowTools(scm.id(), scm.deliveryReads())
                .mcpServer(kaneo.definition())
                .allowTools(KaneoMcpServer.ID, "list_workspaces", "list_projects", "search", "list_tasks",
                        "get_task", "list_task_comments");
    }

    private String templateRejection(String id, String arguments) {
        try {
            var request = mapper.readTree(arguments);
            if (request == null || !request.isObject()) {
                return "Supply a native scaffolder request object.";
            }
            if (request.has("secrets")) {
                return "Use the platform's configured credentials. Caller-supplied scaffolder secrets are disabled.";
            }
            String ref = request.path("templateRef").asText();
            String template = ref.substring(ref.lastIndexOf('/') + 1);
            if (PROVIDER.equals(id)) {
                if (!"component-golden-path".equals(template)) {
                    return "Use platform for the System and contract for APIs.";
                }
                var values = request.path("values");
                if (!values.path("implementsApi").isBoolean()) {
                    return "Set implementsApi to true for a provider or false for a client.";
                }
                if (values.path("implementsApi").asBoolean()) {
                    if (!values.path("providedApiVersion").asText().matches("[0-9a-f]{40}")) {
                        return "Use the verified publication clone COMMIT for the provided API.";
                    }
                } else if (values.hasNonNull("apiRef") || values.hasNonNull("providedApiVersion")) {
                    return "For a client omit apiRef and providedApiVersion. List dependencies in consumedApis.";
                }
            } else if (GOLDEN_PATHS.equals(id)) {
                if (!"openapi-specification-golden-path".equals(template)) {
                    return "Only an API draft belongs in contract. Use platform for the System and provider for Components.";
                }
                if (request.path("values").hasNonNull("specificationFile")) {
                    return "Create the draft without specificationFile. Submit the contract through a reviewed API PR.";
                }
            } else if (!"system-golden-path".equals(template)) {
                return "Only create the System here. Use contract for APIs and provider for Components.";
            }
            return null;
        } catch (JsonProcessingException | IllegalArgumentException invalid) {
            return "Supply a native scaffolder request object.";
        }
    }

    ToolProfile.Builder addDeliveryReads(ToolProfile.Builder profile) {
        return addNamedCatalogRead(profile).allowTool(SERVER, TECHDOCS);
    }

    // Delivery starts from the mission System. Domain and platform discovery remain available.
    ToolProfile.Builder addNamedCatalogRead(ToolProfile.Builder profile) {
        return addCatalogRead(profile).rejectToolArguments(SERVER, QUERY, arguments -> {
            try {
                var query = mapper.readTree(arguments);
                if (query != null && (!query.path("name").asText("").isBlank()
                        || List.of("domain", "resource", "template", "group").contains(
                                query.path("kind").asText("").toLowerCase(java.util.Locale.ROOT)))) {
                    return null;
                }
            } catch (JsonProcessingException ignored) {
                // Return the same actionable guidance for an unreadable query.
            }
            return "Supply name. Start with kind System, this mission's exact System name and verbose=true. "
                    + "Follow hasPart by name. No matching System means check this mission's repository and "
                    + "activation before provisioning. Never choose another project by description.";
        });
    }

    private ToolProfile.Builder addCatalogRead(ToolProfile.Builder profile) {
        return profile.mcpServer(server).allowTool(SERVER, QUERY);
    }
}
