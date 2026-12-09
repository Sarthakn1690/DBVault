package com.dbvault.unit.orchestration;

import com.dbvault.core.domain.BackupFormat;
import com.dbvault.core.domain.BackupMetadata;
import com.dbvault.core.domain.BackupStatus;
import com.dbvault.core.domain.DatabaseType;
import com.dbvault.core.domain.ExecutionRecord;
import com.dbvault.core.domain.ExecutionStatus;
import com.dbvault.core.domain.RetentionPolicy;
import com.dbvault.core.domain.StorageLocation;
import com.dbvault.core.domain.StorageType;
import com.dbvault.core.exception.IntegrityVerificationException;
import com.dbvault.core.orchestration.RetentionService;
import com.dbvault.core.orchestration.VerificationService;
import com.dbvault.core.spi.StorageProvider;
import com.dbvault.persistence.H2DataSourceFactory;
import com.dbvault.persistence.H2ExecutionHistoryRepository;
import com.dbvault.persistence.H2MetadataRepository;
import com.dbvault.persistence.SchemaMigrator;
import com.dbvault.processing.Sha256ChecksumService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class VerificationAndRetentionTest {

    private H2MetadataRepository metadataRepo;
    private H2ExecutionHistoryRepository historyRepo;
    private MapStorageProvider storage;
    private Sha256ChecksumService checksumService;

    @BeforeEach
    void setUp() {
        DataSource ds = H2DataSourceFactory.createInMemoryDataSource("vr-" + UUID.randomUUID());
        new SchemaMigrator(ds).migrate();
        metadataRepo = new H2MetadataRepository(ds);
        historyRepo = new H2ExecutionHistoryRepository(ds);
        storage = new MapStorageProvider();
        checksumService = new Sha256ChecksumService();
    }

    @Test
    void verifiesValidArtifactAndMarksTamperedArtifactCorrupted() {
        byte[] payload = "CREATE TABLE verified_ok(id INT);\n".getBytes(StandardCharsets.UTF_8);
        String sha256 = checksumService.computeSha256(new ByteArrayInputStream(payload));
        StorageLocation loc = storage.store("orders/b1.sql.gz", new ByteArrayInputStream(payload), payload.length);

        BackupMetadata meta = new BackupMetadata(
                "b-verify-1", "orders-mysql", DatabaseType.MYSQL, "orders",
                BackupFormat.SQL_PLAIN, true, payload.length, payload.length,
                sha256, loc, BackupStatus.COMPLETED,
                Instant.parse("2026-12-09T10:00:00Z"), Instant.parse("2026-12-09T10:00:05Z"), Map.of()
        );
        metadataRepo.save(meta);

        VerificationService verifier = new VerificationService(
                metadataRepo, historyRepo, Map.of(StorageType.LOCAL, storage), checksumService
        );

        VerificationService.VerificationResult okResult = verifier.verifyBackup("b-verify-1");
        assertThat(okResult.valid()).isTrue();
        assertThat(metadataRepo.findById("b-verify-1")).get()
                .extracting(BackupMetadata::status).isEqualTo(BackupStatus.VERIFIED);

        // Tamper with stored bytes
        storage.objects.put("orders/b1.sql.gz", "CORRUPTED".getBytes(StandardCharsets.UTF_8));
        VerificationService.VerificationResult badResult = verifier.verifyBackup("b-verify-1");
        assertThat(badResult.valid()).isFalse();
        assertThat(metadataRepo.findById("b-verify-1")).get()
                .extracting(BackupMetadata::status).isEqualTo(BackupStatus.CORRUPTED);
        assertThatThrownBy(() -> verifier.verifyOrThrow("b-verify-1"))
                .isInstanceOf(IntegrityVerificationException.class);
    }

    @Test
    void appliesMaxCountAndMaxAgeRetentionWithoutDeletingNewerBackups() {
        Instant now = Instant.parse("2026-12-09T12:00:00Z");
        Clock fixedClock = Clock.fixed(now, ZoneOffset.UTC);

        saveStoredBackup("b-newest", now.minusSeconds(3600));              // 1h old -> keep
        saveStoredBackup("b-second", now.minusSeconds(2 * 86400L));        // 2d old -> keep
        saveStoredBackup("b-third-over-count", now.minusSeconds(3 * 86400L)); // 3d old, index 2 >= maxBackups(2) -> prune
        saveStoredBackup("b-old", now.minusSeconds(40 * 86400L));          // 40d old > maxAgeDays(30) -> prune

        RetentionService retentionService = new RetentionService(
                metadataRepo, historyRepo, Map.of(StorageType.LOCAL, storage), fixedClock
        );

        RetentionService.RetentionResult result = retentionService.applyRetention(
                "orders-mysql", new RetentionPolicy(2, 30)
        );

        assertThat(result.prunedBackupIds()).containsExactlyInAnyOrder("b-third-over-count", "b-old");
        assertThat(result.failedBackupIds()).isEmpty();
        assertThat(metadataRepo.findByTarget("orders-mysql"))
                .extracting(BackupMetadata::backupId)
                .containsExactly("b-newest", "b-second");
        assertThat(storage.objects.keySet())
                .containsExactlyInAnyOrder("orders-mysql/b-newest.sql.gz", "orders-mysql/b-second.sql.gz");
        assertThat(historyRepo.findByTarget("orders-mysql", 10))
                .extracting(ExecutionRecord::status)
                .containsOnly(ExecutionStatus.SUCCEEDED);
    }

    private void saveStoredBackup(String id, Instant createdAt) {
        byte[] bytes = id.getBytes(StandardCharsets.UTF_8);
        String key = "orders-mysql/" + id + ".sql.gz";
        StorageLocation loc = storage.store(key, new ByteArrayInputStream(bytes), bytes.length);
        metadataRepo.save(new BackupMetadata(
                id, "orders-mysql", DatabaseType.MYSQL, "orders",
                BackupFormat.SQL_PLAIN, true, bytes.length, bytes.length,
                checksumService.computeSha256(new ByteArrayInputStream(bytes)),
                loc, BackupStatus.VERIFIED, createdAt, createdAt.plusSeconds(1), Map.of()
        ));
    }

    private static final class MapStorageProvider implements StorageProvider {
        private final Map<String, byte[]> objects = new ConcurrentHashMap<>();

        @Override
        public StorageType supportedType() {
            return StorageType.LOCAL;
        }

        @Override
        public StorageLocation store(String objectKey, InputStream dataStream, long contentLengthHint) {
            try {
                objects.put(objectKey, dataStream.readAllBytes());
                return new StorageLocation(StorageType.LOCAL, "mem", objectKey);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        }

        @Override
        public InputStream load(StorageLocation location) {
            return new ByteArrayInputStream(objects.get(location.objectKey()));
        }

        @Override
        public void delete(StorageLocation location) {
            objects.remove(location.objectKey());
        }

        @Override
        public boolean exists(StorageLocation location) {
            return objects.containsKey(location.objectKey());
        }

        @Override
        public void storeManifest(StorageLocation backupLocation, BackupMetadata metadata) {
        }

        @Override
        public Optional<BackupMetadata> loadManifest(StorageLocation backupLocation) {
            return Optional.empty();
        }
    }
}
