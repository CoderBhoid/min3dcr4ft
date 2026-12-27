package dev.mine3d.spatial.json;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.TypeAdapter;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.google.gson.stream.JsonWriter;
import dev.mine3d.spatial.BlockPos3i;
import dev.mine3d.spatial.CellKey;
import dev.mine3d.spatial.DimensionId;
import dev.mine3d.spatial.EntitySighting;
import dev.mine3d.spatial.ExposedVoxel;
import dev.mine3d.spatial.FeatureTag;
import dev.mine3d.spatial.HazardKind;
import dev.mine3d.spatial.HazardMarker;
import dev.mine3d.spatial.InteractableKind;
import dev.mine3d.spatial.InteractableRecord;
import dev.mine3d.spatial.Landmark;
import dev.mine3d.spatial.SalienceAlert;
import dev.mine3d.spatial.SpatialCell;
import dev.mine3d.spatial.SpatialWorldSnapshot;
import dev.mine3d.spatial.SurfaceColumn;
import dev.mine3d.spatial.WorldEvent;
import dev.mine3d.spatial.WorldId;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

public final class SpatialJson {
    private static final TypeAdapter<BlockPos3i> POS_ADAPTER = new BlockPos3iKeyAdapter();
    private static final TypeAdapter<DimensionId> DIMENSION_ADAPTER = stringRecordAdapter(DimensionId::value, DimensionId::new);
    private static final TypeAdapter<WorldId> WORLD_ID_ADAPTER = stringRecordAdapter(WorldId::value, WorldId::new);
    private static final TypeAdapter<FeatureTag> FEATURE_TAG_ADAPTER = stringRecordAdapter(FeatureTag::value, FeatureTag::new);
    private static final TypeAdapter<CellKey> CELL_KEY_ADAPTER = cellKeyAdapter();
    private static final TypeAdapter<ExposedVoxel> EXPOSED_VOXEL_ADAPTER = exposedVoxelAdapter();
    private static final TypeAdapter<SurfaceColumn> SURFACE_COLUMN_ADAPTER = surfaceColumnAdapter();
    private static final TypeAdapter<InteractableRecord> INTERACTABLE_ADAPTER = interactableAdapter();
    private static final TypeAdapter<HazardMarker> HAZARD_ADAPTER = hazardAdapter();
    private static final TypeAdapter<EntitySighting> ENTITY_ADAPTER = entityAdapter();
    private static final TypeAdapter<Landmark> LANDMARK_ADAPTER = landmarkAdapter();
    private static final TypeAdapter<SpatialCell> SPATIAL_CELL_ADAPTER = spatialCellAdapter();
    private static final TypeAdapter<SpatialWorldSnapshot> SNAPSHOT_ADAPTER = snapshotAdapter();

    private static final SealedTypeAdapterFactory<SalienceAlert> SALIENCE_ALERT_FACTORY = buildSalienceAlertFactory();
    private static final Gson SALIENCE_GSON = new GsonBuilder()
        .registerTypeAdapterFactory(SALIENCE_ALERT_FACTORY)
        .create();
    private static final SealedTypeAdapterFactory<WorldEvent> WORLD_EVENT_FACTORY = buildWorldEventFactory();

    private SpatialJson() {
    }

    public static Gson createGson() {
        return new GsonBuilder()
            .registerTypeAdapter(BlockPos3i.class, POS_ADAPTER)
            .registerTypeAdapter(DimensionId.class, DIMENSION_ADAPTER)
            .registerTypeAdapter(WorldId.class, WORLD_ID_ADAPTER)
            .registerTypeAdapter(FeatureTag.class, FEATURE_TAG_ADAPTER)
            .registerTypeAdapter(CellKey.class, CELL_KEY_ADAPTER)
            .registerTypeAdapter(ExposedVoxel.class, EXPOSED_VOXEL_ADAPTER)
            .registerTypeAdapter(SurfaceColumn.class, SURFACE_COLUMN_ADAPTER)
            .registerTypeAdapter(InteractableRecord.class, INTERACTABLE_ADAPTER)
            .registerTypeAdapter(HazardMarker.class, HAZARD_ADAPTER)
            .registerTypeAdapter(EntitySighting.class, ENTITY_ADAPTER)
            .registerTypeAdapter(Landmark.class, LANDMARK_ADAPTER)
            .registerTypeAdapter(SpatialCell.class, SPATIAL_CELL_ADAPTER)
            .registerTypeAdapter(SpatialWorldSnapshot.class, SNAPSHOT_ADAPTER)
            .registerTypeAdapterFactory(new BlockPos3iMapTypeAdapterFactory())
            .registerTypeAdapterFactory(SALIENCE_ALERT_FACTORY)
            .registerTypeAdapterFactory(WORLD_EVENT_FACTORY)
            .create();
    }

    private static <T> TypeAdapter<T> stringRecordAdapter(
        java.util.function.Function<T, String> toStr,
        java.util.function.Function<String, T> fromStr
    ) {
        return new TypeAdapter<>() {
            @Override
            public void write(JsonWriter out, T value) throws IOException {
                if (value == null) {
                    out.nullValue();
                    return;
                }
                out.value(toStr.apply(value));
            }

            @Override
            public T read(JsonReader in) throws IOException {
                if (in.peek() == JsonToken.NULL) {
                    in.nextNull();
                    return null;
                }
                return fromStr.apply(in.nextString());
            }
        };
    }

    private static TypeAdapter<CellKey> cellKeyAdapter() {
        return new TypeAdapter<>() {
            @Override
            public void write(JsonWriter out, CellKey value) throws IOException {
                if (value == null) {
                    out.nullValue();
                    return;
                }
                out.beginObject();
                out.name("dimension").value(value.dimension().value());
                out.name("cx").value(value.cx());
                out.name("cy").value(value.cy());
                out.name("cz").value(value.cz());
                out.endObject();
            }

            @Override
            public CellKey read(JsonReader in) throws IOException {
                if (in.peek() == JsonToken.NULL) {
                    in.nextNull();
                    return null;
                }
                String dimension = null;
                Integer cx = null;
                Integer cy = null;
                Integer cz = null;
                in.beginObject();
                while (in.hasNext()) {
                    switch (in.nextName()) {
                        case "dimension" -> dimension = in.nextString();
                        case "cx" -> cx = in.nextInt();
                        case "cy" -> cy = in.nextInt();
                        case "cz" -> cz = in.nextInt();
                        default -> in.skipValue();
                    }
                }
                in.endObject();
                if (dimension == null || cx == null || cy == null || cz == null) {
                    throw new JsonParseException("Incomplete CellKey object");
                }
                return new CellKey(new DimensionId(dimension), cx, cy, cz);
            }
        };
    }

    private static TypeAdapter<ExposedVoxel> exposedVoxelAdapter() {
        return new TypeAdapter<>() {
            @Override
            public void write(JsonWriter out, ExposedVoxel value) throws IOException {
                if (value == null) {
                    out.nullValue();
                    return;
                }
                out.beginObject();
                out.name("y").value(value.y());
                out.name("blockId").value(value.blockId());
                out.name("walkable").value(value.walkable());
                out.name("fluid").value(value.fluid());
                out.name("hazardous").value(value.hazardous());
                out.endObject();
            }

            @Override
            public ExposedVoxel read(JsonReader in) throws IOException {
                if (in.peek() == JsonToken.NULL) {
                    in.nextNull();
                    return null;
                }
                Integer y = null;
                String blockId = null;
                Boolean walkable = null;
                Boolean fluid = null;
                Boolean hazardous = null;
                in.beginObject();
                while (in.hasNext()) {
                    switch (in.nextName()) {
                        case "y" -> y = in.nextInt();
                        case "blockId" -> blockId = in.nextString();
                        case "walkable" -> walkable = in.nextBoolean();
                        case "fluid" -> fluid = in.nextBoolean();
                        case "hazardous" -> hazardous = in.nextBoolean();
                        default -> in.skipValue();
                    }
                }
                in.endObject();
                if (y == null || blockId == null || walkable == null || fluid == null || hazardous == null) {
                    throw new JsonParseException("Incomplete ExposedVoxel object");
                }
                return new ExposedVoxel(y, blockId, walkable, fluid, hazardous);
            }
        };
    }

    private static TypeAdapter<SurfaceColumn> surfaceColumnAdapter() {
        return new TypeAdapter<>() {
            @Override
            public void write(JsonWriter out, SurfaceColumn value) throws IOException {
                if (value == null) {
                    out.nullValue();
                    return;
                }
                out.beginObject();
                out.name("localX").value(value.localX());
                out.name("localZ").value(value.localZ());
                out.name("voxels");
                writeList(out, value.voxels(), EXPOSED_VOXEL_ADAPTER);
                out.endObject();
            }

            @Override
            public SurfaceColumn read(JsonReader in) throws IOException {
                if (in.peek() == JsonToken.NULL) {
                    in.nextNull();
                    return null;
                }
                Integer localX = null;
                Integer localZ = null;
                List<ExposedVoxel> voxels = List.of();
                in.beginObject();
                while (in.hasNext()) {
                    switch (in.nextName()) {
                        case "localX" -> localX = in.nextInt();
                        case "localZ" -> localZ = in.nextInt();
                        case "voxels" -> voxels = readList(in, EXPOSED_VOXEL_ADAPTER);
                        default -> in.skipValue();
                    }
                }
                in.endObject();
                if (localX == null || localZ == null) {
                    throw new JsonParseException("Incomplete SurfaceColumn object");
                }
                return new SurfaceColumn(localX, localZ, voxels);
            }
        };
    }

    private static TypeAdapter<InteractableRecord> interactableAdapter() {
        return new TypeAdapter<>() {
            @Override
            public void write(JsonWriter out, InteractableRecord value) throws IOException {
                if (value == null) {
                    out.nullValue();
                    return;
                }
                out.beginObject();
                out.name("pos");
                POS_ADAPTER.write(out, value.pos());
                out.name("kind").value(value.kind().name());
                out.name("blockId").value(value.blockId());
                out.name("containerSummary");
                out.beginObject();
                TreeMap<String, Integer> sorted = new TreeMap<>(value.containerSummary());
                for (Map.Entry<String, Integer> entry : sorted.entrySet()) {
                    out.name(entry.getKey()).value(entry.getValue());
                }
                out.endObject();
                out.name("observedTick").value(value.observedTick());
                out.endObject();
            }

            @Override
            public InteractableRecord read(JsonReader in) throws IOException {
                if (in.peek() == JsonToken.NULL) {
                    in.nextNull();
                    return null;
                }
                BlockPos3i pos = null;
                String kind = null;
                String blockId = null;
                Map<String, Integer> summary = new LinkedHashMap<>();
                Long observedTick = null;
                in.beginObject();
                while (in.hasNext()) {
                    switch (in.nextName()) {
                        case "pos" -> pos = POS_ADAPTER.read(in);
                        case "kind" -> kind = in.nextString();
                        case "blockId" -> blockId = in.nextString();
                        case "containerSummary" -> {
                            in.beginObject();
                            while (in.hasNext()) {
                                summary.put(in.nextName(), in.nextInt());
                            }
                            in.endObject();
                        }
                        case "observedTick" -> observedTick = in.nextLong();
                        default -> in.skipValue();
                    }
                }
                in.endObject();
                if (pos == null || kind == null || blockId == null || observedTick == null) {
                    throw new JsonParseException("Incomplete InteractableRecord object");
                }
                return new InteractableRecord(pos, InteractableKind.valueOf(kind), blockId, summary, observedTick);
            }
        };
    }

    private static TypeAdapter<HazardMarker> hazardAdapter() {
        return new TypeAdapter<>() {
            @Override
            public void write(JsonWriter out, HazardMarker value) throws IOException {
                if (value == null) {
                    out.nullValue();
                    return;
                }
                out.beginObject();
                out.name("pos");
                POS_ADAPTER.write(out, value.pos());
                out.name("kind").value(value.kind().name());
                out.name("severity").value(value.severity());
                out.name("observedTick").value(value.observedTick());
                out.endObject();
            }

            @Override
            public HazardMarker read(JsonReader in) throws IOException {
                if (in.peek() == JsonToken.NULL) {
                    in.nextNull();
                    return null;
                }
                BlockPos3i pos = null;
                String kind = null;
                Integer severity = null;
                Long observedTick = null;
                in.beginObject();
                while (in.hasNext()) {
                    switch (in.nextName()) {
                        case "pos" -> pos = POS_ADAPTER.read(in);
                        case "kind" -> kind = in.nextString();
                        case "severity" -> severity = in.nextInt();
                        case "observedTick" -> observedTick = in.nextLong();
                        default -> in.skipValue();
                    }
                }
                in.endObject();
                if (pos == null || kind == null || severity == null || observedTick == null) {
                    throw new JsonParseException("Incomplete HazardMarker object");
                }
                return new HazardMarker(pos, HazardKind.valueOf(kind), severity, observedTick);
            }
        };
    }

    private static TypeAdapter<EntitySighting> entityAdapter() {
        return new TypeAdapter<>() {
            @Override
            public void write(JsonWriter out, EntitySighting value) throws IOException {
                if (value == null) {
                    out.nullValue();
                    return;
                }
                out.beginObject();
                out.name("entityId").value(value.entityId());
                out.name("type").value(value.type());
                out.name("lastPos");
                POS_ADAPTER.write(out, value.lastPos());
                out.name("lastSeenTick").value(value.lastSeenTick());
                out.name("ttlTicks").value(value.ttlTicks());
                out.endObject();
            }

            @Override
            public EntitySighting read(JsonReader in) throws IOException {
                if (in.peek() == JsonToken.NULL) {
                    in.nextNull();
                    return null;
                }
                String entityId = null;
                String type = null;
                BlockPos3i lastPos = null;
                Long lastSeenTick = null;
                Long ttlTicks = null;
                in.beginObject();
                while (in.hasNext()) {
                    switch (in.nextName()) {
                        case "entityId" -> entityId = in.nextString();
                        case "type" -> type = in.nextString();
                        case "lastPos" -> lastPos = POS_ADAPTER.read(in);
                        case "lastSeenTick" -> lastSeenTick = in.nextLong();
                        case "ttlTicks" -> ttlTicks = in.nextLong();
                        default -> in.skipValue();
                    }
                }
                in.endObject();
                if (entityId == null || type == null || lastPos == null || lastSeenTick == null || ttlTicks == null) {
                    throw new JsonParseException("Incomplete EntitySighting object");
                }
                return new EntitySighting(entityId, type, lastPos, lastSeenTick, ttlTicks);
            }
        };
    }

    private static TypeAdapter<Landmark> landmarkAdapter() {
        return new TypeAdapter<>() {
            @Override
            public void write(JsonWriter out, Landmark value) throws IOException {
                if (value == null) {
                    out.nullValue();
                    return;
                }
                out.beginObject();
                out.name("name").value(value.name());
                out.name("dimension").value(value.dimension().value());
                out.name("pos");
                POS_ADAPTER.write(out, value.pos());
                out.name("notes").value(value.notes());
                out.endObject();
            }

            @Override
            public Landmark read(JsonReader in) throws IOException {
                if (in.peek() == JsonToken.NULL) {
                    in.nextNull();
                    return null;
                }
                String name = null;
                String dimension = null;
                BlockPos3i pos = null;
                String notes = "";
                in.beginObject();
                while (in.hasNext()) {
                    switch (in.nextName()) {
                        case "name" -> name = in.nextString();
                        case "dimension" -> dimension = in.nextString();
                        case "pos" -> pos = POS_ADAPTER.read(in);
                        case "notes" -> notes = in.nextString();
                        default -> in.skipValue();
                    }
                }
                in.endObject();
                if (name == null || dimension == null || pos == null) {
                    throw new JsonParseException("Incomplete Landmark object");
                }
                return new Landmark(name, new DimensionId(dimension), pos, notes);
            }
        };
    }

    private static TypeAdapter<SpatialCell> spatialCellAdapter() {
        TypeAdapter<Map<BlockPos3i, InteractableRecord>> interactableMapAdapter =
            BlockPos3iMapTypeAdapterFactory.mapAdapter(INTERACTABLE_ADAPTER);
        TypeAdapter<Map<BlockPos3i, HazardMarker>> hazardMapAdapter =
            BlockPos3iMapTypeAdapterFactory.mapAdapter(HAZARD_ADAPTER);
        return new TypeAdapter<>() {
            @Override
            public void write(JsonWriter out, SpatialCell value) throws IOException {
                if (value == null) {
                    out.nullValue();
                    return;
                }
                out.beginObject();
                out.name("key");
                CELL_KEY_ADAPTER.write(out, value.key());
                out.name("sectionTopY");
                out.beginArray();
                for (int height : value.sectionTopYCopy()) {
                    out.value(height);
                }
                out.endArray();
                out.name("surfaceColumns");
                writeList(out, value.surfaceColumns(), SURFACE_COLUMN_ADAPTER);
                out.name("features");
                List<FeatureTag> sortedTags = new ArrayList<>(value.features());
                sortedTags.sort(Comparator.comparing(FeatureTag::value));
                writeList(out, sortedTags, FEATURE_TAG_ADAPTER);
                out.name("interactables");
                interactableMapAdapter.write(out, value.interactables());
                out.name("hazards");
                hazardMapAdapter.write(out, value.hazards());
                out.name("entities");
                out.beginObject();
                TreeMap<String, EntitySighting> sortedEntities = new TreeMap<>(value.entities());
                for (Map.Entry<String, EntitySighting> entry : sortedEntities.entrySet()) {
                    out.name(entry.getKey());
                    ENTITY_ADAPTER.write(out, entry.getValue());
                }
                out.endObject();
                out.name("lastObservedTick").value(value.lastObservedTick());
                out.name("observedByAgentId").value(value.observedByAgentId());
                out.endObject();
            }

            @Override
            public SpatialCell read(JsonReader in) throws IOException {
                if (in.peek() == JsonToken.NULL) {
                    in.nextNull();
                    return null;
                }
                CellKey key = null;
                int[] sectionTopY = null;
                List<SurfaceColumn> columns = List.of();
                Set<FeatureTag> features = Set.of();
                Map<BlockPos3i, InteractableRecord> interactables = Map.of();
                Map<BlockPos3i, HazardMarker> hazards = Map.of();
                Map<String, EntitySighting> entities = new LinkedHashMap<>();
                Long lastObservedTick = null;
                String agentId = null;

                in.beginObject();
                while (in.hasNext()) {
                    switch (in.nextName()) {
                        case "key" -> key = CELL_KEY_ADAPTER.read(in);
                        case "sectionTopY" -> {
                            List<Integer> list = new ArrayList<>(SpatialCell.HEIGHTMAP_LENGTH);
                            in.beginArray();
                            while (in.hasNext()) {
                                list.add(in.nextInt());
                            }
                            in.endArray();
                            sectionTopY = list.stream().mapToInt(Integer::intValue).toArray();
                        }
                        case "surfaceColumns" -> columns = readList(in, SURFACE_COLUMN_ADAPTER);
                        case "features" -> features = new LinkedHashSet<>(readList(in, FEATURE_TAG_ADAPTER));
                        case "interactables" -> interactables = interactableMapAdapter.read(in);
                        case "hazards" -> hazards = hazardMapAdapter.read(in);
                        case "entities" -> {
                            in.beginObject();
                            while (in.hasNext()) {
                                entities.put(in.nextName(), ENTITY_ADAPTER.read(in));
                            }
                            in.endObject();
                        }
                        case "lastObservedTick" -> lastObservedTick = in.nextLong();
                        case "observedByAgentId" -> agentId = in.nextString();
                        default -> in.skipValue();
                    }
                }
                in.endObject();
                if (key == null || sectionTopY == null || lastObservedTick == null || agentId == null) {
                    throw new JsonParseException("Incomplete SpatialCell object");
                }
                return new SpatialCell(
                    key, sectionTopY, columns, features, interactables, hazards, entities, lastObservedTick, agentId
                );
            }
        };
    }

    private static TypeAdapter<SpatialWorldSnapshot> snapshotAdapter() {
        return new TypeAdapter<>() {
            @Override
            public void write(JsonWriter out, SpatialWorldSnapshot value) throws IOException {
                if (value == null) {
                    out.nullValue();
                    return;
                }
                out.beginObject();
                out.name("schemaVersion").value(value.schemaVersion());
                out.name("cells");
                writeList(out, value.cells(), SPATIAL_CELL_ADAPTER);
                out.name("landmarks");
                writeList(out, value.landmarks(), LANDMARK_ADAPTER);
                out.endObject();
            }

            @Override
            public SpatialWorldSnapshot read(JsonReader in) throws IOException {
                if (in.peek() == JsonToken.NULL) {
                    in.nextNull();
                    return null;
                }
                int schemaVersion = SpatialWorldSnapshot.CURRENT_SCHEMA_VERSION;
                List<SpatialCell> cells = List.of();
                List<Landmark> landmarks = List.of();
                in.beginObject();
                while (in.hasNext()) {
                    switch (in.nextName()) {
                        case "schemaVersion" -> schemaVersion = in.nextInt();
                        case "cells" -> cells = readList(in, SPATIAL_CELL_ADAPTER);
                        case "landmarks" -> landmarks = readList(in, LANDMARK_ADAPTER);
                        default -> in.skipValue();
                    }
                }
                in.endObject();
                return new SpatialWorldSnapshot(schemaVersion, cells, landmarks);
            }
        };
    }

    private static SealedTypeAdapterFactory<SalienceAlert> buildSalienceAlertFactory() {
        return SealedTypeAdapterFactory.of(SalienceAlert.class)
            .register(
                "cell_first_observed",
                SalienceAlert.CellFirstObserved.class,
                (alert, obj) -> {
                    obj.add("key", cellKeyToJson(alert.key()));
                    obj.addProperty("tick", alert.tick());
                },
                obj -> new SalienceAlert.CellFirstObserved(
                    cellKeyFromJson(obj.getAsJsonObject("key")),
                    obj.get("tick").getAsLong()
                )
            )
            .register(
                "hazard_appeared",
                SalienceAlert.HazardAppeared.class,
                (alert, obj) -> {
                    obj.add("key", cellKeyToJson(alert.key()));
                    obj.add("hazard", hazardToJson(alert.hazard()));
                    obj.addProperty("tick", alert.tick());
                },
                obj -> new SalienceAlert.HazardAppeared(
                    cellKeyFromJson(obj.getAsJsonObject("key")),
                    hazardFromJson(obj.getAsJsonObject("hazard")),
                    obj.get("tick").getAsLong()
                )
            )
            .register(
                "interactable_changed",
                SalienceAlert.InteractableChanged.class,
                (alert, obj) -> {
                    obj.add("key", cellKeyToJson(alert.key()));
                    obj.addProperty("pos", alert.pos().toKeyString());
                    obj.addProperty("kind", alert.kind().name());
                    obj.addProperty("change", alert.change().name());
                    obj.addProperty("tick", alert.tick());
                },
                obj -> new SalienceAlert.InteractableChanged(
                    cellKeyFromJson(obj.getAsJsonObject("key")),
                    BlockPos3i.fromKeyString(obj.get("pos").getAsString()),
                    InteractableKind.valueOf(obj.get("kind").getAsString()),
                    SalienceAlert.ChangeKind.valueOf(obj.get("change").getAsString()),
                    obj.get("tick").getAsLong()
                )
            )
            .register(
                "blueprint_block_modified",
                SalienceAlert.BlueprintBlockModified.class,
                (alert, obj) -> {
                    obj.add("key", cellKeyToJson(alert.key()));
                    obj.addProperty("pos", alert.pos().toKeyString());
                    obj.addProperty("expectedBlockId", alert.expectedBlockId());
                    obj.addProperty("actualBlockId", alert.actualBlockId());
                    obj.addProperty("tick", alert.tick());
                },
                obj -> new SalienceAlert.BlueprintBlockModified(
                    cellKeyFromJson(obj.getAsJsonObject("key")),
                    BlockPos3i.fromKeyString(obj.get("pos").getAsString()),
                    obj.get("expectedBlockId").getAsString(),
                    obj.get("actualBlockId").getAsString(),
                    obj.get("tick").getAsLong()
                )
            )
            .register(
                "planned_site_cleared",
                SalienceAlert.PlannedSiteCleared.class,
                (alert, obj) -> {
                    obj.add("key", cellKeyToJson(alert.key()));
                    obj.addProperty("siteId", alert.siteId());
                    obj.addProperty("removedBlocks", alert.removedBlocks());
                    obj.addProperty("tick", alert.tick());
                },
                obj -> new SalienceAlert.PlannedSiteCleared(
                    cellKeyFromJson(obj.getAsJsonObject("key")),
                    obj.get("siteId").getAsString(),
                    obj.get("removedBlocks").getAsInt(),
                    obj.get("tick").getAsLong()
                )
            )
            .build();
    }

    private static SealedTypeAdapterFactory<WorldEvent> buildWorldEventFactory() {
        return SealedTypeAdapterFactory.of(WorldEvent.class)
            .register(
                "audio_ping",
                WorldEvent.AudioPing.class,
                (event, obj) -> {
                    obj.addProperty("soundId", event.soundId());
                    obj.addProperty("relativeDirection", event.relativeDirection());
                    obj.addProperty("distance", event.distance());
                    obj.addProperty("tick", event.tick());
                },
                obj -> new WorldEvent.AudioPing(
                    obj.get("soundId").getAsString(),
                    obj.get("relativeDirection").getAsString(),
                    obj.get("distance").getAsDouble(),
                    obj.get("tick").getAsLong()
                )
            )
            .register(
                "damage_taken",
                WorldEvent.DamageTaken.class,
                (event, obj) -> {
                    obj.addProperty("source", event.source());
                    obj.addProperty("amount", event.amount());
                    obj.addProperty("tick", event.tick());
                },
                obj -> new WorldEvent.DamageTaken(
                    obj.get("source").getAsString(),
                    obj.get("amount").getAsFloat(),
                    obj.get("tick").getAsLong()
                )
            )
            .register(
                "chat_message",
                WorldEvent.ChatMessage.class,
                (event, obj) -> {
                    obj.addProperty("sender", event.sender());
                    obj.addProperty("text", event.text());
                    obj.addProperty("tick", event.tick());
                    obj.addProperty("isSelf", event.isSelf());
                },
                obj -> {
                    JsonElement isSelfEl = obj.get("isSelf");
                    boolean isSelf = isSelfEl != null && !isSelfEl.isJsonNull() && isSelfEl.getAsBoolean();
                    return new WorldEvent.ChatMessage(
                        obj.get("sender").getAsString(),
                        obj.get("text").getAsString(),
                        obj.get("tick").getAsLong(),
                        isSelf
                    );
                }
            )
            .register(
                "reflex_interrupt",
                WorldEvent.ReflexInterrupt.class,
                (event, obj) -> {
                    obj.addProperty("reason", event.reason());
                    obj.addProperty("pos", event.pos().toKeyString());
                    obj.addProperty("suggestedDetour", event.suggestedDetour());
                    obj.addProperty("tick", event.tick());
                },
                obj -> new WorldEvent.ReflexInterrupt(
                    obj.get("reason").getAsString(),
                    BlockPos3i.fromKeyString(obj.get("pos").getAsString()),
                    obj.get("suggestedDetour").getAsBoolean(),
                    obj.get("tick").getAsLong()
                )
            )
            .register(
                "salience_event",
                WorldEvent.SalienceEvent.class,
                (event, obj) -> obj.add("alert", SALIENCE_GSON.toJsonTree(event.alert(), SalienceAlert.class)),
                obj -> new WorldEvent.SalienceEvent(SALIENCE_GSON.fromJson(obj.get("alert"), SalienceAlert.class))
            )
            .register(
                "goal_completed",
                WorldEvent.GoalCompleted.class,
                (event, obj) -> {
                    obj.addProperty("goalType", event.goalType());
                    obj.addProperty("summary", event.summary());
                    obj.addProperty("finalPos", event.finalPos().toKeyString());
                    obj.addProperty("tick", event.tick());
                },
                obj -> new WorldEvent.GoalCompleted(
                    obj.get("goalType").getAsString(),
                    obj.get("summary").getAsString(),
                    BlockPos3i.fromKeyString(obj.get("finalPos").getAsString()),
                    obj.get("tick").getAsLong()
                )
            )
            .register(
                "build_completed",
                WorldEvent.BuildCompleted.class,
                (event, obj) -> {
                    obj.addProperty("mode", event.mode());
                    obj.addProperty("jobId", event.jobId());
                    obj.addProperty("blueprintId", event.blueprintId());
                    obj.addProperty("placedBlocks", event.placedBlocks());
                    obj.addProperty("totalBlocks", event.totalBlocks());
                    obj.addProperty("failedBlocks", event.failedBlocks());
                    obj.addProperty("isUndo", event.isUndo());
                    obj.addProperty("anchor", event.anchor().toKeyString());
                    obj.addProperty("tick", event.tick());
                },
                obj -> new WorldEvent.BuildCompleted(
                    obj.get("mode").getAsString(),
                    obj.get("jobId").getAsString(),
                    obj.get("blueprintId").getAsString(),
                    obj.get("placedBlocks").getAsInt(),
                    obj.get("totalBlocks").getAsInt(),
                    obj.get("failedBlocks").getAsInt(),
                    obj.get("isUndo").getAsBoolean(),
                    BlockPos3i.fromKeyString(obj.get("anchor").getAsString()),
                    obj.get("tick").getAsLong()
                )
            )
            .build();
    }

    private static JsonObject cellKeyToJson(CellKey key) {
        JsonObject obj = new JsonObject();
        obj.addProperty("dimension", key.dimension().value());
        obj.addProperty("cx", key.cx());
        obj.addProperty("cy", key.cy());
        obj.addProperty("cz", key.cz());
        return obj;
    }

    private static CellKey cellKeyFromJson(JsonObject obj) {
        return new CellKey(
            new DimensionId(obj.get("dimension").getAsString()),
            obj.get("cx").getAsInt(),
            obj.get("cy").getAsInt(),
            obj.get("cz").getAsInt()
        );
    }

    private static JsonObject hazardToJson(HazardMarker hazard) {
        JsonObject obj = new JsonObject();
        obj.addProperty("pos", hazard.pos().toKeyString());
        obj.addProperty("kind", hazard.kind().name());
        obj.addProperty("severity", hazard.severity());
        obj.addProperty("observedTick", hazard.observedTick());
        return obj;
    }

    private static HazardMarker hazardFromJson(JsonObject obj) {
        return new HazardMarker(
            BlockPos3i.fromKeyString(obj.get("pos").getAsString()),
            HazardKind.valueOf(obj.get("kind").getAsString()),
            obj.get("severity").getAsInt(),
            obj.get("observedTick").getAsLong()
        );
    }

    private static <T> void writeList(JsonWriter out, List<T> items, TypeAdapter<T> adapter) throws IOException {
        out.beginArray();
        for (T item : items) {
            adapter.write(out, item);
        }
        out.endArray();
    }

    private static <T> List<T> readList(JsonReader in, TypeAdapter<T> adapter) throws IOException {
        List<T> items = new ArrayList<>();
        in.beginArray();
        while (in.hasNext()) {
            items.add(adapter.read(in));
        }
        in.endArray();
        return items;
    }
}
