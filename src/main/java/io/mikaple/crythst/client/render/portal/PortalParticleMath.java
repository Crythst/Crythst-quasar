package io.mikaple.crythst.client.render.portal;

import io.mikaple.crythst.math.Transform3d;
import io.mikaple.crythst.physics.portal.PortalTransform;
import io.mikaple.crythst.physics.voxel.IntBounds3;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * Pure coordinate logic for rebasing client-held particles across a portal.
 *
 * <p>Particles are ordinary client-side world effects: they are spawned at a
 * fixed world position and are not linked to an entity or a physics body. A
 * portal teleport therefore has to apply the same rigid {@link PortalTransform}
 * to nearby particle positions and velocities that it applies to the traveller.
 * This class contains only that math so it can be tested without a live
 * client.</p>
 */
public final class PortalParticleMath {
    /** Default radius around the entry point whose particles follow a traversal. */
    public static final double DEFAULT_REBASE_RADIUS = 8.0;
    /** Default upper bound so a particle-heavy scene cannot stall the client tick. */
    public static final int DEFAULT_MAX_PARTICLES = 256;
    /** A structure pose jump smaller than this is ordinary physics motion. */
    public static final double MIN_STRUCTURE_JUMP = 1.0;

    private PortalParticleMath() {
    }

    /**
     * Whether a particle at {@code particle} belongs to the entry-side volume
     * around {@code entryCentre}. Non-finite positions and non-positive radii
     * are rejected so a malformed particle cannot move unrelated effects.
     */
    public static boolean isRebaseCandidate(Vector3dc particle, Vector3dc entryCentre,
                                            double radius) {
        if (particle == null || entryCentre == null
                || !Double.isFinite(radius) || radius < 0.0) {
            return false;
        }
        if (!isFinite(particle) || !isFinite(entryCentre)) {
            return false;
        }
        final double dx = particle.x() - entryCentre.x();
        final double dy = particle.y() - entryCentre.y();
        final double dz = particle.z() - entryCentre.z();
        return dx * dx + dy * dy + dz * dz <= radius * radius;
    }

    /** Maps a world-space particle position through the portal. */
    public static Vector3d rebasePosition(PortalTransform transform, Vector3dc position) {
        if (transform == null || position == null) {
            return new Vector3d();
        }
        return transform.transformPoint(position);
    }

    /** Maps a world-space particle velocity through the portal. */
    public static Vector3d rebaseVelocity(PortalTransform transform, Vector3dc velocity) {
        if (transform == null || velocity == null) {
            return new Vector3d();
        }
        return transform.transformDirection(velocity);
    }

    /**
     * Clamps a requested particle budget to {@code [0, DEFAULT_MAX_PARTICLES]}.
     * A negative request means "do not touch any particle".
     */
    public static int boundedMaxParticles(int requested) {
        if (requested < 0) {
            return 0;
        }
        return Math.min(requested, DEFAULT_MAX_PARTICLES);
    }

    /**
     * Whether a structure pose change is exactly the one produced by this
     * portal transform (within a small tolerance for the exit-side push).
     *
     * <p>Client-side structure teleports are received as a new pose, not as a
     * portal event. Comparing the transformed old pose against the new pose
     * lets the particle rebase run only for a real portal crossing instead of
     * every fast-moving body.</p>
     */
    public static boolean matchesPortalJump(PortalTransform transform,
                                            Transform3d before, Transform3d after,
                                            double positionTolerance) {
        if (transform == null || before == null || after == null
                || !Double.isFinite(positionTolerance) || positionTolerance < 0.0) {
            return false;
        }
        final Vector3d mappedPosition = transform.transformPoint(before.position());
        if (mappedPosition.distanceSquared(after.position())
                > positionTolerance * positionTolerance) {
            return false;
        }
        final Quaterniond mappedRotation = transform.transformRotation(before.rotation());
        // Quaternions q and -q describe the same rotation.
        return Math.abs(mappedRotation.dot(after.rotation())) >= 0.999;
    }

    /** World-space centre of a structure's local bounds. */
    public static Vector3d structureCentre(Transform3d pose, IntBounds3 bounds,
                                           double blockScale) {
        if (pose == null || bounds == null) {
            return new Vector3d();
        }
        final double scale = safeScale(blockScale);
        // IntBounds3 has an inclusive minimum and an exclusive maximum, so the
        // geometric centre is simply the midpoint of min and max.
        final Vector3d localCentre = new Vector3d(
                (bounds.minX() + bounds.maxX()) * 0.5 * scale,
                (bounds.minY() + bounds.maxY()) * 0.5 * scale,
                (bounds.minZ() + bounds.maxZ()) * 0.5 * scale);
        return pose.transformPoint(localCentre);
    }

    /** Bounding-sphere radius of a structure's local bounds in world metres. */
    public static double structureRadius(IntBounds3 bounds, double blockScale) {
        if (bounds == null) {
            return 0.0;
        }
        final double scale = safeScale(blockScale);
        final double halfX = bounds.sizeX() * 0.5 * scale;
        final double halfY = bounds.sizeY() * 0.5 * scale;
        final double halfZ = bounds.sizeZ() * 0.5 * scale;
        return Math.sqrt(halfX * halfX + halfY * halfY + halfZ * halfZ);
    }

    private static double safeScale(double blockScale) {
        return blockScale > 0.0 && Double.isFinite(blockScale) ? blockScale : 1.0;
    }

    private static boolean isFinite(Vector3dc vector) {
        return Double.isFinite(vector.x())
                && Double.isFinite(vector.y())
                && Double.isFinite(vector.z());
    }
}
