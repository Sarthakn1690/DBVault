package com.dbvault.core.domain;

import java.util.Map;
import java.util.Objects;

/**
 * Connection and tool settings for a configured database target.
 * Passwords are masked in {@link #toString()} to prevent credential leakage in logs.
 */
public record DatabaseTarget(
        String name,
        DatabaseType type,
        String host,
        int port,
        String database,
        String username,
        String password,
        String backupToolPath,
        String restoreToolPath,
        Map<String, String> options
) {
    public DatabaseTarget {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("Database target name must not be blank");
        }
        Objects.requireNonNull(type, "Database type must not be null");
        if (host == null || host.isBlank()) {
            throw new IllegalArgumentException("Database host must not be blank");
        }
        if (port <= 0 || port > 65535) {
            throw new IllegalArgumentException("Database port must be between 1 and 65535");
        }
        if (database == null || database.isBlank()) {
            throw new IllegalArgumentException("Database name must not be blank");
        }
        options = options == null ? Map.of() : Map.copyOf(options);
    }

    @Override
    public String toString() {
        return "DatabaseTarget[" +
                "name='" + name + '\'' +
                ", type=" + type +
                ", host='" + host + '\'' +
                ", port=" + port +
                ", database='" + database + '\'' +
                ", username='" + username + '\'' +
                ", password=" + (password == null || password.isBlank() ? "<empty>" : "******") +
                ", backupToolPath='" + backupToolPath + '\'' +
                ", restoreToolPath='" + restoreToolPath + '\'' +
                ", options=" + options +
                ']';
    }
}
