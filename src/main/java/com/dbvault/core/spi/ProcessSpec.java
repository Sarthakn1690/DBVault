package com.dbvault.core.spi;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Specification for executing an external native utility without shell interpolation.
 */
public record ProcessSpec(
        List<String> command,
        Map<String, String> environment,
        Path workingDirectory,
        Duration timeout,
        Set<String> sensitiveValues,
        List<Path> ephemeralFilesToCleanup
) {
    public ProcessSpec {
        if (command == null || command.isEmpty()) {
            throw new IllegalArgumentException("command must not be empty");
        }
        command = List.copyOf(command);
        environment = environment == null ? Map.of() : Map.copyOf(environment);
        timeout = Objects.requireNonNullElse(timeout, Duration.ofMinutes(30));
        if (timeout.isNegative() || timeout.isZero()) {
            throw new IllegalArgumentException("timeout must be positive");
        }
        sensitiveValues = sensitiveValues == null ? Set.of() : Set.copyOf(sensitiveValues);
        ephemeralFilesToCleanup = ephemeralFilesToCleanup == null ? List.of() : List.copyOf(ephemeralFilesToCleanup);
    }

    public String redactedCommandLine() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < command.size(); i++) {
            if (i > 0) {
                sb.append(' ');
            }
            String arg = command.get(i);
            for (String secret : sensitiveValues) {
                if (secret != null && !secret.isEmpty() && arg.contains(secret)) {
                    arg = arg.replace(secret, "******");
                }
            }
            sb.append(arg);
        }
        return sb.toString();
    }
}
