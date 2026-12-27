package dev.mine3d.builder.survival;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import com.google.gson.TypeAdapter;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.google.gson.stream.JsonWriter;
import dev.mine3d.builder.Blueprint;
import dev.mine3d.builder.json.BuilderJson;
import dev.mine3d.spatial.BlockPos3i;
import dev.mine3d.spatial.DimensionId;
import dev.mine3d.spatial.WorldId;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

public final class SurvivalBuildStore {
    private static final String FILE_SUFFIX = ".build.json.gz";

    private final Path baseDir;
    private final Gson gson;

    public SurvivalBuildStore(Path baseDir) {
        this.baseDir = Objects.requireNonNull(baseDir, "baseDir").toAbsolutePath().normalize();
        Gson blueprintGson = BuilderJson.createGson();
        TypeAdapter<Blueprint> blueprintAdapter = blueprintGson.getAdapter(Blueprint.class);
        this.gson = blueprintGson.newBuilder()
            .registerTypeAdapter(SurvivalBuildRecord.class, new SurvivalBuildRecordAdapter(blueprintAdapter))
            .create();
    }

    public void save(SurvivalBuildRecord record) throws IOException {
        Objects.requireNonNull(record, "record");
        Files.createDirectories(baseDir);
        Path target = filePath(record.worldId());
        Path tmp = Files.createTempFile(baseDir, ".mine3d-build-", ".tmp");
        try {
            try (Writer writer = new OutputStreamWriter(new GZIPOutputStream(Files.newOutputStream(tmp)), StandardCharsets.UTF_8)) {
                gson.toJson(record, SurvivalBuildRecord.class, writer);
            }
            try {
                Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException | RuntimeException e) {
            Files.deleteIfExists(tmp);
            throw e;
        }
    }

    public Optional<SurvivalBuildRecord> load(WorldId worldId) throws IOException {
        Path target = filePath(worldId);
        if (!Files.exists(target)) {
            return Optional.empty();
        }
        SurvivalBuildRecord record;
        try (Reader reader = new InputStreamReader(new GZIPInputStream(Files.newInputStream(target)), StandardCharsets.UTF_8)) {
            record = gson.fromJson(reader, SurvivalBuildRecord.class);
        }
        if (record == null) {
            throw new IOException("Empty survival build record in " + target);
        }
        if (!record.worldId().equals(worldId)) {
            throw new IOException("WorldId mismatch in " + target + ": expected " + worldId.value() + ", got " + record.worldId().value());
        }
        return Optional.of(record);
    }

    public void clear(WorldId worldId) throws IOException {
        Files.deleteIfExists(filePath(worldId));
    }

    private Path filePath(WorldId worldId) {
        Objects.requireNonNull(worldId, "worldId");
        return baseDir.resolve(worldId.storageKey() + FILE_SUFFIX);
    }

    private static final class SurvivalBuildRecordAdapter extends TypeAdapter<SurvivalBuildRecord> {
        private final TypeAdapter<Blueprint> blueprintAdapter;

        private SurvivalBuildRecordAdapter(TypeAdapter<Blueprint> blueprintAdapter) {
            this.blueprintAdapter = blueprintAdapter;
        }

        @Override
        public void write(JsonWriter out, SurvivalBuildRecord value) throws IOException {
            if (value == null) {
                out.nullValue();
                return;
            }
            out.beginObject();
            out.name("jobId").value(value.jobId());
            out.name("blueprintId").value(value.blueprintId());
            out.name("worldId").value(value.worldId().value());
            out.name("dimension").value(value.dimension().value());
            out.name("anchor").value(value.anchor().toKeyString());
            out.name("blueprint");
            blueprintAdapter.write(out, value.blueprint());
            out.name("stepCursor").value(value.stepCursor());
            out.name("scaffoldPlaced").beginArray();
            for (BlockPos3i pos : value.scaffoldPlaced()) {
                out.value(pos.toKeyString());
            }
            out.endArray();
            out.name("scaffoldTeardownCursor").value(value.scaffoldTeardownCursor());
            out.name("retriesByStep").beginObject();
            for (Map.Entry<Integer, Integer> entry : value.retriesByStep().entrySet()) {
                out.name(Integer.toString(entry.getKey())).value(entry.getValue());
            }
            out.endObject();
            out.name("phase").value(value.phase().name());
            out.name("lastError");
            if (value.lastError() == null) {
                out.nullValue();
            } else {
                out.value(value.lastError());
            }
            out.name("missingMaterials").beginObject();
            for (Map.Entry<String, Integer> entry : value.missingMaterials().entrySet()) {
                out.name(entry.getKey()).value(entry.getValue());
            }
            out.endObject();
            out.name("elapsedTicks").value(value.elapsedTicks());
            out.endObject();
        }

        @Override
        public SurvivalBuildRecord read(JsonReader in) throws IOException {
            if (in.peek() == JsonToken.NULL) {
                in.nextNull();
                return null;
            }
            String jobId = null;
            String blueprintId = null;
            WorldId worldId = null;
            DimensionId dimension = null;
            BlockPos3i anchor = null;
            Blueprint blueprint = null;
            Integer stepCursor = null;
            Set<BlockPos3i> scaffoldPlaced = new TreeSet<>(Blueprint.POS_ORDER);
            Integer scaffoldTeardownCursor = null;
            Map<Integer, Integer> retriesByStep = new TreeMap<>();
            SurvivalBuildPhase phase = null;
            String lastError = null;
            Map<String, Integer> missingMaterials = new TreeMap<>();
            Long elapsedTicks = null;

            in.beginObject();
            while (in.hasNext()) {
                switch (in.nextName()) {
                    case "jobId" -> jobId = in.nextString();
                    case "blueprintId" -> blueprintId = in.nextString();
                    case "worldId" -> worldId = new WorldId(in.nextString());
                    case "dimension" -> dimension = new DimensionId(in.nextString());
                    case "anchor" -> anchor = parsePos(in.nextString());
                    case "blueprint" -> blueprint = blueprintAdapter.read(in);
                    case "stepCursor" -> stepCursor = in.nextInt();
                    case "scaffoldPlaced" -> {
                        in.beginArray();
                        while (in.hasNext()) {
                            scaffoldPlaced.add(parsePos(in.nextString()));
                        }
                        in.endArray();
                    }
                    case "scaffoldTeardownCursor" -> scaffoldTeardownCursor = in.nextInt();
                    case "retriesByStep" -> {
                        in.beginObject();
                        while (in.hasNext()) {
                            String key = in.nextName();
                            retriesByStep.put(parseIntKey(key), in.nextInt());
                        }
                        in.endObject();
                    }
                    case "phase" -> phase = parsePhase(in.nextString());
                    case "lastError" -> {
                        if (in.peek() == JsonToken.NULL) {
                            in.nextNull();
                            lastError = null;
                        } else {
                            lastError = in.nextString();
                        }
                    }
                    case "missingMaterials" -> {
                        in.beginObject();
                        while (in.hasNext()) {
                            missingMaterials.put(in.nextName(), in.nextInt());
                        }
                        in.endObject();
                    }
                    case "elapsedTicks" -> elapsedTicks = in.nextLong();
                    default -> in.skipValue();
                }
            }
            in.endObject();

            if (jobId == null
                || blueprintId == null
                || worldId == null
                || dimension == null
                || anchor == null
                || blueprint == null
                || stepCursor == null
                || scaffoldTeardownCursor == null
                || phase == null
                || elapsedTicks == null) {
                throw new JsonParseException("Missing required SurvivalBuildRecord field(s)");
            }
            return new SurvivalBuildRecord(
                jobId,
                blueprintId,
                worldId,
                dimension,
                anchor,
                blueprint,
                stepCursor,
                scaffoldPlaced,
                scaffoldTeardownCursor,
                retriesByStep,
                phase,
                lastError,
                missingMaterials,
                elapsedTicks
            );
        }

        private static BlockPos3i parsePos(String raw) {
            try {
                return BlockPos3i.fromKeyString(raw);
            } catch (IllegalArgumentException e) {
                throw new JsonParseException("Invalid BlockPos3i key: " + raw, e);
            }
        }

        private static int parseIntKey(String raw) {
            try {
                return Integer.parseInt(raw);
            } catch (NumberFormatException e) {
                throw new JsonParseException("Invalid step index key: " + raw, e);
            }
        }

        private static SurvivalBuildPhase parsePhase(String raw) {
            try {
                return SurvivalBuildPhase.valueOf(raw);
            } catch (IllegalArgumentException e) {
                throw new JsonParseException("Invalid SurvivalBuildPhase: " + raw, e);
            }
        }
    }
}
