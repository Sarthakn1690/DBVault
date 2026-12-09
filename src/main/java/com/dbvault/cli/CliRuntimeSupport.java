package com.dbvault.cli;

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
 * Shared runtime bootstrap helper wiring configuration, H2 migrations, and repositories for CLI commands.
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
        // StorageProvider implementations are wired in Phase 5.
        Map<StorageType, StorageProvider> storageProviders = Map.of();
        return new RuntimeContext(config, metadataRepository, executionHistoryRepository, serializer, storageProviders);
    }

    record RuntimeContext(
            DbVaultConfig config,
            H2MetadataRepository metadataRepository,
            H2ExecutionHistoryRepository executionHistoryRepository,
            BackupManifestJsonSerializer serializer,
            Map<StorageType, StorageProvider> storageProviders
    ) {
    }
}
