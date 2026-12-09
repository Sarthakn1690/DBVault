package com.dbvault.core.domain;

import java.util.Map;
import java.util.Objects;

/**
 * Input command specification for independent backup orchestration.
 */
public record BackupRequest(
        DatabaseTarget target,
        BackupFormat format,
        boolean compress,
        StorageType storageType,
        Map<String, String> extraOptions
) {
    public BackupRequest {
        Objects.requireNonNull(target, "target must not be null");
        Objects.requireNonNull(storageType, "storageType must not be null");
        extraOptions = extraOptions == null ? Map.of() : Map.copyOf(extraOptions);
    }
}
