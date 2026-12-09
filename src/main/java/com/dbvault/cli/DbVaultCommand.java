package com.dbvault.cli;

import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;

import java.nio.file.Path;
import java.util.concurrent.Callable;

/**
 * Root Picocli command registering all DBVault subcommands and global options.
 */
@Command(
        name = "dbvault",
        mixinStandardHelpOptions = true,
        version = "DBVault 0.1.0-SNAPSHOT",
        description = "Database backup, verification, scheduling, and recovery utility.",
        subcommands = {
                BackupCommand.class,
                RestoreCommand.class,
                ListCommand.class,
                InspectCommand.class,
                VerifyCommand.class,
                ScheduleCommand.class,
                ConfigCommand.class
        }
)
public class DbVaultCommand implements Callable<Integer> {

    @Spec
    CommandSpec spec;

    @Option(
            names = {"-c", "--config"},
            scope = CommandLine.ScopeType.INHERIT,
            defaultValue = "dbvault.yaml",
            description = "Path to DBVault YAML configuration file (default: ${DEFAULT-VALUE})."
    )
    private Path configPath;

    @Option(
            names = {"-v", "--verbose"},
            scope = CommandLine.ScopeType.INHERIT,
            description = "Enable verbose diagnostic output."
    )
    private boolean verbose;

    @Override
    public Integer call() {
        spec.commandLine().usage(spec.commandLine().getOut());
        return CommandLine.ExitCode.OK;
    }

    public Path getConfigPath() {
        return configPath;
    }

    public boolean isVerbose() {
        return verbose;
    }
}
