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
                .allowTools(scm.id(), scm.authoringTools())
                .promptGuidance(RepositoryWritingGuidance.REPOSITORY_GUIDANCE + """
                        Limit changes to docs/project-basics.md in the established system repository.
                        """)
                .build());
    }
}
