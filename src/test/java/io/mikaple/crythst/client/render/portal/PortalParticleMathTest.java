package io.mikaple.crythst.client.render.portal;

import io.mikaple.crythst.math.Transform3d;
import io.mikaple.crythst.physics.portal.PortalPlane;
import io.mikaple.crythst.physics.portal.PortalTransform;
import io.mikaple.crythst.physics.voxel.IntBounds3;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PortalParticleMathTest {
    private static final double EPS = 1.0e-9;

    private static PortalPlane entry() {
        return new PortalPlane(
                new Vector3d(0.0, 64.0, 0.0),
                new Vector3d(0.0, 0.0, 1.0),
                new Vector3d(1.0, 0.0, 0.0),
                2.0, 3.0);
    }

    private static PortalPlane exit() {
        return new PortalPlane(
                new Vector3d(20.0, 70.0, -5.0),
                new Vector3d(1.0, 0.0, 0.0),
                new Vector3d(0.0, 0.0, -1.0),
                2.0, 3.0);
    }

    @Test
    void rebasesPositionsAndVelocitiesWithTheTravellerTransform() {
        final PortalTransform transform = PortalTransform.between(entry(), exit());
        final Vector3d position = new Vector3d(0.5, 65.0, -1.5);
        final Vector3d velocity = new Vector3d(0.0, 0.1, -2.0);

        assertVectorEquals(transform.transformPoint(position),
                PortalParticleMath.rebasePosition(transform, position));
        assertVectorEquals(transform.transformDirection(velocity),
                PortalParticleMath.rebaseVelocity(transform, velocity));

        final Vector3d back = PortalParticleMath.rebasePosition(
                transform.inverse(), PortalParticleMath.rebasePosition(transform, position));
        assertVectorEquals(position, back);
    }

    @Test
    void radiusTestIsBoundedAndRejectsBadInput() {
        final Vector3d centre = new Vector3d(10.0, 64.0, -3.0);
        assertTrue(PortalParticleMath.isRebaseCandidate(
                new Vector3d(10.0, 64.0, -3.0), centre, 8.0));
        assertTrue(PortalParticleMath.isRebaseCandidate(
                new Vector3d(18.0, 64.0, -3.0), centre, 8.0));
        assertFalse(PortalParticleMath.isRebaseCandidate(
                new Vector3d(18.1, 64.0, -3.0), centre, 8.0));
        assertFalse(PortalParticleMath.isRebaseCandidate(
                new Vector3d(Double.NaN, 64.0, -3.0), centre, 8.0));
        assertFalse(PortalParticleMath.isRebaseCandidate(
                new Vector3d(10.0, 64.0, -3.0), centre, -1.0));
        assertFalse(PortalParticleMath.isRebaseCandidate(null, centre, 8.0));
    }

    @Test
    void particleBudgetIsClampedAndNeverNegative() {
        assertEquals(0, PortalParticleMath.boundedMaxParticles(-4));
        assertEquals(3, PortalParticleMath.boundedMaxParticles(3));
        assertEquals(PortalParticleMath.DEFAULT_MAX_PARTICLES,
                PortalParticleMath.boundedMaxParticles(Integer.MAX_VALUE));
    }

    @Test
    void portalPoseJumpMustMatchBothPositionAndRotation() {
        final PortalTransform transform = PortalTransform.between(entry(), exit());
        final Transform3d before = Transform3d.of(
                new Vector3d(0.5, 65.0, -1.5),
                new Quaterniond().rotateY(0.4).rotateX(-0.2));
        final Vector3d pushed = transform.transformPoint(before.position())
                .fma(0.6, transform.exit().normal());
        final Transform3d after = Transform3d.of(
                pushed, transform.transformRotation(before.rotation()));

        assertTrue(PortalParticleMath.matchesPortalJump(transform, before, after, 1.25));
        // q and -q are the same orientation.
        final Quaterniond negated = after.rotation();
        negated.set(-negated.x, -negated.y, -negated.z, -negated.w);
        assertTrue(PortalParticleMath.matchesPortalJump(transform, before,
                after.withRotation(negated), 1.25));

        final Transform3d unrelated = before.withPosition(
                new Vector3d(before.position()).add(30.0, 0.0, 0.0));
        assertFalse(PortalParticleMath.matchesPortalJump(transform, before, unrelated, 1.25));
        // A pure translation right at the tolerance boundary still needs the
        // rotation to match; rotate the target so only position is plausible.
        final Transform3d wrongRotation = new Transform3d(pushed,
                new Quaterniond().rotateZ(1.2));
        assertFalse(PortalParticleMath.matchesPortalJump(transform, before, wrongRotation, 1.25));
    }

    @Test
    void structureBoundsProduceWorldCentreAndBoundingRadius() {
        final IntBounds3 bounds = new IntBounds3(0, 0, 0, 4, 2, 6);
        final Transform3d pose = Transform3d.of(new Vector3d(10.0, 64.0, -3.0));
        final Vector3d centre = PortalParticleMath.structureCentre(pose, bounds, 2.0);
        assertVectorEquals(new Vector3d(14.0, 66.0, 3.0), centre);
        // Half extents are 4, 2 and 6 metres.
        assertEquals(Math.sqrt(16.0 + 4.0 + 36.0),
                PortalParticleMath.structureRadius(bounds, 2.0), EPS);
        assertEquals(0.0, PortalParticleMath.structureRadius(null, 2.0), EPS);
    }

    private static void assertVectorEquals(Vector3d expected, Vector3d actual) {
        assertEquals(expected.x, actual.x, EPS, "x");
        assertEquals(expected.y, actual.y, EPS, "y");
        assertEquals(expected.z, actual.z, EPS, "z");
    }
}
