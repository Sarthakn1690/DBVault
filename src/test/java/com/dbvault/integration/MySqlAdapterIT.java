package com.dbvault.integration;

import com.dbvault.adapters.database.ToolLocator;
import com.dbvault.adapters.database.mysql.MySqlAdapter;
import com.dbvault.core.domain.BackupFormat;
import com.dbvault.core.domain.DatabaseTarget;
import com.dbvault.core.domain.DatabaseType;
import com.dbvault.process.SafeProcessRunner;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.MySQLContainer;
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
 * Real containerized MySQL backup integration test using Testcontainers.
 * Automatically skipped when Docker is unavailable or {@code mysqldump} is not installed locally.
 */
@Testcontainers(disabledWithoutDocker = true)
class MySqlAdapterIT {

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0")
            .withDatabaseName("orders")
            .withUsername("backup_user")
            .withPassword("BackupPass123!");

    @Test
    void executesRealMysqldumpAgainstContainerizedMySqlDatabase() throws Exception {
        String mysqldumpPath = ToolLocator.resolveExecutable(null, "mysqldump");
        Assumptions.assumeTrue(
                Files.isRegularFile(Path.of(mysqldumpPath)),
                "Local mysqldump client binary not installed on host PATH"
        );

        try (Connection conn = DriverManager.getConnection(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
             Statement stmt = conn.createStatement()) {
            stmt.execute("CREATE TABLE customer_orders (id INT PRIMARY KEY, sku VARCHAR(64) NOT NULL, qty INT NOT NULL)");
            stmt.execute("INSERT INTO customer_orders VALUES (1, 'SKU-ALPHA', 5), (2, 'SKU-BETA', 12)");
        }

        DatabaseTarget target = new DatabaseTarget(
                "it-mysql",
                DatabaseType.MYSQL,
                MYSQL.getHost(),
                MYSQL.getMappedPort(3306),
                MYSQL.getDatabaseName(),
                MYSQL.getUsername(),
                MYSQL.getPassword(),
                mysqldumpPath,
                null,
                Map.of()
        );

        ByteArrayOutputStream dumpOut = new ByteArrayOutputStream();
        new MySqlAdapter().executeBackup(target, BackupFormat.SQL_PLAIN, dumpOut, new SafeProcessRunner());

        String sql = dumpOut.toString(StandardCharsets.UTF_8);
        assertThat(sql)
                .contains("CREATE TABLE `customer_orders`")
                .contains("INSERT INTO `customer_orders` VALUES (1,'SKU-ALPHA',5),(2,'SKU-BETA',12)");
    }
}
