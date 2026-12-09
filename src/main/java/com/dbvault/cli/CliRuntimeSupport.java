package com.dbvault.cli;

import com.dbvault.adapters.database.DatabaseAdapterRegistry;
import com.dbvault.adapters.storage.StorageProviderRegistry;
import com.dbvault.config.DbVaultConfig;
import com.dbvault.config.YamlConfigLoader;
import com.dbvault.core.domain.StorageType;
import com.dbvault.core.orchestration.DefaultBackupOrchestrator;
import com.dbvault.core.orchestration.DefaultRestoreOrchestrator;
import com.dbvault.core.orchestration.RetentionService;
import com.dbvault.core.orchestration.VerificationService;
import com.dbvault.core.spi.StorageProvider;
import com.dbvault.persistence.BackupManifestJsonSerializer;
import com.dbvault.persistence.H2DataSourceFactory;
import com.dbvault.persistence.H2ExecutionHistoryRepository;
import com.dbvault.persistence.H2MetadataRepository;
import com.dbvault.persistence.SchemaMigrator;
import com.dbvault.process.SafeProcessRunner;
import com.dbvault.processing.GzipCompressionService;
import com.dbvault.processing.Sha256ChecksumService;

import javax.sql.DataSource;
import java.nio.file.Path;
import java.util.Map;

/**
 * Shared runtime bootstrap helper wiring configuration, H2 migrations, repositories,
 * configured storage providers, and orchestrators for CLI commands.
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
        return new RuntimeContext(
                config, dataSource, metadataRepository, executionHistoryRepository, serializer, storageProviders
        );
    }

    record RuntimeContext(
            DbVaultConfig config,
            DataSource dataSource,
            H2MetadataRepository metadataRepository,
            H2ExecutionHistoryRepository executionHistoryRepository,
            BackupManifestJsonSerializer serializer,
            Map<StorageType, StorageProvider> storageProviders
    ) implements AutoCloseable {

        DefaultBackupOrchestrator createBackupOrchestrator() {
            return new DefaultBackupOrchestrator(
                    DatabaseAdapterRegistry.createDefault(),
                    storageProviders,
                    new GzipCompressionService(),
                    new Sha256ChecksumService(),
                    metadataRepository,
                    executionHistoryRepository,
                    new SafeProcessRunner(),
                    config.getMetadata().isWriteJsonManifests()
            );
        }

        VerificationService createVerificationService() {
            return new VerificationService(
                    metadataRepository,
                    executionHistoryRepository,
                    storageProviders,
                    new Sha256ChecksumService()
            );
        }

        RetentionService createRetentionService() {
            return new RetentionService(
                    metadataRepository,
                    executionHistoryRepository,
                    storageProviders
            );
        }

        DefaultRestoreOrchestrator createRestoreOrchestrator() {
            return new DefaultRestoreOrchestrator(
                    DatabaseAdapterRegistry.createDefault(),
                    storageProviders,
                    new GzipCompressionService(),
                    createVerificationService(),
                    metadataRepository,
                    executionHistoryRepository,
                    new SafeProcessRunner()
            );
        }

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
