package io.mikaple.crythst.integration.minecraft.blueprint;

import io.mikaple.crythst.api.blueprint.Blueprint;
import io.mikaple.crythst.api.blueprint.BlueprintException;
import io.mikaple.crythst.api.blueprint.BlueprintFormat;
import io.mikaple.crythst.api.blueprint.BlueprintReader;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongArrayTag;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LitematicAndAxiomBlueprintTest {
    @BeforeAll
    static void bootstrapMinecraft() {
        BlueprintTestSupport.bootstrap();
    }

    @Test
    void litematicHandlesMultipleRegionsNegativeSizesAndTileEntities() throws IOException {
        final CompoundTag root = litematic();
        final byte[] file = BlueprintTestSupport.gzip(root);
        assertEquals(BlueprintFormat.LITEMATICA, BlueprintReader.detect(file));

        final Blueprint blueprint = BlueprintReader.read(file, "test.litematic",
                BlueprintTestSupport.registries());

        assertEquals(BlueprintFormat.LITEMATICA, blueprint.format());
        assertEquals("Test Litematic", blueprint.name());
        assertEquals(4903, blueprint.dataVersion());
        assertEquals(-3, blueprint.minX());
        assertEquals(0, blueprint.minY());
        assertEquals(-2, blueprint.minZ());
        assertEquals(2, blueprint.maxX());
        assertEquals(0, blueprint.maxY());
        assertEquals(2, blueprint.maxZ());
        assertEquals(6, blueprint.sizeX());
        assertEquals(1, blueprint.sizeY());
        assertEquals(5, blueprint.sizeZ());
        assertEquals(7, blueprint.blockCount());

        assertNull(blueprint.stateAt(-3, 0, -2), "explicit air stays empty");
        assertEquals(Blocks.STONE.defaultBlockState(), blueprint.stateAt(-2, 0, -2));
        assertEquals(Blocks.OAK_PLANKS.defaultBlockState(), blueprint.stateAt(-3, 0, -1));
        assertEquals(Blocks.STONE.defaultBlockState(), blueprint.stateAt(-2, 0, -1));
        // Negative Size on the second region extends from the positive corner.
        assertEquals(Blocks.STONE.defaultBlockState(), blueprint.stateAt(1, 0, 1));
        assertEquals(Blocks.STONE.defaultBlockState(), blueprint.stateAt(2, 0, 2));

        final CompoundTag chest = blueprint.blockEntityAt(-3, 0, -1);
        assertNotNull(chest);
        assertEquals("minecraft:chest", chest.getStringOr("id", ""));
        assertEquals(5, chest.getIntOr("Custom", 0));
        assertTrue(!chest.contains("x") && !chest.contains("y") && !chest.contains("z"));
    }

    @Test
    void litematicContiguousBitsCrossLongBoundary() throws IOException {
        final List<BlockState> paletteStates = distinctStates(20);
        final int cellCount = 13;
        final int[] values = new int[cellCount];
        for (int i = 0; i < cellCount; i++) {
            values[i] = (i * 7) % paletteStates.size();
        }
        // 20 palette entries -> 5 bits; 13 * 5 = 65 bits crosses the first long.
        final long[] packed = BlueprintTestSupport.packContiguous(values, 5);
        assertEquals(2, packed.length);

        final CompoundTag region = new CompoundTag();
        region.put("Size", BlueprintTestSupport.xyz(cellCount, 1, 1));
        region.put("Position", BlueprintTestSupport.xyz(0, 0, 0));
        final ListTag palette = new ListTag();
        for (BlockState state : paletteStates) {
            palette.add(BlueprintTestSupport.blockStateTag(state));
        }
        region.put("BlockStatePalette", palette);
        region.put("BlockStates", new LongArrayTag(packed));
        region.put("TileEntities", new ListTag());

        final CompoundTag regions = new CompoundTag();
        regions.put("Rows", region);
        final CompoundTag root = new CompoundTag();
        root.putInt("MinecraftDataVersion", 4903);
        root.putInt("Version", 7);
        root.put("Regions", regions);

        final Blueprint blueprint = BlueprintReader.read(BlueprintTestSupport.gzip(root),
                "bits.litematic", BlueprintTestSupport.registries());
        assertEquals(cellCount, blueprint.blockCount());
        for (int i = 0; i < cellCount; i++) {
            assertEquals(paletteStates.get(values[i]), blueprint.stateAt(i, 0, 0),
                    "packed value at x=" + i);
        }
    }

    @Test
    void litematicRejectsTruncatedBlockStates() {
        final CompoundTag region = new CompoundTag();
        region.put("Size", BlueprintTestSupport.xyz(4, 1, 1));
        region.put("Position", BlueprintTestSupport.xyz(0, 0, 0));
        final ListTag palette = new ListTag();
        palette.add(BlueprintTestSupport.blockStateTag(Blocks.STONE.defaultBlockState()));
        palette.add(BlueprintTestSupport.blockStateTag(Blocks.DIRT.defaultBlockState()));
        region.put("BlockStatePalette", palette);
        region.put("BlockStates", new LongArrayTag(new long[0]));
        final CompoundTag regions = new CompoundTag();
        regions.put("Broken", region);
        final CompoundTag root = new CompoundTag();
        root.putInt("Version", 7);
        root.put("Regions", regions);

        final BlueprintException failure = assertThrows(BlueprintException.class,
                () -> BlueprintReader.read(BlueprintTestSupport.gzip(root), "broken.litematic",
                        BlueprintTestSupport.registries()));
        assertTrue(failure.getMessage().contains("truncated BlockStates"),
                failure.getMessage());
    }

    @Test
    void axiomBlueprintIsDetectedByMagicNotExtension(@TempDir Path directory) throws IOException {
        final byte[] file = BlueprintTestSupport.axiom(axiomHeader(), axiomBlocks());
        final Path misleading = directory.resolve("actually-a-blueprint.schem");
        Files.write(misleading, file);

        assertEquals(BlueprintFormat.AXIOM_BLUEPRINT, BlueprintReader.detect(misleading));

        final Blueprint blueprint = BlueprintReader.read(misleading,
                BlueprintTestSupport.registries());
        assertEquals(BlueprintFormat.AXIOM_BLUEPRINT, blueprint.format());
        assertEquals("Test BP", blueprint.name());
        assertEquals(5023, blueprint.dataVersion());
        assertEquals(-16, blueprint.minX());
        assertEquals(0, blueprint.minY());
        assertEquals(-32, blueprint.minZ());
        assertEquals(-15, blueprint.maxX());
        assertEquals(0, blueprint.maxY());
        assertEquals(-31, blueprint.maxZ());
        assertEquals(2, blueprint.sizeX());
        assertEquals(1, blueprint.sizeY());
        assertEquals(2, blueprint.sizeZ());
        assertEquals(3, blueprint.blockCount());

        assertEquals(Blocks.STONE.defaultBlockState(), blueprint.stateAt(-16, 0, -32));
        assertEquals(Blocks.OAK_PLANKS.defaultBlockState(), blueprint.stateAt(-15, 0, -32));
        assertEquals(Blocks.CHEST.defaultBlockState(), blueprint.stateAt(-16, 0, -31));

        final CompoundTag chest = blueprint.blockEntityAt(-16, 0, -31);
        assertNotNull(chest);
        assertEquals("minecraft:chest", chest.getStringOr("id", ""));
        assertEquals(9, chest.getIntOr("Custom", 0));
        assertTrue(!chest.contains("x") && !chest.contains("y") && !chest.contains("z"));
    }

    @Test
    void axiomBlueprintAlsoAcceptsRawBlockDataNbt(@TempDir Path directory) throws IOException {
        final byte[] file = BlueprintTestSupport.axiom(axiomHeader(), axiomBlocks(), false);
        final Path path = directory.resolve("raw.bp");
        Files.write(path, file);
        final Blueprint blueprint = BlueprintReader.read(path, BlueprintTestSupport.registries());
        assertEquals(3, blueprint.blockCount());
        assertEquals(Blocks.CHEST.defaultBlockState(), blueprint.stateAt(-16, 0, -31));
    }

    private static CompoundTag litematic() {
        final CompoundTag main = new CompoundTag();
        main.put("Size", BlueprintTestSupport.xyz(2, 1, 2));
        main.put("Position", BlueprintTestSupport.xyz(-3, 0, -2));
        final ListTag mainPalette = new ListTag();
        mainPalette.add(BlueprintTestSupport.blockStateTag(Blocks.AIR.defaultBlockState()));
        mainPalette.add(BlueprintTestSupport.blockStateTag(Blocks.STONE.defaultBlockState()));
        mainPalette.add(BlueprintTestSupport.blockStateTag(Blocks.OAK_PLANKS.defaultBlockState()));
        main.put("BlockStatePalette", mainPalette);
        // Order is Y, Z, X (X fastest).
        main.put("BlockStates", new LongArrayTag(BlueprintTestSupport.packContiguous(
                new int[]{0, 1, 2, 1}, 2)));
        final ListTag tileEntities = new ListTag();
        final CompoundTag chest = new CompoundTag();
        chest.putInt("x", 0);
        chest.putInt("y", 0);
        chest.putInt("z", 1);
        chest.putString("id", "minecraft:chest");
        chest.putInt("Custom", 5);
        tileEntities.add(chest);
        main.put("TileEntities", tileEntities);

        final CompoundTag negative = new CompoundTag();
        negative.put("Size", BlueprintTestSupport.xyz(-2, 1, -2));
        negative.put("Position", BlueprintTestSupport.xyz(2, 0, 2));
        final ListTag negativePalette = new ListTag();
        negativePalette.add(BlueprintTestSupport.blockStateTag(Blocks.STONE.defaultBlockState()));
        negative.put("BlockStatePalette", negativePalette);
        negative.put("BlockStates", new LongArrayTag(
                BlueprintTestSupport.packContiguous(new int[]{0, 0, 0, 0}, 2)));
        negative.put("TileEntities", new ListTag());

        final CompoundTag regions = new CompoundTag();
        regions.put("Main", main);
        regions.put("Negative", negative);

        final CompoundTag root = new CompoundTag();
        root.putInt("MinecraftDataVersion", 4903);
        root.putInt("Version", 7);
        root.put("Metadata", BlueprintTestSupport.metadata("Test Litematic"));
        root.put("Regions", regions);
        return root;
    }

    private static CompoundTag axiomHeader() {
        final CompoundTag header = new CompoundTag();
        header.putInt("Version", 2);
        header.putString("Name", "Test BP");
        header.putString("Author", "test");
        header.putInt("BlockCount", 3);
        return header;
    }

    private static CompoundTag axiomBlocks() {
        final ListTag palette = new ListTag();
        palette.add(BlueprintTestSupport.blockStateTag(Blocks.STONE.defaultBlockState()));
        palette.add(BlueprintTestSupport.blockStateTag(Blocks.OAK_PLANKS.defaultBlockState()));
        palette.add(BlueprintTestSupport.blockStateTag(Blocks.CHEST.defaultBlockState()));
        palette.add(BlueprintTestSupport.blockStateTag(Blocks.AIR.defaultBlockState()));

        final int[] indices = new int[4096];
        java.util.Arrays.fill(indices, 3);
        indices[0] = 0;   // local (0,0,0)
        indices[1] = 1;   // local (1,0,0)
        indices[16] = 2;  // local (0,0,1)
        final CompoundTag blockStates = new CompoundTag();
        blockStates.put("palette", palette);
        blockStates.put("data", new LongArrayTag(BlueprintTestSupport.packVanilla(indices, 4)));

        final CompoundTag region = new CompoundTag();
        region.putInt("X", -1);
        region.putInt("Y", 0);
        region.putInt("Z", -2);
        region.put("BlockStates", blockStates);

        final ListTag regionList = new ListTag();
        regionList.add(region);

        final ListTag blockEntities = new ListTag();
        final CompoundTag chest = new CompoundTag();
        chest.putInt("x", -16);
        chest.putInt("y", 0);
        chest.putInt("z", -31);
        chest.putString("id", "minecraft:chest");
        chest.putInt("Custom", 9);
        blockEntities.add(chest);

        final CompoundTag blockTag = new CompoundTag();
        blockTag.putInt("DataVersion", 5023);
        blockTag.put("BlockRegion", regionList);
        blockTag.put("BlockEntities", blockEntities);
        blockTag.put("Entities", new ListTag());
        return blockTag;
    }

    private static List<BlockState> distinctStates(int count) {
        final List<BlockState> states = new ArrayList<>();
        for (Block block : BuiltInRegistries.BLOCK) {
            if (states.size() >= count) {
                break;
            }
            final BlockState state = block.defaultBlockState();
            if (!state.isAir() && !states.contains(state)) {
                states.add(state);
            }
        }
        assertEquals(count, states.size(), "test requires enough registered blocks");
        return states;
    }
}
