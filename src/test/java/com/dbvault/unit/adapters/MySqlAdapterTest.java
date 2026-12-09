package com.dbvault.unit.adapters;

import com.dbvault.adapters.database.ToolLocator;
import com.dbvault.adapters.database.mysql.MySqlAdapter;
import com.dbvault.core.domain.BackupFormat;
import com.dbvault.core.domain.DatabaseTarget;
import com.dbvault.core.domain.DatabaseType;
import com.dbvault.core.domain.RestoreOptions;
import com.dbvault.core.domain.ToolCheckResult;
import com.dbvault.core.exception.DatabaseAdapterException;
import com.dbvault.core.spi.ProcessResult;
import com.dbvault.core.spi.ProcessRunner;
import com.dbvault.core.spi.ProcessSpec;
import com.dbvault.process.SafeProcessRunner;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MySqlAdapterTest {

    @TempDir
    Path tempDir;

    @Test
    void buildsSecureMysqldumpSpecWithDefaultsExtraFileFirstAndRedactsPassword() throws Exception {
        ProcessRunner mockRunner = mock(ProcessRunner.class);
        when(mockRunner.runStreamOutput(any(), any())).thenAnswer(inv -> {
            ProcessSpec spec = inv.getArgument(0);
            ByteArrayOutputStream out = inv.getArgument(1);
            // Verify ephemeral cnf file exists during execution and contains escaped credentials
            Path cnfFile = spec.ephemeralFilesToCleanup().getFirst();
            assertThat(Files.exists(cnfFile)).isTrue();
            String cnfContent = Files.readString(cnfFile);
            assertThat(cnfContent)
                    .contains("[client]")
                    .contains("user=\"backup_user\"")
                    .contains("password=\"p@ss\\\"word\\\\1\"");

            out.write("-- MySQL dump test\n".getBytes(StandardCharsets.UTF_8));
            return new ProcessResult(0, "", "", Duration.ofMillis(15));
        });

        MySqlAdapter adapter = new MySqlAdapter();
        DatabaseTarget target = new DatabaseTarget(
                "orders-mysql",
                DatabaseType.MYSQL,
                "127.0.0.1",
                3306,
                "orders",
                "backup_user",
                "p@ss\"word\\1",
                "/custom/bin/mysqldump",
                null,
                Map.of("sslMode", "REQUIRED", "setGtidPurged", "OFF")
        );

        ByteArrayOutputStream output = new ByteArrayOutputStream();
        adapter.executeBackup(target, BackupFormat.SQL_PLAIN, output, mockRunner);

        ArgumentCaptor<ProcessSpec> specCaptor = ArgumentCaptor.forClass(ProcessSpec.class);
        verify(mockRunner).runStreamOutput(specCaptor.capture(), eq(output));
        ProcessSpec captured = specCaptor.getValue();

        assertThat(captured.command().get(0)).isEqualTo("/custom/bin/mysqldump");
        assertThat(captured.command().get(1)).startsWith("--defaults-extra-file=");
        assertThat(captured.command())
                .contains("--host=127.0.0.1", "--port=3306", "--single-transaction", "--quick",
                        "--routines", "--triggers", "--events", "--add-drop-table", "--no-tablespaces",
                        "--ssl-mode=REQUIRED", "--set-gtid-purged=OFF", "orders")
                .noneMatch(arg -> arg.contains("p@ss"));
        assertThat(captured.sensitiveValues()).contains("p@ss\"word\\1");
        assertThat(output.toString(StandardCharsets.UTF_8)).contains("-- MySQL dump test");

        // Clean up temp file created in mocked test
        for (Path p : captured.ephemeralFilesToCleanup()) {
            Files.deleteIfExists(p);
        }
    }

    @Test
    void rejectsUnsupportedFormatOrWrongEngineType() {
        MySqlAdapter adapter = new MySqlAdapter();
        ProcessRunner runner = new SafeProcessRunner();
        DatabaseTarget mysqlTarget = new DatabaseTarget(
                "orders", DatabaseType.MYSQL, "localhost", 3306, "orders",
                "user", "pass", null, null, Map.of()
        );
        DatabaseTarget pgTarget = new DatabaseTarget(
                "pg", DatabaseType.POSTGRESQL, "localhost", 5432, "app",
                "user", "pass", null, null, Map.of()
        );

        assertThatThrownBy(() -> adapter.executeBackup(
                mysqlTarget, BackupFormat.PG_CUSTOM, new ByteArrayOutputStream(), runner
        )).isInstanceOf(DatabaseAdapterException.class);

        assertThatThrownBy(() -> adapter.executeBackup(
                pgTarget, BackupFormat.SQL_PLAIN, new ByteArrayOutputStream(), runner
        )).isInstanceOf(DatabaseAdapterException.class);
    }

    @Test
    void verifiesLocalMysqldumpToolIfPresentOnSystem() {
        MySqlAdapter adapter = new MySqlAdapter();
        String resolved = ToolLocator.resolveExecutable(null, "mysqldump");
        ToolCheckResult check = adapter.verifyTools(null, new SafeProcessRunner());

        assertThat(check.databaseType()).isEqualTo(DatabaseType.MYSQL);
        if (Files.exists(Path.of(resolved))) {
            assertThat(check.backupToolAvailable()).isTrue();
            assertThat(check.backupToolVersion()).isNotBlank();
        }
    }

    @Test
    void buildsSecureMysqlRestoreSpecWithDefaultsExtraFile() throws Exception {
        ProcessRunner mockRunner = mock(ProcessRunner.class);
        when(mockRunner.runStreamInput(any(), any()))
                .thenReturn(new ProcessResult(0, "", "", Duration.ofMillis(10)));

        MySqlAdapter adapter = new MySqlAdapter();
        DatabaseTarget target = new DatabaseTarget(
                "orders-mysql", DatabaseType.MYSQL, "127.0.0.1", 3306, "orders",
                "restore_user", "RestorePass!1", null, "/usr/bin/mysql", Map.of("sslMode", "REQUIRED")
        );

        ByteArrayInputStream sqlIn = new ByteArrayInputStream("CREATE TABLE t(id INT);".getBytes(StandardCharsets.UTF_8));
        adapter.executeRestore(target, BackupFormat.SQL_PLAIN, sqlIn, new RestoreOptions(true, true, Map.of()), mockRunner);

        ArgumentCaptor<ProcessSpec> captor = ArgumentCaptor.forClass(ProcessSpec.class);
        verify(mockRunner).runStreamInput(captor.capture(), eq(sqlIn));
        ProcessSpec spec = captor.getValue();

        assertThat(spec.command().get(0)).isEqualTo("/usr/bin/mysql");
        assertThat(spec.command().get(1)).startsWith("--defaults-extra-file=");
        assertThat(spec.command()).contains("--host=127.0.0.1", "--port=3306", "--ssl-mode=REQUIRED", "orders")
                .noneMatch(arg -> arg.contains("RestorePass"));
        assertThat(spec.sensitiveValues()).contains("RestorePass!1");

        for (Path p : spec.ephemeralFilesToCleanup()) {
            Files.deleteIfExists(p);
        }
    }
}
