package com.dbvault.core.exception;

/**
 * Raised when a restore operation is blocked by overwrite protection or safety checks.
 */
public class RestoreSafetyException extends DbVaultException {

    private static final long serialVersionUID = 1L;

    public RestoreSafetyException(String message) {
        super(message);
    }
}
