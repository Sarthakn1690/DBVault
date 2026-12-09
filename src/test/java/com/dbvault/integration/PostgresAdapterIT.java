package com.dbvault.integration;

import com.dbvault.adapters.database.ToolLocator;
import com.dbvault.adapters.database.postgres.PostgresAdapter;
import com.dbvault.core.domain.BackupFormat;
import com.dbvault.core.domain.DatabaseTarget;
import com.dbvault.core.domain.DatabaseType;
import com.dbvault.process.SafeProcessRunner;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Real containerized PostgreSQL backup integration test using Testcontainers.
 * Automatically skipped when Docker is unavailable or {@code pg_dump} is not installed locally.
 */
@Testcontainers(disabledWithoutDocker = true)
class PostgresAdapterIT {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("analytics")
            .withUsername("postgres")
            .withPassword("PgBackup123!");

    @Test
    void executesRealPgDumpAgainstContainerizedPostgresDatabase() throws Exception {
        String pgDumpPath = ToolLocator.resolveExecutable(null, "pg_dump");
        Assumptions.assumeTrue(
                Files.isRegularFile(Path.of(pgDumpPath)),
                "Local pg_dump client binary not installed on host PATH"
        );

        try (Connection conn = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             Statement stmt = conn.createStatement()) {
            stmt.execute("CREATE TABLE metrics (id INT PRIMARY KEY, metric_name VARCHAR(64) NOT NULL)");
            stmt.execute("INSERT INTO metrics VALUES (1, 'backup_duration_ms')");
        }

        DatabaseTarget target = new DatabaseTarget(
                "it-postgres",
                DatabaseType.POSTGRESQL,
                POSTGRES.getHost(),
                POSTGRES.getMappedPort(5432),
                POSTGRES.getDatabaseName(),
                POSTGRES.getUsername(),
                POSTGRES.getPassword(),
                pgDumpPath,
                null,
                Map.of()
        );

        ByteArrayOutputStream dumpOut = new ByteArrayOutputStream();
        new PostgresAdapter().executeBackup(target, BackupFormat.SQL_PLAIN, dumpOut, new SafeProcessRunner());

        String sql = dumpOut.toString(StandardCharsets.UTF_8);
        assertThat(sql)
                .contains("CREATE TABLE public.metrics")
                .contains("backup_duration_ms");
    }
}
