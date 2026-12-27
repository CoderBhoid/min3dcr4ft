package dev.mine3d.builder.nbt;

import java.util.List;
import java.util.Objects;

public record ListTag(byte elementType, List<NbtTag> elements) implements NbtTag {
    public ListTag {
        Objects.requireNonNull(elements, "elements");
        if (elementType < TAG_END || elementType > TAG_LONG_ARRAY) {
            throw new IllegalArgumentException("Unknown NBT element type: " + elementType);
        }
        if (elementType == TAG_END && !elements.isEmpty()) {
            throw new IllegalArgumentException("Non-empty ListTag cannot have TAG_END elementType");
        }
        for (NbtTag element : elements) {
            Objects.requireNonNull(element, "list element");
            if (element.typeId() != elementType) {
                throw new IllegalArgumentException(
                    "ListTag element type mismatch: expected " + elementType + ", got " + element.typeId()
                );
            }
        }
        elements = List.copyOf(elements);
    }

    @Override
    public byte typeId() {
        return TAG_LIST;
    }
}
