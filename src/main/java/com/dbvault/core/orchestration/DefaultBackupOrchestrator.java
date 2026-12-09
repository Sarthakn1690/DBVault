package com.dbvault.core.orchestration;

import com.dbvault.adapters.database.DatabaseAdapterRegistry;
import com.dbvault.core.domain.BackupFormat;
import com.dbvault.core.domain.BackupMetadata;
import com.dbvault.core.domain.BackupRequest;
import com.dbvault.core.domain.BackupResult;
import com.dbvault.core.domain.BackupStatus;
import com.dbvault.core.domain.DatabaseTarget;
import com.dbvault.core.domain.ExecutionRecord;
import com.dbvault.core.domain.ExecutionStatus;
import com.dbvault.core.domain.ExecutionType;
import com.dbvault.core.domain.StorageLocation;
import com.dbvault.core.domain.StorageType;
import com.dbvault.core.exception.DatabaseAdapterException;
import com.dbvault.core.exception.DbVaultException;
import com.dbvault.core.exception.IntegrityVerificationException;
import com.dbvault.core.spi.BackupOrchestrator;
import com.dbvault.core.spi.ChecksumService;
import com.dbvault.core.spi.CompressionService;
import com.dbvault.core.spi.DatabaseAdapter;
import com.dbvault.core.spi.ExecutionHistoryRepository;
import com.dbvault.core.spi.MetadataRepository;
import com.dbvault.core.spi.ProcessRunner;
import com.dbvault.core.spi.StorageProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Independent backup orchestration pipeline.
 * Coordinates per-target overlap locking, native adapter streaming, GZIP compression,
 * SHA-256 digest computation, storage persistence, H2 metadata persistence, and JSON manifest export.
 */
public final class DefaultBackupOrchestrator implements BackupOrchestrator {

    private static final Logger log = LoggerFactory.getLogger(DefaultBackupOrchestrator.class);
    private static final DateTimeFormatter KEY_TIMESTAMP_FORMAT =
            DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);

    private final DatabaseAdapterRegistry adapterRegistry;
    private final Map<StorageType, StorageProvider> storageProviders;
    private final CompressionService compressionService;
    private final ChecksumService checksumService;
    private final MetadataRepository metadataRepository;
    private final ExecutionHistoryRepository executionHistoryRepository;
    private final ProcessRunner processRunner;
    private final boolean writeJsonManifests;
    private final ConcurrentHashMap<String, ReentrantLock> targetLocks = new ConcurrentHashMap<>();

    public DefaultBackupOrchestrator(
            DatabaseAdapterRegistry adapterRegistry,
            Map<StorageType, StorageProvider> storageProviders,
            CompressionService compressionService,
            ChecksumService checksumService,
            MetadataRepository metadataRepository,
            ExecutionHistoryRepository executionHistoryRepository,
            ProcessRunner processRunner,
            boolean writeJsonManifests
    ) {
        this.adapterRegistry = Objects.requireNonNull(adapterRegistry, "adapterRegistry must not be null");
        this.storageProviders = Map.copyOf(Objects.requireNonNull(storageProviders, "storageProviders must not be null"));
        this.compressionService = Objects.requireNonNull(compressionService, "compressionService must not be null");
        this.checksumService = Objects.requireNonNull(checksumService, "checksumService must not be null");
        this.metadataRepository = Objects.requireNonNull(metadataRepository, "metadataRepository must not be null");
        this.executionHistoryRepository = Objects.requireNonNull(
                executionHistoryRepository, "executionHistoryRepository must not be null"
        );
        this.processRunner = Objects.requireNonNull(processRunner, "processRunner must not be null");
        this.writeJsonManifests = writeJsonManifests;
    }

    @Override
    public BackupResult executeBackup(BackupRequest request) {
        Objects.requireNonNull(request, "request must not be null");
        DatabaseTarget target = request.target();
        String targetName = target.name();

        ReentrantLock lock = targetLocks.computeIfAbsent(targetName, k -> new ReentrantLock());
        if (!lock.tryLock()) {
            String skippedId = UUID.randomUUID().toString();
            Instant now = Instant.now();
            executionHistoryRepository.save(new ExecutionRecord(
                    skippedId,
                    ExecutionType.BACKUP,
                    targetName,
                    null,
                    ExecutionStatus.SKIPPED,
                    now,
                    now,
                    "Skipped overlapping backup for target " + targetName,
                    null
            ));
            throw new DatabaseAdapterException("Backup already in progress for target: " + targetName);
        }

        String executionId = UUID.randomUUID().toString();
        String backupId = UUID.randomUUID().toString();
        Instant startedAt = Instant.now();
        Path stagingFile = null;
        StorageProvider storageProvider = resolveStorageProvider(request.storageType());
        StorageLocation storedLocation = null;

        try {
            executionHistoryRepository.save(new ExecutionRecord(
                    executionId,
                    ExecutionType.BACKUP,
                    targetName,
                    backupId,
                    ExecutionStatus.RUNNING,
                    startedAt,
                    null,
                    "Backup started for target " + targetName,
                    null
            ));

            DatabaseAdapter adapter = adapterRegistry.getAdapter(target.type());
            BackupFormat effectiveFormat = request.format() != null
                    ? request.format()
                    : adapter.capabilities().defaultFormat();

            if (!adapter.capabilities().supportedFormats().contains(effectiveFormat)) {
                throw new DatabaseAdapterException(
                        "Engine " + target.type() + " does not support backup format " + effectiveFormat
                );
            }

            stagingFile = Files.createTempFile("dbvault-stage-", ".tmp");
            StreamStats stats = executeDumpToStagingFile(adapter, target, effectiveFormat, request.compress(), stagingFile);

            if (stats.rawBytes() <= 0 || stats.storedBytes() <= 0) {
                throw new DatabaseAdapterException(
                        "Backup produced empty output for target " + targetName
                );
            }

            String objectKey = buildObjectKey(targetName, backupId, startedAt, effectiveFormat, request.compress());
            try (InputStream stagedIn = new BufferedInputStream(Files.newInputStream(stagingFile), 65_536)) {
                storedLocation = storageProvider.store(objectKey, stagedIn, stats.storedBytes());
            }

            if (!storageProvider.exists(storedLocation)) {
                throw new DbVaultException("Stored backup artifact missing verification check at " + storedLocation);
            }

            // Verify stored artifact SHA-256 checksum end-to-end before recording any metadata.
            String verifiedSha256;
            try (InputStream storedIn = storageProvider.load(storedLocation)) {
                verifiedSha256 = checksumService.computeSha256(storedIn);
            }
            if (!stats.sha256Hex().equals(verifiedSha256)) {
                throw new IntegrityVerificationException(
                        "Stored artifact SHA-256 mismatch for backup " + backupId
                                + " (expected=" + stats.sha256Hex() + ", actual=" + verifiedSha256 + ")"
                );
            }

            Instant completedAt = Instant.now();
            BackupMetadata metadata = new BackupMetadata(
                    backupId,
                    targetName,
                    target.type(),
                    target.database(),
                    effectiveFormat,
                    request.compress(),
                    stats.rawBytes(),
                    stats.storedBytes(),
                    stats.sha256Hex(),
                    storedLocation,
                    BackupStatus.VERIFIED,
                    startedAt,
                    completedAt,
                    Map.of(
                            "host", target.host(),
                            "port", Integer.toString(target.port())
                    )
            );

            if (writeJsonManifests) {
                storageProvider.storeManifest(storedLocation, metadata);
            }
            metadataRepository.save(metadata);

            executionHistoryRepository.save(new ExecutionRecord(
                    executionId,
                    ExecutionType.BACKUP,
                    targetName,
                    backupId,
                    ExecutionStatus.SUCCEEDED,
                    startedAt,
                    completedAt,
                    "Backup completed (" + stats.storedBytes() + " bytes)",
                    null
            ));

            Duration duration = Duration.between(startedAt, completedAt);
            log.info("Backup {} succeeded for target {} ({} bytes, sha256={})",
                    backupId, targetName, stats.storedBytes(), stats.sha256Hex());
            return new BackupResult(executionId, metadata, duration, 0);

        } catch (RuntimeException ex) {
            rollbackStoredObjectQuietly(storageProvider, storedLocation);
            recordFailureQuietly(executionId, targetName, backupId, startedAt, ex);
            throw ex;
        } catch (IOException ex) {
            rollbackStoredObjectQuietly(storageProvider, storedLocation);
            recordFailureQuietly(executionId, targetName, backupId, startedAt, ex);
            throw new DbVaultException("I/O error during backup orchestration for " + targetName, ex);
        } finally {
            deleteQuietly(stagingFile);
            lock.unlock();
        }
    }

    private StreamStats executeDumpToStagingFile(
            DatabaseAdapter adapter,
            DatabaseTarget target,
            BackupFormat format,
            boolean compress,
            Path stagingFile
    ) throws IOException {
        CountingOutputStream rawCounter;
        ChecksumService.HashingOutputStream hashingStream;

        try (OutputStream fileOut = new BufferedOutputStream(Files.newOutputStream(stagingFile), 65_536)) {
            hashingStream = checksumService.wrapForHashing(fileOut);
            try (OutputStream compressionLayer = compress
                    ? compressionService.wrapForCompression(hashingStream)
                    : hashingStream) {
                rawCounter = new CountingOutputStream(compressionLayer);
                try {
                    adapter.executeBackup(target, format, rawCounter, processRunner);
                } finally {
                    rawCounter.flush();
                }
            }
        }

        return new StreamStats(
                rawCounter.bytesWritten(),
                hashingStream.bytesWritten(),
                hashingStream.sha256Hex()
        );
    }

    private StorageProvider resolveStorageProvider(StorageType storageType) {
        StorageProvider provider = storageProviders.get(storageType);
        if (provider == null) {
            throw new DbVaultException("No storage provider registered for type: " + storageType);
        }
        return provider;
    }

    static String buildObjectKey(
            String targetName,
            String backupId,
            Instant timestamp,
            BackupFormat format,
            boolean compressed
    ) {
        String shortId = backupId.length() >= 8 ? backupId.substring(0, 8) : backupId;
        String suffix = format.fileExtension() + (compressed ? ".gz" : "");
        return targetName + "/" + KEY_TIMESTAMP_FORMAT.format(timestamp) + "_" + shortId + suffix;
    }

    private void rollbackStoredObjectQuietly(StorageProvider provider, StorageLocation location) {
        if (location == null) {
            return;
        }
        try {
            provider.delete(location);
        } catch (Exception ex) {
            log.warn("Failed to roll back partial artifact at {}: {}", location, ex.getMessage());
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
                    ExecutionType.BACKUP,
                    targetName,
                    backupId,
                    ExecutionStatus.FAILED,
                    startedAt,
                    Instant.now(),
                    "Backup failed for target " + targetName,
                    ex.getMessage()
            ));
        } catch (Exception repoEx) {
            log.warn("Failed to persist failure execution record {}: {}", executionId, repoEx.getMessage());
        }
    }

    private static void deleteQuietly(Path path) {
        if (path == null) {
            return;
        }
        try {
            Files.deleteIfExists(path);
        } catch (IOException ex) {
            log.warn("Failed to delete staging file {}: {}", path, ex.getMessage());
        }
    }

    private record StreamStats(long rawBytes, long storedBytes, String sha256Hex) {
    }

    private static final class CountingOutputStream extends FilterOutputStream {
        private long count;

        private CountingOutputStream(OutputStream out) {
            super(out);
        }

        @Override
        public void write(int b) throws IOException {
            out.write(b);
            count++;
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            out.write(b, off, len);
            count += len;
        }

        @Override
        public void close() throws IOException {
            out.flush();
        }

        private long bytesWritten() {
            return count;
        }
    }
}
