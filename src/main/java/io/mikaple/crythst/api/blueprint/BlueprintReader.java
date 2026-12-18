package io.mikaple.crythst.api.blueprint;

import io.mikaple.crythst.integration.minecraft.blueprint.BlueprintDecoder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.block.Block;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;

/**
 * Reads common Minecraft blueprint/schematic formats into an immutable
 * {@link Blueprint}.
 *
 * <p>Supported formats are detected from the content, not the file extension:</p>
 * <ul>
 *   <li>Sponge Schematic v1/v2/v3 ({@code .schem}/{@code .schematic})</li>
 *   <li>legacy MCEdit {@code .schematic} numeric-ID schematics</li>
 *   <li>Litematica {@code .litematic}</li>
 *   <li>Axiom Blueprint {@code .bp} (detected by magic)</li>
 *   <li>vanilla structure-block/template NBT</li>
 *   <li>Crythst volume NBT (optional compatibility path)</li>
 * </ul>
 *
 * <p>Both gzip-compressed and raw NBT roots are accepted. Reading never writes
 * blocks to a level; feed the returned blueprint to the world runtime and let
 * its backend turn {@link Blueprint#blockChanges()} into block changes.</p>
 *
 * <p><strong>Threading:</strong> reading only needs the block registry and is
 * side-effect free. The returned blueprint is immutable and may be shared.</p>
 */
public final class BlueprintReader {
    private BlueprintReader() {
    }

    // ------------------------------------------------------------------
    // Path-based entry points
    // ------------------------------------------------------------------

    /** Reads a file with {@link BlueprintLimits#DEFAULT} and the classic legacy mapper. */
    public static Blueprint read(Path file, RegistryAccess registries) throws IOException {
        return read(file, registries, BlueprintLimits.DEFAULT, LegacyBlockMapper.classic());
    }

    /** Reads a file with explicit limits. */
    public static Blueprint read(Path file, RegistryAccess registries,
                                 BlueprintLimits limits) throws IOException {
        return read(file, registries, limits, LegacyBlockMapper.classic());
    }

    /**
     * Reads a file with explicit limits and a custom legacy-ID mapper.
     */
    public static Blueprint read(Path file, RegistryAccess registries,
                                 BlueprintLimits limits,
                                 LegacyBlockMapper legacyMapper) throws IOException {
        Objects.requireNonNull(file, "file");
        Objects.requireNonNull(registries, "registries");
        Objects.requireNonNull(limits, "limits");
        Objects.requireNonNull(legacyMapper, "legacyMapper");
        try (InputStream input = Files.newInputStream(file)) {
            final byte[] data = readBounded(input, limits.maxNbtBytes());
            return BlueprintDecoder.decode(data, file.getFileName().toString(),
                    blockLookup(registries), limits, legacyMapper);
        }
    }

    /** Reads a file using an explicit block lookup (useful in tests/plugins). */
    public static Blueprint read(Path file, HolderLookup<Block> blocks) throws IOException {
        Objects.requireNonNull(file, "file");
        try (InputStream input = Files.newInputStream(file)) {
            final byte[] data = readBounded(input, BlueprintLimits.DEFAULT.maxNbtBytes());
            return BlueprintDecoder.decode(data, file.getFileName().toString(),
                    blocks, BlueprintLimits.DEFAULT, LegacyBlockMapper.classic());
        }
    }

    // ------------------------------------------------------------------
    // Stream / byte-array entry points
    // ------------------------------------------------------------------

    /** Reads a stream with the default limits. The stream is not closed. */
    public static Blueprint read(InputStream input, String name, RegistryAccess registries)
            throws IOException {
        return read(input, name, registries, BlueprintLimits.DEFAULT,
                LegacyBlockMapper.classic());
    }

    /** Reads a stream with explicit limits. The stream is not closed. */
    public static Blueprint read(InputStream input, String name, RegistryAccess registries,
                                 BlueprintLimits limits) throws IOException {
        return read(input, name, registries, limits, LegacyBlockMapper.classic());
    }

    /**
     * Reads a stream with explicit limits and a custom legacy-ID mapper.
     * The stream is not closed.
     */
    public static Blueprint read(InputStream input, String name, RegistryAccess registries,
                                 BlueprintLimits limits, LegacyBlockMapper legacyMapper)
            throws IOException {
        Objects.requireNonNull(input, "input");
        Objects.requireNonNull(registries, "registries");
        Objects.requireNonNull(limits, "limits");
        Objects.requireNonNull(legacyMapper, "legacyMapper");
        final byte[] data = readBounded(input, limits.maxNbtBytes());
        return BlueprintDecoder.decode(data, name == null ? "" : name,
                blockLookup(registries), limits, legacyMapper);
    }

    /** Reads an in-memory payload with default limits. */
    public static Blueprint read(byte[] data, String name, RegistryAccess registries)
            throws IOException {
        return read(data, name, registries, BlueprintLimits.DEFAULT,
                LegacyBlockMapper.classic());
    }

    /** Reads an in-memory payload with explicit limits. */
    public static Blueprint read(byte[] data, String name, RegistryAccess registries,
                                 BlueprintLimits limits) throws IOException {
        return read(data, name, registries, limits, LegacyBlockMapper.classic());
    }

    /**
     * Reads an in-memory payload with explicit limits and a custom legacy-ID
     * mapper.
     */
    public static Blueprint read(byte[] data, String name, RegistryAccess registries,
                                 BlueprintLimits limits, LegacyBlockMapper legacyMapper)
            throws IOException {
        Objects.requireNonNull(data, "data");
        Objects.requireNonNull(registries, "registries");
        Objects.requireNonNull(limits, "limits");
        Objects.requireNonNull(legacyMapper, "legacyMapper");
        if (data.length > limits.maxNbtBytes()) {
            throw new BlueprintException("Blueprint file is " + data.length
                    + " bytes, exceeding the limit " + limits.maxNbtBytes());
        }
        return BlueprintDecoder.decode(data, name == null ? "" : name,
                blockLookup(registries), limits, legacyMapper);
    }

    // ------------------------------------------------------------------
    // Detection
    // ------------------------------------------------------------------

    /** Detects the format of a file from its content. */
    public static BlueprintFormat detect(Path file) throws IOException {
        Objects.requireNonNull(file, "file");
        try (InputStream input = Files.newInputStream(file)) {
            return detect(readBounded(input, BlueprintLimits.DEFAULT.maxNbtBytes()));
        }
    }

    /** Detects the format of an in-memory payload. */
    public static BlueprintFormat detect(byte[] data) throws IOException {
        return BlueprintDecoder.detect(data, BlueprintLimits.DEFAULT);
    }

    /** Detects the format of an in-memory payload with explicit limits. */
    public static BlueprintFormat detect(byte[] data, BlueprintLimits limits) throws IOException {
        return BlueprintDecoder.detect(data, limits);
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private static HolderLookup<Block> blockLookup(RegistryAccess registries) {
        return registries.lookupOrThrow(Registries.BLOCK);
    }

    private static byte[] readBounded(InputStream input, long maxBytes) throws IOException {
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        final byte[] buffer = new byte[8192];
        long total = 0L;
        int read;
        while ((read = input.read(buffer)) >= 0) {
            total += read;
            if (total > maxBytes) {
                throw new BlueprintException("Blueprint file exceeds the NBT limit of "
                        + maxBytes + " bytes");
            }
            output.write(buffer, 0, read);
        }
        return output.toByteArray();
    }
}
