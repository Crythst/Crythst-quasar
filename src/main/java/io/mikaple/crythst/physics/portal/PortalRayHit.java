package io.mikaple.crythst.physics.portal;

import io.mikaple.crythst.physics.body.BodyHandle;
import org.joml.Vector3d;

import java.util.List;

/**
 * Result of a ray continued through one or more portals.
 *
 * <p>{@link #hitPoint()} and {@link #hitNormal()} are expressed in the world
 * space of the final portal traversal segment. {@link #fraction()} is the
 * fraction of the original straight query length; {@link #distance()} is the
 * total path distance travelled (portal transforms are rigid, so both agree).</p>
 */
public record PortalRayHit(BodyHandle body, Vector3d hitPoint, Vector3d hitNormal,
                           double fraction, double distance,
                           List<Portal> portalsTraversed) {
    public PortalRayHit {
        hitPoint = new Vector3d(hitPoint);
        hitNormal = new Vector3d(hitNormal);
        portalsTraversed = List.copyOf(portalsTraversed);
    }

    @Override
    public Vector3d hitPoint() {
        return new Vector3d(hitPoint);
    }

    @Override
    public Vector3d hitNormal() {
        return new Vector3d(hitNormal);
    }
}
