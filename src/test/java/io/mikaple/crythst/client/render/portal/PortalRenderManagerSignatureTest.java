package io.mikaple.crythst.client.render.portal;

import io.mikaple.crythst.physics.portal.PortalPlane;
import io.mikaple.crythst.physics.portal.PortalShape;
import io.mikaple.crythst.physics.portal.PortalSnapshot;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import org.joml.Vector2d;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PortalRenderManagerSignatureTest {
    private static final ResourceKey<Level> OVERWORLD = ResourceKey.create(
            Registries.DIMENSION, Identifier.fromNamespaceAndPath("minecraft", "overworld"));
    private static final UUID PORTAL_ID =
            UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID LINK_ID =
            UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final String NAME = "gate";

    @Test
    void signatureIncludesPlaneRightAndUpBasis() {
        final PortalPlane first = new PortalPlane(new Vector3d(0.0, 64.0, 0.0),
                new Vector3d(0.0, 0.0, 1.0), new Vector3d(1.0, 0.0, 0.0), 2.0, 3.0);
        final PortalPlane rotatedBasis = new PortalPlane(new Vector3d(0.0, 64.0, 0.0),
                new Vector3d(0.0, 0.0, 1.0), new Vector3d(0.0, 1.0, 0.0), 2.0, 3.0);
        final PortalSnapshot a = snapshot(first, PortalShape.rectangle(first), LINK_ID, null);
        final PortalSnapshot b = snapshot(rotatedBasis,
                PortalShape.rectangle(rotatedBasis), LINK_ID, null);

        assertNotEquals(PortalRenderManager.portalSignature(List.of(a)),
                PortalRenderManager.portalSignature(List.of(b)),
                "orientation around the normal must invalidate the cache");
    }

    @Test
    void signatureIncludesPortalShapeOutline() {
        final PortalPlane plane = plane();
        final PortalSnapshot rectangle = snapshot(plane, PortalShape.rectangle(plane), null, null);
        final PortalShape triangle = PortalShape.polygon(plane, List.of(
                new Vector2d(-1.0, -1.5), new Vector2d(1.0, -1.5), new Vector2d(0.0, 1.5)));
        final PortalSnapshot polygon = snapshot(plane, triangle, null, null);

        assertNotEquals(PortalRenderManager.portalSignature(List.of(rectangle)),
                PortalRenderManager.portalSignature(List.of(polygon)));
    }

    @Test
    void signatureIncludesLinkedPortalId() {
        final PortalPlane plane = plane();
        final PortalSnapshot unlinked = snapshot(plane, PortalShape.rectangle(plane), null, null);
        final PortalSnapshot linked = snapshot(plane, PortalShape.rectangle(plane), LINK_ID, null);

        assertNotEquals(PortalRenderManager.portalSignature(List.of(unlinked)),
                PortalRenderManager.portalSignature(List.of(linked)));
    }

    @Test
    void signatureIncludesDestinationShape() {
        final PortalPlane plane = plane();
        final PortalPlane destination = new PortalPlane(new Vector3d(10.0, 64.0, 0.0),
                new Vector3d(0.0, 0.0, 1.0), new Vector3d(1.0, 0.0, 0.0), 2.0, 3.0);
        final PortalSnapshot rectangle = snapshot(plane, PortalShape.rectangle(plane),
                LINK_ID, PortalShape.rectangle(destination));
        final PortalShape triangle = PortalShape.polygon(destination, List.of(
                new Vector2d(-1.0, -1.5), new Vector2d(1.0, -1.5), new Vector2d(0.0, 1.5)));
        final PortalSnapshot polygon = snapshot(plane, PortalShape.rectangle(plane),
                LINK_ID, triangle);

        assertNotEquals(PortalRenderManager.portalSignature(List.of(rectangle)),
                PortalRenderManager.portalSignature(List.of(polygon)));
    }

    @Test
    void signatureIsStableForEquivalentValues() {
        final PortalPlane plane = plane();
        final PortalSnapshot first = snapshot(plane, PortalShape.rectangle(plane), LINK_ID, null);
        final PortalPlane copy = new PortalPlane(new Vector3d(0.0, 64.0, 0.0),
                new Vector3d(0.0, 0.0, 1.0), new Vector3d(1.0, 0.0, 0.0), 2.0, 3.0);
        final PortalSnapshot second = snapshot(copy, PortalShape.rectangle(copy), LINK_ID, null);

        assertEquals(PortalRenderManager.portalSignature(List.of(first)),
                PortalRenderManager.portalSignature(List.of(second)));
    }

    @Test
    void cachedViewKeyRejectsMovedPortalCameraOrRevision() {
        final PortalPlane plane = plane();
        final PortalSnapshot portal = snapshot(plane, PortalShape.rectangle(plane), LINK_ID, null);
        final PortalViewCacheKey key = PortalViewCacheKey.of(
                portal, 1.0, 65.0, 3.0, 10.0f, -5.0f, 7L);

        assertTrue(key.matches(portal, 1.0, 65.0, 3.0, 10.0f, -5.0f, 7L));
        assertFalse(key.matches(portal, 1.5, 65.0, 3.0, 10.0f, -5.0f, 7L),
                "camera translation change must invalidate");
        assertFalse(key.matches(portal, 1.0, 65.0, 3.0, 11.0f, -5.0f, 7L),
                "camera rotation change must invalidate");
        assertFalse(key.matches(portal, 1.0, 65.0, 3.0, 10.0f, -5.0f, 8L),
                "portal revision change must invalidate");

        final PortalPlane movedPlane = new PortalPlane(new Vector3d(0.0, 64.5, 0.0),
                new Vector3d(0.0, 0.0, 1.0), new Vector3d(1.0, 0.0, 0.0), 2.0, 3.0);
        final PortalSnapshot moved = snapshot(movedPlane,
                PortalShape.rectangle(movedPlane), LINK_ID, null);
        assertFalse(key.matches(moved, 1.0, 65.0, 3.0, 10.0f, -5.0f, 7L),
                "a moved portal plane must invalidate");
    }

    private static PortalPlane plane() {
        return new PortalPlane(new Vector3d(0.0, 64.0, 0.0),
                new Vector3d(0.0, 0.0, 1.0), new Vector3d(1.0, 0.0, 0.0), 2.0, 3.0);
    }

    private static PortalSnapshot snapshot(PortalPlane plane, PortalShape shape,
                                           UUID linkedId, PortalShape destinationShape) {
        return new PortalSnapshot(PORTAL_ID, NAME, OVERWORLD, plane, shape, linkedId,
                linkedId == null ? null : plane, destinationShape, linkedId == null ? null : OVERWORLD,
                null, null);
    }
}
