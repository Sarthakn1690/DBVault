package com.dbvault.cli;

import com.dbvault.DbVaultApplication;
import com.dbvault.config.ConfigValidator;
import com.dbvault.config.DbVaultConfig;
import com.dbvault.config.YamlConfigLoader;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.ParentCommand;
import picocli.CommandLine.Spec;

import java.io.PrintWriter;
import java.util.concurrent.Callable;

/**
 * Configuration management commands ({@code dbvault config validate}).
 */
@Command(
        name = "config",
        mixinStandardHelpOptions = true,
        description = "Inspect and validate DBVault configuration.",
        subcommands = {
                ConfigCommand.ValidateSubcommand.class
        }
)
public class ConfigCommand implements Callable<Integer> {

    @ParentCommand
    private DbVaultCommand root;

    @Spec
    private CommandSpec spec;

    @Override
    public Integer call() {
        spec.commandLine().usage(spec.commandLine().getOut());
        return DbVaultApplication.EXIT_OK;
    }

    @Command(
            name = "validate",
            mixinStandardHelpOptions = true,
            description = "Load and validate the DBVault YAML configuration file."
    )
    public static class ValidateSubcommand implements Callable<Integer> {

        @ParentCommand
        private ConfigCommand parent;

        @Spec
        private CommandSpec spec;

        @Override
        public Integer call() {
            PrintWriter out = spec.commandLine().getOut();
            PrintWriter err = spec.commandLine().getErr();

            YamlConfigLoader loader = new YamlConfigLoader();
            DbVaultConfig config = loader.load(parent.root.getConfigPath());
            ConfigValidator.ValidationResult result = new ConfigValidator().validate(config);

            for (String warning : result.warnings()) {
                out.println("WARN: " + warning);
            }
            if (!result.isValid()) {
                for (String error : result.errors()) {
                    err.println("ERROR: " + error);
                }
                return DbVaultApplication.EXIT_USAGE_OR_CONFIG;
            }

            out.printf(
                    "Configuration valid (%d database target(s), %d schedule(s), default storage=%s).%n",
                    config.getDatabases().size(),
                    config.getSchedules().size(),
                    config.getStorage().getDefaultProvider()
            );
            return DbVaultApplication.EXIT_OK;
        }
    }
}
