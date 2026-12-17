package io.github.hutchkintoot.xspec.runner;

/**
 * A run could not be set up or carried out: bad settings, a missing or broken XSpec, Saxon that cannot be
 * configured, an unwritable report. Failing tests are not exceptions; they are reported in the {@link RunSummary}.
 */
public class RunException extends Exception {

    private static final long serialVersionUID = 1L;

    public RunException(String message) {
        super(message);
    }

    public RunException(String message, Throwable cause) {
        super(message, cause);
    }
}
