package com.dbvault.cli;

import com.dbvault.DbVaultApplication;
import com.dbvault.config.DbVaultConfig;
import com.dbvault.core.domain.RetentionPolicy;
import com.dbvault.core.domain.ScheduleDefinition;
import com.dbvault.scheduler.QuartzScheduleManager;
import com.dbvault.scheduler.SchedulerRuntimeContext;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.ParentCommand;
import picocli.CommandLine.Spec;

import java.io.PrintWriter;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;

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
                ScheduleCommand.SyncSubcommand.class,
                ScheduleCommand.PauseSubcommand.class,
                ScheduleCommand.ResumeSubcommand.class,
                ScheduleCommand.DeleteSubcommand.class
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

    private static List<ScheduleDefinition> toScheduleDefinitions(DbVaultConfig config) {
        RetentionPolicy defaultRetention = config.getRetention().toDomain();
        return config.getSchedules().entrySet().stream()
                .map(e -> e.getValue().toDomain(e.getKey(), defaultRetention))
                .toList();
    }

    private static SchedulerRuntimeContext buildRuntime(CliRuntimeSupport.RuntimeContext ctx) {
        return new SchedulerRuntimeContext(
                ctx.config(),
                ctx.createBackupOrchestrator(),
                ctx.createRetentionService()
        );
    }

    @Command(name = "sync", mixinStandardHelpOptions = true, description = "Synchronize YAML schedules into Quartz JDBC JobStore.")
    public static class SyncSubcommand implements Callable<Integer> {
        @ParentCommand
        private ScheduleCommand parent;

        @Spec
        private CommandSpec spec;

        @Override
        public Integer call() {
            PrintWriter out = spec.commandLine().getOut();
            try (CliRuntimeSupport.RuntimeContext ctx = CliRuntimeSupport.initialize(parent.root.getConfigPath());
                 QuartzScheduleManager manager = new QuartzScheduleManager(ctx.dataSource(), buildRuntime(ctx))) {
                List<ScheduleDefinition> defs = toScheduleDefinitions(ctx.config());
                manager.syncSchedules(defs);
                out.println("Synchronized " + defs.size() + " schedule(s) to Quartz JDBC JobStore.");
                return DbVaultApplication.EXIT_OK;
            }
        }
    }

    @Command(name = "list", mixinStandardHelpOptions = true, description = "List persisted Quartz schedules.")
    public static class ListSubcommand implements Callable<Integer> {
        @ParentCommand
        private ScheduleCommand parent;

        @Spec
        private CommandSpec spec;

        @Override
        public Integer call() {
            PrintWriter out = spec.commandLine().getOut();
            try (CliRuntimeSupport.RuntimeContext ctx = CliRuntimeSupport.initialize(parent.root.getConfigPath());
                 QuartzScheduleManager manager = new QuartzScheduleManager(ctx.dataSource(), null)) {
                List<QuartzScheduleManager.PersistedScheduleInfo> schedules = manager.listSchedules();
                if (schedules.isEmpty()) {
                    out.println("No persisted schedules found.");
                    return DbVaultApplication.EXIT_OK;
                }
                out.printf("%-24s  %-18s  %-16s  %-10s  %s%n",
                        "NAME", "TARGET", "CRON", "STATE", "NEXT_FIRE_TIME");
                for (QuartzScheduleManager.PersistedScheduleInfo s : schedules) {
                    out.printf("%-24s  %-18s  %-16s  %-10s  %s%n",
                            s.name(), s.targetName(), s.cronExpression(), s.state(), s.nextFireTime());
                }
                return DbVaultApplication.EXIT_OK;
            }
        }
    }

    @Command(name = "pause", mixinStandardHelpOptions = true, description = "Pause a persisted schedule.")
    public static class PauseSubcommand implements Callable<Integer> {
        @ParentCommand
        private ScheduleCommand parent;
        @Spec
        private CommandSpec spec;
        @Parameters(index = "0", description = "Schedule name.")
        private String name;

        @Override
        public Integer call() {
            try (CliRuntimeSupport.RuntimeContext ctx = CliRuntimeSupport.initialize(parent.root.getConfigPath());
                 QuartzScheduleManager manager = new QuartzScheduleManager(ctx.dataSource(), null)) {
                manager.pauseSchedule(name);
                spec.commandLine().getOut().println("Paused schedule: " + name);
                return DbVaultApplication.EXIT_OK;
            }
        }
    }

    @Command(name = "resume", mixinStandardHelpOptions = true, description = "Resume a paused schedule.")
    public static class ResumeSubcommand implements Callable<Integer> {
        @ParentCommand
        private ScheduleCommand parent;
        @Spec
        private CommandSpec spec;
        @Parameters(index = "0", description = "Schedule name.")
        private String name;

        @Override
        public Integer call() {
            try (CliRuntimeSupport.RuntimeContext ctx = CliRuntimeSupport.initialize(parent.root.getConfigPath());
                 QuartzScheduleManager manager = new QuartzScheduleManager(ctx.dataSource(), null)) {
                manager.resumeSchedule(name);
                spec.commandLine().getOut().println("Resumed schedule: " + name);
                return DbVaultApplication.EXIT_OK;
            }
        }
    }

    @Command(name = "delete", mixinStandardHelpOptions = true, description = "Delete a persisted schedule.")
    public static class DeleteSubcommand implements Callable<Integer> {
        @ParentCommand
        private ScheduleCommand parent;
        @Spec
        private CommandSpec spec;
        @Parameters(index = "0", description = "Schedule name.")
        private String name;

        @Override
        public Integer call() {
            try (CliRuntimeSupport.RuntimeContext ctx = CliRuntimeSupport.initialize(parent.root.getConfigPath());
                 QuartzScheduleManager manager = new QuartzScheduleManager(ctx.dataSource(), null)) {
                boolean deleted = manager.deleteSchedule(name);
                spec.commandLine().getOut().println(deleted ? "Deleted schedule: " + name : "Schedule not found: " + name);
                return deleted ? DbVaultApplication.EXIT_OK : DbVaultApplication.EXIT_ERROR;
            }
        }
    }

    @Command(name = "start", mixinStandardHelpOptions = true, description = "Start the persistent Quartz scheduler daemon.")
    public static class StartSubcommand implements Callable<Integer> {
        @ParentCommand
        private ScheduleCommand parent;

        @Spec
        private CommandSpec spec;

        @Option(names = {"--no-sync"}, description = "Start using existing Quartz H2 schedules without syncing YAML.")
        private boolean noSync;

        @Override
        public Integer call() throws InterruptedException {
            PrintWriter out = spec.commandLine().getOut();
            try (CliRuntimeSupport.RuntimeContext ctx = CliRuntimeSupport.initialize(parent.root.getConfigPath());
                 QuartzScheduleManager manager = new QuartzScheduleManager(ctx.dataSource(), buildRuntime(ctx))) {
                if (!noSync) {
                    manager.syncSchedules(toScheduleDefinitions(ctx.config()));
                }
                CountDownLatch stopLatch = new CountDownLatch(1);
                Thread shutdownHook = new Thread(() -> {
                    manager.shutdown(true);
                    stopLatch.countDown();
                }, "dbvault-scheduler-shutdown");
                Runtime.getRuntime().addShutdownHook(shutdownHook);

                manager.start();
                out.println("DBVault Quartz scheduler started (" + manager.listSchedules().size() + " schedule(s)). Press Ctrl+C to stop.");
                stopLatch.await();
                return DbVaultApplication.EXIT_OK;
            }
        }
    }
}
