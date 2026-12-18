package io.mikaple.crythst.integration.fabric.network;

import io.mikaple.crythst.config.CrythstConfig;
import io.mikaple.crythst.integration.minecraft.MinecraftPhysics;
import io.mikaple.crythst.integration.minecraft.StatefulVoxelVolume;
import io.mikaple.crythst.math.Transform3d;
import io.mikaple.crythst.network.structure.StructureSnapshot;
import io.mikaple.crythst.physics.bullet.BulletPhysicsEngine;
import io.mikaple.crythst.physics.material.PhysicsMaterial;
import io.mikaple.crythst.physics.structure.PhysicsStructure;
import io.mikaple.crythst.physics.structure.StructureDef;
import io.mikaple.crythst.physics.voxel.IntBounds3;
import io.mikaple.crythst.physics.world.PhysicsWorld;
import io.mikaple.crythst.physics.world.WorldSettings;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class StructureSnapshotFactoryTest {
    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        MinecraftPhysics.init(new CrythstConfig());
    }

    @Test
    void nonSolidBlockEntityStatesAreIncludedInTheNetworkSnapshot() {
        final IntBounds3 bounds = new IntBounds3(4, 2, -3, 6, 3, -2);
        final BlockState stone = Blocks.STONE.defaultBlockState();
        final BlockState sign = Blocks.OAK_SIGN.defaultBlockState();
        final StatefulVoxelVolume volume = new StatefulVoxelVolume() {
            @Override
            public IntBounds3 bounds() {
                return bounds;
            }

            @Override
            public boolean isSolid(int x, int y, int z) {
                return x == bounds.minX();
            }

            @Override
            public double blockMass(int x, int y, int z) {
                return 1000.0;
            }

            @Override
            public PhysicsMaterial blockMaterial(int x, int y, int z) {
                return PhysicsMaterial.STONE;
            }

            @Override
            public BlockState blockState(int x, int y, int z) {
                return x == bounds.minX() ? stone : sign;
            }
        };

        try (PhysicsWorld world = BulletPhysicsEngine.create().createWorld(WorldSettings.defaults())) {
            final PhysicsStructure structure = new PhysicsStructure(world,
                    StructureDef.builder(volume)
                            .pose(Transform3d.identity())
                            .build());
            try {
                final StructureSnapshot snapshot = StructureSnapshotFactory.capture(structure);

                assertEquals(bounds, snapshot.bounds());
                assertEquals(Block.getId(stone), snapshot.palette()[snapshot.cellAt(4, 2, -3) - 1]);
                // The sign has no collision shape but still has to reach the
                // client so it can be rendered and raycast.
                assertNotEquals(0, snapshot.cellAt(5, 2, -3));
                assertEquals(Block.getId(sign),
                        snapshot.palette()[snapshot.cellAt(5, 2, -3) - 1]);
            } finally {
                structure.close();
            }
        }
    }
}
