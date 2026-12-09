package com.dbvault.persistence;

import com.dbvault.core.exception.MetadataPersistenceException;
import org.h2.jdbcx.JdbcDataSource;

import javax.sql.DataSource;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;

/**
 * Creates configured H2 {@link DataSource} instances for file-backed and in-memory persistence.
 */
public final class H2DataSourceFactory {

    private H2DataSourceFactory() {
    }

    public static DataSource createFileDataSource(String h2Path) {
        if (h2Path == null || h2Path.isBlank()) {
            throw new MetadataPersistenceException("H2 database path must not be blank");
        }
        Path normalized = Path.of(h2Path).toAbsolutePath().normalize();
        Path parent = normalized.getParent();
        if (parent != null) {
            try {
                Files.createDirectories(parent);
            } catch (IOException ex) {
                throw new MetadataPersistenceException("Failed to create H2 directory: " + parent, ex);
            }
        }
        String urlPath = normalized.toString().replace('\\', '/');
        String jdbcUrl = "jdbc:h2:file:" + urlPath + ";AUTO_SERVER=TRUE;DB_CLOSE_ON_EXIT=TRUE";
        return buildDataSource(jdbcUrl);
    }

    public static DataSource createInMemoryDataSource(String databaseName) {
        Objects.requireNonNull(databaseName, "databaseName must not be null");
        String jdbcUrl = "jdbc:h2:mem:" + databaseName + ";DB_CLOSE_DELAY=-1";
        return buildDataSource(jdbcUrl);
    }

    private static DataSource buildDataSource(String jdbcUrl) {
        JdbcDataSource ds = new JdbcDataSource();
        ds.setURL(jdbcUrl);
        ds.setUser("sa");
        ds.setPassword("");
        return ds;
    }
}
