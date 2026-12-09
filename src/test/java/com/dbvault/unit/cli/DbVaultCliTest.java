package com.dbvault.unit.cli;

import com.dbvault.DbVaultApplication;
import org.junit.jupiter.api.Test;

import java.io.PrintWriter;
import java.io.StringWriter;

import static org.assertj.core.api.Assertions.assertThat;

class DbVaultCliTest {

    @Test
    void helpPrintsUsageAndRegisteredSubcommands() {
        StringWriter outBuf = new StringWriter();
        StringWriter errBuf = new StringWriter();

        int exitCode = DbVaultApplication.execute(
                new String[]{"--help"},
                new PrintWriter(outBuf, true),
                new PrintWriter(errBuf, true)
        );

        assertThat(exitCode).isEqualTo(DbVaultApplication.EXIT_OK);
        assertThat(outBuf.toString())
                .contains("backup", "restore", "list", "inspect", "verify", "schedule", "config");
    }

    @Test
    void configValidateSucceedsOnExampleYaml() {
        StringWriter outBuf = new StringWriter();
        StringWriter errBuf = new StringWriter();

        int exitCode = DbVaultApplication.execute(
                new String[]{"-c", "config/dbvault.example.yaml", "config", "validate"},
                new PrintWriter(outBuf, true),
                new PrintWriter(errBuf, true)
        );

        assertThat(exitCode).isEqualTo(DbVaultApplication.EXIT_OK);
        assertThat(outBuf.toString()).contains("Configuration valid (3 database target(s), 1 schedule(s)");
        assertThat(errBuf.toString()).isEmpty();
    }

    @Test
    void configValidateReturnsConfigErrorWhenFileMissing() {
        StringWriter outBuf = new StringWriter();
        StringWriter errBuf = new StringWriter();

        int exitCode = DbVaultApplication.execute(
                new String[]{"-c", "does-not-exist.yaml", "config", "validate"},
                new PrintWriter(outBuf, true),
                new PrintWriter(errBuf, true)
        );

        assertThat(exitCode).isEqualTo(DbVaultApplication.EXIT_USAGE_OR_CONFIG);
        assertThat(errBuf.toString()).contains("Configuration error:");
    }
}
