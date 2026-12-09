package com.dbvault.core.exception;

/**
 * Raised when H2 metadata persistence or JSON manifest export fails.
 */
public class MetadataPersistenceException extends DbVaultException {

    private static final long serialVersionUID = 1L;

    public MetadataPersistenceException(String message) {
        super(message);
    }

    public MetadataPersistenceException(String message, Throwable cause) {
        super(message, cause);
    }
}
