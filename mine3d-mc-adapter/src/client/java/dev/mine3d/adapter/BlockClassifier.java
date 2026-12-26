package dev.mine3d.adapter;

import dev.mine3d.spatial.BlockPos3i;
import dev.mine3d.spatial.Facing;
import dev.mine3d.spatial.HazardKind;
import dev.mine3d.spatial.InteractableKind;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;

import java.util.IdentityHashMap;

final class BlockClassifier {
    private final IdentityHashMap<Block, String> blockIdCache = new IdentityHashMap<>();
    private final IdentityHashMap<Item, String> itemIdCache = new IdentityHashMap<>();
    private final IdentityHashMap<EntityType<?>, String> entityIdCache = new IdentityHashMap<>();

    String blockId(BlockState state) {
        Block block = state.getBlock();
        return blockIdCache.computeIfAbsent(block, b -> BuiltInRegistries.BLOCK.getKey(b).toString());
    }

    String itemId(Item item) {
        return itemIdCache.computeIfAbsent(item, i -> BuiltInRegistries.ITEM.getKey(i).toString());
    }

    String entityTypeId(EntityType<?> type) {
        return entityIdCache.computeIfAbsent(type, t -> BuiltInRegistries.ENTITY_TYPE.getKey(t).toString());
    }

    static String lookupBlockId(BlockState state) {
        return BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
    }

    static HazardKind hazardKind(BlockState state, FluidState fluid) {
        if (state.is(Blocks.LAVA) || state.is(Blocks.LAVA_CAULDRON) || (!fluid.isEmpty() && fluid.is(Fluids.LAVA))) {
            return HazardKind.LAVA;
        }
        if (state.is(Blocks.FIRE)
            || state.is(Blocks.SOUL_FIRE)
            || state.is(Blocks.CAMPFIRE)
            || state.is(Blocks.SOUL_CAMPFIRE)) {
            return HazardKind.FIRE;
        }
        if (state.is(Blocks.MAGMA_BLOCK)) {
            return HazardKind.MAGMA;
        }
        if (state.is(Blocks.CACTUS)) {
            return HazardKind.CACTUS;
        }
        if (state.is(Blocks.POWDER_SNOW) || state.is(Blocks.POWDER_SNOW_CAULDRON)) {
            return HazardKind.POWDERED_SNOW;
        }
        return null;
    }

    static int hazardSeverity(HazardKind kind) {
        return switch (kind) {
            case LAVA -> 10;
            case FIRE -> 7;
            case DEEP_DROP -> 6;
            case MAGMA -> 5;
            case CACTUS, POWDERED_SNOW -> 4;
        };
    }

    static InteractableKind interactableKind(BlockState state) {
        if (state.is(Blocks.CHEST) || state.is(Blocks.TRAPPED_CHEST)) {
            return InteractableKind.CHEST;
        }
        if (state.is(Blocks.BARREL)) {
            return InteractableKind.BARREL;
        }
        if (state.is(BlockTags.SHULKER_BOXES)) {
            return InteractableKind.SHULKER_BOX;
        }
        if (state.is(Blocks.FURNACE) || state.is(Blocks.BLAST_FURNACE) || state.is(Blocks.SMOKER)) {
            return InteractableKind.FURNACE;
        }
        if (state.is(Blocks.CRAFTING_TABLE)) {
            return InteractableKind.CRAFTING_TABLE;
        }
        if (state.is(BlockTags.BEDS)) {
            return InteractableKind.BED;
        }
        if (state.is(BlockTags.DOORS)) {
            return InteractableKind.DOOR;
        }
        if (state.is(BlockTags.ANVIL)) {
            return InteractableKind.ANVIL;
        }
        return null;
    }

    static boolean isContainerKind(InteractableKind kind) {
        return kind == InteractableKind.CHEST
            || kind == InteractableKind.BARREL
            || kind == InteractableKind.SHULKER_BOX
            || kind == InteractableKind.FURNACE;
    }

    static boolean isSolid(BlockState state, BlockGetter level, BlockPos pos) {
        if (state.isAir()) {
            return false;
        }
        if (state.canOcclude()) {
            return true;
        }
        return !state.getCollisionShape(level, pos).isEmpty();
    }

    static boolean isPassable(BlockState state, FluidState fluid, BlockGetter level, BlockPos pos) {
        return fluid.isEmpty() && !isSolid(state, level, pos);
    }

    static Facing facingFromDirection(Direction direction) {
        return switch (direction) {
            case SOUTH -> Facing.SOUTH;
            case EAST -> Facing.EAST;
            case WEST -> Facing.WEST;
            default -> Facing.NORTH;
        };
    }

    static BlockPos3i toBlockPos3i(BlockPos pos) {
        return new BlockPos3i(pos.getX(), pos.getY(), pos.getZ());
    }
}
