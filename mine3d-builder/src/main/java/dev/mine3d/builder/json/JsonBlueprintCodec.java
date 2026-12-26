package dev.mine3d.builder.json;

import com.google.gson.JsonParseException;
import dev.mine3d.builder.Blueprint;
import dev.mine3d.builder.BlueprintCodec;

import java.nio.charset.StandardCharsets;
import java.util.Objects;

public final class JsonBlueprintCodec implements BlueprintCodec {
    private final com.google.gson.Gson gson;

    public JsonBlueprintCodec() {
        this.gson = BuilderJson.createGson();
    }

    @Override
    public String formatId() {
        return "json";
    }

    @Override
    public byte[] encode(Blueprint blueprint) {
        Objects.requireNonNull(blueprint, "blueprint");
        return gson.toJson(blueprint, Blueprint.class).getBytes(StandardCharsets.UTF_8);
    }

    @Override
    public Blueprint decode(byte[] data) {
        Objects.requireNonNull(data, "data");
        Blueprint blueprint = gson.fromJson(new String(data, StandardCharsets.UTF_8), Blueprint.class);
        if (blueprint == null) {
            throw new JsonParseException("Decoded blueprint was null");
        }
        return blueprint;
    }
}
