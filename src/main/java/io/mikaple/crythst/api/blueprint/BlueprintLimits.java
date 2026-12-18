package io.mikaple.crythst.api.blueprint;

/**
 * Resource limits applied while decoding a {@link Blueprint}.
 *
 * <p>Formats that declare a size (Sponge, vanilla, legacy, Axiom sections) are
 * checked before the dense cell array is allocated. Formats that only describe
 * their extent through block positions (Litematica regions) are first
 * accumulated sparsely and checked before materialisation as well.</p>
 *
 * @param maxSizeX    maximum extent on the X axis, inclusive
 * @param maxSizeY    maximum extent on the Y axis, inclusive
 * @param maxSizeZ    maximum extent on the Z axis, inclusive
 * @param maxCells    maximum number of cells in the dense volume
 * @param maxBlocks   maximum number of non-air blocks accepted
 * @param maxNbtBytes maximum NBT heap for compressed/raw file loading
 * @param maxRegions  maximum number of sections/regions accepted
 */
public record BlueprintLimits(
        int maxSizeX,
        int maxSizeY,
        int maxSizeZ,
        long maxCells,
        int maxBlocks,
        long maxNbtBytes,
        int maxRegions
) {
    /** Defaults matching the interactive schematic limits in Crythst. */
    public static final BlueprintLimits DEFAULT =
            new BlueprintLimits(1024, 1024, 1024, 4_000_000L, 1_000_000, 64L << 20, 4096);

    public BlueprintLimits {
        if (maxSizeX <= 0 || maxSizeY <= 0 || maxSizeZ <= 0) {
            throw new IllegalArgumentException("Blueprint axis limits must be positive");
        }
        if (maxCells <= 0L) {
            throw new IllegalArgumentException("maxCells must be positive");
        }
        if (maxBlocks <= 0) {
            throw new IllegalArgumentException("maxBlocks must be positive");
        }
        if (maxNbtBytes <= 0L) {
            throw new IllegalArgumentException("maxNbtBytes must be positive");
        }
        if (maxRegions <= 0) {
            throw new IllegalArgumentException("maxRegions must be positive");
        }
    }

    public static BlueprintLimits defaults() {
        return DEFAULT;
    }

    /**
     * Validates the dense extent before allocation.
     *
     * @param sizeX extent on X
     * @param sizeY extent on Y
     * @param sizeZ extent on Z
     */
    public void validateSize(long sizeX, long sizeY, long sizeZ) {
        if (sizeX <= 0L || sizeY <= 0L || sizeZ <= 0L) {
            throw new BlueprintException("Blueprint size must be positive: "
                    + sizeX + "x" + sizeY + "x" + sizeZ);
        }
        if (sizeX > maxSizeX || sizeY > maxSizeY || sizeZ > maxSizeZ) {
            throw new BlueprintException("Blueprint size " + sizeX + "x" + sizeY + "x"
                    + sizeZ + " exceeds the limit "
                    + maxSizeX + "x" + maxSizeY + "x" + maxSizeZ);
        }
        final long cells;
        try {
            cells = Math.multiplyExact(Math.multiplyExact(sizeX, sizeY), sizeZ);
        } catch (ArithmeticException overflow) {
            throw new BlueprintException("Blueprint volume overflows a 64-bit cell count",
                    overflow);
        }
        if (cells > maxCells) {
            throw new BlueprintException("Blueprint volume " + cells
                    + " cells exceeds the limit " + maxCells);
        }
    }

    /**
     * Validates the inclusive coordinate extent before allocation.
     */
    public void validateBounds(int minX, int minY, int minZ,
                               int maxX, int maxY, int maxZ) {
        validateSize((long) maxX - minX + 1L,
                (long) maxY - minY + 1L,
                (long) maxZ - minZ + 1L);
    }

    /**
     * Validates the number of non-air blocks after/while decoding.
     */
    public void validateBlockCount(long blocks) {
        if (blocks > maxBlocks) {
            throw new BlueprintException("Blueprint contains " + blocks
                    + " blocks, exceeding the limit " + maxBlocks);
        }
    }

    /** Validates the number of regions/sections in a regional format. */
    public void validateRegionCount(int regions) {
        if (regions > maxRegions) {
            throw new BlueprintException("Blueprint contains " + regions
                    + " regions, exceeding the limit " + maxRegions);
        }
    }
}
