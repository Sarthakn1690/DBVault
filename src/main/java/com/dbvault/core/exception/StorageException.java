package com.dbvault.core.exception;

/**
 * Raised when a storage provider encounters an I/O or cloud API failure.
 */
public class StorageException extends DbVaultException {

    private static final long serialVersionUID = 1L;

    public StorageException(String message) {
        super(message);
    }

    public StorageException(String message, Throwable cause) {
        super(message, cause);
    }
}
