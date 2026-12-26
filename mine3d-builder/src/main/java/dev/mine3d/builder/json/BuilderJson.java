package dev.mine3d.builder.json;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.TypeAdapter;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.google.gson.stream.JsonWriter;
import dev.mine3d.builder.BlockStateSpec;
import dev.mine3d.builder.Blueprint;
import dev.mine3d.builder.BoundingBox3i;
import dev.mine3d.builder.GeometryOp;
import dev.mine3d.spatial.BlockPos3i;
import dev.mine3d.spatial.Facing;
import dev.mine3d.spatial.json.BlockPos3iKeyAdapter;
import dev.mine3d.spatial.json.BlockPos3iMapTypeAdapterFactory;
import dev.mine3d.spatial.json.SealedTypeAdapterFactory;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicReference;

public final class BuilderJson {
    private static final TypeAdapter<BlockStateSpec> BLOCK_STATE_ADAPTER = new BlockStateSpecAdapter();
    private static final TypeAdapter<BoundingBox3i> BOUNDING_BOX_ADAPTER = new BoundingBox3iAdapter();
    private static final TypeAdapter<Facing> FACING_ADAPTER = new FacingAdapter();
    private static final TypeAdapter<Map<BlockPos3i, BlockStateSpec>> BLOCK_MAP_ADAPTER =
        BlockPos3iMapTypeAdapterFactory.mapAdapter(BLOCK_STATE_ADAPTER);
    private static final TypeAdapter<Blueprint> BLUEPRINT_ADAPTER = new BlueprintAdapter();

    private BuilderJson() {
    }

    public static Gson createGson() {
        AtomicReference<TypeAdapter<GeometryOp>> opAdapterRef = new AtomicReference<>();
        SealedTypeAdapterFactory<GeometryOp> opFactory = SealedTypeAdapterFactory.of(GeometryOp.class)
            .register(
                "box",
                GeometryOp.Box.class,
                (op, o) -> {
                    writePos(o, "min", op.min());
                    writePos(o, "max", op.max());
                    writeState(o, "material", op.material());
                },
                o -> new GeometryOp.Box(readPos(o, "min"), readPos(o, "max"), readState(o, "material"))
            )
            .register(
                "hollow_box",
                GeometryOp.HollowBox.class,
                (op, o) -> {
                    writePos(o, "min", op.min());
                    writePos(o, "max", op.max());
                    writeState(o, "material", op.material());
                    o.addProperty("thickness", op.thickness());
                },
                o -> new GeometryOp.HollowBox(
                    readPos(o, "min"),
                    readPos(o, "max"),
                    readState(o, "material"),
                    readInt(o, "thickness")
                )
            )
            .register(
                "cylinder",
                GeometryOp.Cylinder.class,
                (op, o) -> {
                    writePos(o, "centerBase", op.centerBase());
                    o.addProperty("radius", op.radius());
                    o.addProperty("height", op.height());
                    writeState(o, "material", op.material());
                    o.addProperty("hollow", op.hollow());
                },
                o -> new GeometryOp.Cylinder(
                    readPos(o, "centerBase"),
                    readInt(o, "radius"),
                    readInt(o, "height"),
                    readState(o, "material"),
                    readBoolean(o, "hollow")
                )
            )
            .register(
                "cone",
                GeometryOp.Cone.class,
                (op, o) -> {
                    writePos(o, "centerBase", op.centerBase());
                    o.addProperty("radius", op.radius());
                    o.addProperty("height", op.height());
                    writeState(o, "material", op.material());
                    o.addProperty("hollow", op.hollow());
                },
                o -> new GeometryOp.Cone(
                    readPos(o, "centerBase"),
                    readInt(o, "radius"),
                    readInt(o, "height"),
                    readState(o, "material"),
                    readBoolean(o, "hollow")
                )
            )
            .register(
                "dome",
                GeometryOp.Dome.class,
                (op, o) -> {
                    writePos(o, "center", op.center());
                    o.addProperty("radius", op.radius());
                    writeState(o, "material", op.material());
                    o.addProperty("hollow", op.hollow());
                },
                o -> new GeometryOp.Dome(
                    readPos(o, "center"),
                    readInt(o, "radius"),
                    readState(o, "material"),
                    readBoolean(o, "hollow")
                )
            )
            .register(
                "arch",
                GeometryOp.Arch.class,
                (op, o) -> {
                    writePos(o, "centerBase", op.centerBase());
                    writeFacing(o, "facing", op.facing());
                    o.addProperty("span", op.span());
                    o.addProperty("height", op.height());
                    o.addProperty("depth", op.depth());
                    writeState(o, "material", op.material());
                },
                o -> new GeometryOp.Arch(
                    readPos(o, "centerBase"),
                    readFacing(o, "facing"),
                    readInt(o, "span"),
                    readInt(o, "height"),
                    readInt(o, "depth"),
                    readState(o, "material")
                )
            )
            .register(
                "pitched_roof",
                GeometryOp.PitchedRoof.class,
                (op, o) -> {
                    writePos(o, "min", op.min());
                    writePos(o, "max", op.max());
                    writeFacing(o, "ridgeAxis", op.ridgeAxis());
                    writeState(o, "stairMaterial", op.stairMaterial());
                    writeState(o, "fillMaterial", op.fillMaterial());
                },
                o -> new GeometryOp.PitchedRoof(
                    readPos(o, "min"),
                    readPos(o, "max"),
                    readFacing(o, "ridgeAxis"),
                    readState(o, "stairMaterial"),
                    readState(o, "fillMaterial")
                )
            )
            .register(
                "staircase",
                GeometryOp.Staircase.class,
                (op, o) -> {
                    writePos(o, "start", op.start());
                    writeFacing(o, "direction", op.direction());
                    o.addProperty("width", op.width());
                    o.addProperty("steps", op.steps());
                    writeState(o, "stairMaterial", op.stairMaterial());
                    writeState(o, "supportMaterial", op.supportMaterial());
                },
                o -> new GeometryOp.Staircase(
                    readPos(o, "start"),
                    readFacing(o, "direction"),
                    readInt(o, "width"),
                    readInt(o, "steps"),
                    readState(o, "stairMaterial"),
                    readState(o, "supportMaterial")
                )
            )
            .register(
                "spiral_stair",
                GeometryOp.SpiralStair.class,
                (op, o) -> {
                    writePos(o, "centerBase", op.centerBase());
                    o.addProperty("radius", op.radius());
                    o.addProperty("height", op.height());
                    writeState(o, "stepMaterial", op.stepMaterial());
                    writeState(o, "pillarMaterial", op.pillarMaterial());
                },
                o -> new GeometryOp.SpiralStair(
                    readPos(o, "centerBase"),
                    readInt(o, "radius"),
                    readInt(o, "height"),
                    readState(o, "stepMaterial"),
                    readState(o, "pillarMaterial")
                )
            )
            .register(
                "battlement_wall",
                GeometryOp.BattlementWall.class,
                (op, o) -> {
                    writePos(o, "start", op.start());
                    writePos(o, "end", op.end());
                    o.addProperty("height", op.height());
                    writeState(o, "wallMaterial", op.wallMaterial());
                    writeState(o, "merlonMaterial", op.merlonMaterial());
                },
                o -> new GeometryOp.BattlementWall(
                    readPos(o, "start"),
                    readPos(o, "end"),
                    readInt(o, "height"),
                    readState(o, "wallMaterial"),
                    readState(o, "merlonMaterial")
                )
            )
            .register(
                "window_cutout",
                GeometryOp.WindowCutout.class,
                (op, o) -> {
                    writePos(o, "min", op.min());
                    writePos(o, "max", op.max());
                    writeState(o, "paneMaterial", op.paneMaterial());
                },
                o -> new GeometryOp.WindowCutout(
                    readPos(o, "min"),
                    readPos(o, "max"),
                    readState(o, "paneMaterial")
                )
            )
            .register(
                "doorway",
                GeometryOp.Doorway.class,
                (op, o) -> {
                    writePos(o, "pos", op.pos());
                    writeFacing(o, "facing", op.facing());
                    writeState(o, "doorMaterial", op.doorMaterial());
                    writeState(o, "frameMaterial", op.frameMaterial());
                },
                o -> new GeometryOp.Doorway(
                    readPos(o, "pos"),
                    readFacing(o, "facing"),
                    readState(o, "doorMaterial"),
                    readState(o, "frameMaterial")
                )
            )
            .register(
                "interior_floor",
                GeometryOp.InteriorFloor.class,
                (op, o) -> {
                    writePos(o, "min", op.min());
                    writePos(o, "max", op.max());
                    writeState(o, "material", op.material());
                },
                o -> new GeometryOp.InteriorFloor(readPos(o, "min"), readPos(o, "max"), readState(o, "material"))
            )
            .register(
                "torch_grid",
                GeometryOp.TorchGrid.class,
                (op, o) -> {
                    writePos(o, "min", op.min());
                    writePos(o, "max", op.max());
                    o.addProperty("spacing", op.spacing());
                    writeState(o, "torchMaterial", op.torchMaterial());
                },
                o -> new GeometryOp.TorchGrid(
                    readPos(o, "min"),
                    readPos(o, "max"),
                    readInt(o, "spacing"),
                    readState(o, "torchMaterial")
                )
            )
            .register(
                "grade_terrain",
                GeometryOp.GradeTerrain.class,
                (op, o) -> {
                    writePos(o, "min", op.min());
                    writePos(o, "max", op.max());
                    writeState(o, "fillMaterial", op.fillMaterial());
                    writeState(o, "topMaterial", op.topMaterial());
                },
                o -> new GeometryOp.GradeTerrain(
                    readPos(o, "min"),
                    readPos(o, "max"),
                    readState(o, "fillMaterial"),
                    readState(o, "topMaterial")
                )
            )
            .register(
                "mirror",
                GeometryOp.Mirror.class,
                (op, o) -> {
                    writePos(o, "pivot", op.pivot());
                    o.addProperty("axis", op.axis());
                    o.add("ops", encodeOps(opAdapterRef.get(), op.ops()));
                },
                o -> new GeometryOp.Mirror(
                    readPos(o, "pivot"),
                    readString(o, "axis"),
                    decodeOps(opAdapterRef.get(), o, "ops")
                )
            )
            .register(
                "repeat_pattern",
                GeometryOp.RepeatPattern.class,
                (op, o) -> {
                    writePos(o, "step", op.step());
                    o.addProperty("count", op.count());
                    o.add("ops", encodeOps(opAdapterRef.get(), op.ops()));
                },
                o -> new GeometryOp.RepeatPattern(
                    readPos(o, "step"),
                    readInt(o, "count"),
                    decodeOps(opAdapterRef.get(), o, "ops")
                )
            )
            .register(
                "palette_swap",
                GeometryOp.PaletteSwap.class,
                (op, o) -> {
                    JsonObject replacements = new JsonObject();
                    TreeMap<String, String> sorted = new TreeMap<>(op.replacements());
                    for (Map.Entry<String, String> entry : sorted.entrySet()) {
                        replacements.addProperty(entry.getKey(), entry.getValue());
                    }
                    o.add("replacements", replacements);
                    o.add("ops", encodeOps(opAdapterRef.get(), op.ops()));
                },
                o -> {
                    JsonObject mapObj = requireObject(o, "replacements");
                    TreeMap<String, String> replacements = new TreeMap<>();
                    for (Map.Entry<String, JsonElement> entry : mapObj.entrySet()) {
                        replacements.put(entry.getKey(), entry.getValue().getAsString());
                    }
                    return new GeometryOp.PaletteSwap(replacements, decodeOps(opAdapterRef.get(), o, "ops"));
                }
            )
            .build();

        Gson gson = new GsonBuilder()
            .registerTypeAdapter(BlockPos3i.class, new BlockPos3iKeyAdapter())
            .registerTypeAdapterFactory(new BlockPos3iMapTypeAdapterFactory())
            .registerTypeAdapter(BlockStateSpec.class, BLOCK_STATE_ADAPTER)
            .registerTypeAdapter(BoundingBox3i.class, BOUNDING_BOX_ADAPTER)
            .registerTypeAdapter(Blueprint.class, BLUEPRINT_ADAPTER)
            .registerTypeAdapter(Facing.class, FACING_ADAPTER)
            .registerTypeAdapterFactory(opFactory)
            .create();
        opAdapterRef.set(gson.getAdapter(GeometryOp.class));
        return gson;
    }

    private static void writePos(JsonObject obj, String field, BlockPos3i pos) {
        obj.addProperty(field, pos.toKeyString());
    }

    private static BlockPos3i readPos(JsonObject obj, String field) {
        try {
            return BlockPos3i.fromKeyString(readString(obj, field));
        } catch (IllegalArgumentException e) {
            throw new JsonParseException("Invalid BlockPos3i for field '" + field + "'", e);
        }
    }

    private static void writeFacing(JsonObject obj, String field, Facing facing) {
        obj.addProperty(field, facing.name().toLowerCase(Locale.ROOT));
    }

    private static Facing readFacing(JsonObject obj, String field) {
        String raw = readString(obj, field).toUpperCase(Locale.ROOT);
        try {
            return Facing.valueOf(raw);
        } catch (IllegalArgumentException e) {
            throw new JsonParseException("Invalid facing for field '" + field + "': " + raw, e);
        }
    }

    private static void writeState(JsonObject obj, String field, BlockStateSpec state) {
        obj.add(field, BLOCK_STATE_ADAPTER.toJsonTree(state));
    }

    private static BlockStateSpec readState(JsonObject obj, String field) {
        JsonObject stateObj = requireObject(obj, field);
        String blockId = readString(stateObj, "blockId");
        JsonElement propsElem = stateObj.get("properties");
        if (propsElem == null || propsElem.isJsonNull()) {
            return BlockStateSpec.of(blockId);
        }
        if (!propsElem.isJsonObject()) {
            throw new JsonParseException("Expected object for properties");
        }
        TreeMap<String, String> props = new TreeMap<>();
        for (Map.Entry<String, JsonElement> entry : propsElem.getAsJsonObject().entrySet()) {
            props.put(entry.getKey(), entry.getValue().getAsString());
        }
        return BlockStateSpec.of(blockId, props);
    }

    private static JsonArray encodeOps(TypeAdapter<GeometryOp> adapter, List<GeometryOp> ops) {
        JsonArray array = new JsonArray();
        for (GeometryOp op : ops) {
            array.add(adapter.toJsonTree(op));
        }
        return array;
    }

    private static List<GeometryOp> decodeOps(TypeAdapter<GeometryOp> adapter, JsonObject obj, String field) {
        JsonElement elem = obj.get(field);
        if (elem == null || !elem.isJsonArray()) {
            throw new JsonParseException("Expected JSON array for field '" + field + "'");
        }
        List<GeometryOp> result = new ArrayList<>();
        for (JsonElement item : elem.getAsJsonArray()) {
            result.add(adapter.fromJsonTree(item));
        }
        return result;
    }

    private static JsonObject requireObject(JsonObject obj, String field) {
        JsonElement elem = obj.get(field);
        if (elem == null || !elem.isJsonObject()) {
            throw new JsonParseException("Missing object field '" + field + "'");
        }
        return elem.getAsJsonObject();
    }

    private static String readString(JsonObject obj, String field) {
        JsonElement elem = obj.get(field);
        if (elem == null || !elem.isJsonPrimitive() || !elem.getAsJsonPrimitive().isString()) {
            throw new JsonParseException("Missing string field '" + field + "'");
        }
        return elem.getAsString();
    }

    private static int readInt(JsonObject obj, String field) {
        JsonElement elem = obj.get(field);
        if (elem == null || !elem.isJsonPrimitive() || !elem.getAsJsonPrimitive().isNumber()) {
            throw new JsonParseException("Missing numeric field '" + field + "'");
        }
        return elem.getAsInt();
    }

    private static boolean readBoolean(JsonObject obj, String field) {
        JsonElement elem = obj.get(field);
        if (elem == null || !elem.isJsonPrimitive() || !elem.getAsJsonPrimitive().isBoolean()) {
            throw new JsonParseException("Missing boolean field '" + field + "'");
        }
        return elem.getAsBoolean();
    }

    private static final class FacingAdapter extends TypeAdapter<Facing> {
        @Override
        public void write(JsonWriter out, Facing value) throws IOException {
            if (value == null) {
                out.nullValue();
                return;
            }
            out.value(value.name().toLowerCase(Locale.ROOT));
        }

        @Override
        public Facing read(JsonReader in) throws IOException {
            if (in.peek() == JsonToken.NULL) {
                in.nextNull();
                return null;
            }
            String raw = in.nextString().toUpperCase(Locale.ROOT);
            try {
                return Facing.valueOf(raw);
            } catch (IllegalArgumentException e) {
                throw new JsonParseException("Invalid facing: " + raw, e);
            }
        }
    }

    private static final class BlockStateSpecAdapter extends TypeAdapter<BlockStateSpec> {
        @Override
        public void write(JsonWriter out, BlockStateSpec value) throws IOException {
            if (value == null) {
                out.nullValue();
                return;
            }
            out.beginObject();
            out.name("blockId").value(value.blockId());
            if (!value.properties().isEmpty()) {
                out.name("properties").beginObject();
                for (Map.Entry<String, String> entry : value.properties().entrySet()) {
                    out.name(entry.getKey()).value(entry.getValue());
                }
                out.endObject();
            }
            out.endObject();
        }

        @Override
        public BlockStateSpec read(JsonReader in) throws IOException {
            if (in.peek() == JsonToken.NULL) {
                in.nextNull();
                return null;
            }
            String blockId = null;
            TreeMap<String, String> props = new TreeMap<>();
            in.beginObject();
            while (in.hasNext()) {
                String name = in.nextName();
                switch (name) {
                    case "blockId" -> blockId = in.nextString();
                    case "properties" -> {
                        if (in.peek() == JsonToken.NULL) {
                            in.nextNull();
                        } else {
                            in.beginObject();
                            while (in.hasNext()) {
                                props.put(in.nextName(), in.nextString());
                            }
                            in.endObject();
                        }
                    }
                    default -> in.skipValue();
                }
            }
            in.endObject();
            if (blockId == null) {
                throw new JsonParseException("Missing blockId in BlockStateSpec");
            }
            return new BlockStateSpec(blockId, props);
        }
    }

    private static final class BoundingBox3iAdapter extends TypeAdapter<BoundingBox3i> {
        @Override
        public void write(JsonWriter out, BoundingBox3i value) throws IOException {
            if (value == null) {
                out.nullValue();
                return;
            }
            out.beginObject();
            out.name("min").value(value.min().toKeyString());
            out.name("max").value(value.max().toKeyString());
            out.endObject();
        }

        @Override
        public BoundingBox3i read(JsonReader in) throws IOException {
            if (in.peek() == JsonToken.NULL) {
                in.nextNull();
                return null;
            }
            BlockPos3i min = null;
            BlockPos3i max = null;
            in.beginObject();
            while (in.hasNext()) {
                switch (in.nextName()) {
                    case "min" -> min = BlockPos3i.fromKeyString(in.nextString());
                    case "max" -> max = BlockPos3i.fromKeyString(in.nextString());
                    default -> in.skipValue();
                }
            }
            in.endObject();
            if (min == null || max == null) {
                throw new JsonParseException("Missing min/max in BoundingBox3i");
            }
            return new BoundingBox3i(min, max);
        }
    }

    private static final class BlueprintAdapter extends TypeAdapter<Blueprint> {
        @Override
        public void write(JsonWriter out, Blueprint value) throws IOException {
            if (value == null) {
                out.nullValue();
                return;
            }
            out.beginObject();
            out.name("id").value(value.id());
            out.name("name").value(value.name());
            out.name("bounds");
            BOUNDING_BOX_ADAPTER.write(out, value.bounds());
            out.name("blocks");
            BLOCK_MAP_ADAPTER.write(out, value.blocks());
            out.name("supportAnchors").beginArray();
            for (BlockPos3i anchor : value.supportAnchors()) {
                out.value(anchor.toKeyString());
            }
            out.endArray();
            out.endObject();
        }

        @Override
        public Blueprint read(JsonReader in) throws IOException {
            if (in.peek() == JsonToken.NULL) {
                in.nextNull();
                return null;
            }
            String id = null;
            String name = null;
            BoundingBox3i bounds = null;
            Map<BlockPos3i, BlockStateSpec> blocks = Collections.emptyMap();
            List<BlockPos3i> supportAnchors = new ArrayList<>();
            in.beginObject();
            while (in.hasNext()) {
                switch (in.nextName()) {
                    case "id" -> id = in.nextString();
                    case "name" -> name = in.nextString();
                    case "bounds" -> bounds = BOUNDING_BOX_ADAPTER.read(in);
                    case "blocks" -> blocks = BLOCK_MAP_ADAPTER.read(in);
                    case "supportAnchors" -> {
                        in.beginArray();
                        while (in.hasNext()) {
                            supportAnchors.add(BlockPos3i.fromKeyString(in.nextString()));
                        }
                        in.endArray();
                    }
                    default -> in.skipValue();
                }
            }
            in.endObject();
            if (id == null || name == null || bounds == null) {
                throw new JsonParseException("Missing required Blueprint field(s)");
            }
            return new Blueprint(id, name, bounds, blocks, supportAnchors);
        }
    }
}
