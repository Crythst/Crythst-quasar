package io.mikaple.crythst.integration.minecraft.blueprint;

import net.minecraft.SharedConstants;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.ByteArrayTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.ShortTag;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.state.BlockState;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;

/**
 * Synthetic NBT builders shared by the blueprint tests. No fixture files are
 * required, so the tests do not depend on the developer's local schematics.
 */
public final class BlueprintTestSupport {
    private static RegistryAccess registries;

    private BlueprintTestSupport() {
    }

    public static synchronized void bootstrap() {
        if (registries != null) {
            return;
        }
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        registries = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
    }

    public static RegistryAccess registries() {
        bootstrap();
        return registries;
    }

    public static ListTag intList(int... values) {
        final ListTag list = new ListTag();
        for (int value : values) {
            list.add(IntTag.valueOf(value));
        }
        return list;
    }

    public static CompoundTag xyz(int x, int y, int z) {
        final CompoundTag tag = new CompoundTag();
        tag.putInt("x", x);
        tag.putInt("y", y);
        tag.putInt("z", z);
        return tag;
    }

    public static CompoundTag blockStateTag(BlockState state) {
        return NbtUtils.writeBlockState(state);
    }

    public static CompoundTag metadata(String name) {
        final CompoundTag metadata = new CompoundTag();
        metadata.putString("Name", name);
        return metadata;
    }

    public static void putShort(CompoundTag tag, String key, int value) {
        tag.putShort(key, (short) value);
    }

    public static byte[] raw(CompoundTag tag) {
        try {
            final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (DataOutputStream output = new DataOutputStream(bytes)) {
                NbtIo.write(tag, output);
            }
            return bytes.toByteArray();
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    public static byte[] gzip(CompoundTag tag) {
        try {
            final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            NbtIo.writeCompressed(tag, bytes);
            return bytes.toByteArray();
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    public static byte[] varInts(int... values) {
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        for (int value : values) {
            int remaining = value;
            while ((remaining & 0xFFFFFF80) != 0) {
                bytes.write((remaining & 0x7F) | 0x80);
                remaining >>>= 7;
            }
            bytes.write(remaining);
        }
        return bytes.toByteArray();
    }

    /** Contiguous packed bits, as used by Litematica. */
    public static long[] packContiguous(int[] values, int bits) {
        if (bits <= 0) {
            return new long[0];
        }
        final long totalBits = (long) values.length * bits;
        final long[] data = new long[(int) ((totalBits + 63L) >>> 6)];
        final long mask = (1L << bits) - 1L;
        for (int i = 0; i < values.length; i++) {
            final long bitIndex = (long) i * bits;
            final int cell = (int) (bitIndex >>> 6);
            final int offset = (int) (bitIndex & 63L);
            data[cell] |= ((long) values[i] & mask) << offset;
            final int overflow = offset + bits - 64;
            if (overflow > 0) {
                data[cell + 1] |= ((long) values[i] & mask) >>> (bits - overflow);
            }
        }
        return data;
    }

    /** Vanilla padded packed bits, as used by Axiom blueprint sections. */
    public static long[] packVanilla(int[] values, int bits) {
        if (bits <= 0) {
            return new long[0];
        }
        final int valuesPerLong = 64 / bits;
        final long[] data = new long[(values.length + valuesPerLong - 1) / valuesPerLong];
        final long mask = (1L << bits) - 1L;
        for (int i = 0; i < values.length; i++) {
            data[i / valuesPerLong] |= ((long) values[i] & mask)
                    << ((i % valuesPerLong) * bits);
        }
        return data;
    }

    /** Builds an Axiom blueprint container with a gzip block-data payload. */
    public static byte[] axiom(CompoundTag header, CompoundTag blockData) {
        return axiom(header, blockData, true);
    }

    public static byte[] axiom(CompoundTag header, CompoundTag blockData, boolean gzipBlockData) {
        final byte[] headerBytes = raw(header);
        final byte[] blockBytes = gzipBlockData ? gzip(blockData) : raw(blockData);
        try {
            final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (DataOutputStream output = new DataOutputStream(bytes)) {
                output.writeInt(AxiomBlueprintDecoder.MAGIC);
                output.writeInt(headerBytes.length);
                output.write(headerBytes);
                output.writeInt(0); // thumbnail
                output.writeInt(blockBytes.length);
                output.write(blockBytes);
            }
            return bytes.toByteArray();
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    /** Convenience for building a Sponge/legacy block array. */
    public static ByteArrayTag bytes(byte... values) {
        return new ByteArrayTag(values);
    }

    public static ShortTag shortTag(int value) {
        return ShortTag.valueOf((short) value);
    }
}
