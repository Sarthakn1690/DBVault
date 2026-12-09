package com.dbvault.cli;

import com.dbvault.DbVaultApplication;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.ParentCommand;
import picocli.CommandLine.Spec;

import java.util.concurrent.Callable;

/**
 * CLI command for inspecting backup metadata or exporting it as JSON.
 */
@Command(
        name = "inspect",
        mixinStandardHelpOptions = true,
        description = "Inspect detailed metadata for a specific backup."
)
public class InspectCommand implements Callable<Integer> {

    @ParentCommand
    private DbVaultCommand root;

    @Spec
    private CommandSpec spec;

    @Parameters(index = "0", description = "Backup ID to inspect.")
    private String backupId;

    @Option(names = {"--json"}, description = "Export metadata as JSON.")
    private boolean json;

    @Override
    public Integer call() {
        spec.commandLine().getErr().println(
                "Backup metadata inspection is scheduled for Phase 4 (requested backupId=" + backupId + ")."
        );
        return DbVaultApplication.EXIT_ERROR;
    }
}
