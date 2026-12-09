package com.dbvault.core.domain;

import java.util.Objects;

/**
 * Input command specification for independent restore orchestration.
 */
public record RestoreRequest(
        String backupId,
        DatabaseTarget target,
        boolean verifyIntegrity,
        RestoreOptions options
) {
    public RestoreRequest {
        if (backupId == null || backupId.isBlank()) {
            throw new IllegalArgumentException("backupId must not be blank");
        }
        Objects.requireNonNull(target, "target must not be null");
        Objects.requireNonNull(options, "options must not be null");
    }
}
