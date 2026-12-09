package com.dbvault.core.domain;

import java.time.Duration;
import java.util.Objects;

/**
 * Result returned by backup orchestration upon completion.
 */
public record BackupResult(
        String executionId,
        BackupMetadata metadata,
        Duration duration,
        int prunedBackupsCount
) {
    public BackupResult {
        Objects.requireNonNull(executionId, "executionId must not be null");
        Objects.requireNonNull(metadata, "metadata must not be null");
        Objects.requireNonNull(duration, "duration must not be null");
    }
}
