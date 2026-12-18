package io.mikaple.crythst.integration.minecraft.blueprint;

import io.mikaple.crythst.api.blueprint.Blueprint;
import io.mikaple.crythst.api.blueprint.BlueprintAssembler;
import io.mikaple.crythst.api.blueprint.BlueprintException;
import io.mikaple.crythst.api.blueprint.BlueprintFormat;
import io.mikaple.crythst.api.blueprint.BlueprintLimits;
import io.mikaple.crythst.api.blueprint.LegacyBlockMapper;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Decoder for legacy MCEdit/WorldEdit {@code .schematic} files.
 *
 * <p>The format stores block IDs and data values in {@code Blocks},
 * {@code Data} and optional {@code AddBlocks} nibble arrays. Modern Minecraft
 * has no built-in legacy-ID table, so resolution is delegated to a
 * {@link LegacyBlockMapper}. The default mapper is conservative and any
 * unknown ID/data pair fails clearly instead of silently producing a wrong
 * block.</p>
 */
final class LegacyBlueprintDecoder {
    private LegacyBlueprintDecoder() {
    }

    static Blueprint decode(CompoundTag root, String fallbackName,
                            HolderLookup<Block> blocks, BlueprintLimits limits,
                            LegacyBlockMapper mapper) {
        final int width = BlueprintNbt.intValue(root, "Width", -1);
        final int height = BlueprintNbt.intValue(root, "Height", -1);
        final int length = BlueprintNbt.intValue(root, "Length", -1);
        if (width <= 0 || height <= 0 || length <= 0) {
            throw new BlueprintException("Legacy schematic has invalid dimensions: "
                    + width + "x" + height + "x" + length);
        }
        limits.validateSize(width, height, length);

        final byte[] blockIds = BlueprintNbt.byteArray(root, "Blocks");
        if (blockIds == null) {
            throw new BlueprintException("Legacy schematic is missing the Blocks array");
        }
        final long volume = (long) width * height * length;
        if (blockIds.length < volume) {
            throw new BlueprintException("Legacy schematic Blocks array is too short: "
                    + blockIds.length + " bytes for " + volume + " cells");
        }
        final byte[] data = BlueprintNbt.byteArray(root, "Data");
        if (data != null && data.length < volume) {
            throw new BlueprintException("Legacy schematic Data array is too short: "
                    + data.length + " bytes for " + volume + " cells");
        }
        final byte[] addBlocks = BlueprintNbt.byteArray(root, "AddBlocks");

        final BlueprintAssembler out = new BlueprintAssembler();
        for (int index = 0; index < volume; index++) {
            final int legacyId = (blockIds[index] & 0xFF)
                    | (addBlocks == null ? 0 : addBlockNibble(addBlocks, index) << 8);
            if (legacyId == 0) {
                continue;
            }
            final int metadata = data == null ? 0 : data[index] & 0x0F;
            final BlockState state = mapper.map(blocks, legacyId, metadata);
            if (state == null) {
                throw new BlueprintException("Legacy schematic block ID " + legacyId
                        + " (data " + metadata + ") at cell " + index
                        + " has no modern mapping. Legacy numeric IDs are not available in"
                        + " the modern block registry; supply a LegacyBlockMapper or convert"
                        + " the schematic first.");
            }
            if (state.isAir()) {
                continue;
            }
            final int x = index % width;
            final int z = index % (width * length) / width;
            final int y = index / (width * length);
            out.put(x, y, z, state);
        }

        addTileEntities(root, out);
        return out.build(fallbackName, BlueprintFormat.MCEDIT_LEGACY,
                BlueprintNbt.intValue(root, "DataVersion", 0), limits);
    }

    private static int addBlockNibble(byte[] addBlocks, int index) {
        final int cell = index >> 1;
        if (cell < 0 || cell >= addBlocks.length) {
            return 0;
        }
        return (addBlocks[cell] >> ((index & 1) << 2)) & 0x0F;
    }

    private static void addTileEntities(CompoundTag root, BlueprintAssembler out) {
        final ListTag list = BlueprintNbt.list(root, "TileEntities");
        for (int i = 0; i < list.size(); i++) {
            final CompoundTag entity = list.getCompoundOrEmpty(i);
            if (entity.isEmpty()) {
                continue;
            }
            out.blockEntity(BlueprintNbt.intValue(entity, "x", 0),
                    BlueprintNbt.intValue(entity, "y", 0),
                    BlueprintNbt.intValue(entity, "z", 0), entity);
        }
    }
}
