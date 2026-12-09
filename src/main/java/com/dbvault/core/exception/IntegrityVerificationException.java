package com.dbvault.core.exception;

/**
 * Raised when SHA-256 verification fails or backup integrity cannot be confirmed.
 */
public class IntegrityVerificationException extends DbVaultException {

    private static final long serialVersionUID = 1L;

    public IntegrityVerificationException(String message) {
        super(message);
    }

    public IntegrityVerificationException(String message, Throwable cause) {
        super(message, cause);
    }
}
