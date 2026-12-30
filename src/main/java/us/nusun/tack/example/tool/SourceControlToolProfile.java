package us.nusun.tack.example.tool;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import us.nusun.tack.framework.tool.ToolProfileProvider;
import us.nusun.tack.framework.tool.ToolProfile;

import java.util.List;

@ApplicationScoped
public class SourceControlToolProfile implements ToolProfileProvider {
    public static final String ID = "source-control";

    private final ScmMcpServer scm;

    @Inject
    public SourceControlToolProfile(
            ScmMcpServer scm) {
        this.scm = scm;
    }

    @Override
    public List<ToolProfile> toolProfiles() {
        return List.of(ToolProfile.builder(ID)
                .mcpServer(scm.definition())
                .allowTools(scm.id(), scm.sourceReads())
                .promptGuidance(RepositoryWritingGuidance.DISCOVERY + """
                        Read the exact file, tree or PR needed. Use the configured build system for CI evidence.
                        """)
                .build());
    }
}
