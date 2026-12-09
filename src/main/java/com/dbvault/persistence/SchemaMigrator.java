package com.dbvault.persistence;

import com.dbvault.core.exception.MetadataPersistenceException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.sql.DataSource;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * Lightweight versioned SQL migration runner for embedded H2 schemas.
 * Tracks applied migrations in {@code schema_migrations} so upgrades are idempotent.
 */
public final class SchemaMigrator {

    private static final Logger log = LoggerFactory.getLogger(SchemaMigrator.class);

    private static final List<Migration> DEFAULT_MIGRATIONS = List.of(
            new Migration(1, "init", "db/migration/V1__init.sql"),
            new Migration(2, "quartz_tables", "db/migration/V2__quartz_tables.sql")
    );

    private final DataSource dataSource;
    private final List<Migration> migrations;

    public SchemaMigrator(DataSource dataSource) {
        this(dataSource, DEFAULT_MIGRATIONS);
    }

    public SchemaMigrator(DataSource dataSource, List<Migration> migrations) {
        this.dataSource = Objects.requireNonNull(dataSource, "dataSource must not be null");
        this.migrations = List.copyOf(Objects.requireNonNull(migrations, "migrations must not be null"));
    }

    public int migrate() {
        try (Connection conn = dataSource.getConnection()) {
            conn.setAutoCommit(false);
            try {
                ensureMigrationTable(conn);
                int appliedCount = 0;
                for (Migration migration : migrations) {
                    if (!isApplied(conn, migration.version())) {
                        applyMigration(conn, migration);
                        appliedCount++;
                    }
                }
                conn.commit();
                return appliedCount;
            } catch (Exception ex) {
                conn.rollback();
                throw ex;
            } finally {
                conn.setAutoCommit(true);
            }
        } catch (SQLException | IOException ex) {
            throw new MetadataPersistenceException("H2 schema migration failed: " + ex.getMessage(), ex);
        }
    }

    private static void ensureMigrationTable(Connection conn) throws SQLException {
        try (Statement stmt = conn.createStatement()) {
            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS schema_migrations (
                        version INT PRIMARY KEY,
                        description VARCHAR(255) NOT NULL,
                        applied_at TIMESTAMP WITH TIME ZONE NOT NULL
                    )
                    """);
        }
    }

    private static boolean isApplied(Connection conn, int version) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("SELECT 1 FROM schema_migrations WHERE version = ?")) {
            ps.setInt(1, version);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    private static void applyMigration(Connection conn, Migration migration) throws SQLException, IOException {
        String sql = loadResource(migration.resourcePath());
        log.info("Applying H2 migration V{}__{}", migration.version(), migration.description());
        for (String statement : splitSqlStatements(sql)) {
            if (!statement.isBlank()) {
                try (Statement stmt = conn.createStatement()) {
                    stmt.execute(statement);
                }
            }
        }
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO schema_migrations (version, description, applied_at) VALUES (?, ?, ?)")) {
            ps.setInt(1, migration.version());
            ps.setString(2, migration.description());
            ps.setObject(3, java.time.OffsetDateTime.ofInstant(Instant.now(), java.time.ZoneOffset.UTC));
            ps.executeUpdate();
        }
    }

    private static String loadResource(String resourcePath) throws IOException {
        try (InputStream in = SchemaMigrator.class.getClassLoader().getResourceAsStream(resourcePath)) {
            if (in == null) {
                throw new MetadataPersistenceException("Migration resource not found on classpath: " + resourcePath);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static List<String> splitSqlStatements(String sql) {
        return List.of(sql.split(";\\s*(?:\\r?\\n|$)"));
    }

    public record Migration(int version, String description, String resourcePath) {
    }
}
