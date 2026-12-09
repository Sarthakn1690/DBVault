package com.dbvault.core.domain;

/**
 * Outcome of pre-flight native database client tool availability verification.
 */
public record ToolCheckResult(
        DatabaseType databaseType,
        boolean backupToolAvailable,
        String backupToolPath,
        String backupToolVersion,
        boolean restoreToolAvailable,
        String restoreToolPath,
        String restoreToolVersion,
        String diagnosticMessage
) {
    public boolean isFullyAvailable() {
        return backupToolAvailable && restoreToolAvailable;
    }
}
