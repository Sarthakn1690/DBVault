package com.dbvault.core.domain;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

/**
 * Canonical metadata for a backup artifact stored in H2 and exported to portable JSON manifests.
 */
public record BackupMetadata(
        String backupId,
        String targetName,
        DatabaseType databaseType,
        String databaseName,
        BackupFormat format,
        boolean compressed,
        long rawSizeBytes,
        long storedSizeBytes,
        String sha256Checksum,
        StorageLocation storageLocation,
        BackupStatus status,
        Instant createdAt,
        Instant completedAt,
        Map<String, String> engineMetadata
) {
    public BackupMetadata {
        if (backupId == null || backupId.isBlank()) {
            throw new IllegalArgumentException("backupId must not be blank");
        }
        if (targetName == null || targetName.isBlank()) {
            throw new IllegalArgumentException("targetName must not be blank");
        }
        Objects.requireNonNull(databaseType, "databaseType must not be null");
        if (databaseName == null || databaseName.isBlank()) {
            throw new IllegalArgumentException("databaseName must not be blank");
        }
        Objects.requireNonNull(format, "format must not be null");
        Objects.requireNonNull(storageLocation, "storageLocation must not be null");
        Objects.requireNonNull(status, "status must not be null");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        engineMetadata = engineMetadata == null ? Map.of() : Map.copyOf(engineMetadata);
    }

    public BackupMetadata withStatus(BackupStatus newStatus) {
        return new BackupMetadata(
                backupId, targetName, databaseType, databaseName, format,
                compressed, rawSizeBytes, storedSizeBytes, sha256Checksum,
                storageLocation, newStatus, createdAt, completedAt, engineMetadata
        );
    }
}
