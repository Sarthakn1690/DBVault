package com.dbvault.core.orchestration;

import com.dbvault.adapters.database.DatabaseAdapterRegistry;
import com.dbvault.core.domain.BackupMetadata;
import com.dbvault.core.domain.BackupStatus;
import com.dbvault.core.domain.DatabaseTarget;
import com.dbvault.core.domain.ExecutionRecord;
import com.dbvault.core.domain.ExecutionStatus;
import com.dbvault.core.domain.ExecutionType;
import com.dbvault.core.domain.RestoreOptions;
import com.dbvault.core.domain.RestoreRequest;
import com.dbvault.core.domain.RestoreResult;
import com.dbvault.core.domain.StorageType;
import com.dbvault.core.exception.DatabaseAdapterException;
import com.dbvault.core.exception.DbVaultException;
import com.dbvault.core.exception.RestoreSafetyException;
import com.dbvault.core.spi.CompressionService;
import com.dbvault.core.spi.DatabaseAdapter;
import com.dbvault.core.spi.ExecutionHistoryRepository;
import com.dbvault.core.spi.MetadataRepository;
import com.dbvault.core.spi.ProcessRunner;
import com.dbvault.core.spi.RestoreOrchestrator;
import com.dbvault.core.spi.StorageProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Independent restore orchestration pipeline.
 * Enforces explicit overwrite confirmation, pre-restore SHA-256 verification,
 * engine compatibility checks, streaming decompression, and audit logging.
 */
public final class DefaultRestoreOrchestrator implements RestoreOrchestrator {

    private static final Logger log = LoggerFactory.getLogger(DefaultRestoreOrchestrator.class);

    private final DatabaseAdapterRegistry adapterRegistry;
    private final Map<StorageType, StorageProvider> storageProviders;
    private final CompressionService compressionService;
    private final VerificationService verificationService;
    private final MetadataRepository metadataRepository;
    private final ExecutionHistoryRepository executionHistoryRepository;
    private final ProcessRunner processRunner;
    private final ConcurrentHashMap<String, ReentrantLock> targetLocks = new ConcurrentHashMap<>();

    public DefaultRestoreOrchestrator(
            DatabaseAdapterRegistry adapterRegistry,
            Map<StorageType, StorageProvider> storageProviders,
            CompressionService compressionService,
            VerificationService verificationService,
            MetadataRepository metadataRepository,
            ExecutionHistoryRepository executionHistoryRepository,
            ProcessRunner processRunner
    ) {
        this.adapterRegistry = Objects.requireNonNull(adapterRegistry, "adapterRegistry must not be null");
        this.storageProviders = Map.copyOf(Objects.requireNonNull(storageProviders, "storageProviders must not be null"));
        this.compressionService = Objects.requireNonNull(compressionService, "compressionService must not be null");
        this.verificationService = Objects.requireNonNull(verificationService, "verificationService must not be null");
        this.metadataRepository = Objects.requireNonNull(metadataRepository, "metadataRepository must not be null");
        this.executionHistoryRepository = Objects.requireNonNull(
                executionHistoryRepository, "executionHistoryRepository must not be null"
        );
        this.processRunner = Objects.requireNonNull(processRunner, "processRunner must not be null");
    }

    @Override
    public RestoreResult executeRestore(RestoreRequest request) {
        Objects.requireNonNull(request, "request must not be null");
        DatabaseTarget target = request.target();
        String targetName = target.name();

        if (!request.options().forceOverwrite()) {
            throw new RestoreSafetyException(
                    "Restore aborted: explicit confirmation (--force) is required before overwriting target '"
                            + targetName + "'"
            );
        }

        BackupMetadata metadata = metadataRepository.findById(request.backupId())
                .orElseThrow(() -> new DbVaultException("Backup metadata not found: " + request.backupId()));

        if (metadata.status() == BackupStatus.DELETED
        || metadata.status() == BackupStatus.IN_PROGRESS
        || metadata.status() == BackupStatus.CORRUPTED) {
            throw new RestoreSafetyException(
                    "Backup " + request.backupId() + " is not restorable (status=" + metadata.status() + ")"
            );
        }
        if (metadata.databaseType() != target.type()) {
            throw new RestoreSafetyException(
                    "Engine mismatch: backup " + request.backupId() + " is " + metadata.databaseType()
                            + " but target '" + targetName + "' is " + target.type()
            );
        }

        ReentrantLock lock = targetLocks.computeIfAbsent(targetName, k -> new ReentrantLock());
        if (!lock.tryLock()) {
            throw new DatabaseAdapterException("Restore already in progress for target: " + targetName);
        }

        String executionId = UUID.randomUUID().toString();
        Instant startedAt = Instant.now();

        try {
            executionHistoryRepository.save(new ExecutionRecord(
                    executionId,
                    ExecutionType.RESTORE,
                    targetName,
                    request.backupId(),
                    ExecutionStatus.RUNNING,
                    startedAt,
                    null,
                    "Restore started for target " + targetName + " from backup " + request.backupId(),
                    null
            ));

            if (request.verifyIntegrity()) {
                verificationService.verifyOrThrow(request.backupId());
            }

            StorageProvider provider = storageProviders.get(metadata.storageLocation().type());
            if (provider == null) {
                throw new DbVaultException("No storage provider registered for type: " + metadata.storageLocation().type());
            }

            DatabaseAdapter adapter = adapterRegistry.getAdapter(target.type());
            Map<String, String> mergedEngineOptions = new HashMap<>(request.options().engineOptions());
            mergedEngineOptions.putIfAbsent("sourceDatabase", metadata.databaseName());
            RestoreOptions effectiveOptions = new RestoreOptions(
                    request.options().forceOverwrite(),
                    request.options().dropExisting(),
                    mergedEngineOptions
            );
            try (InputStream storedStream = provider.load(metadata.storageLocation());
                 InputStream restoreStream = metadata.compressed()
                         ? compressionService.wrapForDecompression(storedStream)
                         : storedStream) {
                adapter.executeRestore(target, metadata.format(), restoreStream, effectiveOptions, processRunner);
            }

            Instant finishedAt = Instant.now();
            executionHistoryRepository.save(new ExecutionRecord(
                    executionId,
                    ExecutionType.RESTORE,
                    targetName,
                    request.backupId(),
                    ExecutionStatus.SUCCEEDED,
                    startedAt,
                    finishedAt,
                    "Restore completed from backup " + request.backupId(),
                    null
            ));

            Duration elapsed = Duration.between(startedAt, finishedAt);
            log.info("Restore {} succeeded for target {} from backup {} in {} ms",
                    executionId, targetName, request.backupId(), elapsed.toMillis());
            return new RestoreResult(executionId, request.backupId(), targetName, request.verifyIntegrity(), elapsed);

        } catch (RuntimeException ex) {
            recordFailureQuietly(executionId, targetName, request.backupId(), startedAt, ex);
            throw ex;
        } catch (IOException ex) {
            recordFailureQuietly(executionId, targetName, request.backupId(), startedAt, ex);
            throw new DbVaultException("I/O error during restore orchestration for " + targetName, ex);
        } finally {
            lock.unlock();
        }
    }

    private void recordFailureQuietly(
            String executionId,
            String targetName,
            String backupId,
            Instant startedAt,
            Throwable ex
    ) {
        try {
            executionHistoryRepository.save(new ExecutionRecord(
                    executionId,
                    ExecutionType.RESTORE,
                    targetName,
                    backupId,
                    ExecutionStatus.FAILED,
                    startedAt,
                    Instant.now(),
                    "Restore failed for target " + targetName,
                    ex.getMessage()
            ));
        } catch (Exception repoEx) {
            log.warn("Failed to persist restore failure record {}: {}", executionId, repoEx.getMessage());
        }
    }
}
