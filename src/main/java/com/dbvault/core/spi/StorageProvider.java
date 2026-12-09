package com.dbvault.core.spi;

import com.dbvault.core.domain.BackupMetadata;
import com.dbvault.core.domain.StorageLocation;
import com.dbvault.core.domain.StorageType;

import java.io.InputStream;
import java.util.Optional;

/**
 * Extensible storage backend contract for persisting and retrieving backup streams and JSON manifests.
 */
public interface StorageProvider {

    StorageType supportedType();

    StorageLocation store(String objectKey, InputStream dataStream, long contentLengthHint);

    InputStream load(StorageLocation location);

    void delete(StorageLocation location);

    boolean exists(StorageLocation location);

    void storeManifest(StorageLocation backupLocation, BackupMetadata metadata);

    Optional<BackupMetadata> loadManifest(StorageLocation backupLocation);
}
