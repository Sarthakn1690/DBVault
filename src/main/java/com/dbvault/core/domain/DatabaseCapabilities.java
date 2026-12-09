package com.dbvault.core.domain;

import java.util.Objects;
import java.util.Set;

/**
 * Declares engine-specific backup and restore capabilities for a database adapter.
 */
public record DatabaseCapabilities(
        DatabaseType type,
        Set<BackupFormat> supportedFormats,
        BackupFormat defaultFormat,
        boolean supportsConsistentSnapshot,
        boolean supportsNativeCompression,
        boolean supportsDropBeforeRestore,
        String backupBinaryName,
        String restoreBinaryName
) {
    public DatabaseCapabilities {
        Objects.requireNonNull(type, "type must not be null");
        supportedFormats = supportedFormats == null ? Set.of() : Set.copyOf(supportedFormats);
        Objects.requireNonNull(defaultFormat, "defaultFormat must not be null");
        if (!supportedFormats.contains(defaultFormat)) {
            throw new IllegalArgumentException("defaultFormat must be included in supportedFormats");
        }
        Objects.requireNonNull(backupBinaryName, "backupBinaryName must not be null");
        Objects.requireNonNull(restoreBinaryName, "restoreBinaryName must not be null");
    }
}
