package io.mikaple.crythst.integration.fabric.network;

import io.mikaple.crythst.integration.minecraft.BlockVoxelVolume;
import io.mikaple.crythst.integration.minecraft.interaction.StructureBlockStates;
import io.mikaple.crythst.integration.minecraft.StatefulVoxelVolume;
import io.mikaple.crythst.network.structure.StructureSnapshot;
import io.mikaple.crythst.network.structure.StructureSyncLimits;
import io.mikaple.crythst.network.structure.StructureTooLargeException;
import io.mikaple.crythst.physics.structure.PhysicsStructure;
import io.mikaple.crythst.physics.voxel.IntBounds3;
import io.mikaple.crythst.physics.voxel.MutableVoxelVolume;
import io.mikaple.crythst.physics.voxel.VoxelVolume;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Converts a server-side {@link PhysicsStructure} into a wire snapshot.
 *
 * <p>{@link BlockVoxelVolume} preserves the real block states. Other volumes
 * (for example {@code MutableVoxelVolume} built by gameplay code) only expose
 * solidity, so their solid cells are sent as stone. Block entity data is not
 * included in protocol version 1.</p>
 */
public final class StructureSnapshotFactory {
    private StructureSnapshotFactory() {
    }

    public static StructureSnapshot capture(PhysicsStructure structure) {
        final VoxelVolume volume = structure.volume();
        final IntBounds3 bounds = volume.bounds();
        final long volumeCells = bounds.volume();
        if (volumeCells > StructureSyncLimits.MAX_CELLS) {
            throw new StructureTooLargeException("Structure body #" + structure.body().id()
                    + " has " + volumeCells + " voxels, limit is " + StructureSyncLimits.MAX_CELLS);
        }

        final int[] cells = new int[(int) volumeCells];
        final List<Integer> palette = new ArrayList<>();
        final Map<Integer, Integer> paletteIndex = new HashMap<>();

        final int sizeX = bounds.sizeX();
        final int sizeY = bounds.sizeY();
        final int sizeZ = bounds.sizeZ();
        for (int y = bounds.minY(); y < bounds.maxY(); y++) {
            for (int z = bounds.minZ(); z < bounds.maxZ(); z++) {
                for (int x = bounds.minX(); x < bounds.maxX(); x++) {
                    final boolean solid = volume.isSolid(x, y, z);
                    BlockState state = volume instanceof StatefulVoxelVolume stateful
                            ? stateful.blockState(x, y, z)
                            : null;
                    if (state == null || state.isAir()) {
                        state = StructureBlockStates.get(structure, x, y, z);
                    }
                    if (state == null || state.isAir()) {
                        if (!solid) {
                            // Non-solid cells (signs, torches, redstone, ...)
                            // need their states on the client too, otherwise
                            // network raycasts skip them and the block-entity
                            // renderer has no state to bind to.
                            continue;
                        }
                        // Plain solid volumes without authored states keep the
                        // legacy stone fallback.
                        state = Blocks.STONE.defaultBlockState();
                    }
                    final int stateId = Block.getId(state);
                    Integer index = paletteIndex.get(stateId);
                    if (index == null) {
                        if (palette.size() >= StructureSyncLimits.MAX_PALETTE) {
                            throw new StructureTooLargeException("Structure body #" + structure.body().id()
                                    + " uses more than " + StructureSyncLimits.MAX_PALETTE
                                    + " distinct block states");
                        }
                        index = palette.size() + 1;
                        palette.add(stateId);
                        paletteIndex.put(stateId, index);
                    }
                    final int localX = x - bounds.minX();
                    final int localY = y - bounds.minY();
                    final int localZ = z - bounds.minZ();
                    final int cellIndex = (localY * sizeZ + localZ) * sizeX + localX;
                    cells[cellIndex] = index;
                }
            }
        }

        final int[] paletteArray = new int[palette.size()];
        for (int i = 0; i < palette.size(); i++) {
            paletteArray[i] = palette.get(i);
        }

        final Vector3d centerOfMass = structure.collider().centerOfMass();
        return new StructureSnapshot(
                structure.body().id(),
                structure.pose(),
                bounds,
                paletteArray,
                cells,
                structure.blockScale(),
                structure.massScale(),
                structure.collider().mass(),
                centerOfMass,
                structure.cut()
        );
    }
}
