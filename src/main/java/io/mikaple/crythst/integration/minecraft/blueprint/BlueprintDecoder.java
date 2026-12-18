package io.mikaple.crythst.integration.minecraft.blueprint;

import io.mikaple.crythst.api.blueprint.Blueprint;
import io.mikaple.crythst.api.blueprint.BlueprintAssembler;
import io.mikaple.crythst.api.blueprint.BlueprintException;
import io.mikaple.crythst.api.blueprint.BlueprintFormat;
import io.mikaple.crythst.api.blueprint.BlueprintLimits;
import io.mikaple.crythst.api.blueprint.LegacyBlockMapper;
import io.mikaple.crythst.api.schematic.Schematic;
import io.mikaple.crythst.physics.voxel.IntBounds3;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

import java.io.IOException;
import java.util.Map;
import java.util.Objects;

/**
 * Content-based blueprint dispatcher.
 *
 * <p>This class owns only decoding. It never writes block changes to a level;
 * callers feed the resulting immutable {@link Blueprint} to the world runtime
 * (for example a {@code WorldEditBackend} that produces
 * {@code BlockChange} batches).</p>
 */
public final class BlueprintDecoder {
    private BlueprintDecoder() {
    }

    /** Decodes an in-memory file payload. */
    public static Blueprint decode(byte[] data, String fallbackName,
                                   HolderLookup<Block> blocks, BlueprintLimits limits,
                                   LegacyBlockMapper legacyMapper) throws IOException {
        Objects.requireNonNull(data, "data");
        Objects.requireNonNull(blocks, "blocks");
        Objects.requireNonNull(limits, "limits");
        Objects.requireNonNull(legacyMapper, "legacyMapper");
        if (data.length == 0) {
            throw new BlueprintException("Blueprint file is empty");
        }
        if (data.length >= 4 && readBigEndianInt(data) == AxiomBlueprintDecoder.MAGIC) {
            return AxiomBlueprintDecoder.decode(data, fallbackName, blocks, limits);
        }
        final CompoundTag root = BlueprintNbt.readRoot(data, limits.maxNbtBytes());
        return decodeRoot(root, fallbackName, blocks, limits, legacyMapper);
    }

    /** Detects the format of an in-memory payload without building a volume. */
    public static BlueprintFormat detect(byte[] data, BlueprintLimits limits) throws IOException {
        Objects.requireNonNull(data, "data");
        Objects.requireNonNull(limits, "limits");
        if (data.length >= 4 && readBigEndianInt(data) == AxiomBlueprintDecoder.MAGIC) {
            return BlueprintFormat.AXIOM_BLUEPRINT;
        }
        if (data.length == 0) {
            return BlueprintFormat.UNKNOWN;
        }
        final CompoundTag root = BlueprintNbt.readRoot(data, limits.maxNbtBytes());
        return detectRoot(unwrap(root));
    }

    /** Decodes an already parsed NBT root (raw/gzip detection is the caller's job). */
    public static Blueprint decodeRoot(CompoundTag root, String fallbackName,
                                       HolderLookup<Block> blocks, BlueprintLimits limits,
                                       LegacyBlockMapper legacyMapper) {
        Objects.requireNonNull(root, "root");
        Objects.requireNonNull(blocks, "blocks");
        Objects.requireNonNull(limits, "limits");
        final LegacyBlockMapper mapper = legacyMapper == null
                ? LegacyBlockMapper.classic() : legacyMapper;
        final CompoundTag tag = unwrap(root);
        final BlueprintFormat format = detectRoot(tag);
        return switch (format) {
            case SPONGE_V1, SPONGE_V2, SPONGE_V3 ->
                    SpongeBlueprintDecoder.decode(tag, format, fallbackName, blocks, limits);
            case MCEDIT_LEGACY ->
                    LegacyBlueprintDecoder.decode(tag, fallbackName, blocks, limits, mapper);
            case LITEMATICA ->
                    LitematicBlueprintDecoder.decode(tag, fallbackName, blocks, limits);
            case VANILLA_STRUCTURE ->
                    VanillaBlueprintDecoder.decode(tag, fallbackName, blocks, limits);
            case CRYTHST_VOLUME -> decodeCrythstVolume(tag, fallbackName, blocks, limits);
            case AXIOM_BLUEPRINT -> throw new BlueprintException(
                    "Axiom blueprint is a binary container; pass the whole file to BlueprintReader");
            case UNKNOWN -> throw new BlueprintException("Unrecognised blueprint NBT: no "
                    + "supported Sponge, legacy, Litematica, Axiom or vanilla structure tags");
        };
    }

    /** Detects a format from an already parsed/unwrapped NBT root. */
    public static BlueprintFormat detectRoot(CompoundTag tag) {
        if (tag == null) {
            return BlueprintFormat.UNKNOWN;
        }
        if (tag.contains("Regions")) {
            return BlueprintFormat.LITEMATICA;
        }
        if (tag.contains("size") || (tag.contains("palette") && tag.contains("blocks"))
                || tag.contains("palettes")) {
            return BlueprintFormat.VANILLA_STRUCTURE;
        }
        if (tag.contains("Bounds") && tag.contains("Solid")) {
            return BlueprintFormat.CRYTHST_VOLUME;
        }
        if (tag.contains("Version")) {
            final int version = BlueprintNbt.intValue(tag, "Version", -1);
            return switch (version) {
                case 1 -> BlueprintFormat.SPONGE_V1;
                case 2 -> BlueprintFormat.SPONGE_V2;
                case 3 -> BlueprintFormat.SPONGE_V3;
                default -> BlueprintFormat.UNKNOWN;
            };
        }
        if (tag.contains("Palette") && tag.contains("BlockData")) {
            return BlueprintFormat.SPONGE_V1;
        }
        if (tag.contains("Blocks") && tag.get("Blocks") instanceof net.minecraft.nbt.ByteArrayTag
                && (tag.contains("Data") || tag.contains("AddBlocks"))) {
            return BlueprintFormat.MCEDIT_LEGACY;
        }
        if (tag.contains("Blocks") && tag.get("Blocks") instanceof CompoundTag) {
            return BlueprintFormat.SPONGE_V3;
        }
        return BlueprintFormat.UNKNOWN;
    }

    /**
     * Unwraps the common {@code Schematic} compound used by WorldEdit-style
     * exports. Roots that already look like a known format are returned as is.
     */
    public static CompoundTag unwrap(CompoundTag root) {
        if (root == null) {
            return null;
        }
        if (root.contains("Regions") || root.contains("Version") || root.contains("Blocks")
                || root.contains("BlockData") || root.contains("size")
                || root.contains("palette") || root.contains("palettes")
                || root.contains("Bounds")) {
            return root;
        }
        final CompoundTag nested = root.getCompound("Schematic").orElse(null);
        if (nested != null && !nested.isEmpty()) {
            return nested;
        }
        return root;
    }

    private static Blueprint decodeCrythstVolume(CompoundTag tag, String fallbackName,
                                                  HolderLookup<Block> blocks,
                                                  BlueprintLimits limits) {
        // Optional compatibility path: reuse the existing Crythst volume codec.
        final Schematic schematic = Schematic.load(tag, blocks);
        final IntBounds3 bounds = schematic.bounds();
        final BlueprintAssembler out = new BlueprintAssembler();
        for (int y = bounds.minY(); y < bounds.maxY(); y++) {
            for (int z = bounds.minZ(); z < bounds.maxZ(); z++) {
                for (int x = bounds.minX(); x < bounds.maxX(); x++) {
                    final BlockState state = schematic.blockStateAt(x, y, z);
                    if (state != null) {
                        out.put(x, y, z, state);
                    }
                }
            }
        }
        for (Map.Entry<net.minecraft.core.BlockPos, CompoundTag> entry
                : schematic.blockEntities().entrySet()) {
            out.blockEntity(bounds.minX() + entry.getKey().getX(),
                    bounds.minY() + entry.getKey().getY(),
                    bounds.minZ() + entry.getKey().getZ(), entry.getValue());
        }
        return out.build(fallbackName, BlueprintFormat.CRYTHST_VOLUME,
                schematic.dataVersion(), limits);
    }

    private static int readBigEndianInt(byte[] data) {
        return ((data[0] & 0xFF) << 24)
                | ((data[1] & 0xFF) << 16)
                | ((data[2] & 0xFF) << 8)
                | (data[3] & 0xFF);
    }
}
