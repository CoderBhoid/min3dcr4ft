package dev.mine3d.body;

import dev.mine3d.spatial.BlockPos3i;

public record BodyIntent(
    boolean forward,
    boolean backward,
    boolean left,
    boolean right,
    boolean jump,
    boolean sneak,
    boolean sprint,
    boolean useItem,
    Integer selectHotbarSlot,
    BlockPos3i breakBlockPos,
    Float targetYaw,
    Float targetPitch,
    boolean releaseAll
) {
    public static final BodyIntent IDLE = new BodyIntent(
        false, false, false, false, false, false, false, false,
        null, null, null, null, true
    );
}
