package com.dbvault.adapters.database.mongodb;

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
 * Native MongoDB adapter using {@code mongodump --archive} for streaming BSON archive backups.
 * Credentials are passed through a restricted-permission ephemeral YAML {@code --config} file
 * rather than command-line {@code --password} or {@code --uri} arguments.
 */
public final class MongoDbAdapter implements DatabaseAdapter {

    private static final DatabaseCapabilities CAPABILITIES = new DatabaseCapabilities(
            DatabaseType.MONGODB,
            Set.of(BackupFormat.MONGODB_ARCHIVE),
            BackupFormat.MONGODB_ARCHIVE,
            true,
            true,
            true,
            "mongodump",
            "mongorestore"
    );

    private static final Duration DEFAULT_TIMEOUT = Duration.ofHours(2);

    @Override
    public DatabaseType supportedType() {
        return DatabaseType.MONGODB;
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
            diagnostics.append("mongodump unavailable: ").append(dumpProbe.errorMessage());
        }
        if (!restoreProbe.available()) {
            if (!diagnostics.isEmpty()) {
                diagnostics.append("; ");
            }
            diagnostics.append("mongorestore unavailable: ").append(restoreProbe.errorMessage());
        }

        return new ToolCheckResult(
                DatabaseType.MONGODB,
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

        if (target.type() != DatabaseType.MONGODB) {
            throw new DatabaseAdapterException("MongoDbAdapter cannot back up target of type " + target.type());
        }
        BackupFormat effectiveFormat = format != null ? format : CAPABILITIES.defaultFormat();
        if (!CAPABILITIES.supportedFormats().contains(effectiveFormat)) {
            throw new DatabaseAdapterException("Unsupported MongoDB backup format: " + effectiveFormat);
        }

        String dumpExe = ToolLocator.resolveExecutable(target.backupToolPath(), CAPABILITIES.backupBinaryName());
        List<Path> ephemeralFiles = new ArrayList<>();
        Path configFile = createPasswordConfigIfPresent(target);
        if (configFile != null) {
            ephemeralFiles.add(configFile);
        }

        List<String> command = buildBackupCommand(dumpExe, configFile, target);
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
                ephemeralFiles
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

        if (target.type() != DatabaseType.MONGODB) {
            throw new DatabaseAdapterException("MongoDbAdapter cannot restore into target of type " + target.type());
        }
        BackupFormat effectiveFormat = format != null ? format : CAPABILITIES.defaultFormat();
        if (!CAPABILITIES.supportedFormats().contains(effectiveFormat)) {
            throw new DatabaseAdapterException("Unsupported MongoDB restore format: " + effectiveFormat);
        }

        String restoreExe = ToolLocator.resolveExecutable(target.restoreToolPath(), CAPABILITIES.restoreBinaryName());
        List<Path> ephemeralFiles = new ArrayList<>();
        Path configFile = createPasswordConfigIfPresent(target);
        if (configFile != null) {
            ephemeralFiles.add(configFile);
        }

        List<String> command = buildRestoreCommand(restoreExe, configFile, target, effectiveOptions);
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
                ephemeralFiles
        );
        processRunner.runStreamInput(spec, dumpInput);
    }

    List<String> buildRestoreCommand(
            String restoreExe,
            Path passwordConfigFile,
            DatabaseTarget target,
            RestoreOptions options
    ) {
        List<String> cmd = new ArrayList<>();
        cmd.add(restoreExe);
        cmd.add("--host=" + target.host());
        cmd.add("--port=" + target.port());

        if (target.username() != null && !target.username().isBlank()) {
            cmd.add("--username=" + target.username());
            String authSource = target.options().getOrDefault("authSource", "admin");
            if (!authSource.isBlank()) {
                cmd.add("--authenticationDatabase=" + authSource.trim());
            }
        }
        if (passwordConfigFile != null) {
            cmd.add("--config=" + passwordConfigFile.toAbsolutePath());
        }
        if (Boolean.parseBoolean(target.options().getOrDefault("tls", "false"))) {
            cmd.add("--ssl");
        }
        if (options.dropExisting()) {
            cmd.add("--drop");
        }
        String rawSourceDb = options.engineOptions().get("sourceDatabase");
        String sourceDb = (rawSourceDb != null && !rawSourceDb.isBlank()) ? rawSourceDb.trim() : target.database();
        String destDb = target.database();
        if (!sourceDb.equals(destDb)) {
            cmd.add("--nsFrom=" + sourceDb + ".*");
            cmd.add("--nsTo=" + destDb + ".*");
        } else {
            cmd.add("--nsInclude=" + destDb + ".*");
        }
        cmd.add("--archive");
        return cmd;
    }

    List<String> buildBackupCommand(String dumpExe, Path passwordConfigFile, DatabaseTarget target) {
        List<String> cmd = new ArrayList<>();
        cmd.add(dumpExe);
        cmd.add("--host=" + target.host());
        cmd.add("--port=" + target.port());
        cmd.add("--db=" + target.database());

        if (target.username() != null && !target.username().isBlank()) {
            cmd.add("--username=" + target.username());
            String authSource = target.options().getOrDefault("authSource", "admin");
            if (!authSource.isBlank()) {
                cmd.add("--authenticationDatabase=" + authSource.trim());
            }
        }
        if (passwordConfigFile != null) {
            cmd.add("--config=" + passwordConfigFile.toAbsolutePath());
        }

        Map<String, String> opts = target.options();
        if (Boolean.parseBoolean(opts.getOrDefault("oplog", "false"))) {
            cmd.add("--oplog");
        }
        if (Boolean.parseBoolean(opts.getOrDefault("tls", "false"))) {
            cmd.add("--ssl");
        }
        String readPreference = opts.get("readPreference");
        if (readPreference != null && !readPreference.isBlank()) {
            cmd.add("--readPreference=" + readPreference.trim());
        }

        // Write archive stream to stdout so DBVault handles compression and SHA-256 hashing uniformly.
        cmd.add("--archive");
        return cmd;
    }

    private static Path createPasswordConfigIfPresent(DatabaseTarget target) {
        if (target.password() == null || target.password().isEmpty()) {
            return null;
        }
        String escaped = escapeYamlDoubleQuoted(target.password());
        String content = "password: \"" + escaped + "\"\n";
        try {
            return SafeProcessRunner.createSecureTempFile("dbvault-mongo-", ".yaml", content);
        } catch (IOException ex) {
            throw new DatabaseAdapterException("Failed to create ephemeral MongoDB credentials file", ex);
        }
    }

    private static String escapeYamlDoubleQuoted(String value) {
        if (value.indexOf('\n') >= 0 || value.indexOf('\r') >= 0) {
            throw new DatabaseAdapterException("MongoDB password must not contain newline characters");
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
            throw new DatabaseAdapterException("Invalid MongoDB timeoutSeconds option: " + raw, ex);
        }
    }
}
