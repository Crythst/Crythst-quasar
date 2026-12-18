package io.mikaple.crythst.api.physics.boundary;

import io.mikaple.crythst.math.Aabb;
import io.mikaple.crythst.physics.query.BodyFilter;

/**
 * A live constraint that keeps matching physics bodies inside a world-space
 * region.
 *
 * <p>A constraint is evaluated after every fixed physics step. The body's
 * previous AABB and current AABB are swept against each region plane, so a body
 * moving hundreds of blocks in one step stops at the first boundary instead of
 * being clamped at the far side. Collision impulses are not required; the
 * outbound velocity component is cancelled at the contact plane.</p>
 *
 * <p>Use {@link RegionBoundaries} to create and remove constraints.</p>
 */
public interface RegionBoundary extends AutoCloseable {
    /** Stable id unique within the owning physics world. */
    long id();

    /** World-space bounds enforced by this constraint. */
    Aabb bounds();

    /**
     * Whether the Y plane is constrained. XZ-only region bounds leave vertical
     * motion untouched.
     */
    boolean hasVerticalBounds();

    /** Body filter used by this constraint. */
    BodyFilter filter();

    /** Whether kinematic bodies are also constrained. */
    boolean includeKinematic();

    /** Extra inset from the region planes, in metres. */
    double skin();

    /** Whether the outward velocity component is cancelled at a boundary. */
    boolean stopVelocity();

    boolean enabled();

    void setEnabled(boolean enabled);

    /** Number of body-steps that were moved or had velocity cancelled. */
    long clampCount();

    boolean removed();

    /** Removes this constraint from its physics world. Idempotent. */
    void remove();

    @Override
    default void close() {
        remove();
    }
}
