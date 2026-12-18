package io.mikaple.crythst.api.blueprint;

import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Immutable dense block-state volume decoded from a blueprint.
 *
 * <p>Coordinates use an inclusive bounding box. Empty cells are represented by
 * {@code null}; air palette entries are normalised away so
 * {@link #stateAt(int, int, int)} only returns non-air states. The volume does
 * not know about worlds, physics or runtime block-change types. Callers can
 * iterate it through {@link Blueprint#forEachBlock} or
 * {@link Blueprint#blockChanges()}.</p>
 */
public final class BlueprintVolume {
    private final int minX;
    private final int minY;
    private final int minZ;
    private final int maxX;
    private final int maxY;
    private final int maxZ;
    private final BlockState[] states;
    private final List<BlockState> palette;
    private final int blockCount;

    BlueprintVolume(int minX, int minY, int minZ,
                    int maxX, int maxY, int maxZ, BlockState[] states) {
        this.minX = minX;
        this.minY = minY;
        this.minZ = minZ;
        this.maxX = maxX;
        this.maxY = maxY;
        this.maxZ = maxZ;
        this.states = Objects.requireNonNull(states, "states");
        if (states.length != (long) sizeX() * sizeY() * sizeZ()) {
            throw new IllegalArgumentException("State array does not match volume size");
        }

        final Set<BlockState> distinct = new LinkedHashSet<>();
        int count = 0;
        for (BlockState state : states) {
            if (state != null) {
                count++;
                distinct.add(state);
            }
        }
        this.palette = List.copyOf(new ArrayList<>(distinct));
        this.blockCount = count;
    }

    static BlueprintVolume empty() {
        return new BlueprintVolume(0, 0, 0, -1, -1, -1, new BlockState[0]);
    }

    public boolean isEmpty() {
        return states.length == 0;
    }

    /** Minimum X coordinate, inclusive. */
    public int minX() {
        return minX;
    }

    /** Minimum Y coordinate, inclusive. */
    public int minY() {
        return minY;
    }

    /** Minimum Z coordinate, inclusive. */
    public int minZ() {
        return minZ;
    }

    /** Maximum X coordinate, inclusive ({@code minX-1} when empty). */
    public int maxX() {
        return maxX;
    }

    /** Maximum Y coordinate, inclusive ({@code minY-1} when empty). */
    public int maxY() {
        return maxY;
    }

    /** Maximum Z coordinate, inclusive ({@code minZ-1} when empty). */
    public int maxZ() {
        return maxZ;
    }

    public int sizeX() {
        return Math.max(0, maxX - minX + 1);
    }

    public int sizeY() {
        return Math.max(0, maxY - minY + 1);
    }

    public int sizeZ() {
        return Math.max(0, maxZ - minZ + 1);
    }

    public long cellCount() {
        return (long) sizeX() * sizeY() * sizeZ();
    }

    /**
     * Block state at an absolute blueprint coordinate.
     *
     * @return the non-air state, or {@code null} outside the volume or for an
     *         empty cell
     */
    public @Nullable BlockState stateAt(int x, int y, int z) {
        if (!contains(x, y, z)) {
            return null;
        }
        return states[index(x, y, z)];
    }

    /** {@code true} when the coordinate contains a non-air block. */
    public boolean hasBlock(int x, int y, int z) {
        return stateAt(x, y, z) != null;
    }

    public boolean contains(int x, int y, int z) {
        return !isEmpty() && x >= minX && x <= maxX
                && y >= minY && y <= maxY && z >= minZ && z <= maxZ;
    }

    /**
     * Distinct non-air states in first-seen iteration order.
     */
    public List<BlockState> palette() {
        return palette;
    }

    public int paletteSize() {
        return palette.size();
    }

    /** Number of non-air cells. */
    public int blockCount() {
        return blockCount;
    }

    int index(int x, int y, int z) {
        if (!contains(x, y, z)) {
            throw new IndexOutOfBoundsException(
                    "Voxel " + x + "," + y + "," + z + " outside blueprint volume");
        }
        final int localX = x - minX;
        final int localY = y - minY;
        final int localZ = z - minZ;
        return (localY * sizeZ() + localZ) * sizeX() + localX;
    }
}
