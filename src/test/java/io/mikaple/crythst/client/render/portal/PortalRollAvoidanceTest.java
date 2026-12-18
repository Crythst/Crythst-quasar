package io.mikaple.crythst.client.render.portal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.mikaple.crythst.physics.portal.PortalPlane;
import io.mikaple.crythst.physics.portal.PortalTransform;
import org.joml.Vector3d;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * The roll-avoidance search picks an equivalent aim that leaves less roll to
 * animate, never makes the roll worse, and stays on Portal 2's pitch ladder.
 */
class PortalRollAvoidanceTest {
    private static final double EPSILON = 1.0e-9;

    @AfterEach
    void clearProperty() {
        System.clearProperty("crythst.portal.rollAvoidance");
    }

    @Test
    void aSameOrientationCrossingNeedsNoAdjustment() {
        final PortalTransform transform = wallToWall();

        for (int yaw = -180; yaw <= 180; yaw += 45) {
            for (int pitch = -60; pitch <= 60; pitch += 30) {
                final PortalRollAvoidance.Choice choice =
                        PortalRollAvoidance.choose(yaw, pitch, transform);
                assertEquals(0.0, choice.pitchOffset(), EPSILON,
                        "pitch " + pitch + " yaw " + yaw + " must not be adjusted");
                assertTrue(choice.residualRoll() < Math.toRadians(1.0));
            }
        }
    }

    @Test
    void theSearchNeverMakesTheRollWorse() {
        final PortalTransform transform = wallToFloor();

        for (int yaw = -180; yaw <= 180; yaw += 15) {
            for (int pitch = -60; pitch <= 60; pitch += 30) {
                final double baseline = baseline(transform, yaw, pitch).residualRoll();
                final PortalRollAvoidance.Choice choice =
                        PortalRollAvoidance.choose(yaw, pitch, transform);
                assertTrue(choice.residualRoll() <= baseline + EPSILON,
                        "yaw " + yaw + " pitch " + pitch + ": "
                                + choice.residualRoll() + " > " + baseline);
            }
        }
    }

    @Test
    void aWallToFloorCrossingFindsALessRolledAim() {
        final PortalTransform transform = wallToFloor();
        boolean improved = false;

        for (int yaw = -180; yaw <= 180; yaw += 15) {
            final double baseline = baseline(transform, yaw, 0.0f).residualRoll();
            final PortalRollAvoidance.Choice choice = PortalRollAvoidance.choose(yaw, 0.0f, transform);
            if (choice.residualRoll() < baseline - EPSILON) {
                improved = true;
                assertTrue(choice.residualRoll() < baseline);
            }
        }
        assertTrue(improved, "the search must find at least one less rolled aim");
    }

    @Test
    void adjustmentsStayOnTheFiveDegreeLadder() {
        final PortalTransform transform = wallToFloor();

        for (int yaw = -180; yaw <= 180; yaw += 15) {
            for (int pitch = -60; pitch <= 60; pitch += 20) {
                final double offset = PortalRollAvoidance.choose(yaw, pitch, transform).pitchOffset();
                assertEquals(0.0, offset % 5.0, EPSILON, "offset " + offset + " is off the ladder");
                assertTrue(Math.abs(offset) <= 50.0, "offset " + offset + " exceeds the ladder");
            }
        }
    }

    @Test
    void pitchNeverLeavesTheVerticalRange() {
        final PortalTransform transform = wallToFloor();

        for (int yaw = -180; yaw <= 180; yaw += 45) {
            for (float pitch : new float[]{-90.0f, -89.0f, 89.0f, 90.0f}) {
                final PortalRollAvoidance.Choice choice =
                        PortalRollAvoidance.choose(yaw, pitch, transform);
                assertTrue(choice.pitch() >= -90.0f && choice.pitch() <= 90.0f,
                        "pitch " + choice.pitch() + " left the vertical range");
            }
        }
    }

    @Test
    void theChosenAimIsTheMappedAdjustedAim() {
        final PortalTransform transform = wallToFloor();
        final float yaw = 90.0f;
        final float pitch = 10.0f;
        final PortalRollAvoidance.Choice choice = PortalRollAvoidance.choose(yaw, pitch, transform);
        final float adjusted = Math.max(-90.0f, Math.min(90.0f, pitch + (float) choice.pitchOffset()));
        final float[] expected = PortalTransform.yawPitch(transform.transformDirection(
                PortalTransform.viewDirection(yaw, adjusted)));

        assertEquals(expected[0], choice.yaw(), 1.0e-5);
        assertEquals(expected[1], choice.pitch(), 1.0e-5);
    }

    @Test
    void disablingKeepsTheRawAim() {
        System.setProperty("crythst.portal.rollAvoidance", "false");
        final PortalTransform transform = wallToFloor();
        final PortalRollAvoidance.Choice choice = PortalRollAvoidance.choose(75.0f, 20.0f, transform);
        final PortalRollAvoidance.Choice raw = baseline(transform, 75.0f, 20.0f);

        assertEquals(0.0, choice.pitchOffset(), EPSILON);
        assertEquals(raw.pitch(), choice.pitch(), 1.0e-6);
        assertEquals(raw.yaw(), choice.yaw(), 1.0e-6);
    }

    @Test
    void theChoiceIsDeterministic() {
        final PortalTransform transform = wallToFloor();
        final PortalRollAvoidance.Choice first = PortalRollAvoidance.choose(33.0f, -12.0f, transform);
        final PortalRollAvoidance.Choice second = PortalRollAvoidance.choose(33.0f, -12.0f, transform);

        assertNotNull(first);
        assertEquals(first.yaw(), second.yaw(), 0.0f);
        assertEquals(first.pitch(), second.pitch(), 0.0f);
        assertEquals(first.pitchOffset(), second.pitchOffset(), 0.0);
        assertEquals(first.residualRoll(), second.residualRoll(), 0.0);
    }

    /** The same choice with the search disabled: the raw transformed aim. */
    private static PortalRollAvoidance.Choice baseline(PortalTransform transform, float yaw, float pitch) {
        System.setProperty("crythst.portal.rollAvoidance", "false");
        try {
            return PortalRollAvoidance.choose(yaw, pitch, transform);
        } finally {
            System.clearProperty("crythst.portal.rollAvoidance");
        }
    }

    private static PortalTransform wallToWall() {
        final PortalPlane first = new PortalPlane(
                new Vector3d(0.0, 64.0, 0.0), new Vector3d(0.0, 0.0, 1.0),
                new Vector3d(1.0, 0.0, 0.0), 2.0, 3.0);
        final PortalPlane second = new PortalPlane(
                new Vector3d(8.0, 64.0, 0.0), new Vector3d(0.0, 0.0, 1.0),
                new Vector3d(1.0, 0.0, 0.0), 2.0, 3.0);
        return PortalTransform.between(first, second);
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
