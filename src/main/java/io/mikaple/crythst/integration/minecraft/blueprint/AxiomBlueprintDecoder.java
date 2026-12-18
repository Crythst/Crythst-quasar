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

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;

/**
 * Decoder for Axiom Blueprint {@code .bp}.
 *
 * <p>Layout: big-endian magic {@code 182827830}, header length + uncompressed
 * NBT header, thumbnail length + bytes, block-data length, then the block-data
 * NBT (gzip or raw). The block payload contains {@code BlockRegion} entries
 * with section coordinates {@code X/Y/Z}, a {@code BlockStates} compound with
 * {@code palette}/{@code data} and a root {@code BlockEntities} list.</p>
 *
 * <p>Detection is by magic, so a {@code .bp} file renamed to {@code .schem} is
 * still decoded correctly and vice versa.</p>
 */
final class AxiomBlueprintDecoder {
    static final int MAGIC = 182827830;
    private static final int SECTION_CELLS = 4096;

    private AxiomBlueprintDecoder() {
    }

    static Blueprint decode(byte[] data, String fallbackName,
                            HolderLookup<Block> blocks, BlueprintLimits limits) throws IOException {
        try (DataInputStream input = new DataInputStream(new ByteArrayInputStream(data))) {
            final int magic = input.readInt();
            if (magic != MAGIC) {
                throw new BlueprintException("Not an Axiom blueprint (magic " + magic + ")");
            }
            final int headerLength = input.readInt();
            if (headerLength < 0 || headerLength > input.available()) {
                throw new BlueprintException("Corrupted Axiom blueprint header length "
                        + headerLength);
            }
            final byte[] headerBytes = input.readNBytes(headerLength);
            if (headerBytes.length != headerLength) {
                throw new BlueprintException("Corrupted Axiom blueprint header");
            }
            final CompoundTag header = BlueprintNbt.readRawCompound(headerBytes,
                    limits.maxNbtBytes());

            final int thumbnailLength = input.readInt();
            if (thumbnailLength < 0 || thumbnailLength > input.available()) {
                throw new BlueprintException("Corrupted Axiom blueprint thumbnail length "
                        + thumbnailLength);
            }
            input.skipNBytes(thumbnailLength);

            final int blockDataLength = input.readInt();
            final byte[] blockBytes;
            if (blockDataLength < 0) {
                throw new BlueprintException("Corrupted Axiom blueprint block-data length "
                        + blockDataLength);
            }
            if (blockDataLength == 0 || blockDataLength > input.available()) {
                // Some early exporters wrote zero/incorrect lengths. Fall back
                // to everything that remains rather than rejecting the file.
                blockBytes = input.readAllBytes();
                if (blockBytes.length == 0) {
                    throw new BlueprintException("Axiom blueprint has no block data");
                }
            } else {
                blockBytes = input.readNBytes(blockDataLength);
                if (blockBytes.length != blockDataLength) {
                    throw new BlueprintException("Corrupted Axiom blueprint block data");
                }
            }

            final CompoundTag blockTag = BlueprintNbt.readRoot(blockBytes, limits.maxNbtBytes());
            final ListTag regionList = BlueprintNbt.list(blockTag, "BlockRegion");
            limits.validateRegionCount(regionList.size());
            final BlueprintAssembler out = new BlueprintAssembler();
            for (int regionIndex = 0; regionIndex < regionList.size(); regionIndex++) {
                final CompoundTag region = regionList.getCompoundOrEmpty(regionIndex);
                if (region.isEmpty()) {
                    continue;
                }
                decodeRegion(region, regionIndex, blocks, out);
                limits.validateBlockCount(out.blockCount());
            }

            addBlockEntities(blockTag, out);
            final String name = header.getStringOr("Name", fallbackName);
            return out.build(name.isEmpty() ? fallbackName : name,
                    BlueprintFormat.AXIOM_BLUEPRINT,
                    BlueprintNbt.intValue(blockTag, "DataVersion", 0), limits);
        } catch (IOException failure) {
            throw failure;
        } catch (RuntimeException failure) {
            if (failure instanceof BlueprintException) {
                throw failure;
            }
            throw new BlueprintException("Failed to decode Axiom blueprint", failure);
        }
    }

    private static void decodeRegion(CompoundTag region, int regionIndex,
                                     HolderLookup<Block> blocks, BlueprintAssembler out) {
        final int sectionX = BlueprintNbt.intValue(region, "X", 0);
        final int sectionY = BlueprintNbt.intValue(region, "Y", 0);
        final int sectionZ = BlueprintNbt.intValue(region, "Z", 0);

        CompoundTag blockStates = BlueprintNbt.compound(region, "BlockStates");
        if (blockStates == null) {
            // Tolerate a flattened variant that stores palette/data directly.
            blockStates = region;
        }
        final ListTag paletteTags = BlueprintNbt.list(blockStates, "palette");
        if (paletteTags.isEmpty()) {
            out.warn("Axiom blueprint region " + regionIndex + " has no palette; skipped");
            return;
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
                        : "region " + regionIndex + " palette entry " + i)
                        : entry.toString());
            }
            palette[i] = state;
        }

        final int bits = palette.length <= 1 ? 0
                : (palette.length <= 256
                ? Math.max(4, BlueprintNbt.ceilLog2(palette.length))
                : BlueprintNbt.ceilLog2(palette.length));
        final long[] data = BlueprintNbt.longArray(blockStates, "data");
        if (bits > 0) {
            final long required = requiredVanillaLongs(SECTION_CELLS, bits);
            if (data == null || data.length < required) {
                throw new BlueprintException("Axiom blueprint region " + regionIndex
                        + " has a truncated BlockStates.data array: need " + required
                        + " longs, got " + (data == null ? 0 : data.length));
            }
        }
        final int[] indices = bits == 0 ? null
                : BlueprintNbt.unpackVanilla(data == null ? new long[0] : data, bits, SECTION_CELLS);

        for (int index = 0; index < SECTION_CELLS; index++) {
            final int paletteIndex = bits == 0 ? 0 : indices[index];
            if (paletteIndex < 0 || paletteIndex >= palette.length) {
                out.warn("Axiom blueprint region " + regionIndex
                        + " references palette index " + paletteIndex
                        + " but the palette has " + palette.length + " entries");
                out.skippedBlock();
                continue;
            }
            final BlockState state = palette[paletteIndex];
            if (state == null) {
                out.skippedBlock();
                continue;
            }
            if (state.isAir()) {
                continue;
            }
            final int x = sectionX * 16 + (index & 15);
            final int y = sectionY * 16 + ((index >> 8) & 15);
            final int z = sectionZ * 16 + ((index >> 4) & 15);
            out.put(x, y, z, state);
        }
    }

    private static void addBlockEntities(CompoundTag blockTag, BlueprintAssembler out) {
        final ListTag list = BlueprintNbt.list(blockTag, "BlockEntities");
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
            out.blockEntity(pos[0], pos[1], pos[2], entity);
        }
    }

    /** Number of longs needed by vanilla's padded bit storage. */
    private static long requiredVanillaLongs(int count, int bits) {
        final int valuesPerLong = 64 / bits;
        return (count + valuesPerLong - 1L) / valuesPerLong;
    }
}
