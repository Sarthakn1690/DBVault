package com.dbvault.cli;

import com.dbvault.adapters.storage.StorageProviderRegistry;
import com.dbvault.config.DbVaultConfig;
import com.dbvault.config.YamlConfigLoader;
import com.dbvault.core.domain.StorageType;
import com.dbvault.core.spi.StorageProvider;
import com.dbvault.persistence.BackupManifestJsonSerializer;
import com.dbvault.persistence.H2DataSourceFactory;
import com.dbvault.persistence.H2ExecutionHistoryRepository;
import com.dbvault.persistence.H2MetadataRepository;
import com.dbvault.persistence.SchemaMigrator;

import javax.sql.DataSource;
import java.nio.file.Path;
import java.util.Map;

/**
 * Shared runtime bootstrap helper wiring configuration, H2 migrations, repositories,
 * and configured storage providers for CLI commands.
 */
final class CliRuntimeSupport {

    private CliRuntimeSupport() {
    }

    static RuntimeContext initialize(Path configPath) {
        DbVaultConfig config = new YamlConfigLoader().load(configPath);
        DataSource dataSource = H2DataSourceFactory.createFileDataSource(config.getMetadata().getH2Path());
        new SchemaMigrator(dataSource).migrate();
        BackupManifestJsonSerializer serializer = new BackupManifestJsonSerializer();
        H2MetadataRepository metadataRepository = new H2MetadataRepository(dataSource, serializer);
        H2ExecutionHistoryRepository executionHistoryRepository = new H2ExecutionHistoryRepository(dataSource);
        Map<StorageType, StorageProvider> storageProviders = StorageProviderRegistry.fromConfig(config, serializer);
        return new RuntimeContext(config, metadataRepository, executionHistoryRepository, serializer, storageProviders);
    }

    record RuntimeContext(
            DbVaultConfig config,
            H2MetadataRepository metadataRepository,
            H2ExecutionHistoryRepository executionHistoryRepository,
            BackupManifestJsonSerializer serializer,
            Map<StorageType, StorageProvider> storageProviders
    ) implements AutoCloseable {

        @Override
        public void close() {
            for (StorageProvider provider : storageProviders.values()) {
                if (provider instanceof AutoCloseable closeable) {
                    try {
                        closeable.close();
                    } catch (Exception ignored) {
                    }
                }
            }
        }
    }
}
