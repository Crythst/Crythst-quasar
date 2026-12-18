package io.mikaple.crythst.client.render.portal;

import io.mikaple.crythst.physics.portal.PortalAnchor;
import io.mikaple.crythst.physics.portal.PortalPlane;
import io.mikaple.crythst.physics.portal.PortalShape;
import io.mikaple.crythst.physics.portal.PortalSnapshot;
import org.joml.Vector2dc;
import org.joml.Vector3dc;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Validation key for a cached portal destination extraction.
 *
 * <p>The cached {@code LevelRenderState} was extracted for one portal snapshot,
 * one portal-cache revision and one main-camera pose. Reusing it after any of
 * those changed would draw a stale destination world inside a moved opening or
 * from the old camera, so {@link #matches} must be checked before reuse.</p>
 */
record PortalViewCacheKey(
        UUID portalId,
        UUID linkedPortalId,
        PortalPlane plane,
        PortalShape shape,
        PortalPlane destinationPlane,
        PortalShape destinationShape,
        PortalAnchor anchor,
        PortalAnchor destinationAnchor,
        double cameraX,
        double cameraY,
        double cameraZ,
        float cameraYaw,
        float cameraPitch,
        long revision) {

    static PortalViewCacheKey of(PortalSnapshot portal, double cameraX, double cameraY,
                                 double cameraZ, float cameraYaw, float cameraPitch,
                                 long revision) {
        Objects.requireNonNull(portal, "portal");
        return new PortalViewCacheKey(
                portal.id(), portal.linkedPortalId(),
                portal.plane(), portal.shape(),
                portal.destinationPlane(), portal.destinationShape(),
                portal.anchor(), portal.destinationAnchor(),
                cameraX, cameraY, cameraZ, cameraYaw, cameraPitch, revision);
    }

    boolean matches(PortalSnapshot portal, double cameraX, double cameraY,
                    double cameraZ, float cameraYaw, float cameraPitch,
                    long revision) {
        if (portal == null || this.revision != revision
                || portalId == null || !portalId.equals(portal.id())
                || !Objects.equals(linkedPortalId, portal.linkedPortalId())
                || Double.doubleToLongBits(this.cameraX) != Double.doubleToLongBits(cameraX)
                || Double.doubleToLongBits(this.cameraY) != Double.doubleToLongBits(cameraY)
                || Double.doubleToLongBits(this.cameraZ) != Double.doubleToLongBits(cameraZ)
                || Float.floatToIntBits(this.cameraYaw) != Float.floatToIntBits(cameraYaw)
                || Float.floatToIntBits(this.cameraPitch) != Float.floatToIntBits(cameraPitch)) {
            return false;
        }
        return samePlane(plane, portal.plane())
                && sameShape(shape, portal.shape())
                && samePlane(destinationPlane, portal.destinationPlane())
                && sameShape(destinationShape, portal.destinationShape())
                && sameAnchor(anchor, portal.anchor())
                && sameAnchor(destinationAnchor, portal.destinationAnchor());
    }

    private static boolean sameAnchor(PortalAnchor first, PortalAnchor second) {
        if (first == null || second == null) {
            return first == second;
        }
        return first.carrierBodyId() == second.carrierBodyId()
                && samePlane(first.localPlane(), second.localPlane());
    }

    private static boolean sameShape(PortalShape first, PortalShape second) {
        if (first == null || second == null) {
            return first == second;
        }
        if (!samePlane(first.plane(), second.plane())) {
            return false;
        }
        final List<Vector2dc> a = first.outline().stream().map(point -> (Vector2dc) point).toList();
        final List<Vector2dc> b = second.outline().stream().map(point -> (Vector2dc) point).toList();
        if (a.size() != b.size()) {
            return false;
        }
        for (int i = 0; i < a.size(); i++) {
            if (Double.doubleToLongBits(a.get(i).x()) != Double.doubleToLongBits(b.get(i).x())
                    || Double.doubleToLongBits(a.get(i).y()) != Double.doubleToLongBits(b.get(i).y())) {
                return false;
            }
        }
        return true;
    }

    private static boolean samePlane(PortalPlane first, PortalPlane second) {
        if (first == null || second == null) {
            return first == second;
        }
        return sameVector(first.origin(), second.origin())
                && sameVector(first.normal(), second.normal())
                && sameVector(first.right(), second.right())
                && sameVector(first.up(), second.up())
                && Double.doubleToLongBits(first.width()) == Double.doubleToLongBits(second.width())
                && Double.doubleToLongBits(first.height()) == Double.doubleToLongBits(second.height());
    }

    private static boolean sameVector(Vector3dc first, Vector3dc second) {
        return Double.doubleToLongBits(first.x()) == Double.doubleToLongBits(second.x())
                && Double.doubleToLongBits(first.y()) == Double.doubleToLongBits(second.y())
                && Double.doubleToLongBits(first.z()) == Double.doubleToLongBits(second.z());
    }
}
