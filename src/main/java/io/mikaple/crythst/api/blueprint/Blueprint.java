package io.mikaple.crythst.api.blueprint;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Immutable blueprint decoded from a supported project/schematic format.
 *
 * <p>A blueprint is pure data: it contains an immutable
 * {@link BlueprintVolume}, a defensive block-entity map and decode diagnostics.
 * It deliberately has no world writer, paster or {@code ServerLevel} reference.
 * The world runtime can consume {@link #blockChanges()} or
 * {@link #forEachBlock(Consumer)} and translate the entries into its own
 * {@code BlockChange} batches.</p>
 *
 * <p>Coordinates are absolute blueprint coordinates and already include the
 * minimum offset of the source file. Use {@link #minX()}, {@link #maxX()},
 * {@link #sizeX()} (and the Y/Z equivalents) to position a paste.</p>
 */
public final class Blueprint {
    private final String name;
    private final BlueprintFormat format;
    private final int dataVersion;
    private final BlueprintVolume volume;
    private final Map<BlockPos, CompoundTag> blockEntities;
    private final List<BlockState> palette;
    private final List<String> warnings;
    private final int unknownStateCount;
    private final int skippedBlockCount;

    Blueprint(String name, BlueprintFormat format, int dataVersion,
              BlueprintVolume volume, Map<Long, CompoundTag> blockEntities,
              List<BlockState> palette, List<String> warnings,
              int unknownStateCount, int skippedBlockCount) {
        this.name = name == null ? "" : name;
        this.format = Objects.requireNonNull(format, "format");
        this.dataVersion = dataVersion;
        this.volume = Objects.requireNonNull(volume, "volume");
        this.palette = List.copyOf(palette);
        this.warnings = List.copyOf(warnings);
        this.unknownStateCount = unknownStateCount;
        this.skippedBlockCount = skippedBlockCount;

        final Map<BlockPos, CompoundTag> entities = new LinkedHashMap<>();
        for (Map.Entry<Long, CompoundTag> entry : blockEntities.entrySet()) {
            entities.put(BlockPos.of(entry.getKey()), entry.getValue().copy());
        }
        this.blockEntities = Collections.unmodifiableMap(entities);
    }

    /** Blueprint name from metadata, or the caller's fallback file name. */
    public String name() {
        return name;
    }

    /** Detected source format. */
    public BlueprintFormat format() {
        return format;
    }

    /**
     * Minecraft {@code DataVersion} stored in the file, or {@code 0} when the
     * format has none. DataFixerUpper migration is not applied.
     */
    public int dataVersion() {
        return dataVersion;
    }

    /** Immutable dense volume. */
    public BlueprintVolume volume() {
        return volume;
    }

    public boolean isEmpty() {
        return volume.isEmpty();
    }

    public int minX() {
        return volume.minX();
    }

    public int minY() {
        return volume.minY();
    }

    public int minZ() {
        return volume.minZ();
    }

    public int maxX() {
        return volume.maxX();
    }

    public int maxY() {
        return volume.maxY();
    }

    public int maxZ() {
        return volume.maxZ();
    }

    public int sizeX() {
        return volume.sizeX();
    }

    public int sizeY() {
        return volume.sizeY();
    }

    public int sizeZ() {
        return volume.sizeZ();
    }

    public long cellCount() {
        return volume.cellCount();
    }

    /**
     * Block state at an absolute blueprint coordinate.
     *
     * @return the non-air state, or {@code null} outside the volume or empty
     */
    public @Nullable BlockState stateAt(int x, int y, int z) {
        return volume.stateAt(x, y, z);
    }

    /** {@code true} when the coordinate contains a non-air block. */
    public boolean hasBlock(int x, int y, int z) {
        return volume.hasBlock(x, y, z);
    }

    /**
     * Distinct non-air states in first-seen order.
     */
    public List<BlockState> palette() {
        return palette;
    }

    public int paletteSize() {
        return palette.size();
    }

    /** Number of non-air cells. */
    public int blockCount() {
        return volume.blockCount();
    }

    /**
     * Number of distinct palette entries that could not be resolved and were
     * therefore skipped. See {@link #warnings()} for details.
     */
    public int unknownStateCount() {
        return unknownStateCount;
    }

    /** Number of block cells skipped because their palette entry was unknown. */
    public int skippedBlockCount() {
        return skippedBlockCount;
    }

    /** Non-fatal decode warnings, in first-seen order. */
    public List<String> warnings() {
        return warnings;
    }

    /**
     * Block-entity NBT keyed by absolute blueprint coordinate.
     *
     * <p>Position keys are removed; a legacy {@code Id} is normalised to
     * {@code id}. Both the map and the tags are defensive copies.</p>
     */
    public Map<BlockPos, CompoundTag> blockEntities() {
        final Map<BlockPos, CompoundTag> copy = new LinkedHashMap<>();
        for (Map.Entry<BlockPos, CompoundTag> entry : blockEntities.entrySet()) {
            copy.put(entry.getKey(), entry.getValue().copy());
        }
        return Collections.unmodifiableMap(copy);
    }

    /** Block-entity NBT at a coordinate, or {@code null}. Defensive copy. */
    public @Nullable CompoundTag blockEntityAt(int x, int y, int z) {
        final CompoundTag tag = blockEntities.get(new BlockPos(x, y, z));
        return tag == null ? null : tag.copy();
    }

    /**
     * Iterates every non-air block in deterministic Y/Z/X order.
     *
     * <p>Each entry carries the absolute coordinate, state and a defensive copy
     * of the block-entity tag (if any). The consumer must not retain or mutate
     * the blueprint; it only receives snapshots.</p>
     */
    public void forEachBlock(Consumer<BlueprintBlock> consumer) {
        Objects.requireNonNull(consumer, "consumer");
        if (volume.isEmpty()) {
            return;
        }
        for (int y = minY(); y <= maxY(); y++) {
            for (int z = minZ(); z <= maxZ(); z++) {
                for (int x = minX(); x <= maxX(); x++) {
                    final BlockState state = volume.stateAt(x, y, z);
                    if (state != null) {
                        consumer.accept(new BlueprintBlock(x, y, z, state,
                                blockEntities.get(new BlockPos(x, y, z))));
                    }
                }
            }
        }
    }

    /**
     * Snapshot of every non-air block, suitable for world-runtime
     * {@code BlockChange} batching.
     */
    public List<BlueprintBlock> blockChanges() {
        final List<BlueprintBlock> result = new ArrayList<>(blockCount());
        forEachBlock(result::add);
        return List.copyOf(result);
    }

    /** Alias for {@link #blockChanges()}. */
    public List<BlueprintBlock> blocks() {
        return blockChanges();
    }
}
