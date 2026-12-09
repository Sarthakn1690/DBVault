package com.dbvault.core.spi;

import java.time.Duration;

/**
 * Captured outcome of a native process execution.
 */
public record ProcessResult(
        int exitCode,
        String stdoutText,
        String stderrText,
        Duration elapsed
) {
    public boolean isSuccess() {
        return exitCode == 0;
    }
}
