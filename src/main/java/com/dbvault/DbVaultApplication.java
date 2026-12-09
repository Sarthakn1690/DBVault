package com.dbvault;

import com.dbvault.cli.DbVaultCommand;
import com.dbvault.core.exception.ConfigurationException;
import com.dbvault.core.exception.DbVaultException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import picocli.CommandLine;

import java.io.PrintWriter;

/**
 * CLI application entry point for DBVault.
 */
public final class DbVaultApplication {

    private static final Logger log = LoggerFactory.getLogger(DbVaultApplication.class);

    public static final int EXIT_OK = 0;
    public static final int EXIT_ERROR = 1;
    public static final int EXIT_USAGE_OR_CONFIG = 2;

    private DbVaultApplication() {
    }

    public static void main(String[] args) {
        int exitCode = execute(args, new PrintWriter(System.out, true), new PrintWriter(System.err, true));
        System.exit(exitCode);
    }

    public static int execute(String[] args, PrintWriter out, PrintWriter err) {
        CommandLine cmd = new CommandLine(new DbVaultCommand())
                .setOut(out)
                .setErr(err)
                .setExecutionExceptionHandler((ex, commandLine, parseResult) -> {
                    if (ex instanceof ConfigurationException) {
                        err.println("Configuration error: " + ex.getMessage());
                        log.error("Configuration error", ex);
                        return EXIT_USAGE_OR_CONFIG;
                    }
                    if (ex instanceof DbVaultException) {
                        err.println("Error: " + ex.getMessage());
                        log.error("Operation failed", ex);
                        return EXIT_ERROR;
                    }
                    err.println("Unexpected error: " + ex.getMessage());
                    log.error("Unexpected failure", ex);
                    return EXIT_ERROR;
                });
        return cmd.execute(args);
    }
}
