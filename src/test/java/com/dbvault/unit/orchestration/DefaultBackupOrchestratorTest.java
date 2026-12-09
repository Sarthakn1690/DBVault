package com.dbvault.unit.orchestration;

import com.dbvault.adapters.database.DatabaseAdapterRegistry;
import com.dbvault.core.domain.BackupFormat;
import com.dbvault.core.domain.BackupMetadata;
import com.dbvault.core.domain.BackupRequest;
import com.dbvault.core.domain.BackupResult;
import com.dbvault.core.domain.BackupStatus;
import com.dbvault.core.domain.DatabaseCapabilities;
import com.dbvault.core.domain.DatabaseTarget;
import com.dbvault.core.domain.DatabaseType;
import com.dbvault.core.domain.ExecutionRecord;
import com.dbvault.core.domain.ExecutionStatus;
import com.dbvault.core.domain.RestoreOptions;
import com.dbvault.core.domain.StorageLocation;
import com.dbvault.core.domain.StorageType;
import com.dbvault.core.domain.ToolCheckResult;
import com.dbvault.core.exception.DatabaseAdapterException;
import com.dbvault.core.exception.IntegrityVerificationException;
import com.dbvault.core.orchestration.DefaultBackupOrchestrator;
import com.dbvault.core.spi.DatabaseAdapter;
import com.dbvault.core.spi.ExecutionHistoryRepository;
import com.dbvault.core.spi.MetadataRepository;
import com.dbvault.core.spi.ProcessRunner;
import com.dbvault.core.spi.StorageProvider;
import com.dbvault.process.SafeProcessRunner;
import com.dbvault.processing.GzipCompressionService;
import com.dbvault.processing.Sha256ChecksumService;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.zip.GZIPInputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DefaultBackupOrchestratorTest {

    @Test
    void streamsCompressesHashesStoresAndPersistsVerifiedArtifactAndMetadata() throws Exception {
        String dumpPayload = "-- DBVault test SQL dump\nCREATE TABLE items(id INT);\n".repeat(100);
        byte[] expectedRawBytes = dumpPayload.getBytes(StandardCharsets.UTF_8);

        DatabaseAdapter fakeAdapter = stubAdapter(DatabaseType.MYSQL, (target, format, out, runner) -> {
            try {
                out.write(expectedRawBytes);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });

        InMemoryStorageProvider storage = new InMemoryStorageProvider();
        InMemoryMetadataRepository metadataRepo = new InMemoryMetadataRepository();
        InMemoryExecutionHistoryRepository historyRepo = new InMemoryExecutionHistoryRepository();

        DefaultBackupOrchestrator orchestrator = new DefaultBackupOrchestrator(
                new DatabaseAdapterRegistry(List.of(fakeAdapter)),
                Map.of(StorageType.LOCAL, storage),
                new GzipCompressionService(),
                new Sha256ChecksumService(),
                metadataRepo,
                historyRepo,
                new SafeProcessRunner(),
                true
        );

        DatabaseTarget target = new DatabaseTarget(
                "orders-mysql", DatabaseType.MYSQL, "localhost", 3306, "orders",
                "user", "pass", null, null, Map.of()
        );

        BackupResult result = orchestrator.executeBackup(
                new BackupRequest(target, BackupFormat.SQL_PLAIN, true, StorageType.LOCAL, Map.of())
        );

        BackupMetadata meta = result.metadata();
        assertThat(meta.status()).isEqualTo(BackupStatus.VERIFIED);
        assertThat(meta.compressed()).isTrue();
        assertThat(meta.rawSizeBytes()).isEqualTo(expectedRawBytes.length);
        assertThat(meta.storedSizeBytes()).isGreaterThan(0).isLessThan(expectedRawBytes.length);
        assertThat(meta.storageLocation().objectKey()).startsWith("orders-mysql/").endsWith(".sql.gz");

        // Verify actual stored bytes match SHA-256 and decompress back to exact payload
        byte[] storedBytes = storage.objects.get(meta.storageLocation().objectKey());
        assertThat(storedBytes).hasSize((int) meta.storedSizeBytes());

        String recomputedSha = new Sha256ChecksumService().computeSha256(new ByteArrayInputStream(storedBytes));
        assertThat(recomputedSha).isEqualTo(meta.sha256Checksum());

        try (GZIPInputStream gzipIn = new GZIPInputStream(new ByteArrayInputStream(storedBytes))) {
            assertThat(gzipIn.readAllBytes()).isEqualTo(expectedRawBytes);
        }

        // Verify metadata and JSON manifest persistence
        assertThat(metadataRepo.findById(meta.backupId())).contains(meta);
        assertThat(storage.manifests.get(meta.storageLocation().objectKey())).isEqualTo(meta);
        assertThat(historyRepo.records)
                .extracting(ExecutionRecord::status)
                .containsExactly(ExecutionStatus.RUNNING, ExecutionStatus.SUCCEEDED);
    }

    @Test
    void doesNotStoreArtifactOrMetadataWhenAdapterFails() {
        DatabaseAdapter failingAdapter = stubAdapter(DatabaseType.POSTGRESQL, (target, format, out, runner) -> {
            try {
                out.write("partial".getBytes(StandardCharsets.UTF_8));
            } catch (Exception ignored) {
            }
            throw new DatabaseAdapterException("pg_dump exited with code 2");
        });

        InMemoryStorageProvider storage = new InMemoryStorageProvider();
        InMemoryMetadataRepository metadataRepo = new InMemoryMetadataRepository();
        InMemoryExecutionHistoryRepository historyRepo = new InMemoryExecutionHistoryRepository();

        DefaultBackupOrchestrator orchestrator = new DefaultBackupOrchestrator(
                new DatabaseAdapterRegistry(List.of(failingAdapter)),
                Map.of(StorageType.LOCAL, storage),
                new GzipCompressionService(),
                new Sha256ChecksumService(),
                metadataRepo,
                historyRepo,
                new SafeProcessRunner(),
                true
        );

        DatabaseTarget target = new DatabaseTarget(
                "analytics-pg", DatabaseType.POSTGRESQL, "localhost", 5432, "analytics",
                "postgres", "pass", null, null, Map.of()
        );

        assertThatThrownBy(() -> orchestrator.executeBackup(
                new BackupRequest(target, BackupFormat.PG_CUSTOM, true, StorageType.LOCAL, Map.of())
        )).isInstanceOf(DatabaseAdapterException.class);

        assertThat(storage.objects).isEmpty();
        assertThat(storage.manifests).isEmpty();
        assertThat(metadataRepo.findAll()).isEmpty();
        assertThat(historyRepo.records)
                .extracting(ExecutionRecord::status)
                .containsExactly(ExecutionStatus.RUNNING, ExecutionStatus.FAILED);
    }

    @Test
    void preventsConcurrentOverlappingBackupsForSameTarget() throws Exception {
        CountDownLatch insideBackup = new CountDownLatch(1);
        CountDownLatch releaseBackup = new CountDownLatch(1);

        DatabaseAdapter blockingAdapter = stubAdapter(DatabaseType.MONGODB, (target, format, out, runner) -> {
            insideBackup.countDown();
            try {
                releaseBackup.await(5, TimeUnit.SECONDS);
                out.write("MONGO_ARCHIVE".getBytes(StandardCharsets.UTF_8));
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });

        InMemoryStorageProvider storage = new InMemoryStorageProvider();
        InMemoryMetadataRepository metadataRepo = new InMemoryMetadataRepository();
        InMemoryExecutionHistoryRepository historyRepo = new InMemoryExecutionHistoryRepository();

        DefaultBackupOrchestrator orchestrator = new DefaultBackupOrchestrator(
                new DatabaseAdapterRegistry(List.of(blockingAdapter)),
                Map.of(StorageType.LOCAL, storage),
                new GzipCompressionService(),
                new Sha256ChecksumService(),
                metadataRepo,
                historyRepo,
                new SafeProcessRunner(),
                true
        );

        DatabaseTarget target = new DatabaseTarget(
                "catalog-mongo", DatabaseType.MONGODB, "localhost", 27017, "catalog",
                null, null, null, null, Map.of()
        );
        BackupRequest request = new BackupRequest(target, BackupFormat.MONGODB_ARCHIVE, true, StorageType.LOCAL, Map.of());

        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<BackupResult> first = pool.submit(() -> orchestrator.executeBackup(request));
            assertThat(insideBackup.await(3, TimeUnit.SECONDS)).isTrue();

            assertThatThrownBy(() -> orchestrator.executeBackup(request))
                    .isInstanceOf(DatabaseAdapterException.class)
                    .hasMessageContaining("already in progress");

            releaseBackup.countDown();
            assertThat(first.get(5, TimeUnit.SECONDS).metadata().status()).isEqualTo(BackupStatus.VERIFIED);
        }

        assertThat(historyRepo.records)
                .extracting(ExecutionRecord::status)
                .contains(ExecutionStatus.SKIPPED, ExecutionStatus.SUCCEEDED);
    }

    @Test
    void rollsBackCorruptArtifactAndPreservesExistingValidBackupsOnFailure() {
        byte[] validPayload = "-- Valid SQL dump\nCREATE TABLE ok(id INT);\n".getBytes(StandardCharsets.UTF_8);
        DatabaseAdapter goodAdapter = stubAdapter(DatabaseType.MYSQL, (target, format, out, runner) -> {
            try {
                out.write(validPayload);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });

        InMemoryStorageProvider storage = new InMemoryStorageProvider();
        InMemoryMetadataRepository metadataRepo = new InMemoryMetadataRepository();
        InMemoryExecutionHistoryRepository historyRepo = new InMemoryExecutionHistoryRepository();

        DefaultBackupOrchestrator goodOrchestrator = new DefaultBackupOrchestrator(
                new DatabaseAdapterRegistry(List.of(goodAdapter)),
                Map.of(StorageType.LOCAL, storage),
                new GzipCompressionService(),
                new Sha256ChecksumService(),
                metadataRepo,
                historyRepo,
                new SafeProcessRunner(),
                true
        );

        DatabaseTarget target = new DatabaseTarget(
                "orders-mysql", DatabaseType.MYSQL, "localhost", 3306, "orders",
                "user", "pass", null, null, Map.of()
        );
        BackupResult validResult = goodOrchestrator.executeBackup(
                new BackupRequest(target, BackupFormat.SQL_PLAIN, true, StorageType.LOCAL, Map.of())
        );

        // Simulate a storage backend that corrupts newly uploaded bytes on a subsequent backup
        storage.corruptNextStore = true;
        assertThatThrownBy(() -> goodOrchestrator.executeBackup(
                new BackupRequest(target, BackupFormat.SQL_PLAIN, true, StorageType.LOCAL, Map.of())
        )).isInstanceOf(IntegrityVerificationException.class);

        // New corrupt object was rolled back, and previous valid backup + metadata + manifest are untouched
        assertThat(storage.objects).containsOnlyKeys(validResult.metadata().storageLocation().objectKey());
        assertThat(storage.manifests).containsOnlyKeys(validResult.metadata().storageLocation().objectKey());
        assertThat(metadataRepo.findAll()).containsExactly(validResult.metadata());
    }

    @FunctionalInterface
    private interface BackupBehavior {
        void run(DatabaseTarget target, BackupFormat format, OutputStream out, ProcessRunner runner);
    }

    private static DatabaseAdapter stubAdapter(DatabaseType type, BackupBehavior behavior) {
        BackupFormat defaultFmt = switch (type) {
            case MYSQL -> BackupFormat.SQL_PLAIN;
            case POSTGRESQL -> BackupFormat.PG_CUSTOM;
            case MONGODB -> BackupFormat.MONGODB_ARCHIVE;
        };
        DatabaseCapabilities caps = new DatabaseCapabilities(
                type, Set.of(defaultFmt), defaultFmt, true, false, true, "dump", "restore"
        );
        return new DatabaseAdapter() {
            @Override
            public DatabaseType supportedType() {
                return type;
            }

            @Override
            public DatabaseCapabilities capabilities() {
                return caps;
            }

            @Override
            public ToolCheckResult verifyTools(DatabaseTarget target, ProcessRunner processRunner) {
                return null;
            }

            @Override
            public void executeBackup(DatabaseTarget target, BackupFormat format, OutputStream dumpOutput, ProcessRunner processRunner) {
                behavior.run(target, format, dumpOutput, processRunner);
            }

            @Override
            public void executeRestore(DatabaseTarget target, BackupFormat format, InputStream dumpInput, RestoreOptions options, ProcessRunner processRunner) {
                throw new UnsupportedOperationException();
            }
        };
    }

    private static final class InMemoryStorageProvider implements StorageProvider {
        private final Map<String, byte[]> objects = new ConcurrentHashMap<>();
        private final Map<String, BackupMetadata> manifests = new ConcurrentHashMap<>();
        private boolean corruptNextStore = false;

        @Override
        public StorageType supportedType() {
            return StorageType.LOCAL;
        }

        @Override
        public StorageLocation store(String objectKey, InputStream dataStream, long contentLengthHint) {
            try {
                ByteArrayOutputStream buf = new ByteArrayOutputStream();
                dataStream.transferTo(buf);
                byte[] bytes = buf.toByteArray();
                if (corruptNextStore) {
                    corruptNextStore = false;
                    bytes[0] = (byte) (bytes[0] ^ 0xFF);
                }
                objects.put(objectKey, bytes);
                return new StorageLocation(StorageType.LOCAL, "mem-root", objectKey);
            } catch (Exception ex) {
                throw new RuntimeException(ex);
            }
        }

        @Override
        public InputStream load(StorageLocation location) {
            return new ByteArrayInputStream(objects.get(location.objectKey()));
        }

        @Override
        public void delete(StorageLocation location) {
            objects.remove(location.objectKey());
            manifests.remove(location.objectKey());
        }

        @Override
        public boolean exists(StorageLocation location) {
            return objects.containsKey(location.objectKey());
        }

        @Override
        public void storeManifest(StorageLocation backupLocation, BackupMetadata metadata) {
            manifests.put(backupLocation.objectKey(), metadata);
        }

        @Override
        public Optional<BackupMetadata> loadManifest(StorageLocation backupLocation) {
            return Optional.ofNullable(manifests.get(backupLocation.objectKey()));
        }
    }

    private static final class InMemoryMetadataRepository implements MetadataRepository {
        private final Map<String, BackupMetadata> store = new ConcurrentHashMap<>();

        @Override
        public void save(BackupMetadata metadata) {
            store.put(metadata.backupId(), metadata);
        }

        @Override
        public void updateStatus(String backupId, BackupStatus status) {
            store.computeIfPresent(backupId, (k, existing) -> existing.withStatus(status));
        }

        @Override
        public Optional<BackupMetadata> findById(String backupId) {
            return Optional.ofNullable(store.get(backupId));
        }

        @Override
        public List<BackupMetadata> findByTarget(String targetName) {
            return store.values().stream().filter(m -> m.targetName().equals(targetName)).toList();
        }

        @Override
        public List<BackupMetadata> findAll() {
            return List.copyOf(store.values());
        }

        @Override
        public void deleteById(String backupId) {
            store.remove(backupId);
        }
    }

    private static final class InMemoryExecutionHistoryRepository implements ExecutionHistoryRepository {
        private final List<ExecutionRecord> records = java.util.Collections.synchronizedList(new ArrayList<>());

        @Override
        public void save(ExecutionRecord record) {
            records.add(record);
        }

        @Override
        public List<ExecutionRecord> findRecent(int limit) {
            return records.stream().limit(limit).toList();
        }

        @Override
        public List<ExecutionRecord> findByTarget(String targetName, int limit) {
            return records.stream().filter(r -> r.targetName().equals(targetName)).limit(limit).toList();
        }
    }
}
