package com.dbvault.core.domain;

import java.time.Duration;
import java.util.Objects;

/**
 * Result returned by restore orchestration upon completion.
 */
public record RestoreResult(
        String executionId,
        String backupId,
        String targetName,
        boolean integrityVerified,
        Duration duration
) {
    public RestoreResult {
        Objects.requireNonNull(executionId, "executionId must not be null");
        Objects.requireNonNull(backupId, "backupId must not be null");
        Objects.requireNonNull(targetName, "targetName must not be null");
        Objects.requireNonNull(duration, "duration must not be null");
    }
}
