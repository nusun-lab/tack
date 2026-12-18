package us.nusun.tack.framework.sandbox;

/** Sandbox admission can be reconsidered later without replaying a dispatched action. */
public class SandboxAdmissionDeferredException extends IllegalStateException {
    SandboxAdmissionDeferredException(String message, Throwable cause) {
        super(message, cause);
    }
}
