package us.nusun.tack.framework.sandbox;

/** A sandbox admission read could not verify readiness within its budget. */
public class SandboxAdmissionDeferredException extends IllegalStateException {
    SandboxAdmissionDeferredException(String message, Throwable cause) {
        super(message, cause);
    }
}
