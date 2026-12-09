package com.dbvault.core.exception;

/**
 * Base runtime exception for all DBVault domain and operational failures.
 */
public class DbVaultException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public DbVaultException(String message) {
        super(message);
    }

    public DbVaultException(String message, Throwable cause) {
        super(message, cause);
    }
}
