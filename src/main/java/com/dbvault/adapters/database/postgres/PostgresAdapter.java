package com.dbvault.adapters.database.postgres;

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

import java.io.InputStream;
import java.io.OutputStream;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Native PostgreSQL adapter using {@code pg_dump} with support for both
 * PostgreSQL custom archive ({@link BackupFormat#PG_CUSTOM}) and plain SQL ({@link BackupFormat#SQL_PLAIN}).
 * Credentials are passed exclusively through the {@code PGPASSWORD} environment variable.
 */
public final class PostgresAdapter implements DatabaseAdapter {

    private static final DatabaseCapabilities CAPABILITIES = new DatabaseCapabilities(
            DatabaseType.POSTGRESQL,
            Set.of(BackupFormat.PG_CUSTOM, BackupFormat.SQL_PLAIN),
            BackupFormat.PG_CUSTOM,
            true,
            true,
            true,
            "pg_dump",
            "pg_restore"
    );

    private static final Duration DEFAULT_TIMEOUT = Duration.ofHours(2);

    @Override
    public DatabaseType supportedType() {
        return DatabaseType.POSTGRESQL;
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
            diagnostics.append("pg_dump unavailable: ").append(dumpProbe.errorMessage());
        }
        if (!restoreProbe.available()) {
            if (!diagnostics.isEmpty()) {
                diagnostics.append("; ");
            }
            diagnostics.append("pg_restore unavailable: ").append(restoreProbe.errorMessage());
        }

        return new ToolCheckResult(
                DatabaseType.POSTGRESQL,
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

        if (target.type() != DatabaseType.POSTGRESQL) {
            throw new DatabaseAdapterException("PostgresAdapter cannot back up target of type " + target.type());
        }
        BackupFormat effectiveFormat = format != null ? format : CAPABILITIES.defaultFormat();
        if (!CAPABILITIES.supportedFormats().contains(effectiveFormat)) {
            throw new DatabaseAdapterException("Unsupported PostgreSQL backup format: " + effectiveFormat);
        }

        String dumpExe = ToolLocator.resolveExecutable(target.backupToolPath(), CAPABILITIES.backupBinaryName());
        List<String> command = buildBackupCommand(dumpExe, effectiveFormat, target);

        Map<String, String> env = new HashMap<>();
        Set<String> sensitiveValues = new HashSet<>();
        if (target.password() != null && !target.password().isEmpty()) {
            env.put("PGPASSWORD", target.password());
            sensitiveValues.add(target.password());
        }
        String sslMode = target.options().get("sslMode");
        if (sslMode != null && !sslMode.isBlank()) {
            env.put("PGSSLMODE", sslMode.trim());
        }

        Duration timeout = parseTimeout(target.options());
        ProcessSpec spec = new ProcessSpec(
                command,
                env,
                null,
                timeout,
                sensitiveValues,
                List.of()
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

        if (target.type() != DatabaseType.POSTGRESQL) {
            throw new DatabaseAdapterException("PostgresAdapter cannot restore into target of type " + target.type());
        }
        BackupFormat effectiveFormat = format != null ? format : CAPABILITIES.defaultFormat();
        if (!CAPABILITIES.supportedFormats().contains(effectiveFormat)) {
            throw new DatabaseAdapterException("Unsupported PostgreSQL restore format: " + effectiveFormat);
        }

        List<String> command = buildRestoreCommand(effectiveFormat, target, effectiveOptions);
        Map<String, String> env = new HashMap<>();
        Set<String> sensitiveValues = new HashSet<>();
        if (target.password() != null && !target.password().isEmpty()) {
            env.put("PGPASSWORD", target.password());
            sensitiveValues.add(target.password());
        }
        String sslMode = target.options().get("sslMode");
        if (sslMode != null && !sslMode.isBlank()) {
            env.put("PGSSLMODE", sslMode.trim());
        }

        Duration timeout = parseTimeout(target.options());
        ProcessSpec spec = new ProcessSpec(
                command,
                env,
                null,
                timeout,
                sensitiveValues,
                List.of()
        );
        processRunner.runStreamInput(spec, dumpInput);
    }

    List<String> buildRestoreCommand(BackupFormat format, DatabaseTarget target, RestoreOptions options) {
        List<String> cmd = new ArrayList<>();
        if (format == BackupFormat.PG_CUSTOM) {
            String pgRestoreExe = ToolLocator.resolveExecutable(target.restoreToolPath(), CAPABILITIES.restoreBinaryName());
            cmd.add(pgRestoreExe);
            cmd.add("--host=" + target.host());
            cmd.add("--port=" + target.port());
            if (target.username() != null && !target.username().isBlank()) {
                cmd.add("--username=" + target.username());
            }
            cmd.add("--no-password");
            if (options.dropExisting()) {
                cmd.add("--clean");
                cmd.add("--if-exists");
            }
            if (Boolean.parseBoolean(target.options().getOrDefault("noOwner", "false"))) {
                cmd.add("--no-owner");
            }
            if (Boolean.parseBoolean(target.options().getOrDefault("noPrivileges", "false"))) {
                cmd.add("--no-privileges");
            }
            cmd.add("--dbname=" + target.database());
        } else {
            String psqlExe = ToolLocator.resolveExecutable(target.options().get("psqlPath"), "psql");
            cmd.add(psqlExe);
            cmd.add("--host=" + target.host());
            cmd.add("--port=" + target.port());
            if (target.username() != null && !target.username().isBlank()) {
                cmd.add("--username=" + target.username());
            }
            cmd.add("--no-password");
            cmd.add("-v");
            cmd.add("ON_ERROR_STOP=1");
            cmd.add("--dbname=" + target.database());
        }
        return cmd;
    }

    List<String> buildBackupCommand(String dumpExe, BackupFormat format, DatabaseTarget target) {
        List<String> cmd = new ArrayList<>();
        cmd.add(dumpExe);
        cmd.add("--host=" + target.host());
        cmd.add("--port=" + target.port());
        if (target.username() != null && !target.username().isBlank()) {
            cmd.add("--username=" + target.username());
        }
        cmd.add("--no-password");

        if (format == BackupFormat.PG_CUSTOM) {
            cmd.add("--format=custom");
            // Leave outer GZIP compression to DBVault unless explicitly overridden.
            String compressLevel = target.options().getOrDefault("pgCompressLevel", "0");
            cmd.add("--compress=" + compressLevel.trim());
        } else {
            cmd.add("--format=plain");
            if (Boolean.parseBoolean(target.options().getOrDefault("clean", "true"))) {
                cmd.add("--clean");
                cmd.add("--if-exists");
            }
        }

        if (Boolean.parseBoolean(target.options().getOrDefault("noOwner", "false"))) {
            cmd.add("--no-owner");
        }
        if (Boolean.parseBoolean(target.options().getOrDefault("noPrivileges", "false"))) {
            cmd.add("--no-privileges");
        }
        String schema = target.options().get("schema");
        if (schema != null && !schema.isBlank()) {
            cmd.add("--schema=" + schema.trim());
        }

        cmd.add("--dbname=" + target.database());
        return cmd;
    }

    private static Duration parseTimeout(Map<String, String> options) {
        String raw = options.get("timeoutSeconds");
        if (raw == null || raw.isBlank()) {
            return DEFAULT_TIMEOUT;
        }
        try {
            return Duration.ofSeconds(Long.parseLong(raw.trim()));
        } catch (NumberFormatException ex) {
            throw new DatabaseAdapterException("Invalid PostgreSQL timeoutSeconds option: " + raw, ex);
        }
    }
}
