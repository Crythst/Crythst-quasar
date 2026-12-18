package io.mikaple.crythst.physics.portal;

import io.mikaple.crythst.physics.body.BodyHandle;

/**
 * A rigid body cut into two pieces when a portal closes.
 */
public record PortalCut(Portal portal, BodyHandle original,
                        BodyHandle positivePart, BodyHandle negativePart) {
}
