package com.dbvault.unit.adapters;

import com.dbvault.adapters.database.postgres.PostgresAdapter;
import com.dbvault.core.domain.BackupFormat;
import com.dbvault.core.domain.DatabaseTarget;
import com.dbvault.core.domain.DatabaseType;
import com.dbvault.core.domain.RestoreOptions;
import com.dbvault.core.exception.DatabaseAdapterException;
import com.dbvault.core.spi.ProcessResult;
import com.dbvault.core.spi.ProcessRunner;
import com.dbvault.core.spi.ProcessSpec;
import com.dbvault.process.SafeProcessRunner;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PostgresAdapterTest {

    @Test
    void buildsCustomFormatCommandWithPgPasswordEnvAndNoSecretInArgs() {
        ProcessRunner mockRunner = mock(ProcessRunner.class);
        when(mockRunner.runStreamOutput(any(), any())).thenAnswer(inv -> {
            ByteArrayOutputStream out = inv.getArgument(1);
            out.write("PGDMP_STREAM".getBytes(StandardCharsets.UTF_8));
            return new ProcessResult(0, "", "", Duration.ofMillis(20));
        });

        PostgresAdapter adapter = new PostgresAdapter();
        DatabaseTarget target = new DatabaseTarget(
                "analytics-pg",
                DatabaseType.POSTGRESQL,
                "pg.internal",
                5432,
                "analytics",
                "pg_backup",
                "PgSecret!99",
                "/usr/bin/pg_dump",
                null,
                Map.of("sslMode", "require", "noOwner", "true", "schema", "public")
        );

        ByteArrayOutputStream output = new ByteArrayOutputStream();
        adapter.executeBackup(target, BackupFormat.PG_CUSTOM, output, mockRunner);

        ArgumentCaptor<ProcessSpec> captor = ArgumentCaptor.forClass(ProcessSpec.class);
        verify(mockRunner).runStreamOutput(captor.capture(), eq(output));
        ProcessSpec spec = captor.getValue();

        assertThat(spec.command()).containsExactly(
                "/usr/bin/pg_dump",
                "--host=pg.internal",
                "--port=5432",
                "--username=pg_backup",
                "--no-password",
                "--format=custom",
                "--compress=0",
                "--no-owner",
                "--schema=public",
                "--dbname=analytics"
        );
        assertThat(spec.environment())
                .containsEntry("PGPASSWORD", "PgSecret!99")
                .containsEntry("PGSSLMODE", "require");
        assertThat(spec.sensitiveValues()).contains("PgSecret!99");
        assertThat(output.toString(StandardCharsets.UTF_8)).isEqualTo("PGDMP_STREAM");
    }

    @Test
    void supportsPlainSqlFormatWithCleanAndIfExists() {
        ProcessRunner mockRunner = mock(ProcessRunner.class);
        when(mockRunner.runStreamOutput(any(), any()))
                .thenReturn(new ProcessResult(0, "", "", Duration.ofMillis(10)));

        PostgresAdapter adapter = new PostgresAdapter();
        DatabaseTarget target = new DatabaseTarget(
                "analytics-pg",
                DatabaseType.POSTGRESQL,
                "localhost",
                5432,
                "analytics",
                "postgres",
                "pass",
                "pg_dump",
                null,
                Map.of()
        );

        adapter.executeBackup(target, BackupFormat.SQL_PLAIN, new ByteArrayOutputStream(), mockRunner);

        ArgumentCaptor<ProcessSpec> captor = ArgumentCaptor.forClass(ProcessSpec.class);
        verify(mockRunner).runStreamOutput(captor.capture(), any());
        assertThat(captor.getValue().command())
                .contains("--format=plain", "--clean", "--if-exists", "--dbname=analytics");
    }

    @Test
    void rejectsUnsupportedFormatOrWrongEngineType() {
        PostgresAdapter adapter = new PostgresAdapter();
        ProcessRunner runner = new SafeProcessRunner();

        DatabaseTarget pgTarget = new DatabaseTarget(
                "pg", DatabaseType.POSTGRESQL, "localhost", 5432, "app",
                "user", "pass", null, null, Map.of()
        );
        DatabaseTarget mongoTarget = new DatabaseTarget(
                "mongo", DatabaseType.MONGODB, "localhost", 27017, "app",
                "user", "pass", null, null, Map.of()
        );

        assertThatThrownBy(() -> adapter.executeBackup(
                pgTarget, BackupFormat.MONGODB_ARCHIVE, new ByteArrayOutputStream(), runner
        )).isInstanceOf(DatabaseAdapterException.class);

        assertThatThrownBy(() -> adapter.executeBackup(
                mongoTarget, BackupFormat.PG_CUSTOM, new ByteArrayOutputStream(), runner
        )).isInstanceOf(DatabaseAdapterException.class);
    }

    @Test
    void restoresPgCustomWithPgRestoreCleanAndPlainSqlWithPsqlOnErrorStop() {
        ProcessRunner mockRunner = mock(ProcessRunner.class);
        when(mockRunner.runStreamInput(any(), any()))
                .thenReturn(new ProcessResult(0, "", "", Duration.ofMillis(10)));

        PostgresAdapter adapter = new PostgresAdapter();
        DatabaseTarget target = new DatabaseTarget(
                "analytics-pg", DatabaseType.POSTGRESQL, "pg.internal", 5432, "analytics",
                "postgres", "PgPass99", null, "/usr/bin/pg_restore",
                Map.of("psqlPath", "/usr/bin/psql", "noOwner", "true")
        );

        ByteArrayInputStream dumpIn = new ByteArrayInputStream(new byte[]{1, 2, 3});
        adapter.executeRestore(target, BackupFormat.PG_CUSTOM, dumpIn, new RestoreOptions(true, true, Map.of()), mockRunner);

        ArgumentCaptor<ProcessSpec> customCaptor = ArgumentCaptor.forClass(ProcessSpec.class);
        verify(mockRunner).runStreamInput(customCaptor.capture(), eq(dumpIn));
        assertThat(customCaptor.getValue().command()).containsExactly(
                "/usr/bin/pg_restore", "--host=pg.internal", "--port=5432", "--username=postgres",
                "--no-password", "--clean", "--if-exists", "--no-owner", "--dbname=analytics"
        );
        assertThat(customCaptor.getValue().environment()).containsEntry("PGPASSWORD", "PgPass99");

        ByteArrayInputStream sqlIn = new ByteArrayInputStream("SELECT 1;".getBytes(StandardCharsets.UTF_8));
        adapter.executeRestore(target, BackupFormat.SQL_PLAIN, sqlIn, RestoreOptions.safeDefaults(), mockRunner);
        ArgumentCaptor<ProcessSpec> sqlCaptor = ArgumentCaptor.forClass(ProcessSpec.class);
        verify(mockRunner).runStreamInput(sqlCaptor.capture(), eq(sqlIn));
        assertThat(sqlCaptor.getValue().command()).containsExactly(
                "/usr/bin/psql", "--host=pg.internal", "--port=5432", "--username=postgres",
                "--no-password", "-v", "ON_ERROR_STOP=1", "--dbname=analytics"
        );
    }
}
