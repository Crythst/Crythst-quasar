package io.mikaple.crythst.physics.portal;

import org.joml.Vector3d;
import org.joml.Vector3dc;

import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Supplies the portal geometry used by {@link PortalPhysicsRuntime}.
 *
 * <p>The server implementation delegates to {@link PortalManager} so attached
 * portals resolve their live carrier planes and the runtime never keeps a
 * second registry. Pure physics tests can use {@link #of(List)} or
 * {@link #of(Supplier)} with static portal instances.</p>
 */
public interface PortalPhysicsSource {
    /** All portals in the physics world's dimension. */
    List<Portal> portals();

    /** Current world-space plane of a portal. */
    default PortalPlane planeOf(Portal portal) {
        Objects.requireNonNull(portal, "portal");
        return portal.plane();
    }

    /** Current world-space traversable opening of a portal. */
    default PortalShape shapeOf(Portal portal) {
        Objects.requireNonNull(portal, "portal");
        return portal.shape().withPlane(planeOf(portal));
    }

    /** Velocity of a portal carrier at a world point, or zero for a static portal. */
    default Vector3d carrierVelocity(Portal portal, Vector3dc worldPoint) {
        return new Vector3d();
    }

    /** Static portal source backed by a snapshot supplier. */
    static PortalPhysicsSource of(Supplier<List<Portal>> portals) {
        Objects.requireNonNull(portals, "portals");
        return new PortalPhysicsSource() {
            @Override
            public List<Portal> portals() {
                return portals.get();
            }
        };
    }

    /** Static portal source backed by a fixed list. */
    static PortalPhysicsSource of(List<Portal> portals) {
        Objects.requireNonNull(portals, "portals");
        final List<Portal> copy = List.copyOf(portals);
        return of(() -> copy);
    }
}
