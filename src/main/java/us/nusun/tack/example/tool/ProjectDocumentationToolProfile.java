package us.nusun.tack.example.tool;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import us.nusun.tack.framework.tool.ToolProfileProvider;
import us.nusun.tack.framework.tool.ToolProfile;

import java.util.List;

@ApplicationScoped
public class ProjectDocumentationToolProfile implements ToolProfileProvider {
    public static final String ID = "project-documentation";

    private final ScmMcpServer scm;

    @Inject
    public ProjectDocumentationToolProfile(
            ScmMcpServer scm) {
        this.scm = scm;
    }

    @Override
    public List<ToolProfile> toolProfiles() {
        return List.of(ToolProfile.builder(ID)
                .mcpServer(scm.definition())
                .allowTool("sandbox", "sandbox_exec")
                .allowTools(scm.id(), scm.contributionTools())
                .promptGuidance(RepositoryWritingGuidance.REPOSITORY_GUIDANCE + """
                        Use the established System repository exclusively. Start from its current main.
                        If the repo is unknown, look up the mission System by name via the SCM tools.
                        Reuse your checkout, branch and existing PR after interruptions. A merged PR needs
                        a fresh branch from upstream main for any revision. Inspect only the relevant pages
                        and the System wiring. Use a single shell command to check the diff and local links.
                        Confirm kind System in catalog-info.yaml. Write only your assigned pages and navigation.
                        Write only for a material change in user steps, system design, navigation or recovery.
                        Describe current behavior, decisions, limitations and how to repeat the checks.
                        Skip status updates, release chronology and suite counts. Batch related corrections.
                        Explain how to find the running revision. Pod names, build receipts, test reports
                        and acceptance next steps expire quickly and belong in Kaneo. Keep coordination
                        in Mattermost. Link to the records instead of copying them into the handbook.
                        Contribute via a branch on your existing fork, creating a fork only if required.
                        Use <login>:<branch> as head on the upstream PR. For direct contributors a topic
                        branch upstream is fine. Inspect the diff and links. Reuse your open docs PR, avoid
                        empty commits and return its exact upstream locator for Architect integration.
                        """)
                .build());
    }
}
