package dev.mine3d.adapter;

import dev.mine3d.builder.BlockStateSpec;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.Property;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class ServerBlockStateMapper {
    private ServerBlockStateMapper() {
    }

    public static Optional<BlockState> toMcState(BlockStateSpec spec) {
        Objects.requireNonNull(spec, "spec");
        Identifier id = Identifier.tryParse(spec.blockId());
        if (id == null) {
            return Optional.empty();
        }
        Optional<Block> blockOpt = BuiltInRegistries.BLOCK.getOptional(id);
        if (blockOpt.isEmpty()) {
            return Optional.empty();
        }
        Block block = blockOpt.get();
        BlockState state = block.defaultBlockState();
        StateDefinition<Block, BlockState> definition = block.getStateDefinition();
        for (Map.Entry<String, String> entry : spec.properties().entrySet()) {
            Property<?> property = definition.getProperty(entry.getKey());
            if (property != null) {
                state = applyProperty(state, property, entry.getValue());
            }
        }
        return Optional.of(state);
    }

    public static BlockStateSpec toSpec(BlockState mcState) {
        Objects.requireNonNull(mcState, "mcState");
        return BlockStateSpec.parseCanonical(BlockStateParser.serialize(mcState));
    }

    private static <T extends Comparable<T>> BlockState applyProperty(
        BlockState state,
        Property<T> prop,
        String rawVal
    ) {
        return prop.getValue(rawVal)
            .map(value -> state.setValue(prop, value))
            .orElse(state);
    }
}
