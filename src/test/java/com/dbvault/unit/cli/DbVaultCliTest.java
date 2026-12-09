package com.dbvault.unit.cli;

import com.dbvault.DbVaultApplication;
import com.dbvault.core.domain.BackupFormat;
import com.dbvault.core.domain.BackupMetadata;
import com.dbvault.core.domain.BackupStatus;
import com.dbvault.core.domain.DatabaseType;
import com.dbvault.core.domain.StorageLocation;
import com.dbvault.core.domain.StorageType;
import com.dbvault.persistence.H2DataSourceFactory;
import com.dbvault.persistence.H2MetadataRepository;
import com.dbvault.persistence.SchemaMigrator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.sql.DataSource;
import java.io.PrintWriter;
import java.io.StringWriter;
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
        assertThat(outBuf.toString()).contains("Configuration valid (3 database target(s), 1 schedule(s)");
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
        Instant now = Instant.parse("2026-12-09T14:00:00Z");
        repo.save(new BackupMetadata(
                "backup-cli-1", "orders-mysql", DatabaseType.MYSQL, "orders",
                BackupFormat.SQL_PLAIN, true, 1024, 256,
                "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                new StorageLocation(StorageType.LOCAL, tempDir.resolve("backups").toString(), "orders-mysql/b1.sql.gz"),
                BackupStatus.VERIFIED, now, now.plusSeconds(3), Map.of("host", "localhost")
        ));

        StringWriter outList = new StringWriter();
        StringWriter errList = new StringWriter();
        int listExit = DbVaultApplication.execute(
                new String[]{"-c", configFile.toString(), "list", "-t", "orders-mysql"},
                new PrintWriter(outList, true),
                new PrintWriter(errList, true)
        );
        assertThat(listExit).isEqualTo(DbVaultApplication.EXIT_OK);
        assertThat(outList.toString()).contains("backup-cli-1", "orders-mysql", "VERIFIED");

        StringWriter outJson = new StringWriter();
        int inspectJsonExit = DbVaultApplication.execute(
                new String[]{"-c", configFile.toString(), "inspect", "backup-cli-1", "--json"},
                new PrintWriter(outJson, true),
                new PrintWriter(new StringWriter(), true)
        );
        assertThat(inspectJsonExit).isEqualTo(DbVaultApplication.EXIT_OK);
        assertThat(outJson.toString()).contains("\"backupId\" : \"backup-cli-1\"", "\"sha256Checksum\"");

        StringWriter errVerify = new StringWriter();
        int missingVerifyExit = DbVaultApplication.execute(
                new String[]{"-c", configFile.toString(), "verify", "non-existent-id"},
                new PrintWriter(new StringWriter(), true),
                new PrintWriter(errVerify, true)
        );
        assertThat(missingVerifyExit).isEqualTo(DbVaultApplication.EXIT_ERROR);
        assertThat(errVerify.toString()).contains("Backup metadata not found");
    }
}
