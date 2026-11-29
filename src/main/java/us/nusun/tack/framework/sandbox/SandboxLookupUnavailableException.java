package us.nusun.tack.framework.sandbox;

/** The gateway was unavailable before any sandbox preparation was dispatched. */
public class SandboxLookupUnavailableException extends IllegalStateException {
    SandboxLookupUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
