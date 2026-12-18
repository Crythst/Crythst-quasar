package io.mikaple.crythst.client.render.portal;

import io.mikaple.crythst.physics.portal.PortalTransform;
import org.joml.Quaterniond;
import org.joml.Quaternionf;
import org.joml.Quaternionfc;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * Hands the camera from the orientation it had before a crossing onto the
 * orientation the crossing gives it, over a fixed time.
 *
 * <p>Yaw and pitch cannot carry roll, so a crossing between openings with
 * different orientations hands the player a view direction but no roll; vanilla
 * renders with its own up vector and the picture is corrected the instant the
 * crossing happens. Portal 2 never does that: it keeps the orientation the
 * player had and decays a punch onto the new one. This class does the same in
 * quaternion space — the first frame after the crossing renders the pose the
 * camera had just before it, and the picture eases onto the new pose over
 * {@link #DEFAULT_DURATION_NANOS} (300 ms, {@code -Dcrythst.portal.settleDuration}
 * in milliseconds overrides it).</p>
 *
 * <p>A fixed duration is the point: with an angle-driven speed a crossing that
 * leaves no roll flashes past in a single frame while one that leaves a quarter
 * turn takes visibly longer. Here every crossing that changes the orientation at
 * all takes the same time, and a crossing that does not change it (two openings
 * with the same orientation) starts nothing.</p>
 *
 * <p>The start pose is the camera orientation of the last rendered frame, mapped
 * through the crossing. That is exactly the pose the portal opening was rendered
 * from, so the first post-crossing frame continues the picture that was inside
 * the opening instead of rotating away from it. The end pose is whatever
 * orientation vanilla computes for the current frame (including the aim the
 * roll-avoidance search picked), so mouse input during the hand-over is included
 * rather than fought, and the only thing the blend removes is what vanilla cannot
 * express: the roll the link implies, plus the pitch the avoidance search traded
 * for it. {@link #remember(Quaternionfc)} is called every frame from
 * {@code Camera#update}.</p>
 *
 * <p>Pure math apart from the remembered pose: no Minecraft types, so the blend
 * is unit tested without a client.</p>
 */
public final class PortalViewSettle {
    /** How long a hand-over takes. */
    public static final long DEFAULT_DURATION_NANOS = 300_000_000L;

    /** Upper bound for the configurable duration. */
    static final long MAX_DURATION_NANOS = 1_000_000_000L;

    /** Orientations closer than this are treated as identical and not blended. */
    static final float MIN_ANGLE_RADIANS = (float) Math.toRadians(1.5);

    private static final double EPSILON_SQUARED = 1.0e-9;

    private static PortalViewSettle current;
    private static final Quaternionf remembered = new Quaternionf();
    private static boolean haveRemembered;

    private final Quaternionf from;
    private long startNanos;
    private long endNanos = -1L;
    private float angle = Float.NaN;
    private long frames;

    private PortalViewSettle(Quaternionf from, long startNanos) {
        this.from = from;
        this.startNanos = startNanos;
    }

    /** Configured hand-over duration in nanoseconds. */
    public static long durationNanos() {
        final String configured = System.getProperty("crythst.portal.settleDuration");
        if (configured == null || configured.isBlank()) {
            return DEFAULT_DURATION_NANOS;
        }
        try {
            final double millis = Double.parseDouble(configured.trim());
            if (!Double.isFinite(millis) || millis <= 0.0) {
                return DEFAULT_DURATION_NANOS;
            }
            return Math.min((long) (millis * 1.0e6), MAX_DURATION_NANOS);
        } catch (NumberFormatException ignored) {
            return DEFAULT_DURATION_NANOS;
        }
    }

    /**
     * Remembers the camera orientation of the frame being rendered. The next
     * crossing starts its hand-over from this pose.
     */
    public static void remember(Quaternionfc orientation) {
        if (orientation == null) {
            return;
        }
        remembered.set(orientation).normalize();
        haveRemembered = true;
    }

    /** Starts a hand-over from the last remembered camera pose mapped through the crossing. */
    public static void startAtExit(PortalTransform transform) {
        if (!haveRemembered || transform == null) {
            return;
        }
        final Quaterniond mapped = transform.transformRotation(new Quaterniond(remembered));
        current = new PortalViewSettle(new Quaternionf(
                (float) mapped.x, (float) mapped.y, (float) mapped.z, (float) mapped.w),
                System.nanoTime());
    }

    /** Starts a hand-over from an explicit pose. */
    public static void start(Quaternionfc from) {
        if (from == null) {
            return;
        }
        current = new PortalViewSettle(new Quaternionf(from).normalize(), System.nanoTime());
    }

    /** The hand-over in progress, or {@code null} when the view already landed. */
    public static PortalViewSettle current() {
        final PortalViewSettle settle = current;
        if (settle == null) {
            return null;
        }
        if (settle.finished(System.nanoTime())) {
            current = null;
            return null;
        }
        return settle;
    }

    public static void clear() {
        current = null;
        remembered.identity();
        haveRemembered = false;
    }

    public Quaternionf from() {
        return new Quaternionf(from);
    }

    public long startNanos() {
        return startNanos;
    }

    /** The angle between the two poses in radians, or NaN until sampled. */
    public float angle() {
        return angle;
    }

    /** How many frames have been rendered inside this hand-over. */
    public long frames() {
        return frames;
    }

    /** How far the hand-over has progressed: 0 at the crossing, 1 when landed. */
    public float progress(long nowNanos) {
        if (endNanos < 0L || nowNanos >= endNanos) {
            return 1.0f;
        }
        if (nowNanos <= startNanos) {
            return 0.0f;
        }
        final float t = (float) (nowNanos - startNanos) / (float) (endNanos - startNanos);
        return t * t * (3.0f - 2.0f * t);
    }

    public boolean finished(long nowNanos) {
        return endNanos >= 0L && nowNanos >= endNanos;
    }

    /**
     * The orientation to render this frame.
     *
     * @param vanilla the orientation vanilla computed for this frame, including
     *                any mouse input since the crossing
     * @return {@code dest} set to the blended pose, or {@code null} when the
     *         hand-over is over or the two poses are effectively the same
     */
    public Quaternionf orientation(long nowNanos, Quaternionfc vanilla, Quaternionf dest) {
        seed(vanilla, nowNanos);
        frames++;
        if (endNanos >= 0L && nowNanos >= endNanos) {
            return null;
        }
        final float progress = progress(nowNanos);
        if (progress >= 1.0f) {
            return null;
        }
        return dest.set(from).slerp(vanilla, progress);
    }

    /**
     * Fixes the duration from the first sampled end pose; later frames only
     * advance the blend. A crossing that does not change the orientation ends
     * immediately. The clock starts on the first sampled frame so a deferred
     * hand-over covers its full duration from the frame the view is handed over.
     */
    private void seed(Quaternionfc vanilla, long nowNanos) {
        if (endNanos >= 0L) {
            return;
        }
        angle = angleBetween(from, vanilla);
        if (angle < MIN_ANGLE_RADIANS) {
            endNanos = nowNanos;
            return;
        }
        startNanos = nowNanos;
        endNanos = nowNanos + durationNanos();
    }

    /** Angle between two orientations, in radians. */
    public static float angleBetween(Quaternionfc a, Quaternionfc b) {
        final double dot = Math.abs(a.x() * b.x() + a.y() * b.y()
                + a.z() * b.z() + a.w() * b.w());
        return (float) (2.0 * Math.acos(Math.min(1.0, dot)));
    }

    /**
     * Signed angle, about {@code forward}, that carries the camera's settled up
     * onto {@code portalUp}, both projected perpendicular to the view.
     *
     * <p>Shared roll definition: the roll-avoidance search measures how much roll
     * a candidate aim would leave with it.</p>
     *
     * @return the angle in radians, or 0 when either up is parallel to the view
     *         (roll is undefined then)
     */
    public static double rollAngle(Vector3dc forward, Vector3dc settledUp, Vector3dc portalUp) {
        final Vector3d f = new Vector3d(forward);
        if (f.lengthSquared() < EPSILON_SQUARED) {
            return 0.0;
        }
        f.normalize();
        final Vector3d settled = perpendicular(f, settledUp);
        final Vector3d target = perpendicular(f, portalUp);
        if (settled == null || target == null) {
            return 0.0;
        }
        final double sin = new Vector3d(settled).cross(target).dot(f);
        final double cos = settled.dot(target);
        return Math.atan2(sin, cos);
    }

    /** @return the component of {@code direction} perpendicular to {@code axis}, or null */
    private static Vector3d perpendicular(Vector3d axis, Vector3dc direction) {
        final Vector3d out = new Vector3d(direction);
        out.fma(-out.dot(axis), axis);
        if (out.lengthSquared() < EPSILON_SQUARED) {
            return null;
        }
        return out.normalize();
    }
}
