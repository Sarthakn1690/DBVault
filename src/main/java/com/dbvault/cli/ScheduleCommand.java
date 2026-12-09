package com.dbvault.cli;

import com.dbvault.DbVaultApplication;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.ParentCommand;
import picocli.CommandLine.Spec;

import java.util.concurrent.Callable;

/**
 * CLI command group for managing Quartz JDBC schedules and running the scheduler daemon.
 */
@Command(
        name = "schedule",
        mixinStandardHelpOptions = true,
        description = "Manage recurring backup schedules.",
        subcommands = {
                ScheduleCommand.StartSubcommand.class,
                ScheduleCommand.ListSubcommand.class,
                ScheduleCommand.SyncSubcommand.class
        }
)
public class ScheduleCommand implements Callable<Integer> {

    @ParentCommand
    private DbVaultCommand root;

    @Spec
    private CommandSpec spec;

    @Override
    public Integer call() {
        spec.commandLine().usage(spec.commandLine().getOut());
        return DbVaultApplication.EXIT_OK;
    }

    @Command(name = "start", mixinStandardHelpOptions = true, description = "Start the persistent Quartz scheduler daemon.")
    public static class StartSubcommand implements Callable<Integer> {
        @Spec
        private CommandSpec spec;

        @Override
        public Integer call() {
            spec.commandLine().getErr().println("Quartz scheduler daemon is scheduled for Phase 6.");
            return DbVaultApplication.EXIT_ERROR;
        }
    }

    @Command(name = "list", mixinStandardHelpOptions = true, description = "List persisted Quartz schedules.")
    public static class ListSubcommand implements Callable<Integer> {
        @Spec
        private CommandSpec spec;

        @Override
        public Integer call() {
            spec.commandLine().getErr().println("Quartz schedule listing is scheduled for Phase 6.");
            return DbVaultApplication.EXIT_ERROR;
        }
    }

    @Command(name = "sync", mixinStandardHelpOptions = true, description = "Synchronize YAML schedules into Quartz JDBC JobStore.")
    public static class SyncSubcommand implements Callable<Integer> {
        @Spec
        private CommandSpec spec;

        @Override
        public Integer call() {
            spec.commandLine().getErr().println("Quartz schedule synchronization is scheduled for Phase 6.");
            return DbVaultApplication.EXIT_ERROR;
        }
    }
}
