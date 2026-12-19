package io.mikaple.crythst.api.schematic;

import io.mikaple.crythst.integration.minecraft.LevelPhysics;
import io.mikaple.crythst.integration.minecraft.storage.StructureBlockEntityData;
import io.mikaple.crythst.math.Transform3d;
import io.mikaple.crythst.physics.structure.PhysicsStructure;

import java.util.Map;
import java.util.Objects;

/**
 * Physics-world integration for decoded {@link Schematic}s.
 *
 * <p>Loading, parsing and serializing schematics belong to the core Crythst
 * library. Creating a live {@link PhysicsStructure} needs the physics world
 * and structure implementation, so that bridge lives in this library.</p>
 */
public final class SchematicStructures {
    private SchematicStructures() {
    }

    /** Instantiates a schematic with {@link SchematicOptions#DEFAULTS}. */
    public static PhysicsStructure instantiate(Schematic schematic, LevelPhysics physics) {
        return instantiate(schematic, physics, SchematicOptions.DEFAULTS);
    }

    /** Instantiates a schematic at the given pose with default options. */
    public static PhysicsStructure instantiate(Schematic schematic, LevelPhysics physics,
                                               Transform3d pose) {
        return instantiate(schematic, physics, SchematicOptions.DEFAULTS.withPose(pose));
    }

    /** Instantiates a schematic as a live physics structure. */
    public static PhysicsStructure instantiate(Schematic schematic, LevelPhysics physics,
                                               SchematicOptions options) {
        Objects.requireNonNull(schematic, "schematic");
        Objects.requireNonNull(physics, "physics");
        Objects.requireNonNull(options, "options");
        final PhysicsStructure structure =
                physics.createStructure(schematic.toStructureDef(options));
        final Map<net.minecraft.core.BlockPos, net.minecraft.nbt.CompoundTag> blockEntities =
                schematic.blockEntities();
        if (options.attachBlockEntities() && !blockEntities.isEmpty()) {
            StructureBlockEntityData.put(structure, blockEntities);
            physics.applyBlockEntities(structure, blockEntities);
        }
        return structure;
    }
}
