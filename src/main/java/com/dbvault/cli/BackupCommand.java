package com.dbvault.cli;

import com.dbvault.DbVaultApplication;
import com.dbvault.adapters.database.DatabaseAdapterRegistry;
import com.dbvault.core.domain.BackupFormat;
import com.dbvault.core.domain.BackupMetadata;
import com.dbvault.core.domain.BackupRequest;
import com.dbvault.core.domain.BackupResult;
import com.dbvault.core.domain.DatabaseTarget;
import com.dbvault.core.domain.RetentionPolicy;
import com.dbvault.core.domain.StorageType;
import com.dbvault.core.exception.ConfigurationException;
import com.dbvault.core.orchestration.DefaultBackupOrchestrator;
import com.dbvault.core.orchestration.RetentionService;
import com.dbvault.process.SafeProcessRunner;
import com.dbvault.processing.GzipCompressionService;
import com.dbvault.processing.Sha256ChecksumService;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParentCommand;
import picocli.CommandLine.Spec;

import java.io.PrintWriter;
import java.util.Map;
import java.util.concurrent.Callable;

/**
 * CLI command for executing an on-demand database backup.
 */
@Command(
        name = "backup",
        mixinStandardHelpOptions = true,
        description = "Execute a full backup for a configured database target."
)
public class BackupCommand implements Callable<Integer> {

    @ParentCommand
    private DbVaultCommand root;

    @Spec
    private CommandSpec spec;

    @Option(names = {"-t", "--target"}, required = true, description = "Configured database target name.")
    private String target;

    @Option(names = {"-f", "--format"}, description = "Engine backup format (SQL_PLAIN, PG_CUSTOM, MONGODB_ARCHIVE).")
    private BackupFormat format;

    @Option(names = {"-s", "--storage"}, description = "Storage provider override (LOCAL, S3).")
    private StorageType storage;

    @Option(names = {"--no-compress"}, description = "Disable GZIP compression.")
    private boolean noCompress;

    @Override
    public Integer call() {
        PrintWriter out = spec.commandLine().getOut();

        try (CliRuntimeSupport.RuntimeContext ctx = CliRuntimeSupport.initialize(root.getConfigPath())) {
            if (!ctx.config().getDatabases().containsKey(target)) {
                throw new ConfigurationException("Unknown database target '" + target + "' in configuration");
            }
            DatabaseTarget dbTarget = ctx.config().toDatabaseTarget(target);
            StorageType effectiveStorage = storage != null ? storage : ctx.config().getStorage().getDefaultProvider();

            DefaultBackupOrchestrator orchestrator = new DefaultBackupOrchestrator(
                    DatabaseAdapterRegistry.createDefault(),
                    ctx.storageProviders(),
                    new GzipCompressionService(),
                    new Sha256ChecksumService(),
                    ctx.metadataRepository(),
                    ctx.executionHistoryRepository(),
                    new SafeProcessRunner(),
                    ctx.config().getMetadata().isWriteJsonManifests()
            );

            BackupResult result = orchestrator.executeBackup(
                    new BackupRequest(dbTarget, format, !noCompress, effectiveStorage, Map.of())
            );

            int pruned = 0;
            RetentionPolicy retentionPolicy = ctx.config().getRetention().toDomain();
            if (!retentionPolicy.isDisabled()) {
                RetentionService retentionService = new RetentionService(
                        ctx.metadataRepository(),
                        ctx.executionHistoryRepository(),
                        ctx.storageProviders()
                );
                pruned = retentionService.applyRetention(target, retentionPolicy).prunedBackupIds().size();
            }

            BackupMetadata meta = result.metadata();
            out.println("Backup ID:   " + meta.backupId());
            out.println("Target:      " + meta.targetName() + " (" + meta.databaseType() + ")");
            out.println("Status:      " + meta.status());
            out.println("Stored Size: " + meta.storedSizeBytes() + " bytes");
            out.println("SHA-256:     " + meta.sha256Checksum());
            out.println("Location:    " + meta.storageLocation().type() + ":" + meta.storageLocation().objectKey());
            if (pruned > 0) {
                out.println("Retention:   pruned " + pruned + " expired backup(s)");
            }
            return DbVaultApplication.EXIT_OK;
        }
    }
}
