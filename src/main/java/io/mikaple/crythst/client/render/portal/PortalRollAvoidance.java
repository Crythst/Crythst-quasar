package io.mikaple.crythst.client.render.portal;

import io.mikaple.crythst.physics.portal.PortalTransform;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * Picks the crossing aim that leaves the least roll to animate, the way
 * {@code Portal 2} avoids rolling the player at all.
 *
 * <p>Portal 2's teleport does not accept the roll a link hands it; it searches
 * for an equivalent aim whose transformed view is already upright
 * ({@code CPortal_Base2D::TeleportTouchingEntity}, the
 * "Our teleport is going to roll us" block in
 * {@code portal_base2d_shared.cpp}). The search adjusts the pitch <em>before</em>
 * the transform by {@code 5 * (1 + i / 2)} degrees for twenty attempts with
 * alternating sign — ±5, ±10, … ±50 — and keeps the candidate whose exit roll is
 * smallest, charging a tolerance of 1.1 degrees per degree of adjustment so a
 * tiny roll is not bought with a large aim change. Whatever roll survives is
 * then hidden with a decaying punch instead of being animated.</p>
 *
 * <p>This class ports the search only. The roll it removes is roll the camera
 * hand-over ({@link PortalViewSettle}) would otherwise carry as a difference
 * between the pre-crossing pose and the exit pose, so crossings that find a level
 * equivalent change the pose less and read as milder — usually the case, which is
 * why Portal's camera rarely ends up rolled. The chosen aim is the player's new
 * aim (as in Portal 2, where the adjusted angles become {@code pl.v_angle}); the
 * set {@code -Dcrythst.portal.rollAvoidance=false} keeps the raw transformed aim.</p>
 *
 * <p>Roll is measured against world up projected perpendicular to the view. That
 * is the up vanilla renders with, except when looking straight up or down, where
 * the projection collapses. There the roll is left to the settle, which samples
 * the real camera up instead.</p>
 *
 * <p>Pure math: no Minecraft types, so the ladder and the scoring are unit
 * tested without a client.</p>
 */
public final class PortalRollAvoidance {
    /** Pitch step of the search ladder, in degrees. */
    public static final double STEP_DEGREES = 5.0;

    /** Number of candidate pitches tried before giving up. */
    public static final int ATTEMPTS = 20;

    /**
     * Degrees of roll a one-degree pitch adjustment may save before it is worth
     * taking. Portal 2 uses 1.1; the same value keeps the choice conservative.
     */
    static final double TOLERANCE_PER_DEGREE = 1.1;

    /** Rolls below one degree are rounded away instead of searched for. */
    static final double MIN_RESIDUAL_RADIANS = Math.toRadians(1.0);

    private static final Vector3d WORLD_UP = new Vector3d(0.0, 1.0, 0.0);

    private PortalRollAvoidance() {
    }

    /**
     * A chosen crossing view.
     *
     * @param yaw             the mapped yaw to hand the player
     * @param pitch           the mapped pitch to hand the player
     * @param pitchOffset     the adjustment applied to the source pitch, in degrees
     *                        (positive = looked further up before crossing)
     * @param residualRoll    the roll left for the settle to animate, in radians
     */
    public record Choice(float yaw, float pitch, double pitchOffset, double residualRoll) {
    }

    /** Whether the search is enabled ({@code -Dcrythst.portal.rollAvoidance}). */
    public static boolean enabled() {
        return Boolean.parseBoolean(System.getProperty("crythst.portal.rollAvoidance", "true"));
    }

    /**
     * Chooses the aim for a crossing.
     *
     * @param sourceYaw   the player's yaw before the crossing, in degrees
     * @param sourcePitch the player's pitch before the crossing, in degrees
     * @param transform   the entry-to-exit transform
     * @return the mapped aim and the roll that is left over; never {@code null}
     */
    public static Choice choose(float sourceYaw, float sourcePitch, PortalTransform transform) {
        final Vector3d portalUp = transform.transformDirection(new Vector3d(0.0, 1.0, 0.0));
        final float[] mapped = mapped(sourceYaw, sourcePitch, transform);
        final Choice baseline = new Choice(mapped[0], mapped[1], 0.0, residual(mapped, portalUp));
        if (!enabled() || baseline.residualRoll() < MIN_RESIDUAL_RADIANS) {
            return baseline;
        }
        double bestScore = score(baseline);
        Choice best = baseline;
        for (int i = 0; i < ATTEMPTS; i++) {
            final double offset = step(i);
            final float pitch = clampPitch(sourcePitch + (float) offset);
            // A candidate that would leave the vertical pitch range is skipped:
            // the search must never push the aim past straight up or down.
            if (Math.abs(pitch - sourcePitch - (float) offset) > 1.0e-4) {
                continue;
            }
            final float[] candidate = mapped(sourceYaw, pitch, transform);
            final Choice choice =
                    new Choice(candidate[0], candidate[1], offset, residual(candidate, portalUp));
            final double candidateScore = score(choice);
            if (candidateScore < bestScore) {
                bestScore = candidateScore;
                best = choice;
            }
        }
        return best;
    }

    /** Portal 2's ladder: ±5, ±10, … ±50 degrees. */
    static double step(int attempt) {
        final double magnitude = STEP_DEGREES * (1 + attempt / 2);
        return attempt % 2 == 0 ? magnitude : -magnitude;
    }

    /** Lower is better: saved roll minus the price of the aim change. */
    private static double score(Choice choice) {
        return Math.toDegrees(choice.residualRoll())
                + TOLERANCE_PER_DEGREE * Math.abs(choice.pitchOffset());
    }

    private static float[] mapped(float yaw, float pitch, PortalTransform transform) {
        return PortalTransform.yawPitch(transform.transformDirection(
                PortalTransform.viewDirection(yaw, pitch)));
    }

    private static float clampPitch(float pitch) {
        return Math.max(-90.0f, Math.min(90.0f, pitch));
    }

    /**
     * The roll the settle would animate for this view: the signed angle from the
     * up vanilla renders with to the up the entry opening carries.
     */
    private static double residual(float[] yawPitch, Vector3dc portalUp) {
        final Vector3d forward = PortalTransform.viewDirection(yawPitch[0], yawPitch[1]);
        final Vector3d upright = uprightUp(forward);
        if (upright == null) {
            return 0.0;
        }
        return Math.abs(PortalViewSettle.rollAngle(forward, upright, portalUp));
    }

    /** World up projected perpendicular to the view, or null when degenerate. */
    private static Vector3d uprightUp(Vector3d forward) {
        final Vector3d up = new Vector3d(WORLD_UP);
        up.fma(-up.dot(forward), forward);
        if (up.lengthSquared() < 1.0e-9) {
            return null;
        }
        return up.normalize();
    }
}
