package io.mikaple.crythst.physics.portal;

import io.mikaple.crythst.math.Transform3d;
import io.mikaple.crythst.physics.PhysicsEngine;
import io.mikaple.crythst.physics.body.BodyDef;
import io.mikaple.crythst.physics.body.BodyHandle;
import io.mikaple.crythst.physics.bullet.BulletPhysicsEngine;
import io.mikaple.crythst.physics.shape.CompoundShape;
import io.mikaple.crythst.physics.shape.ConvexHullShape;
import io.mikaple.crythst.physics.shape.Shapes;
import io.mikaple.crythst.physics.material.PhysicsMaterial;
import io.mikaple.crythst.physics.structure.PhysicsStructure;
import io.mikaple.crythst.physics.structure.StructureCut;
import io.mikaple.crythst.physics.structure.StructureDef;
import io.mikaple.crythst.physics.voxel.IntBounds3;
import io.mikaple.crythst.physics.voxel.MutableVoxelVolume;
import io.mikaple.crythst.physics.voxel.VoxelVolumes;
import io.mikaple.crythst.physics.world.PhysicsWorld;
import io.mikaple.crythst.physics.world.WorldSettings;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PortalPhysicsRuntimeTest {
    private static final double DT = 1.0 / 60.0;
    private static final ResourceKey<Level> DIMENSION = ResourceKey.create(
            Registries.DIMENSION,
            Identifier.fromNamespaceAndPath("minecraft", "overworld"));

    private static PhysicsWorld world() {
        final PhysicsEngine engine = BulletPhysicsEngine.create();
        return engine.createWorld(WorldSettings.defaults().withGravity(new Vector3d()));
    }

    private static PortalPlane plane(double x, double y, double z,
                                     double nx, double ny, double nz,
                                     double width, double height) {
        final Vector3d normal = new Vector3d(nx, ny, nz).normalize();
        final Vector3d reference = Math.abs(normal.dot(0.0, 1.0, 0.0)) > 0.99
                ? new Vector3d(0, 0, 1) : new Vector3d(0, 1, 0);
        final Vector3d right = new Vector3d(reference).cross(normal).normalize();
        return new PortalPlane(new Vector3d(x, y, z), normal, right, width, height);
    }

    private static Portal portal(String name, PortalPlane plane) {
        return new Portal(UUID.randomUUID(), name, DIMENSION, plane);
    }

    private static PortalPhysicsSource link(Portal a, Portal b) {
        a.linkTo(b.id());
        b.linkTo(a.id());
        return PortalPhysicsSource.of(List.of(a, b));
    }

    private static BodyHandle createBox(PhysicsWorld world, double size, double mass,
                                        Vector3d position, Vector3d velocity) {
        return world.createBody(BodyDef.dynamic(Shapes.cube(size))
                .mass(mass)
                .position(position)
                .linearVelocity(velocity)
                .build());
    }

    private static void step(PhysicsWorld world, int ticks) {
        for (int i = 0; i < ticks; i++) {
            world.step(DT);
        }
    }

    @Test
    void rotatedPortalTransformsPositionAndVelocity() {
        try (PhysicsWorld world = world()) {
            final Portal a = portal("a", plane(0, 0, 0, 0, 0, 1, 4, 4));
            final Portal b = portal("b", plane(10, 0, 0, 1, 0, 0, 4, 4));
            final PortalPhysicsRuntime runtime = new PortalPhysicsRuntime(world, link(a, b));
            final BodyHandle body = createBox(world, 1.0, 1.0,
                    new Vector3d(0, 0, -1), new Vector3d(0, 0, 6));
            step(world, 30);
            final Vector3d loc = body.transform().position();
            final Vector3d vel = body.linearVelocity();
            assertTrue(loc.x > 11.0, "should have exited along +x: " + loc);
            assertEquals(0.0, loc.y, 1.0e-3);
            assertEquals(0.0, loc.z, 1.0e-3);
            assertEquals(6.0, vel.x, 1.0e-3);
            assertEquals(0.0, vel.y, 1.0e-3);
            assertEquals(0.0, vel.z, 1.0e-3);
            runtime.close();
        }
    }

    @Test
    void crossingOutsideOpeningDoesNotTeleport() {
        try (PhysicsWorld world = world()) {
            final Portal a = portal("a", plane(0, 0, 0, 0, 0, 1, 2, 2));
            final Portal b = portal("b", plane(10, 0, 0, 0, 0, 1, 2, 2));
            final PortalPhysicsRuntime runtime = new PortalPhysicsRuntime(world, link(a, b));
            final AtomicInteger traversals = new AtomicInteger();
            runtime.addTraversalListener((body, entry, exit, pos) -> traversals.incrementAndGet());
            final BodyHandle body = createBox(world, 0.5, 1.0,
                    new Vector3d(3.0, 0, -1), new Vector3d(0, 0, 6));
            step(world, 30);
            assertEquals(0, traversals.get());
            assertEquals(3.0, body.transform().position().x, 1.0e-3);
            assertTrue(body.transform().position().z > 1.0);
            runtime.close();
        }
    }

    @Test
    void unlinkedPortalDoesNotTeleport() {
        try (PhysicsWorld world = world()) {
            final Portal a = portal("a", plane(0, 0, 0, 0, 0, 1, 4, 4));
            final PortalPhysicsRuntime runtime = new PortalPhysicsRuntime(
                    world, PortalPhysicsSource.of(List.of(a)));
            final BodyHandle body = createBox(world, 0.5, 1.0,
                    new Vector3d(0, 0, -1), new Vector3d(0, 0, 6));
            step(world, 30);
            final Vector3d loc = body.transform().position();
            assertEquals(0.0, loc.x, 1.0e-3);
            assertTrue(loc.z > 1.0);
            runtime.close();
        }
    }

    @Test
    void portalInsidePortalCascadesInOneStep() {
        try (PhysicsWorld world = world()) {
            final Portal a = portal("a", plane(0, 0, 0, 0, 0, 1, 4, 4));
            final Portal b = portal("b", plane(10, 0, 0, 0, 0, 1, 4, 4));
            final Portal c = portal("c", plane(10, 0, 0, 0, 0, 1, 4, 4));
            final Portal d = portal("d", plane(20, 0, 0, 0, 0, 1, 4, 4));
            a.linkTo(b.id());
            b.linkTo(a.id());
            c.linkTo(d.id());
            d.linkTo(c.id());
            final PortalPhysicsRuntime runtime = new PortalPhysicsRuntime(
                    world, PortalPhysicsSource.of(List.of(a, b, c, d)));
            final AtomicInteger traversals = new AtomicInteger();
            runtime.addTraversalListener((body, entry, exit, pos) -> traversals.incrementAndGet());
            final BodyHandle body = createBox(world, 1.0, 1.0,
                    new Vector3d(0, 0, -1), new Vector3d(0, 0, 6));
            step(world, 30);
            final Vector3d loc = body.transform().position();
            assertEquals(20.0, loc.x, 1.0e-2, "body should cascade through A->B and C->D: " + loc);
            assertEquals(0.0, loc.y, 1.0e-3);
            assertTrue(loc.z > 1.5, "body should continue out of D: " + loc);
            assertEquals(6.0, body.linearVelocity().z, 1.0e-3);
            assertEquals(2, traversals.get());
            runtime.close();
        }
    }

    @Test
    void raycastContinuesThroughPortalAndPortalChain() {
        try (PhysicsWorld world = world()) {
            final Portal a = portal("a", plane(0, 0, 0, 0, 0, 1, 4, 4));
            final Portal b = portal("b", plane(20, 0, 0, 0, 0, 1, 4, 4));
            final PortalPhysicsRuntime runtime = new PortalPhysicsRuntime(world, link(a, b));
            final BodyHandle target = world.createBody(BodyDef.staticBody(Shapes.cube(2.0))
                    .position(new Vector3d(20, 0, 5)).build());
            final PortalRayHit hit = runtime.raycast(
                    new Vector3d(0, 0, -2), new Vector3d(0, 0, 10));
            assertNotNull(hit);
            assertSame(target, hit.body());
            assertEquals(20.0, hit.hitPoint().x, 1.0e-2);
            assertEquals(4.0, hit.hitPoint().z, 1.0e-2);
            assertEquals(2, hit.portalsTraversed().size());
            assertEquals("a", hit.portalsTraversed().get(0).name());
            assertEquals("b", hit.portalsTraversed().get(1).name());

            final Portal c = portal("c", plane(20, 0, 2, 0, 0, 1, 4, 4));
            final Portal d = portal("d", plane(40, 0, 0, 0, 0, 1, 4, 4));
            c.linkTo(d.id());
            d.linkTo(c.id());
            final PortalPhysicsRuntime second = new PortalPhysicsRuntime(
                    world, PortalPhysicsSource.of(List.of(a, b, c, d)));
            final BodyHandle target2 = world.createBody(BodyDef.staticBody(Shapes.cube(2.0))
                    .position(new Vector3d(40, 0, 5)).build());
            target.setTransform(Transform3d.of(new Vector3d(20, 50, 5)));
            final PortalRayHit hit2 = second.raycast(
                    new Vector3d(0, 0, -2), new Vector3d(0, 0, 10));
            assertNotNull(hit2);
            assertSame(target2, hit2.body());
            assertEquals(4, hit2.portalsTraversed().size());
            assertEquals("c", hit2.portalsTraversed().get(2).name());
            assertEquals("d", hit2.portalsTraversed().get(3).name());
            second.close();
            runtime.close();
        }
    }

    @Test
    void raycastStopsAtBlockerBeforePortalAndOutsideOpening() {
        try (PhysicsWorld world = world()) {
            final Portal a = portal("a", plane(0, 0, 0, 0, 0, 1, 2, 2));
            final Portal b = portal("b", plane(10, 0, 0, 0, 0, 1, 2, 2));
            final PortalPhysicsRuntime runtime = new PortalPhysicsRuntime(world, link(a, b));
            world.createBody(BodyDef.staticBody(Shapes.cube(2.0))
                    .position(new Vector3d(10, 0, 5)).build());
            final BodyHandle blocker = world.createBody(BodyDef.staticBody(Shapes.cube(0.4))
                    .position(new Vector3d(0, 0, -0.5)).build());
            final PortalRayHit blocked = runtime.raycast(
                    new Vector3d(0, 0, -2), new Vector3d(0, 0, 10));
            assertNotNull(blocked);
            assertSame(blocker, blocked.body());
            assertTrue(blocked.portalsTraversed().isEmpty());
            world.removeBody(blocker);
            final PortalRayHit outside = runtime.raycast(
                    new Vector3d(3, 0, -2), new Vector3d(3, 0, 10));
            assertNull(outside);
            runtime.close();
        }
    }

    @Test
    void raycastTerminatesOnPortalCycle() {
        try (PhysicsWorld world = world()) {
            final Portal a = portal("a", plane(0, 0, 0, 0, 0, 1, 4, 4));
            final Portal b = portal("b", plane(0, 0, 5, 0, 0, -1, 4, 4));
            final PortalPhysicsRuntime runtime = new PortalPhysicsRuntime(world, link(a, b));
            final PortalRayHit hit = runtime.raycast(
                    new Vector3d(0, 0, -2), new Vector3d(0, 0, 20));
            assertNull(hit);
            runtime.close();
        }
    }

    @Test
    void attachedPortalFollowsCarrierAndTransports() {
        try (PhysicsWorld world = world()) {
            final Portal a = portal("a", plane(0, 0, 2, 0, 0, 1, 4, 4));
            final Portal b = portal("b", plane(10, 0, 0, 0, 0, 1, 4, 4));
            a.linkTo(b.id());
            b.linkTo(a.id());
            final AtomicReference<PortalPlane> moved = new AtomicReference<>(a.plane());
            final PortalPhysicsSource source = new PortalPhysicsSource() {
                @Override
                public List<Portal> portals() {
                    return List.of(a, b);
                }

                @Override
                public PortalPlane planeOf(Portal portal) {
                    return portal == a ? moved.get() : portal.plane();
                }
            };
            final PortalPhysicsRuntime runtime = new PortalPhysicsRuntime(world, source);
            final BodyHandle body = createBox(world, 1.0, 1.0,
                    new Vector3d(0, 0, 3.0), new Vector3d(0, 0, 6));
            // Move the portal +2 along z before the body reaches it.
            moved.set(plane(0, 0, 4, 0, 0, 1, 4, 4));
            step(world, 30);
            final Vector3d loc = body.transform().position();
            assertEquals(10.0, loc.x, 1.0e-2);
            assertTrue(loc.z > 1.5, "body should have crossed the moved portal: " + loc);
            runtime.close();
        }
    }

    @Test
    void perBodyGravityIsRotatedByPortal() {
        try (PhysicsWorld world = world()) {
            final Portal a = portal("a", plane(0, 0, 0, 0, 0, 1, 4, 4));
            final Portal b = portal("b", plane(10, 0, 0, 1, 0, 0, 4, 4));
            final PortalPhysicsRuntime runtime = new PortalPhysicsRuntime(world, link(a, b));
            final BodyHandle body = world.createBody(BodyDef.dynamic(Shapes.cube(1.0))
                    .mass(1.0)
                    .position(new Vector3d(0, 0, -0.5))
                    .linearVelocity(new Vector3d(0, 0, 6))
                    .gravityOverride(new Vector3d(0, 0, -9.8))
                    .build());
            step(world, 12);
            final Vector3d gravity = body.gravityOverride();
            assertNotNull(gravity);
            assertEquals(-9.8, gravity.x, 1.0e-2);
            assertEquals(0.0, gravity.y, 1.0e-2);
            assertEquals(0.0, gravity.z, 1.0e-2);
            runtime.close();
        }
    }

    @Test
    void closingPortalCutsStraddlingBoxInHalf() {
        try (PhysicsWorld world = world()) {
            final Portal a = portal("a", plane(0, 0, 0, 0, 0, 1, 4, 4));
            final Portal b = portal("b", plane(10, 0, 0, 0, 0, 1, 4, 4));
            final PortalPhysicsRuntime runtime = new PortalPhysicsRuntime(world, link(a, b));
            final BodyHandle body = world.createBody(BodyDef.dynamic(Shapes.cube(1.0))
                    .mass(2.0)
                    .linearVelocity(new Vector3d(0, 0, 2))
                    .angularVelocity(new Vector3d(0, 2, 0))
                    .build());
            final Object tag = new Object();
            body.setUserData(tag);
            final AtomicInteger listeners = new AtomicInteger();
            runtime.addCutListener(cut -> listeners.incrementAndGet());

            final List<PortalCut> cuts = runtime.cutBodiesAtPortal(a);
            assertEquals(1, cuts.size());
            assertEquals(1, listeners.get());
            final PortalCut cut = cuts.get(0);
            assertSame(body, cut.original());
            assertFalse(body.inWorld());
            assertTrue(cut.positivePart().inWorld());
            assertTrue(cut.negativePart().inWorld());
            assertSame(tag, cut.positivePart().userData());
            assertSame(tag, cut.negativePart().userData());
            assertEquals(1.0, cut.positivePart().mass(), 1.0e-3);
            assertEquals(1.0, cut.negativePart().mass(), 1.0e-3);
            assertEquals(0.25, cut.positivePart().transform().position().z, 1.0e-2);
            assertEquals(-0.25, cut.negativePart().transform().position().z, 1.0e-2);
            assertEquals(0.0, cut.positivePart().transform().position().x, 1.0e-3);

            assertEquals(2.0, cut.positivePart().angularVelocity().y, 1.0e-3);
            assertEquals(0.5, cut.positivePart().linearVelocity().x, 1.0e-2);
            assertEquals(-0.5, cut.negativePart().linearVelocity().x, 1.0e-2);
            assertEquals(2.0, cut.positivePart().linearVelocity().z, 1.0e-3);
            assertTrue(cut.positivePart().shape() instanceof ConvexHullShape);
            runtime.close();
        }
    }

    @Test
    void closingPortalDoesNotCutBodyOutsideOpeningOrOnOneSide() {
        try (PhysicsWorld world = world()) {
            final Portal a = portal("a", plane(0, 0, 0, 0, 0, 1, 2, 2));
            final PortalPhysicsRuntime runtime = new PortalPhysicsRuntime(
                    world, PortalPhysicsSource.of(List.of(a)));
            final BodyHandle outside = createBox(world, 1.0, 1.0,
                    new Vector3d(3, 0, 0), new Vector3d());
            final BodyHandle oneSide = createBox(world, 1.0, 1.0,
                    new Vector3d(0, 0, 2), new Vector3d());
            final List<PortalCut> cuts = runtime.cutBodiesAtPortal(a);
            assertTrue(cuts.isEmpty());
            assertTrue(outside.inWorld());
            assertTrue(oneSide.inWorld());
            assertEquals(2, world.bodyCount());
            runtime.close();
        }
    }

    @Test
    void cutMassFractionMatchesPieceVolume() {
        try (PhysicsWorld world = world()) {
            final Portal a = portal("a", plane(0, 0, 0.25, 0, 0, 1, 4, 4));
            final PortalPhysicsRuntime runtime = new PortalPhysicsRuntime(
                    world, PortalPhysicsSource.of(List.of(a)));
            world.createBody(BodyDef.dynamic(Shapes.cube(1.0)).mass(4.0).build());
            final List<PortalCut> cuts = runtime.cutBodiesAtPortal(a);
            assertEquals(1, cuts.size());
            final PortalCut cut = cuts.get(0);
            assertEquals(1.0, cut.positivePart().mass(), 0.08);
            assertEquals(3.0, cut.negativePart().mass(), 0.08);
            assertEquals(0.375, cut.positivePart().transform().position().z, 0.03);
            assertEquals(-0.125, cut.negativePart().transform().position().z, 0.03);
            runtime.close();
        }
    }

    @Test
    void cuttingRotatedPortalSplitsAlongWorldPlane() {
        try (PhysicsWorld world = world()) {
            final Vector3d normal = new Vector3d(1, 0, 1).normalize();
            final Portal a = portal("a", plane(0, 0, 0,
                    normal.x, normal.y, normal.z, 4, 4));
            final PortalPhysicsRuntime runtime = new PortalPhysicsRuntime(
                    world, PortalPhysicsSource.of(List.of(a)));
            world.createBody(BodyDef.dynamic(Shapes.cube(2.0))
                    .mass(4.0)
                    .transform(Transform3d.of(new Vector3d(),
                            new Quaterniond().rotateY(0.6)))
                    .build());
            final List<PortalCut> cuts = runtime.cutBodiesAtPortal(a);
            assertEquals(1, cuts.size());
            final PortalCut cut = cuts.get(0);
            assertTrue(new Vector3d(cut.positivePart().transform().position()).dot(normal) > 0);
            assertTrue(new Vector3d(cut.negativePart().transform().position()).dot(normal) < 0);
            assertEquals(4.0, cut.positivePart().mass() + cut.negativePart().mass(), 1.0e-2);
            runtime.close();
        }
    }

    @Test
    void cutsSphereAndCompoundShapes() {
        try (PhysicsWorld world = world()) {
            final Portal a = portal("a", plane(0, 0, 0, 0, 0, 1, 4, 4));
            final PortalPhysicsRuntime runtime = new PortalPhysicsRuntime(
                    world, PortalPhysicsSource.of(List.of(a)));
            world.createBody(BodyDef.dynamic(Shapes.sphere(0.5)).mass(1.0).build());
            final List<PortalCut> sphereCuts = runtime.cutBodiesAtPortal(a);
            assertEquals(1, sphereCuts.size());
            assertEquals(1.0, sphereCuts.get(0).positivePart().mass()
                    + sphereCuts.get(0).negativePart().mass(), 0.05);
            world.removeBody(sphereCuts.get(0).positivePart());
            world.removeBody(sphereCuts.get(0).negativePart());

            final CompoundShape compound = CompoundShape.builder()
                    .add(Shapes.cube(0.5), Transform3d.of(new Vector3d(-0.25, 0, 0)))
                    .add(Shapes.cube(0.5), Transform3d.of(new Vector3d(0.25, 0, 0)))
                    .build();
            world.createBody(BodyDef.dynamic(compound).mass(2.0).build());
            final List<PortalCut> compoundCuts = runtime.cutBodiesAtPortal(a);
            assertEquals(1, compoundCuts.size());
            final PortalCut cc = compoundCuts.get(0);
            assertEquals(2.0, cc.positivePart().mass()
                    + cc.negativePart().mass(), 0.05);
            assertEquals(1.0, cc.positivePart().mass(), 0.05);
            assertTrue(cc.positivePart().shape() instanceof CompoundShape);
            assertNotNull(cc.negativePart().shape());
            runtime.close();
        }
    }
    @Test
    void structureCutSplitsMassAndCentresIntoTwoConvexColliders() {
        try (PhysicsWorld world = world()) {
            final MutableVoxelVolume volume = VoxelVolumes.filled(
                    new IntBounds3(0, 0, 0, 2, 1, 1), 1.0, PhysicsMaterial.STONE);
            final StructureDef base = StructureDef.builder(volume)
                    .type(io.mikaple.crythst.physics.body.BodyType.STATIC)
                    .build();
            final StructureCut cut = new StructureCut(
                    new Vector3d(1, 0, 0), new Vector3d(1, 0, 0), true);
            final PhysicsStructure positive = new PhysicsStructure(world, base.withCut(cut));
            final PhysicsStructure negative = new PhysicsStructure(world, base.withCut(cut.opposite()));
            assertEquals(2.0, positive.collider().mass()
                    + negative.collider().mass(), 1.0e-6);
            assertEquals(1.5, positive.collider().centerOfMass().x, 1.0e-3);
            assertEquals(0.5, negative.collider().centerOfMass().x, 1.0e-3);
            assertTrue(positive.cut().keepPositive());
            assertFalse(negative.cut().keepPositive());
            positive.close();
            negative.close();
        }
    }

    @Test
    void structureCutAlongCellFaceDoesNotSliceAdjacentCells() {
        final StructureCut faceCut = new StructureCut(
                new Vector3d(1, 0, 0), new Vector3d(1, 0, 0), true);
        assertFalse(faceCut.cutsCell(0, 0, 0));
        assertFalse(faceCut.cutsCell(1, 0, 0));
        final StructureCut interiorCut = new StructureCut(
                new Vector3d(0.5, 0, 0), new Vector3d(1, 0, 0), true);
        assertTrue(interiorCut.cutsCell(0, 0, 0));
        assertFalse(interiorCut.cutsCell(1, 0, 0));
        final StructureCut diagonal = new StructureCut(
                new Vector3d(1, 0, 0), new Vector3d(1, 1, 0), true);
        assertTrue(diagonal.cutsCell(0, 0, 0));
    }

    @Test
    void withPoseKeepsCutMetadata() {
        final MutableVoxelVolume volume = VoxelVolumes.filled(
                new IntBounds3(0, 0, 0, 1, 1, 1), 1.0, PhysicsMaterial.STONE);
        final StructureCut cut = new StructureCut(
                new Vector3d(0.5, 0, 0), new Vector3d(1, 0, 0), true);
        final Transform3d moved = Transform3d.of(new Vector3d(4, 5, 6));
        final StructureDef original = StructureDef.builder(volume).cut(cut).build();
        final StructureDef posed = original.withPose(moved);
        assertEquals(moved.position(), posed.pose().position());
        assertEquals(cut, posed.cut());
        assertEquals(original.volume(), posed.volume());
    }

}
