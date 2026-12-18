package io.mikaple.crythst.client.render.portal;

import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.world.phys.AABB;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pure frustum math for the camera gravity frame. A frustum built from the
 * gravity-composed view and the gravity-rotated camera position must see the
 * same world as the rendered camera; reusing either the vanilla view or the
 * vanilla position culls points that are actually on screen.
 */
class GravityCameraCullingTest {

    @Test
    void gravityFrameFrustumUsesBothTheRotatedViewAndPosition() {
        final Quaternionf gravity = new Quaternionf().rotationX((float) (Math.PI * 0.5));
        final Matrix4f projection = new Matrix4f().perspective(
                (float) Math.toRadians(70.0), 16.0f / 9.0f, 0.05f, 256.0f, true);

        // World up rotates from +Y to +Z. The eye offset (0, 1.62, 0) becomes
        // (0, 0, 1.62), and the view direction rotates from -Z to +Y.
        final Frustum gravityFrustum = new Frustum(
                new Matrix4f().rotation(gravity.conjugate(new Quaternionf())), projection);
        gravityFrustum.prepare(0.0, 0.0, 1.62);

        final AABB inFrontOfGravityCamera = new AABB(
                -0.1, 4.9, 1.52,
                0.1, 5.1, 1.72);
        assertTrue(gravityFrustum.isVisible(inFrontOfGravityCamera),
                "a point along gravity-frame forward must not be culled");

        // The stale vanilla view at the same rotated position looks toward -Z,
        // so the same point is behind it.
        final Frustum staleRotation = new Frustum(new Matrix4f(), projection);
        staleRotation.prepare(0.0, 0.0, 1.62);
        assertFalse(staleRotation.isVisible(inFrontOfGravityCamera));

        // With the correct gravity view but the stale vanilla eye position,
        // a point between the two eyes is behind the camera even though it is
        // in front of the rotated eye. The rebuilt frustum must use the
        // rotated position as well as the rotated view.
        final Frustum stalePosition = new Frustum(
                new Matrix4f().rotation(gravity.conjugate(new Quaternionf())), projection);
        stalePosition.prepare(0.0, 1.62, 0.0);
        final AABB betweenTheTwoEyes = new AABB(
                -0.1, 0.9, 1.52,
                0.1, 1.1, 1.72);
        assertTrue(gravityFrustum.isVisible(betweenTheTwoEyes));
        assertFalse(stalePosition.isVisible(betweenTheTwoEyes));
    }
}
