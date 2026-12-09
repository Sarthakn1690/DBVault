package com.dbvault.scheduler;

import org.quartz.utils.ConnectionProvider;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Objects;

/**
 * Bridges DBVault's H2 {@link DataSource} into Quartz's {@link org.quartz.impl.jdbcjobstore.JobStoreTX}.
 */
public final class DataSourceConnectionProvider implements ConnectionProvider {

    private final DataSource dataSource;

    public DataSourceConnectionProvider(DataSource dataSource) {
        this.dataSource = Objects.requireNonNull(dataSource, "dataSource must not be null");
    }

    @Override
    public Connection getConnection() throws SQLException {
        return dataSource.getConnection();
    }

    @Override
    public void shutdown() {
        // DataSource lifecycle is managed by the caller / JVM.
    }

    @Override
    public void initialize() {
        // Nothing to initialize.
    }
}
