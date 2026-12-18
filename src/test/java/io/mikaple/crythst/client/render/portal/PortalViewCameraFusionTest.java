package io.mikaple.crythst.client.render.portal;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.mikaple.crythst.physics.portal.PortalPlane;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

/**
 * The frame that fills the screen with the opening must be rendered with the
 * same projection as the first frame after the crossing, or the picture shifts
 * when the player steps through.
 */
class PortalViewCameraFusionTest {
    private static final PortalPlane WALL =
            new PortalPlane(new Vector3d(0.0, 64.0, 0.0), new Vector3d(0.0, 0.0, 1.0),
                    new Vector3d(1.0, 0.0, 0.0), 2.0, 3.0);

    @Test
    void anEyeOnThePlaneUsesTheMainProjection() {
        assertTrue(PortalViewCamera.fuseWithMainProjection(new Vector3d(0.3, 64.5, 0.0), WALL));
    }

    @Test
    void anEyeJustPastThePlaneStillFuses() {
        assertTrue(PortalViewCamera.fuseWithMainProjection(new Vector3d(0.0, 64.0, 0.05), WALL));
        assertTrue(PortalViewCamera.fuseWithMainProjection(new Vector3d(0.0, 64.0, -0.05), WALL));
    }

    @Test
    void anEyeFurtherBackKeepsTheObliqueClip() {
        assertFalse(PortalViewCamera.fuseWithMainProjection(new Vector3d(0.0, 64.0, 0.5), WALL));
    }

    @Test
    void missingInputsDoNotFuse() {
        assertFalse(PortalViewCamera.fuseWithMainProjection(null, WALL));
        assertFalse(PortalViewCamera.fuseWithMainProjection(new Vector3d(), null));
    }
}
