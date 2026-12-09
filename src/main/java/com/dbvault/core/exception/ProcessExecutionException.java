package com.dbvault.core.exception;

/**
 * Raised when an external native database utility process fails, times out, or cannot start.
 */
public class ProcessExecutionException extends DbVaultException {

    private static final long serialVersionUID = 1L;

    private final int exitCode;

    public ProcessExecutionException(String message, int exitCode) {
        super(message);
        this.exitCode = exitCode;
    }

    public ProcessExecutionException(String message, int exitCode, Throwable cause) {
        super(message, cause);
        this.exitCode = exitCode;
    }

    public int getExitCode() {
        return exitCode;
    }
}
