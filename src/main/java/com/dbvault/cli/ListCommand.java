package com.dbvault.cli;

import com.dbvault.DbVaultApplication;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParentCommand;
import picocli.CommandLine.Spec;

import java.util.concurrent.Callable;

/**
 * CLI command for listing recorded backups from H2 metadata persistence.
 */
@Command(
        name = "list",
        mixinStandardHelpOptions = true,
        description = "List backups stored in metadata history."
)
public class ListCommand implements Callable<Integer> {

    @ParentCommand
    private DbVaultCommand root;

    @Spec
    private CommandSpec spec;

    @Option(names = {"-t", "--target"}, description = "Filter backups by target name.")
    private String target;

    @Option(names = {"--json"}, description = "Output backup list as JSON.")
    private boolean json;

    @Override
    public Integer call() {
        spec.commandLine().getErr().println(
                "Backup listing via H2 metadata store is scheduled for Phase 4."
        );
        return DbVaultApplication.EXIT_ERROR;
    }
}
