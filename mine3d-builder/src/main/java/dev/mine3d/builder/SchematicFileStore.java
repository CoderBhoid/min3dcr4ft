package dev.mine3d.builder;

import dev.mine3d.builder.json.JsonBlueprintCodec;
import dev.mine3d.builder.litematic.LitematicCodec;
import dev.mine3d.builder.schem.SpongeSchemCodec;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;

public final class SchematicFileStore {
    private final Path baseDir;
    private final Map<String, BlueprintCodec> codecs;

    public SchematicFileStore(Path baseDir) {
        this(baseDir, defaultCodecs());
    }

    public SchematicFileStore(Path baseDir, Map<String, BlueprintCodec> codecs) {
        this.baseDir = Objects.requireNonNull(baseDir, "baseDir").toAbsolutePath().normalize();
        Objects.requireNonNull(codecs, "codecs");
        LinkedHashMap<String, BlueprintCodec> copy = new LinkedHashMap<>(codecs.size());
        for (Map.Entry<String, BlueprintCodec> entry : codecs.entrySet()) {
            String key = Objects.requireNonNull(entry.getKey(), "codec format key");
            BlueprintCodec codec = Objects.requireNonNull(entry.getValue(), "codec for " + key);
            if (key.isBlank()) {
                throw new IllegalArgumentException("Codec format key must not be blank");
            }
            copy.put(key, codec);
        }
        this.codecs = Collections.unmodifiableMap(copy);
    }

    private static Map<String, BlueprintCodec> defaultCodecs() {
        Map<String, BlueprintCodec> defaults = new LinkedHashMap<>();
        defaults.put("json", new JsonBlueprintCodec());
        defaults.put("schem_v2", SpongeSchemCodec.v2());
        defaults.put("schem_v3", SpongeSchemCodec.v3());
        defaults.put("litematic", new LitematicCodec());
        return defaults;
    }

    public Path resolveSafe(String filename) {
        if (filename == null || filename.isBlank()) {
            throw new IllegalArgumentException("filename must not be blank");
        }
        if (filename.indexOf('/') >= 0
            || filename.indexOf('\\') >= 0
            || filename.indexOf('\0') >= 0
            || filename.indexOf(':') >= 0
            || filename.contains("..")
            || filename.equals(".")) {
            throw new IllegalArgumentException("Unsafe schematic filename: " + filename);
        }
        Path raw = Path.of(filename);
        if (raw.isAbsolute() || raw.getNameCount() != 1) {
            throw new IllegalArgumentException("Unsafe schematic filename: " + filename);
        }
        Path resolved = baseDir.resolve(filename).normalize();
        if (!resolved.startsWith(baseDir) || resolved.equals(baseDir)) {
            throw new IllegalArgumentException("Path escapes store directory: " + filename);
        }
        if (Files.exists(baseDir)) {
            try {
                Path realBase = baseDir.toRealPath();
                Path parent = resolved.getParent();
                if (parent != null && Files.exists(parent) && !parent.toRealPath().startsWith(realBase)) {
                    throw new IllegalArgumentException("Store parent escapes base directory: " + filename);
                }
                if (Files.isSymbolicLink(resolved) || Files.exists(resolved)) {
                    Path realTarget = resolved.toRealPath();
                    if (!realTarget.startsWith(realBase)) {
                        throw new IllegalArgumentException("Path escapes store directory via symlink: " + filename);
                    }
                }
            } catch (IOException e) {
                throw new IllegalArgumentException("Failed to verify real path for: " + filename, e);
            }
        }
        return resolved;
    }

    public Path save(String filename, String format, Blueprint blueprint) throws IOException {
        Objects.requireNonNull(format, "format");
        Objects.requireNonNull(blueprint, "blueprint");
        BlueprintCodec codec = codecs.get(format);
        if (codec == null) {
            throw new IllegalArgumentException("Unknown blueprint format: " + format);
        }
        resolveSafe(filename);
        String normalizedName = normalizeFilenameForSave(filename, format);
        Path target = resolveSafe(normalizedName);
        Files.createDirectories(baseDir);
        byte[] bytes = codec.encode(blueprint);
        Path tmp = Files.createTempFile(target.getParent(), ".mine3d-", ".tmp");
        try {
            Files.write(tmp, bytes);
            try {
                Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException | RuntimeException e) {
            Files.deleteIfExists(tmp);
            throw e;
        }
        return target;
    }

    public Blueprint load(String filename, String formatOrAuto) throws IOException {
        Path target = resolveSafe(filename);
        String lower = filename.toLowerCase(Locale.ROOT);
        if (formatOrAuto == null || formatOrAuto.isBlank() || "auto".equals(formatOrAuto)) {
            if (lower.endsWith(".json")) {
                byte[] data = Files.readAllBytes(target);
                BlueprintCodec jsonCodec = codecs.getOrDefault("json", new JsonBlueprintCodec());
                return jsonCodec.decode(data);
            }
            if (lower.endsWith(".schem")) {
                byte[] data = Files.readAllBytes(target);
                return SpongeSchemCodec.decodeAuto(data);
            }
            if (lower.endsWith(".litematic")) {
                byte[] data = Files.readAllBytes(target);
                BlueprintCodec litematicCodec = codecs.getOrDefault("litematic", new LitematicCodec());
                return litematicCodec.decode(data);
            }
            throw new IllegalArgumentException("Unsupported schematic extension for auto-load: " + filename);
        }
        BlueprintCodec codec = codecs.get(formatOrAuto);
        if (codec == null) {
            throw new IllegalArgumentException("Unknown blueprint format: " + formatOrAuto);
        }
        return codec.decode(Files.readAllBytes(target));
    }

    public List<String> listFiles() throws IOException {
        if (!Files.exists(baseDir)) {
            return List.of();
        }
        try (Stream<Path> stream = Files.list(baseDir)) {
            return stream
                .filter(path -> Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
                .map(path -> path.getFileName().toString())
                .filter(SchematicFileStore::hasSupportedExtension)
                .sorted()
                .toList();
        }
    }

    private static String normalizeFilenameForSave(String filename, String format) {
        String lower = filename.toLowerCase(Locale.ROOT);
        String expectedExt = expectedExtension(format);
        if (hasSupportedExtension(filename)) {
            if (expectedExt != null && !lower.endsWith(expectedExt)) {
                throw new IllegalArgumentException("Extension does not match format '" + format + "': " + filename);
            }
            return filename;
        }
        if (filename.indexOf('.') >= 0) {
            throw new IllegalArgumentException("Unsupported schematic extension: " + filename);
        }
        if (expectedExt == null) {
            throw new IllegalArgumentException("Explicit .json, .schem, or .litematic extension required for format: " + format);
        }
        return filename + expectedExt;
    }

    private static String expectedExtension(String format) {
        return switch (format) {
            case "json" -> ".json";
            case "schem_v2", "schem_v3" -> ".schem";
            case "litematic" -> ".litematic";
            default -> null;
        };
    }

    private static boolean hasSupportedExtension(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.endsWith(".json") || lower.endsWith(".schem") || lower.endsWith(".litematic");
    }
}
