package io.mikaple.crythst.api.blueprint;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.state.BlockState;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Mutable accumulator used by format decoders before publishing an immutable
 * {@link Blueprint}.
 *
 * <p>Formats such as Litematica and Axiom are region based and may contain
 * negative coordinates. They are decoded into this sparse assembler first; the
 * assembler then validates the final bounding box against
 * {@link BlueprintLimits} and materialises the dense
 * {@link BlueprintVolume}. It never touches a level.</p>
 *
 * <p>This type is public only so the Minecraft integration decoders, which live
 * in another package, can build the API type. Callers should treat it as an
 * internal builder.</p>
 */
public final class BlueprintAssembler {
    private final Map<Long, BlockState> blocks = new HashMap<>();
    private final Map<Long, CompoundTag> blockEntities = new HashMap<>();
    private final Set<String> warnings = new LinkedHashSet<>();
    private int unknownPaletteEntries;
    private int skippedBlocks;

    /** Adds a non-air block. Air and {@code null} states are ignored. */
    public void put(int x, int y, int z, BlockState state) {
        if (state == null || state.isAir()) {
            return;
        }
        blocks.put(BlockPos.asLong(x, y, z), state);
    }

    /** Number of distinct non-air positions accumulated so far. */
    public int blockCount() {
        return blocks.size();
    }

    /** {@code true} when no non-air blocks have been accumulated. */
    public boolean isEmpty() {
        return blocks.isEmpty();
    }

    /**
     * Adds block-entity NBT at an absolute blueprint coordinate.
     *
     * <p>Position keys ({@code x}, {@code y}, {@code z}, {@code Pos}) are
     * removed because the blueprint stores positions separately. A legacy
     * {@code Id} string is normalised to the modern {@code id} key. The
     * remaining tag is copied, so the caller may reuse its instance.</p>
     */
    public void blockEntity(int x, int y, int z, CompoundTag tag) {
        if (tag == null || tag.isEmpty()) {
            return;
        }
        blockEntities.put(BlockPos.asLong(x, y, z), cleanBlockEntity(tag));
    }

    /** Adds a non-fatal decode warning. Duplicate messages are collapsed. */
    public void warn(String message) {
        if (message != null && !message.isBlank()) {
            warnings.add(message);
        }
    }

    /** Records one unresolved palette entry. */
    public void unknownState(String description) {
        unknownPaletteEntries++;
        warn("Unknown block state: " + description);
    }

    /** Records one block cell that referenced an unresolved palette entry. */
    public void skippedBlock() {
        skippedBlocks++;
    }

    public int unknownPaletteEntries() {
        return unknownPaletteEntries;
    }

    public int skippedBlocks() {
        return skippedBlocks;
    }

    /**
     * Validates the accumulated extent and publishes an immutable blueprint.
     */
    public Blueprint build(String name, BlueprintFormat format, int dataVersion,
                           BlueprintLimits limits) {
        Objects.requireNonNull(format, "format");
        Objects.requireNonNull(limits, "limits");
        limits.validateBlockCount(blocks.size());

        final String blueprintName = name == null ? "" : name;
        if (blocks.isEmpty()) {
            return new Blueprint(blueprintName, format, dataVersion, BlueprintVolume.empty(),
                    blockEntities, List.of(), List.copyOf(warnings),
                    unknownPaletteEntries, skippedBlocks);
        }

        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxY = Integer.MIN_VALUE;
        int maxZ = Integer.MIN_VALUE;
        for (long key : blocks.keySet()) {
            final int x = BlockPos.getX(key);
            final int y = BlockPos.getY(key);
            final int z = BlockPos.getZ(key);
            if (x < minX) minX = x;
            if (y < minY) minY = y;
            if (z < minZ) minZ = z;
            if (x > maxX) maxX = x;
            if (y > maxY) maxY = y;
            if (z > maxZ) maxZ = z;
        }
        limits.validateBounds(minX, minY, minZ, maxX, maxY, maxZ);

        final int sizeX = maxX - minX + 1;
        final int sizeY = maxY - minY + 1;
        final int sizeZ = maxZ - minZ + 1;
        final long cellCount = (long) sizeX * sizeY * sizeZ;
        if (cellCount > Integer.MAX_VALUE) {
            throw new BlueprintException("Blueprint volume " + cellCount
                    + " cannot be materialised in a Java array");
        }
        final int cells = (int) cellCount;
        final BlockState[] states = new BlockState[cells];
        for (Map.Entry<Long, BlockState> entry : blocks.entrySet()) {
            final long key = entry.getKey();
            final int localX = BlockPos.getX(key) - minX;
            final int localY = BlockPos.getY(key) - minY;
            final int localZ = BlockPos.getZ(key) - minZ;
            states[(localY * sizeZ + localZ) * sizeX + localX] = entry.getValue();
        }

        final BlueprintVolume volume =
                new BlueprintVolume(minX, minY, minZ, maxX, maxY, maxZ, states);
        return new Blueprint(blueprintName, format, dataVersion, volume,
                blockEntities, volume.palette(), List.copyOf(warnings),
                unknownPaletteEntries, skippedBlocks);
    }

    private static CompoundTag cleanBlockEntity(CompoundTag tag) {
        CompoundTag cleaned = tag;
        // Some exporters wrap the payload in a single Data compound.
        if (cleaned.size() == 1) {
            final CompoundTag data = cleaned.getCompoundOrEmpty("Data");
            if (!data.isEmpty()) {
                cleaned = data;
            }
        }
        final CompoundTag copy = cleaned.copy();
        copy.remove("x");
        copy.remove("y");
        copy.remove("z");
        copy.remove("Pos");
        final String legacyId = copy.getStringOr("Id", "");
        if (!legacyId.isEmpty()) {
            if (!copy.contains("id")) {
                copy.putString("id", legacyId);
            }
            copy.remove("Id");
        }
        return copy;
    }
}
