package com.dbvault.cli;

import com.dbvault.DbVaultApplication;
import com.dbvault.core.domain.BackupMetadata;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.ParentCommand;
import picocli.CommandLine.Spec;

import java.io.PrintWriter;
import java.util.Optional;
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
        PrintWriter out = spec.commandLine().getOut();
        PrintWriter err = spec.commandLine().getErr();
        try (CliRuntimeSupport.RuntimeContext ctx = CliRuntimeSupport.initialize(root.getConfigPath())) {
            Optional<BackupMetadata> found = ctx.metadataRepository().findById(backupId);
            if (found.isEmpty()) {
                err.println("Backup not found: " + backupId);
                return DbVaultApplication.EXIT_ERROR;
            }

            BackupMetadata b = found.get();
            if (json) {
                out.println(ctx.serializer().toJson(b));
                return DbVaultApplication.EXIT_OK;
            }

            out.println("Backup ID:     " + b.backupId());
            out.println("Target:        " + b.targetName());
            out.println("Database:      " + b.databaseType() + " / " + b.databaseName());
            out.println("Format:        " + b.format() + (b.compressed() ? " (GZIP)" : ""));
            out.println("Status:        " + b.status());
            out.println("Raw Size:      " + b.rawSizeBytes() + " bytes");
            out.println("Stored Size:   " + b.storedSizeBytes() + " bytes");
            out.println("SHA-256:       " + b.sha256Checksum());
            out.println("Storage:       " + b.storageLocation().type() + " [" + b.storageLocation().bucketOrRoot() + "] " + b.storageLocation().objectKey());
            out.println("Created At:    " + b.createdAt());
            out.println("Completed At:  " + b.completedAt());
            if (!b.engineMetadata().isEmpty()) {
                out.println("Engine Meta:   " + b.engineMetadata());
            }
            return DbVaultApplication.EXIT_OK;
        }
    }
}
