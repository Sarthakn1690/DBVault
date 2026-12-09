package com.dbvault.core.domain;

import java.util.Objects;

/**
 * Identifies where a backup artifact resides within a storage provider.
 */
public record StorageLocation(
        StorageType type,
        String bucketOrRoot,
        String objectKey
) {
    public StorageLocation {
        Objects.requireNonNull(type, "StorageType must not be null");
        if (bucketOrRoot == null || bucketOrRoot.isBlank()) {
            throw new IllegalArgumentException("bucketOrRoot must not be blank");
        }
        if (objectKey == null || objectKey.isBlank()) {
            throw new IllegalArgumentException("objectKey must not be blank");
        }
    }
}
