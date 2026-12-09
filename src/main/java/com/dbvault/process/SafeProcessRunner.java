package com.dbvault.process;

import com.dbvault.core.exception.ProcessExecutionException;
import com.dbvault.core.spi.ProcessResult;
import com.dbvault.core.spi.ProcessRunner;
import com.dbvault.core.spi.ProcessSpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.UserPrincipal;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Hardened {@link ProcessRunner} backed by {@link ProcessBuilder} with:
 * <ul>
 *   <li>No shell interpolation (explicit argument vector)</li>
 *   <li>Environment-based secret passing and output/command redaction</li>
 *   <li>Restricted-permission ephemeral credential file creation and guaranteed cleanup</li>
 *   <li>Concurrent stdout/stderr/stdin streaming using Java 21 virtual threads to prevent pipe deadlocks</li>
 *   <li>Configurable timeouts, shutdown hooks, and descendant process tree termination</li>
 * </ul>
 */
public final class SafeProcessRunner implements ProcessRunner {

    private static final Logger log = LoggerFactory.getLogger(SafeProcessRunner.class);

    private static final int STREAM_BUFFER_SIZE = 65_536;
    private static final int DEFAULT_MAX_CAPTURE_BYTES = 8 * 1024 * 1024;
    private static final int ERROR_SNIPPET_LIMIT = 2_000;
    private static final Duration STREAM_JOIN_TIMEOUT = Duration.ofSeconds(5);

    private final int maxCaptureBytes;

    public SafeProcessRunner() {
        this(DEFAULT_MAX_CAPTURE_BYTES);
    }

    public SafeProcessRunner(int maxCaptureBytes) {
        if (maxCaptureBytes <= 0) {
            throw new IllegalArgumentException("maxCaptureBytes must be positive");
        }
        this.maxCaptureBytes = maxCaptureBytes;
    }

    @Override
    public ProcessResult runCapture(ProcessSpec spec) {
        Objects.requireNonNull(spec, "spec must not be null");
        ByteArrayOutputStream stdoutBuf = new ByteArrayOutputStream();
        ProcessResult result = executeInternal(spec, stdoutBuf, null, true);
        return result;
    }

    @Override
    public ProcessResult runStreamOutput(ProcessSpec spec, OutputStream stdoutSink) {
        Objects.requireNonNull(spec, "spec must not be null");
        Objects.requireNonNull(stdoutSink, "stdoutSink must not be null");
        return executeInternal(spec, stdoutSink, null, false);
    }

    @Override
    public ProcessResult runStreamInput(ProcessSpec spec, InputStream stdinSource) {
        Objects.requireNonNull(spec, "spec must not be null");
        Objects.requireNonNull(stdinSource, "stdinSource must not be null");
        ByteArrayOutputStream stdoutBuf = new ByteArrayOutputStream();
        return executeInternal(spec, stdoutBuf, stdinSource, true);
    }

    /**
     * Creates a temporary file restricted to the current OS user (POSIX 0600 or Windows owner-only ACL)
     * for tools such as {@code mysqldump --defaults-extra-file}.
     */
    public static Path createSecureTempFile(String prefix, String suffix, String content) throws IOException {
        Path tempFile = Files.createTempFile(prefix, suffix);
        try {
            restrictFileToCurrentUser(tempFile);
            Files.writeString(tempFile, content, StandardCharsets.UTF_8);
            return tempFile;
        } catch (IOException | RuntimeException ex) {
            Files.deleteIfExists(tempFile);
            throw ex;
        }
    }

    static void restrictFileToCurrentUser(Path path) throws IOException {
        PosixFileAttributeView posix = Files.getFileAttributeView(path, PosixFileAttributeView.class);
        if (posix != null) {
            posix.setPermissions(EnumSet.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE));
            return;
        }
        AclFileAttributeView acl = Files.getFileAttributeView(path, AclFileAttributeView.class);
        if (acl != null) {
            UserPrincipal owner = Files.getOwner(path);
            AclEntry ownerEntry = AclEntry.newBuilder()
                    .setType(AclEntryType.ALLOW)
                    .setPrincipal(owner)
                    .setPermissions(EnumSet.allOf(AclEntryPermission.class))
                    .build();
            acl.setAcl(List.of(ownerEntry));
        }
    }

    private ProcessResult executeInternal(
            ProcessSpec spec,
            OutputStream stdoutTarget,
            InputStream stdinSource,
            boolean captureStdoutAsText
    ) {
        Instant startedAt = Instant.now();
        String redactedCmd = spec.redactedCommandLine();
        log.debug("Starting process: {}", redactedCmd);

        ProcessBuilder builder = new ProcessBuilder(spec.command());
        if (spec.workingDirectory() != null) {
            builder.directory(spec.workingDirectory().toFile());
        }
        if (!spec.environment().isEmpty()) {
            spec.environment().forEach((k, v) -> {
                if (k != null && v != null) {
                    builder.environment().put(k, v);
                }
            });
        }

        Process process = null;
        Thread shutdownHook = null;
        ByteArrayOutputStream stderrBuf = new ByteArrayOutputStream();
        AtomicReference<Throwable> stdoutError = new AtomicReference<>();
        AtomicReference<Throwable> stderrError = new AtomicReference<>();
        AtomicReference<Throwable> stdinError = new AtomicReference<>();

        try {
            process = builder.start();
            Process startedProcess = process;
            shutdownHook = new Thread(() -> {
                terminateProcessTree(startedProcess);
                cleanupEphemeralFiles(spec.ephemeralFilesToCleanup());
            }, "dbvault-proc-shutdown");
            Runtime.getRuntime().addShutdownHook(shutdownHook);

            Thread stdoutThread = Thread.ofVirtual().name("dbvault-stdout").start(() -> {
                try (InputStream procOut = startedProcess.getInputStream()) {
                    if (captureStdoutAsText) {
                        copyBounded(procOut, (ByteArrayOutputStream) stdoutTarget, maxCaptureBytes);
                    } else {
                        copyStreaming(procOut, stdoutTarget);
                        stdoutTarget.flush();
                    }
                } catch (Throwable t) {
                    stdoutError.set(t);
                    terminateProcessTree(startedProcess);
                }
            });

            Thread stderrThread = Thread.ofVirtual().name("dbvault-stderr").start(() -> {
                try (InputStream procErr = startedProcess.getErrorStream()) {
                    copyBounded(procErr, stderrBuf, maxCaptureBytes);
                } catch (Throwable t) {
                    stderrError.set(t);
                }
            });

            Thread stdinThread = null;
            if (stdinSource != null) {
                stdinThread = Thread.ofVirtual().name("dbvault-stdin").start(() -> {
                    try (OutputStream procIn = startedProcess.getOutputStream()) {
                        copyStreaming(stdinSource, procIn);
                        procIn.flush();
                    } catch (Throwable t) {
                        stdinError.set(t);
                    }
                });
            } else {
                // Close child stdin immediately when no input stream is supplied so utilities never block waiting on stdin.
                try {
                    startedProcess.getOutputStream().close();
                } catch (IOException ignored) {
                }
            }

            boolean finished = startedProcess.waitFor(spec.timeout().toMillis(), TimeUnit.MILLISECONDS);
            if (!finished) {
                terminateProcessTree(startedProcess);
                joinQuietly(stdoutThread);
                joinQuietly(stderrThread);
                joinQuietly(stdinThread);
                String stderrText = redact(stderrBuf.toString(StandardCharsets.UTF_8), spec.sensitiveValues());
                throw new ProcessExecutionException(
                        "Process timed out after " + spec.timeout() + ": " + redactedCmd + formatStderrSuffix(stderrText),
                        -1
                );
            }

            joinQuietly(stdoutThread);
            joinQuietly(stderrThread);
            joinQuietly(stdinThread);

            int exitCode = startedProcess.exitValue();
            String stdoutText = captureStdoutAsText
                    ? redact(((ByteArrayOutputStream) stdoutTarget).toString(StandardCharsets.UTF_8), spec.sensitiveValues())
                    : "";
            String stderrText = redact(stderrBuf.toString(StandardCharsets.UTF_8), spec.sensitiveValues());

            if (stdoutError.get() != null) {
                throw new ProcessExecutionException(
                        "Failed while streaming process output for [" + redactedCmd + "]: " + stdoutError.get().getMessage(),
                        exitCode,
                        stdoutError.get()
                );
            }
            if (stderrError.get() != null) {
                throw new ProcessExecutionException(
                        "Failed while reading process error stream for [" + redactedCmd + "]: " + stderrError.get().getMessage(),
                        exitCode,
                        stderrError.get()
                );
            }
            if (exitCode != 0) {
                throw new ProcessExecutionException(
                        "Process exited with code " + exitCode + ": " + redactedCmd + formatStderrSuffix(stderrText),
                        exitCode
                );
            }
            if (stdinError.get() != null) {
                throw new ProcessExecutionException(
                        "Failed while streaming input to process [" + redactedCmd + "]: " + stdinError.get().getMessage(),
                        exitCode,
                        stdinError.get()
                );
            }

            Duration elapsed = Duration.between(startedAt, Instant.now());
            log.debug("Process completed in {} ms (exitCode=0): {}", elapsed.toMillis(), redactedCmd);
            return new ProcessResult(exitCode, stdoutText, stderrText, elapsed);

        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            if (process != null) {
                terminateProcessTree(process);
            }
            throw new ProcessExecutionException("Process execution interrupted: " + redactedCmd, -1, ex);
        } catch (IOException ex) {
            throw new ProcessExecutionException(
                    "Failed to start process [" + redactedCmd + "]: " + redact(ex.getMessage(), spec.sensitiveValues()),
                    -1,
                    ex
            );
        } finally {
            if (shutdownHook != null) {
                try {
                    Runtime.getRuntime().removeShutdownHook(shutdownHook);
                } catch (IllegalStateException ignored) {
                    // JVM is already shutting down
                }
            }
            if (process != null && process.isAlive()) {
                terminateProcessTree(process);
            }
            cleanupEphemeralFiles(spec.ephemeralFilesToCleanup());
        }
    }

    private static void copyStreaming(InputStream source, OutputStream sink) throws IOException {
        byte[] buffer = new byte[STREAM_BUFFER_SIZE];
        int read;
        while ((read = source.read(buffer)) != -1) {
            sink.write(buffer, 0, read);
        }
    }

    private static void copyBounded(InputStream source, ByteArrayOutputStream sink, int maxBytes) throws IOException {
        byte[] buffer = new byte[STREAM_BUFFER_SIZE];
        int read;
        while ((read = source.read(buffer)) != -1) {
            int remaining = maxBytes - sink.size();
            if (remaining > 0) {
                sink.write(buffer, 0, Math.min(read, remaining));
            }
        }
    }

    private static void joinQuietly(Thread thread) {
        if (thread == null) {
            return;
        }
        try {
            thread.join(STREAM_JOIN_TIMEOUT);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    static void terminateProcessTree(Process process) {
        if (process == null) {
            return;
        }
        List<ProcessHandle> descendants = List.of();
        try {
            descendants = process.descendants().toList();
            for (ProcessHandle descendant : descendants) {
                descendant.destroyForcibly();
            }
        } catch (Exception ex) {
            log.debug("Failed terminating descendant processes for pid {}", process.pid(), ex);
        }
        try {
            process.destroyForcibly();
            process.waitFor(2, TimeUnit.SECONDS);
            for (ProcessHandle descendant : descendants) {
                try {
                    descendant.onExit().get(500, TimeUnit.MILLISECONDS);
                } catch (Exception ignored) {
                }
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } catch (Exception ex) {
            log.debug("Failed waiting on terminated process pid {}", process.pid(), ex);
        }
    }

    private static void cleanupEphemeralFiles(List<Path> files) {
        if (files == null || files.isEmpty()) {
            return;
        }
        for (Path file : files) {
            if (file == null) {
                continue;
            }
            boolean deleted = false;
            IOException lastError = null;
            for (int attempt = 0; attempt < 3 && !deleted; attempt++) {
                try {
                    deleted = Files.deleteIfExists(file) || !Files.exists(file);
                } catch (IOException ex) {
                    lastError = ex;
                    try {
                        Thread.sleep(50);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
            if (!deleted && lastError != null) {
                file.toFile().deleteOnExit();
                log.warn("Failed to delete ephemeral credential file {}: {}", file, lastError.getMessage());
            }
        }
    }

    static String redact(String text, Set<String> sensitiveValues) {
        if (text == null || text.isEmpty() || sensitiveValues == null || sensitiveValues.isEmpty()) {
            return text == null ? "" : text;
        }
        String sanitized = text;
        for (String secret : sensitiveValues) {
            if (secret != null && !secret.isEmpty()) {
                sanitized = sanitized.replace(secret, "******");
            }
        }
        return sanitized;
    }

    private static String formatStderrSuffix(String stderrText) {
        if (stderrText == null || stderrText.isBlank()) {
            return "";
        }
        String trimmed = stderrText.strip();
        if (trimmed.length() > ERROR_SNIPPET_LIMIT) {
            trimmed = trimmed.substring(0, ERROR_SNIPPET_LIMIT) + "...(truncated)";
        }
        return " | stderr: " + trimmed;
    }
}
