package io.mikaple.crythst.client.render.portal;

import io.mikaple.crythst.physics.portal.PortalPlane;
import io.mikaple.crythst.physics.portal.PortalTransform;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PortalViewTransitionTest {

    @Test
    void slerpTakesTheShortArcAcrossTheQuaternionDoubleCover() {
        final Quaternionf from = new Quaternionf();
        final Quaternionf to = new Quaternionf().rotationY((float) Math.toRadians(300.0));
        final Quaternionf middle = PortalViewTransition.shortestSlerp(from, to, 0.5f);
        final Quaternionf expected = new Quaternionf().rotationY((float) Math.toRadians(-30.0));

        assertEquals(1.0, Math.abs(middle.dot(expected)), 1.0e-4,
                "300 degrees must be interpolated as -60 degrees, not +300");
    }

    @Test
    void startOrientationIsMappedThroughThePortalFirst() {
        final PortalPlane entry = new PortalPlane(
                new Vector3d(0.0, 0.0, 0.0),
                new Vector3d(0.0, 0.0, 1.0),
                new Vector3d(1.0, 0.0, 0.0),
                2.0, 3.0);
        final PortalPlane exit = new PortalPlane(
                new Vector3d(10.0, 0.0, 0.0),
                new Vector3d(1.0, 0.0, 0.0),
                new Vector3d(0.0, 0.0, -1.0),
                2.0, 3.0);

        final Quaternionf mapped = PortalViewTransition.mapThroughPortal(
                PortalTransform.between(entry, exit), new Quaternionf());
        final Quaternionf expected = new Quaternionf().rotationY((float) (Math.PI * 0.5));

        assertEquals(1.0, Math.abs(mapped.dot(expected)), 1.0e-4,
                "the entry camera must be rotated by the portal before blending");
    }

    @Test
    void negativeQuaternionRepresentationUsesTheSmallRotation() {
        final Quaternionf from = new Quaternionf();
        final Quaternionf source = new Quaternionf().rotationY((float) Math.toRadians(30.0));
        final Quaternionf to = new Quaternionf(
                -source.x, -source.y, -source.z, -source.w);
        final Quaternionf middle = PortalViewTransition.shortestSlerp(from, to, 0.5f);
        final Quaternionf expected = new Quaternionf().rotationY((float) Math.toRadians(15.0));

        assertEquals(1.0, Math.abs(middle.dot(expected)), 1.0e-4);
    }

    @Test
    void slerpAcrossTheYawWrapTakesTheTwoDegreeArc() {
        final Quaternionf from = new Quaternionf().rotationY((float) Math.toRadians(179.0));
        final Quaternionf to = new Quaternionf().rotationY((float) Math.toRadians(-179.0));
        final Quaternionf middle = PortalViewTransition.shortestSlerp(from, to, 0.5f);
        final Quaternionf expected = new Quaternionf().rotationY((float) Math.toRadians(180.0));

        assertEquals(1.0, Math.abs(middle.dot(expected)), 1.0e-4,
                "179 -> -179 is a 2 degree turn across the yaw wrap, not 358 degrees");
    }

    @Test
    void nearlyAntipodalQuaternionsStayOnTheShortArc() {
        final Quaternionf from = new Quaternionf();
        final float angle = (float) Math.toRadians(179.9);
        final Quaternionf to = new Quaternionf().rotationY(angle);
        final Quaternionf middle = PortalViewTransition.shortestSlerp(from, to, 0.5f);
        final Quaternionf expected = new Quaternionf().rotationY(angle * 0.5f);

        assertEquals(1.0, Math.abs(middle.dot(expected)), 1.0e-4);
        assertUnit(middle);
    }

    @Test
    void exactAntipodalQuaternionUsesTheDeterministicFallback() {
        final Quaternionf from = new Quaternionf();
        final Quaternionf to = new Quaternionf().rotationY((float) Math.PI);
        final Quaternionf first = PortalViewTransition.shortestSlerp(from, to, 0.5f);
        final Quaternionf second = PortalViewTransition.shortestSlerp(from, to, 0.5f);

        assertEquals(first.x, second.x, 0.0f);
        assertEquals(first.y, second.y, 0.0f);
        assertEquals(first.z, second.z, 0.0f);
        assertEquals(first.w, second.w, 0.0f);
        assertUnit(first);
        assertEquals(Math.toRadians(90.0), angleBetween(from, first), 1.0e-3);
        assertEquals(Math.toRadians(90.0), angleBetween(first, to), 1.0e-3);
    }

    @Test
    void nearestYawKeepsOldPoseOnTheSameTurn() {
        assertEquals(190.0f, PortalViewTransition.nearestYaw(170.0f, -170.0f), 1.0e-4f);
        assertEquals(-190.0f, PortalViewTransition.nearestYaw(-170.0f, 170.0f), 1.0e-4f);
        assertEquals(-179.0f, PortalViewTransition.nearestYaw(-179.0f, 181.0f), 1.0e-4f);
        assertEquals(180.5f, PortalViewTransition.nearestYaw(179.0f, -179.5f), 1.0e-4f);
    }

    private static void assertUnit(Quaternionf value) {
        assertEquals(1.0f, value.lengthSquared(), 1.0e-5f);
        assertTrue(Float.isFinite(value.x) && Float.isFinite(value.y)
                && Float.isFinite(value.z) && Float.isFinite(value.w));
    }

    private static double angleBetween(Quaternionf first, Quaternionf second) {
        final double dot = Math.min(1.0, Math.abs(first.dot(second)));
        return 2.0 * Math.acos(dot);
    }
}
