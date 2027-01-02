package us.nusun.tack.example.tool;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import us.nusun.tack.framework.tool.ToolProfileProvider;
import us.nusun.tack.framework.tool.ToolProfile;

import java.util.List;

@ApplicationScoped
public class IntegrationToolProfile implements ToolProfileProvider {
    public static final String ID = "integration";

    private final KaneoMcpServer kaneo;
    private final ScmMcpServer scm;
    private final OpenShiftObservationToolProfile observations;
    private final ObjectMapper mapper;

    @Inject
    public IntegrationToolProfile(
            KaneoMcpServer kaneo,
            ScmMcpServer scm,
            OpenShiftObservationToolProfile observations,
            ObjectMapper mapper) {
        this.kaneo = kaneo;
        this.scm = scm;
        this.observations = observations;
        this.mapper = mapper;
    }

    @Override
    public List<ToolProfile> toolProfiles() {
        var profile = observations.addResourceReads(ToolProfile.builder(ID))
                .mcpServer(kaneo.definition())
                .mcpServer(scm.definition())
                .allowTools(KaneoMcpServer.ID,
                        "whoami",
                        "list_workspaces",
                        "list_projects",
                        "list_tasks",
                        "search",
                        "get_task",
                        "get_task_by_ticket_id",
                        "get_task_relations",
                        "list_task_comments")
                .allowTools(scm.id(), scm.integrationReads())
                .promptGuidance(KaneoWorkGuidance.PROJECT + KaneoWorkGuidance.TASKS + RepositoryWritingGuidance.DISCOVERY
                        + RepositoryWritingGuidance.CLIENT_TARGET + OpenShiftObservationToolProfile.BUILD_NAMESPACE
                        + OpenShiftObservationToolProfile.RESOURCES
                        + BrowserGuidance.COVERAGE + """
                        - Use the exact repository and PR reference. Look up the linked Kaneo ticket if one exists.
                        - Compare specification.yaml at base and head. An initial contract replaces the
                          generated placeholder with its first operations. Review and merge it yourself
                          without a Developer verdict. Check the Epic's journeys and failure cases,
                          authorization, retries, schema constraints, media types and examples.
                          For an established API require Developer APPROVE on the Epic for this exact
                          repository, PR and head. Cite that comment. Hold the revision and its wiring
                          for missing or stale approval. Return requested changes to the author.
                          Preserve native approval rules in either case.
                        - Before each merge, compare the current PR diff and validation against the linked task or
                          the golden-path configuration change that produced the PR. Hold a mismatched PR and surface the gap. A correctly scoped partial
                          PR can merge with relevant validation and explicit remaining criteria; omit completion claims.
                          For a specification.yaml change require successful CF-IDP Spectral validation of this head.
                          If missing or failed, return the exact PR and required check for the author to address.
                          A generic OpenAPI validator cannot establish example validity. Hold API wiring while the
                          contract is a draft or its required review is pending.
                          For a missing runtime resource, read pom.xml at the contribution head first. In generated
                          Camel providers Apicurio downloads the pinned contract at initialize. Maven packages
                          target/generated-resources/openapi on the classpath. Check the pin, filename, resource
                          mapping and passing tests before requesting any source change. Keep generated files out
                          of Git. Once a concern is resolved, reuse matching review evidence and proceed now.
                          Verify current head, base, mergeability and conflicts.
                          Attempt a merge once for the verified head and base. On a persistent rejection, record the
                          exact PR, head, base and reason. For an outdated branch, ask the author to integrate the latest
                          main into the same contribution branch and rerun checks. A branch update creates a
                          new head. Recheck the diff and validation against it. Renew any required review for a changed head.
                          A method change, a recreated PR, or an approval comment leaves ancestry unchanged.
                          Use a normal merge. Omit force_merge. A branch update alone cannot fix a failed
                          assertion. Verify the actual correction in the reviewed file, including when a
                          passing local copy differs from the PR. Stop when the PR is closed or merged.
                        """);
        return List.of(scm.allowNormalMerges(profile, mapper).build());
    }
}
