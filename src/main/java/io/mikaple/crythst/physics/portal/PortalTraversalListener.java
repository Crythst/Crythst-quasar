package io.mikaple.crythst.physics.portal;

import io.mikaple.crythst.physics.body.BodyHandle;
import org.joml.Vector3d;

/**
 * Notified when a rigid body is teleported through a portal.
 */
@FunctionalInterface
public interface PortalTraversalListener {
    void onTraverse(BodyHandle body, Portal entry, Portal exit, Vector3d newPosition);
}
