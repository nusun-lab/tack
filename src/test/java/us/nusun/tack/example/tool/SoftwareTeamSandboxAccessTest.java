package us.nusun.tack.example.tool;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SoftwareTeamSandboxAccessTest {
    @Test
    void playwrightUsesOnlyTheExplicitNodeBinaryAndExistingApplicationEndpoint() {
        var node = "/opt/node/bin/node";
        var host = "*.apps.example.org";
        var browserOnly = new SoftwareTeamSandboxAccess(host, "", "", "", "", "").rules();
        var withApi = new SoftwareTeamSandboxAccess(host, "", "", "", "", node).rules();
        var api = withApi.stream().filter(rule -> rule.getName().equals("node_applications")).findFirst().orElseThrow();
        assertEquals(List.of(node), api.getBinariesList().stream().map(binary -> binary.getPath()).toList());
        assertEquals(browserOnly.getFirst().getEndpointsList(), api.getEndpointsList());
        assertEquals(List.of(443), api.getEndpoints(0).getPortsList());
        assertEquals(host, api.getEndpoints(0).getHost());
        assertEquals(browserOnly, withApi.stream().filter(rule -> !rule.equals(api)).toList());
        assertTrue(new SoftwareTeamSandboxAccess("", "", "", "", "", node).rules().isEmpty());
    }
}
