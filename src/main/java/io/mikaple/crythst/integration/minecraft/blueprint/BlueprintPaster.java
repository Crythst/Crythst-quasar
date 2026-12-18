package io.mikaple.crythst.integration.minecraft.blueprint;

import io.mikaple.crythst.api.blueprint.Blueprint;
import io.mikaple.crythst.api.world.BlockChange;
import io.mikaple.crythst.api.world.WorldEditOptions;
import io.mikaple.crythst.api.world.WorldEditResult;
import io.mikaple.crythst.integration.minecraft.world.WorldEditor;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Translates an immutable {@link Blueprint} into world-runtime block changes.
 *
 * <p>This class deliberately performs no writes itself. It builds the same
 * {@link BlockChange} batch that other world operations use and delegates to
 * {@link WorldEditor}, so the optional native backend (for example
 * Crythst-boost) remains the only code path that actually writes blocks.</p>
 */
public final class BlueprintPaster {
    private BlueprintPaster() {
    }

    /**
     * Pastes {@code blueprint} with its minimum corner at {@code targetMin}.
     *
     * <p>When {@link WorldEditOptions#replaceAir()} is false, only non-air
     * blueprint cells are written. When true, empty cells are emitted as air so
     * the target volume can be cleared exactly. Block-entity NBT is copied from
     * the blueprint when the option enables it.</p>
     */
    public static WorldEditResult paste(Blueprint blueprint, ServerLevel level,
                                        BlockPos targetMin, WorldEditOptions options) {
        Objects.requireNonNull(blueprint, "blueprint");
        Objects.requireNonNull(level, "level");
        Objects.requireNonNull(targetMin, "targetMin");
        Objects.requireNonNull(options, "options");
        if (blueprint.isEmpty()) {
            return WorldEditResult.EMPTY;
        }

        final int dx = targetMin.getX() - blueprint.minX();
        final int dy = targetMin.getY() - blueprint.minY();
        final int dz = targetMin.getZ() - blueprint.minZ();
        final int max = Math.min(blueprint.cellCount() > Integer.MAX_VALUE
                        ? Integer.MAX_VALUE : (int) blueprint.cellCount(),
                options.maxBlocks());
        final List<BlockChange> changes = new ArrayList<>(max);

        outer:
        for (int y = blueprint.minY(); y <= blueprint.maxY(); y++) {
            for (int z = blueprint.minZ(); z <= blueprint.maxZ(); z++) {
                for (int x = blueprint.minX(); x <= blueprint.maxX(); x++) {
                    if (changes.size() >= max) {
                        break outer;
                    }
                    BlockState state = blueprint.stateAt(x, y, z);
                    final CompoundTag data = state == null ? null : blueprint.blockEntityAt(x, y, z);
                    if (state == null) {
                        if (!options.replaceAir()) {
                            continue;
                        }
                        state = Blocks.AIR.defaultBlockState();
                    }
                    changes.add(new BlockChange(
                            new BlockPos(x + dx, y + dy, z + dz),
                            state, data, null));
                }
            }
        }
        return new WorldEditor(level, options).apply(changes);
    }
}
