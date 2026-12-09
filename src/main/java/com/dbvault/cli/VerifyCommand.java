package com.dbvault.cli;

import com.dbvault.DbVaultApplication;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.ParentCommand;
import picocli.CommandLine.Spec;

import java.util.concurrent.Callable;

/**
 * CLI command for verifying backup SHA-256 integrity against stored metadata.
 */
@Command(
        name = "verify",
        mixinStandardHelpOptions = true,
        description = "Verify the SHA-256 integrity of a stored backup."
)
public class VerifyCommand implements Callable<Integer> {

    @ParentCommand
    private DbVaultCommand root;

    @Spec
    private CommandSpec spec;

    @Parameters(index = "0", description = "Backup ID to verify.")
    private String backupId;

    @Override
    public Integer call() {
        spec.commandLine().getErr().println(
                "Backup verification is scheduled for Phase 4 (requested backupId=" + backupId + ")."
        );
        return DbVaultApplication.EXIT_ERROR;
    }
}
