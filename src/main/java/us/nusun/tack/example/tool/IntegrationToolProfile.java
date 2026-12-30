package us.nusun.tack.example.tool;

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

    @Inject
    public IntegrationToolProfile(
            KaneoMcpServer kaneo,
            ScmMcpServer scm,
            OpenShiftObservationToolProfile observations) {
        this.kaneo = kaneo;
        this.scm = scm;
        this.observations = observations;
    }

    @Override
    public List<ToolProfile> toolProfiles() {
        return List.of(observations.addResourceReads(ToolProfile.builder(ID))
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
                .allowTools(scm.id(), scm.integrationTools())
                .promptGuidance(KaneoWorkGuidance.PROJECT + KaneoWorkGuidance.TASKS + RepositoryWritingGuidance.DISCOVERY
                        + RepositoryWritingGuidance.CLIENT_TARGET + BrowserGuidance.COVERAGE + """
                        - Use the exact repository and PR reference. Look up the linked Kaneo ticket if one exists.
                        - For an Architect-authored specification PR, first read list_task_comments on the Kaneo
                          Epic. Match Developer APPROVE to the exact current PR head. SCM reviews, mergeability
                          and clean lint cannot replace this. REQUEST CHANGES requires author correction.
                          No approval or a changed head means hold BOTH the API and its System wiring for fresh
                          review. Continue with unrelated work. Include the approving comment ID in the receipt.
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
                          new head. Recheck the diff and validation against it. Renew API review for a changed head.
                          A method change, a recreated PR, or an approval comment leaves ancestry unchanged.
                          Use only a normal merge of the verified head. Stop when the repository shows the PR closed or merged.
                        """)
                .build());
    }
}
