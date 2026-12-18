package io.mikaple.crythst.physics.portal;

/**
 * Notified when closing a portal cuts a body that straddled its opening.
 */
@FunctionalInterface
public interface PortalCutListener {
    void onBodyCut(PortalCut cut);
}
