package com.dbvault.core.exception;

/**
 * Raised when YAML configuration cannot be parsed, resolved, or fails validation.
 */
public class ConfigurationException extends DbVaultException {

    private static final long serialVersionUID = 1L;

    public ConfigurationException(String message) {
        super(message);
    }

    public ConfigurationException(String message, Throwable cause) {
        super(message, cause);
    }
}
