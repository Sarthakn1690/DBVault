package com.dbvault.unit.persistence;

import com.dbvault.core.domain.BackupFormat;
import com.dbvault.core.domain.BackupMetadata;
import com.dbvault.core.domain.BackupStatus;
import com.dbvault.core.domain.DatabaseType;
import com.dbvault.core.domain.ExecutionRecord;
import com.dbvault.core.domain.ExecutionStatus;
import com.dbvault.core.domain.ExecutionType;
import com.dbvault.core.domain.StorageLocation;
import com.dbvault.core.domain.StorageType;
import com.dbvault.persistence.BackupManifestJsonSerializer;
import com.dbvault.persistence.H2DataSourceFactory;
import com.dbvault.persistence.H2ExecutionHistoryRepository;
import com.dbvault.persistence.H2MetadataRepository;
import com.dbvault.persistence.SchemaMigrator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.sql.DataSource;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class H2PersistenceTest {

    @TempDir
    Path tempDir;

    @Test
    void schemaMigrationIsIdempotentAndPersistsMetadataAndExecutionHistory() {
        DataSource ds = H2DataSourceFactory.createFileDataSource(tempDir.resolve("dbvault-test").toString());
        SchemaMigrator migrator = new SchemaMigrator(ds);

        assertThat(migrator.migrate()).isEqualTo(2);
        assertThat(migrator.migrate()).isEqualTo(0);

        H2MetadataRepository metadataRepo = new H2MetadataRepository(ds);
        H2ExecutionHistoryRepository historyRepo = new H2ExecutionHistoryRepository(ds);

        Instant t1 = Instant.parse("2026-12-09T10:00:00Z");
        Instant t2 = Instant.parse("2026-12-09T11:00:00Z");

        BackupMetadata first = sampleBackup("b-1", "orders-mysql", t1);
        BackupMetadata second = sampleBackup("b-2", "orders-mysql", t2);
        metadataRepo.save(first);
        metadataRepo.save(second);
        metadataRepo.updateStatus("b-1", BackupStatus.CORRUPTED);

        assertThat(metadataRepo.findById("b-1"))
                .isPresent()
                .get()
                .extracting(BackupMetadata::status)
                .isEqualTo(BackupStatus.CORRUPTED);

        assertThat(metadataRepo.findByTarget("orders-mysql"))
                .extracting(BackupMetadata::backupId)
                .containsExactly("b-2", "b-1");

        String execId = UUID.randomUUID().toString();
        historyRepo.save(new ExecutionRecord(
                execId, ExecutionType.BACKUP, "orders-mysql", "b-2",
                ExecutionStatus.RUNNING, t2, null, "Running", null
        ));
        historyRepo.save(new ExecutionRecord(
                execId, ExecutionType.BACKUP, "orders-mysql", "b-2",
                ExecutionStatus.SUCCEEDED, t2, t2.plusSeconds(4), "Done", null
        ));

        assertThat(historyRepo.findByTarget("orders-mysql", 10))
                .singleElement()
                .satisfies(rec -> {
                    assertThat(rec.status()).isEqualTo(ExecutionStatus.SUCCEEDED);
                    assertThat(rec.message()).isEqualTo("Done");
                });
    }

    @Test
    void serializesAndDeserializesPortableJsonManifest() {
        BackupManifestJsonSerializer serializer = new BackupManifestJsonSerializer();
        BackupMetadata original = sampleBackup("b-json", "analytics-pg", Instant.parse("2026-12-09T12:00:00Z"));

        String json = serializer.toJson(original);
        BackupMetadata restored = serializer.fromJson(json);

        assertThat(restored).isEqualTo(original);
    }

    private static BackupMetadata sampleBackup(String id, String target, Instant createdAt) {
        return new BackupMetadata(
                id,
                target,
                DatabaseType.MYSQL,
                "orders",
                BackupFormat.SQL_PLAIN,
                true,
                2048,
                512,
                "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
                new StorageLocation(StorageType.LOCAL, "/tmp/backups", target + "/" + id + ".sql.gz"),
                BackupStatus.VERIFIED,
                createdAt,
                createdAt.plusSeconds(2),
                Map.of("host", "localhost", "port", "3306")
        );
    }
}
