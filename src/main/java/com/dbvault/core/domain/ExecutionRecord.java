package com.dbvault.core.domain;

import java.time.Instant;
import java.util.Objects;

/**
 * Audit record of a backup, restore, verify, or retention execution stored in H2.
 */
public record ExecutionRecord(
        String executionId,
        ExecutionType executionType,
        String targetName,
        String backupId,
        ExecutionStatus status,
        Instant startedAt,
        Instant finishedAt,
        String message,
        String errorDetails
) {
    public ExecutionRecord {
        if (executionId == null || executionId.isBlank()) {
            throw new IllegalArgumentException("executionId must not be blank");
        }
        Objects.requireNonNull(executionType, "executionType must not be null");
        if (targetName == null || targetName.isBlank()) {
            throw new IllegalArgumentException("targetName must not be blank");
        }
        Objects.requireNonNull(status, "status must not be null");
        Objects.requireNonNull(startedAt, "startedAt must not be null");
    }
}
