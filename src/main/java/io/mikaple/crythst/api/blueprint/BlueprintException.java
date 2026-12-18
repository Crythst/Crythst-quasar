package io.mikaple.crythst.api.blueprint;

/**
 * Thrown when a blueprint cannot be recognised, decoded or written within the
 * configured {@link BlueprintLimits}.
 *
 * <p>This is an unchecked exception, matching
 * {@code io.mikaple.crythst.api.schematic.SchematicException}: loading normally
 * happens in a command or placement path where the failure is reported to the
 * player instead of being handled as a checked I/O error.</p>
 */
public final class BlueprintException extends IllegalArgumentException {
    public BlueprintException(String message) {
        super(message);
    }

    public BlueprintException(String message, Throwable cause) {
        super(message, cause);
    }
}
