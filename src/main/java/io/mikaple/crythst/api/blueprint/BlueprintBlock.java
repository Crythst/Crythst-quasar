package io.mikaple.crythst.api.blueprint;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.state.BlockState;

/**
 * One decoded non-air block of a {@link Blueprint}.
 *
 * <p>Coordinates are absolute blueprint coordinates, i.e. they already include
 * the blueprint's minimum offset. {@link #blockEntity()} returns a defensive
 * copy of the block-entity NBT, or {@code null} when the cell has none.</p>
 *
 * <p>This record is intentionally independent of any world/runtime type. A
 * world backend can translate the entries into its own {@code BlockChange}
 * batches without the blueprint module writing to a level.</p>
 */
public record BlueprintBlock(int x, int y, int z, BlockState state, CompoundTag blockEntity) {
    public BlueprintBlock {
        if (state == null || state.isAir()) {
            throw new IllegalArgumentException("A blueprint block must have a non-air state");
        }
        blockEntity = blockEntity == null ? null : blockEntity.copy();
    }

    @Override
    public CompoundTag blockEntity() {
        return blockEntity == null ? null : blockEntity.copy();
    }
}
