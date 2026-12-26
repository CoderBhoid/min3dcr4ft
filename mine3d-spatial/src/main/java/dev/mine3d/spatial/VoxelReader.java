package dev.mine3d.spatial;

@FunctionalInterface
public interface VoxelReader {
    SectionBlock at(int localX, int localY, int localZ);
}
