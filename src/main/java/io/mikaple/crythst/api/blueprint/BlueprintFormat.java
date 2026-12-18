package io.mikaple.crythst.api.blueprint;

/**
 * File format detected for a {@link Blueprint}.
 *
 * <p>Detection is content based: the extension is only used as a fallback
 * display name, never as the sole format signal. The enum values therefore
 * describe the actual structure of the decoded payload.</p>
 */
public enum BlueprintFormat {
    /** Sponge Schematic v1 ({@code Palette}/{@code BlockData}, no version tag). */
    SPONGE_V1("Sponge schematic v1"),
    /** Sponge Schematic v2 ({@code Version=2}). */
    SPONGE_V2("Sponge schematic v2"),
    /** Sponge Schematic v3 ({@code Version=3}, nested {@code Blocks} compound). */
    SPONGE_V3("Sponge schematic v3"),
    /** Legacy MCEdit/WorldEdit numeric-ID schematic. */
    MCEDIT_LEGACY("MCEdit legacy schematic"),
    /** Litematica {@code .litematic}. */
    LITEMATICA("Litematica"),
    /** Axiom Blueprint {@code .bp}. */
    AXIOM_BLUEPRINT("Axiom blueprint"),
    /** Vanilla structure-block/template NBT. */
    VANILLA_STRUCTURE("Vanilla structure"),
    /** Crythst {@code SavedStructureVolume} NBT. */
    CRYTHST_VOLUME("Crythst volume"),
    /** No supported format was recognised. */
    UNKNOWN("Unknown");

    private final String displayName;

    BlueprintFormat(String displayName) {
        this.displayName = displayName;
    }

    /** Human-readable format name for logs and command feedback. */
    public String displayName() {
        return displayName;
    }

    /** {@code true} for the three Sponge schematic revisions. */
    public boolean isSponge() {
        return this == SPONGE_V1 || this == SPONGE_V2 || this == SPONGE_V3;
    }

    /** {@code true} for formats that support a {@code .schem}/{@code .schematic} extension. */
    public boolean isSpongeOrLegacy() {
        return isSponge() || this == MCEDIT_LEGACY;
    }
}
