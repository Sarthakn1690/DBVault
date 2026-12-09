package com.dbvault.core.domain;

/**
 * Configurable backup retention policy bounds.
 */
public record RetentionPolicy(
        Integer maxBackups,
        Integer maxAgeDays
) {
    public RetentionPolicy {
        if (maxBackups != null && maxBackups < 1) {
            throw new IllegalArgumentException("maxBackups must be >= 1 when specified");
        }
        if (maxAgeDays != null && maxAgeDays < 1) {
            throw new IllegalArgumentException("maxAgeDays must be >= 1 when specified");
        }
    }

    public boolean isDisabled() {
        return maxBackups == null && maxAgeDays == null;
    }
}
