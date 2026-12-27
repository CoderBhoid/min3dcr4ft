package dev.mine3d.adapter;

import dev.mine3d.body.BodyIntent;
import dev.mine3d.spatial.BlockPos3i;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.phys.Vec3;

import java.util.Objects;

final class ClientInputActuator {
    private boolean drivingInput;
    private boolean usingItem;
    private BlockPos breakingPos;
    private long breakingTicks;

    void apply(Minecraft mc, BodyIntent intent) {
        Objects.requireNonNull(mc, "mc");
        Objects.requireNonNull(intent, "intent");
        if (intent.releaseAll()) {
            releaseAll(mc);
            return;
        }
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null || mc.options == null) {
            releaseAll(mc);
            return;
        }
        drivingInput = true;
        mc.options.keyUp.setDown(intent.forward());
        mc.options.keyDown.setDown(intent.backward());
        mc.options.keyLeft.setDown(intent.left());
        mc.options.keyRight.setDown(intent.right());
        mc.options.keyJump.setDown(intent.jump());
        mc.options.keyShift.setDown(intent.sneak());
        mc.options.keySprint.setDown(intent.sprint());

        if (intent.targetYaw() != null && Float.isFinite(intent.targetYaw())) {
            player.setYRot(intent.targetYaw());
            player.setYHeadRot(intent.targetYaw());
        }
        if (intent.targetPitch() != null && Float.isFinite(intent.targetPitch())) {
            player.setXRot(Math.max(-90.0f, Math.min(90.0f, intent.targetPitch())));
        }

        if (intent.selectHotbarSlot() != null) {
            int slot = intent.selectHotbarSlot();
            if (slot >= 0 && slot <= 8) {
                player.getInventory().setSelectedSlot(slot);
            }
        }

        if (intent.useItem()) {
            mc.options.keyUse.setDown(true);
            if (mc.gameMode != null && !player.isUsingItem()) {
                mc.gameMode.useItem(player, InteractionHand.MAIN_HAND);
            }
            usingItem = true;
        } else if (usingItem) {
            mc.options.keyUse.setDown(false);
            if (mc.gameMode != null && player.isUsingItem()) {
                mc.gameMode.releaseUsingItem(player);
            }
            usingItem = false;
        }

        BlockPos3i breakTarget = intent.breakBlockPos();
        if (breakTarget != null) {
            BlockPos pos = new BlockPos(breakTarget.x(), breakTarget.y(), breakTarget.z());
            Direction face = selectBreakFace(player, pos);
            mc.options.keyAttack.setDown(true);
            if (mc.gameMode != null) {
                if (breakingPos == null || !breakingPos.equals(pos)) {
                    if (breakingPos != null) {
                        mc.gameMode.stopDestroyBlock();
                    }
                    BlockPos3i targetPos = new BlockPos3i(pos.getX(), pos.getY(), pos.getZ());
                    Vec3 targetCenter = new Vec3(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
                    if (!LineOfSightChecker.checkTarget(mc.level, player, player.getEyePosition(), targetPos, targetCenter).clear()) {
                        mc.options.keyAttack.setDown(false);
                        return;
                    }
                    InventoryOps.selectBestToolAndSwap(mc, player, mc.level, pos, -1);
                    mc.gameMode.startDestroyBlock(pos, face);
                    player.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, false);
                    breakingPos = pos;
                    breakingTicks = 1L;
                } else {
                    mc.gameMode.continueDestroyBlock(pos, face);
                    breakingTicks++;
                }
            }
        } else if (breakingPos != null) {
            mc.options.keyAttack.setDown(false);
            if (mc.gameMode != null) {
                mc.gameMode.stopDestroyBlock();
            }
            breakingPos = null;
            breakingTicks = 0L;
        }
    }

    void releaseAll(Minecraft mc) {
        if (!drivingInput && breakingPos == null && !usingItem) {
            return;
        }
        if (mc != null && mc.options != null) {
            mc.options.keyUp.setDown(false);
            mc.options.keyDown.setDown(false);
            mc.options.keyLeft.setDown(false);
            mc.options.keyRight.setDown(false);
            mc.options.keyJump.setDown(false);
            mc.options.keyShift.setDown(false);
            mc.options.keySprint.setDown(false);
            mc.options.keyUse.setDown(false);
            mc.options.keyAttack.setDown(false);
        }
        if (breakingPos != null) {
            if (mc != null && mc.gameMode != null) {
                mc.gameMode.stopDestroyBlock();
            }
            breakingPos = null;
            breakingTicks = 0L;
        }
        if (usingItem) {
            if (mc != null && mc.gameMode != null && mc.player != null && mc.player.isUsingItem()) {
                mc.gameMode.releaseUsingItem(mc.player);
            }
            usingItem = false;
        }
        drivingInput = false;
    }

    long breakingTicks() {
        return breakingTicks;
    }

    private static Direction selectBreakFace(LocalPlayer player, BlockPos target) {
        Vec3 eye = player.getEyePosition();
        double dx = eye.x - (target.getX() + 0.5);
        double dy = eye.y - (target.getY() + 0.5);
        double dz = eye.z - (target.getZ() + 0.5);
        double ax = Math.abs(dx);
        double ay = Math.abs(dy);
        double az = Math.abs(dz);
        if (ay >= ax && ay >= az) {
            return dy >= 0.0 ? Direction.UP : Direction.DOWN;
        }
        if (ax >= az) {
            return dx >= 0.0 ? Direction.EAST : Direction.WEST;
        }
        return dz >= 0.0 ? Direction.SOUTH : Direction.NORTH;
    }
}
