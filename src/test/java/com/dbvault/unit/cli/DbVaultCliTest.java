package com.dbvault.unit.cli;

import com.dbvault.DbVaultApplication;
import com.dbvault.adapters.storage.local.LocalStorageProvider;
import com.dbvault.core.domain.BackupFormat;
import com.dbvault.core.domain.BackupMetadata;
import com.dbvault.core.domain.BackupStatus;
import com.dbvault.core.domain.DatabaseType;
import com.dbvault.core.domain.StorageLocation;
import com.dbvault.persistence.H2DataSourceFactory;
import com.dbvault.persistence.H2MetadataRepository;
import com.dbvault.persistence.SchemaMigrator;
import com.dbvault.processing.Sha256ChecksumService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.sql.DataSource;
import java.io.ByteArrayInputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class DbVaultCliTest {

    @TempDir
    Path tempDir;

    @Test
    void helpPrintsUsageAndRegisteredSubcommands() {
        StringWriter outBuf = new StringWriter();
        StringWriter errBuf = new StringWriter();

        int exitCode = DbVaultApplication.execute(
                new String[]{"--help"},
                new PrintWriter(outBuf, true),
                new PrintWriter(errBuf, true)
        );

        assertThat(exitCode).isEqualTo(DbVaultApplication.EXIT_OK);
        assertThat(outBuf.toString())
                .contains("backup", "restore", "list", "inspect", "verify", "schedule", "config");
    }

    @Test
    void configValidateSucceedsOnExampleYaml() {
        StringWriter outBuf = new StringWriter();
        StringWriter errBuf = new StringWriter();

        int exitCode = DbVaultApplication.execute(
                new String[]{"-c", "config/dbvault.example.yaml", "config", "validate"},
                new PrintWriter(outBuf, true),
                new PrintWriter(errBuf, true)
        );

        assertThat(exitCode).isEqualTo(DbVaultApplication.EXIT_OK);
        assertThat(outBuf.toString()).contains("Configuration valid (", "database target(s)", "default storage=LOCAL");
        assertThat(errBuf.toString()).isEmpty();
    }

    @Test
    void configValidateReturnsConfigErrorWhenFileMissing() {
        StringWriter outBuf = new StringWriter();
        StringWriter errBuf = new StringWriter();

        int exitCode = DbVaultApplication.execute(
                new String[]{"-c", "does-not-exist.yaml", "config", "validate"},
                new PrintWriter(outBuf, true),
                new PrintWriter(errBuf, true)
        );

        assertThat(exitCode).isEqualTo(DbVaultApplication.EXIT_USAGE_OR_CONFIG);
        assertThat(errBuf.toString()).contains("Configuration error:");
    }

    @Test
    void listAndInspectQueryH2MetadataAndExportJson() throws Exception {
        Path h2Path = tempDir.resolve("db/dbvault");
        Path configFile = tempDir.resolve("dbvault.yaml");
        Files.writeString(configFile, """
                metadata:
                  h2Path: "%s"
                storage:
                  defaultProvider: LOCAL
                  local:
                    baseDir: "%s"
                """.formatted(
                h2Path.toString().replace("\\", "/"),
                tempDir.resolve("backups").toString().replace("\\", "/")
        ));

        DataSource ds = H2DataSourceFactory.createFileDataSource(h2Path.toString());
        new SchemaMigrator(ds).migrate();
        H2MetadataRepository repo = new H2MetadataRepository(ds);
        Path backupsDir = tempDir.resolve("backups");
        LocalStorageProvider localProvider = new LocalStorageProvider(backupsDir);
        byte[] artifactBytes = "REAL_STORED_BACKUP_BYTES".getBytes(StandardCharsets.UTF_8);
        String sha = new Sha256ChecksumService().computeSha256(new ByteArrayInputStream(artifactBytes));
        StorageLocation loc = localProvider.store("orders-mysql/b1.sql.gz", new ByteArrayInputStream(artifactBytes), artifactBytes.length);

        Instant now = Instant.parse("2026-12-09T14:00:00Z");
        repo.save(new BackupMetadata(
                "backup-cli-1", "orders-mysql", DatabaseType.MYSQL, "orders",
                BackupFormat.SQL_PLAIN, true, artifactBytes.length, artifactBytes.length,
                sha, loc, BackupStatus.COMPLETED, now, now.plusSeconds(3), Map.of("host", "localhost")
        ));

        StringWriter outList = new StringWriter();
        StringWriter errList = new StringWriter();
        int listExit = DbVaultApplication.execute(
                new String[]{"-c", configFile.toString(), "list", "-t", "orders-mysql"},
                new PrintWriter(outList, true),
                new PrintWriter(errList, true)
        );
        assertThat(listExit).isEqualTo(DbVaultApplication.EXIT_OK);
        assertThat(outList.toString()).contains("backup-cli-1", "orders-mysql", "COMPLETED");

        StringWriter outJson = new StringWriter();
        int inspectJsonExit = DbVaultApplication.execute(
                new String[]{"-c", configFile.toString(), "inspect", "backup-cli-1", "--json"},
                new PrintWriter(outJson, true),
                new PrintWriter(new StringWriter(), true)
        );
        assertThat(inspectJsonExit).isEqualTo(DbVaultApplication.EXIT_OK);
        assertThat(outJson.toString()).contains("\"backupId\" : \"backup-cli-1\"", "\"sha256Checksum\"");

        StringWriter outVerify = new StringWriter();
        int verifyExit = DbVaultApplication.execute(
                new String[]{"-c", configFile.toString(), "verify", "backup-cli-1"},
                new PrintWriter(outVerify, true),
                new PrintWriter(new StringWriter(), true)
        );
        assertThat(verifyExit).isEqualTo(DbVaultApplication.EXIT_OK);
        assertThat(outVerify.toString()).contains("VERIFIED backup-cli-1");

        // Tamper with stored file and verify CLI detects corruption
        Files.writeString(backupsDir.resolve("orders-mysql/b1.sql.gz"), "TAMPERED");
        StringWriter errTamper = new StringWriter();
        int tamperExit = DbVaultApplication.execute(
                new String[]{"-c", configFile.toString(), "verify", "backup-cli-1"},
                new PrintWriter(new StringWriter(), true),
                new PrintWriter(errTamper, true)
        );
        assertThat(tamperExit).isEqualTo(DbVaultApplication.EXIT_ERROR);
        assertThat(errTamper.toString()).contains("VERIFICATION FAILED");
        assertThat(repo.findById("backup-cli-1")).get()
                .extracting(BackupMetadata::status).isEqualTo(BackupStatus.CORRUPTED);

        StringWriter errUnknownTarget = new StringWriter();
        int backupUnknownExit = DbVaultApplication.execute(
                new String[]{"-c", configFile.toString(), "backup", "-t", "unknown-db"},
                new PrintWriter(new StringWriter(), true),
                new PrintWriter(errUnknownTarget, true)
        );
        assertThat(backupUnknownExit).isEqualTo(DbVaultApplication.EXIT_USAGE_OR_CONFIG);
        assertThat(errUnknownTarget.toString()).contains("Unknown database target");

        StringWriter errVerify = new StringWriter();
        int missingVerifyExit = DbVaultApplication.execute(
                new String[]{"-c", configFile.toString(), "verify", "non-existent-id"},
                new PrintWriter(new StringWriter(), true),
                new PrintWriter(errVerify, true)
        );
        assertThat(missingVerifyExit).isEqualTo(DbVaultApplication.EXIT_ERROR);
        assertThat(errVerify.toString()).contains("Backup metadata not found");
    }

    @Test
    void restoreRequiresForceAndScheduleSyncListPersistsToH2() throws Exception {
        Path h2Path = tempDir.resolve("sched-db/dbvault");
        Path configFile = tempDir.resolve("dbvault-sched.yaml");
        Files.writeString(configFile, """
                metadata:
                  h2Path: "%s"
                storage:
                  defaultProvider: LOCAL
                  local:
                    baseDir: "%s"
                databases:
                  orders-mysql:
                    type: MYSQL
                    host: "localhost"
                    port: 3306
                    database: "orders"
                    username: "backup"
                    password: "secret"
                schedules:
                  nightly-orders:
                    target: "orders-mysql"
                    cron: "0 0 2 * * ?"
                    enabled: true
                """.formatted(
                h2Path.toString().replace("\\", "/"),
                tempDir.resolve("backups").toString().replace("\\", "/")
        ));

        StringWriter errRestore = new StringWriter();
        int restoreExit = DbVaultApplication.execute(
                new String[]{"-c", configFile.toString(), "restore", "-b", "any-id", "-t", "orders-mysql"},
                new PrintWriter(new StringWriter(), true),
                new PrintWriter(errRestore, true)
        );
        assertThat(restoreExit).isEqualTo(DbVaultApplication.EXIT_ERROR);
        assertThat(errRestore.toString()).contains("--force");

        StringWriter outSync = new StringWriter();
        int syncExit = DbVaultApplication.execute(
                new String[]{"-c", configFile.toString(), "schedule", "sync"},
                new PrintWriter(outSync, true),
                new PrintWriter(new StringWriter(), true)
        );
        assertThat(syncExit).isEqualTo(DbVaultApplication.EXIT_OK);
        assertThat(outSync.toString()).contains("Synchronized 1 schedule(s)");

        StringWriter outList = new StringWriter();
        int listExit = DbVaultApplication.execute(
                new String[]{"-c", configFile.toString(), "schedule", "list"},
                new PrintWriter(outList, true),
                new PrintWriter(new StringWriter(), true)
        );
        assertThat(listExit).isEqualTo(DbVaultApplication.EXIT_OK);
        assertThat(outList.toString()).contains("nightly-orders", "orders-mysql", "NORMAL");
    }
}
