package io.mikaple.crythst.physics.portal;

import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * Pure rigid-body traversal math shared by players, entities and physics
 * bodies.
 *
 * <p>The same {@link PortalTransform} handles both traversal directions (see
 * {@link PortalTransform}): the transform is applied to the <em>current</em>
 * pose after the crossing sample, so the object appears on the side of the exit
 * that it would have reached by walking through the opening. Velocity,
 * orientation, up/gravity direction and angular velocity are rotated by the
 * same quaternion. This is what keeps a tilted or moving portal continuous.</p>
 */
public final class PortalTeleportMath {
    /**
     * How far past the exit plane the player lands.
     *
     * <p>Non-zero on purpose: standing exactly on the plane puts the camera
     * inside the opening, where the projected outline surrounds the eye and the
     * destination layer has to be dropped or paints the linked side over the
     * whole frame. Coming out a quarter of a block makes the exit a normal
     * opening the renderer can always draw.</p>
     */
    private static final double PLAYER_EXIT_CLEARANCE = 0.25;
    private PortalTeleportMath() {
    }

    /**
     * One rigid pose plus linear/angular velocity and an up hint.
     * Implementations may omit the up hint by passing {@code null}.
     */
    public record Pose(Vector3d position, Quaterniond orientation,
                       Vector3d velocity, Vector3d angularVelocity,
                       Vector3d up) {
        public Pose {
            position = new Vector3d(position);
            orientation = new Quaterniond(orientation).normalize();
            velocity = new Vector3d(velocity);
            angularVelocity = new Vector3d(angularVelocity);
            up = up == null ? null : new Vector3d(up).normalize();
        }
    }

    public static Pose transform(PortalTransform transform, Pose state) {
        final Vector3d up = state.up() == null ? null
                : transform.transformDirection(state.up());
        return new Pose(
                transform.transformPoint(state.position()),
                transform.transformRotation(state.orientation()),
                transform.transformDirection(state.velocity()),
                transform.transformDirection(state.angularVelocity()),
                up);
    }

    /**
     * Player feet placement for the current camera geometry.
     *
     * <p>Vanilla's camera is {@code feet + eyeHeight * worldUp}. To make the
     * camera land exactly on {@code T(eye)}, place the feet there minus the
     * same world-up offset. A fully tilted-gravity traversal is outside this
     * milestone; the up vector returned by {@link #transform} is still available
     * for callers that can consume it.</p>
     */
    public static Vector3d playerFeetForTransformedEye(PortalTransform transform,
                                                       Vector3dc eye,
                                                       double eyeHeight) {
        return transform.transformPoint(eye).sub(0.0, eyeHeight, 0.0);
    }

    /** Keeps the eye and crossing sample on the exit side selected by the sweep. */
    public static Vector3d playerFeetAfterCrossing(PortalTransform transform, Vector3dc eye,
                                                   double eyeHeight, double centreHeight,
                                                   boolean alongPositiveDirection) {
        final Vector3d transformedEye = transform.transformPoint(eye);
        final Vector3d feet = new Vector3d(transformedEye).sub(0.0, eyeHeight, 0.0);
        final Vector3d exitNormal = transform.exit().normal().mul(alongPositiveDirection ? 1.0 : -1.0);
        final double eyeDistance = transformedEye.sub(transform.exit().origin()).dot(exitNormal);
        final double centreDistance = eyeDistance + (centreHeight - eyeHeight) * exitNormal.y;
        final double clearance = PLAYER_EXIT_CLEARANCE - Math.min(eyeDistance, centreDistance);
        return feet.fma(Math.max(0.0, clearance), exitNormal);
    }

    /** Applies the same exit placement and rotation to the start of the tick. */
    public static Vector3d previousFeetAfterCrossing(PortalTransform transform,
                                                     Vector3dc exitFeet,
                                                     Vector3dc entryTickDisplacement) {
        return new Vector3d(exitFeet).sub(transform.transformDirection(entryTickDisplacement));
    }

    /** Whether the interpolated exit-space eye has reached the crossed side. */
    public static boolean eyeReachedExit(PortalPlane exit, Vector3dc eye,
                                         boolean alongPositiveDirection) {
        final double distance = exit.signedDistance(eye);
        return alongPositiveDirection ? distance >= 0.0 : distance <= 0.0;
    }

    /**
     * Unit exit-side bias for non-player entities. The bias follows the
     * transformed velocity; if the object is almost stationary it falls back to
     * the side of the entry plane it reached.
     */
    public static Vector3d exitBias(PortalPlane destination, Vector3dc transformedVelocity,
                                    Vector3dc entryLocal) {
        final Vector3d normal = destination.normal();
        double side = Math.signum(transformedVelocity.dot(normal));
        if (side == 0.0) {
            side = Math.signum(entryLocal.z());
        }
        if (side == 0.0) {
            side = 1.0;
        }
        return normal.mul(side);
    }

    /** True when {@code point} lies within {@code radius} of {@code centre}. */
    public static boolean isWithin(Vector3dc point, Vector3dc centre, double radius) {
        if (point == null || centre == null || !Double.isFinite(radius) || radius < 0.0) {
            return false;
        }
        final double dx = point.x() - centre.x();
        final double dy = point.y() - centre.y();
        final double dz = point.z() - centre.z();
        return dx * dx + dy * dy + dz * dz <= radius * radius;
    }

    /** True when every component of {@code vector} is finite. */
    public static boolean isFinite(Vector3dc vector) {
        return vector != null
                && Double.isFinite(vector.x())
                && Double.isFinite(vector.y())
                && Double.isFinite(vector.z());
    }

    /**
     * Network samples must be finite before they reach the crossing solver:
     * {@code NaN} compares false against every bound, so a naive
     * {@code distance > limit} check silently accepts it.
     */
    public static boolean isFiniteSample(Vector3dc previous, Vector3dc current,
                                         Vector3dc eye) {
        return isFinite(previous) && isFinite(current) && isFinite(eye);
    }

    /**
     * Swept point test: returns the segment parameter in {@code [0,1]} at which
     * the point crosses the plane, or {@code NaN}.
     */
    public static double segmentPlaneParameter(Vector3dc previous, Vector3dc current,
                                               Vector3dc planeOrigin,
                                               Vector3dc planeNormal) {
        final double before = new Vector3d(previous).sub(planeOrigin).dot(planeNormal);
        final double after = new Vector3d(current).sub(planeOrigin).dot(planeNormal);
        if ((before > 0.0 && after > 0.0) || (before < 0.0 && after < 0.0)) {
            return Double.NaN;
        }
        final double denominator = before - after;
        if (Math.abs(denominator) < 1.0e-12) {
            return Double.NaN;
        }
        final double t = before / denominator;
        return t >= 0.0 && t <= 1.0 ? t : Double.NaN;
    }

    /** True when the object is moving away from the exit plane. */
    public static boolean movingAwayFrom(PortalPlane destination, Vector3dc velocity) {
        return velocity.dot(destination.normal()) > 0.0;
    }

    /**
     * Swept crossing test used for projectiles and other fast movers. The
     * segment, not just the two endpoints, is tested against the opening.
     */
    public static boolean sweptCrossing(PortalShape shape, Vector3dc previous,
                                        Vector3dc current) {
        final PortalCrossing.Crossing crossing =
                PortalCrossing.findCrossing(shape, previous, current);
        return crossing != null && crossing.inside();
    }

    /**
     * True while an object is still inside the destination opening and moving
     * through/away from it. The server cooldown is the primary anti-return
     * mechanism; this predicate documents and tests the secondary guard.
     */
    public static boolean insideExitSafeZone(PortalPlane destination, Vector3dc position,
                                             Vector3dc velocity, double thickness) {
        return destination.contains(position, thickness)
                && velocity.dot(destination.normal()) >= 0.0;
    }

    /** Small nudge so an entity does not re-enter the exit on the next tick. */
    public static Vector3d applyExitBias(Vector3dc position, Vector3dc bias, double distance) {
        return new Vector3d(position).fma(distance, bias);
    }

    public static Quaterniondc rotation(PortalTransform transform, Quaterniondc orientation) {
        return transform.transformRotation(orientation);
    }
}
