package dev.mine3d.builder;

import dev.mine3d.spatial.BlockPos3i;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SchematicFileStoreTest {
    @TempDir
    Path tempDir;

    @Test
    void roundTripsJsonAndSpongeSchematicsAndListsSorted() throws IOException {
        Path storeDir = tempDir.resolve("store");
        SchematicFileStore store = new SchematicFileStore(storeDir);
        Blueprint house = HouseMacro.generate(new HouseSpec(7, 7, 4, 3, Map.of()));

        Path jsonPath = store.save("beta.json", "json", house);
        Path v2Path = store.save("alpha.schem", "schem_v2", house);
        Path v3Path = store.save("gamma", "schem_v3", house);

        assertTrue(jsonPath.getFileName().toString().endsWith(".json"));
        assertTrue(v2Path.getFileName().toString().endsWith(".schem"));
        assertEquals("gamma.schem", v3Path.getFileName().toString());

        assertEquals(house, store.load("beta.json", "auto"));
        assertEquals(house, store.load("alpha.schem", "auto"));
        assertEquals(house, store.load("gamma.schem", "auto"));
        assertEquals(house, store.load("alpha.schem", "schem_v2"));
        assertEquals(house, store.load("gamma.schem", "schem_v3"));
        assertEquals(List.of("alpha.schem", "beta.json", "gamma.schem"), store.listFiles());

        assertThrows(IllegalArgumentException.class, () -> store.save("bad.txt", "json", house));
    }

    @Test
    void rejectsTraversalSeparatorsNullBytesDriveLettersAndSymlinkEscapes() throws IOException {
        Path storeDir = tempDir.resolve("store");
        Files.createDirectories(storeDir);
        SchematicFileStore store = new SchematicFileStore(storeDir);

        for (String bad : new String[]{
            null,
            "",
            "   ",
            "../evil.schem",
            "/etc/passwd",
            "sub/file.schem",
            "sub\\file.schem",
            "a\0b.schem",
            "C:\\evil.schem",
            "evil:stream.schem",
            ".."
        }) {
            assertThrows(IllegalArgumentException.class, () -> store.resolveSafe(bad), "Should reject: " + bad);
        }

        Path outside = tempDir.resolve("outside.schem");
        Files.writeString(outside, "secret");
        Path link = storeDir.resolve("escape.schem");
        Files.createSymbolicLink(link, outside);
        assertThrows(IllegalArgumentException.class, () -> store.resolveSafe("escape.schem"));
        assertThrows(IllegalArgumentException.class, () -> store.load("escape.schem", "auto"));
        assertThrows(
            IllegalArgumentException.class,
            () -> store.save(
                "escape.schem",
                "schem_v2",
                new Blueprint(
                    "x",
                    "X",
                    new BoundingBox3i(new BlockPos3i(0, 0, 0), new BlockPos3i(0, 0, 0)),
                    Map.of(new BlockPos3i(0, 0, 0), BlockStateSpec.of("minecraft:stone")),
                    List.of(new BlockPos3i(0, 0, 0))
                )
            )
        );
    }
}
