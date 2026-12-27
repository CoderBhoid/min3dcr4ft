package dev.mine3d.bridge.mcp;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.mine3d.bridge.runtime.BodyStatusSnapshot;
import dev.mine3d.bridge.runtime.BuildProgressSnapshot;
import dev.mine3d.bridge.runtime.InventorySlot;
import dev.mine3d.bridge.runtime.LidarHit;
import dev.mine3d.bridge.runtime.LidarResult;
import dev.mine3d.bridge.runtime.PlayerStatusSnapshot;
import dev.mine3d.builder.Blueprint;
import dev.mine3d.builder.MaterialManifest;
import dev.mine3d.spatial.BlockPos3i;
import dev.mine3d.spatial.EgoView;
import dev.mine3d.spatial.RelativeVec3;

import java.util.Map;

final class BridgeJson {
    private BridgeJson() {
    }

    static JsonObject pos(BlockPos3i pos) {
        JsonObject obj = new JsonObject();
        obj.addProperty("x", pos.x());
        obj.addProperty("y", pos.y());
        obj.addProperty("z", pos.z());
        return obj;
    }

    static JsonObject rel(RelativeVec3 rel) {
        JsonObject obj = new JsonObject();
        obj.addProperty("forward", rel.forward());
        obj.addProperty("right", rel.right());
        obj.addProperty("up", rel.up());
        return obj;
    }

    static JsonObject egoView(EgoView view) {
        JsonObject obj = new JsonObject();
        obj.add("agentPos", pos(view.agentPos()));
        obj.addProperty("facing", view.facing().name());
        obj.addProperty("dimension", view.dimension().value());
        obj.addProperty("currentTick", view.currentTick());

        JsonArray inner = new JsonArray();
        for (EgoView.EgoInnerEntry entry : view.inner()) {
            JsonObject e = new JsonObject();
            e.add("rel", rel(entry.rel()));
            e.add("pos", pos(entry.pos()));
            e.addProperty("blockId", entry.blockId());
            e.addProperty("walkable", entry.walkable());
            e.addProperty("solidFooting", entry.solidFooting());
            e.addProperty("dropDepth", entry.dropDepth());
            e.addProperty("headroom", entry.headroom());
            e.addProperty("fluid", entry.fluid());
            if (entry.hazard() != null) {
                e.addProperty("hazard", entry.hazard().name());
            }
            if (entry.interactable() != null) {
                e.addProperty("interactable", entry.interactable().name());
            }
            inner.add(e);
        }
        obj.add("inner", inner);

        JsonArray midVoxels = new JsonArray();
        for (EgoView.EgoMidVoxel voxel : view.midVoxels()) {
            JsonObject v = new JsonObject();
            v.add("rel", rel(voxel.rel()));
            v.add("pos", pos(voxel.pos()));
            v.addProperty("blockId", voxel.blockId());
            v.addProperty("walkable", voxel.walkable());
            v.addProperty("fluid", voxel.fluid());
            v.addProperty("hazardous", voxel.hazardous());
            midVoxels.add(v);
        }
        obj.add("midVoxels", midVoxels);

        JsonArray interactables = new JsonArray();
        for (EgoView.EgoInteractable rec : view.midInteractables()) {
            JsonObject r = new JsonObject();
            r.add("rel", rel(rec.rel()));
            r.add("pos", pos(rec.pos()));
            r.addProperty("kind", rec.kind().name());
            r.addProperty("blockId", rec.blockId());
            JsonObject summary = new JsonObject();
            for (Map.Entry<String, Integer> item : rec.containerSummary().entrySet()) {
                summary.addProperty(item.getKey(), item.getValue());
            }
            r.add("containerSummary", summary);
            r.addProperty("observedTick", rec.observedTick());
            interactables.add(r);
        }
        obj.add("midInteractables", interactables);

        JsonArray hazards = new JsonArray();
        for (EgoView.EgoHazard hazard : view.midHazards()) {
            JsonObject h = new JsonObject();
            h.add("rel", rel(hazard.rel()));
            h.add("pos", pos(hazard.pos()));
            h.addProperty("kind", hazard.kind().name());
            h.addProperty("severity", hazard.severity());
            h.addProperty("observedTick", hazard.observedTick());
            hazards.add(h);
        }
        obj.add("midHazards", hazards);

        JsonArray landmarks = new JsonArray();
        for (EgoView.EgoLandmark landmark : view.landmarks()) {
            JsonObject l = new JsonObject();
            l.addProperty("name", landmark.name());
            l.add("rel", rel(landmark.rel()));
            l.add("pos", pos(landmark.pos()));
            l.addProperty("notes", landmark.notes());
            landmarks.add(l);
        }
        obj.add("landmarks", landmarks);

        JsonArray entities = new JsonArray();
        for (EgoView.EgoEntity entity : view.entities()) {
            JsonObject e = new JsonObject();
            e.addProperty("entityId", entity.entityId());
            e.addProperty("type", entity.type());
            e.add("rel", rel(entity.rel()));
            e.add("pos", pos(entity.pos()));
            e.addProperty("lastSeenTick", entity.lastSeenTick());
            e.addProperty("ttlTicks", entity.ttlTicks());
            entities.add(e);
        }
        obj.add("entities", entities);
        return obj;
    }

    static JsonObject lidarResult(LidarResult result) {
        JsonObject obj = new JsonObject();
        obj.add("origin", pos(result.origin()));
        obj.addProperty("playerYaw", result.playerYaw());
        obj.addProperty("playerPitch", result.playerPitch());
        obj.addProperty("tick", result.tick());
        JsonArray hits = new JsonArray();
        for (LidarHit hit : result.hits()) {
            JsonObject h = new JsonObject();
            h.addProperty("relYaw", hit.relYawDegrees());
            h.addProperty("relPitch", hit.relPitchDegrees());
            h.addProperty("hit", hit.hit());
            h.addProperty("distance", hit.distance());
            if (hit.blockId() != null) {
                h.addProperty("blockId", hit.blockId());
            }
            if (hit.pos() != null) {
                h.add("pos", pos(hit.pos()));
            }
            if (hit.faceNormal() != null) {
                h.addProperty("faceNormal", hit.faceNormal());
            }
            hits.add(h);
        }
        obj.add("hits", hits);
        return obj;
    }

    static JsonObject status(PlayerStatusSnapshot status) {
        JsonObject obj = new JsonObject();
        obj.addProperty("dimension", status.dimension().value());
        obj.add("position", pos(status.position()));
        obj.addProperty("yaw", status.yaw());
        obj.addProperty("pitch", status.pitch());
        obj.addProperty("facing", status.facing().name());
        obj.addProperty("health", status.health());
        obj.addProperty("maxHealth", status.maxHealth());
        obj.addProperty("foodLevel", status.foodLevel());
        obj.addProperty("saturation", status.saturation());
        obj.addProperty("airTicks", status.airTicks());
        obj.addProperty("maxAirTicks", status.maxAirTicks());
        obj.addProperty("underwater", status.underwater());
        obj.addProperty("gameMode", status.gameMode());
        obj.addProperty("selectedSlot", status.selectedSlot());
        JsonArray inv = new JsonArray();
        for (InventorySlot slot : status.inventory()) {
            JsonObject s = new JsonObject();
            s.addProperty("slot", slot.slot());
            s.addProperty("itemId", slot.itemId());
            s.addProperty("count", slot.count());
            inv.add(s);
        }
        obj.add("inventory", inv);
        obj.addProperty("tick", status.tick());
        obj.addProperty("worldId", status.worldId());
        return obj;
    }

    static JsonObject bodyStatus(BodyStatusSnapshot status) {
        JsonObject obj = new JsonObject();
        obj.addProperty("state", status.state());
        obj.addProperty("goalSummary", status.goalSummary());
        if (status.currentWaypoint() != null) {
            obj.add("currentWaypoint", pos(status.currentWaypoint()));
        }
        obj.addProperty("remainingWaypoints", status.remainingWaypoints());
        obj.addProperty("stuckRetries", status.stuckRetries());
        if (status.activeReflex() != null) {
            obj.addProperty("activeReflex", status.activeReflex());
        }
        if (status.lastInterruptReason() != null) {
            obj.addProperty("lastInterruptReason", status.lastInterruptReason());
        }
        obj.addProperty("goalElapsedTicks", status.goalElapsedTicks());
        return obj;
    }

    static JsonObject buildProgress(BuildProgressSnapshot progress) {
        JsonObject obj = new JsonObject();
        if (progress.jobId() != null) {
            obj.addProperty("jobId", progress.jobId());
        }
        if (progress.blueprintId() != null) {
            obj.addProperty("blueprintId", progress.blueprintId());
        }
        obj.addProperty("mode", progress.mode());
        obj.addProperty("state", progress.state());
        obj.addProperty("placedBlocks", progress.placedBlocks());
        obj.addProperty("totalBlocks", progress.totalBlocks());
        obj.addProperty("failedBlocks", progress.failedBlocks());
        obj.addProperty("elapsedTicks", progress.elapsedTicks());
        obj.addProperty("serverMspt", progress.serverMspt());
        if (progress.lastError() != null) {
            obj.addProperty("lastError", progress.lastError());
        }
        obj.addProperty("undoStackDepth", progress.undoStackDepth());
        return obj;
    }

    static JsonObject blueprintSummary(Blueprint blueprint, MaterialManifest manifest) {
        JsonObject obj = new JsonObject();
        obj.addProperty("blueprintId", blueprint.id());
        obj.addProperty("name", blueprint.name());
        obj.addProperty("sizeX", blueprint.bounds().sizeX());
        obj.addProperty("sizeY", blueprint.bounds().sizeY());
        obj.addProperty("sizeZ", blueprint.bounds().sizeZ());
        obj.addProperty("blockCount", blueprint.blocks().size());
        JsonObject materials = new JsonObject();
        for (Map.Entry<String, Integer> entry : manifest.counts().entrySet()) {
            materials.addProperty(entry.getKey(), entry.getValue());
        }
        obj.add("materials", materials);
        return obj;
    }
}
