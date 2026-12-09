package com.dbvault.core.domain;

/**
 * Lifecycle states of a managed backup artifact.
 */
public enum BackupStatus {
    IN_PROGRESS,
    COMPLETED,
    VERIFIED,
    CORRUPTED,
    FAILED,
    DELETED
}
