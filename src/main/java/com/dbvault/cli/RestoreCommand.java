package com.dbvault.cli;

import com.dbvault.DbVaultApplication;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParentCommand;
import picocli.CommandLine.Spec;

import java.util.concurrent.Callable;

/**
 * CLI command for restoring a verified backup to a configured database target.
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

    @Option(names = {"--force"}, description = "Confirm overwrite of existing target database objects.")
    private boolean force;

    @Option(names = {"--drop-existing"}, description = "Drop existing database objects before restoring.")
    private boolean dropExisting;

    @Override
    public Integer call() {
        spec.commandLine().getErr().println(
                "Restore orchestration is scheduled for Phase 6 (requested backupId=" + backupId + ")."
        );
        return DbVaultApplication.EXIT_ERROR;
    }
}
