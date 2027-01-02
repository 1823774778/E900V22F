package cn.tide.tv;

import org.json.JSONObject;
import org.junit.Assume;
import org.junit.Test;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.PublicKey;
import java.security.cert.CertificateFactory;
import java.util.Arrays;

import static org.junit.Assert.*;

public final class TideReleaseTest {
    @Test public void akamsDirectoryAcceptsOnlyUniqueNodeHosts() {
        String source = "export const PROXY_NODES: Partial<DomainNode>[] = [\n"
                + "  { label: \"contribute\", value: \"GH-PROXY.net\" },\n"
                + "  { label: \"contribute\", value: \"127.0.0.1\" },\n"
                + "  { label: \"contribute\", value: \"token@bad.test\" },\n"
                + "  { label: \"contribute\", value: \"bad.test/path\" },\n"
                + "  { label: \"contribute\", value: \"gh-proxy.net\" },\n"
                + "  { label: \"search\", value: \"ghfast.top\" },\n];";
        assertEquals(Arrays.asList("gh-proxy.net", "ghfast.top"), MirrorDirectory.fromSource(source));
        assertTrue(MirrorDirectory.fromSource("<html>error</html>").isEmpty());
        assertThrows(IllegalArgumentException.class, () -> new ReleaseLink("a.example/path"));
        assertEquals("", MirrorDirectory.normalize("example.local"));
    }

    @Test public void liveResultsRankBySpeedThenLatency() {
        java.util.List<String> routes = Arrays.asList("down", "", "slow", "timeout", "low", "high", "fast");
        java.util.Map<String, MirrorDirectory.Measurement> samples = new java.util.HashMap<>();
        samples.put("", new MirrorDirectory.Measurement(100, 2.5));
        MirrorDirectory.fastestFirst(routes, samples);
        assertEquals("", routes.get(0));
        samples.put("low", new MirrorDirectory.Measurement(110, 10.0));
        MirrorDirectory.fastestFirst(routes, samples);
        assertEquals("low", routes.get(0));
        samples.put("high", new MirrorDirectory.Measurement(50, 10.0));
        samples.put("fast", new MirrorDirectory.Measurement(250, 10.004));
        samples.put("slow", new MirrorDirectory.Measurement(10, 0.25));
        samples.put("down", null);
        MirrorDirectory.fastestFirst(routes, samples);
        assertEquals(Arrays.asList("fast", "high", "low", "", "slow", "timeout", "down"), routes);
    }

    @Test public void resumeRequiresTheExactOffsetAndTotal() throws Exception {
        assertEquals(12, ReleaseLink.startOffset(206, "bytes 12-49/50", 38, 12, 50));
        assertEquals(0, ReleaseLink.startOffset(200, null, 50, 12, 50));
        assertThrows(IOException.class, () -> ReleaseLink.startOffset(206, "bytes 0-49/50", 50, 12, 50));
        assertThrows(IOException.class, () -> ReleaseLink.startOffset(206, "bytes 12-49/51", 38, 12, 50));
        assertThrows(IOException.class, () -> ReleaseLink.startOffset(200, null, 38, 12, 50));
    }

    @Test public void localChangesMatchInstalledBuildAndKeepFullText() throws Exception {
        String raw = new JSONObject().put("build", 34).put("version", "1.17.0")
                .put("notes", "- 功能一\n\n- 功能二\n- 功能三\n- 功能四").toString();
        ReleaseNotes notes = ReleaseNotes.read(raw, 34);
        assertEquals("1.17.0", notes.version);
        assertArrayEquals(new String[]{"•  功能一", "•  功能二", "•  功能三"}, notes.preview());
        assertTrue(notes.text.contains("功能四"));
        assertThrows(IOException.class, () -> ReleaseNotes.read(raw, 35));
    }

    @Test public void signedArtifactMatchesTideAndRejectsRollback() throws Exception {
        String path = System.getenv("E900_TEST_OTA");
        Assume.assumeNotNull(path);
        File zip = new File(path);
        int build = Integer.parseInt(System.getenv("SUITE_BUILD"));
        String envelope = new String(Files.readAllBytes(new File(zip.getParentFile(), "tide.json").toPath()),
                StandardCharsets.UTF_8);
        PublicKey key;
        try (FileInputStream input = new FileInputStream(System.getenv("TIDE_CERT"))) {
            key = CertificateFactory.getInstance("X.509").generateCertificate(input).getPublicKey();
        }
        int source = Integer.parseInt(System.getenv().getOrDefault("E900_SOURCE_BUILD", Integer.toString(build - 1)));
        TidePackage target = TidePackage.parse(envelope, source, build, key);
        assertEquals(build, target.build);
        assertEquals(zip.length(), target.size);
        assertFalse(target.notes.trim().isEmpty());
        target.inspect(zip);
        assertThrows(Exception.class, () -> TidePackage.parse(envelope, 40, build, key));
        assertThrows(Exception.class, () -> TidePackage.parse(envelope, build, build, key));
        assertThrows(Exception.class, () -> TidePackage.parse(envelope, build - 1, build + 1, key));
        JSONObject changed = new JSONObject(envelope);
        String payload = changed.getString("payload");
        changed.put("payload", (payload.startsWith("A") ? "B" : "A") + payload.substring(1));
        assertThrows(Exception.class, () -> TidePackage.parse(changed.toString(), build - 1, build, key));
    }
}
