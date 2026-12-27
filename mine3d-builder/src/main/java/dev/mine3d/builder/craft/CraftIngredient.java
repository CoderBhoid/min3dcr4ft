package dev.mine3d.builder.craft;

import java.util.Map;
import java.util.Objects;
import java.util.Set;

public sealed interface CraftIngredient permits CraftIngredient.Exact, CraftIngredient.Tag {
    Set<String> PLANKS_ITEMS = Set.of(
        "minecraft:oak_planks",
        "minecraft:spruce_planks",
        "minecraft:birch_planks",
        "minecraft:jungle_planks",
        "minecraft:acacia_planks",
        "minecraft:dark_oak_planks",
        "minecraft:mangrove_planks",
        "minecraft:cherry_planks",
        "minecraft:bamboo_planks",
        "minecraft:crimson_planks",
        "minecraft:warped_planks",
        "minecraft:pale_oak_planks"
    );

    Set<String> STONE_TOOL_MATERIALS = Set.of(
        "minecraft:cobblestone",
        "minecraft:cobbled_deepslate",
        "minecraft:blackstone"
    );

    Set<String> COALS = Set.of(
        "minecraft:coal",
        "minecraft:charcoal"
    );

    Map<String, Set<String>> WOOD_LOG_TAGS = Map.ofEntries(
        Map.entry("oak_logs", Set.of(
            "minecraft:oak_log", "minecraft:stripped_oak_log",
            "minecraft:oak_wood", "minecraft:stripped_oak_wood"
        )),
        Map.entry("spruce_logs", Set.of(
            "minecraft:spruce_log", "minecraft:stripped_spruce_log",
            "minecraft:spruce_wood", "minecraft:stripped_spruce_wood"
        )),
        Map.entry("birch_logs", Set.of(
            "minecraft:birch_log", "minecraft:stripped_birch_log",
            "minecraft:birch_wood", "minecraft:stripped_birch_wood"
        )),
        Map.entry("jungle_logs", Set.of(
            "minecraft:jungle_log", "minecraft:stripped_jungle_log",
            "minecraft:jungle_wood", "minecraft:stripped_jungle_wood"
        )),
        Map.entry("acacia_logs", Set.of(
            "minecraft:acacia_log", "minecraft:stripped_acacia_log",
            "minecraft:acacia_wood", "minecraft:stripped_acacia_wood"
        )),
        Map.entry("dark_oak_logs", Set.of(
            "minecraft:dark_oak_log", "minecraft:stripped_dark_oak_log",
            "minecraft:dark_oak_wood", "minecraft:stripped_dark_oak_wood"
        )),
        Map.entry("mangrove_logs", Set.of(
            "minecraft:mangrove_log", "minecraft:stripped_mangrove_log",
            "minecraft:mangrove_wood", "minecraft:stripped_mangrove_wood"
        )),
        Map.entry("cherry_logs", Set.of(
            "minecraft:cherry_log", "minecraft:stripped_cherry_log",
            "minecraft:cherry_wood", "minecraft:stripped_cherry_wood"
        )),
        Map.entry("pale_oak_logs", Set.of(
            "minecraft:pale_oak_log", "minecraft:stripped_pale_oak_log",
            "minecraft:pale_oak_wood", "minecraft:stripped_pale_oak_wood"
        )),
        Map.entry("crimson_stems", Set.of(
            "minecraft:crimson_stem", "minecraft:stripped_crimson_stem",
            "minecraft:crimson_hyphae", "minecraft:stripped_crimson_hyphae"
        )),
        Map.entry("warped_stems", Set.of(
            "minecraft:warped_stem", "minecraft:stripped_warped_stem",
            "minecraft:warped_hyphae", "minecraft:stripped_warped_hyphae"
        )),
        Map.entry("bamboo_blocks", Set.of(
            "minecraft:bamboo_block", "minecraft:stripped_bamboo_block"
        ))
    );

    Set<String> GENERAL_TAGS = Set.of("logs", "planks", "wool", "stone_tool_materials", "coals");

    boolean matches(String itemId);

    String displayName();

    static String normalizeItemId(String raw) {
        Objects.requireNonNull(raw, "itemId");
        if (raw.isBlank() || hasWhitespace(raw)) {
            throw new IllegalArgumentException("Invalid item id: '" + raw + "'");
        }
        int colon = raw.indexOf(':');
        if (colon == -1) {
            return "minecraft:" + raw;
        }
        if (colon == 0 || colon == raw.length() - 1 || raw.indexOf(':', colon + 1) != -1) {
            throw new IllegalArgumentException("Invalid namespaced item id: '" + raw + "'");
        }
        return raw;
    }

    private static boolean hasWhitespace(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (Character.isWhitespace(s.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesLogSuffix(String path, String suffix) {
        if (!path.endsWith(suffix)) {
            return false;
        }
        String stem = path.substring(0, path.length() - suffix.length());
        if (stem.startsWith("stripped_")) {
            stem = stem.substring("stripped_".length());
        }
        return !stem.isEmpty();
    }

    record Exact(String itemId) implements CraftIngredient {
        public Exact {
            itemId = normalizeItemId(itemId);
        }

        @Override
        public boolean matches(String candidateItemId) {
            if (candidateItemId == null || candidateItemId.isBlank() || hasWhitespace(candidateItemId)) {
                return false;
            }
            try {
                return itemId.equals(normalizeItemId(candidateItemId));
            } catch (IllegalArgumentException e) {
                return false;
            }
        }

        @Override
        public String displayName() {
            return itemId;
        }
    }

    record Tag(String tagName) implements CraftIngredient {
        public Tag {
            Objects.requireNonNull(tagName, "tagName");
            if (tagName.isBlank() || !GENERAL_TAGS.contains(tagName) && !WOOD_LOG_TAGS.containsKey(tagName)) {
                throw new IllegalArgumentException("Unsupported craft tag: '" + tagName + "'");
            }
        }

        @Override
        public boolean matches(String candidateItemId) {
            if (candidateItemId == null || candidateItemId.isBlank() || hasWhitespace(candidateItemId)) {
                return false;
            }
            String normalized;
            try {
                normalized = normalizeItemId(candidateItemId);
            } catch (IllegalArgumentException e) {
                return false;
            }
            Set<String> woodItems = WOOD_LOG_TAGS.get(tagName);
            if (woodItems != null) {
                return woodItems.contains(normalized);
            }
            return switch (tagName) {
                case "logs" -> {
                    if (!normalized.startsWith("minecraft:")) {
                        yield false;
                    }
                    String path = normalized.substring("minecraft:".length());
                    yield matchesLogSuffix(path, "_log")
                        || matchesLogSuffix(path, "_wood")
                        || matchesLogSuffix(path, "_stem")
                        || matchesLogSuffix(path, "_hyphae");
                }
                case "planks" -> PLANKS_ITEMS.contains(normalized);
                case "wool" -> {
                    if (!normalized.startsWith("minecraft:")) {
                        yield false;
                    }
                    String path = normalized.substring("minecraft:".length());
                    yield path.endsWith("_wool") && path.length() > "_wool".length();
                }
                case "stone_tool_materials" -> STONE_TOOL_MATERIALS.contains(normalized);
                case "coals" -> COALS.contains(normalized);
                default -> false;
            };
        }

        @Override
        public String displayName() {
            return "tag:" + tagName;
        }
    }
}
