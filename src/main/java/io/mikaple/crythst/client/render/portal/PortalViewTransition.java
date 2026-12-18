package io.mikaple.crythst.client.render.portal;

import io.mikaple.crythst.physics.portal.PortalTransform;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.joml.Quaterniond;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3f;

/**
 * Client-side smoothing for the rendered camera orientation after a portal
 * traversal.
 *
 * <p>Portal teleports can change both the player's yaw/pitch and the gravity
 * frame (for example when entering a dimension with a different gravity or a
 * portal plane whose local up differs from world up). The server remains
 * authoritative, but the camera should not snap between those two valid
 * orientations. This class keeps the orientation that was actually rendered on
 * the previous frame, then blends toward the post-teleport target over a short
 * interval.</p>
 *
 * <p>Only the orientation is blended. Position is already continuous when the
 * eye crosses the plane; the portal pass and collision prediction keep that
 * path smooth.</p>
 *
 * <p>The blend is stored as an <em>error</em> relative to the current target
 * and that error is decayed toward identity. It is deliberately not a fixed
 * start-to-target slerp: the target moves with the player's look and with the
 * gravity frame. Recomputing a fixed-start slerp every frame makes the chosen
 * arc flip when the target crosses the point opposite the start (or when the
 * gravity frame changes), which is perceived as a nearly full camera spin.
 * Decaying a relative error follows the live target without ever introducing
 * such a flip.</p>
 */
public final class PortalViewTransition {
    /** Long enough to read as a transition, short enough not to fight input. */
    private static final long DURATION_NANOS = 220_000_000L;
    /**
     * Quaternion dots below this are the 180-degree case, where the shortest
     * path has no numerically preferred axis. Use the deterministic nlerp
     * fallback there instead of letting a tiny rounding difference choose the
     * spin direction.
     */
    private static final float AMBIGUOUS_DOT = 1.0e-5f;
    /** Dots above this are the same orientation (up to the double cover). */
    private static final float SAME_DOT = 1.0f - 1.0e-6f;
    private static final float MIN_LENGTH_SQUARED = 1.0e-20f;

    private static final Quaternionf identity = new Quaternionf();
    private static final Quaternionf lastRendered = new Quaternionf();
    /** Orientation the first rendered frame should show, already mapped. */
    private static final Quaternionf pendingStart = new Quaternionf();
    /** Rotation that takes the live target to {@link #pendingStart}. */
    private static final Quaternionf startError = new Quaternionf();
    private static boolean hasLast;
    private static boolean active;
    private static boolean errorInitialized;
    private static long startNanos;

    private PortalViewTransition() {
    }

    /**
     * Starts a transition from the previous rendered orientation, first mapped
     * through the portal into the destination frame.
     *
     * <p>Lerping directly from the entry-world orientation to the exit-world
     * orientation makes the camera rotate across the world instead of across
     * the portal. The entry view must be transformed by the same rigid rotation
     * as the player before the two orientations are compared.</p>
     */
    public static void begin(PortalTransform transform) {
        if (!hasLast) {
            return;
        }
        beginFrom(transform, lastRendered);
    }

    /**
     * Starts a transition from an explicitly captured entry orientation.
     *
     * <p>Cross-dimension traversal cannot start the blend until the destination
     * level is active. The crossing stores the last entry-frame orientation and
     * calls this method after the server move, so the start is still the real
     * entry view rather than a frame that was already rendered in the new
     * dimension.</p>
     */
    public static void beginFrom(PortalTransform transform, Quaternionf entryOrientation) {
        if (active || transform == null || !isUsable(entryOrientation)) {
            return;
        }
        final Quaternionf mapped = mapThroughPortal(transform, entryOrientation);
        if (!isUsable(mapped)) {
            return;
        }
        pendingStart.set(mapped);
        startNanos = System.nanoTime();
        active = true;
        errorInitialized = false;
    }

    /** A safe copy of the last rendered orientation, or {@code null}. */
    static Quaternionf renderedOrientation() {
        return hasLast ? new Quaternionf(lastRendered) : null;
    }

    /**
     * Applies the transition to the main camera state. Call after the gravity
     * frame has been composed so the target includes the new up direction.
     */
    public static void apply(CameraRenderState state) {
        if (state == null) {
            return;
        }
        apply(state, state.orientation);
    }

    /**
     * Applies the transition using an explicit, freshly composed target.
     *
     * <p>Passing the target separately keeps this method idempotent: a nested
     * extraction cannot feed the already-blended orientation back in as the
     * next target. Only the main camera may call this; portal destination
     * extraction is handled by {@link PortalRenderManager} and must not be
     * smoothed.</p>
     */
    public static void apply(CameraRenderState state, Quaternionf target) {
        if (state == null || state.orientation == null || !isUsable(target)
                || PortalRenderManager.isDestinationExtracting()) {
            return;
        }
        final Quaternionf liveTarget = new Quaternionf(target).normalize();
        if (!active) {
            lastRendered.set(liveTarget);
            hasLast = true;
            return;
        }
        if (!errorInitialized) {
            // Error = pendingStart * liveTarget^-1. With this error composed on
            // the left, alpha 0 renders the entry view and alpha 1 the live
            // target, even when the target later moves with the player's look.
            startError.set(pendingStart)
                    .mul(liveTarget.conjugate(new Quaternionf()))
                    .normalize();
            if (!isUsable(startError)) {
                startError.identity();
                active = false;
                errorInitialized = false;
                lastRendered.set(liveTarget);
                hasLast = true;
                return;
            }
            errorInitialized = true;
        }
        final long now = System.nanoTime();
        final float linear = Math.min(1.0f,
                Math.max(0.0f, (now - startNanos) / (float) DURATION_NANOS));
        final float alpha = linear * linear * (3.0f - 2.0f * linear);
        final Quaternionf error = shortestSlerp(startError, identity, alpha);
        final Quaternionf blended = error.mul(liveTarget).normalize();
        state.orientation.set(blended);
        updateDerivedState(state);
        lastRendered.set(blended);
        hasLast = true;
        if (linear >= 1.0f) {
            active = false;
            errorInitialized = false;
        }
    }

    /**
     * Quaternion slerp along the shortest arc.
     *
     * <p>q and -q represent the same orientation. The target is negated when
     * the dot product is negative, without which a portal whose transform
     * crosses the quaternion double cover can spin the camera almost a full
     * turn instead of taking the short route.</p>
     *
     * <p>The 180-degree case has no unique shortest path. When the (absolute)
     * dot is effectively zero, a normalized lerp is used as a deterministic
     * fallback: it still follows the short arc but cannot flip its axis because
     * of a last-bit rounding difference. Normalized lerp is also used when the
     * endpoints are identical, avoiding a division by a vanishing sine.</p>
     */
    static Quaternionf shortestSlerp(Quaternionf from, Quaternionf to, float alpha) {
        final Quaternionf start = normalized(from);
        final Quaternionf end = normalized(to);
        final float t = Math.min(1.0f, Math.max(0.0f, alpha));
        float dot = start.x * end.x + start.y * end.y
                + start.z * end.z + start.w * end.w;
        if (dot < 0.0f) {
            end.set(-end.x, -end.y, -end.z, -end.w);
            dot = -dot;
        }
        dot = Math.min(1.0f, dot);
        if (dot >= SAME_DOT || dot <= AMBIGUOUS_DOT) {
            return normalizedLerp(start, end, t);
        }
        final float sinHalfAngle = (float) Math.sqrt(Math.max(0.0f, 1.0f - dot * dot));
        final float halfAngle = (float) Math.atan2(sinHalfAngle, dot);
        final float invSin = 1.0f / sinHalfAngle;
        final float startWeight = (float) Math.sin((1.0f - t) * halfAngle) * invSin;
        final float endWeight = (float) Math.sin(t * halfAngle) * invSin;
        return normalized(new Quaternionf(
                start.x * startWeight + end.x * endWeight,
                start.y * startWeight + end.y * endWeight,
                start.z * startWeight + end.z * endWeight,
                start.w * startWeight + end.w * endWeight));
    }

    /** Maps a world-space camera orientation through the portal rotation. */
    static Quaternionf mapThroughPortal(PortalTransform transform, Quaternionf orientation) {
        if (transform == null || !isUsable(orientation)) {
            return new Quaternionf();
        }
        final Quaterniond rotation = transform.rotation();
        return normalized(new Quaternionf((float) rotation.x, (float) rotation.y,
                (float) rotation.z, (float) rotation.w)
                .mul(orientation));
    }

    /**
     * Rewrites {@code yaw} to the equivalent angle closest to
     * {@code reference}. Used for old-pose interpolation so a wrap around
     * +/-180 never makes vanilla's {@code rotLerp} take the long way round.
     */
    public static float nearestYaw(float reference, float yaw) {
        return reference + wrapDegrees(yaw - reference);
    }

    /** Drops all state, for example on disconnect/world change. */
    public static void reset() {
        active = false;
        hasLast = false;
        errorInitialized = false;
    }

    private static Quaternionf normalizedLerp(Quaternionf from, Quaternionf to, float alpha) {
        return normalized(new Quaternionf(
                from.x + (to.x - from.x) * alpha,
                from.y + (to.y - from.y) * alpha,
                from.z + (to.z - from.z) * alpha,
                from.w + (to.w - from.w) * alpha));
    }

    private static Quaternionf normalized(Quaternionf value) {
        if (value == null) {
            return new Quaternionf();
        }
        final float lengthSquared = value.lengthSquared();
        if (!Float.isFinite(lengthSquared) || lengthSquared < MIN_LENGTH_SQUARED) {
            return new Quaternionf();
        }
        return new Quaternionf(value).normalize();
    }

    private static boolean isUsable(Quaternionf value) {
        if (value == null) {
            return false;
        }
        final float lengthSquared = value.lengthSquared();
        return Float.isFinite(lengthSquared) && lengthSquared >= MIN_LENGTH_SQUARED;
    }

    private static float wrapDegrees(float value) {
        float wrapped = value % 360.0f;
        if (wrapped >= 180.0f) {
            wrapped -= 360.0f;
        }
        if (wrapped < -180.0f) {
            wrapped += 360.0f;
        }
        return wrapped;
    }

    private static void updateDerivedState(CameraRenderState state) {
        final Vector3f forward = state.orientation.transform(new Vector3f(0.0f, 0.0f, -1.0f));
        final float[] yawPitch = PortalTransform.yawPitch(
                new Vector3d(forward.x, forward.y, forward.z));
        state.yRot = yawPitch[0];
        state.xRot = yawPitch[1];

        final Quaternionf conjugate = state.orientation.conjugate(new Quaternionf());
        state.viewRotationMatrix.rotation(conjugate);

        if (state.cullFrustum != null) {
            final Frustum frustum = new Frustum(state.viewRotationMatrix, state.projectionMatrix);
            frustum.prepare(state.pos.x, state.pos.y, state.pos.z);
            state.cullFrustum.set(frustum);
        }
    }
}
