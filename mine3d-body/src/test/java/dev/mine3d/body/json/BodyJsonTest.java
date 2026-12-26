package dev.mine3d.body.json;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.mine3d.body.Goal;
import dev.mine3d.body.HazardProbe;
import dev.mine3d.body.ReflexAction;
import dev.mine3d.body.ReflexDecision;
import dev.mine3d.body.ReflexReason;
import dev.mine3d.spatial.BlockPos3i;
import dev.mine3d.spatial.DimensionId;
import dev.mine3d.spatial.HazardKind;
import dev.mine3d.spatial.RelativeVec3;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BodyJsonTest {
    private final Gson gson = BodyJson.createGson();

    @Test
    void roundTripsAllSixGoalVariantsWithTypeDiscriminatorAndKeyPosStrings() {
        List<Goal> goals = List.of(
            new Goal.TravelTo(new DimensionId("minecraft:overworld"), new BlockPos3i(12, 64, -8), 2.5),
            new Goal.GatherMaterials(Map.of("minecraft:oak_log", 16, "minecraft:cobblestone", 32)),
            new Goal.BuildBlueprint("cottage_v1", new BlockPos3i(100, 70, 200), "survival"),
            new Goal.FollowEntity("player-uuid-123", 3.0),
            new Goal.ExploreRadius(new BlockPos3i(-5, 63, 42), 24),
            new Goal.IdleGuard()
        );

        for (Goal goal : goals) {
            String json = gson.toJson(goal, Goal.class);
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
            assertTrue(obj.has("type"), "Missing type discriminator in " + json);
            if (goal instanceof Goal.TravelTo) {
                assertEquals("12,64,-8", obj.get("target").getAsString());
            } else if (goal instanceof Goal.BuildBlueprint) {
                assertEquals("100,70,200", obj.get("anchor").getAsString());
            } else if (goal instanceof Goal.ExploreRadius) {
                assertEquals("-5,63,42", obj.get("center").getAsString());
            }
            Goal decoded = gson.fromJson(json, Goal.class);
            assertEquals(goal, decoded);
        }
    }

    @Test
    void roundTripsBothReflexDecisionVariantsWithTypeDiscriminator() {
        ReflexDecision allow = new ReflexDecision.Allow();
        String allowJson = gson.toJson(allow, ReflexDecision.class);
        assertEquals("allow", JsonParser.parseString(allowJson).getAsJsonObject().get("type").getAsString());
        assertEquals(allow, gson.fromJson(allowJson, ReflexDecision.class));

        ReflexDecision override = new ReflexDecision.Override(
            ReflexAction.DODGE_AND_SHIELD,
            ReflexReason.CREEPER_PROXIMITY,
            new BlockPos3i(4, 65, -9),
            true,
            new RelativeVec3(-2, 1, 0)
        );
        String overrideJson = gson.toJson(override, ReflexDecision.class);
        JsonObject obj = JsonParser.parseString(overrideJson).getAsJsonObject();
        assertEquals("override", obj.get("type").getAsString());
        assertEquals("4,65,-9", obj.get("hazardPos").getAsString());
        assertEquals(override, gson.fromJson(overrideJson, ReflexDecision.class));
    }

    @Test
    void registersBlockPos3iKeyAdapterForStandaloneRecords() {
        HazardProbe probe = new HazardProbe(new BlockPos3i(-3, 60, 15), HazardKind.LAVA);
        String json = gson.toJson(probe);
        assertEquals("-3,60,15", JsonParser.parseString(json).getAsJsonObject().get("pos").getAsString());
        assertEquals(probe, gson.fromJson(json, HazardProbe.class));
    }
}
