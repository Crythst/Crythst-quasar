package io.mikaple.crythst.api.blueprint;

import io.mikaple.crythst.integration.minecraft.blueprint.BlueprintTestSupport;
import net.minecraft.core.Direction;
import net.minecraft.nbt.ByteArrayTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BlueprintReaderTest {
    @BeforeAll
    static void bootstrapMinecraft() {
        BlueprintTestSupport.bootstrap();
    }

    @Test
    void spongeV2DecodesGzipPaletteOffsetsAndBlockEntities() throws IOException {
        final byte[] file = BlueprintTestSupport.gzip(spongeV2());
        assertEquals(BlueprintFormat.SPONGE_V2, BlueprintReader.detect(file));

        final Blueprint blueprint = BlueprintReader.read(file, "fallback.schem",
                BlueprintTestSupport.registries());

        assertEquals(BlueprintFormat.SPONGE_V2, blueprint.format());
        assertEquals("Test v2", blueprint.name());
        assertEquals(5023, blueprint.dataVersion());
        assertEquals(-1, blueprint.minX());
        assertEquals(0, blueprint.minY());
        assertEquals(2, blueprint.minZ());
        assertEquals(1, blueprint.maxX());
        assertEquals(1, blueprint.maxY());
        assertEquals(3, blueprint.maxZ());
        assertEquals(3, blueprint.sizeX());
        assertEquals(2, blueprint.sizeY());
        assertEquals(2, blueprint.sizeZ());
        assertEquals(11, blueprint.blockCount());
        assertEquals(3, blueprint.paletteSize());
        assertEquals(1, blueprint.unknownStateCount());
        assertEquals(1, blueprint.skippedBlockCount());
        assertFalse(blueprint.warnings().isEmpty());

        assertEquals(Blocks.STONE.defaultBlockState(), blueprint.stateAt(-1, 0, 2));
        assertEquals(Blocks.OAK_STAIRS.defaultBlockState()
                        .setValue(StairBlock.FACING, Direction.EAST),
                blueprint.stateAt(0, 0, 2));
        assertEquals(Blocks.CHEST.defaultBlockState()
                        .setValue(net.minecraft.world.level.block.HorizontalDirectionalBlock.FACING,
                                Direction.NORTH),
                blueprint.stateAt(-1, 0, 3));
        assertNull(blueprint.stateAt(1, 1, 3), "unknown state must be skipped");
        assertFalse(blueprint.hasBlock(1, 1, 3));

        final CompoundTag chest = blueprint.blockEntityAt(-1, 0, 3);
        assertNotNull(chest);
        assertEquals("minecraft:chest", chest.getStringOr("id", ""));
        assertEquals(7, chest.getIntOr("Custom", 0));
        assertFalse(chest.contains("Pos"));
        assertFalse(chest.contains("Id"));

        // Defensive copy: mutating the returned tag must not change the blueprint.
        chest.putInt("Custom", 99);
        assertEquals(7, blueprint.blockEntityAt(-1, 0, 3).getIntOr("Custom", 0));

        final AtomicInteger visited = new AtomicInteger();
        blueprint.forEachBlock(block -> visited.incrementAndGet());
        assertEquals(11, visited.get());
        assertEquals(11, blueprint.blockChanges().size());
        assertTrue(blueprint.blockChanges().stream()
                .anyMatch(block -> block.x() == -1 && block.y() == 0 && block.z() == 3
                        && block.blockEntity() != null));
    }

    @Test
    void spongeV2AlsoReadsUncompressedNbt() throws IOException {
        final Blueprint blueprint = BlueprintReader.read(BlueprintTestSupport.raw(spongeV2()),
                "raw.schem", BlueprintTestSupport.registries());
        assertEquals(BlueprintFormat.SPONGE_V2, blueprint.format());
        assertEquals(11, blueprint.blockCount());
    }

    @Test
    void spongeV3UnwrapsNestedSchematicAndKeepsNegativeOffset() throws IOException {
        final byte[] file = BlueprintTestSupport.raw(spongeV3());
        assertEquals(BlueprintFormat.SPONGE_V3, BlueprintReader.detect(file));

        final Blueprint blueprint = BlueprintReader.read(file, "v3.schem",
                BlueprintTestSupport.registries());

        assertEquals(BlueprintFormat.SPONGE_V3, blueprint.format());
        assertEquals("Test v3", blueprint.name());
        assertEquals(-2, blueprint.minX());
        assertEquals(-1, blueprint.minZ());
        assertEquals(2, blueprint.sizeX());
        assertEquals(1, blueprint.sizeY());
        assertEquals(2, blueprint.sizeZ());
        assertEquals(4, blueprint.blockCount());
        assertEquals(2, blueprint.paletteSize());
        assertEquals(Blocks.DIRT.defaultBlockState(), blueprint.stateAt(-2, 0, -1));
        assertEquals(Blocks.OAK_PLANKS.defaultBlockState(), blueprint.stateAt(-1, 0, -1));
        assertEquals(Blocks.OAK_PLANKS.defaultBlockState(), blueprint.stateAt(-2, 0, 0));
        assertEquals(Blocks.DIRT.defaultBlockState(), blueprint.stateAt(-1, 0, 0));
    }

    @Test
    void spongeV1ReadsStringPaletteListFromStream() throws IOException {
        final CompoundTag tag = new CompoundTag();
        tag.putShort("Width", (short) 2);
        tag.putShort("Height", (short) 1);
        tag.putShort("Length", (short) 1);
        tag.put("Offset", new IntArrayTag(new int[]{-1, 0, 0}));
        final ListTag palette = new ListTag();
        palette.add(net.minecraft.nbt.StringTag.valueOf("minecraft:stone"));
        palette.add(net.minecraft.nbt.StringTag.valueOf("minecraft:oak_planks"));
        tag.put("Palette", palette);
        tag.put("BlockData", new ByteArrayTag(BlueprintTestSupport.varInts(0, 1)));
        tag.put("Metadata", BlueprintTestSupport.metadata("Test v1"));

        final byte[] file = BlueprintTestSupport.gzip(tag);
        assertEquals(BlueprintFormat.SPONGE_V1, BlueprintReader.detect(file));
        final Blueprint blueprint = BlueprintReader.read(
                new java.io.ByteArrayInputStream(file), "v1.schem",
                BlueprintTestSupport.registries());

        assertEquals(BlueprintFormat.SPONGE_V1, blueprint.format());
        assertEquals("Test v1", blueprint.name());
        assertEquals(-1, blueprint.minX());
        assertEquals(2, blueprint.sizeX());
        assertEquals(Blocks.STONE.defaultBlockState(), blueprint.stateAt(-1, 0, 0));
        assertEquals(Blocks.OAK_PLANKS.defaultBlockState(), blueprint.stateAt(0, 0, 0));
    }

    @Test
    void vanillaStructureDecodesPaletteBlocksAndNbt() throws IOException {
        final Blueprint blueprint = BlueprintReader.read(
                BlueprintTestSupport.gzip(vanilla()), "structure.nbt",
                BlueprintTestSupport.registries());

        assertEquals(BlueprintFormat.VANILLA_STRUCTURE, blueprint.format());
        assertEquals(0, blueprint.minX());
        assertEquals(2, blueprint.sizeX());
        assertEquals(1, blueprint.sizeY());
        assertEquals(1, blueprint.sizeZ());
        assertEquals(2, blueprint.blockCount());
        assertEquals(Blocks.STONE.defaultBlockState(), blueprint.stateAt(0, 0, 0));
        assertEquals(Blocks.CHEST.defaultBlockState(), blueprint.stateAt(1, 0, 0));
        assertNotNull(blueprint.blockEntityAt(1, 0, 0));
        assertEquals("minecraft:chest", blueprint.blockEntityAt(1, 0, 0)
                .getStringOr("id", ""));
    }

    @Test
    void legacySchematicUsesClassicMapperAndTileEntities() throws IOException {
        final Blueprint blueprint = BlueprintReader.read(
                BlueprintTestSupport.gzip(legacy()), "legacy.schematic",
                BlueprintTestSupport.registries());

        assertEquals(BlueprintFormat.MCEDIT_LEGACY, blueprint.format());
        assertEquals(2, blueprint.sizeX());
        assertEquals(1, blueprint.sizeY());
        assertEquals(2, blueprint.sizeZ());
        assertEquals(3, blueprint.blockCount());
        assertEquals(Blocks.STONE.defaultBlockState(), blueprint.stateAt(0, 0, 0));
        assertEquals(Blocks.DIRT.defaultBlockState(), blueprint.stateAt(1, 0, 0));
        assertNull(blueprint.stateAt(0, 0, 1));
        assertEquals(Blocks.STONE.defaultBlockState(), blueprint.stateAt(1, 0, 1));
        assertNotNull(blueprint.blockEntityAt(1, 0, 0));
        assertEquals(3, blueprint.blockEntityAt(1, 0, 0).getIntOr("Custom", 0));
    }

    @Test
    void legacySchematicAcceptsCustomMapperAndRejectsUnmappedIds() {
        final LegacyBlockMapper custom = LegacyBlockMapper.of(Map.of(
                1 << 4, Blocks.GOLD_BLOCK.defaultBlockState(),
                3 << 4, Blocks.IRON_BLOCK.defaultBlockState()));
        final Blueprint customResult = assertDoesNotThrow(() -> BlueprintReader.read(
                BlueprintTestSupport.gzip(legacy()), "legacy.schematic",
                BlueprintTestSupport.registries(), BlueprintLimits.DEFAULT, custom));
        assertEquals(Blocks.GOLD_BLOCK.defaultBlockState(), customResult.stateAt(0, 0, 0));

        final BlueprintException unavailable = assertThrows(BlueprintException.class,
                () -> BlueprintReader.read(BlueprintTestSupport.gzip(legacy()), "legacy.schematic",
                        BlueprintTestSupport.registries(), BlueprintLimits.DEFAULT,
                        LegacyBlockMapper.unavailable()));
        assertTrue(unavailable.getMessage().contains("no modern mapping"),
                unavailable.getMessage());

        final CompoundTag unmapped = legacy();
        unmapped.put("Blocks", new ByteArrayTag(new byte[]{36}));
        unmapped.putShort("Width", (short) 1);
        unmapped.putShort("Height", (short) 1);
        unmapped.putShort("Length", (short) 1);
        final BlueprintException unknown = assertThrows(BlueprintException.class,
                () -> BlueprintReader.read(BlueprintTestSupport.gzip(unmapped), "unknown.schematic",
                        BlueprintTestSupport.registries()));
        assertTrue(unknown.getMessage().contains("ID 36"), unknown.getMessage());
    }

    @Test
    void legacyAddBlocksAreAppliedBeforeCustomMapping() throws IOException {
        final CompoundTag tag = new CompoundTag();
        tag.putShort("Width", (short) 1);
        tag.putShort("Height", (short) 1);
        tag.putShort("Length", (short) 1);
        tag.put("Blocks", new ByteArrayTag(new byte[]{0}));
        // Low nibble of byte 0 is the high-ID nibble for cell 0: 0x100 | 0 = 256.
        tag.put("AddBlocks", new ByteArrayTag(new byte[]{0x01}));
        final LegacyBlockMapper mapper = LegacyBlockMapper.of(Map.of(
                256 << 4, Blocks.DIAMOND_BLOCK.defaultBlockState()));

        final Blueprint blueprint = BlueprintReader.read(BlueprintTestSupport.gzip(tag),
                "addblocks.schematic", BlueprintTestSupport.registries(),
                BlueprintLimits.DEFAULT, mapper);
        assertEquals(BlueprintFormat.MCEDIT_LEGACY, blueprint.format());
        assertEquals(Blocks.DIAMOND_BLOCK.defaultBlockState(), blueprint.stateAt(0, 0, 0));
    }

    @Test
    void unknownVanillaPaletteEntryIsReportedAndSkipped() throws IOException {
        final CompoundTag tag = vanilla();
        final ListTag palette = tag.getListOrEmpty("palette");
        palette.add(BlueprintTestSupport.blockStateTag(Blocks.DIRT.defaultBlockState()));
        final CompoundTag bad = new CompoundTag();
        bad.putString("Name", "minecraft:definitely_not_a_block");
        palette.set(1, bad);
        // The second block now references the unknown palette entry.
        final Blueprint blueprint = BlueprintReader.read(BlueprintTestSupport.gzip(tag),
                "unknown.nbt", BlueprintTestSupport.registries());

        assertEquals(1, blueprint.blockCount());
        assertEquals(1, blueprint.unknownStateCount());
        assertEquals(1, blueprint.skippedBlockCount());
        assertTrue(blueprint.warnings().stream()
                .anyMatch(warning -> warning.contains("definitely_not_a_block")));
    }

    @Test
    void limitsAreEnforcedBeforeMaterialisation() {
        final CompoundTag tag = spongeV2();
        tag.putShort("Width", (short) 3);
        tag.putShort("Height", (short) 3);
        tag.putShort("Length", (short) 3);
        final BlueprintLimits tooSmall = new BlueprintLimits(2, 2, 2, 100, 100, 1L << 20, 10);
        final BlueprintException failure = assertThrows(BlueprintException.class,
                () -> BlueprintReader.read(BlueprintTestSupport.gzip(tag), "big.schem",
                        BlueprintTestSupport.registries(), tooSmall));
        assertTrue(failure.getMessage().contains("exceeds the limit"), failure.getMessage());

        final BlueprintLimits tooFewBlocks =
                new BlueprintLimits(8, 8, 8, 128, 1, 1L << 20, 10);
        final BlueprintException blockFailure = assertThrows(BlueprintException.class,
                () -> BlueprintReader.read(BlueprintTestSupport.gzip(vanilla()), "many.nbt",
                        BlueprintTestSupport.registries(), tooFewBlocks));
        assertTrue(blockFailure.getMessage().contains("exceeding the limit"),
                blockFailure.getMessage());
    }

    private static CompoundTag spongeV2() {
        final CompoundTag tag = new CompoundTag();
        tag.putInt("Version", 2);
        tag.putInt("DataVersion", 5023);
        tag.putShort("Width", (short) 3);
        tag.putShort("Height", (short) 2);
        tag.putShort("Length", (short) 2);
        tag.put("Offset", new IntArrayTag(new int[]{-1, 0, 2}));

        final CompoundTag palette = new CompoundTag();
        palette.putInt("minecraft:stone", 0);
        palette.putInt("minecraft:oak_stairs[facing=east]", 1);
        palette.putInt("minecraft:chest[facing=north]", 2);
        palette.putInt("minecraft:definitely_missing", 3);
        tag.put("Palette", palette);

        final int[] cells = new int[12];
        cells[1] = 1;   // local (1,0,0) stairs
        cells[3] = 2;   // local (0,0,1) chest
        cells[11] = 3;  // local (2,1,1) unknown
        tag.put("BlockData", new ByteArrayTag(BlueprintTestSupport.varInts(cells)));

        final ListTag entities = new ListTag();
        final CompoundTag chest = new CompoundTag();
        chest.put("Pos", new IntArrayTag(new int[]{0, 0, 1}));
        chest.putString("Id", "minecraft:chest");
        chest.putInt("Custom", 7);
        entities.add(chest);
        tag.put("BlockEntities", entities);
        tag.put("Metadata", BlueprintTestSupport.metadata("Test v2"));
        return tag;
    }

    private static CompoundTag spongeV3() {
        final CompoundTag schematic = new CompoundTag();
        schematic.putInt("Version", 3);
        schematic.putInt("DataVersion", 5023);
        schematic.putShort("Width", (short) 2);
        schematic.putShort("Height", (short) 1);
        schematic.putShort("Length", (short) 2);
        schematic.put("Offset", new IntArrayTag(new int[]{-2, 0, -1}));

        final CompoundTag blocks = new CompoundTag();
        final CompoundTag palette = new CompoundTag();
        palette.putInt("minecraft:dirt", 0);
        palette.putInt("minecraft:air", 1);
        palette.putInt("minecraft:oak_planks", 2);
        blocks.put("Palette", palette);
        blocks.put("Data", new ByteArrayTag(
                BlueprintTestSupport.varInts(0, 2, 2, 0)));
        schematic.put("Blocks", blocks);
        schematic.put("Metadata", BlueprintTestSupport.metadata("Test v3"));

        final CompoundTag root = new CompoundTag();
        root.put("Schematic", schematic);
        return root;
    }

    private static CompoundTag vanilla() {
        final CompoundTag tag = new CompoundTag();
        tag.put("size", BlueprintTestSupport.intList(2, 1, 1));

        final ListTag palette = new ListTag();
        palette.add(BlueprintTestSupport.blockStateTag(Blocks.STONE.defaultBlockState()));
        palette.add(BlueprintTestSupport.blockStateTag(Blocks.CHEST.defaultBlockState()));
        tag.put("palette", palette);

        final ListTag blocks = new ListTag();
        final CompoundTag first = new CompoundTag();
        first.put("pos", BlueprintTestSupport.intList(0, 0, 0));
        first.putInt("state", 0);
        blocks.add(first);

        final CompoundTag second = new CompoundTag();
        second.put("pos", BlueprintTestSupport.intList(1, 0, 0));
        second.putInt("state", 1);
        final CompoundTag nbt = new CompoundTag();
        nbt.putString("id", "minecraft:chest");
        nbt.putInt("Custom", 4);
        second.put("nbt", nbt);
        blocks.add(second);
        tag.put("blocks", blocks);
        tag.put("entities", new ListTag());
        tag.putInt("DataVersion", 5023);
        return tag;
    }

    private static CompoundTag legacy() {
        final CompoundTag tag = new CompoundTag();
        tag.putShort("Width", (short) 2);
        tag.putShort("Height", (short) 1);
        tag.putShort("Length", (short) 2);
        tag.put("Blocks", new ByteArrayTag(new byte[]{1, 3, 0, 1}));
        tag.put("Data", new ByteArrayTag(new byte[4]));
        final ListTag entities = new ListTag();
        final CompoundTag chest = new CompoundTag();
        chest.putInt("x", 1);
        chest.putInt("y", 0);
        chest.putInt("z", 0);
        chest.putString("id", "minecraft:chest");
        chest.putInt("Custom", 3);
        entities.add(chest);
        tag.put("TileEntities", entities);
        return tag;
    }
}
