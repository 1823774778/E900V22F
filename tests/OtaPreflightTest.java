package com.e900v22f.suite;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/** Run the exact TV preflight against the signed output, without installing it. */
final class OtaPreflightTest {
    public static void main(String[] args) throws Exception {
        Path file = Paths.get(args[0]);
        long target = Long.parseLong(args[1]);
        String template = new String(Files.readAllBytes(Paths.get("app/src/main/assets/ota/updater-script.in")),
                StandardCharsets.US_ASCII).replace("\r\n", "\n");
        // Synthetic previous build. Real legacy devices use Recovery directly.
        try (InputStream input = Files.newInputStream(file)) {
            String result = OtaPreflight.inspectPackage(input, target - 1, template);
            if (!result.replaceAll("\\s", "").contains(args[2]) || !result.contains("→ " + target + "\n")) {
                throw new AssertionError("TV preflight differs from the signed release");
            }
        }
        try (InputStream input = Files.newInputStream(file)) {
            OtaPreflight.inspectPackage(input, target, template);
            throw new AssertionError("accepted same build");
        } catch (IOException expected) {
            if (!expected.getMessage().contains("suite-build <=")) throw expected;
        }
        System.out.println("TV preflight: signed ZIP format, exact SHA-256 and build gate OK");
    }
}
