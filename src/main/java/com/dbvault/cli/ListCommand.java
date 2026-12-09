package com.dbvault.cli;

import com.dbvault.DbVaultApplication;
import com.dbvault.core.domain.BackupMetadata;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParentCommand;
import picocli.CommandLine.Spec;

import java.io.PrintWriter;
import java.util.List;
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
        PrintWriter out = spec.commandLine().getOut();
        try (CliRuntimeSupport.RuntimeContext ctx = CliRuntimeSupport.initialize(root.getConfigPath())) {
            List<BackupMetadata> backups = (target != null && !target.isBlank())
                    ? ctx.metadataRepository().findByTarget(target.trim())
                    : ctx.metadataRepository().findAll();

            if (json) {
                out.println(ctx.serializer().toJsonList(backups));
                return DbVaultApplication.EXIT_OK;
            }

            if (backups.isEmpty()) {
                out.println("No backups found.");
                return DbVaultApplication.EXIT_OK;
            }

            out.printf("%-36s  %-16s  %-10s  %-9s  %12s  %-20s  %s%n",
                    "BACKUP_ID", "TARGET", "ENGINE", "STATUS", "BYTES", "CREATED_AT", "LOCATION");
            for (BackupMetadata b : backups) {
                out.printf("%-36s  %-16s  %-10s  %-9s  %12d  %-20s  %s:%s%n",
                        b.backupId(),
                        truncate(b.targetName(), 16),
                        b.databaseType(),
                        b.status(),
                        b.storedSizeBytes(),
                        b.createdAt(),
                        b.storageLocation().type(),
                        b.storageLocation().objectKey());
            }
            return DbVaultApplication.EXIT_OK;
        }
    }

    private static String truncate(String val, int max) {
        if (val == null || val.length() <= max) {
            return val;
        }
        return val.substring(0, max - 3) + "...";
    }
}
