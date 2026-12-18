package io.mikaple.crythst.client.render.portal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.mikaple.crythst.physics.portal.PortalPlane;
import io.mikaple.crythst.physics.portal.PortalTransform;
import org.joml.Quaterniond;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * The hand-over keeps the camera pose of the last pre-crossing frame and eases it
 * onto the pose vanilla computes over a fixed time, so a crossing is never a
 * one-frame jump and every crossing takes the same visible time.
 */
class PortalViewSettleTest {
    private static final Vector3d WORLD_UP = new Vector3d(0.0, 1.0, 0.0);
    private static final Vector3d FORWARD = new Vector3d(0.0, 0.0, 1.0);
    private static final float HALF_TURN_Y = (float) Math.PI;

    @AfterEach
    void clearSettle() {
        PortalViewSettle.clear();
        System.clearProperty("crythst.portal.settleDuration");
    }

    // ---- roll definition (shared with the roll-avoidance search) ----

    @Test
    void anOpeningThatKeepsWorldUpNeedsNoRoll() {
        assertEquals(0.0, PortalViewSettle.rollAngle(FORWARD, WORLD_UP, WORLD_UP), 1.0e-9);
    }

    @Test
    void aSidewaysUpRollsAQuarterTurnTheShortWay() {
        final double roll = PortalViewSettle.rollAngle(FORWARD, WORLD_UP, new Vector3d(1.0, 0.0, 0.0));

        assertEquals(-Math.PI / 2.0, roll, 1.0e-9);
    }

    @Test
    void anUpsideDownUpRollsAHalfTurn() {
        final double roll = PortalViewSettle.rollAngle(FORWARD, WORLD_UP, new Vector3d(0.0, -1.0, 0.0));

        assertEquals(Math.PI, Math.abs(roll), 1.0e-9);
    }

    @Test
    void worldUpIsNotUsedWhenTheViewIsParallelToIt() {
        assertEquals(0.0, PortalViewSettle.rollAngle(
                new Vector3d(0.0, 1.0, 0.0), WORLD_UP, new Vector3d(0.0, 0.0, -1.0)), 1.0e-9);
    }

    // ---- hand-over ----

    @Test
    void anUnchangedPoseLandsImmediately() {
        final Quaternionf pose = new Quaternionf().rotationY(0.4f);
        PortalViewSettle.start(pose);
        final PortalViewSettle settle = PortalViewSettle.current();

        assertNotNull(settle);
        assertNull(settle.orientation(settle.startNanos(), pose, new Quaternionf()),
                "a crossing that keeps the pose must not blend");
        assertTrue(settle.finished(settle.startNanos()));
    }

    @Test
    void theFirstFrameRendersThePreCrossingPose() {
        final Quaternionf from = new Quaternionf().rotationY(0.2f);
        final Quaternionf vanilla = new Quaternionf().rotationY(0.2f + HALF_TURN_Y);
        PortalViewSettle.start(from);
        final PortalViewSettle settle = PortalViewSettle.current();

        assertNotNull(settle);
        final Quaternionf blended = settle.orientation(settle.startNanos(), vanilla, new Quaternionf());

        assertNotNull(blended, "a real pose change must blend");
        assertEquals(1.0, Math.abs(blended.dot(from)), 1.0e-5,
                "the frame at the crossing must be exactly the pose the camera had");
    }

    @Test
    void theBlendEndsAfterTheConfiguredDuration() {
        System.setProperty("crythst.portal.settleDuration", "100");
        final Quaternionf from = new Quaternionf();
        final Quaternionf vanilla = new Quaternionf().rotationY(HALF_TURN_Y);
        PortalViewSettle.start(from);
        final PortalViewSettle settle = PortalViewSettle.current();
        assertNotNull(settle);
        final long start = settle.startNanos();

        assertNotNull(settle.orientation(start, vanilla, new Quaternionf()));
        assertNotNull(settle.orientation(start + 50_000_000L, vanilla, new Quaternionf()));
        assertEquals(0.5f, settle.progress(start + 50_000_000L), 0.02f);
        assertNull(settle.orientation(start + 100_000_000L, vanilla, new Quaternionf()));
        assertTrue(settle.finished(start + 100_000_000L));
    }

    @Test
    void progressRunsFromZeroToOneWithSmoothstep() {
        final Quaternionf vanilla = new Quaternionf().rotationY(HALF_TURN_Y);
        PortalViewSettle.start(new Quaternionf());
        final PortalViewSettle settle = PortalViewSettle.current();
        assertNotNull(settle);
        final long start = settle.startNanos();

        settle.orientation(start, vanilla, new Quaternionf());
        assertEquals(0.0f, settle.progress(start), 1.0e-6);
        assertEquals(0.5f, settle.progress(start + PortalViewSettle.DEFAULT_DURATION_NANOS / 2), 0.01f);
        assertEquals(1.0f, settle.progress(start + PortalViewSettle.DEFAULT_DURATION_NANOS), 1.0e-6);
    }

    @Test
    void theBlendTakesTheShortWayRound() {
        // 350 degrees is a 10 degree turn the other way; the blend must not take
        // the long road through 350 degrees.
        final Quaternionf vanilla = new Quaternionf().rotationY((float) Math.toRadians(350.0));
        PortalViewSettle.start(new Quaternionf());
        final PortalViewSettle settle = PortalViewSettle.current();
        assertNotNull(settle);
        final long start = settle.startNanos();

        // Seed with the first frame so the angle and the duration are known.
        assertNotNull(settle.orientation(start, vanilla, new Quaternionf()));
        assertEquals(Math.toRadians(10.0), settle.angle(), 1.0e-4);
        final Quaternionf blended = settle.orientation(
                start + PortalViewSettle.DEFAULT_DURATION_NANOS / 2, vanilla, new Quaternionf());

        assertNotNull(blended);
        assertEquals(Math.toRadians(5.0), PortalViewSettle.angleBetween(blended, new Quaternionf()), 1.0e-3);
        assertEquals(PortalViewSettle.angleBetween(blended, vanilla),
                PortalViewSettle.angleBetween(blended, new Quaternionf()), 1.0e-3,
                "half way must be equally far from both poses");
    }

    @Test
    void angleBetweenMeasuresAQuarterTurn() {
        final Quaternionf a = new Quaternionf();
        final Quaternionf b = new Quaternionf().rotationY((float) (Math.PI / 2.0));

        assertEquals(Math.PI / 2.0, PortalViewSettle.angleBetween(a, b), 1.0e-4);
    }

    @Test
    void theDurationCanBeOverridden() {
        System.setProperty("crythst.portal.settleDuration", "120");

        assertEquals(120_000_000L, PortalViewSettle.durationNanos());
    }

    @Test
    void anInvalidDurationFallsBackToTheDefault() {
        System.setProperty("crythst.portal.settleDuration", "-4");

        assertEquals(PortalViewSettle.DEFAULT_DURATION_NANOS, PortalViewSettle.durationNanos());
    }

    @Test
    void theHandOverStartsAtTheMappedPreCrossingPose() {
        final PortalTransform transform = wallToFloor();
        final Quaternionf before = new Quaternionf();
        PortalViewSettle.remember(before);

        PortalViewSettle.startAtExit(transform);
        final PortalViewSettle settle = PortalViewSettle.current();

        assertNotNull(settle);
        final Quaterniond mapped = transform.transformRotation(new Quaterniond(before));
        final Quaternionf expected = new Quaternionf(
                (float) mapped.x, (float) mapped.y, (float) mapped.z, (float) mapped.w);
        assertEquals(1.0, Math.abs(settle.from().dot(expected)), 1.0e-5,
                "the start pose must be the one the opening was rendered from");
        assertTrue(Math.abs(settle.from().dot(before)) < 0.99,
                "the unmapped entry pose would rotate the camera away from the opening");
    }

    @Test
    void clearingForgetsTheRememberedPose() {
        PortalViewSettle.remember(new Quaternionf().rotationY(0.7f));
        PortalViewSettle.clear();

        PortalViewSettle.startAtExit(wallToFloor());

        assertNull(PortalViewSettle.current(), "without a remembered pose there is nothing to blend");
    }

    private static PortalTransform wallToFloor() {
        final PortalPlane wall = new PortalPlane(
                new Vector3d(0.0, 64.0, 0.0), new Vector3d(0.0, 0.0, 1.0),
                new Vector3d(1.0, 0.0, 0.0), 2.0, 3.0);
        final PortalPlane floor = new PortalPlane(
                new Vector3d(8.0, 60.0, 0.0), new Vector3d(0.0, 1.0, 0.0),
                new Vector3d(1.0, 0.0, 0.0), 2.0, 3.0);
        return PortalTransform.between(wall, floor);
    }
}
