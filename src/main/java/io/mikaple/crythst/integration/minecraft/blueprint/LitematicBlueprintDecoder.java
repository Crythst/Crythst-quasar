package io.mikaple.crythst.integration.minecraft.blueprint;

import io.mikaple.crythst.api.blueprint.Blueprint;
import io.mikaple.crythst.api.blueprint.BlueprintAssembler;
import io.mikaple.crythst.api.blueprint.BlueprintException;
import io.mikaple.crythst.api.blueprint.BlueprintFormat;
import io.mikaple.crythst.api.blueprint.BlueprintLimits;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Decoder for Litematica {@code .litematic}.
 *
 * <p>Sizes may be negative: in that case the region extends opposite to the
 * positive axis and the stored position is adjusted exactly like Litematica
 * does. {@code BlockStates} are a contiguous, non-padded bit stream (unlike
 * vanilla section containers).</p>
 */
final class LitematicBlueprintDecoder {
    private LitematicBlueprintDecoder() {
    }

    static Blueprint decode(CompoundTag root, String fallbackName,
                            HolderLookup<Block> blocks, BlueprintLimits limits) {
        final CompoundTag regions = BlueprintNbt.compound(root, "Regions");
        if (regions == null || regions.isEmpty()) {
            throw new BlueprintException("Litematica is missing a non-empty Regions compound");
        }
        limits.validateRegionCount(regions.size());

        final BlueprintAssembler out = new BlueprintAssembler();
        long totalVolume = 0L;
        for (String regionName : regions.keySet()) {
            final CompoundTag region = BlueprintNbt.compound(regions, regionName);
            if (region == null || region.isEmpty()) {
                out.warn("Litematica region '" + regionName + "' is not a compound; skipped");
                continue;
            }
            final int[] rawSize = BlueprintNbt.triple(region, "Size");
            if (rawSize == null) {
                out.warn("Litematica region '" + regionName + "' has no Size; skipped");
                continue;
            }
            int width = rawSize[0];
            int height = rawSize[1];
            int length = rawSize[2];
            final int[] position = BlueprintNbt.triple(region, "Position");
            int offsetX = position == null ? 0 : position[0];
            int offsetY = position == null ? 0 : position[1];
            int offsetZ = position == null ? 0 : position[2];

            if (width < 0) {
                offsetX += width + 1;
                width = -width;
            }
            if (height < 0) {
                offsetY += height + 1;
                height = -height;
            }
            if (length < 0) {
                offsetZ += length + 1;
                length = -length;
            }
            if (width <= 0 || height <= 0 || length <= 0) {
                out.warn("Litematica region '" + regionName + "' has an empty size; skipped");
                continue;
            }
            limits.validateSize(width, height, length);
            totalVolume += (long) width * height * length;
            if (totalVolume > limits.maxCells() * 4L) {
                throw new BlueprintException("Litematica regions contain " + totalVolume
                        + " cells, exceeding the decode budget of "
                        + (limits.maxCells() * 4L));
            }

            final ListTag paletteTags = BlueprintNbt.list(region, "BlockStatePalette");
            if (paletteTags.isEmpty()) {
                out.warn("Litematica region '" + regionName
                        + "' has no BlockStatePalette; skipped");
                continue;
            }
            final BlockState[] palette = new BlockState[paletteTags.size()];
            for (int i = 0; i < paletteTags.size(); i++) {
                final net.minecraft.nbt.Tag rawEntry = paletteTags.get(i);
                final CompoundTag entry = rawEntry.asCompound().orElseGet(CompoundTag::new);
                final BlockState state = rawEntry.asString().isPresent()
                        ? BlueprintNbt.decodeBlockStateString(blocks, rawEntry.asString().get())
                        : BlueprintNbt.decodeBlockState(blocks, entry);
                if (state == null) {
                    out.unknownState(entry.isEmpty()
                            ? (rawEntry.asString().isPresent() ? rawEntry.asString().get()
                            : "region " + regionName + " palette entry " + i)
                            : entry.toString());
                }
                palette[i] = state;
            }

            final long[] data = BlueprintNbt.longArray(region, "BlockStates");
            final int bits = Math.max(2, BlueprintNbt.ceilLog2(palette.length));
            final long count = (long) width * height * length;
            final long required = BlueprintNbt.requiredContiguousLongs(count, bits);
            if (data == null || (data.length < required && palette.length > 1)) {
                throw new BlueprintException("Litematica region '" + regionName
                        + "' has a truncated BlockStates array: need " + required
                        + " longs, got " + (data == null ? 0 : data.length));
            }
            final long[] packed = data == null ? new long[0] : data;

            long index = 0L;
            for (int y = 0; y < height; y++) {
                for (int z = 0; z < length; z++) {
                    for (int x = 0; x < width; x++) {
                        final int paletteIndex = BlueprintNbt.readContiguous(packed, index++, bits);
                        if (paletteIndex < 0 || paletteIndex >= palette.length) {
                            out.warn("Litematica region '" + regionName
                                    + "' references palette index " + paletteIndex
                                    + " but the palette has " + palette.length + " entries");
                            out.skippedBlock();
                            continue;
                        }
                        final BlockState state = palette[paletteIndex];
                        if (state == null) {
                            out.skippedBlock();
                            continue;
                        }
                        if (!state.isAir()) {
                            out.put(offsetX + x, offsetY + y, offsetZ + z, state);
                        }
                    }
                    limits.validateBlockCount(out.blockCount());
                }
            }

            final ListTag tileEntities = BlueprintNbt.list(region, "TileEntities");
            for (int i = 0; i < tileEntities.size(); i++) {
                final CompoundTag entity = tileEntities.getCompoundOrEmpty(i);
                if (entity.isEmpty()) {
                    continue;
                }
                out.blockEntity(offsetX + BlueprintNbt.intValue(entity, "x", 0),
                        offsetY + BlueprintNbt.intValue(entity, "y", 0),
                        offsetZ + BlueprintNbt.intValue(entity, "z", 0), entity);
            }
        }

        return out.build(metadataName(root, fallbackName), BlueprintFormat.LITEMATICA,
                BlueprintNbt.intValue(root, "MinecraftDataVersion", 0), limits);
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
}
