package com.dbvault.core.orchestration;

import com.dbvault.core.domain.BackupMetadata;
import com.dbvault.core.domain.BackupStatus;
import com.dbvault.core.domain.ExecutionRecord;
import com.dbvault.core.domain.ExecutionStatus;
import com.dbvault.core.domain.ExecutionType;
import com.dbvault.core.domain.StorageType;
import com.dbvault.core.exception.DbVaultException;
import com.dbvault.core.exception.IntegrityVerificationException;
import com.dbvault.core.spi.ChecksumService;
import com.dbvault.core.spi.ExecutionHistoryRepository;
import com.dbvault.core.spi.MetadataRepository;
import com.dbvault.core.spi.StorageProvider;

import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Verifies stored backup artifacts against their recorded SHA-256 digests in H2 metadata.
 */
public final class VerificationService {

    private final MetadataRepository metadataRepository;
    private final ExecutionHistoryRepository executionHistoryRepository;
    private final Map<StorageType, StorageProvider> storageProviders;
    private final ChecksumService checksumService;

    public VerificationService(
            MetadataRepository metadataRepository,
            ExecutionHistoryRepository executionHistoryRepository,
            Map<StorageType, StorageProvider> storageProviders,
            ChecksumService checksumService
    ) {
        this.metadataRepository = Objects.requireNonNull(metadataRepository, "metadataRepository must not be null");
        this.executionHistoryRepository = Objects.requireNonNull(
                executionHistoryRepository, "executionHistoryRepository must not be null"
        );
        this.storageProviders = Map.copyOf(Objects.requireNonNull(storageProviders, "storageProviders must not be null"));
        this.checksumService = Objects.requireNonNull(checksumService, "checksumService must not be null");
    }

    public VerificationResult verifyBackup(String backupId) {
        Objects.requireNonNull(backupId, "backupId must not be null");
        BackupMetadata metadata = metadataRepository.findById(backupId)
                .orElseThrow(() -> new IntegrityVerificationException("Backup metadata not found: " + backupId));

        StorageProvider provider = storageProviders.get(metadata.storageLocation().type());
        if (provider == null) {
            throw new DbVaultException("No storage provider registered for type: " + metadata.storageLocation().type());
        }

        String executionId = UUID.randomUUID().toString();
        Instant startedAt = Instant.now();

        if (!provider.exists(metadata.storageLocation())) {
            String msg = "Backup artifact missing from storage: " + metadata.storageLocation().objectKey();
            metadataRepository.updateStatus(backupId, BackupStatus.CORRUPTED);
            executionHistoryRepository.save(new ExecutionRecord(
                    executionId, ExecutionType.VERIFY, metadata.targetName(), backupId,
                    ExecutionStatus.FAILED, startedAt, Instant.now(), msg, msg
            ));
            return new VerificationResult(backupId, false, metadata.sha256Checksum(), null, msg);
        }

        String actualSha256;
        try (InputStream stream = provider.load(metadata.storageLocation())) {
            actualSha256 = checksumService.computeSha256(stream);
        } catch (IOException ex) {
            throw new IntegrityVerificationException("Failed reading backup artifact for verification: " + backupId, ex);
        }

        boolean matched = metadata.sha256Checksum().equalsIgnoreCase(actualSha256);
        Instant finishedAt = Instant.now();

        if (matched) {
            metadataRepository.updateStatus(backupId, BackupStatus.VERIFIED);
            String msg = "SHA-256 verification passed";
            executionHistoryRepository.save(new ExecutionRecord(
                    executionId, ExecutionType.VERIFY, metadata.targetName(), backupId,
                    ExecutionStatus.SUCCEEDED, startedAt, finishedAt, msg, null
            ));
            return new VerificationResult(backupId, true, metadata.sha256Checksum(), actualSha256, msg);
        } else {
            metadataRepository.updateStatus(backupId, BackupStatus.CORRUPTED);
            String msg = "SHA-256 checksum mismatch (expected=" + metadata.sha256Checksum() + ", actual=" + actualSha256 + ")";
            executionHistoryRepository.save(new ExecutionRecord(
                    executionId, ExecutionType.VERIFY, metadata.targetName(), backupId,
                    ExecutionStatus.FAILED, startedAt, finishedAt, msg, msg
            ));
            return new VerificationResult(backupId, false, metadata.sha256Checksum(), actualSha256, msg);
        }
    }

    public VerificationResult verifyOrThrow(String backupId) {
        VerificationResult result = verifyBackup(backupId);
        if (!result.valid()) {
            throw new IntegrityVerificationException(result.message());
        }
        return result;
    }

    public record VerificationResult(
            String backupId,
            boolean valid,
            String expectedSha256,
            String actualSha256,
            String message
    ) {
    }
}
