package cn.tide.tv;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.util.Base64;
import java.util.Properties;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Only the signed ticket supplies the target and size. Addresses are always built locally. */
final class TidePackage {
    static final String NAME = "E900V22F-Suite-OTA.zip";
    static final String CHANNEL = "fh8188-v1";
    static final String DEVICE = "p291_iptv";
    static final String FINGERPRINT = "S905L3S/p291_iptv/p291_iptv:9/PPR1/11.356350.01:userdebug/test-keys";
    static final String RECOVERY = "84deec9059f1d322107acbfa575516d3c865340f34310bd037dff3bbe7eb6c9e";
    static final File TRUST = new File("/system/etc/security/otacerts.zip");
    private static final String CERT = "5064ab1c9e30775ec60b0d879619f3270b657ca0b7cdb826400f45363ca33232";
    private static final String BOOT = "4bc4bf6e684bd83b6274db25015c2ae8c70f7f9d69afa33f796556a5685b3c09";
    private static final String META = "META-INF/com/android/metadata";
    private static final String ENGINE = "META-INF/com/google/android/update-binary";
    private static final String PREFIX = "TIDE-FW/1\n";
    private final PublicKey authority;
    final int build;
    final long size;
    final String hash, version, notes;

    private TidePackage(JSONObject info, int installed, int expected, PublicKey authority) throws Exception {
        this.authority = authority;
        build = info.getInt("build");
        size = info.getLong("size");
        hash = info.getString("sha256");
        version = info.getString("version");
        notes = info.getString("notes");
        require(build == expected && build > installed && build >= 34 && build <= 2100000000);
        require(size > 0 && size <= 1073741824L && hash.matches("[0-9a-f]{64}"));
        require(version.matches("[0-9]{1,5}\\.[0-9]{1,5}\\.[0-9]{1,5}") && !notes.trim().isEmpty() && notes.length() <= 2400);
        require(DEVICE.equals(info.getString("device")) && CHANNEL.equals(info.getString("channel"))
                && RECOVERY.equals(info.getString("recovery")) && NAME.equals(info.getString("file"))
                && "full-keep-data".equals(info.getString("mode")));
    }

    static void require(boolean ok) throws IOException {
        if (!ok) throw new IOException("升级包身份或版本校验失败");
    }

    static int installed() {
        return installed(false);
    }

    static int southBuild() {
        return installed(true);
    }

    private static int installed(boolean south) {
        Properties firmware = new Properties();
        try (InputStream stream = new FileInputStream("/system/etc/e900v22f-ota.prop")) {
            firmware.load(stream);
            int number = Integer.parseInt(firmware.getProperty("ro.e900v22f.build"));
            if (south) {
                return number >= 40 && "fh8188-south-usb".equals(firmware.getProperty("ro.e900v22f.channel"))
                        && "e94aca7059bb9b8db78cd37b555fa5583a124ad0127512d87b0b87928bceb847"
                                .equals(firmware.getProperty("ro.e900v22f.recovery")) ? number : 0;
            }
            if (!CHANNEL.equals(firmware.getProperty("ro.e900v22f.channel"))
                    || !RECOVERY.equals(firmware.getProperty("ro.e900v22f.recovery"))) return 0;
            return number >= 25 && number < 40 && number != 28 && number != 29 ? number : 0;
        } catch (IOException | IllegalArgumentException missing) {
            return 0;
        }
    }

    static String digest(InputStream stream) throws Exception {
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        byte[] bytes = new byte[131072];
        int n;
        while ((n = stream.read(bytes)) != -1) sha.update(bytes, 0, n);
        StringBuilder hex = new StringBuilder(64);
        for (byte b : sha.digest()) {
            hex.append(Character.forDigit((b & 0xff) >> 4, 16));
            hex.append(Character.forDigit(b & 15, 16));
        }
        return hex.toString();
    }

    private static byte[] entry(ZipFile zip, String name, int limit) throws IOException {
        ZipEntry item = zip.getEntry(name);
        require(item != null && item.getSize() >= 0 && item.getSize() <= limit);
        try (InputStream source = zip.getInputStream(item); ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
            int n;
            byte[] block = new byte[1024];
            while ((n = source.read(block)) != -1) {
                require(bytes.size() + n <= limit);
                bytes.write(block, 0, n);
            }
            return bytes.toByteArray();
        }
    }

    private static PublicKey key() throws Exception {
        try (ZipFile trust = new ZipFile(TRUST)) {
            require(trust.size() == 1);
            byte[] pem = entry(trust, "ota.x509.pem", 4096);
            require(CERT.equals(digest(new ByteArrayInputStream(pem))));
            return CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(pem)).getPublicKey();
        }
    }

    private static void verify(PublicKey key, byte[] body, byte[] proof) throws Exception {
        Signature signature = Signature.getInstance("SHA256withRSA");
        signature.initVerify(key);
        signature.update(body);
        require(signature.verify(proof));
    }

    static TidePackage parse(String ticket, int installed, int expected) throws Exception {
        return parse(ticket, installed, expected, key());
    }

    static TidePackage parse(String ticket, int installed, int expected, PublicKey authority) throws Exception {
        require(installed > 0 && ticket.length() <= 16384);
        JSONObject outer = new JSONObject(ticket);
        byte[] body = Base64.getDecoder().decode(outer.getString("payload"));
        verify(authority, body, Base64.getDecoder().decode(outer.getString("signature")));
        String signed = new String(body, StandardCharsets.UTF_8);
        require(signed.startsWith(PREFIX));
        return new TidePackage(new JSONObject(signed.substring(PREFIX.length())), installed, expected, authority);
    }

    void inspect(File payload) throws Exception {
        require(payload.isFile() && payload.length() == size);
        try (InputStream data = new FileInputStream(payload)) {
            require(hash.equals(digest(data)));
        }
        try (ZipFile zip = new ZipFile(payload)) {
            byte[] metadata = entry(zip, META, 4096);
            verify(authority, metadata, entry(zip, META + ".sig", 256));
            Properties props = new Properties();
            props.load(new ByteArrayInputStream(metadata));
            require(zip.size() == 7 && DEVICE.equals(props.getProperty("pre-device"))
                    && FINGERPRINT.equals(props.getProperty("post-build"))
                    && Integer.toString(build).equals(props.getProperty("suite-build"))
                    && CHANNEL.equals(props.getProperty("suite-channel"))
                    && RECOVERY.equals(props.getProperty("suite-recovery-sha256"))
                    && BOOT.equals(props.getProperty("suite-boot-sha256"))
                    && "full-keep-data".equals(props.getProperty("suite-mode"))
                    && !props.containsKey("ota-wipe"));
            require(CERT.equals(digest(new ByteArrayInputStream(entry(zip, "META-INF/com/android/otacert", 4096)))));
            checkPart(zip, props, "system", "system.img", 805306368L, true);
            checkPart(zip, props, "vendor", "vendor.img", 239673344L, true);
            checkPart(zip, props, "updater", ENGINE, 8388608, false);
            checkPart(zip, props, "vintf", "compatibility.zip", 262144, false);
        }
    }

    private static void checkPart(ZipFile zip, Properties metadata, String part, String path, long limit, boolean exact) throws Exception {
        ZipEntry entry = zip.getEntry(path);
        require(entry != null && entry.getSize() > 0);
        require(exact ? entry.getSize() == limit : entry.getSize() <= limit);
        try (InputStream data = zip.getInputStream(entry)) {
            require(digest(data).equals(metadata.getProperty("suite-" + part + "-sha256")));
        }
    }
}
