package com.dbvault.core.spi;

import com.dbvault.core.domain.BackupMetadata;
import com.dbvault.core.domain.BackupStatus;

import java.util.List;
import java.util.Optional;

/**
 * Single authoritative backup metadata repository backed by embedded H2.
 */
public interface MetadataRepository {

    void save(BackupMetadata metadata);

    void updateStatus(String backupId, BackupStatus status);

    Optional<BackupMetadata> findById(String backupId);

    List<BackupMetadata> findByTarget(String targetName);

    List<BackupMetadata> findAll();

    void deleteById(String backupId);
}
