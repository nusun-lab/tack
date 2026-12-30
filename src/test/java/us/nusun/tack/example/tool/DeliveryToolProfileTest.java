package us.nusun.tack.example.tool;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.camel.impl.DefaultCamelContext;
import org.apache.camel.model.Model;
import org.apache.camel.model.ToDefinition;
import org.junit.jupiter.api.Test;
import us.nusun.tack.example.routine.ApplicationDeveloperRoutine;
import us.nusun.tack.example.routine.ArchitectRoutine;
import us.nusun.tack.framework.run.AgentRunStore;
import us.nusun.tack.framework.tool.ToolProfile;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class DeliveryToolProfileTest {
    private static final String URL = "https://example.org/mcp";
    private final ScmMcpServer scm = new ScmMcpServer("gitea", Optional.of(URL), Optional.empty());
    private final KaneoMcpServer kaneo = new KaneoMcpServer(URL);
    private final MattermostMcpServer chat = new MattermostMcpServer(URL);
    private final OpenShiftObservationToolProfile observer = new OpenShiftObservationToolProfile(URL, Optional.empty());
    private final DeveloperHubToolProfile hub = new DeveloperHubToolProfile(URL, scm, observer, chat, new ObjectMapper(), kaneo);

    @Test
    void onlyOnboardingResolvesAndInvitesMembersAfterProjectSetup() {
        var profiles = new WorkspaceCoordinationToolProfile(kaneo, chat).toolProfiles();
        var setup = profiles.stream().filter(p -> p.id().equals(WorkspaceCoordinationToolProfile.ID)).findFirst().orElseThrow();
        var arrivals = profiles.stream().filter(p -> p.id().equals(WorkspaceCoordinationToolProfile.ONBOARDING_ID)).findFirst().orElseThrow();
        for (var tool : java.util.List.of("get_channel_members", "get_user_by_username", "search_users",
                "add_user_to_channel", "post_message")) {
            assertFalse(setup.allowsTool("mattermost", tool));
            assertTrue(arrivals.allowsTool("mattermost", tool));
        }
        assertTrue(setup.allowsTool("mattermost", "create_channel"));
        assertTrue(setup.allowsTool("kaneo", "create_project"));
        assertFalse(arrivals.allowsTool("mattermost", "create_channel"));
        assertFalse(arrivals.allowsTool("kaneo", "create_project"));
        assertTrue(arrivals.allowsTool("kaneo", "get_project"));
    }

    @Test
    void integrationCanLocateFilesOnTheReviewedHeadWithoutWritingSource() {
        var github = new ScmMcpServer("github", Optional.empty(), Optional.of(URL));
        for (var provider : java.util.List.of(scm, github)) {
            var integration = new IntegrationToolProfile(kaneo, provider, observer, new ObjectMapper()).toolProfiles().getFirst();
            assertTrue(integration.allowsTool(provider.id(), "get_repository_tree"));
            assertTrue(integration.allowsTool(provider.id(), "get_file_contents"));
            assertFalse(integration.allowsTool(provider.id(), "push_files"));
            assertFalse(integration.allowsTool(provider.id(), "create_or_update_file"));
        }
    }

    @Test
    void integrationAndWiringKeepNormalMergesAndRejectForcedMerges() {
        var integration = new IntegrationToolProfile(kaneo, scm, observer, new ObjectMapper()).toolProfiles().getFirst();
        var task = hub.toolProfiles().stream().filter(p -> p.id().equals(DeveloperHubToolProfile.TASK))
                .findFirst().orElseThrow();
        for (var profile : java.util.List.of(integration, task)) {
            var tool = "pull_request_write";
            assertTrue(profile.allowsTool("gitea", tool));
            assertNull(profile.argumentRejection("gitea", tool, "{\"method\":\"merge\",\"head_commit_id\":\"abc\"}"));
            assertNull(profile.argumentRejection("gitea", tool, "{\"method\":\"merge\",\"force_merge\":false}"));
            assertNull(profile.argumentRejection("gitea", tool, "{\"method\":\"update_branch\"}"));
            assertNotNull(profile.argumentRejection("gitea", tool, "{\"method\":\"merge\",\"force_merge\":true}"));
            assertNotNull(profile.argumentRejection("gitea", tool, "{\"method\":\"merge\",\"force_merge\":\"true\"}"));
        }
    }

    @Test
    void staffingFindsTestAndReviewWorkWithoutInspectingImplementation() {
        var github = new ScmMcpServer("github", Optional.empty(), Optional.of(URL));
        for (var provider : java.util.List.of(scm, github)) {
            var profiles = new WorkspaceReadonlyToolProfile(kaneo, provider, chat, observer, hub).toolProfiles();
            var staffing = profiles.stream()
                    .filter(p -> WorkspaceReadonlyToolProfile.STATUS_ID.equals(p.id())).findFirst().orElseThrow();
            assertTrue(staffing.allowsTool("kaneo", "get_task"));
            assertTrue(staffing.allowsTool("mattermost", "get_channel_messages"));
            assertFalse(staffing.allowsTool(provider.id(), provider == github ? "search_repositories" : "search_repos"));
            assertFalse(staffing.allowsTool(provider.id(), "list_pull_requests"));
            assertFalse(staffing.allowsTool(provider.id(), "pull_request_read"));
            assertFalse(staffing.allowsTool(provider.id(), "get_file_contents"));
            assertFalse(staffing.allowsTool(provider.id(), "get_repository_tree"));
            assertFalse(staffing.allowsTool("kaneo", "update_task_status"));
            var planning = profiles.stream()
                    .filter(p -> WorkspaceReadonlyToolProfile.PLANNING_ID.equals(p.id())).findFirst().orElseThrow();
            assertTrue(planning.allowsTool(provider.id(), "list_pull_requests"));
            assertTrue(planning.allowsTool(provider.id(), "pull_request_read"));
            assertFalse(planning.allowsTool(provider.id(), "pull_request_write"));
            assertFalse(planning.allowsTool(provider.id(), "get_file_contents"));
            assertFalse(planning.allowsTool("kaneo", "update_task_status"));
        }
    }

    @Test
    void engineersRecheckAssignmentsAndReviewsWithoutFullDiscoveryAfterWaiting() throws Exception {
        try (var context = new DefaultCamelContext()) {
            context.addRoutes(new ApplicationDeveloperRoutine(new AgentRunStore()));
            context.addRoutes(new ArchitectRoutine(new AgentRunStore(), "domain", "docs", "rules"));
            var model = context.getCamelContextExtension().getContextPlugin(Model.class);
            var updates = new WorkspaceReadonlyToolProfile(kaneo, scm, chat, observer, hub).toolProfiles()
                    .stream().filter(p -> WorkspaceReadonlyToolProfile.UPDATES_ID.equals(p.id())).findFirst().orElseThrow();
            assertTrue(updates.allowsTool("kaneo", "whoami"));
            assertTrue(updates.allowsTool("kaneo", "list_tasks"));
            assertTrue(updates.allowsTool("kaneo", "list_task_comments"));
            assertTrue(updates.allowsTool("mattermost", "get_channel_messages"));
            assertTrue(updates.allowsTool("gitea", "list_pull_requests"));
            assertFalse(updates.allowsTool("kaneo", "search"));
            assertFalse(updates.allowsTool("mattermost", "list_teams"));
            assertFalse(updates.allowsTool("openshift", "pods_get"));
            assertFalse(updates.allowsTool("gitea", "pull_request_write"));
            var catalog = "software-catalog-mcp-extras.query-catalog-entities";
            assertTrue(updates.allowsTool("developer-hub", catalog));
            assertNotNull(updates.argumentRejection("developer-hub", catalog, "{\"kind\":\"Component\"}"));
            assertNull(updates.argumentRejection("developer-hub", catalog,
                    "{\"kind\":\"Component\",\"name\":\"sample\",\"verbose\":true}"));
            assertFalse(updates.allowsTool("developer-hub", "techdocs-mcp-extras.retrieve-techdocs-content"));
            for (var role : java.util.List.of("architect", "dev")) {
                var wait = model.getRouteDefinition(role + "-focus-wait");
                var step = assertInstanceOf(ToDefinition.class, wait.getOutputs().getLast());
                assertEquals("tack:act?id=" + role + "-refresh&toolProfile=" + updates.id(), step.getUri());
                var refresh = model.getRouteDefinition(role + "-focus-refresh");
                assertEquals("direct:" + role + "-orientation",
                        assertInstanceOf(ToDefinition.class, refresh.getOutputs().getLast()).getUri());
            }
        }
    }

    @Test
    void releaseChecksUseDeploymentAndSourceRecordsWithoutReopeningTestSelection() {
        var github = new ScmMcpServer("github", Optional.empty(), Optional.of(URL));
        for (var provider : java.util.List.of(scm, github)) {
            var release = new WorkspaceReadonlyToolProfile(kaneo, provider, chat, observer, hub).toolProfiles()
                    .stream().filter(p -> WorkspaceReadonlyToolProfile.RELEASE_ID.equals(p.id())).findFirst().orElseThrow();
            assertTrue(release.allowsTool("openshift", "resources_list"));
            assertTrue(release.allowsTool("openshift", "resources_get"));
            assertTrue(release.allowsTool("openshift", "pods_get"));
            assertTrue(release.allowsTool(provider.id(), "pull_request_read"));
            assertTrue(release.allowsTool(provider.id(), "get_file_contents"));
            assertFalse(release.allowsTool(provider.id(), "pull_request_write"));
            assertFalse(release.allowsTool("kaneo", "get_task"));
            assertFalse(release.allowsTool("sandbox", "sandbox_exec"));
        }
    }

    @Test
    void productExperienceAndDocumentationHaveSeparateCapabilities() {
        var profiles = new ProductOwnershipToolProfile(kaneo, observer, scm, new ObjectMapper()).toolProfiles();
        var entry = profiles.stream().filter(p -> ProductOwnershipToolProfile.ENTRY_ID.equals(p.id()))
                .findFirst().orElseThrow();
        assertTrue(entry.allowsTool("openshift", "resources_list"));
        assertTrue(entry.allowsTool("openshift", "pods_get"));
        assertTrue(entry.allowsTool("kaneo", "list_task_comments"));
        assertFalse(entry.allowsTool("kaneo", "create_task_comment"));
        assertFalse(entry.allowsTool("sandbox", "sandbox_exec"));
        var experience = profiles.stream()
                .filter(p -> ProductOwnershipToolProfile.EXPERIENCE_ID.equals(p.id())).findFirst().orElseThrow();
        assertFalse(experience.allowsTool("openshift", "resources_list"));
        assertFalse(experience.allowsTool("openshift", "resources_create_or_update"));
        assertTrue(experience.allowsTool("sandbox", "sandbox_exec"));
        assertTrue(experience.allowsTool("kaneo", "create_task_comment"));
        assertFalse(experience.allowsTool("kaneo", "update_task_status"));
        var github = new ScmMcpServer("github", Optional.empty(), Optional.of(URL));
        for (var provider : java.util.List.of(scm, github)) {
            var docs = new ProjectDocumentationToolProfile(provider).toolProfiles().getFirst();
            assertTrue(docs.allowsTool("sandbox", "sandbox_exec"));
            assertTrue(docs.allowsTool(provider.id(), provider == scm ? "repo_write" : "fork_repository"));
            assertTrue(docs.allowsTool(provider.id(), provider == scm ? "pull_request_write" : "create_pull_request"));
            assertFalse(docs.allowsTool("kaneo", "update_task_status"));
        }
    }

    @Test
    void discoveryCanReviseAnOutlookWithoutTakingOverClosureOrAssignments() {
        var profiles = new ProductOwnershipToolProfile(kaneo, observer, scm, new ObjectMapper()).toolProfiles();
        var outlook = profiles.stream().filter(p -> p.id().equals(ProductOwnershipToolProfile.OUTLOOK_ID))
                .findFirst().orElseThrow();
        assertTrue(outlook.allowsTool("kaneo", "get_task"));
        assertTrue(outlook.allowsTool("kaneo", "update_task"));
        assertTrue(outlook.allowsTool("kaneo", "create_task_comment"));
        for (String operation : java.util.List.of("update_task_status", "update_task_assignee",
                "create_task_relation", "create_task", "create_label")) {
            assertFalse(outlook.allowsTool("kaneo", operation), operation);
        }
        assertNull(outlook.argumentRejection("kaneo", "update_task",
                "{\"taskId\":\"epic\",\"description\":\"Next: make returning easier.\"}"));
        assertNotNull(outlook.argumentRejection("kaneo", "update_task",
                "{\"taskId\":\"defect\",\"status\":\"done\"}"));
        assertNotNull(outlook.argumentRejection("kaneo", "update_task",
                "{\"taskId\":\"story\",\"assigneeId\":null}"));
    }

    @Test
    void productTriageCanRouteOrArchiveButOnlyAcceptanceCanFinishAnEpic() {
        var profiles = new ProductOwnershipToolProfile(kaneo, observer, scm, new ObjectMapper()).toolProfiles();
        var triage = profiles.stream().filter(p -> p.id().equals(ProductOwnershipToolProfile.TRIAGE_ID))
                .findFirst().orElseThrow();
        var acceptance = profiles.stream().filter(p -> p.id().equals(ProductOwnershipToolProfile.ID))
                .findFirst().orElseThrow();
        String status = "{\"taskId\":\"t\",\"status\":\"%s\"}";
        for (var tool : java.util.List.of("update_task_status", "update_task")) {
            assertNotNull(triage.argumentRejection("kaneo", tool, status.formatted("done")));
            assertNull(acceptance.argumentRejection("kaneo", tool, status.formatted("done")));
        }
        for (var value : java.util.List.of("planned", "to-do", "archived", "in-progress")) {
            assertNull(triage.argumentRejection("kaneo", "update_task_status", status.formatted(value)));
        }
        assertNull(triage.argumentRejection("kaneo", "update_task", "{\"priority\":\"high\"}"));
    }

    @Test
    void productAcceptanceCanInspectLinkedChangesWithoutWritingSource() {
        var github = new ScmMcpServer("github", Optional.empty(), Optional.of(URL));
        for (var provider : java.util.List.of(scm, github)) {
            var ownership = new ProductOwnershipToolProfile(kaneo, observer, provider, new ObjectMapper()).toolProfiles().stream()
                    .filter(p -> ProductOwnershipToolProfile.ID.equals(p.id())).findFirst().orElseThrow();
            assertTrue(ownership.allowsTool("kaneo", "update_task_status"));
            assertTrue(ownership.allowsTool(provider.id(), "pull_request_read"));
            assertTrue(ownership.allowsTool(provider.id(), "get_file_contents"));
            for (var tool : provider.mergeTools()) {
                assertFalse(ownership.allowsTool(provider.id(), tool));
            }
            assertFalse(ownership.allowsTool(provider.id(), "repo_write"));
            assertFalse(ownership.allowsTool(provider.id(), "push_files"));
            assertFalse(ownership.allowsTool("sandbox", "sandbox_exec"));
        }
    }

    @Test
    void developerPublishesOnlyFromPackaging() throws Exception {
        var github = new ScmMcpServer("github", Optional.empty(), Optional.of(URL));
        try (var context = new DefaultCamelContext()) {
            context.addRoutes(new ApplicationDeveloperRoutine(new AgentRunStore()));
            var model = context.getCamelContextExtension().getContextPlugin(Model.class);
            for (var provider : java.util.List.of(scm, github)) {
                var profiles = new SourceControlWriteToolProfile(provider, kaneo, observer).toolProfiles();
                for (String route : java.util.List.of("dev-code-pass", "dev-verify", "dev-package")) {
                    var act = assertInstanceOf(ToDefinition.class, model.getRouteDefinition(route).getOutputs().getLast());
                    var profile = profiles.stream().filter(p -> act.getUri().endsWith("&toolProfile=" + p.id()))
                            .findFirst().orElseThrow();
                    assertTrue(profile.allowsTool("sandbox", "sandbox_exec"));
                    assertTrue(profile.allowsTool("kaneo", "get_task"));
                    assertTrue(profile.allowsTool(provider.id(), "get_file_contents"));
                    assertTrue(profile.allowsTool("openshift", "resources_list"));
                    boolean packaging = route.equals("dev-package");
                    assertEquals(packaging, profile.allowsTool(provider.id(),
                            provider == scm ? "pull_request_write" : "create_pull_request"));
                    assertEquals(packaging, profile.allowsTool(provider.id(),
                            provider == scm ? "repo_write" : "fork_repository"));
                }
            }
        }
    }

    @Test
    void bothEngineersCanRecheckAssignmentsDuringSourceWorkWithoutChangingTaskState() {
        var github = new ScmMcpServer("github", Optional.empty(), Optional.of(URL));
        for (var provider : java.util.List.of(scm, github)) {
            var developer = new SourceControlWriteToolProfile(provider, kaneo, observer).toolProfiles().getFirst();
            var architect = new ArchitectSourceControlWriteToolProfile(provider, kaneo, observer).toolProfiles().getFirst();
            for (var profile : java.util.List.of(developer, architect)) {
                assertTrue(profile.allowsTool("kaneo", "get_task"));
                assertFalse(profile.allowsTool("kaneo", "update_task_status"));
                assertTrue(profile.allowsTool(provider.id(), "get_file_contents"));
            }
        }
    }

    @Test
    void testPlanningUsesTheBoardAndDefectAssessmentCanCheckTheContract() {
        var github = new ScmMcpServer("github", Optional.empty(), Optional.of(URL));
        for (var provider : java.util.List.of(scm, github)) {
            var profiles = new QualityManagementToolProfile(kaneo, provider).toolProfiles();
            var plan = profiles.stream().filter(p -> QualityManagementToolProfile.PLANNING.equals(p.id()))
                    .findFirst().orElseThrow();
            assertTrue(plan.allowsTool("kaneo", "get_task_relations"));
            assertTrue(plan.allowsTool("kaneo", "create_task"));
            assertTrue(plan.allowsTool("kaneo", "create_task_relation"));
            assertFalse(plan.allowsTool(provider.id(), "pull_request_read"));
            assertFalse(plan.allowsTool(provider.id(), "get_file_contents"));
            var claim = profiles.stream().filter(p -> QualityManagementToolProfile.CLAIM.equals(p.id()))
                    .findFirst().orElseThrow();
            assertTrue(claim.allowsTool("kaneo", "get_task"));
            assertTrue(claim.allowsTool("kaneo", "update_task_status"));
            assertFalse(claim.allowsTool("kaneo", "create_task"));
            assertTrue(claim.allowsTool(provider.id(), "list_pull_requests"));
            assertTrue(claim.allowsTool(provider.id(), "pull_request_read"));
            assertFalse(claim.allowsTool(provider.id(), "get_file_contents"));
            assertFalse(claim.allowsTool(provider.id(), "pull_request_write"));
            assertFalse(claim.allowsTool("sandbox", "sandbox_exec"));
            var assess = profiles.stream().filter(p -> QualityManagementToolProfile.ID.equals(p.id()))
                    .findFirst().orElseThrow();
            assertTrue(assess.allowsTool(provider.id(), "get_file_contents"));
            assertFalse(assess.allowsTool(provider.id(), "pull_request_write"));
        }
    }

    @Test
    void liveChecksCanRecordEvidenceWithoutTheContributionToolset() {
        var profiles = new QualitySourceControlWriteToolProfile(scm, kaneo, observer).toolProfiles();
        var execute = profiles.stream().filter(p -> QualitySourceControlWriteToolProfile.TEST_EXECUTION_ID.equals(p.id()))
                .findFirst().orElseThrow();
        var author = profiles.stream().filter(p -> QualitySourceControlWriteToolProfile.TEST_AUTHORING_ID.equals(p.id()))
                .findFirst().orElseThrow();
        for (var profile : java.util.List.of(execute, author)) {
            assertTrue(profile.allowsTool("sandbox", "sandbox_exec"));
            assertTrue(profile.allowsTool("kaneo", "create_task_comment"));
            assertTrue(profile.allowsTool("kaneo", "get_task"));
            assertTrue(profile.allowsTool("kaneo", "list_task_comments"));
        }
        assertTrue(author.allowsTool("kaneo", "update_task_status"));
        assertTrue(author.allowsTool("gitea", "get_file_contents"));
        assertFalse(execute.allowsTool("kaneo", "update_task_status"));
        assertFalse(execute.allowsTool("gitea", "get_file_contents"));
        assertFalse(execute.allowsTool("openshift", "resources_list"));
        assertFalse(execute.allowsTool("openshift", "resources_get"));
        var edit = profiles.stream().filter(p -> QualitySourceControlWriteToolProfile.TEST_EDIT_ID.equals(p.id()))
                .findFirst().orElseThrow();
        assertTrue(edit.allowsTool("sandbox", "sandbox_exec"));
        assertTrue(edit.allowsTool("gitea", "get_file_contents"));
        assertFalse(edit.allowsTool("gitea", "pull_request_write"));
        assertFalse(edit.allowsTool("kaneo", "update_task_status"));
        assertFalse(edit.allowsTool("openshift", "pods_get"));
        var verify = profiles.stream().filter(p -> QualitySourceControlWriteToolProfile.TEST_VERIFY_ID.equals(p.id()))
                .findFirst().orElseThrow();
        assertTrue(verify.allowsTool("sandbox", "sandbox_exec"));
        assertFalse(verify.allowsTool("gitea", "get_file_contents"));
        assertFalse(verify.allowsTool("github", "pull_request_write"));
        assertFalse(verify.allowsTool("kaneo", "create_task_comment"));
        assertFalse(verify.allowsTool("openshift", "pods_get"));
        assertFalse(author.allowsTool("openshift", "pods_get"));
        assertTrue(execute.allowsTool("openshift", "pods_get"));
        assertTrue(execute.allowsTool("openshift", "pods_list_in_namespace"));
        assertFalse(execute.allowsTool("gitea", "pull_request_write"));
        assertTrue(author.allowsTool("gitea", "pull_request_write"));
    }

    private ToolProfile profile(String id) {
        return hub.toolProfiles().stream().filter(p -> id.equals(p.id())).findFirst().orElseThrow();
    }

    private String rejection(String id, String arguments) {
        return profile(id).argumentRejection("developer-hub", "scaffolder-mcp-extras.execute-template", arguments);
    }

    @Test
    void planningRecordsScopeAndSeparateActivitiesVerifyTheRepositoryBeforeAssignmentAndClaim() {
        var profiles = new DeliveryManagementToolProfile(kaneo, scm, hub, new ObjectMapper()).toolProfiles();
        var plan = profiles.stream().filter(p -> DeliveryManagementToolProfile.PLANNING.equals(p.id())).findFirst().orElseThrow();
        var assign = profiles.stream().filter(p -> DeliveryManagementToolProfile.ID.equals(p.id())).findFirst().orElseThrow();
        assertTrue(plan.allowsTool("kaneo", "create_task"));
        assertTrue(plan.allowsTool("kaneo", "create_task_relation"));
        String title = "{\"title\":\"%s\"}";
        assertNotNull(plan.argumentRejection("kaneo", "create_task", title.formatted("Epic — a competing parent")));
        assertNull(plan.argumentRejection("kaneo", "create_task", title.formatted("Test a rejected update")));
        assertNull(plan.argumentRejection("kaneo", "create_task", title.formatted("Story — view availability")));
        assertNotNull(plan.argumentRejection("kaneo", "create_label", "{\"name\":\"epic\"}"));
        assertNull(plan.argumentRejection("kaneo", "create_label", "{\"name\":\"story\"}"));
        assertFalse(assign.allowsTool("kaneo", "create_task"));
        String query = "software-catalog-mcp-extras.query-catalog-entities";
        String allComponents = "{\"kind\":\"Component\"}";
        assertNotNull(assign.argumentRejection("developer-hub", query, allComponents));
        assertNotNull(assign.argumentRejection("developer-hub", query, "{\"name\":\"  \"}"));
        assertNull(assign.argumentRejection("developer-hub", query,
                "{\"kind\":\"System\",\"name\":\"demo\",\"verbose\":true}"));
        var platform = profile(DeveloperHubToolProfile.GOLDEN_PATHS);
        assertNotNull(platform.argumentRejection("developer-hub", query, allComponents));
        assertNotNull(platform.argumentRejection("developer-hub", query, "{\"kind\":\"System\"}"));
        assertNull(platform.argumentRejection("developer-hub", query, "{\"kind\":\"Domain\"}"));
        assertNull(platform.argumentRejection("developer-hub", query, "{\"kind\":\"System\",\"name\":\"example\"}"));
        assertNull(profile(DeveloperHubToolProfile.ID).argumentRejection("developer-hub", query, allComponents));
        String move = "{\"taskId\":\"id\",\"status\":\"%s\"}";
        assertNull(assign.argumentRejection("kaneo", "update_task_status", move.formatted("to-do")));
        for (String state : java.util.List.of("in-progress", "in-review", "done")) {
            assertNotNull(assign.argumentRejection("kaneo", "update_task_status", move.formatted(state)));
        }
        assertNotNull(assign.argumentRejection("kaneo", "update_task_status", "{"));
        for (String tool : new String[]{"update_task_status", "update_task_assignee"}) {
            assertFalse(plan.allowsTool("kaneo", tool));
            assertTrue(assign.allowsTool("kaneo", tool));
        }
        var work = new EngineeringWorkToolProfile(kaneo, scm, observer).toolProfiles();
        var claim = work.getFirst();
        var reconcile = work.stream().filter(p -> EngineeringWorkToolProfile.RECONCILE.equals(p.id()))
                .findFirst().orElseThrow();
        assertFalse(claim.allowsTool("openshift", "resources_get"));
        assertTrue(reconcile.allowsTool("openshift", "resources_get"));
        assertFalse(reconcile.allowsTool("sandbox", "sandbox_exec"));
        assertTrue(reconcile.allowsTool("openshift", "pods_get"));
        assertTrue(reconcile.allowsTool("kaneo", "update_task_status"));
        assertTrue(reconcile.allowsTool("kaneo", "list_tasks"));
        assertFalse(reconcile.allowsTool("kaneo", "search"));
        assertFalse(reconcile.allowsTool("gitea", "pull_request_write"));
        var live = work.stream().filter(p -> EngineeringWorkToolProfile.LIVE.equals(p.id()))
                .findFirst().orElseThrow();
        assertTrue(live.allowsTool("sandbox", "sandbox_exec"));
        assertTrue(live.allowsTool("kaneo", "get_task"));
        assertFalse(live.allowsTool("kaneo", "update_task_status"));
        assertFalse(live.allowsTool("kaneo", "create_task_comment"));
        assertTrue(claim.allowsTool("kaneo", "update_task_status"));
        assertTrue(claim.allowsTool("kaneo", "create_task_comment"));
        assertTrue(live.allowsTool("openshift", "pods_get"));
        assertTrue(live.allowsTool("openshift", "pods_list_in_namespace"));
        assertFalse(live.allowsTool("openshift", "resources_list"));
        assertFalse(live.allowsTool("gitea", "get_file_contents"));
        assertFalse(live.allowsTool("kaneo", "list_tasks"));
        assertTrue(claim.allowsTool("gitea", "get_file_contents"));
        assertTrue(assign.allowsTool("gitea", "get_file_contents"));
        assertFalse(claim.allowsTool("gitea", "pull_request_write"));
    }

    @Test
    void submittingObservingAndAuthoringHaveDistinctCapabilities() {
        var submit = profile(DeveloperHubToolProfile.GOLDEN_PATHS);
        var outcome = profile(DeveloperHubToolProfile.TASK);
        var author = profile(DeveloperHubToolProfile.CONTRACT);
        var publication = profile(DeveloperHubToolProfile.PUBLICATION);
        for (var p : new ToolProfile[]{outcome, author, publication}) {
            assertFalse(p.allowsTool("developer-hub", "scaffolder-mcp-extras.execute-template"));
        }
        assertTrue(outcome.allowsTool("developer-hub", "scaffolder-mcp-extras.get-scaffolder-task-logs"));
        var component = profile(DeveloperHubToolProfile.PROVIDER);
        assertTrue(component.allowsTool("openshift", "resources_get"));
        assertFalse(component.allowsTool("openshift", "resources_create_or_update"));
        assertFalse(component.allowsTool("gitea", "pull_request_write"));
        assertFalse(submit.allowsTool("openshift", "resources_get"));
        assertFalse(submit.allowsTool("sandbox", "sandbox_exec"));
        assertFalse(submit.allowsTool("gitea", "pull_request_write"));
        assertTrue(author.allowsTool("sandbox", "sandbox_exec"));
        assertTrue(author.allowsTool("gitea", "pull_request_write"));
        assertFalse(publication.allowsTool("gitea", "pull_request_write"));
    }

    @Test
    void clientComponentCanConsumeAPublishedContractWithoutProvidingIt() {
        String client = """
                {"templateRef":"template:default/component-golden-path","values":{
                 "implementsApi":false,"consumedApis":[{"apiRef":"api:default/catalog","version":"%s"}]}}
                """.formatted("b".repeat(40));
        assertNull(rejection(DeveloperHubToolProfile.PROVIDER, client));
        assertNotNull(rejection(DeveloperHubToolProfile.GOLDEN_PATHS, client));
        assertNotNull(rejection(DeveloperHubToolProfile.PROVIDER, client.replace("false", "true")));
        assertNotNull(rejection(DeveloperHubToolProfile.PROVIDER, client.replace("false", "null")));
        assertNotNull(rejection(DeveloperHubToolProfile.PROVIDER,
                client.replace("false", "false,\"apiRef\":\"api:default/catalog\"")));
    }

    @Test
    void provisioningSeparatesDraftAndPinnedProviderAndPreservesCredentialGuard() {
        String platform = DeveloperHubToolProfile.GOLDEN_PATHS;
        String provider = DeveloperHubToolProfile.PROVIDER;
        String api = """
                {"templateRef":"template:default/openapi-specification-golden-path","values":{}}
                """;
        String submission = """
                {"templateRef":"template:default/component-golden-path","values":{
                 "implementsApi":true,"providedApiVersion":"%s"}}
                """;
        String pinned = submission.formatted("a".repeat(40));
        assertNull(rejection(platform, api));
        assertNotNull(rejection(platform, api.replace("{}", "{\"specificationFile\":\"spec\"}")));
        assertNotNull(rejection(provider, api));
        assertNotNull(rejection(platform, pinned));
        assertNotNull(rejection(provider, submission.formatted("latest")));
        assertNotNull(rejection(provider, submission.formatted("abcdef1")));
        assertNotNull(rejection(provider, pinned.replace("true", "false")));
        assertNull(rejection(provider, pinned));
        for (var id : new String[]{platform, provider}) {
            assertNotNull(rejection(id, "{"));
            assertNotNull(rejection(id, (platform.equals(id) ? api : pinned).replace("\"values\"", "\"secrets\":{},\"values\"")));
        }
    }

    @Test
    void developerFindsWorkReadOnlyAndPublishesVerdictsOnlyDuringReview() throws Exception {
        var profiles = new WorkspaceReadonlyToolProfile(kaneo, scm, chat, observer, hub).toolProfiles();
        for (var p : profiles) {
            String query = "software-catalog-mcp-extras.query-catalog-entities";
            if (p.allowsTool("developer-hub", query)) {
                assertNotNull(p.argumentRejection("developer-hub", query, "{\"kind\":\"System\"}"));
                assertNull(p.argumentRejection("developer-hub", query, "{\"kind\":\"System\",\"name\":\"garden\"}"));
            }
        }
        var integration = new IntegrationToolProfile(kaneo, scm, observer, new ObjectMapper()).toolProfiles().getFirst();
        assertTrue(integration.allowsTool("gitea", "get_file_contents"));
        assertTrue(integration.allowsTool("openshift", "resources_get"));
        assertTrue(integration.allowsTool("openshift", "resources_list"));
        assertFalse(integration.allowsTool("openshift", "resources_create_or_update"));
        assertFalse(integration.allowsTool("openshift", "pods_exec"));
        assertFalse(integration.allowsTool("gitea", "push_files"));
        var status = profiles.stream().filter(p -> WorkspaceReadonlyToolProfile.STATUS_ID.equals(p.id()))
                .findFirst().orElseThrow();
        assertTrue(status.allowsTool("kaneo", "get_task_relations"));
        assertTrue(status.allowsTool("mattermost", "get_channel_messages"));
        assertFalse(status.allowsTool("kaneo", "update_task_status"));
        assertFalse(status.allowsTool("gitea", "get_file_contents"));
        var review = profiles.stream().filter(p -> WorkspaceReadonlyToolProfile.CONTRACT_REVIEW_ID.equals(p.id()))
                .findFirst().orElseThrow();
        var orientation = profiles.stream().filter(p -> WorkspaceReadonlyToolProfile.DEVELOPER_ID.equals(p.id()))
                .findFirst().orElseThrow();
        try (var context = new DefaultCamelContext()) {
            context.addRoutes(new ApplicationDeveloperRoutine(new AgentRunStore()));
            var model = context.getCamelContextExtension().getContextPlugin(Model.class);
            var route = model.getRouteDefinition("dev-orientation");
            var action = assertInstanceOf(ToDefinition.class, route.getOutputs().getLast());
            assertEquals("tack:act?id=dev-orientation&toolProfile=" + orientation.id(), action.getUri());
            var assess = model.getRouteDefinition("dev-focus-review");
            var verdict = assertInstanceOf(ToDefinition.class, assess.getOutputs().getLast());
            assertEquals("tack:act?id=dev-contract-review&toolProfile=" + review.id(), verdict.getUri());
        }
        assertTrue(orientation.allowsTool("kaneo", "whoami"));
        assertTrue(orientation.allowsTool("kaneo", "list_tasks"));
        assertTrue(orientation.allowsTool("gitea", "list_pull_requests"));
        assertTrue(orientation.allowsTool("developer-hub", "software-catalog-mcp-extras.query-catalog-entities"));
        assertFalse(orientation.allowsTool("kaneo", "create_task_comment"));
        assertFalse(orientation.allowsTool("gitea", "get_file_contents"));
        assertFalse(orientation.allowsTool("openshift", "resources_get"));
        assertFalse(review.allowsTool("openshift", "resources_get"));
        assertFalse(review.allowsTool("openshift", "resources_create_or_update"));
        assertFalse(review.allowsTool("openshift", "pods_exec"));
        assertTrue(review.allowsTool("gitea", "pull_request_read"));
        assertTrue(review.allowsTool("gitea", "get_file_contents"));
        assertTrue(review.allowsTool("kaneo", "list_task_comments"));
        assertTrue(review.allowsTool("kaneo", "create_task_comment"));
        assertFalse(review.allowsTool("gitea", "pull_request_write"));
        assertFalse(review.allowsTool("kaneo", "update_task_status"));
        assertTrue(profile(DeveloperHubToolProfile.GOLDEN_PATHS).allowsTool("kaneo", "list_task_comments"));
        assertFalse(profile(DeveloperHubToolProfile.GOLDEN_PATHS).allowsTool("kaneo", "create_task_comment"));
        assertFalse(profiles.getFirst().allowsTool("kaneo", "create_task_comment"));
    }
}
