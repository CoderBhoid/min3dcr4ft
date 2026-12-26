package dev.mine3d.spatial.json;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonPrimitive;
import com.google.gson.TypeAdapter;
import com.google.gson.TypeAdapterFactory;
import com.google.gson.reflect.TypeToken;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.google.gson.stream.JsonWriter;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.Function;

public final class SealedTypeAdapterFactory<T> implements TypeAdapterFactory {
    private static final String DEFAULT_TYPE_FIELD = "type";

    private final Class<T> baseType;
    private final String typeField;
    private final Map<Class<? extends T>, Entry<? extends T>> byClass;
    private final Map<String, Entry<? extends T>> byName;

    private SealedTypeAdapterFactory(
        Class<T> baseType,
        String typeField,
        Map<Class<? extends T>, Entry<? extends T>> byClass,
        Map<String, Entry<? extends T>> byName
    ) {
        this.baseType = baseType;
        this.typeField = typeField;
        this.byClass = Map.copyOf(byClass);
        this.byName = Map.copyOf(byName);
    }

    public static <T> Builder<T> of(Class<T> baseType) {
        return of(baseType, DEFAULT_TYPE_FIELD);
    }

    public static <T> Builder<T> of(Class<T> baseType, String typeField) {
        return new Builder<>(baseType, typeField);
    }

    @Override
    @SuppressWarnings("unchecked")
    public <R> TypeAdapter<R> create(Gson gson, TypeToken<R> type) {
        if (!baseType.isAssignableFrom(type.getRawType())) {
            return null;
        }
        TypeAdapter<JsonElement> elementAdapter = gson.getAdapter(JsonElement.class);
        return (TypeAdapter<R>) new TypeAdapter<T>() {
            @Override
            public void write(JsonWriter out, T value) throws IOException {
                if (value == null) {
                    out.nullValue();
                    return;
                }
                Entry<T> entry = (Entry<T>) byClass.get(value.getClass());
                if (entry == null) {
                    throw new JsonParseException(
                        "Unregistered " + baseType.getName() + " subtype: " + value.getClass().getName()
                    );
                }
                JsonObject payload = new JsonObject();
                entry.encoder().accept(value, payload);
                if (payload.has(typeField)) {
                    throw new JsonParseException(
                        "Encoder for " + entry.typeName() + " must not write discriminator field '" + typeField + "'"
                    );
                }
                JsonObject tagged = new JsonObject();
                tagged.addProperty(typeField, entry.typeName());
                for (Map.Entry<String, JsonElement> field : payload.entrySet()) {
                    tagged.add(field.getKey(), field.getValue());
                }
                elementAdapter.write(out, tagged);
            }

            @Override
            public T read(JsonReader in) throws IOException {
                if (in.peek() == JsonToken.NULL) {
                    in.nextNull();
                    return null;
                }
                JsonElement element = elementAdapter.read(in);
                if (!element.isJsonObject()) {
                    throw new JsonParseException(
                        "Expected JSON object for " + baseType.getName() + ", got " + element
                    );
                }
                JsonObject obj = element.getAsJsonObject();
                JsonElement tag = obj.get(typeField);
                if (!(tag instanceof JsonPrimitive primitive) || !primitive.isString()) {
                    throw new JsonParseException(
                        "Missing or non-string '" + typeField + "' discriminator for " + baseType.getName()
                    );
                }
                String typeName = primitive.getAsString();
                Entry<? extends T> entry = byName.get(typeName);
                if (entry == null) {
                    throw new JsonParseException(
                        "Unknown " + baseType.getName() + " type: " + typeName
                    );
                }
                return entry.decoder().apply(obj);
            }
        };
    }

    private record Entry<S>(
        String typeName,
        Class<S> subtype,
        BiConsumer<S, JsonObject> encoder,
        Function<JsonObject, S> decoder
    ) {
    }

    public static final class Builder<T> {
        private final Class<T> baseType;
        private final String typeField;
        private final Map<Class<? extends T>, Entry<? extends T>> byClass = new HashMap<>();
        private final Map<String, Entry<? extends T>> byName = new HashMap<>();

        private Builder(Class<T> baseType, String typeField) {
            this.baseType = Objects.requireNonNull(baseType, "baseType");
            this.typeField = Objects.requireNonNull(typeField, "typeField");
            if (typeField.isBlank()) {
                throw new IllegalArgumentException("typeField must not be blank");
            }
        }

        public <S extends T> Builder<T> register(
            String typeName,
            Class<S> subtype,
            BiConsumer<S, JsonObject> encoder,
            Function<JsonObject, S> decoder
        ) {
            Objects.requireNonNull(typeName, "typeName");
            Objects.requireNonNull(subtype, "subtype");
            Objects.requireNonNull(encoder, "encoder");
            Objects.requireNonNull(decoder, "decoder");
            if (typeName.isBlank()) {
                throw new IllegalArgumentException("typeName must not be blank");
            }
            if (!baseType.isAssignableFrom(subtype)) {
                throw new IllegalArgumentException(
                    subtype.getName() + " is not assignable to " + baseType.getName()
                );
            }
            if (byName.containsKey(typeName)) {
                throw new IllegalArgumentException("Duplicate typeName: " + typeName);
            }
            if (byClass.containsKey(subtype)) {
                throw new IllegalArgumentException("Duplicate subtype: " + subtype.getName());
            }
            Entry<S> entry = new Entry<>(typeName, subtype, encoder, decoder);
            byName.put(typeName, entry);
            byClass.put(subtype, entry);
            return this;
        }

        public SealedTypeAdapterFactory<T> build() {
            return new SealedTypeAdapterFactory<>(baseType, typeField, byClass, byName);
        }
    }
}
