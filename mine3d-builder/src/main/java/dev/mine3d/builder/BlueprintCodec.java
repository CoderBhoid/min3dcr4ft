package dev.mine3d.builder;

public interface BlueprintCodec {
    String formatId();

    byte[] encode(Blueprint blueprint);

    Blueprint decode(byte[] data);
}
