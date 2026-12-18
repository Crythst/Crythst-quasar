package io.mikaple.crythst.integration.minecraft.blueprint;

import io.mikaple.crythst.api.blueprint.Blueprint;
import io.mikaple.crythst.api.blueprint.BlueprintAssembler;
import io.mikaple.crythst.api.blueprint.BlueprintException;
import io.mikaple.crythst.api.blueprint.BlueprintFormat;
import io.mikaple.crythst.api.blueprint.BlueprintLimits;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Decoder for vanilla structure-block/template NBT ({@code size},
 * {@code palette}, {@code blocks}, optional per-block {@code nbt}).
 */
final class VanillaBlueprintDecoder {
    private VanillaBlueprintDecoder() {
    }

    static Blueprint decode(CompoundTag root, String fallbackName,
                            HolderLookup<Block> blocks, BlueprintLimits limits) {
        final int[] size = BlueprintNbt.triple(root, "size");
        if (size == null || size[0] <= 0 || size[1] <= 0 || size[2] <= 0) {
            throw new BlueprintException("Vanilla structure NBT is missing a positive size[3]");
        }
        limits.validateSize(size[0], size[1], size[2]);

        final ListTag paletteTag = selectPalette(root);
        if (paletteTag.isEmpty()) {
            throw new BlueprintException("Vanilla structure NBT has no palette entries");
        }
        final BlueprintAssembler out = new BlueprintAssembler();
        final BlockState[] palette = new BlockState[paletteTag.size()];
        for (int i = 0; i < paletteTag.size(); i++) {
            final CompoundTag entry = paletteTag.getCompoundOrEmpty(i);
            final BlockState state = BlueprintNbt.decodeBlockState(blocks, entry);
            if (state == null) {
                out.unknownState(entry.isEmpty() ? "palette entry " + i : entry.toString());
            }
            palette[i] = state;
        }

        final ListTag blockList = BlueprintNbt.list(root, "blocks");
        for (int i = 0; i < blockList.size(); i++) {
            final CompoundTag blockTag = blockList.getCompoundOrEmpty(i);
            final int[] pos = BlueprintNbt.triple(blockTag, "pos");
            if (pos == null) {
                throw new BlueprintException("Vanilla block entry " + i + " is missing pos[3]");
            }
            if (pos[0] < 0 || pos[0] >= size[0]
                    || pos[1] < 0 || pos[1] >= size[1]
                    || pos[2] < 0 || pos[2] >= size[2]) {
                throw new BlueprintException("Vanilla block entry " + i + " at "
                        + pos[0] + "," + pos[1] + "," + pos[2]
                        + " is outside the " + size[0] + "x" + size[1] + "x" + size[2]
                        + " volume");
            }
            final int stateIndex = BlueprintNbt.intValue(blockTag, "state", -1);
            if (stateIndex < 0 || stateIndex >= palette.length) {
                out.warn("Vanilla block entry " + i + " has palette index " + stateIndex
                        + ", palette size is " + palette.length);
                out.skippedBlock();
                continue;
            }
            final BlockState state = palette[stateIndex];
            if (state == null) {
                out.skippedBlock();
                continue;
            }
            if (!state.isAir()) {
                out.put(pos[0], pos[1], pos[2], state);
            }
            final CompoundTag nbt = blockTag.getCompound("nbt").orElse(null);
            if (nbt != null && !nbt.isEmpty()) {
                out.blockEntity(pos[0], pos[1], pos[2], nbt);
            }
            limits.validateBlockCount(out.blockCount());
        }

        return out.build(fallbackName, BlueprintFormat.VANILLA_STRUCTURE,
                BlueprintNbt.intValue(root, "DataVersion", 0), limits);
    }

    private static ListTag selectPalette(CompoundTag root) {
        final ListTag palettes = root.getList("palettes").orElse(null);
        if (palettes != null) {
            if (palettes.isEmpty()) {
                throw new BlueprintException("Vanilla structure NBT has an empty palettes list");
            }
            return palettes.getListOrEmpty(0);
        }
        return BlueprintNbt.list(root, "palette");
    }
}
