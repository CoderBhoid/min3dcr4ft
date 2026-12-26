package dev.mine3d.builder;

import dev.mine3d.spatial.BlockPos3i;
import dev.mine3d.spatial.Facing;

import java.util.Collections;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;

public record BlockStateSpec(String blockId, SortedMap<String, String> properties) {
    private static final Set<String> AIR_IDS = Set.of("air", "cave_air", "void_air");
    private static final Set<String> FLUID_IDS = Set.of("water", "lava", "flowing_water", "flowing_lava");
    private static final Set<String> GRAVITY_IDS = Set.of(
        "sand", "red_sand", "gravel", "anvil", "chipped_anvil", "damaged_anvil",
        "dragon_egg", "suspicious_sand", "suspicious_gravel"
    );
    private static final Set<String> DOUBLE_PLANT_IDS = Set.of(
        "tall_grass", "large_fern", "sunflower", "lilac", "rose_bush",
        "peony", "tall_seagrass", "pitcher_plant"
    );

    public BlockStateSpec {
        Objects.requireNonNull(blockId, "blockId");
        if (blockId.isBlank()) {
            throw new IllegalArgumentException("blockId must not be blank");
        }
        Objects.requireNonNull(properties, "properties");
        TreeMap<String, String> copy = new TreeMap<>();
        for (Map.Entry<String, String> entry : properties.entrySet()) {
            String key = Objects.requireNonNull(entry.getKey(), "property key");
            String value = Objects.requireNonNull(entry.getValue(), "property value");
            if (key.isBlank()) {
                throw new IllegalArgumentException("property key must not be blank");
            }
            copy.put(key, value);
        }
        properties = Collections.unmodifiableSortedMap(copy);
    }

    public static BlockStateSpec of(String blockId) {
        return new BlockStateSpec(blockId, Collections.emptySortedMap());
    }

    public static BlockStateSpec of(String blockId, Map<String, String> properties) {
        Objects.requireNonNull(properties, "properties");
        return new BlockStateSpec(blockId, new TreeMap<>(properties));
    }

    public BlockStateSpec withProperty(String key, String value) {
        TreeMap<String, String> copy = new TreeMap<>(properties);
        copy.put(key, value);
        return new BlockStateSpec(blockId, copy);
    }

    public BlockStateSpec withBlockId(String newBlockId) {
        return new BlockStateSpec(newBlockId, properties);
    }

    String namespacePrefix() {
        int colon = blockId.indexOf(':');
        return colon >= 0 ? blockId.substring(0, colon + 1) : "minecraft:";
    }

    String path() {
        int colon = blockId.indexOf(':');
        return colon >= 0 ? blockId.substring(colon + 1) : blockId;
    }

    public String baseItemId() {
        String p = path();
        if (p.equals("wall_torch")) {
            return namespacePrefix() + "torch";
        }
        if (p.endsWith("_wall_torch")) {
            return namespacePrefix() + p.substring(0, p.length() - "_wall_torch".length()) + "_torch";
        }
        return blockId;
    }

    public boolean isAir() {
        return AIR_IDS.contains(path());
    }

    public boolean isFluid() {
        return FLUID_IDS.contains(path());
    }

    public boolean isGravityBlock() {
        String p = path();
        return GRAVITY_IDS.contains(p) || p.endsWith("_concrete_powder");
    }

    public boolean isDoor() {
        String p = path();
        return p.endsWith("_door") && !p.endsWith("_trapdoor");
    }

    public boolean isBed() {
        return path().endsWith("_bed");
    }

    public boolean isDoublePlant() {
        String p = path();
        return DOUBLE_PLANT_IDS.contains(p) || p.contains("_double_") || p.startsWith("double_");
    }

    boolean isWallMounted() {
        String p = path();
        return p.equals("wall_torch")
            || p.endsWith("_wall_torch")
            || p.equals("ladder")
            || p.equals("wall_sign")
            || p.endsWith("_wall_sign")
            || p.equals("wall_banner")
            || p.endsWith("_wall_banner")
            || p.equals("tripwire_hook");
    }

    boolean isLantern() {
        String p = path();
        return p.equals("lantern") || p.equals("soul_lantern");
    }

    boolean isFloorAttached() {
        String p = path();
        if (isWallMounted()) {
            return false;
        }
        if (isLantern()) {
            return !"true".equals(properties.get("hanging"));
        }
        return p.equals("torch")
            || p.endsWith("_torch")
            || p.equals("carpet")
            || p.endsWith("_carpet")
            || p.endsWith("_pressure_plate")
            || p.equals("rail")
            || p.endsWith("_rail")
            || p.equals("redstone_wire")
            || isDoor()
            || isBed()
            || isDoublePlant();
    }

    boolean isNonSolid() {
        String p = path();
        return isAir()
            || isFluid()
            || isWallMounted()
            || p.equals("torch")
            || p.endsWith("_torch")
            || p.equals("carpet")
            || p.endsWith("_carpet")
            || p.endsWith("_pressure_plate")
            || p.endsWith("_button")
            || p.equals("lever")
            || p.equals("rail")
            || p.endsWith("_rail")
            || p.equals("redstone_wire")
            || isDoublePlant()
            || p.endsWith("_sign")
            || p.endsWith("_banner");
    }

    public boolean isAttachmentBlock() {
        String p = path();
        return isWallMounted()
            || isFloorAttached()
            || isLantern()
            || p.endsWith("_button")
            || p.equals("lever");
    }

    public boolean isSecondaryHalf() {
        if (isDoor() || isDoublePlant()) {
            return "upper".equals(properties.get("half"));
        }
        if (isBed()) {
            return "head".equals(properties.get("part"));
        }
        return false;
    }

    public Optional<BlockPos3i> secondaryHalfOffset() {
        if (isDoor() || isDoublePlant()) {
            if ("upper".equals(properties.get("half"))) {
                return Optional.empty();
            }
            return Optional.of(new BlockPos3i(0, 1, 0));
        }
        if (isBed()) {
            if ("head".equals(properties.get("part"))) {
                return Optional.empty();
            }
            Facing facing = facingProperty().orElse(Facing.NORTH);
            return Optional.of(new BlockPos3i(facing.dx(), 0, facing.dz()));
        }
        return Optional.empty();
    }

    public BlockStateSpec secondaryHalfState() {
        if (secondaryHalfOffset().isEmpty()) {
            throw new IllegalStateException("Block state is not a primary multi-part block: " + toCanonicalString());
        }
        if (isBed()) {
            return withProperty("part", "head");
        }
        return withProperty("half", "upper");
    }

    public Optional<Facing> facingProperty() {
        String raw = properties.get("facing");
        if (raw == null) {
            return Optional.empty();
        }
        return switch (raw.toLowerCase(Locale.ROOT)) {
            case "north" -> Optional.of(Facing.NORTH);
            case "south" -> Optional.of(Facing.SOUTH);
            case "east" -> Optional.of(Facing.EAST);
            case "west" -> Optional.of(Facing.WEST);
            default -> Optional.empty();
        };
    }

    public String toCanonicalString() {
        if (properties.isEmpty()) {
            return blockId;
        }
        StringBuilder sb = new StringBuilder(blockId).append('[');
        boolean first = true;
        for (Map.Entry<String, String> entry : properties.entrySet()) {
            if (!first) {
                sb.append(',');
            }
            first = false;
            sb.append(entry.getKey()).append('=').append(entry.getValue());
        }
        return sb.append(']').toString();
    }
}
