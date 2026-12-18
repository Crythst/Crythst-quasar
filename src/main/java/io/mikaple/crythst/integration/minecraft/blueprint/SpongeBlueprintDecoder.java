package io.mikaple.crythst.integration.minecraft.blueprint;

import io.mikaple.crythst.api.blueprint.Blueprint;
import io.mikaple.crythst.api.blueprint.BlueprintAssembler;
import io.mikaple.crythst.api.blueprint.BlueprintException;
import io.mikaple.crythst.api.blueprint.BlueprintFormat;
import io.mikaple.crythst.api.blueprint.BlueprintLimits;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Decoder for Sponge Schematic v1, v2 and v3.
 *
 * <p>v1/v2 keep {@code Palette} and {@code BlockData} at the root; v3 nests
 * them in {@code Blocks} as {@code Palette} and {@code Data}. The palette is a
 * compound of state-string to index in v2/v3, and may be a string list in v1.
 * Block data is a sequence of VarInts in Y/Z/X order (X fastest).</p>
 */
final class SpongeBlueprintDecoder {
    private SpongeBlueprintDecoder() {
    }

    static Blueprint decode(CompoundTag root, BlueprintFormat format, String fallbackName,
                            HolderLookup<Block> blocks, BlueprintLimits limits) {
        final int width = BlueprintNbt.intValue(root, "Width", -1);
        final int height = BlueprintNbt.intValue(root, "Height", -1);
        final int length = BlueprintNbt.intValue(root, "Length", -1);
        if (width <= 0 || height <= 0 || length <= 0) {
            throw new BlueprintException("Sponge schematic has invalid dimensions: "
                    + width + "x" + height + "x" + length);
        }
        limits.validateSize(width, height, length);

        final CompoundTag blocksTag = format == BlueprintFormat.SPONGE_V3
                ? BlueprintNbt.compound(root, "Blocks") : null;
        if (format == BlueprintFormat.SPONGE_V3 && blocksTag == null) {
            throw new BlueprintException("Sponge v3 schematic is missing the Blocks compound");
        }

        final Tag paletteTag = format == BlueprintFormat.SPONGE_V3
                ? blocksTag.get("Palette") : root.get("Palette");
        final byte[] blockData = format == BlueprintFormat.SPONGE_V3
                ? firstNonNull(BlueprintNbt.byteArray(blocksTag, "Data"),
                BlueprintNbt.byteArray(blocksTag, "BlockData"))
                : firstNonNull(BlueprintNbt.byteArray(root, "BlockData"),
                BlueprintNbt.byteArray(root, "Data"));
        if (paletteTag == null || blockData == null) {
            throw new BlueprintException("Sponge schematic is missing Palette or BlockData");
        }

        final BlueprintAssembler out = new BlueprintAssembler();
        final BlockState[] palette = decodePalette(paletteTag, blocks, out);

        int[] offset = BlueprintNbt.intArray(root, "Offset");
        if (offset == null && blocksTag != null) {
            offset = BlueprintNbt.intArray(blocksTag, "Offset");
        }
        if (offset == null || offset.length < 3) {
            offset = new int[]{0, 0, 0};
        }

        final BlueprintNbt.VarIntReader reader = new BlueprintNbt.VarIntReader(blockData);
        final long cells = (long) width * height * length;
        for (int y = 0; y < height; y++) {
            for (int z = 0; z < length; z++) {
                for (int x = 0; x < width; x++) {
                    final int paletteIndex = reader.read();
                    if (paletteIndex < 0 || paletteIndex >= palette.length) {
                        out.warn("Sponge BlockData references palette index " + paletteIndex
                                + " but the palette has " + palette.length + " entries");
                        out.skippedBlock();
                        continue;
                    }
                    final BlockState state = palette[paletteIndex];
                    if (state == null || state.isAir()) {
                        if (state == null) {
                            out.skippedBlock();
                        }
                        continue;
                    }
                    out.put(offset[0] + x, offset[1] + y, offset[2] + z, state);
                }
            }
            limits.validateBlockCount(out.blockCount());
        }
        if (reader.offset() < blockData.length) {
            out.warn("Sponge BlockData has " + (blockData.length - reader.offset())
                    + " trailing byte(s) after " + cells + " cells");
        }

        addBlockEntities(root, blocksTag, offset, out);
        final int dataVersion = BlueprintNbt.intValue(root, "DataVersion", 0);
        return out.build(metadataName(root, fallbackName), format, dataVersion, limits);
    }

    private static BlockState[] decodePalette(Tag paletteTag, HolderLookup<Block> blocks,
                                              BlueprintAssembler out) {
        if (paletteTag instanceof CompoundTag palette) {
            int max = -1;
            for (String key : palette.keySet()) {
                max = Math.max(max, BlueprintNbt.intValue(palette, key, -1));
            }
            if (max < 0) {
                throw new BlueprintException("Sponge Palette does not contain any indices");
            }
            final BlockState[] states = new BlockState[max + 1];
            for (String key : palette.keySet()) {
                final int index = BlueprintNbt.intValue(palette, key, -1);
                if (index < 0 || index >= states.length) {
                    out.warn("Sponge Palette index " + index + " is out of range for " + key);
                    continue;
                }
                final BlockState state = BlueprintNbt.decodeBlockStateString(blocks, key);
                if (state == null) {
                    out.unknownState(key);
                }
                states[index] = state;
            }
            return states;
        }
        if (paletteTag instanceof ListTag palette) {
            final BlockState[] states = new BlockState[palette.size()];
            for (int i = 0; i < palette.size(); i++) {
                final Tag entry = palette.get(i);
                final BlockState state;
                if (entry.asString().isPresent()) {
                    state = BlueprintNbt.decodeBlockStateString(blocks, entry.asString().get());
                } else if (entry.asCompound().isPresent()) {
                    state = BlueprintNbt.decodeBlockState(blocks, entry.asCompound().get());
                } else {
                    state = null;
                }
                if (state == null) {
                    out.unknownState(entry.toString());
                }
                states[i] = state;
            }
            return states;
        }
        throw new BlueprintException("Sponge Palette must be a compound or a list");
    }

    private static void addBlockEntities(CompoundTag root, CompoundTag blocksTag,
                                         int[] offset, BlueprintAssembler out) {
        addBlockEntityList(BlueprintNbt.list(root, "BlockEntities"), offset, out);
        addBlockEntityList(BlueprintNbt.list(root, "TileEntities"), offset, out);
        if (blocksTag != null) {
            addBlockEntityList(BlueprintNbt.list(blocksTag, "BlockEntities"), offset, out);
            addBlockEntityList(BlueprintNbt.list(blocksTag, "TileEntities"), offset, out);
        }
    }

    private static void addBlockEntityList(ListTag list, int[] offset, BlueprintAssembler out) {
        for (int i = 0; i < list.size(); i++) {
            final CompoundTag entity = list.getCompoundOrEmpty(i);
            if (entity.isEmpty()) {
                continue;
            }
            int[] pos = BlueprintNbt.triple(entity, "Pos");
            if (pos == null) {
                pos = new int[]{
                        BlueprintNbt.intValue(entity, "x", 0),
                        BlueprintNbt.intValue(entity, "y", 0),
                        BlueprintNbt.intValue(entity, "z", 0)
                };
            }
            out.blockEntity(offset[0] + pos[0], offset[1] + pos[1], offset[2] + pos[2], entity);
        }
    }

    private static String metadataName(CompoundTag root, String fallback) {
        final CompoundTag metadata = BlueprintNbt.compound(root, "Metadata");
        if (metadata != null) {
            final String name = metadata.getStringOr("Name", "");
            if (!name.isEmpty()) {
                return name;
            }
        }
        return fallback;
    }

    private static byte[] firstNonNull(byte[] first, byte[] second) {
        return first != null ? first : second;
    }
}
