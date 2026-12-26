package dev.mine3d.body;

import dev.mine3d.spatial.BlockPos3i;
import dev.mine3d.spatial.HazardKind;
import dev.mine3d.spatial.RelativeVec3;

import java.util.List;
import java.util.Locale;
import java.util.Objects;

public final class SafetyReflexEngine {
    private static final RelativeVec3 ZERO_VEC = new RelativeVec3(0, 0, 0);
    private static final RelativeVec3 STEP_BACK_VEC = new RelativeVec3(-1, 0, 0);
    private static final RelativeVec3 SWIM_UP_VEC = new RelativeVec3(0, 0, 1);

    private final SafetyReflexConfig config;

    public SafetyReflexEngine(SafetyReflexConfig config) {
        this.config = Objects.requireNonNull(config, "config");
    }

    public SafetyReflexConfig config() {
        return config;
    }

    public ReflexDecision evaluate(BodySnapshot snapshot, List<AudioThreat> audioThreats) {
        Objects.requireNonNull(snapshot, "snapshot");
        Objects.requireNonNull(audioThreats, "audioThreats");

        ReflexDecision hazardOverride = evaluateImmediateHazards(snapshot);
        if (hazardOverride != null) {
            return hazardOverride;
        }

        if (snapshot.proposedDropDepth() > config.maxSafeDrop()
            && !snapshot.hasWaterBucket()
            && !snapshot.hasFeatherFalling()) {
            BlockPos3i hazardPos = snapshot.proposedNextStep() != null
                ? snapshot.proposedNextStep()
                : snapshot.position();
            RelativeVec3 escape = snapshot.proposedNextStep() != null
                ? oppositeHorizontal(snapshot.facing().toRelative(snapshot.position(), snapshot.proposedNextStep()))
                : ZERO_VEC;
            return new ReflexDecision.Override(
                ReflexAction.HALT_AND_DETOUR,
                ReflexReason.LETHAL_DROP,
                hazardPos,
                true,
                escape
            );
        }

        if (snapshot.underwater() && snapshot.airTicks() <= config.criticalAirTicks()) {
            return new ReflexDecision.Override(
                ReflexAction.SURFACE_SWIM,
                ReflexReason.DROWNING,
                snapshot.position(),
                false,
                SWIM_UP_VEC
            );
        }

        AudioThreat creeper = findClosestCreeperThreat(audioThreats);
        if (creeper != null) {
            ReflexAction action = snapshot.hasShield()
                ? ReflexAction.DODGE_AND_SHIELD
                : ReflexAction.FLEE_AWAY;
            BlockPos3i threatPos = snapshot.facing().toAbsolute(snapshot.position(), creeper.relativeDirection());
            return new ReflexDecision.Override(
                action,
                ReflexReason.CREEPER_PROXIMITY,
                threatPos,
                true,
                oppositeHorizontal(creeper.relativeDirection())
            );
        }

        if (snapshot.recentDamageTaken() >= config.suddenDamageThreshold()) {
            ReflexAction action = snapshot.hasShield()
                ? ReflexAction.DODGE_AND_SHIELD
                : ReflexAction.FLEE_AWAY;
            return new ReflexDecision.Override(
                action,
                ReflexReason.INCOMING_DAMAGE,
                snapshot.position(),
                true,
                STEP_BACK_VEC
            );
        }

        if (snapshot.hasFoodItem()
            && (snapshot.foodLevel() <= config.autoEatFoodThreshold()
                || snapshot.health() <= config.autoEatHealthThreshold())) {
            ReflexReason reason = snapshot.foodLevel() <= config.autoEatFoodThreshold()
                ? ReflexReason.LOW_FOOD
                : ReflexReason.LOW_HEALTH_EAT;
            return new ReflexDecision.Override(
                ReflexAction.EAT_FOOD,
                reason,
                snapshot.position(),
                false,
                ZERO_VEC
            );
        }

        return new ReflexDecision.Allow();
    }

    private ReflexDecision evaluateImmediateHazards(BodySnapshot snapshot) {
        for (HazardProbe probe : snapshot.localHazards()) {
            boolean affectsStep = probe.pos().equals(snapshot.proposedNextStep())
                || probe.pos().equals(snapshot.position());
            if (!affectsStep) {
                continue;
            }
            ReflexReason reason = mapFatalHazard(probe.kind());
            if (reason == null) {
                continue;
            }
            RelativeVec3 escape = probe.pos().equals(snapshot.position())
                ? ZERO_VEC
                : oppositeHorizontal(snapshot.facing().toRelative(snapshot.position(), probe.pos()));
            return new ReflexDecision.Override(
                ReflexAction.HALT_AND_DETOUR,
                reason,
                probe.pos(),
                true,
                escape
            );
        }
        return null;
    }

    private AudioThreat findClosestCreeperThreat(List<AudioThreat> audioThreats) {
        AudioThreat closest = null;
        for (AudioThreat threat : audioThreats) {
            if (threat.soundId().toLowerCase(Locale.ROOT).contains("creeper.primed")
                && threat.distance() <= config.creeperThreatDistance()
                && (closest == null || threat.distance() < closest.distance())) {
                closest = threat;
            }
        }
        return closest;
    }

    private static ReflexReason mapFatalHazard(HazardKind kind) {
        return switch (kind) {
            case LAVA -> ReflexReason.LAVA_OBSTRUCTION;
            case FIRE -> ReflexReason.FIRE_OBSTRUCTION;
            case CACTUS -> ReflexReason.CACTUS_OBSTRUCTION;
            case POWDERED_SNOW -> ReflexReason.POWDERED_SNOW_OBSTRUCTION;
            case MAGMA, DEEP_DROP -> null;
        };
    }

    private static RelativeVec3 oppositeHorizontal(RelativeVec3 vec) {
        return new RelativeVec3(-vec.forward(), -vec.right(), 0);
    }
}
