package com.dbvault.cli;

import com.dbvault.DbVaultApplication;
import com.dbvault.core.domain.DatabaseTarget;
import com.dbvault.core.domain.RestoreOptions;
import com.dbvault.core.domain.RestoreRequest;
import com.dbvault.core.domain.RestoreResult;
import com.dbvault.core.exception.ConfigurationException;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParentCommand;
import picocli.CommandLine.Spec;

import java.io.PrintWriter;
import java.util.Map;
import java.util.concurrent.Callable;

/**
 * CLI command for verifying and restoring a backup to a configured database target.
 */
@Command(
        name = "restore",
        mixinStandardHelpOptions = true,
        description = "Verify and restore a backup to a configured database target."
)
public class RestoreCommand implements Callable<Integer> {

    @ParentCommand
    private DbVaultCommand root;

    @Spec
    private CommandSpec spec;

    @Option(names = {"-b", "--backup-id"}, required = true, description = "Backup ID to restore.")
    private String backupId;

    @Option(names = {"-t", "--target"}, required = true, description = "Target database name.")
    private String target;

    @Option(names = {"--force"}, description = "Explicitly confirm overwriting target database objects.")
    private boolean force;

    @Option(names = {"--drop-existing"}, description = "Drop existing database objects before restoring.")
    private boolean dropExisting;

    @Option(names = {"--skip-verify"}, description = "Skip pre-restore SHA-256 verification (not recommended).")
    private boolean skipVerify;

    @Override
    public Integer call() {
        PrintWriter out = spec.commandLine().getOut();

        try (CliRuntimeSupport.RuntimeContext ctx = CliRuntimeSupport.initialize(root.getConfigPath())) {
            if (!ctx.config().getDatabases().containsKey(target)) {
                throw new ConfigurationException("Unknown database target '" + target + "' in configuration");
            }
            DatabaseTarget dbTarget = ctx.config().toDatabaseTarget(target);
            RestoreResult result = ctx.createRestoreOrchestrator().executeRestore(
                    new RestoreRequest(
                            backupId,
                            dbTarget,
                            !skipVerify,
                            new RestoreOptions(force, dropExisting, Map.of())
                    )
            );

            out.println("Restore ID:         " + result.executionId());
            out.println("Backup ID:          " + result.backupId());
            out.println("Target:             " + result.targetName());
            out.println("Integrity Verified: " + result.integrityVerified());
            out.println("Duration:           " + result.duration().toMillis() + " ms");
            return DbVaultApplication.EXIT_OK;
        }
    }
}
