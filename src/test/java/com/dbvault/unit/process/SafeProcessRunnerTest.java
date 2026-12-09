package com.dbvault.unit.process;

import com.dbvault.core.exception.ProcessExecutionException;
import com.dbvault.core.spi.ProcessResult;
import com.dbvault.core.spi.ProcessSpec;
import com.dbvault.process.SafeProcessRunner;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SafeProcessRunnerTest {

    private final SafeProcessRunner runner = new SafeProcessRunner();

    @TempDir
    Path tempDir;

    @Test
    void passesEnvCredentialsAndCleansUpEphemeralFilesOnSuccess() throws Exception {
        Path secretFile = SafeProcessRunner.createSecureTempFile("dbvault-test-", ".cnf", "password=TopSecretValue\n");
        assertThat(Files.exists(secretFile)).isTrue();

        ProcessSpec spec = new ProcessSpec(
                javaChildCmd("env-and-file", secretFile.toString()),
                Map.of("DB_SECRET_ENV", "EnvPass123!"),
                tempDir,
                Duration.ofSeconds(10),
                Set.of("EnvPass123!", "TopSecretValue"),
                List.of(secretFile)
        );

        ProcessResult result = runner.runCapture(spec);

        assertThat(result.isSuccess()).isTrue();
        // Secrets must be redacted from captured output as well
        assertThat(result.stdoutText()).doesNotContain("EnvPass123!").contains("******");
        assertThat(result.stdoutText()).contains("fileExists=true");
        assertThat(Files.exists(secretFile)).isFalse();
    }

    @Test
    void cleansUpEphemeralFilesAndRedactsStderrOnNonZeroExit() throws Exception {
        Path secretFile = SafeProcessRunner.createSecureTempFile("dbvault-fail-", ".cnf", "secret=LeakMeNot\n");

        ProcessSpec spec = new ProcessSpec(
                javaChildCmd("fail-with-secret", "--pass=LeakMeNot"),
                Map.of(),
                tempDir,
                Duration.ofSeconds(10),
                Set.of("LeakMeNot"),
                List.of(secretFile)
        );

        assertThatThrownBy(() -> runner.runCapture(spec))
                .isInstanceOf(ProcessExecutionException.class)
                .satisfies(ex -> {
                    ProcessExecutionException pex = (ProcessExecutionException) ex;
                    assertThat(pex.getExitCode()).isEqualTo(7);
                    assertThat(pex.getMessage())
                            .doesNotContain("LeakMeNot")
                            .contains("******")
                            .contains("exitCode=7".replace("exitCode=", "code "));
                });

        assertThat(Files.exists(secretFile)).isFalse();
    }

    @Test
    void drainsLargeConcurrentStdoutAndStderrWithoutDeadlock() {
        ByteArrayOutputStream streamedOut = new ByteArrayOutputStream();
        ProcessSpec spec = new ProcessSpec(
                javaChildCmd("flood-streams"),
                Map.of(),
                tempDir,
                Duration.ofSeconds(15),
                Set.of(),
                List.of()
        );

        ProcessResult result = runner.runStreamOutput(spec, streamedOut);

        assertThat(result.isSuccess()).isTrue();
        // Child writes 300KB to stdout and 300KB to stderr concurrently
        assertThat(streamedOut.size()).isGreaterThanOrEqualTo(300_000);
        assertThat(result.stderrText().length()).isGreaterThanOrEqualTo(300_000);
    }

    @Test
    void streamsStdinToChildProcessAndClosesEofCleanly() {
        byte[] payload = "CREATE TABLE test(id INT);\nINSERT INTO test VALUES (1);\n".repeat(200)
                .getBytes(StandardCharsets.UTF_8);

        ProcessSpec spec = new ProcessSpec(
                javaChildCmd("echo-stdin"),
                Map.of(),
                tempDir,
                Duration.ofSeconds(10),
                Set.of(),
                List.of()
        );

        ProcessResult result = runner.runStreamInput(spec, new ByteArrayInputStream(payload));

        assertThat(result.isSuccess()).isTrue();
        assertThat(result.stdoutText()).isEqualTo("bytes=" + payload.length);
    }

    @Test
    void enforcesTimeoutAndTerminatesProcessTree() throws Exception {
        Path pidFile = tempDir.resolve("grandchild.pid");

        ProcessSpec spec = new ProcessSpec(
                javaChildCmd("spawn-and-sleep", pidFile.toString()),
                Map.of(),
                tempDir,
                Duration.ofMillis(700),
                Set.of(),
                List.of()
        );

        assertThatThrownBy(() -> runner.runCapture(spec))
                .isInstanceOf(ProcessExecutionException.class)
                .satisfies(ex -> {
                    ProcessExecutionException pex = (ProcessExecutionException) ex;
                    assertThat(pex.getExitCode()).isEqualTo(-1);
                    assertThat(pex.getMessage()).contains("timed out");
                });

        if (Files.exists(pidFile)) {
            long grandchildPid = Long.parseLong(Files.readString(pidFile).trim());
            // Give OS a brief moment to finalize handle cleanup
            Thread.sleep(200);
            assertThat(ProcessHandle.of(grandchildPid).map(ProcessHandle::isAlive).orElse(false)).isFalse();
        }
    }

    @Test
    void throwsProcessExecutionExceptionWhenExecutableNotFound() {
        ProcessSpec spec = new ProcessSpec(
                List.of("nonexistent-dbvault-binary-xyz-123"),
                Map.of(),
                tempDir,
                Duration.ofSeconds(5),
                Set.of(),
                List.of()
        );

        assertThatThrownBy(() -> runner.runCapture(spec))
                .isInstanceOf(ProcessExecutionException.class)
                .satisfies(ex -> assertThat(((ProcessExecutionException) ex).getExitCode()).isEqualTo(-1));
    }

    private static List<String> javaChildCmd(String mode, String... extraArgs) {
        String javaExe = ProcessHandle.current().info().command().orElse("java");
        String classpath = System.getProperty("java.class.path");
        List<String> cmd = new ArrayList<>();
        cmd.add(javaExe);
        cmd.add("-cp");
        cmd.add(classpath);
        cmd.add(TestChild.class.getName());
        cmd.add(mode);
        cmd.addAll(List.of(extraArgs));
        return cmd;
    }

    /**
     * Cross-platform child process helper executed via the test JVM.
     */
    public static final class TestChild {
        public static void main(String[] args) throws Exception {
            String mode = args[0];
            switch (mode) {
                case "env-and-file" -> {
                    Path file = Path.of(args[1]);
                    System.out.println("env=" + System.getenv("DB_SECRET_ENV") + ",fileExists=" + Files.exists(file));
                }
                case "fail-with-secret" -> {
                    System.err.println("Authentication failed using " + args[1]);
                    System.exit(7);
                }
                case "flood-streams" -> {
                    byte[] outChunk = "O".repeat(1024).getBytes(StandardCharsets.UTF_8);
                    byte[] errChunk = "E".repeat(1024).getBytes(StandardCharsets.UTF_8);
                    for (int i = 0; i < 300; i++) {
                        System.out.write(outChunk);
                        System.err.write(errChunk);
                    }
                    System.out.flush();
                    System.err.flush();
                }
                case "echo-stdin" -> {
                    byte[] all = System.in.readAllBytes();
                    System.out.print("bytes=" + all.length);
                }
                case "spawn-and-sleep" -> {
                    Path pidFile = Path.of(args[1]);
                    String javaExe = ProcessHandle.current().info().command().orElse("java");
                    String cp = System.getProperty("java.class.path");
                    Process grandchild = new ProcessBuilder(javaExe, "-cp", cp, TestChild.class.getName(), "sleep")
                            .start();
                    Files.writeString(pidFile, Long.toString(grandchild.pid()));
                    Thread.sleep(30_000);
                }
                case "sleep" -> Thread.sleep(30_000);
                default -> System.exit(99);
            }
        }
    }
}
