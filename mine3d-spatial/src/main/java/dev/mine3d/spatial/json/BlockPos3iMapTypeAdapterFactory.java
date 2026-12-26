package dev.mine3d.spatial.json;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import com.google.gson.TypeAdapter;
import com.google.gson.TypeAdapterFactory;
import com.google.gson.reflect.TypeToken;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.google.gson.stream.JsonWriter;
import dev.mine3d.spatial.BlockPos3i;

import java.io.IOException;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

public final class BlockPos3iMapTypeAdapterFactory implements TypeAdapterFactory {
    private static final Comparator<BlockPos3i> POS_ORDER =
        Comparator.comparingInt(BlockPos3i::x)
            .thenComparingInt(BlockPos3i::y)
            .thenComparingInt(BlockPos3i::z);

    @Override
    @SuppressWarnings("unchecked")
    public <T> TypeAdapter<T> create(Gson gson, TypeToken<T> type) {
        if (!Map.class.isAssignableFrom(type.getRawType())) {
            return null;
        }
        if (!(type.getType() instanceof ParameterizedType parameterized)) {
            return null;
        }
        Type[] args = parameterized.getActualTypeArguments();
        if (args.length != 2 || !BlockPos3i.class.equals(args[0])) {
            return null;
        }
        TypeAdapter<Object> valueAdapter = (TypeAdapter<Object>) gson.getAdapter(TypeToken.get(args[1]));
        return (TypeAdapter<T>) mapAdapter(valueAdapter);
    }

    public static <V> TypeAdapter<Map<BlockPos3i, V>> mapAdapter(TypeAdapter<V> valueAdapter) {
        Objects.requireNonNull(valueAdapter, "valueAdapter");
        return new TypeAdapter<>() {
            @Override
            public void write(JsonWriter out, Map<BlockPos3i, V> value) throws IOException {
                if (value == null) {
                    out.nullValue();
                    return;
                }
                Map<BlockPos3i, V> sorted = new TreeMap<>(POS_ORDER);
                for (Map.Entry<BlockPos3i, V> entry : value.entrySet()) {
                    if (entry.getKey() == null) {
                        throw new JsonParseException("BlockPos3i map key must not be null");
                    }
                    sorted.put(entry.getKey(), entry.getValue());
                }
                out.beginObject();
                for (Map.Entry<BlockPos3i, V> entry : sorted.entrySet()) {
                    out.name(entry.getKey().toKeyString());
                    valueAdapter.write(out, entry.getValue());
                }
                out.endObject();
            }

            @Override
            public Map<BlockPos3i, V> read(JsonReader in) throws IOException {
                if (in.peek() == JsonToken.NULL) {
                    in.nextNull();
                    return null;
                }
                Map<BlockPos3i, V> result = new LinkedHashMap<>();
                in.beginObject();
                while (in.hasNext()) {
                    BlockPos3i key;
                    try {
                        key = BlockPos3i.fromKeyString(in.nextName());
                    } catch (IllegalArgumentException e) {
                        throw new JsonParseException("Invalid BlockPos3i map key", e);
                    }
                    result.put(key, valueAdapter.read(in));
                }
                in.endObject();
                return Collections.unmodifiableMap(result);
            }
        };
    }
}
