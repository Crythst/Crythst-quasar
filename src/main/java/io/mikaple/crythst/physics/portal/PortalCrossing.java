package io.mikaple.crythst.physics.portal;

import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.jspecify.annotations.Nullable;

/**
 * Sampled plane-crossing test used by traversal and the client transition.
 *
 * <p>Traversal is bidirectional. Both directions use the same rigid
 * {@link PortalTransform}, preserving the direction of travel and the sign
 * of the post-crossing position in portal-local coordinates.</p>
 *
 * <p>The test is a segment/plane intersection between the previous and current
 * sample points, followed by a rectangle check at the intersection. It does not
 * use a thick slab, so a slow-moving player can physically walk into the portal
 * and only traverses when the sampled point actually passes the plane.</p>
 *
 * <p>Pure JOML so it can be unit tested without bootstrapping Minecraft.</p>
 */
public final class PortalCrossing {
    private PortalCrossing() {
    }

    /**
     * One segment/plane crossing. {@code inside} tells whether the intersection
     * lies inside the portal rectangle. {@code frontToBack} is the legacy
     * name for travel from the positive to the negative side.
     */
    public record Crossing(double before, double after, Vector3d point,
                           boolean inside, boolean frontToBack) {
        public boolean alongPositiveDirection() {
            return after > before;
        }
    }

    /**
     * Finds a plane crossing in either direction. The returned record is also
     * useful for rate-limited diagnostics when the crossing missed the
     * rectangle.
     */
    public static @Nullable Crossing findCrossing(PortalPlane plane,
                                                  Vector3dc previous,
                                                  Vector3dc current) {
        if (plane == null || previous == null || current == null) {
            return null;
        }
        return findCrossing(plane, PortalShape.rectangle(plane), previous, current);
    }

    /**
     * Shape-aware crossing. The rectangle/plane overload is kept for existing
     * callers; polygon openings use the same segment/plane intersection and
     * only replace the final containment test.
     */
    public static @Nullable Crossing findCrossing(PortalShape shape,
                                                  Vector3dc previous,
                                                  Vector3dc current) {
        if (shape == null) {
            return null;
        }
        return findCrossing(shape.plane(), shape, previous, current);
    }

    private static @Nullable Crossing findCrossing(PortalPlane plane, PortalShape shape,
                                                   Vector3dc previous,
                                                   Vector3dc current) {
        if (plane == null || previous == null || current == null) {
            return null;
        }
        final double before = plane.signedDistance(previous);
        final double after = plane.signedDistance(current);
        if (before == 0.0 && after == 0.0) {
            return null;
        }
        // Same strict side, or no movement relative to the plane.
        if ((before > 0.0 && after > 0.0) || (before < 0.0 && after < 0.0)) {
            return null;
        }
        final double denominator = before - after;
        if (denominator == 0.0 || !Double.isFinite(denominator)) {
            return null;
        }
        final double t = before / denominator;
        if (!(t >= 0.0) || t > 1.0) {
            return null;
        }

        final Vector3d point = new Vector3d(previous).lerp(current, t);
        final Vector3d local = plane.local(point);
        final boolean inside = shape.containsLocal(local.x(), local.y());
        final boolean frontToBack = before >= 0.0 && after <= 0.0;
        return new Crossing(before, after, point, inside, frontToBack);
    }

    /**
     * Returns the world-space intersection point for a front-to-back crossing
     * inside the rectangle, or {@code null} otherwise. Kept for the original
     * one-direction API/tests.
     */
    public static @Nullable Vector3d frontToBackCrossing(PortalPlane plane,
                                                         Vector3dc previous,
                                                         Vector3dc current) {
        final Crossing crossing = findCrossing(plane, previous, current);
        return crossing != null && crossing.inside() && crossing.frontToBack()
                ? crossing.point() : null;
    }

    /** Convenience boolean form of {@link #frontToBackCrossing}. */
    public static boolean crossesFrontToBack(PortalPlane plane,
                                             Vector3dc previous,
                                             Vector3dc current) {
        return frontToBackCrossing(plane, previous, current) != null;
    }

    /** True for an inside crossing in either direction (bidirectional traversal). */
    public static boolean crosses(PortalPlane plane,
                                  Vector3dc previous,
                                  Vector3dc current) {
        final Crossing crossing = findCrossing(plane, previous, current);
        return crossing != null && crossing.inside();
    }

    /** Shape-aware convenience form. */
    public static boolean crosses(PortalShape shape,
                                  Vector3dc previous,
                                  Vector3dc current) {
        final Crossing crossing = findCrossing(shape, previous, current);
        return crossing != null && crossing.inside();
    }
}
