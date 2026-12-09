package com.dbvault.cli;

import com.dbvault.DbVaultApplication;
import com.dbvault.core.domain.BackupFormat;
import com.dbvault.core.domain.StorageType;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParentCommand;
import picocli.CommandLine.Spec;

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
        spec.commandLine().getErr().println(
                "Backup execution engine is scheduled for Phase 3 (requested target=" + target + ")."
        );
        return DbVaultApplication.EXIT_ERROR;
    }
}
