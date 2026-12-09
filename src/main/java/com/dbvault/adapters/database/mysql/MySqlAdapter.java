package com.dbvault.adapters.database.mysql;

import com.dbvault.adapters.database.ToolLocator;
import com.dbvault.core.domain.BackupFormat;
import com.dbvault.core.domain.DatabaseCapabilities;
import com.dbvault.core.domain.DatabaseTarget;
import com.dbvault.core.domain.DatabaseType;
import com.dbvault.core.domain.RestoreOptions;
import com.dbvault.core.domain.ToolCheckResult;
import com.dbvault.core.exception.DatabaseAdapterException;
import com.dbvault.core.spi.DatabaseAdapter;
import com.dbvault.core.spi.ProcessRunner;
import com.dbvault.core.spi.ProcessSpec;
import com.dbvault.process.SafeProcessRunner;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Native MySQL adapter using {@code mysqldump} for consistent streaming backups.
 * Credentials are passed through a restricted-permission ephemeral {@code --defaults-extra-file}
 * rather than command-line flags or {@code MYSQL_PWD}.
 */
public final class MySqlAdapter implements DatabaseAdapter {

    private static final DatabaseCapabilities CAPABILITIES = new DatabaseCapabilities(
            DatabaseType.MYSQL,
            Set.of(BackupFormat.SQL_PLAIN),
            BackupFormat.SQL_PLAIN,
            true,
            false,
            true,
            "mysqldump",
            "mysql"
    );

    private static final Duration DEFAULT_TIMEOUT = Duration.ofHours(2);

    @Override
    public DatabaseType supportedType() {
        return DatabaseType.MYSQL;
    }

    @Override
    public DatabaseCapabilities capabilities() {
        return CAPABILITIES;
    }

    @Override
    public ToolCheckResult verifyTools(DatabaseTarget target, ProcessRunner processRunner) {
        Objects.requireNonNull(processRunner, "processRunner must not be null");
        String dumpExe = ToolLocator.resolveExecutable(
                target != null ? target.backupToolPath() : null,
                CAPABILITIES.backupBinaryName()
        );
        String restoreExe = ToolLocator.resolveExecutable(
                target != null ? target.restoreToolPath() : null,
                CAPABILITIES.restoreBinaryName()
        );

        ToolLocator.ToolProbe dumpProbe = ToolLocator.probeVersion(dumpExe, processRunner);
        ToolLocator.ToolProbe restoreProbe = ToolLocator.probeVersion(restoreExe, processRunner);

        StringBuilder diagnostics = new StringBuilder();
        if (!dumpProbe.available()) {
            diagnostics.append("mysqldump unavailable: ").append(dumpProbe.errorMessage());
        }
        if (!restoreProbe.available()) {
            if (!diagnostics.isEmpty()) {
                diagnostics.append("; ");
            }
            diagnostics.append("mysql unavailable: ").append(restoreProbe.errorMessage());
        }

        return new ToolCheckResult(
                DatabaseType.MYSQL,
                dumpProbe.available(),
                dumpProbe.path(),
                dumpProbe.version(),
                restoreProbe.available(),
                restoreProbe.path(),
                restoreProbe.version(),
                diagnostics.toString()
        );
    }

    @Override
    public void executeBackup(
            DatabaseTarget target,
            BackupFormat format,
            OutputStream dumpOutput,
            ProcessRunner processRunner
    ) {
        Objects.requireNonNull(target, "target must not be null");
        Objects.requireNonNull(dumpOutput, "dumpOutput must not be null");
        Objects.requireNonNull(processRunner, "processRunner must not be null");

        if (target.type() != DatabaseType.MYSQL) {
            throw new DatabaseAdapterException("MySqlAdapter cannot back up target of type " + target.type());
        }
        BackupFormat effectiveFormat = format != null ? format : CAPABILITIES.defaultFormat();
        if (!CAPABILITIES.supportedFormats().contains(effectiveFormat)) {
            throw new DatabaseAdapterException("Unsupported MySQL backup format: " + effectiveFormat);
        }

        String dumpExe = ToolLocator.resolveExecutable(target.backupToolPath(), CAPABILITIES.backupBinaryName());
        Path cnfFile = createMySqlDefaultsFile(target);

        List<String> command = buildBackupCommand(dumpExe, cnfFile, target);
        Set<String> sensitiveValues = new HashSet<>();
        if (target.password() != null && !target.password().isEmpty()) {
            sensitiveValues.add(target.password());
        }

        Duration timeout = parseTimeout(target.options());
        ProcessSpec spec = new ProcessSpec(
                command,
                Map.of(),
                null,
                timeout,
                sensitiveValues,
                List.of(cnfFile)
        );
        processRunner.runStreamOutput(spec, dumpOutput);
    }

    @Override
    public void executeRestore(
            DatabaseTarget target,
            BackupFormat format,
            InputStream dumpInput,
            RestoreOptions options,
            ProcessRunner processRunner
    ) {
        Objects.requireNonNull(target, "target must not be null");
        Objects.requireNonNull(dumpInput, "dumpInput must not be null");
        Objects.requireNonNull(processRunner, "processRunner must not be null");
        RestoreOptions effectiveOptions = options != null ? options : RestoreOptions.safeDefaults();

        if (target.type() != DatabaseType.MYSQL) {
            throw new DatabaseAdapterException("MySqlAdapter cannot restore into target of type " + target.type());
        }
        BackupFormat effectiveFormat = format != null ? format : CAPABILITIES.defaultFormat();
        if (!CAPABILITIES.supportedFormats().contains(effectiveFormat)) {
            throw new DatabaseAdapterException("Unsupported MySQL restore format: " + effectiveFormat);
        }

        String restoreExe = ToolLocator.resolveExecutable(target.restoreToolPath(), CAPABILITIES.restoreBinaryName());
        Path cnfFile = createMySqlDefaultsFile(target);

        List<String> command = buildRestoreCommand(restoreExe, cnfFile, target, effectiveOptions);
        Set<String> sensitiveValues = new HashSet<>();
        if (target.password() != null && !target.password().isEmpty()) {
            sensitiveValues.add(target.password());
        }

        Duration timeout = parseTimeout(target.options());
        ProcessSpec spec = new ProcessSpec(
                command,
                Map.of(),
                null,
                timeout,
                sensitiveValues,
                List.of(cnfFile)
        );
        processRunner.runStreamInput(spec, dumpInput);
    }

    List<String> buildRestoreCommand(
            String restoreExe,
            Path defaultsExtraFile,
            DatabaseTarget target,
            RestoreOptions options
    ) {
        List<String> cmd = new ArrayList<>();
        cmd.add(restoreExe);
        cmd.add("--defaults-extra-file=" + defaultsExtraFile.toAbsolutePath());
        cmd.add("--host=" + target.host());
        cmd.add("--port=" + target.port());

        String sslMode = target.options().get("sslMode");
        if (sslMode != null && !sslMode.isBlank()) {
            cmd.add("--ssl-mode=" + sslMode.trim());
        }
        cmd.add(target.database());
        return cmd;
    }

    List<String> buildBackupCommand(String dumpExe, Path defaultsExtraFile, DatabaseTarget target) {
        List<String> cmd = new ArrayList<>();
        cmd.add(dumpExe);
        // mysqldump requires --defaults-extra-file to appear immediately after the executable name.
        cmd.add("--defaults-extra-file=" + defaultsExtraFile.toAbsolutePath());
        cmd.add("--host=" + target.host());
        cmd.add("--port=" + target.port());

        Map<String, String> opts = target.options();
        if (Boolean.parseBoolean(opts.getOrDefault("singleTransaction", "true"))) {
            cmd.add("--single-transaction");
        }
        cmd.add("--quick");
        if (Boolean.parseBoolean(opts.getOrDefault("routines", "true"))) {
            cmd.add("--routines");
        }
        if (Boolean.parseBoolean(opts.getOrDefault("triggers", "true"))) {
            cmd.add("--triggers");
        }
        if (Boolean.parseBoolean(opts.getOrDefault("events", "true"))) {
            cmd.add("--events");
        }
        if (Boolean.parseBoolean(opts.getOrDefault("addDropTable", "true"))) {
            cmd.add("--add-drop-table");
        }
        if (Boolean.parseBoolean(opts.getOrDefault("noTablespaces", "true"))) {
            cmd.add("--no-tablespaces");
        }
        String sslMode = opts.get("sslMode");
        if (sslMode != null && !sslMode.isBlank()) {
            cmd.add("--ssl-mode=" + sslMode.trim());
        }
        String gtidPurged = opts.get("setGtidPurged");
        if (gtidPurged != null && !gtidPurged.isBlank()) {
            cmd.add("--set-gtid-purged=" + gtidPurged.trim());
        }
        cmd.add(target.database());
        return cmd;
    }

    private static Path createMySqlDefaultsFile(DatabaseTarget target) {
        StringBuilder ini = new StringBuilder("[client]\n");
        if (target.username() != null && !target.username().isBlank()) {
            ini.append("user=\"").append(escapeOptionValue(target.username())).append("\"\n");
        }
        if (target.password() != null && !target.password().isEmpty()) {
            ini.append("password=\"").append(escapeOptionValue(target.password())).append("\"\n");
        }
        try {
            return SafeProcessRunner.createSecureTempFile("dbvault-mysql-", ".cnf", ini.toString());
        } catch (IOException ex) {
            throw new DatabaseAdapterException("Failed to create ephemeral MySQL credentials file", ex);
        }
    }

    private static String escapeOptionValue(String value) {
        if (value.indexOf('\n') >= 0 || value.indexOf('\r') >= 0) {
            throw new DatabaseAdapterException("MySQL credential values must not contain newline characters");
        }
        return value
                .replace("\\", "\\\\")
                .replace("\"", "\\\"");
    }

    private static Duration parseTimeout(Map<String, String> options) {
        String raw = options.get("timeoutSeconds");
        if (raw == null || raw.isBlank()) {
            return DEFAULT_TIMEOUT;
        }
        try {
            return Duration.ofSeconds(Long.parseLong(raw.trim()));
        } catch (NumberFormatException ex) {
            throw new DatabaseAdapterException("Invalid MySQL timeoutSeconds option: " + raw, ex);
        }
    }
}
