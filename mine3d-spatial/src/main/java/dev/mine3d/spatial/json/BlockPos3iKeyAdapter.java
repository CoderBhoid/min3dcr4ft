package dev.mine3d.spatial.json;

import com.google.gson.TypeAdapter;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.google.gson.stream.JsonWriter;
import dev.mine3d.spatial.BlockPos3i;

import java.io.IOException;

public final class BlockPos3iKeyAdapter extends TypeAdapter<BlockPos3i> {
    @Override
    public void write(JsonWriter out, BlockPos3i value) throws IOException {
        if (value == null) {
            out.nullValue();
            return;
        }
        out.value(value.toKeyString());
    }

    @Override
    public BlockPos3i read(JsonReader in) throws IOException {
        if (in.peek() == JsonToken.NULL) {
            in.nextNull();
            return null;
        }
        return BlockPos3i.fromKeyString(in.nextString());
    }
}
