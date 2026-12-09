package com.dbvault.cli;

import com.dbvault.DbVaultApplication;
import com.dbvault.core.orchestration.VerificationService;
import com.dbvault.processing.Sha256ChecksumService;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.ParentCommand;
import picocli.CommandLine.Spec;

import java.io.PrintWriter;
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
        PrintWriter out = spec.commandLine().getOut();
        PrintWriter err = spec.commandLine().getErr();
        try (CliRuntimeSupport.RuntimeContext ctx = CliRuntimeSupport.initialize(root.getConfigPath())) {
            VerificationService verifier = new VerificationService(
                    ctx.metadataRepository(),
                    ctx.executionHistoryRepository(),
                    ctx.storageProviders(),
                    new Sha256ChecksumService()
            );

            VerificationService.VerificationResult result = verifier.verifyBackup(backupId);
            if (!result.valid()) {
                err.println("VERIFICATION FAILED for " + backupId + ": " + result.message());
                return DbVaultApplication.EXIT_ERROR;
            }

            out.println("VERIFIED " + backupId + " (sha256=" + result.actualSha256() + ")");
            return DbVaultApplication.EXIT_OK;
        }
    }
}
