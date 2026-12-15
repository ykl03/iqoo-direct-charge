import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/** Packs AAPT2 output with app code and root-level libxposed metadata. */
public final class ApkArchive {
    private static final String XPOSED = "META-INF/xposed/";
    private static final List<String> METADATA = List.of("module.prop", "java_init.list", "scope.list");
    private static final LocalDateTime ZIP_DATE = LocalDateTime.of(2000, 1, 1, 0, 0);

    public static void main(String[] args) throws IOException {
        boolean pack = args.length == 6 && args[0].equals("pack");
        if (!pack && !(args.length == 5 && args[0].equals("verify"))) {
            throw new IllegalArgumentException("usage: ApkArchive pack <linked.apk> <dex-dir> <xposed-dir>"
                    + " <classes-dir> <unsigned.apk> | verify <signed.apk> <dex-dir> <xposed-dir> <classes-dir>");
        }
        Path apk = Path.of(args[1]);
        var payload = collectPayload(Path.of(args[2]), Path.of(args[3]), Path.of(args[4]));
        if (pack) pack(apk, Path.of(args[5]), payload);
        else verify(apk, payload);
    }

    private static Map<String, byte[]> collectPayload(Path dexDir, Path metadata, Path classes) throws IOException {
        Map<String, byte[]> payload = new LinkedHashMap<>();
        try (var files = Files.list(dexDir)) {
            for (Path file : files.sorted().toList()) {
                String name = file.getFileName().toString();
                if (!isDex(name)) throw new IOException("Unexpected D8 output: " + name);
                byte[] dex = Files.readAllBytes(file);
                if (dex.length < 8 || dex[0] != 'd' || dex[1] != 'e' || dex[2] != 'x' || dex[3] != '\n') {
                    throw new IOException("Invalid DEX payload: " + name);
                }
                payload.put(name, dex);
            }
        }
        if (!payload.containsKey("classes.dex")) throw new IOException("Missing classes.dex");
        for (String name : METADATA) payload.put(XPOSED + name, Files.readAllBytes(metadata.resolve(name)));

        Properties module = new Properties();
        try (var reader = Files.newBufferedReader(metadata.resolve("module.prop"), StandardCharsets.UTF_8)) {
            module.load(reader);
        }
        for (String key : List.of("minApiVersion", "targetApiVersion")) {
            if (!module.getProperty(key, "").matches("[1-9][0-9]*")) {
                throw new IOException("Missing or invalid module.prop property: " + key);
            }
        }
        List<String> entries = listItems(payload.get(XPOSED + "java_init.list"));
        if (entries.isEmpty()) throw new IOException("Empty java_init.list");
        for (String entry : entries) {
            if (!entry.matches("[A-Za-z_$][A-Za-z_0-9$]*(\\.[A-Za-z_$][A-Za-z_0-9$]*)+")) {
                throw new IOException("Invalid class in java_init.list: " + entry);
            }
            if (!Files.isRegularFile(classes.resolve(entry.replace('.', '/') + ".class"))) {
                throw new IOException("Uncompiled class in java_init.list: " + entry);
            }
        }
        if (listItems(payload.get(XPOSED + "scope.list")).isEmpty()) throw new IOException("Empty scope.list");
        return payload;
    }

    private static List<String> listItems(byte[] payload) {
        return new String(payload, StandardCharsets.UTF_8).lines().map(String::trim)
                .filter(line -> !line.isEmpty() && !line.startsWith("#")).toList();
    }

    private static boolean isDex(String name) {
        return name.matches("classes(?:[2-9]|[1-9][0-9]+)?\\.dex");
    }

    private static void pack(Path linked, Path output, Map<String, byte[]> payload) throws IOException {
        try (ZipFile in = new ZipFile(linked.toFile());
             ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(output, StandardOpenOption.CREATE_NEW))) {
            Set<String> names = new HashSet<>();
            for (var entries = in.entries(); entries.hasMoreElements();) {
                ZipEntry entry = entries.nextElement();
                if (entry.isDirectory()) continue;
                String name = entry.getName();
                if (!names.add(name) || isDex(name) || name.startsWith("META-INF/")) {
                    throw new IOException("Unexpected or duplicate AAPT2 entry: " + name);
                }
                write(out, name, read(in, entry), "resources.arsc".equals(name) || entry.getMethod() == ZipEntry.STORED);
            }
            requireCore(names);
            for (var entry : payload.entrySet()) {
                write(out, entry.getKey(), entry.getValue(), isDex(entry.getKey()));
            }
        }
    }

    private static void verify(Path apk, Map<String, byte[]> payload) throws IOException {
        try (ZipFile in = new ZipFile(apk.toFile())) {
            Set<String> names = new HashSet<>();
            for (var entries = in.entries(); entries.hasMoreElements();) {
                ZipEntry entry = entries.nextElement();
                if (entry.isDirectory()) continue;
                String name = entry.getName();
                if (!names.add(name)) throw new IOException("Duplicate APK entry: " + name);
                if (name.equals("assets/xposed_init") || name.contains("/META-INF/xposed/")
                        || ((name.startsWith(XPOSED) || isDex(name)) && !payload.containsKey(name))) {
                    throw new IOException("Unexpected APK entry: " + name);
                }
                byte[] bytes = read(in, entry);
                if (crc(bytes) != entry.getCrc() || bytes.length != entry.getSize()) {
                    throw new IOException("ZIP CRC or size mismatch: " + name);
                }
                if (payload.containsKey(name) && !Arrays.equals(payload.get(name), bytes)) {
                    throw new IOException("APK payload differs from build input: " + name);
                }
            }
            requireCore(names);
            if (in.getEntry("resources.arsc").getMethod() != ZipEntry.STORED) {
                throw new IOException("resources.arsc must be stored for Android 11+");
            }
            for (String name : payload.keySet()) {
                if (!names.contains(name)) throw new IOException("Missing APK payload: " + name);
            }
            System.out.println("APK archive verified: manifest, resources.arsc (stored), DEX, "
                    + String.join(", ", METADATA) + " at " + XPOSED + " (" + names.size() + " entries)");
        }
    }

    private static void requireCore(Set<String> names) throws IOException {
        for (String name : List.of("AndroidManifest.xml", "resources.arsc")) {
            if (!names.contains(name)) throw new IOException("Missing APK entry: " + name);
        }
    }

    private static byte[] read(ZipFile file, ZipEntry entry) throws IOException {
        try (var stream = file.getInputStream(entry)) { return stream.readAllBytes(); }
    }

    private static long crc(byte[] bytes) {
        CRC32 crc = new CRC32();
        crc.update(bytes);
        return crc.getValue();
    }

    private static void write(ZipOutputStream file, String name, byte[] bytes, boolean stored) throws IOException {
        ZipEntry entry = new ZipEntry(name);
        entry.setTimeLocal(ZIP_DATE);
        if (stored) {
            entry.setMethod(ZipEntry.STORED);
            entry.setSize(bytes.length);
            entry.setCrc(crc(bytes));
        }
        file.putNextEntry(entry);
        file.write(bytes);
        file.closeEntry();
    }
}
