package io.mikaple.crythst.physics.voxel;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

class VoxelColliderCacheTest {

    private static final IntBounds3 BOUNDS = new IntBounds3(64, 0, 0, 66, 1, 1);

    @Test
    void identicalContentsShareColliderDataAndCompoundShape() {
        final MutableVoxelVolume first = filled(BOUNDS, 64, 0, 0);
        final MutableVoxelVolume second = filled(BOUNDS, 64, 0, 0);

        final VoxelColliderData a = VoxelColliderBuilder.buildCached(
                first, VoxelColliderOptions.DEFAULT, VoxelColliderHooks.NONE);
        final VoxelColliderData b = VoxelColliderBuilder.buildCached(
                second, VoxelColliderOptions.DEFAULT, VoxelColliderHooks.NONE);

        assertSame(a, b);
        assertSame(a.toCompoundShape(), a.toCompoundShape());
        assertSame(a.toCompoundShape(), b.toCompoundShape());
    }

    @Test
    void changedContentDoesNotReuseThePreviousCollider() {
        final MutableVoxelVolume first = filled(BOUNDS, 64, 0, 0);
        final MutableVoxelVolume second = filled(BOUNDS, 64, 0, 0);
        second.setSolid(64, 0, 0, false);

        final VoxelColliderData a = VoxelColliderBuilder.buildCached(
                first, VoxelColliderOptions.DEFAULT, VoxelColliderHooks.NONE);
        final VoxelColliderData b = VoxelColliderBuilder.buildCached(
                second, VoxelColliderOptions.DEFAULT, VoxelColliderHooks.NONE);

        assertNotSame(a, b);
    }

    @Test
    void hooksWithoutContentHashFallBackToFreshBuilds() {
        final MutableVoxelVolume first = filled(BOUNDS, 64, 0, 0);
        final MutableVoxelVolume second = filled(BOUNDS, 64, 0, 0);
        final VoxelColliderHooks hooks = new VoxelColliderHooks() {
        };

        assertNotSame(
                VoxelColliderBuilder.buildCached(first, VoxelColliderOptions.DEFAULT, hooks),
                VoxelColliderBuilder.buildCached(second, VoxelColliderOptions.DEFAULT, hooks));
    }

    private static MutableVoxelVolume filled(IntBounds3 bounds, int x, int y, int z) {
        final MutableVoxelVolume volume = new MutableVoxelVolume(bounds);
        volume.setSolid(x, y, z, true);
        return volume;
    }
}
