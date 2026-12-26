package dev.mine3d.body.json;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonPrimitive;
import dev.mine3d.body.Goal;
import dev.mine3d.body.ReflexAction;
import dev.mine3d.body.ReflexDecision;
import dev.mine3d.body.ReflexReason;
import dev.mine3d.spatial.BlockPos3i;
import dev.mine3d.spatial.DimensionId;
import dev.mine3d.spatial.RelativeVec3;
import dev.mine3d.spatial.json.BlockPos3iKeyAdapter;
import dev.mine3d.spatial.json.SealedTypeAdapterFactory;

import java.util.LinkedHashMap;
import java.util.Map;

public final class BodyJson {
    private BodyJson() {
    }

    public static Gson createGson() {
        SealedTypeAdapterFactory<Goal> goalFactory = SealedTypeAdapterFactory.of(Goal.class)
            .register(
                "travel_to",
                Goal.TravelTo.class,
                (goal, out) -> {
                    out.addProperty("dimension", goal.dimension().value());
                    out.addProperty("target", goal.target().toKeyString());
                    out.addProperty("arrivalRadius", goal.arrivalRadius());
                },
                obj -> new Goal.TravelTo(
                    new DimensionId(requireString(obj, "dimension")),
                    requirePos(obj, "target"),
                    requireDouble(obj, "arrivalRadius")
                )
            )
            .register(
                "gather_materials",
                Goal.GatherMaterials.class,
                (goal, out) -> {
                    JsonObject counts = new JsonObject();
                    for (Map.Entry<String, Integer> entry : goal.itemCounts().entrySet()) {
                        counts.addProperty(entry.getKey(), entry.getValue());
                    }
                    out.add("itemCounts", counts);
                },
                obj -> new Goal.GatherMaterials(requireIntMap(obj, "itemCounts"))
            )
            .register(
                "build_blueprint",
                Goal.BuildBlueprint.class,
                (goal, out) -> {
                    out.addProperty("blueprintId", goal.blueprintId());
                    out.addProperty("anchor", goal.anchor().toKeyString());
                    out.addProperty("mode", goal.mode());
                },
                obj -> new Goal.BuildBlueprint(
                    requireString(obj, "blueprintId"),
                    requirePos(obj, "anchor"),
                    requireString(obj, "mode")
                )
            )
            .register(
                "follow_entity",
                Goal.FollowEntity.class,
                (goal, out) -> {
                    out.addProperty("entityId", goal.entityId());
                    out.addProperty("targetDistance", goal.targetDistance());
                },
                obj -> new Goal.FollowEntity(
                    requireString(obj, "entityId"),
                    requireDouble(obj, "targetDistance")
                )
            )
            .register(
                "explore_radius",
                Goal.ExploreRadius.class,
                (goal, out) -> {
                    out.addProperty("center", goal.center().toKeyString());
                    out.addProperty("radiusBlocks", goal.radiusBlocks());
                },
                obj -> new Goal.ExploreRadius(
                    requirePos(obj, "center"),
                    requireInt(obj, "radiusBlocks")
                )
            )
            .register(
                "idle_guard",
                Goal.IdleGuard.class,
                (goal, out) -> {
                },
                obj -> new Goal.IdleGuard()
            )
            .build();

        SealedTypeAdapterFactory<ReflexDecision> reflexFactory = SealedTypeAdapterFactory.of(ReflexDecision.class)
            .register(
                "allow",
                ReflexDecision.Allow.class,
                (decision, out) -> {
                },
                obj -> new ReflexDecision.Allow()
            )
            .register(
                "override",
                ReflexDecision.Override.class,
                (decision, out) -> {
                    out.addProperty("action", decision.action().name());
                    out.addProperty("reason", decision.reason().name());
                    if (decision.hazardPos() != null) {
                        out.addProperty("hazardPos", decision.hazardPos().toKeyString());
                    }
                    out.addProperty("suggestedDetour", decision.suggestedDetour());
                    if (decision.escapeVector() != null) {
                        JsonObject vec = new JsonObject();
                        vec.addProperty("forward", decision.escapeVector().forward());
                        vec.addProperty("right", decision.escapeVector().right());
                        vec.addProperty("up", decision.escapeVector().up());
                        out.add("escapeVector", vec);
                    }
                },
                obj -> new ReflexDecision.Override(
                    parseEnum(ReflexAction.class, requireString(obj, "action")),
                    parseEnum(ReflexReason.class, requireString(obj, "reason")),
                    optionalPos(obj, "hazardPos"),
                    requireBoolean(obj, "suggestedDetour"),
                    optionalVec(obj, "escapeVector")
                )
            )
            .build();

        return new GsonBuilder()
            .registerTypeAdapter(BlockPos3i.class, new BlockPos3iKeyAdapter())
            .registerTypeAdapterFactory(goalFactory)
            .registerTypeAdapterFactory(reflexFactory)
            .create();
    }

    private static String requireString(JsonObject obj, String field) {
        JsonElement el = obj.get(field);
        if (!(el instanceof JsonPrimitive p) || !p.isString()) {
            throw new JsonParseException("Missing or non-string field: " + field);
        }
        return p.getAsString();
    }

    private static int requireInt(JsonObject obj, String field) {
        JsonElement el = obj.get(field);
        if (!(el instanceof JsonPrimitive p) || !p.isNumber()) {
            throw new JsonParseException("Missing or non-numeric field: " + field);
        }
        return p.getAsInt();
    }

    private static double requireDouble(JsonObject obj, String field) {
        JsonElement el = obj.get(field);
        if (!(el instanceof JsonPrimitive p) || !p.isNumber()) {
            throw new JsonParseException("Missing or non-numeric field: " + field);
        }
        return p.getAsDouble();
    }

    private static boolean requireBoolean(JsonObject obj, String field) {
        JsonElement el = obj.get(field);
        if (!(el instanceof JsonPrimitive p) || !p.isBoolean()) {
            throw new JsonParseException("Missing or non-boolean field: " + field);
        }
        return p.getAsBoolean();
    }

    private static BlockPos3i requirePos(JsonObject obj, String field) {
        try {
            return BlockPos3i.fromKeyString(requireString(obj, field));
        } catch (IllegalArgumentException e) {
            throw new JsonParseException("Invalid BlockPos3i in field: " + field, e);
        }
    }

    private static BlockPos3i optionalPos(JsonObject obj, String field) {
        JsonElement el = obj.get(field);
        if (el == null || el.isJsonNull()) {
            return null;
        }
        if (!(el instanceof JsonPrimitive p) || !p.isString()) {
            throw new JsonParseException("Non-string BlockPos3i field: " + field);
        }
        try {
            return BlockPos3i.fromKeyString(p.getAsString());
        } catch (IllegalArgumentException e) {
            throw new JsonParseException("Invalid BlockPos3i in field: " + field, e);
        }
    }

    private static RelativeVec3 optionalVec(JsonObject obj, String field) {
        JsonElement el = obj.get(field);
        if (el == null || el.isJsonNull()) {
            return null;
        }
        if (!el.isJsonObject()) {
            throw new JsonParseException("Expected object for field: " + field);
        }
        JsonObject vec = el.getAsJsonObject();
        return new RelativeVec3(
            requireInt(vec, "forward"),
            requireInt(vec, "right"),
            requireInt(vec, "up")
        );
    }

    private static Map<String, Integer> requireIntMap(JsonObject obj, String field) {
        JsonElement el = obj.get(field);
        if (el == null || !el.isJsonObject()) {
            throw new JsonParseException("Missing or non-object field: " + field);
        }
        Map<String, Integer> map = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> entry : el.getAsJsonObject().entrySet()) {
            if (!(entry.getValue() instanceof JsonPrimitive p) || !p.isNumber()) {
                throw new JsonParseException("Non-numeric value for key '" + entry.getKey() + "' in " + field);
            }
            map.put(entry.getKey(), p.getAsInt());
        }
        return map;
    }

    private static <E extends Enum<E>> E parseEnum(Class<E> enumType, String value) {
        try {
            return Enum.valueOf(enumType, value);
        } catch (IllegalArgumentException e) {
            throw new JsonParseException("Unknown " + enumType.getSimpleName() + ": " + value, e);
        }
    }
}
