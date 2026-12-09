package com.dbvault.core.exception;

/**
 * Raised when a database adapter fails to execute backup or restore operations.
 */
public class DatabaseAdapterException extends DbVaultException {

    private static final long serialVersionUID = 1L;

    public DatabaseAdapterException(String message) {
        super(message);
    }

    public DatabaseAdapterException(String message, Throwable cause) {
        super(message, cause);
    }
}
