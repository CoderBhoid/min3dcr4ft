package dev.mine3d.spatial;

import com.google.gson.Gson;
import dev.mine3d.spatial.json.SpatialJson;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Objects;
import java.util.Optional;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

public final class SpatialMemoryCodec {
    @FunctionalInterface
    interface StreamWriter {
        void write(OutputStream out) throws IOException;
    }

    private final Path baseDir;
    private final Gson gson = SpatialJson.createGson();

    public SpatialMemoryCodec(Path baseDir) {
        this.baseDir = Objects.requireNonNull(baseDir, "baseDir");
    }

    public Path filePathFor(WorldId worldId) {
        Objects.requireNonNull(worldId, "worldId");
        return baseDir.resolve(worldId.storageKey() + ".spatial.json.gz");
    }

    public void save(WorldId worldId, SpatialWorldSnapshot snapshot) throws IOException {
        Objects.requireNonNull(snapshot, "snapshot");
        saveStream(worldId, out -> {
            try (GZIPOutputStream gz = new GZIPOutputStream(out);
                 Writer writer = new OutputStreamWriter(gz, StandardCharsets.UTF_8)) {
                gson.toJson(snapshot, SpatialWorldSnapshot.class, writer);
            }
        });
    }

    void saveStream(WorldId worldId, StreamWriter writer) throws IOException {
        Objects.requireNonNull(worldId, "worldId");
        Objects.requireNonNull(writer, "writer");
        Files.createDirectories(baseDir);
        Path target = filePathFor(worldId);
        Path tmp = Files.createTempFile(baseDir, worldId.storageKey() + ".", ".tmp");
        boolean moved = false;
        try {
            try (OutputStream out = Files.newOutputStream(tmp)) {
                writer.write(out);
            }
            moveReplacing(tmp, target);
            moved = true;
        } finally {
            if (!moved) {
                Files.deleteIfExists(tmp);
            }
        }
    }

    public Optional<SpatialWorldSnapshot> load(WorldId worldId) throws IOException {
        Path target = filePathFor(worldId);
        if (!Files.exists(target)) {
            return Optional.empty();
        }
        try (InputStream in = Files.newInputStream(target);
             GZIPInputStream gz = new GZIPInputStream(in);
             Reader reader = new InputStreamReader(gz, StandardCharsets.UTF_8)) {
            SpatialWorldSnapshot snapshot = gson.fromJson(reader, SpatialWorldSnapshot.class);
            if (snapshot == null) {
                throw new IOException("Empty spatial snapshot: " + target);
            }
            return Optional.of(snapshot);
        }
    }

    private static void moveReplacing(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
