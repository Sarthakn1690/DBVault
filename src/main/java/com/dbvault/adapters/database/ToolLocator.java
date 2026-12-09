package com.dbvault.adapters.database;

import com.dbvault.core.exception.ProcessExecutionException;
import com.dbvault.core.spi.ProcessResult;
import com.dbvault.core.spi.ProcessRunner;
import com.dbvault.core.spi.ProcessSpec;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Resolves native database CLI binaries across Windows and POSIX environments and checks tool versions.
 */
public final class ToolLocator {

    private static final boolean IS_WINDOWS =
            System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");

    private ToolLocator() {
    }

    public static String resolveExecutable(String configuredPath, String defaultBinaryName) {
        return resolveExecutable(configuredPath, defaultBinaryName, System.getenv("PATH"));
    }

    public static String resolveExecutable(String configuredPath, String defaultBinaryName, String pathEnv) {
        if (configuredPath != null && !configuredPath.isBlank()) {
            return configuredPath.trim();
        }
        if (pathEnv == null || pathEnv.isBlank()) {
            return defaultBinaryName;
        }
        List<String> candidates = IS_WINDOWS
                ? List.of(
                        defaultBinaryName + ".exe",
                        defaultBinaryName + ".cmd",
                        defaultBinaryName + ".bat",
                        defaultBinaryName
                )
                : List.of(defaultBinaryName);

        String[] dirs = pathEnv.split(File.pathSeparator);
        for (String dir : dirs) {
            if (dir == null || dir.isBlank()) {
                continue;
            }
            Path dirPath = Path.of(dir.trim());
            for (String candidate : candidates) {
                Path full = dirPath.resolve(candidate);
                if (Files.isRegularFile(full) && (IS_WINDOWS || Files.isExecutable(full))) {
                    return full.toString();
                }
            }
        }
        return defaultBinaryName;
    }

    public static ToolProbe probeVersion(String executable, ProcessRunner runner) {
        try {
            ProcessSpec spec = new ProcessSpec(
                    List.of(executable, "--version"),
                    Map.of(),
                    null,
                    Duration.ofSeconds(10),
                    Set.of(),
                    List.of()
            );
            ProcessResult result = runner.runCapture(spec);
            String version = firstNonBlankLine(result.stdoutText());
            if (version.isEmpty()) {
                version = firstNonBlankLine(result.stderrText());
            }
            return new ToolProbe(true, executable, version, null);
        } catch (ProcessExecutionException ex) {
            return new ToolProbe(false, executable, "", ex.getMessage());
        }
    }

    private static String firstNonBlankLine(String text) {
        if (text == null || text.isBlank()) {
            return "";
        }
        return text.lines()
                .map(String::trim)
                .filter(line -> !line.isEmpty())
                .findFirst()
                .orElse("");
    }

    public record ToolProbe(boolean available, String path, String version, String errorMessage) {
    }
}
