package io.mikaple.crythst.physics.voxel;

import io.mikaple.crythst.physics.material.PhysicsMaterial;

/**
 * Read-only block grid consumed by the voxel collider builder.
 *
 * <p>Coordinates are structure-local integer voxels. The default block scale is
 * one metre per voxel.</p>
 */
public interface VoxelVolume {
    IntBounds3 bounds();

    boolean isSolid(int x, int y, int z);

    /**
     * Mass of one solid voxel in kilograms.
     */
    default double blockMass(int x, int y, int z) {
        return 1000.0;
    }

    default PhysicsMaterial blockMaterial(int x, int y, int z) {
        return PhysicsMaterial.DEFAULT;
    }

    /**
     * Stable 64-bit content fingerprint used by the collider cache.
     *
     * <p>Implementations backed by extra state (block states, side tables)
     * should provide the state hash through {@link VoxelColliderHooks#contentHash}
     * so two structures with identical physics but different visuals are not
     * mixed up. This default covers the volume's own solid/mass/material data.</p>
     */
    default long contentHash() {
        final IntBounds3 bounds = bounds();
        long hash = 0x9E3779B97F4A7C15L;
        hash = mix(hash, bounds.minX());
        hash = mix(hash, bounds.minY());
        hash = mix(hash, bounds.minZ());
        hash = mix(hash, bounds.sizeX());
        hash = mix(hash, bounds.sizeY());
        hash = mix(hash, bounds.sizeZ());
        for (int y = bounds.minY(); y < bounds.maxY(); y++) {
            for (int z = bounds.minZ(); z < bounds.maxZ(); z++) {
                for (int x = bounds.minX(); x < bounds.maxX(); x++) {
                    final boolean solid = isSolid(x, y, z);
                    hash = mix(hash, solid ? 1L : 0L);
                    if (solid) {
                        hash = mix(hash, Double.doubleToLongBits(blockMass(x, y, z)));
                        hash = mix(hash, blockMaterial(x, y, z).hashCode());
                    }
                }
            }
        }
        return hash;
    }

    /**
     * Whether {@link #contentHash()} also covers visual block state.
     *
     * <p>Used by {@code PhysicsStructure#reindex} to skip a no-op rebuild only
     * when the hash can prove that no block state changed. Plain volumes return
     * {@code false}; stateful Minecraft volumes override this to {@code true}.</p>
     */
    default boolean contentHashIncludesVisualState() {
        return false;
    }

    private static long mix(long hash, long value) {
        return (hash ^ value) * 0x100000001B3L;
    }
}
