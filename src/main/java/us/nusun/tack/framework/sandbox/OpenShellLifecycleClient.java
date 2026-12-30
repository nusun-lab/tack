package us.nusun.tack.framework.sandbox;

import static us.nusun.tack.framework.sandbox.OpenShellGrpcClient.WORKSPACE_SCOPE;

import io.grpc.StatusRuntimeException;
import jakarta.enterprise.context.ApplicationScoped;
import us.nusun.tack.framework.sandbox.grpc.api.DeleteSandboxRequest;
import us.nusun.tack.framework.sandbox.grpc.api.ListSandboxesRequest;
import us.nusun.tack.framework.sandbox.grpc.api.ListSandboxesResponse;
import us.nusun.tack.framework.sandbox.grpc.api.Sandbox;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@ApplicationScoped
public class OpenShellLifecycleClient {
    private static final int PAGE_SIZE = 100;

    private final OpenShellGrpcClient openshell;

    public OpenShellLifecycleClient(OpenShellGrpcClient openshell) {
        this.openshell = openshell;
    }

    public List<String> deleteTackSandboxes() {
        if (!openshell.enabled()) {
            return List.of();
        }
        List<String> names = listTackSandboxNames();
        for (String name : names) {
            deleteAndAwait(name);
        }
        return List.copyOf(names);
    }

    private List<String> listTackSandboxNames() {
        List<String> names = new ArrayList<>();
        String pageToken = "";
        while (true) {
            ListSandboxesResponse page;
            try {
                page = openshell.controlStub().listSandboxes(ListSandboxesRequest.newBuilder()
                        .setWorkspaceScope(WORKSPACE_SCOPE)
                        .setPageSize(PAGE_SIZE)
                        .setPageToken(pageToken)
                        .build());
            } catch (StatusRuntimeException e) {
                throw new IllegalStateException("OpenShell failed to list sandboxes for reset: " + e.getStatus(), e);
            }
            page.getSandboxesList().stream()
                    .filter(OpenShellLifecycleClient::isTackOwned)
                    .map(sandbox -> sandbox.getMetadata().getName())
                    .filter(name -> name != null && !name.isBlank())
                    .forEach(names::add);
            if (page.getNextPageToken().isEmpty()) {
                return names;
            }
            pageToken = page.getNextPageToken();
        }
    }

    private void deleteAndAwait(String name) {
        try {
            openshell.controlStub().deleteSandbox(DeleteSandboxRequest.newBuilder()
                    .setName(name)
                    .setAllowMissing(true)
                    .setWorkspaceScope(WORKSPACE_SCOPE)
                    .build());
        } catch (StatusRuntimeException e) {
            if (e.getStatus().getCode() != io.grpc.Status.Code.NOT_FOUND) {
                throw new IllegalStateException("OpenShell failed to delete sandbox " + name + ": " + e.getStatus(), e);
            }
            return;
        }

        long deadline = System.nanoTime() + openshell.controlTimeout().toNanos();
        while (System.nanoTime() < deadline) {
            if (openshell.getSandbox(name).isEmpty()) {
                return;
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted waiting for OpenShell sandbox deletion: " + name, e);
            }
        }
        throw new IllegalStateException("Timed out waiting for OpenShell sandbox deletion: " + name);
    }

    private static boolean isTackOwned(Sandbox sandbox) {
        if (sandbox == null || !sandbox.hasMetadata()) {
            return false;
        }
        String name = sandbox.getMetadata().getName();
        Map<String, String> labels = sandbox.getMetadata().getLabelsMap();
        if ("tack".equals(labels.get("tack-owner"))) {
            return true;
        }
        return name != null
                && name.startsWith("tack-")
                && labels.containsKey("tack-mission")
                && labels.containsKey("tack-persona");
    }
}
