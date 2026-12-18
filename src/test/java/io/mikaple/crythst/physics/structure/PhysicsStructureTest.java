package io.mikaple.crythst.physics.structure;

import io.mikaple.crythst.integration.minecraft.StatefulVoxelVolume;
import io.mikaple.crythst.math.Transform3d;
import io.mikaple.crythst.physics.bullet.BulletPhysicsEngine;
import io.mikaple.crythst.physics.material.PhysicsMaterial;
import io.mikaple.crythst.physics.voxel.IntBounds3;
import io.mikaple.crythst.physics.voxel.MutableVoxelVolume;
import io.mikaple.crythst.physics.voxel.VoxelVolumes;
import io.mikaple.crythst.physics.world.PhysicsWorld;
import io.mikaple.crythst.physics.world.WorldSettings;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PhysicsStructureTest {
    @BeforeAll
    static void bootstrapMinecraftRegistries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void tiltedStructureFallsAndKeepsItsRenderPose() {
        try (PhysicsWorld world = BulletPhysicsEngine.create().createWorld(WorldSettings.defaults())) {
            final IntBounds3 groundBounds = new IntBounds3(0, 0, 0, 9, 1, 9);
            final MutableVoxelVolume ground = VoxelVolumes.filled(groundBounds, 1000.0, PhysicsMaterial.STONE);
            final PhysicsStructure floor = world == null ? null : new PhysicsStructure(world,
                    StructureDef.builder(ground)
                            .type(io.mikaple.crythst.physics.body.BodyType.STATIC)
                            .pose(Transform3d.of(new Vector3d(0, 0, 0)))
                            .build());
            assertNotNull(floor);

            final IntBounds3 bounds = new IntBounds3(0, 0, 0, 3, 1, 3);
            final MutableVoxelVolume volume = VoxelVolumes.filled(bounds, 1000.0, PhysicsMaterial.STONE);
            final Quaterniond rotation = new Quaterniond().rotateY(Math.toRadians(25.0));
            final Vector3d center = new Vector3d(4.5, 6.0, 4.5);
            final Vector3d translation = new Vector3d(center)
                    .sub(new Vector3d(1.5, 0.5, 1.5).rotate(rotation));
            final PhysicsStructure structure = new PhysicsStructure(world,
                    StructureDef.builder(volume)
                            .pose(Transform3d.of(translation, rotation))
                            .build());

            for (int i = 0; i < 240; i++) {
                world.step(1.0 / 60.0);
                structure.syncRenderPose();
            }

            final Transform3d pose = structure.pose();
            assertTrue(pose.position().y < 4.0, "structure should fall, y=" + pose.position().y);
            assertTrue(pose.position().y > 0.2, "structure should not sink through floor, y=" + pose.position().y);
            final StructureRenderState render = structure.renderState(0.5);
            assertNotNull(render.bounds());
            assertTrue(render.collider().boxes().size() > 0);
            assertEquals(structure.body().id(), render.bodyId());

            floor.close();
            structure.close();
        }
    }

    @Test
    void teleportSnapsTheTimestampedRenderTimeline() {
        try (PhysicsWorld world = BulletPhysicsEngine.create().createWorld(WorldSettings.defaults())) {
            final MutableVoxelVolume volume = VoxelVolumes.filled(
                    new IntBounds3(0, 0, 0, 2, 2, 2), 1000.0, PhysicsMaterial.STONE);
            final PhysicsStructure structure = new PhysicsStructure(world,
                    StructureDef.builder(volume)
                            .pose(Transform3d.of(new Vector3d(0.0, 4.0, 0.0)))
                            .build());

            structure.syncRenderPose();
            structure.teleport(Transform3d.of(new Vector3d(40.0, 4.0, 0.0)));

            final Transform3d sampled = structure.renderStateAt(System.nanoTime()).pose();
            assertEquals(40.0, sampled.position().x, 1.0e-6,
                    "a teleport must not interpolate from the old pose");
            assertTrue(structure.renderTimelineSnapCount() >= 1L,
                    "teleport should be recorded as a timeline snap");

            structure.close();
        }
    }

    @Test
    void restingStructureHasNoVisibleTickToTickPoseOscillation() {
        try (PhysicsWorld world = BulletPhysicsEngine.create().createWorld(WorldSettings.defaults())) {
            final MutableVoxelVolume ground = VoxelVolumes.filled(
                    new IntBounds3(0, 0, 0, 9, 1, 9), 1000.0, PhysicsMaterial.STONE);
            final PhysicsStructure floor = new PhysicsStructure(world,
                    StructureDef.builder(ground)
                            .type(io.mikaple.crythst.physics.body.BodyType.STATIC)
                            .pose(Transform3d.of(new Vector3d(0, 0, 0)))
                            .build());

            final MutableVoxelVolume volume = VoxelVolumes.filled(
                    new IntBounds3(0, 0, 0, 3, 3, 3), 1000.0, PhysicsMaterial.STONE);
            final PhysicsStructure structure = new PhysicsStructure(world,
                    StructureDef.builder(volume)
                            .pose(Transform3d.of(new Vector3d(3.5, 8.5, 3.5)))
                            .damping(0.02, 0.05)
                            .build());

            // Simulate at the integration's stable rate: 3 substeps per tick.
            for (int tick = 0; tick < 500; tick++) {
                for (int step = 0; step < 3; step++) {
                    world.step(1.0 / 60.0);
                }
                structure.syncRenderPose();
            }

            // Once Bullet has put the body to sleep, consecutive render poses
            // must be identical; any remaining micro-oscillation here would be
            // visible as trembling regardless of alpha interpolation.
            double maxDelta = 0.0;
            for (int tick = 0; tick < 120; tick++) {
                for (int step = 0; step < 3; step++) {
                    world.step(1.0 / 60.0);
                }
                structure.syncRenderPose();
                maxDelta = Math.max(maxDelta, structure.renderPoseTranslationDelta());
            }
            assertTrue(maxDelta < 0.01,
                    "resting structure moved " + maxDelta + " m between ticks");

            floor.close();
            structure.close();
        }
    }

    @Test
    void reindexingUnchangedStatefulVolumeIsANoOp() {
        try (PhysicsWorld world = BulletPhysicsEngine.create().createWorld(WorldSettings.defaults())) {
            final IntBounds3 bounds = new IntBounds3(0, 0, 0, 2, 1, 1);
            final BlockState stone = Blocks.STONE.defaultBlockState();
            final StatefulVoxelVolume volume = new StatefulVoxelVolume() {
                @Override
                public IntBounds3 bounds() {
                    return bounds;
                }

                @Override
                public boolean isSolid(int x, int y, int z) {
                    return bounds.contains(x, y, z);
                }

                @Override
                public BlockState blockState(int x, int y, int z) {
                    return bounds.contains(x, y, z) ? stone : Blocks.AIR.defaultBlockState();
                }
            };
            final PhysicsStructure structure = new PhysicsStructure(world,
                    StructureDef.builder(volume)
                            .pose(Transform3d.of(new Vector3d(0.0, 4.0, 0.0)))
                            .build());

            final long revision = structure.contentRevision();
            structure.reindex(volume);
            assertEquals(revision, structure.contentRevision(),
                    "an unchanged stateful volume must not invalidate the body");

            structure.close();
        }
    }
}
