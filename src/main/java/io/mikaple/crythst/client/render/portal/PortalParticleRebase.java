package io.mikaple.crythst.client.render.portal;

import io.mikaple.crythst.client.network.ClientStructureCache;
import io.mikaple.crythst.client.network.ClientStructureSnapshot;
import io.mikaple.crythst.math.Transform3d;
import io.mikaple.crythst.mixin.client.PortalParticleEngineAccessor;
import io.mikaple.crythst.mixin.client.PortalParticleGroupAccessor;
import io.mikaple.crythst.mixin.client.PortalParticleStateAccessor;
import io.mikaple.crythst.physics.portal.PortalSnapshot;
import io.mikaple.crythst.physics.portal.PortalTransform;
import net.minecraft.client.Minecraft;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleGroup;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import org.joml.Vector3d;
import org.joml.Vector3dc;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Queue;

/**
 * Client-side rebase of already-spawned particles around a portal traversal.
 *
 * <p>Particles are world-space effects. When a traveller (or a physics
 * structure carrying ambient/block effects) crosses a portal, particles that
 * were spawned just before the crossing would otherwise stay on the entry side
 * and become visually detached from the object that moved. This helper applies
 * the same rigid {@link PortalTransform} to the nearby particle positions and
 * velocities, and also moves their previous-tick position so the renderer does
 * not interpolate a one-frame streak across the whole portal jump.</p>
 *
 * <p>The pass is deliberately bounded by both a radius and a particle count,
 * and it only touches particles on the entry side of the crossing. Unrelated
 * effects elsewhere in the level are never visited.</p>
 */
public final class PortalParticleRebase {
    /** Extra margin so a structure's surface particles are included. */
    private static final double STRUCTURE_RADIUS_MARGIN = 1.0;
    /**
     * The exit offset is at most {@code PortalTeleporter.EXIT_OFFSET}, so a
     * transformed structure origin can land this far from the received pose.
     */
    private static final double STRUCTURE_JUMP_TOLERANCE = 1.25;
    private static final Map<Long, Transform3d> LAST_STRUCTURE_POSES = new HashMap<>();
    private static ResourceKey<Level> lastStructureDimension;

    private PortalParticleRebase() {
    }

    /**
     * Rebases particles near one entry point through {@code transform}.
     *
     * @return the number of particles whose position/velocity changed
     */
    public static int rebaseNear(PortalTransform transform, Vector3dc entryCentre) {
        return rebaseNear(transform, entryCentre,
                PortalParticleMath.DEFAULT_REBASE_RADIUS,
                PortalParticleMath.DEFAULT_MAX_PARTICLES);
    }

    /**
     * Bounded rebase around one entry point.
     *
     * @param transform    the rigid transform applied to the traveller
     * @param entryCentre  world-space centre of the entry-side volume
     * @param radius       maximum distance from {@code entryCentre}, in blocks
     * @param maxParticles hard upper bound for this pass
     * @return the number of particles whose position/velocity changed
     */
    public static int rebaseNear(PortalTransform transform, Vector3dc entryCentre,
                                 double radius, int maxParticles) {
        if (transform == null || entryCentre == null
                || !Double.isFinite(radius) || radius < 0.0) {
            return 0;
        }
        final int limit = PortalParticleMath.boundedMaxParticles(maxParticles);
        if (limit == 0) {
            return 0;
        }
        final Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null || minecraft.particleEngine == null) {
            return 0;
        }
        final PortalParticleEngineAccessor engine =
                (PortalParticleEngineAccessor) (Object) minecraft.particleEngine;
        int moved = 0;
        final Map<ParticleRenderType, ParticleGroup<?>> groups = engine.crythst$particleGroups();
        if (groups != null) {
            for (ParticleGroup<?> group : groups.values()) {
                if (group == null) {
                    continue;
                }
                moved += rebaseQueue(((PortalParticleGroupAccessor) group).crythst$particles(),
                        transform, entryCentre, radius, limit - moved);
                if (moved >= limit) {
                    return moved;
                }
            }
        }
        final Queue<Particle> pending = engine.crythst$pendingParticles();
        if (pending != null) {
            moved += rebaseQueue(pending, transform, entryCentre, radius, limit - moved);
        }
        return moved;
    }

    /**
     * Detects structure pose jumps that are exactly a portal crossing and
     * rebases the effects around the structure's old position.
     *
     * <p>Physics structures are teleported by the server; the client only
     * receives their new pose. A large jump is not enough to identify a portal
     * (an admin teleport or an unstuck correction also moves a body), so the
     * pose is compared against every linked portal transform first.</p>
     *
     * @return the number of particles moved this tick
     */
    public static int tickStructureJumps(List<PortalSnapshot> snapshots) {
        final Minecraft minecraft = Minecraft.getInstance();
        final ResourceKey<Level> dimension = minecraft == null || minecraft.level == null
                ? null : minecraft.level.dimension();
        if (!Objects.equals(dimension, lastStructureDimension)) {
            // Body ids can collide across dimensions, and a pose from the
            // previous level must never be paired with a new level's pose.
            LAST_STRUCTURE_POSES.clear();
            lastStructureDimension = dimension;
        }
        final Map<Long, ClientStructureSnapshot> current = ClientStructureCache.byId();
        if (current.isEmpty()) {
            LAST_STRUCTURE_POSES.clear();
            return 0;
        }
        int moved = 0;
        for (ClientStructureSnapshot snapshot : current.values()) {
            final Transform3d pose = snapshot.pose();
            final Transform3d previous = LAST_STRUCTURE_POSES.put(snapshot.bodyId(), pose);
            if (previous == null || !isSignificantJump(previous, pose)) {
                continue;
            }
            final PortalTransform transform = findPortalTransform(snapshots, previous, pose);
            if (transform == null) {
                continue;
            }
            final Vector3d centre = PortalParticleMath.structureCentre(
                    previous, snapshot.bounds(), snapshot.blockScale());
            final double radius = PortalParticleMath.structureRadius(
                    snapshot.bounds(), snapshot.blockScale()) + STRUCTURE_RADIUS_MARGIN;
            moved += rebaseNear(transform, centre, radius,
                    PortalParticleMath.DEFAULT_MAX_PARTICLES);
        }
        LAST_STRUCTURE_POSES.keySet().retainAll(current.keySet());
        return moved;
    }

    /** Drops per-structure history, for example on disconnect or level change. */
    public static void reset() {
        LAST_STRUCTURE_POSES.clear();
        lastStructureDimension = null;
    }

    private static int rebaseQueue(Queue<?> queue, PortalTransform transform,
                                   Vector3dc entryCentre, double radius, int remaining) {
        if (queue == null || remaining <= 0) {
            return 0;
        }
        int moved = 0;
        for (Object element : queue) {
            if (moved >= remaining) {
                break;
            }
            if (!(element instanceof Particle particle)) {
                continue;
            }
            if (rebaseParticle(particle, transform, entryCentre, radius)) {
                moved++;
            }
        }
        return moved;
    }

    private static boolean rebaseParticle(Particle particle, PortalTransform transform,
                                          Vector3dc entryCentre, double radius) {
        final PortalParticleStateAccessor state = (PortalParticleStateAccessor) particle;
        final Vector3d position = new Vector3d(state.crythst$x(), state.crythst$y(),
                state.crythst$z());
        if (!PortalParticleMath.isRebaseCandidate(position, entryCentre, radius)) {
            return false;
        }
        final Vector3d velocity = new Vector3d(state.crythst$xd(), state.crythst$yd(),
                state.crythst$zd());
        final Vector3d newPosition = PortalParticleMath.rebasePosition(transform, position);
        final Vector3d newVelocity = PortalParticleMath.rebaseVelocity(transform, velocity);

        final Vector3d previousPosition = new Vector3d(state.crythst$xo(),
                state.crythst$yo(), state.crythst$zo());
        final Vector3d newPrevious = PortalParticleMath.isRebaseCandidate(
                previousPosition, entryCentre, radius)
                ? PortalParticleMath.rebasePosition(transform, previousPosition)
                : newPosition;

        particle.setPos(newPosition.x, newPosition.y, newPosition.z);
        particle.setParticleSpeed(newVelocity.x, newVelocity.y, newVelocity.z);
        state.crythst$setXo(newPrevious.x);
        state.crythst$setYo(newPrevious.y);
        state.crythst$setZo(newPrevious.z);
        return true;
    }

    private static boolean isSignificantJump(Transform3d previous, Transform3d current) {
        if (previous.position().distanceSquared(current.position())
                >= PortalParticleMath.MIN_STRUCTURE_JUMP * PortalParticleMath.MIN_STRUCTURE_JUMP) {
            return true;
        }
        return Math.abs(previous.rotation().dot(current.rotation())) < 0.9999;
    }

    private static PortalTransform findPortalTransform(List<PortalSnapshot> snapshots,
                                                       Transform3d previous,
                                                       Transform3d current) {
        if (snapshots == null || snapshots.isEmpty()) {
            return null;
        }
        for (PortalSnapshot portal : snapshots) {
            if (!portal.linked() || portal.plane() == null || portal.destinationPlane() == null) {
                continue;
            }
            final PortalTransform transform =
                    PortalTransform.between(portal.plane(), portal.destinationPlane());
            if (PortalParticleMath.matchesPortalJump(transform, previous, current,
                    STRUCTURE_JUMP_TOLERANCE)) {
                return transform;
            }
        }
        return null;
    }
}
