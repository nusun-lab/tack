package us.nusun.tack.example.tool;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Optional;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ScmMcpServerTest {
    private static final String GITEA = "https://gitea.example/mcp";
    private static final String GITHUB = "https://github.example/mcp";

    @Test
    void githubSeparatesReadContributionAndMerge() {
        var scm = new ScmMcpServer("github", Optional.empty(), Optional.of(GITHUB));
        assertEquals(GITHUB, scm.definition().url());
        assertEquals("Bearer %s", scm.definition().authHeaderValueFormat());
        var read = new SourceControlToolProfile(scm).toolProfiles().getFirst();
        assertTrue(read.allowsTool("github", "search_repositories"));
        assertFalse(read.allowsTool("gitea", "search_repos"));
        assertFalse(read.allowsTool("github", "create_pull_request"));
        var kaneo = new KaneoMcpServer("https://kaneo.example/mcp");
        var observation = new OpenShiftObservationToolProfile("https://observer.example/mcp", Optional.empty());
        var developer = new SourceControlWriteToolProfile(scm, kaneo, observation).toolProfiles().getFirst();
        assertTrue(developer.allowsTool("github", "create_pull_request"));
        assertTrue(developer.allowsTool("github", "fork_repository"));
        assertFalse(developer.allowsTool("github", "merge_pull_request"));
        assertFalse(developer.allowsTool("github", "create_repository"));
        var merge = new IntegrationToolProfile(kaneo, scm, observation, new ObjectMapper()).toolProfiles().getFirst();
        assertTrue(merge.promptGuidance().contains("Spectral validation of this head"));
        assertTrue(merge.allowsTool("github", "merge_pull_request"));
        assertFalse(merge.allowsTool("github", "push_files"));
        assertTrue(merge.allowsTool("github", "pull_request_read"));
        assertTrue(merge.allowsTool("github", "get_file_contents"));
        assertTrue(merge.allowsTool("openshift", "resources_list"));
        assertFalse(merge.allowsTool("openshift", "resources_delete"));
    }

    @Test
    void giteaUsesItsNativeToolsAndCredentials() {
        var scm = new ScmMcpServer("gitea", Optional.of(GITEA), Optional.empty());
        assertEquals(GITEA, scm.definition().url());
        assertEquals("token %s", scm.definition().authHeaderValueFormat());
        assertEquals("2026-07-28", scm.definition().protocolVersion());
        var read = new SourceControlToolProfile(scm).toolProfiles().getFirst();
        assertTrue(read.allowsTool("gitea", "get_dir_contents"));
        assertTrue(read.allowsTool("gitea", "branch_read"));
        assertFalse(read.allowsTool("github", "get_file_contents"));
        assertFalse(read.allowsTool("gitea", "pull_request_write"));
    }

    @Test
    void invalidSelectionCannotFallBackToAnotherServer() {
        assertThrows(IllegalArgumentException.class, () -> new ScmMcpServer("github", Optional.of(GITEA), Optional.empty()));
        assertThrows(IllegalArgumentException.class, () -> new ScmMcpServer("other", Optional.of(GITEA), Optional.of(GITHUB)));
    }
}
