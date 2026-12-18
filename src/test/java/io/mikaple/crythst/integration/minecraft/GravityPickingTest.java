package io.mikaple.crythst.integration.minecraft;

import io.mikaple.crythst.integration.minecraft.player.PlayerRenderFrame;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Pure geometry tests for client picking under directional gravity.
 *
 * <p>Vanilla builds a picking ray from {@code eye = feet + (0, eyeHeight, 0)}
 * along the view vector. The rendered camera instead uses {@code Q} about the
 * player's feet. Picking is correct only when both the origin and the direction
 * are rotated by the same {@code Q}; mixing a rotated direction with a world-up
 * origin makes the crosshair point at a different block even when the camera
 * looks right.</p>
 */
class GravityPickingTest {
    private static final Vector3d WORLD_UP = new Vector3d(0.0, 1.0, 0.0);
    private static final double EPS = 1.0e-9;
    private static final double EYE_HEIGHT = 1.62;

    @Test
    void gravityEyeUsesTheSameRotationAsTheCamera() {
        final Vector3d feet = new Vector3d(10.0, 64.0, -3.0);
        final Vector3d up = new Vector3d(0.0, 0.0, -1.0);
        final Quaterniond rotation = PlayerGravity.rotationForUp(up);

        final Vector3d eye = PlayerRenderFrame.eye(feet, rotation, EYE_HEIGHT);

        assertVectorEquals(new Vector3d(feet).add(
                        rotation.transform(new Vector3d(0.0, EYE_HEIGHT, 0.0))),
                eye, "eye must be feet + Q * (0, eyeHeight, 0)");
        assertVectorEquals(new Vector3d(10.0, 64.0, -3.0 - EYE_HEIGHT), eye,
                "gravity up -Z must put the eye below/beside the vanilla eye");
    }

    @Test
    void gravityEyePreservesTheVanillaEyeDistanceFromFeet() {
        final Vector3d feet = new Vector3d(-4.0, 70.0, 9.0);
        final Vector3d[] ups = {
                new Vector3d(0.0, 0.0, -1.0),
                new Vector3d(1.0, 0.0, 0.0),
                new Vector3d(0.3, 0.4, 0.8660254037844386).normalize()
        };
        for (Vector3d up : ups) {
            final Quaterniond rotation = PlayerGravity.rotationForUp(up);
            final Vector3d eye = PlayerRenderFrame.eye(feet, rotation, EYE_HEIGHT);
            assertEquals(EYE_HEIGHT, new Vector3d(eye).sub(feet).length(), EPS,
                    "Q is rigid, so the eye height must not change for up=" + up);
        }
    }

    @Test
    void partialTickLookIsRotatedLikeTheRenderedView() {
        // This is the value Entity.getViewVector(partialTicks) returns for a
        // player whose rotation is being interpolated this frame.
        final Vector3d vanillaLook = calculateViewVector(22.5F, 143.0F).normalize();
        final Vector3d down = new Vector3d(1.0, 0.0, 0.0);
        final Quaterniond rotation = PlayerGravity.rotationForUp(new Vector3d(down).negate());

        final Vector3d actual = PlayerGravity.lookDirection(vanillaLook, down);
        final Vector3d expected = rotation.transform(new Vector3d(vanillaLook));

        assertVectorEquals(expected, actual,
                "partial-tick view input must be rotated by the same Q as the camera");
        assertEquals(1.0, actual.length(), EPS,
                "gravity-frame picking direction must stay normalized");
    }

    @Test
    void vanillaGravityLeavesOriginAndDirectionUnchanged() {
        final Vector3d feet = new Vector3d(2.0, 65.0, 7.0);
        final Vector3d vanillaLook = calculateViewVector(-15.0F, 40.0F).normalize();

        final Quaterniond identity = PlayerGravity.rotationForUp(WORLD_UP);
        final Vector3d eye = PlayerRenderFrame.eye(feet, identity, EYE_HEIGHT);
        final Vector3d look = PlayerGravity.lookDirection(
                vanillaLook, new Vector3d(0.0, -1.0, 0.0));

        assertVectorEquals(new Vector3d(feet).add(0.0, EYE_HEIGHT, 0.0), eye,
                "identity Q must leave the vanilla eye untouched");
        assertVectorEquals(vanillaLook, look,
                "vanilla down must not rotate the look direction");
    }

    @Test
    void pickingRayIsTheVanillaRayRotatedAboutTheFeet() {
        final Vector3d feet = new Vector3d(12.0, 64.0, -7.0);
        final double range = 4.5;
        final Vector3d vanillaLook = calculateViewVector(31.0F, -78.0F).normalize();
        final Vector3d vanillaEye = new Vector3d(feet).add(0.0, EYE_HEIGHT, 0.0);
        final Vector3d vanillaEnd = new Vector3d(vanillaEye)
                .fma(range, vanillaLook);

        final Vector3d[] downs = {
                new Vector3d(0.0, 0.0, -1.0),
                new Vector3d(1.0, 0.0, 0.0),
                new Vector3d(-0.3, 0.4, 0.8660254037844386).normalize()
        };
        for (Vector3d down : downs) {
            final Quaterniond rotation = PlayerGravity.rotationForUp(
                    new Vector3d(down).negate());
            final Vector3d gravityEye = PlayerRenderFrame.eye(feet, rotation, EYE_HEIGHT);
            final Vector3d gravityLook = PlayerGravity.lookDirection(vanillaLook, down);
            final Vector3d gravityEnd = new Vector3d(gravityEye).fma(range, gravityLook);
            final Vector3d expectedEnd = PlayerRenderFrame.rotateAboutAnchor(
                    rotation, feet, vanillaEnd);

            assertVectorEquals(expectedEnd, gravityEnd,
                    "origin plus rotated direction must reproduce the rigidly "
                            + "rotated vanilla ray for down=" + down);
        }
    }

    /** Vanilla {@code Entity.calculateViewVector} without touching the class. */
    private static Vector3d calculateViewVector(float xRot, float yRot) {
        final float realXRot = xRot * (float) (Math.PI / 180.0);
        final float realYRot = -yRot * (float) (Math.PI / 180.0);
        final float yCos = (float) Math.cos(realYRot);
        final float ySin = (float) Math.sin(realYRot);
        final float xCos = (float) Math.cos(realXRot);
        final float xSin = (float) Math.sin(realXRot);
        return new Vector3d(ySin * xCos, -xSin, yCos * xCos);
    }

    private static void assertVectorEquals(Vector3d expected, Vector3d actual, String message) {
        assertEquals(expected.x, actual.x, EPS, message + " (x)");
        assertEquals(expected.y, actual.y, EPS, message + " (y)");
        assertEquals(expected.z, actual.z, EPS, message + " (z)");
    }
}
