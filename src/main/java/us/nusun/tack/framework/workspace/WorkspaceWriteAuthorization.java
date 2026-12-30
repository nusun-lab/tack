package us.nusun.tack.framework.workspace;

import jakarta.enterprise.context.ApplicationScoped;
import org.apache.camel.Header;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

@ApplicationScoped
public class WorkspaceWriteAuthorization {
    private final byte[] expectedHeader;

    public WorkspaceWriteAuthorization(@ConfigProperty(name = "tack.workspace.write-token") String token) {
        expectedHeader = token.isBlank() ? null : ("Bearer " + token).getBytes(StandardCharsets.UTF_8);
    }

    public boolean permits(@Header("Authorization") String authorization) {
        return expectedHeader == null || (authorization != null
                && MessageDigest.isEqual(expectedHeader, authorization.getBytes(StandardCharsets.UTF_8)));
    }
}
