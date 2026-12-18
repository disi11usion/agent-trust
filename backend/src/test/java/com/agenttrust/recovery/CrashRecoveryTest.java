package com.agenttrust.recovery;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class CrashRecoveryTest {
    @ParameterizedTest
    @EnumSource(CrashPoint.class)
    void recoverFromAbruptExit(CrashPoint point, @TempDir Path work) throws Exception {
        var pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        var signer = Files.createDirectory(work.resolve("signer"));
        var verifier = Files.createDirectory(work.resolve("verifier"));
        Files.write(signer.resolve("platform.pk8"), pair.getPrivate().getEncoded());
        Files.write(signer.resolve("platform.pub"), pair.getPublic().getEncoded());
        Files.write(verifier.resolve("platform.pub"), pair.getPublic().getEncoded());

        var owner = UUID.randomUUID().toString();
        run(work, point, owner, "crash", point.exitCode());
        run(work, point, owner, "inspect", 0);
        if (point.payment()) run(work, point, owner, "retry", 0);
    }

    private static void run(Path work, CrashPoint point, String owner, String mode, int expected) throws Exception {
        var java = Path.of(System.getProperty("java.home"), "bin", "java");
        var classpath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        var log = work.resolve(mode + ".log");
        var process = new ProcessBuilder(
                        java.toString(),
                        "-cp",
                        classpath,
                        RecoveryProcess.class.getName(),
                        work.toString(),
                        point.name(),
                        owner,
                        mode)
                .redirectErrorStream(true)
                .redirectOutput(log.toFile())
                .start();
        try {
            assertThat(process.waitFor(60, TimeUnit.SECONDS))
                    .as("%s %s timed out", point, mode)
                    .isTrue();
            var output = Files.readString(log);
            assertThat(process.exitValue()).as("%s %s%n%s", point, mode, output).isEqualTo(expected);
            output.lines().filter(line -> line.startsWith("RECOVERY-19 ")).forEach(System.out::println);
        } finally {
            if (process.isAlive()) process.destroyForcibly().waitFor();
        }
    }
}
