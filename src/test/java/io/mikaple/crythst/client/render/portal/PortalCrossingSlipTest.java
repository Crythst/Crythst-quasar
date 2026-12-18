package io.mikaple.crythst.client.render.portal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.mikaple.crythst.physics.portal.PortalCrossing;
import io.mikaple.crythst.physics.portal.PortalPlane;
import io.mikaple.crythst.physics.portal.PortalSnapshot;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.Level;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

/**
 * The frame-level fallback that finishes a crossing the segment test missed, and
 * the rule that a vertical exit's orientation change is still handed over.
 */
class PortalCrossingSlipTest {
    @Test
    void anEyeJustPastThePlaneStillCrosses() {
        final PortalSnapshot portal = wallPortal();
        // Previous sample 0.2 in front (+Z is the front side), current 0.2 behind.
        final PortalCrossing.Crossing crossing = PortalCrossingController.slippedThrough(
                portal, new Vector3d(0.0, 64.0, 0.2), new Vector3d(0.0, 64.0, -0.2));

        assertNotNull(crossing);
        assertTrue(crossing.inside());
        assertTrue(!crossing.alongPositiveDirection(), "travel goes from +Z to -Z");
    }

    @Test
    void anEyePastThePlaneOutsideTheOpeningIsNotACrossing() {
        final PortalSnapshot portal = wallPortal();
        // Same slip, but three blocks to the side of the 2x3 opening.
        final PortalCrossing.Crossing crossing = PortalCrossingController.slippedThrough(
                portal, new Vector3d(3.0, 64.0, 0.2), new Vector3d(3.0, 64.0, -0.2));

        assertNull(crossing);
    }

    @Test
    void anEyeStillInFrontIsNotACrossing() {
        final PortalSnapshot portal = wallPortal();

        assertNull(PortalCrossingController.slippedThrough(
                portal, new Vector3d(0.0, 64.0, 0.5), new Vector3d(0.0, 64.0, 0.1)));
    }

    @Test
    void aReturnCrossingReportsTheOppositeDirection() {
        final PortalSnapshot portal = wallPortal();
        final PortalCrossing.Crossing crossing = PortalCrossingController.slippedThrough(
                portal, new Vector3d(0.0, 64.0, -0.2), new Vector3d(0.0, 64.0, 0.2));

        assertNotNull(crossing);
        assertTrue(crossing.alongPositiveDirection());
    }

    @Test
    void aVerticalExitStillHandsOverItsQuarterTurn() {
        PortalViewSettle.clear();
        // Looking straight down out of a ceiling portal. Vanilla's up is
        // horizontal there (derived from the yaw), so the pose vanilla computes
        // differs from the pre-crossing pose by a quarter turn: it must be
        // blended, never cut.
        final Vector3d down = new Vector3d(0.0, -1.0, 0.0);
        final double roll = PortalViewSettle.rollAngle(
                down, new Vector3d(1.0, 0.0, 0.0), new Vector3d(0.0, 0.0, -1.0));
        assertEquals(Math.PI / 2.0, Math.abs(roll), 1.0e-9,
                "the vertical exit implies a quarter turn");
        final Quaternionf after = new Quaternionf().rotationAxis(
                (float) roll, 0.0f, -1.0f, 0.0f);
        PortalViewSettle.start(new Quaternionf());
        final PortalViewSettle settle = PortalViewSettle.current();

        assertNotNull(settle, "a vertical exit must still blend");
        assertNotNull(settle.orientation(settle.startNanos(), after, new Quaternionf()));
        assertEquals(Math.PI / 2.0, Math.abs(settle.angle()), 1.0e-4);
        PortalViewSettle.clear();
    }

    private static PortalSnapshot wallPortal() {
        final PortalPlane plane = new PortalPlane(
                new Vector3d(0.0, 64.0, 0.0), new Vector3d(0.0, 0.0, 1.0),
                new Vector3d(1.0, 0.0, 0.0), 2.0, 3.0);
        return PortalSnapshot.rectangular(
                java.util.UUID.fromString("00000000-0000-0000-0000-000000000001"),
                "gate", key("overworld"), plane, null, null, null);
    }

    private static ResourceKey<Level> key(String path) {
        return ResourceKey.create(Registries.DIMENSION,
                Identifier.fromNamespaceAndPath("minecraft", path));
    }
}
