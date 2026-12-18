package io.mikaple.crythst.integration.minecraft.blueprint;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import io.mikaple.crythst.api.blueprint.BlueprintException;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.util.Optional;

/**
 * Shared low-level helpers for blueprint NBT codecs.
 *
 * <p>All reads are relative to the {@link CompoundTag} supplied by the
 * caller. The helpers intentionally accept byte/short/int/long numeric tags
 * because different exporters disagree about the exact width of fields such as
 * {@code Width} or {@code Version}.</p>
 */
final class BlueprintNbt {
    private BlueprintNbt() {
    }

    static boolean isGzip(byte[] data) {
        return data.length >= 2 && (data[0] & 0xFF) == 0x1F && (data[1] & 0xFF) == 0x8B;
    }

    static CompoundTag readRoot(byte[] data, long maxNbtBytes) throws IOException {
        if (data.length == 0) {
            throw new BlueprintException("Blueprint file is empty");
        }
        final NbtAccounter accounter = NbtAccounter.create(maxNbtBytes);
        if (isGzip(data)) {
            return NbtIo.readCompressed(new ByteArrayInputStream(data), accounter);
        }
        return NbtIo.read(new DataInputStream(new ByteArrayInputStream(data)), accounter);
    }

    static CompoundTag readRawCompound(byte[] data, long maxNbtBytes) throws IOException {
        return NbtIo.read(new DataInputStream(new ByteArrayInputStream(data)),
                NbtAccounter.create(maxNbtBytes));
    }

    static int intValue(CompoundTag tag, String key, int fallback) {
        final Tag value = tag.get(key);
        if (value == null) {
            return fallback;
        }
        return value.asNumber().map(Number::intValue).orElse(fallback);
    }

    static @Nullable byte[] byteArray(CompoundTag tag, String key) {
        return tag.getByteArray(key).orElse(null);
    }

    static @Nullable int[] intArray(CompoundTag tag, String key) {
        return tag.getIntArray(key).orElse(null);
    }

    static @Nullable long[] longArray(CompoundTag tag, String key) {
        return tag.getLongArray(key).orElse(null);
    }

    static ListTag list(CompoundTag tag, String key) {
        final ListTag list = tag.getList(key).orElse(null);
        return list == null ? new ListTag() : list;
    }

    static @Nullable CompoundTag compound(CompoundTag tag, String key) {
        return tag.getCompound(key).orElse(null);
    }

    /**
     * Reads a three-element position from an int array, an int list, or a
     * compound with {@code x}/{@code y}/{@code z} (case-insensitive).
     *
     * @return the position, or {@code null} when the tag is missing/malformed
     */
    static @Nullable int[] triple(CompoundTag tag, String key) {
        final Tag raw = tag.get(key);
        if (raw == null) {
            return null;
        }
        final Optional<int[]> array = raw.asIntArray();
        if (array.isPresent() && array.get().length >= 3) {
            return new int[]{array.get()[0], array.get()[1], array.get()[2]};
        }
        final Optional<ListTag> list = raw.asList();
        if (list.isPresent() && list.get().size() >= 3) {
            return new int[]{
                    list.get().getIntOr(0, 0),
                    list.get().getIntOr(1, 0),
                    list.get().getIntOr(2, 0)
            };
        }
        final Optional<CompoundTag> position = raw.asCompound();
        if (position.isPresent()) {
            final CompoundTag compound = position.get();
            return new int[]{
                    intValue(compound, "x", intValue(compound, "X", 0)),
                    intValue(compound, "y", intValue(compound, "Y", 0)),
                    intValue(compound, "z", intValue(compound, "Z", 0))
            };
        }
        return null;
    }

    /**
     * Decodes a block-state palette entry.
     *
     * <p>Supports both {@code Name}/{@code Properties} (vanilla, Litematica,
     * Axiom) and lowercase {@code id}/{@code properties}. Returns {@code null}
     * for unknown or malformed entries so decoders can skip and report them
     * instead of crashing.</p>
     */
    static @Nullable BlockState decodeBlockState(HolderLookup<Block> blocks, CompoundTag tag) {
        if (tag == null || tag.isEmpty()) {
            return null;
        }
        // Some Axiom/Litematica variants store the whole state as a string in
        // an empty-named string tag.
        final String wrapped = tag.getStringOr("", "");
        if (!wrapped.isEmpty()) {
            return decodeBlockStateString(blocks, wrapped);
        }

        final String name = firstNonEmpty(tag.getStringOr("Name", ""),
                tag.getStringOr("name", ""),
                tag.getStringOr("id", ""),
                tag.getStringOr("Id", ""));
        if (name.isEmpty()) {
            return null;
        }
        final CompoundTag properties = firstCompound(tag, "properties", "Properties");
        return decodeBlockStateString(blocks, stateString(name, properties));
    }

    /** Decodes a {@code namespace:path[prop=value,...]} string. */
    static @Nullable BlockState decodeBlockStateString(HolderLookup<Block> blocks, String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return BlockStateParser.parseForBlock(blocks, value.trim(), false).blockState();
        } catch (CommandSyntaxException | RuntimeException ignored) {
            return null;
        }
    }

    static String stateString(String name, @Nullable CompoundTag properties) {
        if (properties == null || properties.isEmpty()) {
            return name;
        }
        final StringBuilder builder = new StringBuilder(name).append('[');
        boolean first = true;
        for (String key : properties.keySet()) {
            if (!first) {
                builder.append(',');
            }
            first = false;
            builder.append(key).append('=').append(properties.getStringOr(key, ""));
        }
        return builder.append(']').toString();
    }

    private static String firstNonEmpty(String... values) {
        for (String value : values) {
            if (value != null && !value.isEmpty()) {
                return value;
            }
        }
        return "";
    }

    private static @Nullable CompoundTag firstCompound(CompoundTag tag, String... keys) {
        for (String key : keys) {
            final CompoundTag compound = tag.getCompound(key).orElse(null);
            if (compound != null && !compound.isEmpty()) {
                return compound;
            }
        }
        return null;
    }

    /** Minimum number of bits required to represent {@code value} distinct entries. */
    static int ceilLog2(int value) {
        if (value <= 1) {
            return 0;
        }
        return 32 - Integer.numberOfLeadingZeros(value - 1);
    }

    /**
     * Reads a value from a contiguous (non-padded) packed bit array, as used by
     * Litematica. Bits may straddle two longs.
     */
    static int readContiguous(long[] data, long index, int bits) {
        if (bits <= 0) {
            return 0;
        }
        final long bitIndex = index * bits;
        final int cell = (int) (bitIndex >>> 6);
        if (cell < 0 || cell >= data.length) {
            return 0;
        }
        final int offset = (int) (bitIndex & 63L);
        long value = data[cell] >>> offset;
        final int remaining = bits - (64 - offset);
        if (remaining > 0 && cell + 1 < data.length) {
            value |= (data[cell + 1] & ((1L << remaining) - 1L)) << (bits - remaining);
        }
        return (int) (value & ((1L << bits) - 1L));
    }

    /**
     * Reads a value from a vanilla padded packed bit array, as used by
     * Axiom blueprint sections. Every long is self-contained.
     */
    static int[] unpackVanilla(long[] data, int bits, int count) {
        final int[] values = new int[count];
        if (bits <= 0) {
            return values;
        }
        final int valuesPerLong = 64 / bits;
        final long mask = (1L << bits) - 1L;
        for (int i = 0; i < count; i++) {
            final int cell = i / valuesPerLong;
            final int offset = (i % valuesPerLong) * bits;
            final long current = cell < data.length ? data[cell] : 0L;
            values[i] = (int) ((current >>> offset) & mask);
        }
        return values;
    }

    static long requiredContiguousLongs(long count, int bits) {
        if (bits <= 0 || count <= 0L) {
            return 0L;
        }
        return (count * bits + 63L) >>> 6;
    }

    /** Bounded VarInt reader over a byte array. */
    static final class VarIntReader {
        private final byte[] data;
        private int offset;

        VarIntReader(byte[] data) {
            this.data = data;
        }

        int read() {
            int value = 0;
            int position = 0;
            while (true) {
                if (offset >= data.length) {
                    throw new BlueprintException("Unexpected end of Sponge BlockData");
                }
                final int current = data[offset++] & 0xFF;
                value |= (current & 0x7F) << position;
                if ((current & 0x80) == 0) {
                    return value;
                }
                position += 7;
                if (position >= 32) {
                    throw new BlueprintException("Sponge BlockData VarInt is too large");
                }
            }
        }

        int offset() {
            return offset;
        }
    }
}
