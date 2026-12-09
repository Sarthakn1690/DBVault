package com.dbvault.adapters.database;

import com.dbvault.adapters.database.mongodb.MongoDbAdapter;
import com.dbvault.adapters.database.mysql.MySqlAdapter;
import com.dbvault.adapters.database.postgres.PostgresAdapter;
import com.dbvault.core.domain.DatabaseType;
import com.dbvault.core.exception.DatabaseAdapterException;
import com.dbvault.core.spi.DatabaseAdapter;

import java.util.Collection;
import java.util.EnumMap;
import java.util.Map;

/**
 * Registry resolving {@link DatabaseAdapter} implementations by {@link DatabaseType}.
 */
public final class DatabaseAdapterRegistry {

    private final Map<DatabaseType, DatabaseAdapter> adapters = new EnumMap<>(DatabaseType.class);

    public DatabaseAdapterRegistry(Collection<DatabaseAdapter> adapterList) {
        for (DatabaseAdapter adapter : adapterList) {
            adapters.put(adapter.supportedType(), adapter);
        }
    }

    public static DatabaseAdapterRegistry createDefault() {
        return new DatabaseAdapterRegistry(java.util.List.of(
                new MySqlAdapter(),
                new PostgresAdapter(),
                new MongoDbAdapter()
        ));
    }

    public DatabaseAdapter getAdapter(DatabaseType type) {
        DatabaseAdapter adapter = adapters.get(type);
        if (adapter == null) {
            throw new DatabaseAdapterException("No database adapter registered for engine: " + type);
        }
        return adapter;
    }
}
