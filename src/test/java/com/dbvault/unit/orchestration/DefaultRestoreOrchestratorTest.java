package com.dbvault.unit.orchestration;

import com.dbvault.adapters.database.DatabaseAdapterRegistry;
import com.dbvault.adapters.storage.local.LocalStorageProvider;
import com.dbvault.core.domain.BackupFormat;
import com.dbvault.core.domain.BackupMetadata;
import com.dbvault.core.domain.BackupStatus;
import com.dbvault.core.domain.DatabaseCapabilities;
import com.dbvault.core.domain.DatabaseTarget;
import com.dbvault.core.domain.DatabaseType;
import com.dbvault.core.domain.ExecutionRecord;
import com.dbvault.core.domain.ExecutionStatus;
import com.dbvault.core.domain.ExecutionType;
import com.dbvault.core.domain.RestoreOptions;
import com.dbvault.core.domain.RestoreRequest;
import com.dbvault.core.domain.RestoreResult;
import com.dbvault.core.domain.StorageLocation;
import com.dbvault.core.domain.StorageType;
import com.dbvault.core.domain.ToolCheckResult;
import com.dbvault.core.exception.IntegrityVerificationException;
import com.dbvault.core.exception.RestoreSafetyException;
import com.dbvault.core.orchestration.DefaultRestoreOrchestrator;
import com.dbvault.core.orchestration.VerificationService;
import com.dbvault.core.spi.DatabaseAdapter;
import com.dbvault.core.spi.ProcessRunner;
import com.dbvault.persistence.H2DataSourceFactory;
import com.dbvault.persistence.H2ExecutionHistoryRepository;
import com.dbvault.persistence.H2MetadataRepository;
import com.dbvault.persistence.SchemaMigrator;
import com.dbvault.process.SafeProcessRunner;
import com.dbvault.processing.GzipCompressionService;
import com.dbvault.processing.Sha256ChecksumService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.sql.DataSource;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DefaultRestoreOrchestratorTest {

    @TempDir
    Path tempDir;

    private H2MetadataRepository metadataRepo;
    private H2ExecutionHistoryRepository historyRepo;
    private LocalStorageProvider storageProvider;
    private GzipCompressionService compressionService;
    private Sha256ChecksumService checksumService;
    private VerificationService verificationService;

    @BeforeEach
    void setUp() {
        DataSource ds = H2DataSourceFactory.createInMemoryDataSource("restore-" + UUID.randomUUID());
        new SchemaMigrator(ds).migrate();
        metadataRepo = new H2MetadataRepository(ds);
        historyRepo = new H2ExecutionHistoryRepository(ds);
        storageProvider = new LocalStorageProvider(tempDir.resolve("backups"));
        compressionService = new GzipCompressionService();
        checksumService = new Sha256ChecksumService();
        verificationService = new VerificationService(
                metadataRepo, historyRepo, Map.of(StorageType.LOCAL, storageProvider), checksumService
        );
    }

    @Test
    void blocksRestoreWithoutExplicitForceConfirmation() {
        AtomicBoolean adapterCalled = new AtomicBoolean(false);
        DefaultRestoreOrchestrator orchestrator = buildOrchestrator((t, f, in, opts, r) -> adapterCalled.set(true));

        DatabaseTarget target = mysqlTarget();
        assertThatThrownBy(() -> orchestrator.executeRestore(
                new RestoreRequest("b-1", target, true, RestoreOptions.safeDefaults())
        )).isInstanceOf(RestoreSafetyException.class)
                .hasMessageContaining("--force");

        assertThat(adapterCalled.get()).isFalse();
    }

    @Test
    void blocksRestoreWhenBackupChecksumVerificationFails() throws Exception {
        byte[] compressed = gzip("CREATE TABLE ok(id INT);".getBytes(StandardCharsets.UTF_8));
        String sha = checksumService.computeSha256(new ByteArrayInputStream(compressed));
        StorageLocation loc = storageProvider.store("orders-mysql/b-corrupt.sql.gz", new ByteArrayInputStream(compressed), compressed.length);

        metadataRepo.save(new BackupMetadata(
                "b-corrupt", "orders-mysql", DatabaseType.MYSQL, "orders",
                BackupFormat.SQL_PLAIN, true, 100, compressed.length, sha, loc,
                BackupStatus.VERIFIED, Instant.now(), Instant.now(), Map.of()
        ));

        // Corrupt file on disk
        Files.writeString(tempDir.resolve("backups/orders-mysql/b-corrupt.sql.gz"), "TAMPERED_BYTES");

        AtomicBoolean adapterCalled = new AtomicBoolean(false);
        DefaultRestoreOrchestrator orchestrator = buildOrchestrator((t, f, in, opts, r) -> adapterCalled.set(true));

        assertThatThrownBy(() -> orchestrator.executeRestore(
                new RestoreRequest("b-corrupt", mysqlTarget(), true, new RestoreOptions(true, true, Map.of()))
        )).isInstanceOf(IntegrityVerificationException.class);

        assertThat(adapterCalled.get()).isFalse();
        assertThat(metadataRepo.findById("b-corrupt")).get()
                .extracting(BackupMetadata::status).isEqualTo(BackupStatus.CORRUPTED);
    }

    @Test
    void verifiesDecompressesAndStreamsBackupToDatabaseAdapter() throws Exception {
        byte[] rawSql = "-- Restore payload\nINSERT INTO orders VALUES (1);\n".getBytes(StandardCharsets.UTF_8);
        byte[] compressed = gzip(rawSql);
        String sha = checksumService.computeSha256(new ByteArrayInputStream(compressed));
        StorageLocation loc = storageProvider.store("orders-mysql/b-ok.sql.gz", new ByteArrayInputStream(compressed), compressed.length);

        metadataRepo.save(new BackupMetadata(
                "b-ok", "orders-mysql", DatabaseType.MYSQL, "orders",
                BackupFormat.SQL_PLAIN, true, rawSql.length, compressed.length, sha, loc,
                BackupStatus.COMPLETED, Instant.now(), Instant.now(), Map.of()
        ));

        AtomicReference<byte[]> receivedBytes = new AtomicReference<>();
        DefaultRestoreOrchestrator orchestrator = buildOrchestrator((t, f, in, opts, r) -> {
            try {
                receivedBytes.set(in.readAllBytes());
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });

        RestoreResult result = orchestrator.executeRestore(
                new RestoreRequest("b-ok", mysqlTarget(), true, new RestoreOptions(true, true, Map.of()))
        );

        assertThat(result.integrityVerified()).isTrue();
        assertThat(receivedBytes.get()).isEqualTo(rawSql);
        assertThat(historyRepo.findByTarget("orders-mysql", 10))
                .filteredOn(rec -> rec.executionType() == ExecutionType.RESTORE)
                .extracting(ExecutionRecord::status)
                .containsExactly(ExecutionStatus.SUCCEEDED);
    }

    private DefaultRestoreOrchestrator buildOrchestrator(RestoreBehavior behavior) {
        DatabaseAdapter stub = new DatabaseAdapter() {
            @Override
            public DatabaseType supportedType() {
                return DatabaseType.MYSQL;
            }

            @Override
            public DatabaseCapabilities capabilities() {
                return new DatabaseCapabilities(
                        DatabaseType.MYSQL, Set.of(BackupFormat.SQL_PLAIN), BackupFormat.SQL_PLAIN,
                        true, false, true, "mysqldump", "mysql"
                );
            }

            @Override
            public ToolCheckResult verifyTools(DatabaseTarget target, ProcessRunner processRunner) {
                return null;
            }

            @Override
            public void executeBackup(DatabaseTarget target, BackupFormat format, OutputStream dumpOutput, ProcessRunner processRunner) {
                throw new UnsupportedOperationException();
            }

            @Override
            public void executeRestore(DatabaseTarget target, BackupFormat format, InputStream dumpInput, RestoreOptions options, ProcessRunner processRunner) {
                behavior.restore(target, format, dumpInput, options, processRunner);
            }
        };

        return new DefaultRestoreOrchestrator(
                new DatabaseAdapterRegistry(List.of(stub)),
                Map.of(StorageType.LOCAL, storageProvider),
                compressionService,
                verificationService,
                metadataRepo,
                historyRepo,
                new SafeProcessRunner()
        );
    }

    private static DatabaseTarget mysqlTarget() {
        return new DatabaseTarget(
                "orders-mysql", DatabaseType.MYSQL, "localhost", 3306, "orders",
                "user", "pass", null, null, Map.of()
        );
    }

    private byte[] gzip(byte[] raw) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (OutputStream gz = compressionService.wrapForCompression(out)) {
            gz.write(raw);
        }
        return out.toByteArray();
    }

    @FunctionalInterface
    private interface RestoreBehavior {
        void restore(DatabaseTarget target, BackupFormat format, InputStream in, RestoreOptions options, ProcessRunner runner);
    }
}
