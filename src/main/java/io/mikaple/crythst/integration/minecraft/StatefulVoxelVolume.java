package io.mikaple.crythst.integration.minecraft;

import io.mikaple.crythst.physics.voxel.VoxelVolume;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * A {@link VoxelVolume} that also knows the Minecraft block state for each
 * voxel. This lets restored/persisted structures copy real blocks (and create
 * the matching block entities) into the auxiliary ticking level.
 */
public interface StatefulVoxelVolume extends VoxelVolume {
    /**
     * @return the block state at the voxel, or {@code null} when unavailable
     */
    BlockState blockState(int x, int y, int z);

    @Override
    default long contentHash() {
        long hash = VoxelVolume.super.contentHash();
        final var bounds = bounds();
        for (int y = bounds.minY(); y < bounds.maxY(); y++) {
            for (int z = bounds.minZ(); z < bounds.maxZ(); z++) {
                for (int x = bounds.minX(); x < bounds.maxX(); x++) {
                    if (!isSolid(x, y, z)) {
                        continue;
                    }
                    final BlockState state = blockState(x, y, z);
                    hash = (hash ^ (state == null ? 0 : Block.getId(state)))
                            * 0x100000001B3L;
                }
            }
        }
        return hash;
    }

    @Override
    default boolean contentHashIncludesVisualState() {
        return true;
    }
}
